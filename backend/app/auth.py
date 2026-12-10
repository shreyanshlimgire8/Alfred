from dataclasses import dataclass

import httpx
from fastapi import Depends, Header, HTTPException

from .config import Settings, get_settings


@dataclass
class AuthedUser:
    id: str
    email: str | None
    token: str


async def current_user(
    authorization: str = Header(default=""),
    settings: Settings = Depends(get_settings),
) -> AuthedUser:
    scheme, _, token = authorization.partition(" ")
    if scheme.lower() != "bearer" or not token:
        raise HTTPException(status_code=401, detail="Missing bearer token")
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
    return AuthedUser(id=data["id"], email=data.get("email"), token=token)
