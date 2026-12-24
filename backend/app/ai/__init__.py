from .. import hints
from .base import AIProvider, ChatMessage, ProviderError, Status, TextDelta, ToolCall
from .gemini import SMART_MODELS, GeminiProvider


class HintedProvider(GeminiProvider):
    """Gemini with the phone's choices applied: model mode, automatic routing and location."""

    async def stream(self, messages, system_prompt, tools=None, tool_handler=None):
        city = hints.CITY.get()
        if city:
            system_prompt += (
                f"\n\nThe phone's location says the user is near {city}. Use it for 'near me', weather "
                "and local news unless they name another place."
            )
        if hints.MODE.get() in ("", "auto") and messages and hints.is_hard(messages[-1].content):
            first = [m for m in SMART_MODELS if m in self.models]
            self.models = first + [m for m in self.models if m not in first]
        async for event in super().stream(messages, system_prompt, tools, tool_handler):
            yield event


def get_provider(settings) -> AIProvider:
    if settings.ai_provider == "gemini":
        provider = HintedProvider(settings.gemini_api_key, settings.gemini_model)
        provider.models = hints.order(provider.models, hints.MODE.get())
        return provider
    raise ProviderError(f"Unknown AI provider: {settings.ai_provider}")


__all__ = ["AIProvider", "ChatMessage", "ProviderError", "Status", "TextDelta", "ToolCall", "get_provider"]
