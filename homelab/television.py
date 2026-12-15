"""A local playback hint. Persist only coarse time windows and receiver count."""
import json
import os
import time
from pathlib import Path


def snapshot():
    try:
        path = Path(os.environ["LISTENER_TV_STATE"])
        if path.stat().st_size <= 512000:
            data = json.loads(path.read_bytes())
            if (isinstance(data, dict) and type(data.get("updated")) is int
                    and type(data.get("online")) is int and isinstance(data.get("windows"), list)
                    and all(isinstance(w, list) and len(w) == 2 and all(type(t) is int for t in w)
                            and 0 < w[0] <= w[1] <= data["updated"] for w in data["windows"])):
                return data
    except (ValueError, KeyError, OSError):
        pass
    return {"updated": 0, "online": 0, "windows": []}


def guarded(conn, tid):
    return bool(conn.execute("SELECT 1 FROM tv_guarded WHERE transcript_id=?", (tid,)).fetchone())


def flag(conn, tid):
    if guarded(conn, tid):
        return True
    audio = conn.execute("""SELECT ch.seq,ch.bytes FROM chunks ch JOIN transcripts t
                         ON ch.id=t.chunk_id WHERE t.id=?""", (tid,)).fetchone()
    if not audio or not isinstance(audio[0], int) or not 10**12 <= audio[0] < 10**13:
        return False
    end = audio[0] / 1000  # Pixel records UTC milliseconds at the end of each WAV.
    start = end - min(60, max(1, (audio[1] or 960000) / 32000))
    if not any(start <= b + 15 and end >= a - 15 for a, b in snapshot()["windows"]):
        return False
    conn.execute("INSERT OR IGNORE INTO tv_guarded VALUES (?)", (tid,))
    conn.commit()
    return True


def cue_counts(conn):
    """Count owner cue clips, including reassigned voices. Never store or display the words."""
    import voice
    cues = set()
    rows = conn.execute("""SELECT t.id,g.text FROM transcripts t JOIN segments g ON g.transcript_id=t.id
                        JOIN speakers s ON s.id=g.speaker_id
                        WHERE t.created_at>=datetime('now','-7 days') AND s.is_self=1
                        AND s.status='enrolled' AND NOT s.do_not_profile""")
    for tid, text in rows:
        match = voice.CUE.match((text or "").strip())
        if match and match["task"]:
            cues.add(tid)
    recorded = {r[0] for r in conn.execute("""SELECT DISTINCT i.transcript_id FROM intents i
                JOIN transcripts t ON t.id=i.transcript_id WHERE t.created_at>=datetime('now','-7 days')
                AND i.owner='me' AND i.kind='task'""")}
    return len(cues), len(cues - recorded)


def stats(conn):
    data = snapshot()
    status = "No recent TV signal"
    if 0 <= time.time() - data["updated"] < 45:
        status = "No TV connected"
        if data["online"]:
            active = data["windows"] and data["windows"][-1][1] == data["updated"]
            status = f'{data["online"]} TV connected · ' + ("playing" if active else "no playback reported")
    row = conn.execute("""SELECT count(*),count(CASE WHEN s.status='enrolled' AND original<>chosen
                       THEN 1 END),count(CASE WHEN coalesce(s.status,'unknown')='unknown' THEN 1 END)
                       FROM ear_reviews LEFT JOIN speakers s ON s.id=original
                       WHERE created>=datetime('now','-7 days')""").fetchone()
    count = conn.execute("""SELECT count(*) FROM tv_guarded g JOIN transcripts t ON t.id=g.transcript_id
                         WHERE t.created_at>=datetime('now','-7 days')""").fetchone()[0]
    cues, skipped = cue_counts(conn)
    return dict(status=status, guarded=count, reviews=row[0], corrections=row[1], unknowns=row[2],
                cues=cues, skipped=skipped)


def sample(data, now, online, playing):
    windows = [[a, b] for a, b in data["windows"] if now - 72*3600 <= b <= now]
    if playing and online:
        if windows and now - windows[-1][1] <= 20:
            windows[-1][1] = now
        else:
            windows.append([now, now])
    return {"updated": now, "online": online, "windows": windows}


def watch():
    import logging
    import pychromecast

    logging.disable(logging.CRITICAL)
    allowed = set(os.environ["LISTENER_CAST_IDS"].lower().split(","))
    devices = {}

    def found(cc):
        if cc.cast_type == "cast" and str(cc.uuid).lower() in allowed and cc.uuid not in devices:
            devices[cc.uuid] = cc
            cc.start()

    path = Path(os.environ["LISTENER_TV_STATE"])
    data = snapshot()
    browser = pychromecast.get_chromecasts(blocking=False, callback=found)
    try:
        while True:
            online = [cc for cc in list(devices.values()) if cc.socket_client.is_connected]
            playing = any(cc.media_controller.status.player_state == "PLAYING" for cc in online)
            fresh = sample(data, int(time.time()), len(online), playing)
            if fresh["updated"] - data["updated"] >= 15 or fresh["online"] != data["online"] or (
                    playing != bool(data["windows"] and data["windows"][-1][1] == data["updated"])):
                tmp = path.with_suffix(".tmp")
                tmp.write_text(json.dumps(fresh))
                tmp.replace(path)
                data = fresh
            time.sleep(2)
    finally:
        browser.stop_discovery()


if __name__ == "__main__":
    watch()
