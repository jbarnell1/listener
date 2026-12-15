# Listener on a CPU-only server

Run a single application instance. The app, queue, database, voice matching, review and scheduled jobs live on that host. Only model inference runs on GPUs. The default local setup is unchanged without gateway settings.

## Deploy

Use Docker Compose with raw env file support. In this directory create private, private/home and data as mode 0700 directories owned by UID 1000. Set LISTENER_GPU_URL to the private HTTPS origin of your trusted gateway and LISTENER_INGEST_SECRET to a strong unique value in a protected .env file. Configure the existing application variables in private/app.env, one raw KEY=value per line. Do not commit secrets. The dashboard is bound to host loopback on port 18080. Place it behind an owner-only HTTPS proxy that strips /listener. Never publish the dashboard. Keep ingest and telemetry on their separate signed paths. Verify /healthz and the phone queue before decommissioning the original host.

When migrating, stop all old writers and automatic restarts first. Use SQLite's online backup API. Transfer that snapshot and the matching chunks directory through an authenticated encrypted channel. Run migrate_paths.py against the destination before starting. Retain the old copy offline for rollback. Keep provider credentials private and limited to the integrations on this host. Check the configured retention period, Google sync, VAPID identity, SMTP and any rclone destination before starting the scheduler. Do not start two schedulers. Run docker compose up -d --build --wait. If the new host has already accepted uploads, reconcile those before rolling back.

## Compute contract

The shared HTTPS gateway on the private tailnet implements POST /v1/audio/transcriptions (verbose JSON with word timestamps), /v1/audio/diarize (turns and 192-dimensional speaker vectors) and /api/chat (Ollama). Listener sends normalized clips and only word timings to the diarizer. Speaker matching stays local. Local prompt processing may send sensitive text to the configured inference host. Set LISTENER_LLM_URL only to override the chat origin. The assistant requests interactive priority and the worker uses background priority. Configure both models on the gateway, and verify that no gateway or model server retains request bodies or forwards them to a cloud backend. Restrict access in the tailnet ACL.

## Optional smaller CUDA node

For a Pascal-class GPU start with small.en and INT8 with float32 accumulation. Verify CUDA 12, cuDNN 9 and an appropriate CTranslate2 binary on the actual device before use. CUDA 13 builds may omit this architecture. In a dedicated Python 3.12 environment on the GPU PC install requirements-asr.txt and preload a trusted local CTranslate2-format Whisper model including tokenizer files. Set ASR_MODEL_DIR to that directory and ASR_TOKEN_FILE to a restricted file containing a unique random 64-character hex token. Launch from this directory with:

```
python -m uvicorn asr_node:app --host 127.0.0.1 --port 18765 --no-access-log
```

Put the loopback endpoint behind tailnet-only HTTPS. Authorize only the app host. There is no database, queue, account sync or speaker enrollment on this node. It processes a single authenticated, size-limited 16 kHz mono PCM WAV in memory and rejects concurrent requests. Keep the model local. Verify a synthetic clip first. Then put a copy of the shared token in private/home/asr.key on the app host and set LISTENER_ASR_TOKEN_FILE=/home/listener/asr.key, LISTENER_ASR_URL to the private node origin and LISTENER_ASR_MODEL=small.en in private/app.env. Recreate the app container. This route handles transcription only. Diarization and chat still use the shared gateway. Unavailable nodes defer work. No automatic cloud or secondary-host fallback. Remove both ASR override settings to intentionally return transcription to the shared gateway.

A pending queue is subject to the existing audio retention window. Monitor the oldest pending timestamp during outages. Word timestamps differ from WhisperX forced alignment. Review a representative sample for speech recognition and speaker accuracy before enabling automatic calendar writes.

### Windows worker

Use a private directory outside the repository. Allow only the worker account and system administrators to read it. Copy asr_node.py, windows_asr.py, and requirements-asr.txt there. Create a Python 3.12 venv named .venv in that folder, then install the pinned requirements. The launcher loads the CUDA libraries from the venv in this process only. No system CUDA PATH edits are necessary.

Place the trusted CTranslate2 model under small.en alongside the launcher, or set ASR_MODEL_DIR to the absolute model directory. Match LISTENER_ASR_MODEL on the application host. The node always uses its configured model. Store the separate application token in asr.key. Keep both the key and any test audio outside source control.

For an offline benchmark, place a synthetic test.wav (16 kHz mono PCM16) in the directory. Run these in order, checking that all three test runs produced the expected number of words.

```powershell
.\.venv\Scripts\python.exe windows_asr.py --test
.\.venv\Scripts\python.exe windows_asr.py
```

For unattended use, run the second command as a limited Windows startup task with absolute paths, the worker directory as working directory and no execution time limit. The server binds to 127.0.0.1:18765. Confirm an unauthenticated POST returns 403 before publishing through private HTTPS. Limit the tailnet grant to the application host and this one port. Tailscale HTTPS certificates can disclose the device DNS name in public certificate transparency logs. Verify a synthetic request from the actual application container before switching the production route. When decommissioning, remove the route, stop and disable the task, then retire the token on both sides.

### Private tailnet entry point

To serve the dashboard at /listener/ on a dedicated HTTPS port, use the optional Uvicorn target tailnet:app instead of app:app. Omit --root-path and leave LISTENER_BASE_PATH unset. Set LISTENER_OWNER_LOGIN to the exact Tailscale account and LISTENER_ORIGIN to the lab HTTPS origin without a path. Serve the whole origin through Tailscale Serve to the loopback port, preserving the /listener prefix. The mount checks Serve identity and the origin for browser writes. It trusts a local reverse proxy, so do not expose the port to an untrusted network or proxy. The signed POST endpoints are /listener/ingest and /listener/telemetry. Keep the dashboard private. Confirm an unauthorized request is refused before using real data.

For an existing deployment that must keep a previous URL, legacy_relay:app is a stateless compatibility proxy. Run it on the old machine in place of the old app, bound to loopback with access logging off. Supply the same two variables plus LISTENER_OLD_ORIGIN for same-origin browser writes. The previous private proxy must provide a verified Tailscale login. The relay machine must reach the new HTTPS origin as the owner. Limit any existing external upload mapping to the exact signed POST endpoints, never the entire proxy. The relay forwards only the needed device and browser headers. It has no database or credentials. A connection failure leaves uploads unacknowledged, so a queued client can retry. Retire the relay once clients use the new address.

The old host's listener.sh recognizes a per-user cutover marker in ~/.listener-cutover/hold or ~/.listener-cutover/live. With either marker present, including during watchdog runs, it delegates to ~/.listener-cutover/relay/relay.sh with the original arguments. Supply this local script before placing a marker. Keep that directory private to the service user. The script should wait during hold and manage only the loopback relay during live operation. A missing relay fails closed. Do not remove the marker to recover from a relay error. A true rollback requires stopping the new writer and reconciling its new uploads and integration state first.
