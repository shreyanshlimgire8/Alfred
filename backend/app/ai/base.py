from dataclasses import dataclass
from typing import Protocol


class ProviderError(Exception):
    """Raised with a message that is safe to show to the user."""


@dataclass
class ChatMessage:
    role: str  # "user" or "assistant"
    content: str


class AIProvider(Protocol):
    async def generate(self, messages: list[ChatMessage], system_prompt: str) -> str: ...
