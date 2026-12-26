from app.main import app


def test_see_route_exists():
    assert "/see" in app.openapi()["paths"]
    assert "post" in app.openapi()["paths"]["/see"]
