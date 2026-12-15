"""Run offline, only against the destination copy. No credentials or media in output."""
import sqlite3
import sys
from pathlib import Path


def relocate(data):
    data = Path(data).resolve(strict=True)
    db = data / "listener.db"
    chunks = (data / "chunks").resolve(strict=True)
    if chunks.parent != data or db.is_symlink():
        raise ValueError("Unexpected destination")
    conn = sqlite3.connect(db.as_uri()+"?mode=rw", uri=True)
    try:
        if conn.execute("PRAGMA integrity_check").fetchone()[0] != "ok":
            raise ValueError("Destination database integrity check failed")
        with conn:
            conn.execute("BEGIN IMMEDIATE")
            seen = {}
            for table, column, pending in (("chunks", "path", "transcribed=0"),
                                           ("transcripts", "audio_path", "0")):
                for key, path, required in conn.execute(f"SELECT id,{column},{pending} FROM {table}"):
                    if not path and not required:
                        continue
                    if not path or Path(path).parent.name != "chunks" or Path(path).name in (".", ".."):
                        raise ValueError("Unexpected media path")
                    target = chunks / Path(path).name
                    if target.is_symlink() or (required and not target.is_file()):
                        raise ValueError("Missing or unsafe pending clip")
                    if seen.setdefault(target, path) != path:
                        raise ValueError("Ambiguous media paths")
                    conn.execute(f"UPDATE {table} SET {column}=? WHERE id=?",
                                 ("/data/chunks/"+target.name, key))
            print("Validated destination media paths", len(seen))
    finally:
        conn.close()


if __name__ == "__main__":
    relocate(sys.argv[1])
