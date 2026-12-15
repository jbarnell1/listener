"""Private speaker corrections. Never replay the commitment pipeline."""
from datetime import datetime
from zoneinfo import ZoneInfo

from fastapi import Form, HTTPException, Request
from fastapi.responses import RedirectResponse

import db
import ear
import noticing
import playtime


def check(ok):
    if not ok:
        raise HTTPException(409, "This selection has changed or is unavailable. Return to voice review.")


def now():
    return datetime.now(ZoneInfo(db.TZ_NAME))


def allow(c, person):
    p = c.execute("SELECT * FROM speakers WHERE id=? AND status='enrolled' AND NOT do_not_profile",
                  (person,)).fetchone()
    check(p and not playtime.CHILD.search(playtime.words(p["relationship"])))
    if not c.execute("SELECT 1 FROM noticing_people").fetchone():
        high = c.execute("SELECT coalesce(max(id),0) FROM segments").fetchone()[0]
        c.execute("INSERT OR REPLACE INTO meta(key,value) VALUES('noticing_cursor',?)", (str(high),))
    c.execute("INSERT OR IGNORE INTO noticing_people VALUES(?,?)", (person,int(now().timestamp()*1000)))


def fetch(c, clip):
    return c.execute("""SELECT g.*,t.audio_path FROM segments g JOIN transcripts t ON t.id=g.transcript_id
        LEFT JOIN chunks ch ON ch.id=t.chunk_id
        LEFT JOIN speakers s ON s.id=g.speaker_id WHERE g.id=? AND NOT EXISTS(SELECT 1 FROM tv_guarded WHERE transcript_id=t.id) AND (ch.id IS NULL OR ch.transcribed=1) AND coalesce(s.do_not_profile,0)=0""",
                     (clip,)).fetchone()


def review(c, clip, original, target, name, learn, consent):
    row = fetch(c, clip)
    check(row and (row["speaker_id"] or 0) == original and db.meta_get(c, "consent_accepted_at"))
    check(not c.execute("SELECT 1 FROM ear_reviews WHERE segment=?", (clip,)).fetchone())
    name = name.strip()
    check(not name or (not target and len(name) <= 60 and learn and "\x00" not in name))
    check(not learn or (consent and (name or target)))
    sample = None
    if learn:
        try:
            sample = ear.extract(row["audio_path"], row["t_start"], row["t_end"]-row["t_start"])
        except Exception:
            raise HTTPException(422, "No changes saved. Use one clear voice for 2–18 seconds, "
                                      "check the local GPU, or label without training.") from None
    c.execute("BEGIN IMMEDIATE")
    fresh = fetch(c, clip)
    check(fresh and tuple(fresh) == tuple(row) and db.meta_get(c, "consent_accepted_at"))
    check(not c.execute("SELECT 1 FROM ear_reviews WHERE segment=?", (clip,)).fetchone())
    if name:
        check(not c.execute("SELECT 1 FROM speakers WHERE lower(name)=lower(?)", (name,)).fetchone())
        target = c.execute("INSERT INTO speakers(name,status) VALUES(?,'enrolled')", (name,)).lastrowid
    if target:
        check(c.execute("SELECT id FROM speakers WHERE id=? AND status='enrolled' AND NOT do_not_profile",
                        (target,)).fetchone())
    c.execute("INSERT INTO ear_reviews(segment,original,chosen,sample) VALUES(?,?,?,?)",
              (clip, row["speaker_id"], target or None, sample))
    c.execute("UPDATE segments SET speaker_id=? WHERE id=?", (target or None,clip))
    if target:
        noticing.consider(c, clip, now(), confirmed=True)


def undo(c, clip):
    row = c.execute("""SELECT r.* FROM ear_reviews r JOIN segments g ON r.segment=g.id
                       WHERE r.segment=? AND r.chosen IS g.speaker_id""", (clip,)).fetchone()
    check(row)
    c.execute("DELETE FROM noticing_hits WHERE segment=?", (clip,))
    c.execute("DELETE FROM ear_reviews WHERE segment=?", (clip,))
    c.execute("UPDATE segments SET speaker_id=? WHERE id=?", (row["original"],clip))


def panel(c, clip=0, before=0):
    people = [dict(p) for p in c.execute("""SELECT s.id,s.name,s.is_self,s.relationship,p.since_ms,
        (SELECT count(*) FROM ear_reviews WHERE chosen=s.id AND sample IS NOT NULL) AS samples
        FROM speakers s LEFT JOIN noticing_people p ON p.person=s.id WHERE status='enrolled'
        AND NOT do_not_profile ORDER BY is_self DESC,s.name""")]
    for p in people:
        p["eligible"] = not playtime.CHILD.search(playtime.words(p["relationship"]))
    clips = c.execute("""SELECT g.id,g.transcript_id,g.speaker_id,g.t_end-g.t_start AS seconds,
        t.created_at,CASE WHEN s.status='enrolled' THEN s.name END AS current_name,
        q.candidate,q.similarity,q.margin,n.name AS guess
        FROM segments g JOIN transcripts t ON t.id=g.transcript_id
        LEFT JOIN chunks ch ON ch.id=t.chunk_id
        LEFT JOIN speakers s ON g.speaker_id=s.id LEFT JOIN ear_scores q ON q.segment=g.id
        LEFT JOIN speakers n ON q.candidate=n.id AND n.status='enrolled' AND NOT n.do_not_profile
        WHERE NOT EXISTS(SELECT 1 FROM tv_guarded WHERE transcript_id=t.id) AND (ch.id IS NULL OR ch.transcribed=1) AND coalesce(s.do_not_profile,0)=0 AND NOT EXISTS(SELECT 1 FROM ear_reviews WHERE segment=g.id)
        AND ((? AND g.id=?) OR (?=0 AND (?=0 OR g.id<?) AND coalesce(s.status,'unknown')!='ignored'
        AND t.created_at>=datetime('now','-7 days') AND g.t_end-g.t_start BETWEEN 2 AND 18
        AND t.audio_path IS NOT NULL))
        ORDER BY g.id DESC LIMIT 6""", (clip,clip,clip,before,before)).fetchall()
    history = c.execute("""SELECT r.segment,s.name,r.sample IS NOT NULL trained,r.created FROM ear_reviews r
        LEFT JOIN speakers s ON s.id=r.chosen WHERE ?=0 OR r.segment=? ORDER BY r.created DESC,r.segment DESC
        LIMIT 20""", (clip,clip)).fetchall()
    hits = c.execute("""SELECT h.person,h.topic,s.name,max(day) AS day,max(expires) AS expires,
        count(*) AS days FROM noticing_hits h JOIN speakers s ON s.id=h.person WHERE expires>=?
        GROUP BY h.person,h.topic ORDER BY day DESC""", (str(now().date()),)).fetchall()
    blocked = {r[0] for r in c.execute("SELECT topic FROM noticing_blocks")}
    import television
    return dict(signal=television.stats(c), people=people, clips=clips[:5], older=clips[4]["id"] if len(clips)>5 else None,
                focus=clip or before, history=history, hints=hits, blocked=blocked, topics=noticing.TOPICS)


def register(app, page):
    def back():
        return RedirectResponse("/listening", status_code=303)

    @app.get("/listening")
    def listen(request: Request, clip: int=0, before: int=0):
        with db.connect() as c:
            return page("listening.html", request, active="speakers", **panel(c,clip,before))

    @app.post("/listening/voice")
    def label(clip: int=Form(...), original: int=Form(0), person: int=Form(0), name: str=Form(""),
              learn: bool=Form(False), consent: bool=Form(False), action: str=Form(...)):
        with db.connect() as c:
            if action == "undo":
                undo(c,clip)
            elif action == "unknown":
                review(c,clip,original,0,"",False,False)
            else:
                check(action == "save" and (person or name.strip()))
                review(c,clip,original,person,name,learn,consent)
        return back()

    @app.post("/listening/observations")
    def controls(action: str=Form(...), person: int=Form(0), topic: str=Form(""), consent: bool=Form(False)):
        with db.connect() as c:
            if action == "allow":
                check(consent and db.meta_get(c, "consent_accepted_at"))
                allow(c,person)
            elif action == "stop":
                c.execute("DELETE FROM noticing_people WHERE person=?", (person,))
            elif action == "clear":
                c.execute("DELETE FROM noticing_people")
            elif action in ("block","forget","unblock"):
                check(topic in noticing.TOPICS)
                if action == "block":
                    c.execute("INSERT OR IGNORE INTO noticing_blocks VALUES(?)", (topic,))
                    c.execute("DELETE FROM noticing_hits WHERE topic=?", (topic,))
                elif action == "forget":
                    c.execute("DELETE FROM noticing_hits WHERE topic=? AND person=?", (topic,person))
                else:
                    c.execute("DELETE FROM noticing_blocks WHERE topic=?", (topic,))
            else:
                raise HTTPException(400)
        return back()
