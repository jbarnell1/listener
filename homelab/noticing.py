"""Narrow opt-in observations. Never call an intent, profile, reminder or sync writer."""
import re
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import db
import playtime
import voice

TOPICS = {
    "paint": ("Painting or drawing", r"paint(?:ing)?|draw(?:ing)?|watercolou?rs?|sketch(?:ing)?"),
    "craft": ("Making something", r"sew(?:ing)?|knit(?:ting)?|craft(?:ing|s)?|pottery|crochet(?:ing)?"),
    "flowers": ("Fresh flowers", r"(?:(?:those|these) )?(?:little )?(?:(?:yellow|white|red|pink|purple|blue) )?(?:flowers|tulips|roses|daisies|peonies|sunflowers)"),
    "cafe": ("A café visit", r"coffee shops?|caf[eé]s?|getting coffee|going out for coffee"),
    "nature": ("Time outside", r"butterflies|nature walks?|hiking|birdwatching|going to the park|gardening"),
    "books": ("Reading for pleasure", r"reading|bookstores?|going to the library"),
    "together": ("Time together", r"date nights?|going on dates|time together|going out together"),
    "space": ("A little space", r"time to myself|a quiet morning|some quiet time|time alone"),
    "help": ("An easier evening", r"(?!)"),
}
INTEREST = re.compile(r"\bi (?:really |absolutely |still )?(?:love|miss|enjoy|like|wish i had (?:more )?time (?:for|to)|"
                      r"would love to (?:get back (?:in)?to )?|want to get back (?:in)?to)\s+"
                      r"(?:go to |going to |visiting )?(?:that |this |the |some |a |fresh )?(?P<thing>.+)")
LOAD = re.compile(r"\bi (?:am|m|feel) (?:so |really )?(?:tired|worn out|exhausted) "
                  r"(?:after (?:work|my shift)|from work|on (?:wednesdays|fridays))$")
STOP = re.compile(r"\b(?:never|not|no|if|unless|don t|didn t|used to|but|maybe|joke|pretend|story|says?|said|"
                  r"quoted?|show|episode|tv|youtube|video|movie|play|acting|pretending|character|game|"
                  r"doctor|medicine|hospital|diagnos\w*|therap\w*|sex\w*|fight|argu\w*|money|budget|pay|debt|"
                  r"secret|password|private|address|please|need to|have to|should|will|tomorrow|remember|remind)\b")
MEDIA = re.compile(r"\b(?:youtube|episode|watching tv|in the movie|credits|subscribe|reels|cartoon)\b")


def classify(text, *, playing=False, media=False, confirmed=False):
    if not text or len(text) > 150 or re.search(r"[?@\d:;\"“”]", text) or media:
        return None
    words = playtime.words(text.replace("’", "'"))
    if (STOP.search(words) or playtime.PLAY.search(words) or playtime.FICTION.search(words)
            or playtime.ADDRESS.search(words) or voice.CANCEL.search(text) or voice.CUE.match(text.strip())):
        return None
    if playing and not confirmed:
        return None
    if LOAD.fullmatch(words):
        return "help"
    m = INTEREST.fullmatch(words)
    if not m:
        return None
    return next((k for k, (_, pattern) in TOPICS.items()
                 if k != "help" and re.fullmatch(pattern, m["thing"])), None)


def remember(c, segment, person, topic, day):
    if topic not in TOPICS or c.execute("SELECT 1 FROM noticing_blocks WHERE topic=?", (topic,)).fetchone():
        return
    if c.execute("SELECT 1 FROM noticing_hits WHERE person=? AND topic=? AND day=?",
                 (person, topic, str(day))).fetchone():
        return
    # Days, not the number of repeated sentences, determine persistence.
    prior = c.execute("SELECT 1 FROM noticing_hits WHERE person=? AND topic=? AND day<? AND expires>=?",
                      (person, topic, str(day), str(day))).fetchone()
    lifetime = 1 if topic == "help" else 45 if prior else 7
    c.execute("INSERT INTO noticing_hits VALUES(?,?,?,?,?)",
              (segment, person, topic, str(day), str(day+timedelta(days=lifetime-1))))


def consider(c, segment, now, confirmed=False):
    row = c.execute("""SELECT g.id,g.speaker_id,g.text,g.t_end-g.t_start duration,ch.seq,ch.device,
          s.relationship,q.candidate,q.similarity,q.margin,q.seconds,r.chosen
        FROM segments g JOIN speakers s ON s.id=g.speaker_id JOIN noticing_people p ON p.person=s.id
        JOIN transcripts t ON t.id=g.transcript_id JOIN chunks ch ON ch.id=t.chunk_id
        JOIN devices dev ON dev.device_id=ch.device AND dev.active=1
        LEFT JOIN ear_scores q ON q.segment=g.id LEFT JOIN ear_reviews r ON r.segment=g.id
        WHERE g.id=? AND NOT EXISTS(SELECT 1 FROM tv_guarded WHERE transcript_id=t.id)
        AND NOT s.do_not_profile AND s.status='enrolled' AND ch.marked=0
        AND ch.seq>=p.since_ms AND ch.seq BETWEEN ? AND ?""",
        (segment, int((now.timestamp()-86400)*1000), int(now.timestamp()*1000))).fetchone()
    if not row or playtime.CHILD.search(playtime.words(row["relationship"])) or row["duration"] < 1.5:
        return
    manual = row["chosen"] == row["speaker_id"]
    if not manual and (row["candidate"] != row["speaker_id"] or row["similarity"] < .55
                       or row["margin"] < .10 or row["seconds"] < 2):
        return
    # Context is used only to veto ambiguous scenes. No neighboring words leave Listener.
    nearby = c.execute("""SELECT g.text,s.relationship,s.do_not_profile FROM chunks ch
        JOIN transcripts t ON t.chunk_id=ch.id JOIN segments g ON g.transcript_id=t.id
        LEFT JOIN speakers s ON s.id=g.speaker_id WHERE ch.device=? AND ch.seq BETWEEN ? AND ?
        ORDER BY ch.seq DESC LIMIT 60""", (row["device"],row["seq"]-120000,row["seq"]+15000))
    playing = media = False
    for other in nearby:
        if other["do_not_profile"]:
            return
        words = playtime.words(other["text"])
        playing |= bool(playtime.CHILD.search(playtime.words(other["relationship"]))
                        or playtime.PLAY.search(words) or playtime.ADDRESS.search(words))
        media |= bool(MEDIA.search(words))
    topic = classify(row["text"], playing=playing, media=media, confirmed=manual and confirmed)
    if topic:
        day = datetime.fromtimestamp(row["seq"]/1000, now.tzinfo).date()
        if topic != "help" or day == now.date():
            remember(c, segment, row["speaker_id"], topic, day)


def collect():
    now = datetime.now(ZoneInfo(db.TZ_NAME))
    with db.connect() as c:
        c.execute("DELETE FROM noticing_hits WHERE expires<?", (str(now.date()),))
        if not c.execute("SELECT 1 FROM noticing_people").fetchone():
            return
        # Read new segments in order, giving neighboring phone uploads time to arrive.
        cursor = int(db.meta_get(c, "noticing_cursor", "0"))
        ids = c.execute("""SELECT g.id FROM segments g JOIN transcripts t ON g.transcript_id=t.id
            WHERE g.id>? AND t.created_at<=datetime('now','-30 seconds') ORDER BY g.id LIMIT 200""",
                        (cursor,)).fetchall()
        for row in ids:
            consider(c, row["id"], now)
        if ids:
            db.meta_set(c, "noticing_cursor", ids[-1]["id"])
