from contextvars import ContextVar
from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", extra="ignore")

    supabase_url: str
    supabase_anon_key: str = ""
    ai_provider: str = "gemini"
    gemini_api_key: str = ""
    gemini_model: str = "gemini-3.5-flash-lite"
    # Web search for live answers (free key at app.tavily.com, no card). Without it Alfred cannot search.
    tavily_api_key: str = ""
    history_limit: int = 30
    supabase_publishable_key: str = ""
    supabase_service_role_key: str = ""
    supabase_secret_key: str = ""
    postgres_url_non_pooling: str = ""
    # Extra people allowed to use this server, comma separated emails. The first account is always the owner.
    allowed_emails: str = ""
    # 0 = no limit. Each person normally runs their own backend, so the cap is off by default.
    daily_message_limit: int = 0


# AI keys the person typed into the app, for this request only.
KEYS: ContextVar[dict | None] = ContextVar("alfred_keys", default=None)


@lru_cache
def base_settings() -> Settings:
    settings = Settings()
    if not settings.supabase_anon_key:
        settings.supabase_anon_key = settings.supabase_publishable_key
    return settings


def get_settings() -> Settings:
    keys = KEYS.get()
    return base_settings().model_copy(update=keys) if keys else base_settings()


get_settings.cache_clear = base_settings.cache_clear
