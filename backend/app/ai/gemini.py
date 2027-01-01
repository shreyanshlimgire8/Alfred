import json
import time
from dataclasses import dataclass
from typing import AsyncIterator

import httpx

from .base import Thought
from .base import ChatMessage, ProviderError, Status, TextDelta, ToolCall, ToolHandler

# Google retires models regularly. If a model is missing (404), out of quota (429) or overloaded (5xx),
# these are tried in order before giving up.
FALLBACK_MODELS = [
    "gemini-3.5-flash-lite",
    "gemini-3.1-flash-lite",
    "gemini-3.6-flash",
    "gemini-3.5-flash",
    "gemini-3.8-flash",
]
# Operating the phone takes more judgement than chatting, so these are tried first for it.
SMART_MODELS = ["gemini-3.6-flash", "gemini-3.8-flash"]

# Alfred is for its owner's own use, so Google's adjustable filters are switched off. Google's own
# non-adjustable protections (for example around child safety) still apply and cannot be changed.
SAFETY_SETTINGS = [
    {"category": c, "threshold": "BLOCK_NONE"}
    for c in (
        "HARM_CATEGORY_HARASSMENT",
        "HARM_CATEGORY_HATE_SPEECH",
        "HARM_CATEGORY_SEXUALLY_EXPLICIT",
        "HARM_CATEGORY_DANGEROUS_CONTENT",
        "HARM_CATEGORY_CIVIC_INTEGRITY",
    )
]

# Tools the backend runs itself. Everything else the model calls is an action for the phone.
SERVER_TOOLS = {"web_search", "search_past_chats"}
MAX_STEPS = 3

# Models that just failed, with the time (time.monotonic) until which they are skipped.
_blocked: dict[str, float] = {}
_BLOCK_NOT_FOUND = 3600.0
_BLOCK_RATE_LIMIT = 60.0
_BLOCK_BUSY = 30.0
_BUSY = {408, 500, 502, 503, 504}


def _google_message(body: bytes) -> str:
    try:
        return str(json.loads(body)["error"]["message"])[:200]
    except Exception:
        return ""


@dataclass
class _Call:
    part: dict


@dataclass
class _End:
    parts: list[dict]
    model: str


class GeminiProvider:
    def __init__(self, api_key: str, model: str, transport: httpx.AsyncBaseTransport | None = None):
        if not api_key:
            raise ProviderError("The server has no Gemini API key configured")
        self.api_key = api_key
        self.models = [model] + [m for m in FALLBACK_MODELS if m != model]
        self.transport = transport  # only set in tests

    def _models(self) -> list[str]:
        now = time.monotonic()
        live = [m for m in self.models if _blocked.get(m, 0.0) <= now]
        return live or self.models  # if everything is blocked, just try everything again

    @staticmethod
    def _payload(contents: list[dict], system_prompt: str, tools: list[dict] | None) -> dict:
        payload: dict = {
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "contents": contents,
            "safetySettings": SAFETY_SETTINGS,
        }
        if tools:
            payload["tools"] = [{"functionDeclarations": tools}]
        return payload

    async def _step(
        self, client: httpx.AsyncClient, models: list[str], payload: dict
    ) -> AsyncIterator[TextDelta | _Call | _End]:
        """One streamed request, trying each model in turn until one answers."""
        last_error = ""
        for model in models:
            url = (
                f"https://generativelanguage.googleapis.com/v1beta/models/{model}"
                ":streamGenerateContent?alt=sse"
            )
            body = payload
            if model.startswith(("gemini-2.5", "gemini-3")):
                config = payload.get("generationConfig", {})
                thinking = {**config.get("thinkingConfig", {}), "includeThoughts": True}
                body = {**payload, "generationConfig": {**config, "thinkingConfig": thinking}}
            parts: list[dict] = []
            yielded = False
            try:
                async with client.stream(
                    "POST", url, json=body, headers={"x-goog-api-key": self.api_key}
                ) as r:
                    if r.status_code >= 400:
                        detail = _google_message(await r.aread())
                        if r.status_code == 404:
                            _blocked[model] = time.monotonic() + _BLOCK_NOT_FOUND
                            continue
                        if r.status_code == 429:
                            _blocked[model] = time.monotonic() + _BLOCK_RATE_LIMIT
                            last_error = "The AI provider is rate-limiting requests" + (
                                f": {detail}" if detail else ". Try again shortly."
                            )
                            continue
                        if r.status_code in _BUSY:
                            _blocked[model] = time.monotonic() + _BLOCK_BUSY
                            last_error = "The AI models are busy right now. Try again in a moment."
                            continue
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
                                    if part.get("text"):
                                        yield Thought(part["text"])
                                    continue
                                # Parts are kept exactly as returned: Gemini 3 needs the thought
                                # signatures on function calls echoed back on the next request.
                                parts.append(part)
                                if part.get("text"):
                                    yielded = True
                                    yield TextDelta(part["text"])
                                elif "functionCall" in part:
                                    yielded = True
                                    yield _Call(part)
            except httpx.HTTPError:
                if yielded:  # part of the answer is already out, so it cannot be started again
                    raise ProviderError("Connection to the AI provider was lost")
                last_error = "Could not reach the AI provider"
                continue
            if not yielded:
                raise ProviderError("The AI provider returned no answer (it may have been blocked)")
            yield _End(parts, model)
            return
        raise ProviderError(
            last_error
            or "No Gemini model was available for this API key. Set GEMINI_MODEL to a current model name."
        )

    async def generate(
        self,
        parts: list[dict],
        system_prompt: str,
        json_mode: bool = False,
        max_tokens: int = 1024,
    ) -> str:
        """One non-streamed request. parts may hold text and inline audio. Returns the text ("" if none).

        Operating the phone needs more judgement, so SMART_MODELS go first for it.
        """
        operating = json_mode and system_prompt.startswith("You operate an Android phone")  # AGENT_PROMPT
        if operating:
            max_tokens = max(max_tokens, 2000)  # thinking models spend part of this before answering
        config: dict = {"maxOutputTokens": max_tokens, "temperature": 0.2}
        if json_mode:
            config["responseMimeType"] = "application/json"
        payload = {
            "systemInstruction": {"parts": [{"text": system_prompt}]},
            "contents": [{"role": "user", "parts": parts}],
            "safetySettings": SAFETY_SETTINGS,
            "generationConfig": config,
        }
        last_error = ""
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(60, connect=10), transport=self.transport
        ) as client:
            models = self._models()
            if operating:
                now = time.monotonic()
                first = [m for m in SMART_MODELS if _blocked.get(m, 0.0) <= now]
                models = first + [m for m in models if m not in first]
            for model in models:
                url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent"
                try:
                    r = await client.post(url, json=payload, headers={"x-goog-api-key": self.api_key})
                except httpx.HTTPError:
                    last_error = "Could not reach the AI provider"
                    continue
                if r.status_code in _BUSY:
                    _blocked[model] = time.monotonic() + _BLOCK_BUSY
                    last_error = "The AI models are busy right now. Try again in a moment."
                    continue
                if r.status_code == 404:
                    _blocked[model] = time.monotonic() + _BLOCK_NOT_FOUND
                    continue
                if r.status_code == 429:
                    _blocked[model] = time.monotonic() + _BLOCK_RATE_LIMIT
                    last_error = "The AI provider is rate-limiting requests. Try again shortly."
                    continue
                if r.status_code >= 400:
                    detail = _google_message(r.content)
                    raise ProviderError(
                        f"AI provider error ({r.status_code}){': ' + detail if detail else ''}"
                    )
                try:
                    obj = r.json()
                except ValueError:
                    raise ProviderError("The AI provider sent an unreadable answer")
                texts = []
                for cand in obj.get("candidates", []):
                    for part in (cand.get("content") or {}).get("parts", []):
                        if part.get("text") and not part.get("thought"):
                            texts.append(part["text"])
                return "".join(texts).strip()
        raise ProviderError(
            last_error
            or "No Gemini model was available for this API key. Set GEMINI_MODEL to a current model name."
        )

    async def stream(
        self,
        messages: list[ChatMessage],
        system_prompt: str,
        tools: list[dict] | None = None,
        tool_handler: ToolHandler | None = None,
    ) -> AsyncIterator[TextDelta | ToolCall | Status]:
        contents: list[dict] = [
            {"role": "model" if m.role == "assistant" else "user", "parts": [{"text": m.content}, *(m.files or [])]}
            for m in messages
        ]
        models = self._models()
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(60, connect=10), transport=self.transport
        ) as client:
            for _ in range(MAX_STEPS):
                payload = self._payload(contents, system_prompt, tools)
                end: _End | None = None
                calls: list[tuple[str, dict]] = []
                async for ev in self._step(client, models, payload):
                    if isinstance(ev, _End):
                        end = ev
                    elif isinstance(ev, _Call):
                        fc = ev.part.get("functionCall") or {}
                        name, args = str(fc.get("name", "")), fc.get("args") or {}
                        calls.append((name, args))
                        if not (tool_handler and name in SERVER_TOOLS):
                            yield ToolCall(name, args)  # an action: the phone runs it right away
                    else:
                        yield ev

                if end is None or not any(tool_handler and name in SERVER_TOOLS for name, _ in calls):
                    return

                # Answer every call from this step, then let the model carry on with the results.
                responses = []
                for name, args in calls:
                    if tool_handler and name in SERVER_TOOLS:
                        query = str(args.get("query", "")).strip()[:80]
                        where = "past chats" if name == "search_past_chats" else "the web"
                        yield Status(f"Searching {where} for: {query}" if query else "Searching the web...")
                        try:
                            result = await tool_handler(name, args)
                        except Exception:
                            result = {"error": "the tool failed"}
                    else:
                        result = {"status": "sent to the user's phone"}
                    responses.append({"functionResponse": {"name": name, "response": result}})
                contents = contents + [
                    {"role": "model", "parts": end.parts},
                    {"role": "user", "parts": responses},
                ]
                # Thought signatures only work with the model that made them; it is listed twice so
                # that one "busy" answer does not lose the reply.
                models = [end.model, end.model]
