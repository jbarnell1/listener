"""Compatibility for a former Listener URL. Bind only to loopback behind Serve.

The old site keeps no queue, data, model, or jobs. The lab checks signed uploads.
"""
import os
from urllib.parse import urlsplit

import httpx
from fastapi import FastAPI, Request
from fastapi.responses import Response, StreamingResponse
from starlette.background import BackgroundTask

app = FastAPI(docs_url=None, openapi_url=None, redoc_url=None)


def destination():
    value = os.environ["LISTENER_ORIGIN"].rstrip("/")
    u = urlsplit(value)
    if (u.scheme != "https" or not u.hostname or not u.hostname.endswith(".ts.net")
            or u.username is not None or u.path or u.query or u.fragment):
        raise ValueError("Expected a tailnet HTTPS origin")
    return value


@app.api_route("/{rest:path}", methods=["GET", "POST", "HEAD"])
async def relay(rest: str, request: Request):
    if rest == "healthz" and request.method == "GET":
        return {"relay": True}
    if "\\" in rest or "%" in rest or any(p in (".", "..") for p in rest.split("/")):
        return Response(status_code=400)
    headers = {}
    if rest in ("ingest", "telemetry"):
        if request.method != "POST" or not request.headers.get("x-sig"):
            return Response(status_code=401)
        for k in ("x-sig", "x-ts", "x-device", "x-seq", "x-mark"):
            if k in request.headers:
                headers[k] = request.headers[k]
    else:
        login = os.environ["LISTENER_OWNER_LOGIN"].strip().casefold()
        users = request.headers.getlist("tailscale-user-login")
        if not login or len(users) != 1 or users[0].casefold() != login:
            return Response(status_code=403)
        if request.method == "POST":
            if request.headers.get("origin") != os.environ["LISTENER_OLD_ORIGIN"].rstrip("/"):
                return Response(status_code=403)
            headers["origin"] = destination()
    for k in ("content-type", "hx-request", "range", "accept"):
        if k in request.headers:
            headers[k] = request.headers[k]
    data = bytearray()
    async for chunk in request.stream():
        if len(data) + len(chunk) > 25 * 1024 * 1024:
            return Response(status_code=413)
        data.extend(chunk)
    url = httpx.URL(destination() + "/listener/").copy_with(
        path="/listener/" + rest, query=request.scope["query_string"] or None)
    client = httpx.AsyncClient(trust_env=False, follow_redirects=False, timeout=180)
    try:
        req = client.build_request(request.method, url, headers=headers, content=bytes(data))
        result = await client.send(req, stream=True)
    except httpx.HTTPError:
        await client.aclose()
        return Response(status_code=503)

    async def finish():
        await result.aclose()
        await client.aclose()

    keep = ("content-type", "content-encoding", "content-range", "accept-ranges", "location",
            "hx-redirect", "hx-trigger", "service-worker-allowed", "cache-control", "x-frame-options")
    return StreamingResponse(result.aiter_raw(), status_code=result.status_code,
                             headers={k: result.headers[k] for k in keep if k in result.headers},
                             background=BackgroundTask(finish))
