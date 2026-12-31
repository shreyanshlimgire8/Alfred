"""Per-request choices sent by the phone in headers: models, memory and roughly where the user is."""

import re
from contextvars import ContextVar
from urllib.parse import unquote_plus

MODE: ContextVar[str] = ContextVar("alfred_mode", default="")
CITY: ContextVar[str] = ContextVar("alfred_city", default="")
INSTRUCTIONS: ContextVar[str] = ContextVar("alfred_instructions", default="")
MEMORY: ContextVar[str] = ContextVar("alfred_memory", default="")
TASKS: ContextVar[str] = ContextVar("alfred_tasks", default="")
TOKEN: ContextVar[str] = ContextVar("alfred_token", default="")
PHONE: ContextVar[str] = ContextVar("alfred_phone", default="")
READ_ONLY: ContextVar[bool] = ContextVar("alfred_read_only", default=False)

_PREFERRED = {
    "fast": ["gemini-3.5-flash-lite", "gemini-3.1-flash-lite"],
    "deep": ["gemini-helium", "gemini-3.8-flash", "gemini-3.6-flash"],
}
_HARD = re.compile(
    r"\b(code|coding|debug|bug|prove|solve|calculate|equation|architecture|analyse|analyze|"
    r"compare|plan|step by step|in detail|explain why)\b",
    re.I,
)


def read(headers) -> None:
    MODE.set(headers.get("x-alfred-model", "")[:40])
    city = unquote_plus(headers.get("x-alfred-city", ""))
    CITY.set(re.sub(r"[^\w ,.'-]", " ", city).strip()[:80])
    MEMORY.set(unquote_plus(headers.get("x-alfred-memory", ""))[:2000].strip())
    INSTRUCTIONS.set(unquote_plus(headers.get("x-alfred-instructions", ""))[:3000].strip())
    PHONE.set(unquote_plus(headers.get("x-alfred-phone", ""))[:6000].strip())
    READ_ONLY.set(headers.get("x-alfred-read-only", "") == "1")
    TASKS.set(headers.get("x-alfred-tasks", "")[:300])
    scheme, _, token = headers.get("authorization", "").partition(" ")
    TOKEN.set(token if scheme.lower() == "bearer" else "")


def mode_for(task: str) -> str:
    """The choice for this kind of work ("chat", "hard", "phone" or "reply"), else the general one."""
    for pair in TASKS.get().split(";"):
        name, _, value = pair.partition("=")
        if name == task and value not in ("", "auto"):
            return value
    return MODE.get()


def is_hard(message: str) -> bool:
    return len(message) > 600 or bool(_HARD.search(message))


def order(models: list[str], mode: str) -> list[str]:
    """The same models with the ones this mode (or manually chosen model) wants first."""
    wanted = _PREFERRED.get(mode, [mode] if mode in models else [])
    first = [m for m in wanted if m in models]
    return first + [m for m in models if m not in first]
