from app import actions
from app.ai import needs_thought
from app.main import app  # noqa: F401  (loads the routes, which widen the spoken limit)


def test_long_spoken_message_is_kept_whole():
    goal = "Call and say to Mom: " + "I will be late. " * 40
    assert actions.validate_action("phone_task", {"goal": goal})["args"]["goal"] == goal.strip()


def test_other_phone_goals_keep_the_short_limit():
    assert actions.validate_action("phone_task", {"goal": "open " * 100}) is None


def test_two_part_goals_get_more_thought():
    assert needs_thought([{"text": "Goal: open YouTube and play a video"}])
    assert not needs_thought([{"text": "Goal: open YouTube\nsalt and pepper on screen"}])
