"""Actions Alfred can run on the phone. They run immediately; there is no approval step.

Every proposal is still validated here before it is stored or sent to the phone, and the summary
shown in the chat is built from the validated arguments, never from model-written text.
Contacts are resolved on the phone itself, so the address book never reaches the server.
"""

import re
from datetime import datetime
from urllib.parse import urlparse

_PHONE = re.compile(r"^[+0-9()\-\s]{3,20}$")


def _tool(name: str, description: str, properties: dict, required: list[str]) -> dict:
    return {
        "name": name,
        "description": description,
        "parameters": {"type": "object", "properties": properties, "required": required},
    }


_S = {"type": "string"}
_I = {"type": "integer"}

TOOL_DECLARATIONS = [
    _tool(
        "set_alarm",
        "Set an alarm on the user's phone. It is set silently without opening the clock app.",
        {"hour": {**_I, "description": "0-23, 24-hour clock"}, "minute": {**_I, "description": "0-59"}, "label": _S},
        ["hour", "minute"],
    ),
    _tool(
        "set_timer",
        "Start a countdown timer on the user's phone.",
        {"seconds": {**_I, "description": "Length in seconds, 1-86400"}, "label": _S},
        ["seconds"],
    ),
    _tool(
        "call",
        "Place a phone call right now. Give contact_name for someone saved in the user's contacts "
        "(for example Mom); the phone looks the number up. Only give phone_number if the user said it.",
        {
            "contact_name": {**_S, "description": "Name as the user said it, e.g. Mom"},
            "phone_number": {**_S, "description": "Only if the user dictated a number"},
        },
        [],
    ),
    _tool(
        "send_sms",
        "Prepare a text message in the messaging app; the user presses send. Give contact_name for "
        "someone saved in contacts, or phone_number if the user dictated one.",
        {"contact_name": _S, "phone_number": _S, "message": _S},
        ["message"],
    ),
    _tool("open_url", "Open a web page (https) in the browser.", {"url": _S}, ["url"]),
    _tool(
        "navigate",
        "Open maps with directions to a place or address. Maps shows the live travel time.",
        {"destination": _S},
        ["destination"],
    ),
    _tool(
        "open_app",
        "Only open an app and nothing else, by its name (for example Spotify, Camera). If the user also wants "
        "something done inside the app, call phone_task once instead and include opening the app in its goal.",
        {"app_name": {**_S, "description": "App name as the user said it"}},
        ["app_name"],
    ),
    _tool(
        "whatsapp_message",
        "Send a WhatsApp message to a person or a group. The phone operates WhatsApp itself and sends it. "
        "contact_name is the name of the contact or the group as the user said it; phone_number only if the "
        "user dictated one. If several chats match, the phone asks the user which one.",
        {"contact_name": _S, "phone_number": _S, "message": _S},
        ["message"],
    ),
    _tool(
        "whatsapp_voice_note",
        "Send a spoken voice note (audio message) on WhatsApp. The phone records it in its own voice and sends "
        "it. Write the message in the first person as the user, complete and natural.",
        {"contact_name": _S, "message": _S},
        ["contact_name", "message"],
    ),
    _tool(
        "call_and_say",
        "Phone someone and speak a message to them for the user once they answer.",
        {"contact_name": _S, "message": _S},
        ["contact_name", "message"],
    ),
    _tool(
        "remember",
        "Save a lasting fact about the user or the people in their life. Call it by yourself whenever they state one "
        "(who someone is to them, a preference, a date, a goal), without being asked. Write a full sentence.",
        {"fact": _S},
        ["fact"],
    ),
    _tool(
        "open_in_app",
        "Open an app straight at what the user wants. app is one of youtube, youtube_music, spotify, google, maps, "
        "photos, drive, play_store, amazon, flipkart, instagram, zomato, swiggy, telegram, linkedin, reddit, x, github, netflix (search for query), gmail (a new email with query "
        "as its text) or keep (a new note). Use this before operating the screen.",
        {"app": _S, "query": _S},
        ["app", "query"],
    ),
    _tool(
        "phone_task",
        "Do anything on the phone by operating its screen like a person, in any app: tapping, typing, "
        "scrolling, searching, sending. Use it for every job inside an app (for example asking ChatGPT "
        "something, playing a song, ordering, changing a setting, posting) and for anything no other tool "
        "covers. Call it once with the whole goal in one sentence, including opening the app and sending or "
        "finishing at the end. The phone asks the user if something is unclear, so do not ask first.",
        {"goal": {**_S, "description": "What to get done, e.g. Turn on dark mode in settings"}},
        ["goal"],
    ),
    _tool(
        "add_calendar_event",
        "Open the calendar with a new event filled in.",
        {
            "title": _S,
            "start": {**_S, "description": "Local time, format YYYY-MM-DDTHH:MM"},
            "end": {**_S, "description": "Optional, same format"},
            "location": _S,
        },
        ["title", "start"],
    ),
]


def _int(args: dict, key: str, lo: int, hi: int) -> int:
    v = args.get(key)
    if isinstance(v, bool) or v is None:
        raise ValueError(key)
    if isinstance(v, float) and v.is_integer():
        v = int(v)
    if isinstance(v, str) and v.strip().isdigit():
        v = int(v)
    if not isinstance(v, int) or not lo <= v <= hi:
        raise ValueError(key)
    return v


def _text(args: dict, key: str, max_len: int, required: bool = False) -> str | None:
    v = args.get(key)
    if v is None or (isinstance(v, str) and not v.strip()):
        if required:
            raise ValueError(key)
        return None
    if not isinstance(v, str):
        raise ValueError(key)
    v = " ".join(v.split())
    if len(v) > max_len:
        raise ValueError(key)
    return v


def _target(args: dict) -> tuple[dict, str]:
    """A contact name and/or a phone number. Returns (clean args, label for the summary)."""
    name = _text(args, "contact_name", 60)
    number = _text(args, "phone_number", 20)
    if number and not _PHONE.match(number):
        raise ValueError("phone_number")
    if not name and not number:
        raise ValueError("target")
    clean = {}
    if name:
        clean["contact_name"] = name
    if number:
        clean["phone_number"] = number
    return clean, (name or number)


def _dt(args: dict, key: str, required: bool) -> str | None:
    v = _text(args, key, 32, required=required)
    if v is None:
        return None
    parsed = datetime.fromisoformat(v.replace(" ", "T"))
    return parsed.replace(tzinfo=None).strftime("%Y-%m-%dT%H:%M")


def _duration(seconds: int) -> str:
    h, rem = divmod(seconds, 3600)
    m, s = divmod(rem, 60)
    parts = []
    if h:
        parts.append(f"{h} h")
    if m:
        parts.append(f"{m} min")
    if s:
        parts.append(f"{s} s")
    return " ".join(parts)


def _set_alarm(a: dict):
    hour, minute = _int(a, "hour", 0, 23), _int(a, "minute", 0, 59)
    label = _text(a, "label", 60)
    clean = {"hour": hour, "minute": minute, **({"label": label} if label else {})}
    return clean, f"Set an alarm for {hour:02d}:{minute:02d}" + (f" ({label})" if label else "")


def _set_timer(a: dict):
    seconds = _int(a, "seconds", 1, 86400)
    label = _text(a, "label", 60)
    clean = {"seconds": seconds, **({"label": label} if label else {})}
    return clean, f"Start a {_duration(seconds)} timer" + (f" ({label})" if label else "")


def _call(a: dict):
    clean, label = _target(a)
    return clean, f"Call {label}"


def _send_sms(a: dict):
    clean, label = _target(a)
    message = _text(a, "message", 500, required=True)
    clean["message"] = message
    return clean, f'Text {label}: "{message}"'


def _open_url(a: dict):
    url = _text(a, "url", 500, required=True)
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise ValueError("url")
    return {"url": url}, f"Open {url}"


def _navigate(a: dict):
    dest = _text(a, "destination", 200, required=True)
    return {"destination": dest}, f"Open maps for {dest}"


def _add_event(a: dict):
    title = _text(a, "title", 100, required=True)
    start = _dt(a, "start", True)
    end = _dt(a, "end", False)
    location = _text(a, "location", 100)
    clean = {"title": title, "start": start}
    if end:
        clean["end"] = end
    if location:
        clean["location"] = location
    return clean, f'Add "{title}" to your calendar at {start.replace("T", " ")}'


def _open_app(a: dict):
    name = _text(a, "app_name", 60, required=True)
    return {"app_name": name}, f"Open {name}"


def _whatsapp(a: dict):
    clean, label = _target(a)
    message = _text(a, "message", 1000, required=True)
    clean["message"] = message
    return clean, f'WhatsApp {label}: "{message}"'


def _phone_task(a: dict):
    goal = _text(a, "goal", 300, required=True)
    return {"goal": goal}, f"Phone task: {goal}"


def _spoken(args: dict, prefix: str) -> tuple[str, str, str]:
    """Voice notes and spoken calls run on the phone as a phone task with a fixed wording."""
    name = _text(args, "contact_name", 60, required=True).replace(":", " ").strip()
    message = _text(args, "message", 900, required=True)
    return name, message, f"{prefix}{name}: {message}"


def _voice_note(a: dict):
    name, message, goal = _spoken(a, "Audio message to ")
    return {"goal": goal}, f'Voice note to {name}: "{message}"'


def _call_and_say(a: dict):
    name, message, goal = _spoken(a, "Call and say to ")
    return {"goal": goal}, f'Call {name} and say: "{message}"'


_APPS = ("youtube", "youtube_music", "spotify", "google", "maps", "photos", "drive", "play_store", "amazon",
         "flipkart", "instagram", "gmail", "keep",
         "zomato", "swiggy", "telegram", "linkedin", "reddit", "x", "github", "netflix")


def _open_in_app(a: dict):
    app = _text(a, "app", 30, required=True).lower().replace(" ", "_")
    query = _text(a, "query", 500, required=True)
    if app not in _APPS:
        raise ValueError("unknown app")
    return {"app": app, "query": query}, f"{app.replace('_', ' ').title()}: {query}"


def _remember(a: dict):
    fact = _text(a, "fact", 200, required=True)
    return {"goal": f"Remember: {fact}"}, f"Remembered: {fact}"


_VALIDATORS = {
    "remember": _remember,
    "open_in_app": _open_in_app,
    "whatsapp_voice_note": _voice_note,
    "call_and_say": _call_and_say,
    "open_app": _open_app,
    "whatsapp_message": _whatsapp,
    "phone_task": _phone_task,
    "set_alarm": _set_alarm,
    "set_timer": _set_timer,
    "call": _call,
    "send_sms": _send_sms,
    "open_url": _open_url,
    "navigate": _navigate,
    "add_calendar_event": _add_event,
}


def validate_action(name: str, args) -> dict | None:
    """Returns {"name", "args", "summary"} with cleaned arguments, or None if invalid."""
    fn = _VALIDATORS.get(name)
    if fn is None or not isinstance(args, dict):
        return None
    try:
        clean, summary = fn(args)
    except (ValueError, TypeError):
        return None
    if name in ("whatsapp_voice_note", "call_and_say", "remember"):
        name = "phone_task"  # the phone already knows how to do these
    return {"name": name, "args": clean, "summary": summary}
