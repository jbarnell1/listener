"""Private GPU gateways. All persistence, matching and decisions stay in Listener."""
import json
import math
import time
import os
from pathlib import Path
from urllib.parse import urlsplit

import httpx


class Deferred(Exception):
    """The remote accelerator is temporarily unavailable. Leave this chunk pending."""


def endpoint(name="LISTENER_GPU_URL"):
    raw = (os.getenv(name) or os.getenv("LISTENER_GPU_URL") or "").rstrip("/")
    if not raw:
        return ""
    u = urlsplit(raw)
    if (u.scheme != "https" or u.username is not None or u.query or u.fragment
            or u.path or not u.hostname or not u.hostname.endswith(".ts.net")):
        raise ValueError("Use a private tailnet HTTPS gateway origin")
    return raw


def chat_url():
    return (endpoint("LISTENER_LLM_URL") or "http://127.0.0.1:11434") + "/api/chat"


def post(url, route, audio, fields, timeout):
    headers = {"X-GPU-Priority": "background"}
    if route == "transcriptions" and os.getenv("LISTENER_ASR_URL") and url == endpoint("LISTENER_ASR_URL"):
        try:
            token = Path(os.environ["LISTENER_ASR_TOKEN_FILE"]).read_text().strip()
        except (OSError, KeyError):
            raise Deferred from None
        if len(token) < 32:
            raise Deferred
        headers.update({"Authorization": "Bearer " + token, "Content-Type": "audio/wav"})
    try:
        with open(audio, "rb") as stream:
            if "Authorization" in headers:
                payload = {"content": stream.read(8*1024*1024+1)}
            else:
                payload = {"data": fields, "files": {"file": ("clip.wav", stream, "audio/wav")}}
            response = httpx.post(url + "/v1/audio/" + route, **payload, headers=headers,
                                  timeout=timeout, trust_env=False, follow_redirects=False)
    except httpx.TransportError:
        raise Deferred from None
    if response.status_code != 200:
        if response.status_code in (400, 413, 422):
            raise ValueError("Gateway rejected audio")
        raise Deferred
    return response.json()


def accepted(result, max_silence, min_probability):
    try:
        from asr_filter import is_hallucination
    except ImportError:  # older installations have no local phrase filter
        is_hallucination = None
    segments = result["segments"]
    words = result["words"]
    if any(s["text"].strip() for s in segments) and not words:
        raise ValueError("Missing word alignment")
    spans = [(float(s["start"]), float(s["end"])) for s in segments
             if s["no_speech_prob"] <= max_silence and s["avg_logprob"] >= min_probability
             and not (is_hallucination and is_hallucination(s["text"]))]
    clean = []
    for w in words:
        start, end = float(w["start"]), float(w["end"])
        if not 0 <= start <= end or not math.isfinite(end):
            raise ValueError("Invalid word timing")
        if w["word"].strip() and any(a <= (start+end)/2 <= b for a, b in spans):
            clean.append({"word": w["word"].strip(), "start": start, "end": end})
    return clean


_retry_at = {}


def transcribe(audio, model, max_silence, min_probability, duration):
    primary = endpoint("LISTENER_ASR_URL")
    secondary = endpoint() if os.getenv("LISTENER_ASR_FALLBACK") == "1" else ""
    fields = {"model": model, "response_format": "verbose_json", "language": "en"}
    try:
        if secondary and secondary != primary and time.monotonic() < _retry_at.get(primary, 0):
            raise Deferred
        timeout = httpx.Timeout(90+duration*12, connect=5)
        result = post(primary, "transcriptions", audio, fields, timeout)
        if _retry_at.pop(primary, None):
            print("Primary transcription restored", flush=True)
    except Deferred:
        if not secondary or secondary == primary:
            raise
        if time.monotonic() >= _retry_at.get(primary, 0):
            print("Primary transcription unavailable, using private backup", flush=True)
            _retry_at[primary] = time.monotonic() + 90
        fields["model"] = os.getenv("LISTENER_BACKUP_MODEL", "small.en")
        result = post(secondary, "transcriptions", audio, fields, 90+duration*12)
    return accepted(result, max_silence, min_probability)


def diarize(audio, words, duration):
    import numpy as np
    import db
    from speakerid import SpeakerDB

    timing = [{"start": w["start"], "end": w["end"]} for w in words]
    conn = db.connect()
    threshold = db.cfg(conn, "diar_cluster_threshold", 0.60)
    minimum = db.cfg(conn, "voice_min_new_secs", 2.0)
    conn.close()
    result = post(endpoint(), "diarize", audio, {"words": json.dumps(timing),
                  "cluster_threshold": str(threshold)}, 90+duration*12)
    import ear
    speakers = SpeakerDB()
    library = ear.reference_set(speakers.conn)
    evidence = {}
    labels = {}
    for key, item in result["embeddings"].items():
        if item:
            vector = np.asarray(item["vector"], dtype=np.float32)
            if vector.shape != (192,) or not np.isfinite(vector).all():
                raise ValueError("Invalid speaker embedding")
            seconds = float(item["seconds"])
            if not math.isfinite(seconds) or seconds < 0:
                raise ValueError("Invalid voice duration")
            guess = ear.rank(library, vector)
            label, _, sid = speakers.identify(vector, create_unknown=False)
            prior = speakers.conn.execute("SELECT status,do_not_profile FROM speakers WHERE id=?", (sid,)).fetchone()
            protected = prior and (prior["status"] == "ignored" or prior["do_not_profile"])
            if guess and not protected:
                who, score, margin, learned = guess
                evidence[key] = (who, score, margin, seconds)
                if learned and seconds >= 2:
                    label, sid = library[who][0], who
            if sid is None and seconds >= minimum:
                label, _, sid = speakers.identify(vector, create_unknown=True)
            labels[key] = (label, sid)
    turns = result["turns"]
    for turn in turns:
        turn["name"], turn["speaker_id"] = labels.get(turn["speaker"], ("?", None))
        turn["evidence"] = evidence.get(turn["speaker"])
    speakers.conn.close()
    return turns
