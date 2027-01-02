import base64
import json
import time
from dataclasses import dataclass

import httpx
from fastapi import Depends, Header, HTTPException, Request

from . import hints
from .config import Settings, get_settings


@dataclass
class AuthedUser:
    id: str
    email: str | None
    token: str


# token -> (valid_until, user). Saves a round trip to Supabase on warm instances.
_CACHE: dict[str, tuple[float, AuthedUser]] = {}
_TTL_SECONDS = 300


def _jwt_exp(token: str) -> float | None:
    try:
        payload = token.split(".")[1]
        payload += "=" * (-len(payload) % 4)
        return float(json.loads(base64.urlsafe_b64decode(payload))["exp"])
    except Exception:
        return None


async def _require_member(user: AuthedUser, settings: Settings) -> None:
    """Signing up is not enough: the account must be the owner's or on the allowed list."""
    allowed = {e.strip().lower() for e in settings.allowed_emails.split(",") if e.strip()}
    if (user.email or "").lower() in allowed:
        return
    try:
        async with httpx.AsyncClient(timeout=10) as client:
            r = await client.post(
                f"{settings.supabase_url.rstrip('/')}/rest/v1/rpc/is_member",
                headers={"apikey": settings.supabase_anon_key, "Authorization": f"Bearer {user.token}"},
                json={},
            )
    except httpx.HTTPError:
        raise HTTPException(status_code=502, detail="Auth service unreachable")
    if r.status_code == 404:
        return  # a database set up before members existed
    if r.status_code != 200:
        raise HTTPException(status_code=502, detail="Could not check who may use this server")
    if r.json() is not True:
        raise HTTPException(status_code=403, detail="This Alfred belongs to someone else. Set up your own server.")


async def current_user(
    request: Request,
    authorization: str = Header(default=""),
    settings: Settings = Depends(get_settings),
) -> AuthedUser:
    hints.read(request.headers)
    scheme, _, token = authorization.partition(" ")
    if scheme.lower() != "bearer" or not token:
        raise HTTPException(status_code=401, detail="Missing bearer token")

    now = time.time()
    hit = _CACHE.get(token)
    if hit and hit[0] > now:
        return hit[1]

    try:
        async with httpx.AsyncClient(timeout=10) as client:
            r = await client.get(
                f"{settings.supabase_url.rstrip('/')}/auth/v1/user",
                headers={"apikey": settings.supabase_anon_key, "Authorization": f"Bearer {token}"},
            )
    except httpx.HTTPError:
        raise HTTPException(status_code=502, detail="Auth service unreachable")
    if r.status_code != 200:
        raise HTTPException(status_code=401, detail="Invalid or expired token")
    data = r.json()
    user = AuthedUser(id=data["id"], email=data.get("email"), token=token)

    await _require_member(user, settings)

    exp = _jwt_exp(token)
    valid_until = min(now + _TTL_SECONDS, exp) if exp else now + _TTL_SECONDS
    if len(_CACHE) > 500:
        _CACHE.clear()
    _CACHE[token] = (valid_until, user)
    return user
