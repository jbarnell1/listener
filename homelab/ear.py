"""Local voice evidence. Only an explicit review can add a training example."""
import array
import json
import math
import os
import subprocess
import tempfile

SCHEMA = """
CREATE TABLE IF NOT EXISTS tv_guarded (
 transcript_id INTEGER PRIMARY KEY REFERENCES transcripts ON DELETE CASCADE);
CREATE TABLE IF NOT EXISTS ear_scores (
 segment INTEGER PRIMARY KEY REFERENCES segments ON DELETE CASCADE,
 candidate INTEGER REFERENCES speakers ON DELETE CASCADE, similarity REAL, margin REAL, seconds REAL);
CREATE TABLE IF NOT EXISTS ear_reviews (
 segment INTEGER PRIMARY KEY REFERENCES segments ON DELETE CASCADE,
 original INTEGER REFERENCES speakers ON DELETE SET NULL,
 chosen INTEGER REFERENCES speakers ON DELETE CASCADE,
 sample BLOB, created TEXT NOT NULL DEFAULT (datetime('now')));
CREATE TABLE IF NOT EXISTS noticing_people (
 person INTEGER PRIMARY KEY REFERENCES speakers ON DELETE CASCADE,
 since_ms INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS noticing_blocks(topic TEXT PRIMARY KEY);
CREATE TABLE IF NOT EXISTS noticing_hits (
 segment INTEGER PRIMARY KEY REFERENCES segments ON DELETE CASCADE,
 person INTEGER NOT NULL REFERENCES noticing_people ON DELETE CASCADE,
 topic TEXT NOT NULL, day TEXT NOT NULL, expires TEXT NOT NULL,
 UNIQUE(person,topic,day));
CREATE TRIGGER IF NOT EXISTS noticing_privacy AFTER UPDATE OF do_not_profile,status ON speakers
 WHEN new.do_not_profile OR new.status != 'enrolled' BEGIN
 DELETE FROM noticing_people WHERE person=new.id;
 DELETE FROM ear_reviews WHERE chosen=new.id;
 DELETE FROM ear_scores WHERE candidate=new.id;
 END;
CREATE TRIGGER IF NOT EXISTS noticing_move AFTER UPDATE OF speaker_id ON segments
 WHEN old.speaker_id IS NOT new.speaker_id BEGIN
 DELETE FROM noticing_hits WHERE segment=new.id;
 END;
"""


def unit(v):
    if len(v) != 192:
        raise ValueError("Invalid voice sample")
    norm = math.sqrt(sum(float(x)**2 for x in v))
    if not math.isfinite(norm) or norm < 1e-8:
        raise ValueError("Invalid voice sample")
    return [float(x)/norm for x in v]


def reference_set(c):
    # Limit each person's influence. The original centroid remains untouched.
    library = {}
    for r in c.execute("""SELECT s.id,s.name,e.vec FROM speakers s LEFT JOIN embeddings e
            ON s.id=e.speaker_id AND e.is_centroid=1
            WHERE s.status='enrolled' AND NOT s.do_not_profile"""):
        library[r["id"]] = (r["name"], [], [])
        if r["vec"] and len(r["vec"]) == 768:
            library[r["id"]][1].append(unit(array.array("f", r["vec"])))
    for r in c.execute("""SELECT chosen,sample FROM ear_reviews WHERE sample IS NOT NULL
                          ORDER BY created DESC,segment DESC"""):
        if r["chosen"] in library:
            examples = library[r["chosen"]][2]
            if len(examples) < 8:
                examples.append(unit(array.array("f", r["sample"])))
    return library


def rank(library, vector):
    x = unit(vector)
    results = []
    for sid, (_, bases, samples) in library.items():
        def sim(v):
            return sum(a*b for a, b in zip(x, v))
        base = max(map(sim, bases), default=-1)
        verified = sorted(map(sim, samples), reverse=True)[:2]
        # A lone example needs a higher similarity than two corroborating samples.
        trained = sum(verified)/len(verified) if verified else -1
        score = max(base, trained - (0.08 if len(verified) == 1 else 0))
        results.append((score, sid, trained, len(verified)))
    if not results:
        return None
    results.sort(reverse=True)
    score, sid, trained, n = results[0]
    margin = score - max(0, results[1][0] if len(results) > 1 else 0)
    if score < .30:
        return None
    return sid, score, margin, trained >= (.72 if n == 1 else .61) and margin >= .10


def extract(path, start, duration):
    """Only process a deliberately selected, isolated snippet on the private GPU."""
    import inference
    if not inference.endpoint() or not path or not os.path.isfile(path) or not 2 <= duration <= 18:
        raise ValueError
    with tempfile.TemporaryDirectory() as folder:
        out = os.path.join(folder, "turn.wav")
        subprocess.run(["ffmpeg", "-v", "error", "-nostdin", "-ss", str(start), "-t", str(duration),
                        "-i", path, "-ac", "1", "-ar", "16000", out], timeout=12, check=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        timing = json.dumps([{"start": 0, "end": duration}])
        result = inference.post(inference.endpoint(), "diarize", out,
                                {"words": timing, "cluster_threshold": "0.60"}, 60)
    items = [v for v in result["embeddings"].values() if v]
    if len(items) != 1 or len({r["speaker"] for r in result["turns"]}) != 1 or items[0]["seconds"] < 1.8:
        raise ValueError
    return array.array("f", unit(items[0]["vector"])).tobytes()
