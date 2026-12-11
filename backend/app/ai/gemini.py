import httpx

from .base import ChatMessage, ProviderError

# Google retires models regularly. If the configured model is not found (404),
# these are tried in order before giving up.
FALLBACK_MODELS = ["gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.6-flash"]


def _google_message(r: httpx.Response) -> str:
    try:
        return str(r.json()["error"]["message"])[:160]
    except Exception:
        return ""


class GeminiProvider:
    def __init__(self, api_key: str, model: str):
        if not api_key:
            raise ProviderError("The server has no Gemini API key configured")
        self.api_key = api_key
        self.models = [model] + [m for m in FALLBACK_MODELS if m != model]

    async def generate(self, messages: list[ChatMessage], system_prompt: str) -> str:
        payload = {
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "contents": [
                {"role": "model" if m.role == "assistant" else "user", "parts": [{"text": m.content}]}
                for m in messages
            ],
        }
        for model in self.models:
            url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
            try:
                async with httpx.AsyncClient(timeout=60) as client:
                    r = await client.post(url, json=payload, headers={"x-goog-api-key": self.api_key})
            except httpx.HTTPError:
                raise ProviderError("Could not reach the AI provider")
            if r.status_code == 404:
                continue  # model retired or unavailable for this key; try the next one
            if r.status_code == 429:
                raise ProviderError("The AI provider is rate-limiting requests. Try again shortly.")
            if r.status_code >= 400:
                detail = _google_message(r)
                raise ProviderError(f"AI provider error ({r.status_code}){': ' + detail if detail else ''}")
            try:
                parts = r.json()["candidates"][0]["content"]["parts"]
                return "".join(p.get("text", "") for p in parts).strip() or "(empty response)"
            except (KeyError, IndexError, TypeError):
                raise ProviderError("The AI provider returned no answer (it may have been blocked)")
        raise ProviderError(
            "No Gemini model was available for this API key. Set GEMINI_MODEL to a current model name."
        )
