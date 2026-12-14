from fastapi.testclient import TestClient

import asr_node
import inference


def test_node(monkeypatch, tmp_path):
    key = tmp_path / "node.key"
    key.write_text("k"*64)
    monkeypatch.setenv("ASR_TOKEN_FILE", str(key))
    monkeypatch.setenv("LISTENER_ASR_TOKEN_FILE", str(key))
    monkeypatch.setenv("LISTENER_ASR_URL", "https://asr.example.ts.net")
    client = TestClient(asr_node.app)
    path = "/v1/audio/transcriptions"
    assert client.post(path, content=b"x").status_code == 403
    headers = {"Authorization": "Bearer "+"k"*64, "Content-Type": "audio/wav"}
    with asr_node.slot:
        assert client.post(path, content=b"x", headers=headers).status_code == 503
    monkeypatch.setattr(asr_node, "recognize", lambda b: {"words": [], "segments": []})
    def post(url, **opts):
        assert url == "https://asr.example.ts.net"+path
        assert not opts["trust_env"] and not opts["follow_redirects"]
        return client.post(path, content=opts["content"], headers=opts["headers"])
    monkeypatch.setattr(inference.httpx, "post", post)
    clip = tmp_path/"file"
    clip.write_bytes(b"synthetic")
    assert inference.transcribe(clip, "small.en", .6, -1, 1) == []
