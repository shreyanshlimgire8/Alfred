import asyncio
import json

import httpx
import pytest

from app.ai import ProviderError, Status, TextDelta, ToolCall, gemini
from app.ai.base import ChatMessage


def sse(*events: dict) -> bytes:
    return "".join(f"data: {json.dumps(e)}\n\n" for e in events).encode()


def parts(*ps: dict) -> dict:
    return {"candidates": [{"content": {"parts": list(ps)}}]}


TEXT = sse(parts({"text": "Hi "}), parts({"text": "there"}))
TOOLS = [{"name": "set_alarm"}, {"name": "web_search"}]


@pytest.fixture(autouse=True)
def reset_state(monkeypatch):
    monkeypatch.setattr(gemini, "_blocked", {})


def run(handler, model="m1", tool_handler=None):
    seen: list[dict] = []

    def wrapped(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        seen.append({"url": str(request.url), "body": body})
        return handler(request, body)

    provider = gemini.GeminiProvider("key", model, transport=httpx.MockTransport(wrapped))

    async def go():
        return [ev async for ev in provider.stream([ChatMessage("user", "hi")], "sys", TOOLS, tool_handler)]

    return asyncio.run(go()), seen


def ok(content=TEXT):
    return httpx.Response(200, content=content, headers={"content-type": "text/event-stream"})


def test_plain_chat_is_one_request_with_function_declarations_only():
    events, seen = run(lambda req, body: ok())
    assert [e.text for e in events] == ["Hi ", "there"]
    assert len(seen) == 1
    assert seen[0]["body"]["tools"] == [{"functionDeclarations": TOOLS}]


def test_missing_model_moves_on_to_the_next_one():
    def handler(req, body):
        if "/m1:" in str(req.url):
            return httpx.Response(404, json={"error": {"message": "gone"}})
        return ok()

    events, seen = run(handler, model="m1")
    assert "".join(e.text for e in events) == "Hi there"
    assert "/m1:" in seen[0]["url"] and "/m1:" not in seen[-1]["url"]


def test_quota_on_one_model_falls_back_and_is_remembered():
    def handler(req, body):
        if "/m1:" in str(req.url):
            return httpx.Response(429, json={"error": {"message": "Quota exceeded for m1"}})
        return ok()

    events, seen = run(handler, model="m1")
    assert "".join(e.text for e in events) == "Hi there"
    assert len(seen) == 2

    # m1 is skipped for a while, so the next message goes straight to a working model.
    events, seen = run(handler, model="m1")
    assert len(seen) == 1 and "/m1:" not in seen[0]["url"]


def test_rate_limit_everywhere_reports_googles_reason():
    def handler(req, body):
        return httpx.Response(429, json={"error": {"message": "Quota exceeded for model"}})

    with pytest.raises(ProviderError, match="rate-limiting.*Quota exceeded"):
        run(handler)


def test_real_errors_are_reported_with_googles_message():
    def handler(req, body):
        return httpx.Response(403, json={"error": {"message": "API key not valid"}})

    with pytest.raises(ProviderError, match="403.*API key not valid"):
        run(handler)


def test_phone_actions_are_yielded_without_a_second_request():
    call = sse(parts({"functionCall": {"name": "set_alarm", "args": {"hour": 7}}, "thoughtSignature": "s"}))
    events, seen = run(lambda req, body: ok(call), tool_handler=lambda n, a: None)
    assert events == [ToolCall("set_alarm", {"hour": 7})]
    assert len(seen) == 1


def test_web_search_results_go_back_to_the_model_with_its_thought_signature():
    first = sse(parts({"functionCall": {"name": "web_search", "args": {"query": "weather pune"}}, "thoughtSignature": "SIG1"}))
    second = sse(parts({"text": "It is 28 degrees and sunny."}))
    replies = [first, second]
    handled = []

    async def tool_handler(name, args):
        handled.append((name, args))
        return {"answer": "28C and sunny"}

    events, seen = run(lambda req, body: ok(replies.pop(0)), tool_handler=tool_handler)

    assert handled == [("web_search", {"query": "weather pune"})]
    assert events == [Status("Searching the web..."), TextDelta("It is 28 degrees and sunny.")]
    assert len(seen) == 2
    assert seen[0]["url"] == seen[1]["url"]  # signatures only work with the model that produced them

    contents = seen[1]["body"]["contents"]
    assert contents[1]["role"] == "model"
    assert contents[1]["parts"][0]["thoughtSignature"] == "SIG1"
    assert contents[2]["role"] == "user"
    assert contents[2]["parts"][0]["functionResponse"] == {"name": "web_search", "response": {"answer": "28C and sunny"}}


def test_search_and_action_in_one_reply_answers_both_calls():
    first = sse(
        parts(
            {"functionCall": {"name": "web_search", "args": {"query": "x"}}, "thoughtSignature": "A"},
            {"functionCall": {"name": "set_alarm", "args": {"hour": 6, "minute": 0}}},
        )
    )
    replies = [first, sse(parts({"text": "Done."}))]

    async def tool_handler(name, args):
        return {"answer": "ok"}

    events, seen = run(lambda req, body: ok(replies.pop(0)), tool_handler=tool_handler)
    assert ToolCall("set_alarm", {"hour": 6, "minute": 0}) in events
    assert sum(isinstance(e, ToolCall) for e in events) == 1  # the alarm is not repeated on step two
    responses = seen[1]["body"]["contents"][2]["parts"]
    assert [r["functionResponse"]["name"] for r in responses] == ["web_search", "set_alarm"]


def test_a_failing_search_tool_does_not_break_the_reply():
    first = sse(parts({"functionCall": {"name": "web_search", "args": {"query": "x"}}}))
    replies = [first, sse(parts({"text": "I could not look that up."}))]

    async def tool_handler(name, args):
        raise RuntimeError("boom")

    events, seen = run(lambda req, body: ok(replies.pop(0)), tool_handler=tool_handler)
    assert events[-1] == TextDelta("I could not look that up.")
    assert seen[1]["body"]["contents"][2]["parts"][0]["functionResponse"]["response"] == {
        "error": "the tool failed"
    }
