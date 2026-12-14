"""Optional stateless English speech inference. Run behind private HTTPS on loopback only."""
import hmac
import io
import os
import threading
import wave
from pathlib import Path

from fastapi import FastAPI, HTTPException, Request
from starlette.concurrency import run_in_threadpool

app = FastAPI(docs_url=None, openapi_url=None, redoc_url=None)
slot = threading.Lock()
MAX_BYTES = 8 * 1024 * 1024
_model = None


def recognize(data):
    global _model
    import numpy as np
    from faster_whisper import WhisperModel

    with wave.open(io.BytesIO(data), "rb") as wav:
        if (wav.getframerate(), wav.getnchannels(), wav.getsampwidth()) != (16000, 1, 2):
            raise ValueError
        samples = np.frombuffer(wav.readframes(MAX_BYTES // 2), dtype="<i2").astype(np.float32) / 32768
    if not len(samples):
        raise ValueError
    if _model is None:
        _model = WhisperModel(os.environ["ASR_MODEL_DIR"], device="cuda", compute_type="int8_float32",
                              local_files_only=True)
    segments, _ = _model.transcribe(samples, language="en", word_timestamps=True, beam_size=3,
                                    condition_on_previous_text=False)
    rows, words = [], []
    for s in segments:
        rows.append(dict(start=s.start, end=s.end, text=s.text, avg_logprob=s.avg_logprob,
                         no_speech_prob=s.no_speech_prob))
        words.extend(dict(start=w.start, end=w.end, word=w.word) for w in s.words or [])
    return {"segments": rows, "words": words}


@app.post("/v1/audio/transcriptions")
async def infer(request: Request):
    token = Path(os.environ["ASR_TOKEN_FILE"]).read_bytes().strip()
    if len(token) < 32 or not hmac.compare_digest(request.headers.get("authorization", "").encode(),
                                                   b"Bearer " + token):
        raise HTTPException(403)
    if request.headers.get("content-type") != "audio/wav":
        raise HTTPException(415)
    if not slot.acquire(False):
        raise HTTPException(503)
    try:
        body = bytearray()
        async for part in request.stream():
            if len(body)+len(part) > MAX_BYTES:
                raise HTTPException(413)
            body.extend(part)
        return await run_in_threadpool(recognize, body)
    except (wave.Error, EOFError, ValueError):
        raise HTTPException(400, "Invalid clip") from None
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "Inference unavailable") from None
    finally:
        slot.release()
