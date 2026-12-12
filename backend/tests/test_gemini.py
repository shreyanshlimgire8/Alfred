import asyncio
import json

import httpx
import pytest

from app.ai import ProviderError, ToolCall, gemini
from app.ai.base import ChatMessage


def sse(*events: dict) -> bytes:
    return "".join(f"data: {json.dumps(e)}\n\n" for e in events).encode()


TEXT = sse(
    {"candidates": [{"content": {"parts": [{"text": "Hi "}]}}]},
    {"candidates": [{"content": {"parts": [{"text": "there"}]}}]},
)
TOOLS = [{"name": "set_alarm"}]


@pytest.fixture(autouse=True)
def reset_state(monkeypatch):
    monkeypatch.setattr(gemini, "_working", None)
    monkeypatch.setattr(gemini, "_blocked", {})


def run(handler, model="m1"):
    seen: list[dict] = []

    def wrapped(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        seen.append({"url": str(request.url), "body": body})
        return handler(request, body)

    provider = gemini.GeminiProvider("key", model, transport=httpx.MockTransport(wrapped))

    async def go():
        return [ev async for ev in provider.stream([ChatMessage("user", "hi")], "sys", TOOLS)]

    return asyncio.run(go()), seen


def ok(content=TEXT):
    return httpx.Response(200, content=content, headers={"content-type": "text/event-stream"})


def uses_search(body) -> bool:
    return "googleSearch" in body.get("tools", [{}])[0]


def test_search_and_functions_are_sent_together():
    events, seen = run(lambda req, body: ok())
    assert [e.text for e in events] == ["Hi ", "there"]
    assert len(seen) == 1
    tool = seen[0]["body"]["tools"][0]
    assert "googleSearch" in tool and tool["functionDeclarations"] == TOOLS
    assert seen[0]["body"]["toolConfig"] == {"includeServerSideToolInvocations": True}


def test_falls_back_to_functions_only_when_search_combo_is_rejected():
    def handler(req, body):
        if uses_search(body):
            return httpx.Response(400, json={"error": {"message": "unsupported tool combination"}})
        return ok()

    events, seen = run(handler)
    assert "".join(e.text for e in events) == "Hi there"
    assert not uses_search(seen[-1]["body"])
    assert gemini._working[1] is False

    # The next request goes straight to what worked.
    events, seen = run(handler)
    assert len(seen) == 1


def test_quota_error_on_web_search_falls_back_to_plain_chat():
    # Regression: web search can be refused with 429 (no search quota) while plain chat still works.
    def handler(req, body):
        if uses_search(body):
            return httpx.Response(429, json={"error": {"message": "Quota exceeded for grounding, limit: 0"}})
        return ok()

    events, seen = run(handler)
    assert "".join(e.text for e in events) == "Hi there"
    assert gemini._working[1] is False
    assert any(v > 0 for v in gemini._blocked.values())

    # Blocked combinations are skipped, so the next message is not slowed down by retries.
    events, seen = run(handler)
    assert len(seen) == 1 and not uses_search(seen[0]["body"])


def test_missing_model_moves_on_to_the_next_one():
    def handler(req, body):
        if "/m1:" in str(req.url):
            return httpx.Response(404, json={"error": {"message": "gone"}})
        return ok()

    events, seen = run(handler, model="m1")
    assert "".join(e.text for e in events) == "Hi there"
    assert "/m1:" in seen[0]["url"] and "/m1:" not in seen[-1]["url"]


def test_function_calls_are_parsed():
    call = sse({"candidates": [{"content": {"parts": [{"functionCall": {"name": "set_alarm", "args": {"hour": 7}}}]}}]})
    events, _ = run(lambda req, body: ok(call))
    assert events == [ToolCall("set_alarm", {"hour": 7})]


def test_real_errors_are_reported_with_googles_message():
    def handler(req, body):
        return httpx.Response(403, json={"error": {"message": "API key not valid"}})

    with pytest.raises(ProviderError, match="403.*API key not valid"):
        run(handler)


def test_rate_limit_everywhere_reports_googles_reason():
    def handler(req, body):
        return httpx.Response(429, json={"error": {"message": "Quota exceeded for model m1"}})

    with pytest.raises(ProviderError, match="rate-limiting.*Quota exceeded"):
        run(handler)
