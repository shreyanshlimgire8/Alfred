import httpx

from .base import ChatMessage, ProviderError


class GeminiProvider:
    def __init__(self, api_key: str, model: str):
        if not api_key:
            raise ProviderError("The server has no Gemini API key configured")
        self.api_key = api_key
        self.model = model

    async def generate(self, messages: list[ChatMessage], system_prompt: str) -> str:
        url = f"https://generativelanguage.googleapis.com/v1beta/models/{self.model}:generateContent"
        payload = {
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "contents": [
                {"role": "model" if m.role == "assistant" else "user", "parts": [{"text": m.content}]}
                for m in messages
            ],
        }
        try:
            async with httpx.AsyncClient(timeout=60) as client:
                r = await client.post(url, json=payload, headers={"x-goog-api-key": self.api_key})
        except httpx.HTTPError:
            raise ProviderError("Could not reach the AI provider")
        if r.status_code == 429:
            raise ProviderError("The AI provider is rate-limiting requests. Try again shortly.")
        if r.status_code >= 400:
            raise ProviderError(f"AI provider error ({r.status_code})")
        try:
            parts = r.json()["candidates"][0]["content"]["parts"]
            return "".join(p.get("text", "") for p in parts).strip() or "(empty response)"
        except (KeyError, IndexError, TypeError):
            raise ProviderError("The AI provider returned no answer (it may have been blocked)")
