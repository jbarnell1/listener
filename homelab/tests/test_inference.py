import pytest

import inference


def test_private_origins(monkeypatch):
    for url in ("http://example.ts.net", "https://example.org", "https://user@example.ts.net",
                "https://a.ts.net/b", "https://a.ts.net.example.org"):
        monkeypatch.setenv("LISTENER_GPU_URL", url)
        with pytest.raises(ValueError):
            inference.endpoint()
    monkeypatch.setenv("LISTENER_GPU_URL", "https://gpu.example.ts.net:10434")
    assert inference.chat_url() == "https://gpu.example.ts.net:10434/api/chat"


def test_no_silence():
    good = {"text": "bring the umbrella", "start": 0, "end": 1, "no_speech_prob": 0.01, "avg_logprob": -0.2}
    bad = dict(good, start=1, end=2, no_speech_prob=0.95)
    words = [{"word": " hello", "start": 0, "end": .9}, {"word": " no", "start": 1, "end": 2}]
    got = inference.accepted({"words": words, "segments": [good, bad]}, 0.6, -1)
    assert [w["word"] for w in got] == ["hello"]


def test_busy_defers_without_fallback(tmp_path, monkeypatch):
    clip = tmp_path/"private.wav"
    clip.write_bytes(b"test")
    calls = []

    def busy(url, **opts):
        calls.append(url)
        assert opts["files"]["file"][0] == "clip.wav" and not opts["follow_redirects"]
        assert not opts["trust_env"]
        return inference.httpx.Response(503)

    monkeypatch.setattr(inference.httpx, "post", busy)
    monkeypatch.setenv("LISTENER_GPU_URL", "https://gpu.example.ts.net")
    with pytest.raises(inference.Deferred):
        inference.transcribe(clip, "small.en", .6, -1, 1)
    assert calls == ["https://gpu.example.ts.net/v1/audio/transcriptions"]
