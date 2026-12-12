import pytest

from app.actions import validate_action


@pytest.mark.parametrize(
    "name,args",
    [
        ("set_alarm", {"hour": 24, "minute": 0}),
        ("set_alarm", {"hour": "x", "minute": 0}),
        ("set_timer", {"seconds": 0}),
        ("call", {}),
        ("call", {"phone_number": "abc"}),
        ("send_sms", {"phone_number": "+91 98765 43210"}),  # missing message
        ("send_sms", {"message": "hi"}),  # missing who
        ("open_url", {"url": "javascript:alert(1)"}),
        ("open_url", {"url": "file:///etc/passwd"}),
        ("add_calendar_event", {"title": "x", "start": "tomorrow"}),
        ("web_search", {"query": "retired tool"}),
        ("nope", {}),
    ],
)
def test_invalid_actions_are_rejected(name, args):
    assert validate_action(name, args) is None


def test_valid_actions_have_server_built_summaries():
    a = validate_action("set_timer", {"seconds": 330, "label": "tea"})
    assert a["summary"] == "Start a 5 min 30 s timer (tea)"
    b = validate_action("add_calendar_event", {"title": "Dentist", "start": "2026-12-12T16:00:00"})
    assert b["args"]["start"] == "2026-12-12T16:00"
    c = validate_action("open_url", {"url": "https://example.com/x"})
    assert c["summary"] == "Open https://example.com/x"
    d = validate_action("set_alarm", {"hour": 7.0, "minute": "5"})
    assert d["args"] == {"hour": 7, "minute": 5}


def test_calls_and_texts_can_target_a_contact_name():
    c = validate_action("call", {"contact_name": "  Mom "})
    assert c["args"] == {"contact_name": "Mom"}
    assert c["summary"] == "Call Mom"
    t = validate_action("send_sms", {"contact_name": "Dad", "message": "On my way"})
    assert t["summary"] == 'Text Dad: "On my way"'
    n = validate_action("call", {"phone_number": "+91 98765 43210"})
    assert n["summary"] == "Call +91 98765 43210"
