import hashlib
import hmac
import time

import httpx
from fastapi.testclient import TestClient

import legacy_relay
import tailnet


def test_private_mount(monkeypatch, seeded):
    origin = "https://lab.example.ts.net:10116"
    monkeypatch.setenv("LISTENER_OWNER_LOGIN", "owner@example.test")
    monkeypatch.setenv("LISTENER_ORIGIN", origin)
    client = TestClient(tailnet.app)
    path = "/listener/healthz"
    assert client.get(path).status_code == 403
    assert client.get(path, headers={"Tailscale-User-Login": "other@example.test"}).status_code == 403
    client.headers["Tailscale-User-Login"] = "owner@example.test"
    assert client.get(path).status_code == 200
    assert client.get("/listener/manifest.webmanifest").json()["start_url"].startswith("/listener")
    assert client.post("/listener/settings", headers={"Origin": "https://other.example"}).status_code == 403
    assert client.post("/listener/ingest", content=b"audio").status_code == 401
    body = b"RIFF" + bytes(64)
    ts = str(int(time.time()))
    sig = hmac.new(b"test-shared-secret", ts.encode() + body, hashlib.sha256).hexdigest()
    response = client.post("/listener/ingest", content=body, headers={"X-Ts": ts, "X-Sig": sig, "X-Seq": "10"})
    assert response.status_code == 200 and response.json()["acked"]


def test_old_phone_path(monkeypatch):
    monkeypatch.setenv("LISTENER_OWNER_LOGIN", "owner@example.test")
    monkeypatch.setenv("LISTENER_ORIGIN", "https://lab.example.ts.net:10116")
    monkeypatch.setenv("LISTENER_OLD_ORIGIN", "https://old.example.ts.net")
    sent = []

    async def capture(self, req, **opts):
        sent.append(req)
        return httpx.Response(200, stream=httpx.ByteStream(b'{"acked":3}'))

    monkeypatch.setattr(httpx.AsyncClient, "send", capture)
    client = TestClient(legacy_relay.app)
    assert client.get("/").status_code == 403
    assert client.post("/ingest").status_code == 401
    assert not sent
    result = client.post("/ingest", content=b"sample",
                         headers={"X-Sig": "demo", "X-Mark": "1", "X-Device": "example",
                                  "Cookie": "omit", "Tailscale-User-Login": "untrusted"})
    assert result.json()["acked"] == 3
    req = sent[0]
    assert str(req.url) == "https://lab.example.ts.net:10116/listener/ingest"
    assert req.content == b"sample" and req.headers["X-Mark"] == "1"
    assert "tailscale-user-login" not in req.headers and "cookie" not in req.headers
