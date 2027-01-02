from functools import lru_cache

from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", extra="ignore")

    supabase_url: str
    supabase_anon_key: str
    ai_provider: str = "gemini"
    gemini_api_key: str = ""
    gemini_model: str = "gemini-3.5-flash-lite"
    # Web search for live answers (free key at app.tavily.com, no card). Without it Alfred cannot search.
    tavily_api_key: str = ""
    history_limit: int = 30
    # Extra people allowed to use this server, comma separated emails. The first account is always the owner.
    allowed_emails: str = ""
    # 0 = no limit. Each person normally runs their own backend, so the cap is off by default.
    daily_message_limit: int = 0


@lru_cache
def get_settings() -> Settings:
    return Settings()
