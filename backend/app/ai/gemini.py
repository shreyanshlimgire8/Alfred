import json
from typing import AsyncIterator

import httpx

from .base import ChatMessage, ProviderError, TextDelta, ToolCall

# Google retires models regularly. If the configured model is not found (404),
# these are tried in order before giving up.
FALLBACK_MODELS = ["gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.6-flash"]


def _google_message(body: bytes) -> str:
    try:
        return str(json.loads(body)["error"]["message"])[:160]
    except Exception:
        return ""


class GeminiProvider:
    def __init__(self, api_key: str, model: str):
        if not api_key:
            raise ProviderError("The server has no Gemini API key configured")
        self.api_key = api_key
        self.models = [model] + [m for m in FALLBACK_MODELS if m != model]

    async def stream(
        self, messages: list[ChatMessage], system_prompt: str, tools: list[dict] | None = None
    ) -> AsyncIterator[TextDelta | ToolCall]:
        payload: dict = {
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "contents": [
                {"role": "model" if m.role == "assistant" else "user", "parts": [{"text": m.content}]}
                for m in messages
            ],
        }
        if tools:
            payload["tools"] = [{"functionDeclarations": tools}]

        async with httpx.AsyncClient(timeout=httpx.Timeout(60, connect=10)) as client:
            for model in self.models:
                url = (
                    f"https://generativelanguage.googleapis.com/v1beta/models/{model}"
                    ":streamGenerateContent?alt=sse"
                )
                yielded = False
                try:
                    async with client.stream(
                        "POST", url, json=payload, headers={"x-goog-api-key": self.api_key}
                    ) as r:
                        if r.status_code == 404:
                            continue  # model retired or unavailable for this key; try the next one
                        if r.status_code == 429:
                            raise ProviderError("The AI provider is rate-limiting requests. Try again shortly.")
                        if r.status_code >= 400:
                            detail = _google_message(await r.aread())
                            raise ProviderError(
                                f"AI provider error ({r.status_code}){': ' + detail if detail else ''}"
                            )
                        async for line in r.aiter_lines():
                            if not line.startswith("data:"):
                                continue
                            data = line[5:].strip()
                            if not data or data == "[DONE]":
                                continue
                            try:
                                obj = json.loads(data)
                            except ValueError:
                                continue
                            for cand in obj.get("candidates", []):
                                for part in (cand.get("content") or {}).get("parts", []):
                                    if part.get("thought"):
                                        continue
                                    if part.get("text"):
                                        yielded = True
                                        yield TextDelta(part["text"])
                                    elif "functionCall" in part:
                                        fc = part["functionCall"] or {}
                                        yielded = True
                                        yield ToolCall(str(fc.get("name", "")), fc.get("args") or {})
                except httpx.HTTPError:
                    raise ProviderError("Could not reach the AI provider")
                if not yielded:
                    raise ProviderError("The AI provider returned no answer (it may have been blocked)")
                return
        raise ProviderError(
            "No Gemini model was available for this API key. Set GEMINI_MODEL to a current model name."
        )
