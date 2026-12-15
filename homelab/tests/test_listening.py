import array
from datetime import timedelta

import pytest
from fastapi import HTTPException
from fastapi.testclient import TestClient

import db
import ear
import noticing
import tailnet
import voice_review as review


@pytest.fixture()
def library(tmp_path):
    c = db.init_db(str(tmp_path/"example.db"))
    db.meta_set(c,"consent_accepted_at","yes")
    c.execute("INSERT INTO devices(device_id,key) VALUES('pixel','demo')")
    c.execute("INSERT INTO speakers(id,status,name,is_self) VALUES(1,'enrolled','Robin',1),(2,'enrolled','Pat',0)")
    now = int(review.now().timestamp()*1000)
    c.execute("INSERT INTO chunks(id,device,seq,transcribed) VALUES(1,'pixel',?,1)", (now-500,))
    c.execute("INSERT INTO transcripts(id,chunk_id,audio_path) VALUES(1,1,'fake.wav')")
    c.execute("INSERT INTO segments VALUES(1,1,1,0,4,'I love painting.'),(2,1,1,5,9,'Please fix the dog')")
    c.execute("INSERT INTO ear_scores VALUES(1,1,.8,.2,4)")
    c.commit()
    return c


@pytest.mark.parametrize('phrase,topic', [
    ('I love painting.', 'paint'), ('I miss getting coffee.', 'cafe'),
    ('I love those little yellow flowers.', 'flowers'),
    ('I am exhausted after work.', 'help'), ('I wish I had time to draw.', 'paint'),
    ('I miss having a private evening.', None), ('I like reading.', 'books'),
    ('Get your teeth fixed!', None), ('Can you read me a book?', None),
    ('I need to remember to paint', None), ('Fix the dog.', None), ('I love painting my toy dinosaur.',None),
    ('I do not like painting.',None), ('In the story I love painting.',None), ('Call the doctor',None)])
def test_phrases(phrase, topic):
    assert noticing.classify(phrase) == topic
    assert not noticing.classify(phrase, playing=True)
    assert not noticing.classify(phrase, confirmed=True, media=True)


def test_explicit_consent_and_revocation(library):
    c = library
    noticing.consider(c,1,review.now())
    assert not review.panel(c)["hints"]
    review.allow(c,1)
    noticing.consider(c,1,review.now())
    assert not review.panel(c)["hints"]  # no retrospective mining
    c.execute("UPDATE noticing_people SET since_ms=0")
    c.execute("UPDATE ear_scores SET margin=.04")
    noticing.consider(c,1,review.now())
    assert not review.panel(c)["hints"]
    c.execute("UPDATE ear_scores SET margin=.2")
    noticing.consider(c,1,review.now())
    assert review.panel(c)["hints"][0]["topic"] == "paint"
    assert not c.execute("SELECT * FROM intents").fetchall()
    assert not c.execute("SELECT * FROM voice_memories").fetchall()
    db.set_do_not_profile(c,1,True)
    assert not review.panel(c)["hints"]
    assert not c.execute("SELECT * FROM noticing_people").fetchall()


def test_distinct_days_and_block(library):
    c = library
    review.allow(c,1)
    d = review.now().date()
    noticing.remember(c,1,1,"paint",d)
    noticing.remember(c,2,1,"paint",d)
    assert review.panel(c)["hints"][0]["days"] == 1
    noticing.remember(c,2,1,"paint",d+timedelta(days=1))
    assert review.panel(c)["hints"][0]["expires"] == str(d+timedelta(days=45))
    c.execute("INSERT INTO noticing_blocks VALUES('books')")
    noticing.remember(c,2,1,"books",d)
    assert len(review.panel(c)["hints"]) == 1


def test_targeted_undo_and_matching(library,monkeypatch):
    c = library
    vector = [1.0]+[0.0]*191
    monkeypatch.setattr(ear,"extract",lambda *args:array.array("f",vector).tobytes())
    with pytest.raises(HTTPException), c:
        review.review(c,1,1,2,"",True,False)
    with c:
        review.review(c,1,1,2,"",True,True)
    assert ear.rank(ear.reference_set(c),vector)[3]
    assert [r[0] for r in c.execute("SELECT speaker_id FROM segments ORDER BY id")] == [2,1]
    with pytest.raises(HTTPException), c:
        review.review(c,1,1,1,"",False,False)
    with c:
        review.undo(c,1)
    assert not ear.rank(ear.reference_set(c),vector)
    assert db.get_segment(c,1)["speaker_id"] == 1
    with c:
        review.review(c,1,1,0,"Taylor",True,True)
    assert ear.rank(ear.reference_set(c),vector)[0] == 3
    assert not c.execute("SELECT * FROM noticing_people").fetchall()


def test_owner_only_and_forms(monkeypatch,library):
    c=library
    original = db.connect
    monkeypatch.setattr(db,"connect",lambda:original(path))
    # Open a new connection on the ASGI thread.
    path=c.execute("PRAGMA database_list").fetchone()[2]
    origin="https://demo.example.ts.net"
    monkeypatch.setenv("LISTENER_OWNER_LOGIN","a@example.test")
    monkeypatch.setenv("LISTENER_ORIGIN",origin)
    client=TestClient(tailnet.app)
    assert client.get("/listener/listening").status_code == 403
    client.headers["Tailscale-User-Login"]="a@example.test"
    assert "Voice review" in client.get("/listener/listening").text
    assert client.post("/listener/listening/voice",data={"clip":1,"action":"unknown"}).status_code==403
    client.headers["origin"]=origin
    result=client.post("/listener/listening/voice",data={"clip":1,"original":1,"person":2,"action":"save"})
    assert result.status_code==200 and db.get_segment(c,1)["speaker_id"]==2
    assert client.post("/listener/listening/observations",data={"person":1,"action":"allow"}).status_code==409
    assert client.post("/listener/listening/observations",data={"person":1,"action":"allow","consent":"true"}).status_code==200
    assert c.execute("SELECT count(*) FROM noticing_people").fetchone()[0]==1
    assert client.post("/listener/listening/observations",data={"action":"clear"}).status_code==200
    assert not c.execute("SELECT * FROM noticing_people").fetchall()
