from .base import AIProvider, ChatMessage, ProviderError, Status, TextDelta, ToolCall
from .gemini import GeminiProvider


def get_provider(settings) -> AIProvider:
    if settings.ai_provider == "gemini":
        return GeminiProvider(settings.gemini_api_key, settings.gemini_model)
    raise ProviderError(f"Unknown AI provider: {settings.ai_provider}")


__all__ = ["AIProvider", "ChatMessage", "ProviderError", "Status", "TextDelta", "ToolCall", "get_provider"]
