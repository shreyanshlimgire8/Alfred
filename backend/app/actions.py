"""Actions Alfred may propose. The phone only executes them after the user approves.

Every proposal is validated here before it is stored, and the summary shown on the approval
card is built from the validated arguments, never from model-written text.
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
        "Set an alarm on the user's phone.",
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
        "dial",
        "Open the phone dialer with a number filled in. The user presses call themselves.",
        {"phone_number": _S, "contact_name": _S},
        ["phone_number"],
    ),
    _tool(
        "send_sms",
        "Prepare a text message in the messaging app. The user presses send themselves.",
        {"phone_number": _S, "message": _S},
        ["phone_number", "message"],
    ),
    _tool("open_url", "Open a web page (https) in the browser.", {"url": _S}, ["url"]),
    _tool("web_search", "Search the web in the browser.", {"query": _S}, ["query"]),
    _tool("navigate", "Open maps for a place or address.", {"destination": _S}, ["destination"]),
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


def _phone(args: dict) -> str:
    v = _text(args, "phone_number", 20, required=True)
    if not _PHONE.match(v):
        raise ValueError("phone_number")
    return v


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


def _dial(a: dict):
    number = _phone(a)
    name = _text(a, "contact_name", 60)
    clean = {"phone_number": number, **({"contact_name": name} if name else {})}
    return clean, f"Open the dialer for {name + ' ' if name else ''}({number})"


def _send_sms(a: dict):
    number = _phone(a)
    message = _text(a, "message", 500, required=True)
    return {"phone_number": number, "message": message}, f'Prepare a text to {number}: "{message}"'


def _open_url(a: dict):
    url = _text(a, "url", 500, required=True)
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise ValueError("url")
    return {"url": url}, f"Open {url}"


def _web_search(a: dict):
    query = _text(a, "query", 200, required=True)
    return {"query": query}, f'Search the web for "{query}"'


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


_VALIDATORS = {
    "set_alarm": _set_alarm,
    "set_timer": _set_timer,
    "dial": _dial,
    "send_sms": _send_sms,
    "open_url": _open_url,
    "web_search": _web_search,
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
    return {"name": name, "args": clean, "summary": summary}
