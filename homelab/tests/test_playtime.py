from datetime import datetime

import pytest

import db
import intents
import playtime


@pytest.fixture
def household(tmp_path, monkeypatch):
    c = db.init_db(str(tmp_path / "play.db"))
    monkeypatch.setattr(db, "connect", lambda: c)
    c.executemany("INSERT INTO speakers(id,name,is_self,status,relationship) VALUES(?,?,?,'enrolled',?)",
                  [(1, "Alex", 1, None), (2, "Sam", 0, "spouse"), (3, "Taylor", 0, "daughter")])
    c.commit()
    yield c
    c.close()


def add(c, lines, sec=0, device="phone"):
    seq = 1800000000000 + sec * 1000
    cid = c.execute("INSERT INTO chunks(device,seq) VALUES (?,?)", (device, seq)).lastrowid
    tid = c.execute("INSERT INTO transcripts(chunk_id) VALUES (?)", (cid,)).lastrowid
    for i, (sp, text) in enumerate(lines):
        c.execute("INSERT INTO segments(transcript_id,speaker_id,t_start,t_end,text) VALUES(?,?,?,?,?)",
                  (tid, sp, i * 3, i * 3 + 3, text))
    c.commit()
    return tid


def candidate(quote, title="Pick up groceries"):
    return dict(source_quote=quote, speaker="Alex", action=title, confidence=.96, owner="me", kind="task")


def test_mixed_turns_and_mark(household, monkeypatch):
    c = household
    kid = "Please bring the medicine"
    fake = "Remind me to fly to the castle"
    real = "Can you pick up the order after work?"
    tid = add(c, [(3, "Let's pretend " + kid), (1, fake), (2, real),
                  (1, "I need to remember to pick up our grocery order after work")])

    def llm(system, user, want):
        if want == "real":
            assert "castle" not in user
            return {"real": True, "confidence": .98}
        return {"decisions": [dict(id=0, basis="self", confidence=.99)]}

    monkeypatch.setattr(playtime.llm, "chat_json", llm)
    assert len(intents.run_for_transcript(c, tid, marked=True)) == 1
    row = c.execute("SELECT * FROM intents").fetchone()
    assert row["speaker_id"] == 1 and row["status"] == "suggested"
    assert not db.unsynced_intents(c)
    assert intents.reconcile_for_transcript(c, tid) == []
    intents.update_recent_context(c, tid)
    assert db.meta_get(c, "recent_context") is None


def test_capture_gap_device_and_backlog(household):
    c = household
    assert playtime.frame(c, add(c, [(None, "Now you be the pirate")]))[1]
    assert playtime.frame(c, add(c, [(1, "Get the treasure")], 290))[1]
    assert not playtime.frame(c, add(c, [(1, "Get the treasure")], 291, "other"))[1]
    assert not playtime.frame(c, add(c, [(1, "Get the treasure")], 301))[1]


def test_unlabeled_adult_exchange_and_direct_note(household, monkeypatch):
    c = household
    q = "Can you pick up the grocery order tonight"
    note = "Note to self call the dentist tomorrow"
    tid = add(c, [(None, "My turn now"), (None, q), (1, "Yes I will"), (1, note)])
    decisions = [dict(id=0, basis="adult_exchange", confidence=.99), dict(id=1, basis="self", confidence=.96)]
    monkeypatch.setattr(playtime.llm, "chat_json", lambda *a, **k: dict(decisions=decisions))
    result = playtime.select(c, tid, dict(intents=[candidate(q), candidate(note, "Call dentist")]))
    assert [r["_source_id"] for r in result] == [None, 1]


@pytest.mark.parametrize("verdict", [None, [], [{"id": 0, "basis": "uncertain", "confidence": 1}],
                                     [{"id": 0, "basis": "adult_exchange", "confidence": .92}],
                                     [{"id": 0, "basis": "self", "confidence": "nan"}]])
def test_no_queue_for_play_or_ambiguity(household, monkeypatch, verdict):
    c = household
    text = "Remind me to open the shop tomorrow"
    tid = add(c, [(None, "Let's pretend"), (1, text)])
    monkeypatch.setattr(playtime.llm, "chat_json", lambda *a, **k: dict(decisions=verdict))
    assert not playtime.select(c, tid, dict(intents=[candidate(text)]), marked=True)


def test_invented_quotes_and_child_requests_cannot_create_or_close(household, monkeypatch):
    c = household
    tid = add(c, [(3, "Remind me to do the dishes tonight"), (1, "Your turn")])
    monkeypatch.setattr(playtime.llm, "chat_json", lambda *a, **k: pytest.fail("Unexpected model call"))
    assert not playtime.select(c, tid, dict(intents=[candidate("Clean the kitchen now"),
                                                    candidate("Remind me to do the dishes tonight")]))
    assert intents.reconcile_for_transcript(c, tid) == []


def test_conflicting_review_never_syncs(household, monkeypatch):
    c = household
    q = "Honey can you pick up our grocery order tomorrow?"
    tid = add(c, [(3, "Daddy you are the doctor"), (None, q),
                  (1, "Yes, I will pick up the grocery order after work"), (3, "Now the bear is sick")])

    monkeypatch.setattr(playtime.llm, "chat_json", lambda *a, **k: pytest.fail("unprompted"))
    assert not intents.run_for_transcript(c, tid, marked=True)
    assert not c.execute("SELECT * FROM intents").fetchall()
    assert not db.unsynced_intents(c)


def test_imaginary_patient_never_becomes_a_task(household, monkeypatch):
    c = household
    q = "We need to take the bear to the hospital"
    tid = add(c, [(None, "Daddy it is your turn"), (1, q)])
    monkeypatch.setattr(playtime.llm, "chat_json", lambda *a, **k: {
        "decisions": [dict(id=0, basis="adult_exchange", confidence=.99)]})
    assert not playtime.select(c, tid, dict(intents=[candidate(q)]), marked=True)


def test_ambiguous_four_does_not_sync_at_four_am():
    assert playtime.uncertain_hour(datetime(2027, 1, 2, 4), "Pick up the order tomorrow at four")
    assert not playtime.uncertain_hour(datetime(2027, 1, 2, 16), "Pick up the order tomorrow at four")
    assert not playtime.uncertain_hour(datetime(2027, 1, 2, 4), "Catch the 4 a.m. bus")
    assert not playtime.uncertain_hour(None, "Call the school")


@pytest.mark.parametrize("speaker,words", [
    (1, "I will pick up a prescription after work"),
    (2, "Remind me to collect my order"),
    (None, "I need to remind myself to get groceries"),
    (3, "I need to remember to get the dog"),
    (1, "She said remind me to buy the milk"),
    (1, "Remind me to call the dog sitter. Never mind."),
    (1, "I need to remember my password tomorrow"),
    (1, "Remind me to take the toy to the castle"),
])
def test_no_tasks_without_a_deliberate_command(household, monkeypatch, speaker, words):
    c = household
    tid = add(c, [(3, "Let's pretend"), (speaker, words)])
    monkeypatch.setattr(playtime.llm, "chat_json", lambda *a, **k: pytest.fail("unexpected model call"))
    assert not intents.run_for_transcript(c, tid, marked=True)
    assert not db.unsynced_intents(c)


@pytest.mark.parametrize("cue", ["I need to remember to", "I need to remind myself to",
                                  "Remind me to", "Note to self:", "I need to remember"])
def test_one_real_command_only(household, monkeypatch, cue):
    c = household
    tid = add(c, [(1, cue + " pick up the order. Call someone else.")])

    def evaluate(system, user, want):
        if want == "real":
            assert "someone else" not in user
            return dict(real=True, confidence=.99, action="unspoken", recurrence="daily")
        return {"decisions": [dict(id=0, basis="self", confidence=.99)]}

    monkeypatch.setattr(playtime.llm, "chat_json", evaluate)
    assert len(intents.run_for_transcript(c, tid)) == 1
    assert not intents.run_for_transcript(c, tid)
    [result] = db.unsynced_intents(c)
    assert result["kind"] == "task" and result["action"] == "pick up the order"
    assert not result["recurrence"] and not result["due_at"]


def test_voice_memory_is_a_pointer_not_a_task(household, monkeypatch):
    c = household
    monkeypatch.setattr(playtime.llm, "chat_json", lambda *a, **k: pytest.fail("unexpected model call"))
    for i, lines in enumerate([[(1, "Save a memory: A bright moon. Other details.")],
                               [(1, "I need to remember that Robin likes jazz")],
                               [(1, "Save a preference: green"), (None, "Not mine")]]):
        assert not intents.run_for_transcript(c, add(c, lines, i))
    got = c.execute("SELECT kind,substr(text,start_char+1,chars) FROM voice_memories "
                    "JOIN segments ON segments.id=segment_id ORDER BY segment_id")
    assert [tuple(x) for x in got] == [("moment", "A bright moon"), ("preference", "Robin likes jazz")]
    assert not db.unsynced_intents(c)
