import json

import httpx
import pytest

import db
import inference
import television as tv
import voice_review


def test_delayed_playback_command(tmp_path, monkeypatch):
    import worker
    import playtime
    c = db.init_db(str(tmp_path/"tv.db"))
    monkeypatch.setattr(db, "connect", lambda: c)
    path = tmp_path/"playback.json"
    monkeypatch.setenv("LISTENER_TV_STATE", str(path))
    monkeypatch.setenv("LISTENER_GPU_URL", "https://lab.example.ts.net")
    c.execute("INSERT INTO speakers(id,name,is_self,status) VALUES(1,'Alex',1,'enrolled')")
    c.execute("INSERT INTO chunks(id,seq,bytes,transcribed) VALUES(1,1800000020000,800000,1)")
    c.execute("INSERT INTO transcripts(id,chunk_id) VALUES(1,1)")
    c.execute("""INSERT INTO segments(transcript_id,speaker_id,t_start,t_end,text)
                 VALUES(1,1,0,5,'I need to remember to pick up the order')""")
    c.commit()
    path.write_text("{")
    assert not tv.flag(c, 1)
    assert tv.cue_counts(c) == (1, 1)
    state = tv.sample(tv.snapshot(), 1800000000, 1, True)
    state = tv.sample(state, 1800000020, 1, False)
    path.write_text(json.dumps(state))
    monkeypatch.setattr(playtime.llm, "chat_json", lambda *args, want:
                        dict(real=True, confidence=.99) if want == "real" else
                        {"decisions": [dict(id=0, basis="self", confidence=.99)]})
    def unexpected(*args):
        pytest.fail("TV speech must not pass through normal downstream processing")
    monkeypatch.setattr(worker.intents, "reconcile_for_transcript", unexpected)
    monkeypatch.setattr(worker.google_sync, "sync_pending", unexpected)
    assert worker.process_audio_file("fake", c, 1, marked=True) == 1
    assert c.execute("SELECT status FROM intents").fetchone()[0] == "suggested"
    assert not voice_review.fetch(c, 1)
    assert tv.stats(c)["guarded"] == 1
    assert tv.cue_counts(c) == (1, 0)
    assert not tv.sample(state, 1800300000, 0, False)["windows"]
    path.unlink()
    assert tv.flag(c, 1)
    c.close()


def test_backup_has_no_primary_credentials(tmp_path, monkeypatch):
    first, second = "https://asr.example.ts.net", "https://gpu.example.ts.net"
    clip = tmp_path/"audio"
    clip.write_bytes(b"wav")
    key = tmp_path/"key"
    key.write_text("k"*40)
    monkeypatch.setenv("LISTENER_ASR_URL", first)
    monkeypatch.setenv("LISTENER_ASR_TOKEN_FILE", str(key))
    monkeypatch.setenv("LISTENER_GPU_URL", second)
    monkeypatch.setenv("LISTENER_ASR_FALLBACK", "1")
    monkeypatch.setattr(inference, "_retry_at", {})
    calls = []
    def post(url, **options):
        calls.append(url.split("/v1")[0])
        if url.startswith(first):
            assert "Authorization" in options["headers"]
            if len(calls) == 1:
                raise httpx.ConnectTimeout("down")
        else:
            assert "Authorization" not in options["headers"]
            assert options["data"]["model"] == "small.en"
            assert "files" in options and not options["follow_redirects"]
        return httpx.Response(200, json={"segments": [], "words": []})
    monkeypatch.setattr(httpx, "post", post)
    for _ in range(2):
        inference.transcribe(clip, "large-v3", .6, -1, 1)
    inference._retry_at[first] = 1
    inference.transcribe(clip, "large-v3", .6, -1, 1)
    assert calls == [first, second, second, first]
