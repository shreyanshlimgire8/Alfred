from fastapi.testclient import TestClient

from app import main
from app.config import Settings, get_settings


def test_config_exposes_only_public_values():
    main.app.dependency_overrides[get_settings] = lambda: Settings(
        _env_file=None,
        supabase_url="https://p.supabase.co/",
        supabase_anon_key="anon",
        gemini_api_key="secret",
    )
    try:
        body = TestClient(main.app).get("/config").json()
    finally:
        main.app.dependency_overrides.clear()
    assert body == {"supabase_url": "https://p.supabase.co", "supabase_anon_key": "anon"}


def test_rate_limit_is_off_by_default():
    for _ in range(500):
        main.check_rate_limit("someone", 0)
