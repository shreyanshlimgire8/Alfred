from datetime import date
from uuid import UUID

from fastapi import Depends, FastAPI, HTTPException
from pydantic import BaseModel, Field

from .ai import ChatMessage, ProviderError, get_provider
from .auth import AuthedUser, current_user
from .config import Settings, get_settings
from .db import Store

app = FastAPI(title="Averin API", version="0.2.0")

DEFAULT_BOT_NAME = "Averin"

# user_id -> (day, count). In-memory and per-instance; only used when daily_message_limit > 0.
_usage: dict[str, tuple[date, int]] = {}


class ProfileIn(BaseModel):
    bot_name: str = Field(default=DEFAULT_BOT_NAME, min_length=1, max_length=40)
    instructions: str = Field(default="", max_length=2000)


class ChatRequest(BaseModel):
    conversation_id: UUID | None = None
    message: str = Field(min_length=1, max_length=8000)


def build_system_prompt(profile: dict) -> str:
    name = profile.get("bot_name") or DEFAULT_BOT_NAME
    prompt = f"You are {name}, a personal AI assistant. Be helpful, honest and concise."
    extra = (profile.get("instructions") or "").strip()
    if extra:
        prompt += f"\n\nThe user has customised you with these instructions:\n{extra}"
    return prompt


def check_rate_limit(user_id: str, limit: int) -> None:
    if limit <= 0:
        return
    today = date.today()
    day, count = _usage.get(user_id, (today, 0))
    if day != today:
        day, count = today, 0
    if count >= limit:
        raise HTTPException(status_code=429, detail="Daily message limit reached. Try again tomorrow.")
    _usage[user_id] = (day, count + 1)


def make_title(message: str) -> str:
    title = " ".join(message.split())
    return title[:40] + ("..." if len(title) > 40 else "")


@app.get("/health")
async def health():
    return {"status": "ok"}


@app.get("/config")
async def public_config(settings: Settings = Depends(get_settings)):
    """Public connection details the app needs. The Supabase anon key is public by design."""
    return {
        "supabase_url": settings.supabase_url.rstrip("/"),
        "supabase_anon_key": settings.supabase_anon_key,
    }


@app.get("/profile")
async def get_profile(user: AuthedUser = Depends(current_user), settings: Settings = Depends(get_settings)):
    return await Store(settings, user.token, user.id).get_profile()


@app.put("/profile")
async def put_profile(
    body: ProfileIn,
    user: AuthedUser = Depends(current_user),
    settings: Settings = Depends(get_settings),
):
    return await Store(settings, user.token, user.id).save_profile(body.bot_name.strip(), body.instructions.strip())


@app.get("/conversations")
async def conversations(user: AuthedUser = Depends(current_user), settings: Settings = Depends(get_settings)):
    return await Store(settings, user.token, user.id).list_conversations()


@app.get("/conversations/{cid}/messages")
async def conversation_messages(
    cid: UUID,
    user: AuthedUser = Depends(current_user),
    settings: Settings = Depends(get_settings),
):
    return await Store(settings, user.token, user.id).list_messages(cid)


@app.post("/chat")
async def chat(
    req: ChatRequest,
    user: AuthedUser = Depends(current_user),
    settings: Settings = Depends(get_settings),
):
    store = Store(settings, user.token, user.id)

    if req.conversation_id:
        conv = await store.get_conversation(req.conversation_id)
        if not conv:
            raise HTTPException(status_code=404, detail="Conversation not found")
    else:
        conv = await store.create_conversation(make_title(req.message))

    check_rate_limit(user.id, settings.daily_message_limit)

    await store.add_message(conv["id"], "user", req.message)
    history = await store.recent_messages(conv["id"], settings.history_limit)
    profile = await store.get_profile()

    try:
        provider = get_provider(settings)
        reply = await provider.generate(
            [ChatMessage(role=m["role"], content=m["content"]) for m in history],
            build_system_prompt(profile),
        )
    except ProviderError as e:
        raise HTTPException(status_code=502, detail=str(e))

    saved = await store.add_message(conv["id"], "assistant", reply)
    await store.touch_conversation(conv["id"])
    return {
        "conversation_id": conv["id"],
        "title": conv["title"],
        "message": {
            "id": saved.get("id", ""),
            "role": "assistant",
            "content": reply,
            "created_at": saved.get("created_at", ""),
        },
    }
