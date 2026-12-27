import asyncio

from app import hints
from app.ai import HintedProvider
from app.ai.gemini import GeminiProvider


def _run(headers, monkeypatch):
    seen = {}

    async def fake(self, messages, system_prompt, tools=None, tool_handler=None):
        seen.update(prompt=system_prompt, tools=tools)
        return
        yield

    monkeypatch.setattr(GeminiProvider, "stream", fake)

    async def go():
        hints.read(headers)
        async for _ in HintedProvider("key", "gemini-3.5-flash-lite").stream([], "base", [{"name": "call"}]):
            pass

    asyncio.run(go())
    return seen


def test_notifications_turn_has_no_tools(monkeypatch):
    seen = _run({"x-alfred-phone": "Notifications%3A+hi", "x-alfred-read-only": "1"}, monkeypatch)
    assert "Notifications: hi" in seen["prompt"]
    assert seen["tools"] is None


def test_calendar_turn_keeps_tools(monkeypatch):
    seen = _run({"x-alfred-phone": "Calendar"}, monkeypatch)
    assert "<phone_data>" in seen["prompt"]
    assert seen["tools"]


def test_briefing_keeps_only_web_search(monkeypatch):
    seen = {}

    async def fake(self, messages, system_prompt, tools=None, tool_handler=None):
        seen.update(prompt=system_prompt, tools=tools)
        return
        yield

    monkeypatch.setattr(GeminiProvider, "stream", fake)

    async def go():
        hints.read({"x-alfred-phone": "%5Bbriefing%5D", "x-alfred-read-only": "1"})
        tools = [{"name": "call"}, {"name": "web_search"}]
        async for _ in HintedProvider("key", "gemini-3.5-flash-lite").stream([], "base", tools):
            pass

    asyncio.run(go())
    assert "daily briefing" in seen["prompt"]
    assert seen["tools"] == [{"name": "web_search"}]


def test_whatsapp_tool_is_marked_text_only(monkeypatch):
    seen = {}

    async def fake(self, messages, system_prompt, tools=None, tool_handler=None):
        seen.update(tools=tools)
        return
        yield

    monkeypatch.setattr(GeminiProvider, "stream", fake)

    async def go():
        hints.read({})
        tools = [{"name": "whatsapp_message", "description": "Send."}]
        async for _ in HintedProvider("key", "gemini-3.5-flash-lite").stream([], "base", tools):
            pass

    asyncio.run(go())
    assert "Audio message to" in seen["tools"][0]["description"]
