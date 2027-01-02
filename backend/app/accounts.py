"""Invitation-only accounts."""

import httpx
from fastapi import APIRouter, Depends, HTTPException
from pydantic import BaseModel, Field

from .auth import AuthedUser, current_user
from .config import Settings, get_settings

router = APIRouter()


class SignUpIn(BaseModel):
    email: str = Field(min_length=3, max_length=200)
    password: str = Field(min_length=6, max_length=200)


@router.post("/signup")
async def signup(body: SignUpIn, settings: Settings = Depends(get_settings)):
    """Creates a ready-to-use account. The database refuses anyone who was not invited."""
    key = settings.supabase_service_role_key or settings.supabase_secret_key
    if not key:
        raise HTTPException(status_code=501, detail="Sign up in the app instead")
    async with httpx.AsyncClient(timeout=20) as client:
        r = await client.post(
            f"{settings.supabase_url.rstrip('/')}/auth/v1/admin/users",
            headers={"apikey": key, "Authorization": f"Bearer {key}"},
            json={"email": body.email.strip(), "password": body.password, "email_confirm": True},
        )
    if r.status_code == 422:
        raise HTTPException(status_code=409, detail="That account already exists. Sign in instead.")
    if r.status_code >= 400:
        raise HTTPException(status_code=403, detail="Sign up is by invitation. Ask the owner to invite your email.")
    return {"ok": True}


class InviteIn(BaseModel):
    action: str = Field(pattern=r"^(list|add|remove)$")
    email: str = Field(default="", max_length=200)


@router.post("/invites")
async def invites(
    body: InviteIn,
    user: AuthedUser = Depends(current_user),
    settings: Settings = Depends(get_settings),
):
    base = f"{settings.supabase_url.rstrip('/')}/rest/v1/rpc"
    headers = {"apikey": settings.supabase_anon_key, "Authorization": f"Bearer {user.token}"}
    async with httpx.AsyncClient(timeout=20) as client:
        if body.action != "list":
            r = await client.post(f"{base}/{body.action}_invite", headers=headers, json={"p_email": body.email})
            if r.status_code >= 400:
                raise HTTPException(status_code=403, detail="Only the owner can do that")
        r = await client.post(f"{base}/list_invites", headers=headers, json={})
    if r.status_code >= 400:
        raise HTTPException(status_code=403, detail="Only the owner can do that")
    return {"emails": r.json()}
