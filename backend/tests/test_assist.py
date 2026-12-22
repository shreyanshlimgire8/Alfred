import asyncio
import base64
import json

import httpx
import pytest
from fastapi.testclient import TestClient

from app import assist, main
from app.actions import validate_action
from app.ai import ProviderError, gemini
from app.auth import AuthedUser, current_user
from app.config import Settings, get_settings

AUDIO = base64.b64encode(b"RIFF" + b"\x00" * 400).decode()


class FakeProvider:
    reply = "hello there"
    error = None
    calls: list = []

    async def generate(self, parts, system_prompt, json_mode=False, max_tokens=1024):
        FakeProvider.calls.append({"parts": parts, "system": system_prompt, "json": json_mode})
        if FakeProvider.error:
            raise FakeProvider.error
        return FakeProvider.reply


@pytest.fixture(autouse=True)
def setup(monkeypatch):
    FakeProvider.reply, FakeProvider.error, FakeProvider.calls = "hello there", None, []
    monkeypatch.setattr(assist, "get_provider", lambda s: FakeProvider())
    main.app.dependency_overrides[get_settings] = lambda: Settings(
        _env_file=None, supabase_url="http://x", supabase_anon_key="k"
    )
    yield
    main.app.dependency_overrides.clear()


def client() -> TestClient:
    main.app.dependency_overrides[current_user] = lambda: AuthedUser(id="u1", email=None, token="t")
    return TestClient(main.app)


# ---- /transcribe ----------------------------------------------------------------------------

def test_transcribe_requires_auth():
    r = TestClient(main.app).post("/transcribe", json={"audio_base64": AUDIO})
    assert r.status_code == 401


def test_transcribe_returns_text_and_sends_audio_with_hint():
    r = client().post("/transcribe", json={"audio_base64": AUDIO, "hint": "Shreyansh, WhatsApp"})
    assert r.status_code == 200 and r.json() == {"text": "hello there"}
    call = FakeProvider.calls[0]
    assert call["parts"][1]["inlineData"] == {"mimeType": "audio/wav", "data": AUDIO}
    assert "Shreyansh, WhatsApp" in call["system"]
    assert "never censor" in call["system"]


def test_transcribe_silence_becomes_empty():
    FakeProvider.reply = "[Silence]"
    assert client().post("/transcribe", json={"audio_base64": AUDIO}).json() == {"text": ""}


def test_transcribe_rejects_bad_base64_and_bad_type():
    assert client().post("/transcribe", json={"audio_base64": "!" * 200}).status_code == 400
    r = client().post("/transcribe", json={"audio_base64": AUDIO, "mime_type": "video/mp4"})
    assert r.status_code == 422


def test_transcribe_provider_error_is_502():
    FakeProvider.error = ProviderError("rate limited")
    r = client().post("/transcribe", json={"audio_base64": AUDIO})
    assert r.status_code == 502 and r.json()["detail"] == "rate limited"


# ---- /agent/step ----------------------------------------------------------------------------

def step(body=None):
    return client().post("/agent/step", json={"goal": "open settings", "screen": "[1] button 'Go'", **(body or {})})


def test_agent_step_returns_validated_action_and_uses_json_mode():
    FakeProvider.reply = '{"type":"tap","id":"3"}'
    r = step({"history": ["opened app"], "apps": ["WhatsApp"]})
    assert r.json() == {"action": {"type": "tap", "id": 3}}
    call = FakeProvider.calls[0]
    assert call["json"] is True
    text = call["parts"][0]["text"]
    assert "Goal: open settings" in text and "WhatsApp" in text and "opened app" in text


@pytest.mark.parametrize(
    "raw,expected",
    [
        ('{"type":"scroll","direction":"down"}', {"type": "scroll", "direction": "down"}),
        ('{"type":"type","text":"hi","id":2}', {"type": "type", "text": "hi", "id": 2}),
        ('{"type":"open_app","app_name":"Spotify"}', {"type": "open_app", "app_name": "Spotify"}),
        ('{"type":"back"}', {"type": "back"}),
        ('{"type":"done","message":"All set"}', {"type": "done", "message": "All set"}),
        ('```json\n{"type":"home"}\n```', {"type": "home"}),
        ('[{"type":"wait"}]', {"type": "wait"}),
        ('{"type":"tap","text":"Send"}', {"type": "tap", "text": "Send"}),
    ],
)
def test_parse_step_accepts(raw, expected):
    assert assist.parse_step(raw) == expected


@pytest.mark.parametrize(
    "raw",
    ["not json", '{"type":"format_disk"}', '{"type":"scroll","direction":"left"}', '{"type":"tap"}',
     '{"type":"tap","id":true}', '{"type":"type","text":""}', '{"type":"open_app"}', "42"],
)
def test_parse_step_rejects(raw):
    assert assist.parse_step(raw) is None


def test_agent_step_bad_answer_becomes_fail():
    FakeProvider.reply = "banana"
    action = step().json()["action"]
    assert action["type"] == "fail"


def test_agent_step_limit_and_provider_error():
    assert step({"step": 40}).json()["action"]["type"] == "fail"
    assert FakeProvider.calls == []
    FakeProvider.error = ProviderError("down")
    assert step().status_code == 502


def test_agent_step_requires_auth():
    assert TestClient(main.app).post("/agent/step", json={"goal": "x"}).status_code == 401


# ---- new actions ----------------------------------------------------------------------------

def test_new_actions_validate():
    assert validate_action("open_app", {"app_name": " Spotify "})["args"] == {"app_name": "Spotify"}
    w = validate_action("whatsapp_message", {"contact_name": "Mom", "message": "On my way"})
    assert w["args"] == {"contact_name": "Mom", "message": "On my way"} and "WhatsApp Mom" in w["summary"]
    assert validate_action("phone_task", {"goal": "Turn on dark mode"})["summary"].startswith("Phone task")
    assert validate_action("whatsapp_message", {"message": "hi"}) is None
    assert validate_action("open_app", {}) is None
    assert validate_action("phone_task", {"goal": "x" * 301}) is None


# ---- Gemini: safety settings and generate() ---------------------------------------------------

def gem(handler):
    seen = []

    def wrapped(request: httpx.Request):
        seen.append({"url": str(request.url), "body": json.loads(request.content)})
        return handler(request)

    p = gemini.GeminiProvider("key", "m1", transport=httpx.MockTransport(wrapped))
    return p, seen


def test_generate_sends_safety_off_json_mode_and_returns_text(monkeypatch):
    monkeypatch.setattr(gemini, "_blocked", {})
    body = {"candidates": [{"content": {"parts": [{"text": "a"}, {"text": "b", "thought": True}, {"text": "c"}]}}]}
    p, seen = gem(lambda req: httpx.Response(200, json=body))
    out = asyncio.run(p.generate([{"text": "x"}], "sys", json_mode=True))
    assert out == "ac"
    sent = seen[0]["body"]
    assert seen[0]["url"].endswith("/models/m1:generateContent")
    assert sent["generationConfig"]["responseMimeType"] == "application/json"
    assert {s["threshold"] for s in sent["safetySettings"]} == {"BLOCK_NONE"}
    assert len(sent["safetySettings"]) == 5


def test_generate_falls_back_when_model_missing(monkeypatch):
    monkeypatch.setattr(gemini, "_blocked", {})

    def handler(req):
        if "/models/m1:" in str(req.url):
            return httpx.Response(404, json={"error": {"message": "gone"}})
        return httpx.Response(200, json={"candidates": [{"content": {"parts": [{"text": "ok"}]}}]})

    p, seen = gem(handler)
    assert asyncio.run(p.generate([{"text": "x"}], "sys")) == "ok"
    assert len(seen) == 2


def test_generate_rate_limit_everywhere_raises(monkeypatch):
    monkeypatch.setattr(gemini, "_blocked", {})
    p, _ = gem(lambda req: httpx.Response(429, json={}))
    with pytest.raises(ProviderError):
        asyncio.run(p.generate([{"text": "x"}], "sys"))


def test_streaming_payload_has_safety_settings(monkeypatch):
    monkeypatch.setattr(gemini, "_blocked", {})
    payload = gemini.GeminiProvider._payload([], "sys", None)
    assert len(payload["safetySettings"]) == 5
