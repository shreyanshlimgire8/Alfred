import pytest

from app import assist

from test_assist import FakeProvider, setup, step  # noqa: F401


@pytest.mark.parametrize(
    "raw,expected",
    [
        ('{"type":"enter"}', {"type": "enter"}),
        ('{"type":"long_press","id":"4"}', {"type": "long_press", "id": 4}),
        (
            '{"type":"ask","question":"Which Sam?","options":["Sam A","Sam B"," "]}',
            {"type": "ask", "question": "Which Sam?", "options": ["Sam A", "Sam B"]},
        ),
    ],
)
def test_new_steps_are_accepted(raw, expected):
    assert assist.parse_step(raw) == expected


@pytest.mark.parametrize(
    "raw",
    [
        '{"type":"ask","question":"Which?","options":["Only one"]}',
        '{"type":"ask","options":["a","b"]}',
        '{"type":"long_press"}',
    ],
)
def test_bad_new_steps_are_rejected(raw):
    assert assist.parse_step(raw) is None


def test_agent_step_confirm_flag_adds_the_confirmation_rule():
    FakeProvider.reply = '{"type":"done","message":"ok"}'
    step({"confirm_risky": True})
    step()
    assert "irreversible" in FakeProvider.calls[0]["system"]
    assert "irreversible" not in FakeProvider.calls[1]["system"]
