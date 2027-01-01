from datetime import datetime, timezone
from urllib.parse import quote
from uuid import UUID

import httpx
from fastapi import HTTPException

from .config import Settings


class Store:
    """Supabase PostgREST access as the signed-in user, so row-level security applies.

    One HTTP client per request, so the TLS connection is reused across calls.
    Call aclose() when done.
    """

    def __init__(self, settings: Settings, token: str, user_id: str):
        self.base = f"{settings.supabase_url.rstrip('/')}/rest/v1"
        self.user_id = user_id
        self.headers = {
            "apikey": settings.supabase_anon_key,
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json",
        }
        self._client = httpx.AsyncClient(timeout=15)

    async def aclose(self) -> None:
        await self._client.aclose()

    async def _request(self, method: str, path: str, *, json=None, prefer: str | None = None):
        headers = dict(self.headers)
        if prefer:
            headers["Prefer"] = prefer
        try:
            r = await self._client.request(method, f"{self.base}{path}", headers=headers, json=json)
        except httpx.HTTPError:
            raise HTTPException(status_code=502, detail="Database unreachable")
        if r.status_code >= 400:
            raise HTTPException(status_code=502, detail="Database error")
        return r.json() if r.content else None

    async def get_profile(self) -> dict:
        rows = await self._request("GET", "/bot_profiles?select=bot_name,instructions")
        return rows[0] if rows else {"bot_name": "Alfred", "instructions": ""}

    async def save_profile(self, bot_name: str, instructions: str) -> dict:
        rows = await self._request(
            "POST",
            "/bot_profiles?on_conflict=user_id",
            json={
                "user_id": self.user_id,
                "bot_name": bot_name,
                "instructions": instructions,
                "updated_at": datetime.now(timezone.utc).isoformat(),
            },
            prefer="resolution=merge-duplicates,return=representation",
        )
        return {"bot_name": rows[0]["bot_name"], "instructions": rows[0]["instructions"]}

    async def create_conversation(self, title: str) -> dict:
        rows = await self._request(
            "POST", "/conversations", json={"title": title}, prefer="return=representation"
        )
        return rows[0]

    async def get_conversation(self, cid: UUID) -> dict | None:
        rows = await self._request("GET", f"/conversations?id=eq.{cid}&select=id,title")
        return rows[0] if rows else None

    async def list_conversations(self) -> list[dict]:
        return await self._request(
            "GET", "/conversations?select=id,title,updated_at&order=updated_at.desc&limit=100"
        )

    async def rename_conversation(self, cid: UUID, title: str) -> dict | None:
        rows = await self._request(
            "PATCH",
            f"/conversations?id=eq.{cid}&select=id,title",
            json={"title": title},
            prefer="return=representation",
        )
        return rows[0] if rows else None

    async def delete_conversation(self, cid: UUID) -> bool:
        """Hard delete. Messages and logged actions go with it (ON DELETE CASCADE)."""
        rows = await self._request(
            "DELETE", f"/conversations?id=eq.{cid}&select=id", prefer="return=representation"
        )
        return bool(rows)

    async def delete_all_conversations(self) -> int:
        rows = await self._request(
            "DELETE",
            f"/conversations?user_id=eq.{self.user_id}&select=id",
            prefer="return=representation",
        )
        return len(rows or [])

    async def list_messages(self, cid: UUID) -> list[dict]:
        return await self._request(
            "GET",
            f"/messages?conversation_id=eq.{cid}"
            "&select=id,role,content,created_at,actions(id,name,args,summary,status)"
            "&order=created_at.asc&limit=500",
        )

    async def recent_messages(self, cid: UUID, limit: int, before: str | None = None) -> list[dict]:
        older = f"&created_at=lt.{quote(before)}" if before else ""
        rows = await self._request(
            "GET",
            f"/messages?conversation_id=eq.{cid}{older}&select=role,content&order=created_at.desc&limit={int(limit)}",
        )
        return list(reversed(rows))

    async def cut_point(self, cid: UUID, message_id: UUID) -> str | None:
        """When the exchange holding this message started: its question, if it is a reply."""
        rows = await self._request(
            "GET", f"/messages?conversation_id=eq.{cid}&id=eq.{message_id}&select=role,created_at"
        )
        if not rows:
            return None
        if rows[0]["role"] == "user":
            return rows[0]["created_at"]
        asked = await self._request(
            "GET",
            f"/messages?conversation_id=eq.{cid}&role=eq.user&created_at=lt.{quote(rows[0]['created_at'])}"
            "&select=created_at&order=created_at.desc&limit=1",
        )
        return asked[0]["created_at"] if asked else rows[0]["created_at"]

    async def delete_between(self, cid: UUID, start: str, end: str) -> None:
        await self._request(
            "DELETE",
            f"/messages?conversation_id=eq.{cid}&created_at=gte.{quote(start)}&created_at=lt.{quote(end)}",
        )

    async def search_messages(self, words: str) -> list[dict]:
        pattern = quote(f"*{words}*", safe="*")
        return await self._request(
            "GET",
            f"/messages?content=ilike.{pattern}&select=role,content,created_at&order=created_at.desc&limit=12",
        )

    async def add_messages(self, rows: list[dict]) -> list[dict]:
        return await self._request("POST", "/messages", json=rows, prefer="return=representation")

    async def add_actions(self, rows: list[dict]) -> list[dict]:
        return await self._request("POST", "/actions", json=rows, prefer="return=representation")

    async def set_action_status(self, action_id: UUID, status: str) -> dict | None:
        """Only moves an action out of 'proposed'. Returns None if it was already decided."""
        rows = await self._request(
            "PATCH",
            f"/actions?id=eq.{action_id}&status=eq.proposed",
            json={"status": status, "decided_at": datetime.now(timezone.utc).isoformat()},
            prefer="return=representation",
        )
        return rows[0] if rows else None
