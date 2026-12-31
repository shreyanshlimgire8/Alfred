from dataclasses import dataclass
from typing import AsyncIterator, Awaitable, Callable, Protocol


class ProviderError(Exception):
    """Raised with a message that is safe to show to the user."""


@dataclass
class ChatMessage:
    role: str  # "user" or "assistant"
    content: str
    files: list[dict] | None = None  # Gemini inlineData parts sent along with the text


@dataclass
class TextDelta:
    text: str


@dataclass
class Thought:
    """A summary of the model's reasoning, shown while it works."""

    text: str


@dataclass
class ToolCall:
    """An action for the phone to run."""

    name: str
    args: dict


@dataclass
class Status:
    """Progress note while the backend works, for example while it searches the web."""

    text: str


# Runs a server-side tool (web search) and returns its result for the model.
ToolHandler = Callable[[str, dict], Awaitable[dict]]


class AIProvider(Protocol):
    async def generate(
        self, parts: list[dict], system_prompt: str, json_mode: bool = False, max_tokens: int = 1024
    ) -> str: ...

    def stream(
        self,
        messages: list[ChatMessage],
        system_prompt: str,
        tools: list[dict] | None = None,
        tool_handler: ToolHandler | None = None,
    ) -> AsyncIterator[TextDelta | ToolCall | Status]: ...
