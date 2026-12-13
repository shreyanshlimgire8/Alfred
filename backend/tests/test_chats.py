from uuid import uuid4

import pytest
from fastapi.testclient import TestClient

from app import main
from app.auth import AuthedUser, current_user
from app.config import Settings, get_settings


class FakeStore:
    """In-memory stand-in that also mimics ON DELETE CASCADE from conversations."""

    convs: dict = {}
    msgs: list = []

    def __init__(self, *args, **kwargs):
        pass

    async def aclose(self):
        pass

    async def list_conversations(self):
        return list(FakeStore.convs.values())

    async def rename_conversation(self, cid, title):
        c = FakeStore.convs.get(str(cid))
        if not c:
            return None
        c["title"] = title
        return dict(c)

    async def delete_conversation(self, cid):
        if FakeStore.convs.pop(str(cid), None) is None:
            return False
        FakeStore.msgs = [(c, m) for c, m in FakeStore.msgs if c != str(cid)]
        return True

    async def delete_all_conversations(self):
        n = len(FakeStore.convs)
        FakeStore.convs, FakeStore.msgs = {}, []
        return n


@pytest.fixture(autouse=True)
def setup(monkeypatch):
    FakeStore.convs = {"a": {"id": "a", "title": "One"}, "b": {"id": "b", "title": "Two"}}
    FakeStore.msgs = [("a", {"content": "x"}), ("b", {"content": "y"})]
    monkeypatch.setattr(main, "Store", FakeStore)
    main.app.dependency_overrides[get_settings] = lambda: Settings(
        _env_file=None, supabase_url="http://x", supabase_anon_key="k"
    )
    main.app.dependency_overrides[current_user] = lambda: AuthedUser(id="u1", email="a@b.c", token="t")
    yield
    main.app.dependency_overrides.clear()


client = lambda: TestClient(main.app)  # noqa: E731


def test_delete_one_chat_removes_its_messages_too():
    # The id must be a UUID for the route, so use real ones.
    a, b = str(uuid4()), str(uuid4())
    FakeStore.convs = {a: {"id": a, "title": "One"}, b: {"id": b, "title": "Two"}}
    FakeStore.msgs = [(a, {}), (a, {}), (b, {})]
    r = client().delete(f"/conversations/{a}")
    assert r.status_code == 200 and r.json() == {"deleted": 1}
    assert list(FakeStore.convs) == [b]
    assert len(FakeStore.msgs) == 1


def test_deleting_a_missing_chat_is_404_and_deleting_twice_is_safe():
    a = str(uuid4())
    FakeStore.convs = {a: {"id": a, "title": "One"}}
    assert client().delete(f"/conversations/{a}").status_code == 200
    assert client().delete(f"/conversations/{a}").status_code == 404
    assert client().delete("/conversations/not-a-uuid").status_code == 422


def test_delete_all_removes_everything_and_reports_the_count():
    r = client().delete("/conversations")
    assert r.json() == {"deleted": 2}
    assert FakeStore.convs == {} and FakeStore.msgs == []
    assert client().delete("/conversations").json() == {"deleted": 0}


def test_rename_cleans_whitespace_and_validates():
    a = str(uuid4())
    FakeStore.convs = {a: {"id": a, "title": "Old"}}
    r = client().patch(f"/conversations/{a}", json={"title": "  Trip   plan "})
    assert r.status_code == 200 and r.json()["title"] == "Trip plan"
    assert client().patch(f"/conversations/{a}", json={"title": ""}).status_code == 422
    assert client().patch(f"/conversations/{a}", json={"title": "x" * 81}).status_code == 422
    assert client().patch(f"/conversations/{uuid4()}", json={"title": "Nope"}).status_code == 404


def test_chat_management_requires_sign_in():
    main.app.dependency_overrides.pop(current_user)
    assert client().delete("/conversations").status_code == 401
    assert client().delete(f"/conversations/{uuid4()}").status_code == 401
    assert client().patch(f"/conversations/{uuid4()}", json={"title": "x"}).status_code == 401
