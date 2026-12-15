"""Private Listener entry point. Use only on loopback behind Tailscale Serve."""
import os
from fastapi import FastAPI, Request
from fastapi.responses import Response
from app import app as listener, lifespan, page, scheduler, tpl
import noticing
import voice_review

voice_review.register(listener, page)
tpl.env.globals["voice_review"] = True
scheduler.add_job(noticing.collect, "interval", minutes=5, max_instances=1,
                  coalesce=True, id="observations", replace_existing=True)

app = FastAPI(lifespan=lifespan, docs_url=None, openapi_url=None, redoc_url=None)
app.mount("/listener", listener)


@app.middleware("http")
async def owner_only(request: Request, call_next):
    login = os.getenv("LISTENER_OWNER_LOGIN", "").strip().casefold()
    origin = os.getenv("LISTENER_ORIGIN", "").rstrip("/")
    if not login or not origin.startswith("https://"):
        return Response(status_code=503)
    users = request.headers.getlist("tailscale-user-login")
    if len(users) != 1 or users[0].casefold() != login:
        return Response(status_code=403)
    if request.method not in ("GET", "HEAD") and request.url.path not in (
            "/listener/ingest", "/listener/telemetry"):
        if request.headers.get("origin") != origin:
            return Response(status_code=403)
    response = await call_next(request)
    response.headers["Cache-Control"] = "private, no-store"
    response.headers["Referrer-Policy"] = "no-referrer"
    response.headers["X-Frame-Options"] = "DENY"
    return response
