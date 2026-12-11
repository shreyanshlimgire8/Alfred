from dataclasses import dataclass
from typing import AsyncIterator, Protocol


class ProviderError(Exception):
    """Raised with a message that is safe to show to the user."""


@dataclass
class ChatMessage:
    role: str  # "user" or "assistant"
    content: str


@dataclass
class TextDelta:
    text: str


@dataclass
class ToolCall:
    name: str
    args: dict


class AIProvider(Protocol):
    def stream(
        self, messages: list[ChatMessage], system_prompt: str, tools: list[dict] | None = None
    ) -> AsyncIterator[TextDelta | ToolCall]: ...
