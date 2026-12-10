from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

from app import main
from app.auth import AuthedUser, current_user
from app.config import Settings, get_settings


class FakeStore:
    convs: dict = {}
    msgs: list = []
    profile: dict = {"bot_name": "Averin", "instructions": ""}

    def __init__(self, *args, **kwargs):
        pass

    async def get_profile(self):
        return dict(FakeStore.profile)

    async def save_profile(self, bot_name, instructions):
        FakeStore.profile = {"bot_name": bot_name, "instructions": instructions}
        return dict(FakeStore.profile)

    async def create_conversation(self, title):
        c = {"id": str(uuid4()), "title": title}
        FakeStore.convs[c["id"]] = c
        return c

    async def get_conversation(self, cid):
        return FakeStore.convs.get(str(cid))

    async def add_message(self, cid, role, content):
        m = {"id": str(uuid4()), "role": role, "content": content, "created_at": "now"}
        FakeStore.msgs.append((str(cid), m))
        return m

    async def recent_messages(self, cid, limit):
        return [m for c, m in FakeStore.msgs if c == str(cid)][-limit:]

    async def touch_conversation(self, cid):
        pass


class FakeProvider:
    last_system = ""

    async def generate(self, messages, system_prompt):
        FakeProvider.last_system = system_prompt
        return f"echo: {messages[-1].content}"


@pytest.fixture(autouse=True)
def setup(monkeypatch):
    FakeStore.convs, FakeStore.msgs = {}, []
    FakeStore.profile = {"bot_name": "Averin", "instructions": ""}
    main._usage.clear()
    monkeypatch.setattr(main, "Store", FakeStore)
    monkeypatch.setattr(main, "get_provider", lambda s: FakeProvider())
    main.app.dependency_overrides[get_settings] = lambda: Settings(
        _env_file=None, supabase_url="http://x", supabase_anon_key="k", daily_message_limit=3
    )
    yield
    main.app.dependency_overrides.clear()


def authed_client() -> TestClient:
    main.app.dependency_overrides[current_user] = lambda: AuthedUser(id="u1", email="a@b.c", token="t")
    return TestClient(main.app)


def test_health():
    assert TestClient(main.app).get("/health").json() == {"status": "ok"}


def test_chat_requires_auth():
    assert TestClient(main.app).post("/chat", json={"message": "hi"}).status_code == 401


def test_chat_creates_then_continues_conversation():
    c = authed_client()
    first = c.post("/chat", json={"message": "hello"}).json()
    assert first["message"]["content"] == "echo: hello"
    second = c.post("/chat", json={"conversation_id": first["conversation_id"], "message": "again"}).json()
    assert second["conversation_id"] == first["conversation_id"]


def test_custom_profile_shapes_system_prompt():
    c = authed_client()
    assert c.put("/profile", json={"bot_name": "Jarvis", "instructions": "Reply in Hinglish"}).status_code == 200
    c.post("/chat", json={"message": "hi"})
    assert "Jarvis" in FakeProvider.last_system
    assert "Reply in Hinglish" in FakeProvider.last_system


def test_daily_limit():
    c = authed_client()
    for _ in range(3):
        assert c.post("/chat", json={"message": "x"}).status_code == 200
    assert c.post("/chat", json={"message": "x"}).status_code == 429
