import sqlite3

import pytest

from migrate_paths import relocate


def test_pending_media_required(tmp_path):
    (tmp_path / "chunks").mkdir()
    conn = sqlite3.connect(tmp_path / "listener.db")
    conn.executescript("""
        CREATE TABLE chunks(id integer primary key,path text,transcribed integer);
        CREATE TABLE transcripts(id integer primary key,audio_path text);
        INSERT INTO chunks VALUES(1,'/old/chunks/expired.wav',1),(2,'/old/chunks/pending.wav',0);
        INSERT INTO transcripts VALUES(1,'/old/chunks/expired.wav');
    """)
    with pytest.raises(ValueError):
        relocate(tmp_path)
    assert conn.execute("SELECT path FROM chunks WHERE id=1").fetchone()[0].startswith("/old/")
    (tmp_path / "chunks/pending.wav").write_bytes(b"clip")
    relocate(tmp_path)
    assert conn.execute("SELECT path FROM chunks WHERE id=2").fetchone()[0] == "/data/chunks/pending.wav"
    conn.close()
