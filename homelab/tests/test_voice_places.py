"""Place reminders need a deliberate cue. Invented speech only."""
import pytest
from test_playtime import add, household  # noqa: F401

import db
import intents
import playtime
import voice


@pytest.mark.parametrize("said,what,place", [
    ("Remind me to get lemons next time I'm at the store.", "get lemons", "the store"),
    ("I need to remember to ask about story hour next time we go to the library", "ask about story hour", "the library"),
    ("Remind me to buy oat milk when I'm at Corner Market", "buy oat milk", "Corner Market"),
    ("Note to self, light bulbs next time I'm at the hardware store", "light bulbs", "the hardware store"),
    ("Next time I'm at the store, remind me to get lemons", "get lemons", "the store"),
    ("Okay, the next time we go to the garden center remind me to get soil.", "get soil", "the garden center"),
])
def test_understands_a_deliberate_place_reminder(said, what, place):
    assert voice.placed(said) == (what, place, True)


@pytest.mark.parametrize("said", [
    "Thank you for watching. See you next time.",
    "Next time, get creative with it",
    "We should get lemons next time we're at the store",
    "Next time I'm at the store I'll get lemons",
    "Remind me to call Sam tomorrow when I'm at work",       # has a time: stays a task
    "Remind me to call Sam when I get home",                  # stays a task, as before
    "Remind me to call Sam when I get a chance",
    "Remind me to ask Sam next time I see them",
    "Remind me to ask Sam next time I'm talking to them",
    "Remind me to lock up next time I'm there",
    "Remind me to call the dentist",
])
def test_everything_else_is_left_alone(said):
    assert voice.placed(said) is None


def test_a_trailing_clause_needs_a_check():
    assert voice.placed("Remind me to get lemons next time I'm at the store and tell Sam") == ("get lemons", "the store", False)


@pytest.fixture
def model(monkeypatch):
    def reply(system, user, want):
        return (dict(real=True, confidence=.99, due_text=None) if want == "real"
                else {"decisions": [dict(id=0, basis="self", confidence=.99)]})
    monkeypatch.setattr(playtime.llm, "chat_json", reply)


def saved(c):
    return [tuple(r) for r in c.execute(
        "SELECT substr(text,start_char+1,chars),substr(text,place_start+1,place_chars),review "
        "FROM voice_places JOIN segments ON id=segment_id ORDER BY id")]


def test_goes_to_the_place_list_and_never_the_task_list(household, model):  # noqa: F811
    c = household
    tid = add(c, [(1, "Remind me to get lemons next time I'm at the store. It was sunny.")])
    intents.run_for_transcript(c, tid)
    intents.run_for_transcript(c, tid)
    assert saved(c) == [("get lemons", "the store", 0)]
    add(c, [(1, "x")])
    intents.run_for_transcript(c, add(c, [(1, "Next time I'm at the store, remind me to buy a store map")], 900))
    assert saved(c)[1:] == [("buy a store map", "the store", 0)]
    assert not db.unsynced_intents(c) and not c.execute("SELECT 1 FROM intents").fetchone()


def test_doubt_waits_for_a_check(household, model):  # noqa: F811
    c = household
    said = "Remind me to get lemons next time I'm at the store"
    intents.run_for_transcript(c, add(c, [(1, said), (2, "Sounds good")]))
    c.execute("CREATE TABLE IF NOT EXISTS tv_guarded (transcript_id INTEGER PRIMARY KEY)")
    tid = add(c, [(1, said)], 900)
    c.execute("INSERT INTO tv_guarded VALUES (?)", (tid,))
    intents.run_for_transcript(c, tid)
    assert [r[2] for r in saved(c)] == [1, 1]


def test_other_voices_cancellations_and_play_leave_nothing(household, model):  # noqa: F811
    c = household
    said = "Remind me to get lemons next time I'm at the store"
    for i, lines in enumerate([[(2, said)], [(3, said)], [(None, said)], [(1, said), (1, "Never mind")],
                               [(3, "You be the dragon"), (1, "Remind me to get a toy wand next time I'm at the castle")]]):
        intents.run_for_transcript(c, add(c, lines, i * 1000))
    assert saved(c) == []


def done(c):
    return [tuple(r) for r in c.execute("SELECT substr(text,start_char+1,chars),review FROM voice_done "
                                        "JOIN segments ON id=segment_id ORDER BY id")]


@pytest.mark.parametrize("said,span", [
    ("I got the lemons.", "got the lemons"),
    ("It was busy. Okay, I just picked up the soil.", "picked up the soil"),
    ("I already filled up the tank", "filled up the tank"),
])
def test_a_finished_errand_is_noted_by_offset(household, said, span):  # noqa: F811
    voice.finished(household, add(household, [(1, said)]))
    assert done(household) == [(span, 0)]


@pytest.mark.parametrize("said", [
    "I got tired", "I got home", "I should have got the lemons", "I got to go", "Did I get the lemons?",
    "I almost bought the soil", "I got the lemons, just kidding", "She got the lemons", "I bought it",
    "I haven't picked up the soil", "I got the lemons yesterday",
])
def test_unclear_or_untrue_is_not_noted(household, said):  # noqa: F811
    voice.finished(household, add(household, [(1, said)]))
    assert done(household) == []


def test_another_voice_marks_a_finished_errand_as_doubtful(household):  # noqa: F811
    voice.finished(household, add(household, [(1, "I got the lemons"), (None, "Great")]))
    assert done(household) == [("got the lemons", 1)]
    other = add(household, [(None, "I got the soil")])
    voice.finished(household, other)
    assert len(done(household)) == 1
