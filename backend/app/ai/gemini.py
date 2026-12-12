import json
from typing import AsyncIterator

import httpx

from .base import ChatMessage, ProviderError, TextDelta, ToolCall

# Google retires models regularly. If the configured model is not found (404),
# these are tried in order before giving up.
FALLBACK_MODELS = ["gemini-3.5-flash-lite", "gemini-3.5-flash", "gemini-3.8-flash"]

# The (model, with_search) combination that worked last time in this process; tried first next time.
_working: tuple[str, bool] | None = None


def _google_message(body: bytes) -> str:
    try:
        return str(json.loads(body)["error"]["message"])[:160]
    except Exception:
        return ""


class GeminiProvider:
    def __init__(self, api_key: str, model: str, transport: httpx.AsyncBaseTransport | None = None):
        if not api_key:
            raise ProviderError("The server has no Gemini API key configured")
        self.api_key = api_key
        self.models = [model] + [m for m in FALLBACK_MODELS if m != model]
        self.transport = transport  # only set in tests

    def _payload(self, messages, system_prompt, tools, with_search: bool) -> dict:
        payload: dict = {
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "contents": [
                {"role": "model" if m.role == "assistant" else "user", "parts": [{"text": m.content}]}
                for m in messages
            ],
        }
        tool: dict = {}
        if with_search:
            tool["googleSearch"] = {}
        if tools:
            tool["functionDeclarations"] = tools
        if tool:
            payload["tools"] = [tool]
        if with_search and tools:
            # Needed by Gemini 3 to use Google Search and custom functions in one request.
            payload["toolConfig"] = {"includeServerSideToolInvocations": True}
        return payload

    def _attempts(self) -> list[tuple[str, bool]]:
        order = [(m, True) for m in self.models] + [(m, False) for m in self.models]
        if _working in order:
            order.remove(_working)
            order.insert(0, _working)
        return order

    async def stream(
        self, messages: list[ChatMessage], system_prompt: str, tools: list[dict] | None = None
    ) -> AsyncIterator[TextDelta | ToolCall]:
        global _working
        last_error = ""
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(60, connect=10), transport=self.transport
        ) as client:
            for model, with_search in self._attempts():
                url = (
                    f"https://generativelanguage.googleapis.com/v1beta/models/{model}"
                    ":streamGenerateContent?alt=sse"
                )
                payload = self._payload(messages, system_prompt, tools, with_search)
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
                            if r.status_code == 400 and with_search:
                                last_error = detail  # web search may be unsupported on this model
                                continue
                            raise ProviderError(
                                f"AI provider error ({r.status_code}){': ' + detail if detail else ''}"
                            )
                        _working = (model, with_search)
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
        if last_error:
            raise ProviderError(f"AI provider error (400): {last_error}")
        raise ProviderError(
            "No Gemini model was available for this API key. Set GEMINI_MODEL to a current model name."
        )
