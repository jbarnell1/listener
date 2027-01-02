# Decision Log (ADRs) & Open Questions

Short, dated records of *why* we chose something. Newest first. When a decision
is reversed, add a new entry rather than editing the old one.

## Decisions

### ADR-067 - One phone app, named Saturday, over separate servers
**2027-01-02.** Extends ADR-065. The app opens on Today and recording is one of five screens, so
its name is now Saturday. Listener stays the name of the recording feature, its notification and
its Quick Settings tile. The app ID and signing key do not change, so an update keeps its data.
Longer pages (weekend plan, schedule, notebook, Commonplace, transcripts) open in the browser.
Building them again inside the app was rejected, because every feature would then be built twice.
The servers stay separate: one can fail or restart alone, and transcripts stay out of the planner.

### ADR-065 - The app opens on Today, and shows reminders without a push service
**2026-12-29.** Extends ADR-063. The existing app gains Today, Remember and Settings, so pairing,
the encrypted queue and the signing identity carry over. Recording has its own screen and shares
no switch with reminders. A push service would see the traffic and needs an account, so the phone
fetches cards ahead over the private network and uses local alarms. Showing a card that the
server has not handed over would duplicate ntfy, so only held cards are shown. Leaving a place
counts only after a stop, and the phone keeps where it is now, never where it has been. A place
prompt is never reported. Exact alarms are optional, because Android asks the owner for them and
the server covers a late one.

### ADR-063 - Reminders at a place, with locations kept on the phone
**2026-12-29.** The Android app gains saved places and reminders shown on arrival. Google
Play services geofencing reports a stay of about three minutes within 150 m, so the app never
polls for location and driving past does nothing. It works separately from the microphone, and
location is off until the owner turns it on. Coordinates stay in the phone's encrypted store.
A private Saturday planner can hold the same list, by place name and text only, and never
learns about a visit. A visit gets one notification however long the list is, and an item shows at most once a day.
A place name the phone does not know is matched by the owner once, never guessed.
A reminder is finished only by the owner. Play services is a proprietary
dependency; the framework's own proximity alerts were rejected because they need frequent
location fixes and have no concept of staying. Finishing a reminder from a purchase or from
something Listener heard is left for later and would be off by default.

### ADR-062 - Keep listening through a low battery, restarts and the time limit
**2026-12-29.** Refines ADR-058 and ADR-061 with an optional setting, off by default. Android
14 and later refuse a microphone service started at boot or from the background, but a service
that is already running keeps its access. With **Keep listening** on, a low battery, full
storage or failing microphone therefore holds the session with the recorder released instead
of ending it. Android restarts the service if it ends the process. A reboot or app update
cannot be recovered without the owner, so a notification offers one tap to resume. A manual
pause survives all of these, Stop clears the request, and trials never restart.

### ADR-061 - Distinguish a manual microphone pause from ending a session
**2026-12-14.** Keep the existing foreground session and its notification during manual
pause. Release the recorder, finish the clip, clear lead-in and marks, and require an
explicit Resume. Resume rechecks media and call state. Time and battery limits still
apply. A stopped service cannot be restarted with a stale Resume action.

### ADR-059 - Local speech gating and temporary audio interruptions
**2026-12-14.** Refines ADR-058. A quiet and modulation check inspired by ADR-053 gates
WebRTC voice activity detection to reduce noise uploads while retaining a short lead-in.
Android manages capture power. Media playback and competing recorders suspend selection
within an active session so switching apps does not require a manual restart.

### ADR-058 - Optional Android capture client
**2026-12-14.** Supersedes the phone-only-as-browser part of ADR-005 and ADR-027.
An optional native microphone foreground service supports screen-off sessions with visible controls
and a battery trial, while reusing the signed ingest endpoint and existing PC pipeline. The board
still works independently, and the PWA remains the dashboard.

### ADR-057 - Share-ready: AGPL-3.0, household values out of the tree, CI
**2026-11-14.** The repository is public and about to be posted, so it has to be usable and
safe for strangers. **License:** GNU AGPL v3.0 for the firmware, server code and docs
(including the hardware notes); it matches the author's other self-hosted projects and keeps
hosted forks open. Dependencies, models and parts keep their own terms
(`docs/THIRD_PARTY.md`). **No household values in the tree:** firmware sketches carry
placeholders, and the two `secrets.h` sketches take `LISTENER_BASE_URL` from `secrets.h` (the
build stops with an error if it is missing; `secrets.example.h` shows the shape). The server
reads the dashboard address, time zone, VAPID contact, database path and data folder from the
environment (`LISTENER_DASHBOARD_URL`, `LISTENER_TZ`, `LISTENER_VAPID_SUBJECT`, `LISTENER_DB`,
`LISTENER_DATA_DIR`). `listener.sh` still defaults to `--root-path /listener` (ADR-056) but
accepts `LISTENER_ROOT_PATH`, because a fresh install has no prefix-stripping proxy. History
is not rewritten: values committed earlier stay in old commits and are treated as exposed.
**Checks:** `requirements-web.txt` is pinned to the versions the reference install runs (a
fresh install had started failing on `mcp` 2.x); CI runs ruff, a test suite against invented
demo data (`homelab/demo_seed.py`) and gitleaks, and a separate workflow compiles the firmware
with a pinned ESP32 core. Rejected: a Docker image for the GPU pipeline (three conflicting
CUDA environments, one tested host) and MIT (does not keep hosted forks open).

### ADR-056 - One launcher, always under /listener
**2026-10-07.** The dashboard is served by Tailscale at `/listener` (prefix stripped), and the
base-path work of 2026-07-24 makes every link, the manifest and the service worker follow the
mount root. But two launchers disagreed: `start_listener.sh` (boot) passed `--root-path
/listener` and loaded no credentials, while `homelab/listener.sh` (`listener restart` and the
watchdog) loaded `~/.listener.env` but passed no root path. The process running since a
watchdog restart on 2026-09-30 therefore linked its scripts at the host root (404 through
Tailscale) and served a manifest scoped to `/`, which on Android would claim every app on the
host. Now `listener.sh up` is the only launch path (the boot script delegates to it) and always
passes `--root-path /listener`. Checked before deploying by driving the app as uvicorn would:
all links under `/listener/`, assets 200, manifest scope `/listener/`, and the Funnel's
`/ingest` and `/telemetry` still route (401 unsigned). The `LISTENER_BASE_PATH` mount stays for
a proxy that keeps the prefix; it is not used here.

### ADR-055 - Dashboard-tunable diarization sensitivity (brief interjections)
**2026-06-26.** Brief 1–2 s interjections were sometimes missed and their words attributed to
the dominant speaker. This is NOT a one-speaker-per-chunk limit (pyannote detects multiple
speakers within a chunk fine) - it's the diarizer being conservative on very short turns. The
`SpeakerDiarization`/`VBxClustering` pipeline (pyannote 4.0.4, community-1) exposes
`clustering.threshold` (trained default 0.60); LOWER splits a chunk into separate speakers more
readily (catches interjections) at the risk of over-splitting one person into extra "unknowns".
Exposed as a **dashboard knob** ("Diarization sensitivity", `diar_cluster_threshold`); `identify.py`
re-instantiates the warm pipeline with it (safe default = 0.60, no change). Takes effect after the
warm pipeline reloads (~3 min idle or restart). New recordings only - an experimental tradeoff to
tune against real audio, not a one-size default change.

### ADR-054 - Timeline review view + export, and assistant always-answers + thinking indicator
**2026-06-26.** Two review/UX fixes. **(1) Timeline** (`/timeline`): a chronological,
cross-conversation view (segments across all transcripts in a time window, since topics split
one talk across several transcripts), with a start/end datetime filter, per-line playback, and
a `.txt` export (`/timeline.txt`). Linked from the header (🕑). **(2) Assistant robustness:** the
agent loop hit `MAX_STEPS` (6) while still calling tools and exited with **no final answer**
(e.g. "summarize last night" = 1 list + 5 gets). Now `MAX_STEPS=10` and, if the cap is reached
mid-tool-use, it makes one **forced no-tools call** so the user always gets a response; the chat
shows a pulsing **"💭 thinking…"** indicator (updates to "🔧 running <tool>…") so it's clear it's
working vs. stopped, with a "(no answer)" fallback. `LSplay` moved to `base.html` (shared by
transcript + timeline).

### ADR-053 - On-device steady-noise rejection (RMS coefficient-of-variation)
**2026-06-18.** The firmware now does an elementary speech check before keeping a segment:
it tracks each in-segment frame's RMS and, at close, computes the **coefficient of variation**
(std/mean). Steady noise (fan, road, hum) has near-constant energy → low CV; speech rises and
falls with syllables → high CV. A segment is dropped (not written to NAND, not uploaded) only
if `CV < CV_MIN` (default 0.22) - deliberately **biased to keep**: anything with modulation
passes, and **marked (REC) captures bypass the check entirely**, so real speech is never
dropped. Single spikes are already rejected by the onset debounce; this targets sustained
noise. Cost is negligible (arithmetic on the RMS already computed for VAD - no FFT), so it's
~free; the value is cleaner data (fewer junk uploads / NAND writes / homelab GPU), not battery
(the radio is already minor with 30-min batching). Rejected word-count thresholds as a noise
signal - they'd drop short, valuable utterances; confidence gates (ADR-038) + skip-on-silence
(ADR-048) remain the server-side filter. Tunable via the `seg cv=` debug print.

### ADR-052 - Google items carry the triggering snippet + a dashboard backlink
**2026-06-18.** Google tasks/events now include, beyond the `via Listener · <who>` attribution,
the **source quote** that triggered them and a **backlink** to the source conversation
(`<dashboard>/transcripts/<id>`) so you get context where you act on it. The quote is behind a
`google_include_quote` toggle (default on): only `owner==me` items reach Google, but a quote can
still contain another person's words ("can you grab milk?"), so the toggle lets the user keep
ADR-042's stricter posture if they want. The backlink is tailnet-only (no content leaves the box -
just a URL). Dashboard base is `dashboard_url` meta (default the tailnet host).

### ADR-051 - Word-trimmed speaker embeddings (tight voiceprints + ID)
**2026-06-18.** The ECAPA embedding that identifies a speaker AND becomes their stored
voiceprint (running-mean centroid in `embeddings`) was computed over the **raw diarization
turn**, which carries silence before/after (and between) the actual speech - diluting both
identification and training. Now `wordattribute` passes WhisperX word timings to the warm
diarizer, which assigns each word to its diarized speaker and embeds only the **merged word
spans** (tiny inter-word gaps bridged, ≤0.4 s) - speech only. A diarized turn with no
transcribed words contributes no embedding (it's noise, not a person), which also reinforces
the phantom-speaker filter. Raw-turn embedding remains a CLI fallback when no word timing is
supplied.

### ADR-050 - Warm-aware GPU gate (fixes the warm-server deadlock)
**2026-06-18.** ADR-049's warm models exposed a deadlock: warm Whisper/pyannote (~5–6 GB) +
the resident Ollama LLM (~5–6 GB) fill the 12 GB card, so the gate's free-VRAM floor (3072 MB)
could **never** clear once warm - and the worker, looping in the *deferred* branch, never
reached the idle-unload code, so the models stayed resident forever, blocking themselves.
Fix: `gpu_gate.status(assume_loaded=True)` **skips the free-VRAM floor when our models are
already resident** and gates only on utilization (the real "is a game rendering" signal -
the floor only matters cold, as an OOM guard before loading). The worker passes
`assume_loaded=warm`, and only **unloads after 3 consecutive deferred cycles** of sustained
contention (`WARM_DEFERS_TO_UNLOAD`), retrying briefly (`WARM_RETRY_SECS=6`) on transient
util blips - which are usually residual util from our *own* just-finished chunk - so it
doesn't thrash model loads. Net: cold→load past a clear window, then drain the backlog warm,
unloading only on real GPU contention or 180 s idle.

### ADR-049 - Warm model servers: load WhisperX/pyannote/ECAPA once, not per chunk
**2026-06-18.** Root-cause fix for the queue backup: `wx_align.py` and `identify.py` were
one-shot scripts that **reloaded ~3–6 GB of models on every chunk**, so per-chunk wall-clock
was dominated by model loading (4–5× *slower* than real-time → unbounded backlog even on
sparse speech). Both now run as **persistent `--serve` workers** (model cached in VRAM, one
JSON request per stdin line, result on a sentinel-prefixed stdout line); `wordattribute.py`
keeps long-lived `Popen` handles and a timeout watchdog that **kills a hung server** (so a
degenerate chunk still can't wedge the queue, ADR-048). Warm, the pipeline runs ~3× *faster*
than real-time, and since the device can't generate audio faster than real-time, the queue
drains faster than it fills - steady-state backup becomes impossible. To respect the shared
desktop GPU, the worker **unloads the warm models after 180 s idle** (`LISTENER_MODEL_IDLE`),
reloading on the next batch; the GPU gate still guards against fighting the desktop. WhisperX
reloads only when the model or name-bias changes; `SpeakerDB` is re-read per request so new
enrollments take effect immediately. Makes the day/night priority split optional.

### ADR-048 - Pipeline hardening: skip-on-silence + duration-scaled stage timeouts
**2026-06-18.** Two cheap guards so a bad chunk can't wedge the (single-threaded) worker
again (root-caused after the 2.7k overnight backlog + the ECAPA `torch.cat` hang on a
noise chunk). **(a) Skip-on-silence:** if WhisperX returns no words, skip the expensive
diarization + ECAPA stages and the LLM intent/tagging entirely - store an empty transcript
and move on (most over-captured noise chunks cost ~nothing now). **(b) Duration-scaled
timeouts:** each subprocess stage gets `timeout ≈ base + k·audio_seconds` (whisper 90+12·s,
diarize 60+10·s) raised as a catchable `RuntimeError` (not `SystemExit`), so a genuine long
multi-speaker conversation isn't killed but a degenerate micro-turn explosion is skipped
after a bounded wait. Belt-and-suspenders on top of the real fix (dialed-in VAD); the
pipeline now degrades gracefully on bad input regardless of capture tuning.

### ADR-047 - Firmware power management: WiFi radio duty-cycling (mic stays always-on)
**2026-06-18.** The continuous build keeps WiFi **off** and only powers the radio for a
short window - during silence - to drain the NAND ring + send telemetry, then turns it off
(`serviceNetwork()`/`wifiOff()`). Associated-WiFi was the dominant draw on an always-listening
device. Rejected deep/light sleep for the main loop: the mic + I2S VAD must sample
continuously, so the CPU/mic stay on; only the radio duty-cycles. CPU down-clocking
(`POWER_CPU_SCALE`, 80 MHz idle) is provided but **default-off** pending OPI-PSRAM/I2S
validation. Known tradeoff: capture pauses during the ~5–15 s upload window (single-core);
a dual-core networking task is the future refinement. Implements the deferred power half of
ADR-018 (issue #10).

### ADR-046 - Device health alerts: battery + offline, push-first/email-fallback
**2026-06-18.** The homelab proactively alerts on device health: **battery ≤25%** ("charge
me"), **≥90%** ("unplug me"), and **no telemetry for 30 min** ("turn on your hotspot"). Each
fires **once per crossing** (state in `meta`, hysteresis 25/35 + 90/80; stale flag cleared
when the device checks in) so there's no spam - `alerts.on_telemetry` on each `/telemetry`,
plus a 10-min `check_stale` scheduler job. Delivery is **push-first, email-fallback**:
`push.broadcast()` (Web Push / VAPID via `pywebpush`, `push.py`) is tried first, falling back to
the existing SMTP mailer (ADR-024). Subscriptions live in `push_subs`; the VAPID keypair is
generated once into `~/.listener-push/`. The PWA (installed to the Android home screen) registers
via Settings → "Enable phone notifications"; the service worker shows the alert and focuses the
dashboard on tap. Closes the device-side of the "turn on your hotspot" reminder.

### ADR-045 - V1 on-device codec = IMA ADPCM (4:1); Opus deferred. Resolves Q-F2
**2026-06-17.** The continuous-capture firmware encodes with **IMA ADPCM** (4-bit, 4:1
compression, integer-only, ~no CPU/RAM cost, no external library) wrapped in a WAV
container the homelab already decodes via ffmpeg `normalize()`. Chose this over on-device
**Opus** for V1 because there is **no Arduino Opus encoder** for the ESP32-S3 (vendoring
libopus/esp-adf is a multi-day port with PSRAM/CPU-budget risk) and ADPCM already solves
the only hard requirement - raw 16 kHz won't fit NAND (ADR-002): 256 kbps → 64 kbps (8 KB/s) gives
**~4.6 h of actual recorded audio** on the 128 MB W25N01 (134 MB ÷ 8 KB/s). Because VAD only
stores speech, that stretches to many more wall-clock hours when speech is sparse (~27%
speech density ≈ a ~17 h day), but a heavy-talking day can fill the buffer in well under a
workday - so periodic upload still matters. (Corrects an earlier "~17 h capacity" overstatement.) Opus stays a **later compression
pass** (smaller batches → less radio-on time/power) once the continuous loop is proven in
the field. Matches ADR-002's "ADPCM first, Opus later" guidance and **resolves Q-F2**.
Firmware staged: prove NAND page write/read/erase round-trip on the assembled board first
(only the JEDEC ID had been verified), then VAD + PSRAM pre-roll (ADR-003) → ADPCM → NAND
ring buffer → batched signed upload, radio off between (ADR-018).

### ADR-044 - In-dashboard Google re-auth + transcript snippet playback
**2026-06-17.** Two friction fixes. (1) **Re-auth from the UI** instead of SSH/CLI: a
"Connect/Reconnect Google" button on Settings runs a **web OAuth flow** (`/google/start` →
Google consent → `/google/callback` exchanges the code, saves the token, flushes the
sync). The redirect URI is the tailnet dashboard URL (`…ts.net/google/callback`), reachable
because the browser doing the auth is itself on the tailnet - so it works from a phone. This
needs a **Web** OAuth client (the CLI uses a Desktop client, which only allows loopback
redirects) with that callback registered; the Settings card documents the one-time setup and
falls back to the desktop client otherwise. (2) **Transcript playback restored**: each line
on `/transcripts/{id}` gets a ▶ that plays its `/segment/{id}/audio.wav` snippet via one
shared player (⌀ if the audio was purged at 30 days). Tokens still require **Production**
publishing to be long-lived (ADR - Testing = 7-day expiry); this just moves the re-auth
*action* off the CLI.

### ADR-043 - Memory architecture from the literature (robust JSON, core memory, importance, reflection)
**2026-06-14.** Adopted four well-grounded ideas from agent-memory research, fit to
Listener's pipeline (issues #26-29). **(#29) Robust JSON** (`llm.py`, Hermes structured-
output discipline): one shared Ollama layer with **schema-key validation + a single retry**
("valid JSON only", then `{}` graceful) so the small model's occasional bad output never
silently drops a chunk's extraction or wipes a profile; also centralizes the hot-swappable
model. **(#28) Core memory** (MemGPT/Letta): a small, user-editable block of **durable owner
facts** (Settings → "About me") injected into *every* extraction - the most reliable
grounding for an 8B model. **(#26) Importance scoring** (Generative Agents): the model
scores significance 1-5 (heuristic fallback), driving Review-queue order and context
ranking (relevance, then importance) - separating "a biopsy" from "buy milk". **(#27)
Reflection** (Generative Agents): a nightly GPU-gated pass synthesizes recent captures into
2-5 higher-level insights (recurring themes, deferred items) shown on the dashboard
"Patterns" card + the brief. Builds on ADR-038 (context) / ADR-040 (model) / ADR-041
(retrieval). Memory tiers are now explicit: **core** (this block) · **recall** (FTS, ADR-042)
· **archival** (transcripts/topics).

### ADR-042 - Homelab hardening: per-device keys, third-party privacy, FTS, backlog
**2026-06-14.** Knocks out the implementable open issues. **Per-device keys (#4):** each
board gets its own HMAC key with revocation (`devices` table); `/ingest` + `/telemetry`
verify against the device's key when it sends `X-Device`, falling back to the legacy
shared secret for devices that don't yet - so a lost board can be revoked individually
without re-keying the fleet. Settings issues a key (shown once to flash) + revoke/re-enable.
*(Firmware-side adoption + OTA key rotation: #11.)* **Third-party privacy (#6):** Google
sync only pushes the **wearer's own** items; someone else's stay local (digest + dashboard),
and verbatim source quotes are never sent off-box - keeping the local-first promise.
**Scale (#12):** FTS5 index over segment text (guarded LIKE fallback) for fast search; the
per-chunk LLM cost was already cut by debounced profiles (ADR-038) + bounded context/
summaries (ADR-041). **Ops (#9):** oldest-pending-chunk age surfaced on the worker card.
**Docs (#14):** ARCHITECTURE trust section reconciled with reality, incl. the at-rest-
encryption gap (#5, key-custody decision pending). Also reconciled the **dev-board vs
production NAND pinout** in PINOUT.md (dev = Hub GPIO2/1/11/10 confirmed; production =
GPIO12/11/13/10; physical confirmation of the ordered boards still TODO).

### ADR-041 - Anti-churn architecture: precision-first, self-correcting capture→useful
**2026-06-14.** The hard problem isn't smarter ambient extraction - it's that errors are
**asymmetric** (a wrong calendar entry erodes trust far more than a missed one) and the
cold-start is a churn peak. So the deterministic spine carries the trust while ambient
understanding improves behind it. Five changes (issues #21-25): **(#21) wearer-first ID** -
check the owner's self-voiceprint against its own looser gate before the N-way match, so
task **ownership** ("did I say it?") is robust even on rough audio (the most valuable, most
reliable signal on a body-worn mic); **(#22) correction feedback loop** - log Review
approve/dismiss decisions and offer a one-tap threshold nudge, converting early churn into
auto-tuning; **(#23) bounded, relevance-ranked context** - rank open tasks against the chunk
and cap the preamble so context never becomes the noise; **(#24) bounded compounding** -
length-cap profile/tag summaries + a rebuild-from-source escape hatch so drift is reversible;
**(#25) calibration mode** - a week-one high-precision posture (raised triage + Google valve
off) with a graduation checklist and one-tap go-live, designing the cold-start flood out.
Builds on ADR-033 (triage), ADR-038 (context), ADR-034/035 (live config).

### ADR-040 - Config-on-the-fly: editable roster + hot-swappable pipeline model
**2026-06-14.** The project needs constant live tuning, so configuration is frontend-
editable rather than code/env-bound. (1) **Roster editor** - `/speakers` is an inline
editor for the known people: rename, set relationships (datalist), pick which voice is
"me" (exclusive), delete (confirmed), link to each profile; unknowns route to the
`/unknown` batch-namer. This is how demo/test labels get corrected once a real voice is
captured (e.g. relabel a placeholder to the real person). (2) **Hot-swappable pipeline
LLM** - `intents`/`profiles`/`tagger` read the Ollama model from `cfg.llm_model`
(default qwen3:8b) at call time, editable from Settings, applied on the next chunk with
no restart. Extends ADR-034/035 (the live-tunables surface) and pairs with the model
analysis in issue #2. Prompts remain code-side for now (format-fragile); revisit if
on-the-fly prompt editing is needed.

### ADR-039 - V1 scope retained (full ambient capture) + identify-time consent posture
**2026-06-14.** Owner's decision: keep the **full ambient-capture vision for V1** rather
than narrowing to self-recording - it's the only version that solves the core pain (not
forgetting), and it stays useful even when speakers are unidentified (just tracking words
spoken). Legal posture (accepted): an **unknown voiceprint not linked to an identity is
not PII** - it's an anonymous cluster; PII only arises when a *user* **identifies** a
speaker, and at that point a **policy** places the consent obligation on the **identifying
user** (they confirm they have that person's permission), with liability on the user, not
the software. Action: a short **Usage & Consent Policy** + an accept-gate at the identify
step (issue #3). Security gaps (#4 per-device keys, #5 encryption at rest) remain valid
regardless. Supersedes the rejected "narrow the MVP" direction.

### ADR-038 - Real-world → context shaping (the "usefulness" pass)
**2026-06-14.** To make a small local model (Qwen3-8B) reliably turn messy everyday speech
into useful tasks, the guiding principle is **retrieval over inference**: feed the model
answer-adjacent context and de-noise the input, rather than asking it to infer from a
bare chunk. Changes: (1) **context preamble** - extraction now sees a speaker roster
(who is "me"/wife/coworker), the open-task list, and a rolling recent-context note;
(2) **ownership** (`owner`, who will *do* it, normalized to "me") separated from who
spoke; (3) **capture** - implicit tasks ("out of coffee"→buy coffee), spoken markers
("remind me"/"note to self") and a **device REC-button mark** (`X-Mark`→`chunks.marked`)
force high confidence / bypass triage; (4) **ASR de-noising** - decoder name-biasing
(`initial_prompt`) + dropping no-speech/low-logprob/boilerplate before any LLM call;
(5) **continuity** - a bounded, session-decaying recent-context summary across chunks;
(6) **recurrence** → Calendar RRULE; (7) **debounce** - profile refresh moved to a
GPU-gated hourly flush, tagger retrieves relevant topics instead of dumping all 60.
Device-shape call: **keyword/marker capture first** (hands-free, zero firmware
dependency), the physical button as the high-trust complement when firmware lands.
Closes issues #15-20.

### ADR-037 - Self-healing watchdog for the always-on homelab
**2026-06-14.** The logon-only auto-start (ADR-030) left the app **down** after any
mid-session WSL shutdown / sleep-resume / reboot-before-login - and because the new
service worker (ADR-036) cached the app shell, a down server *looked* alive but stale
(failed navigations fell back to the cached dashboard; POSTs silently failed). Two
fixes: (1) the **service worker is now network-only for HTML** (caches only static
assets), so an outage surfaces an honest error instead of a fake live page; (2) a
**health-gated watchdog** - `listener.sh watchdog` restarts the app only if `/healthz`
fails (safe no-op when healthy, so it never interrupts a running transcription), driven
by a **Windows Scheduled Task every 3 min** (`ListenerWatchdog`, via a hidden VBS
launcher). This matters before the device goes live: a silently-down homelab would fail
`/ingest` uploads. Rejected blindly re-running `listener.sh up` on a timer (would kill +
restart a busy worker every cycle). Extends ADR-030; pairs with auto-login for headless.

### ADR-036 - Installable PWA + pre-hardware dashboard UX pass
**2026-06-05.** The tailnet dashboard becomes an **installable PWA** so it lives on the
phone like an app: web manifest (standalone, dark theme-color, headphone **SVG** icons -
`any` + `maskable`; SVG since the box has no PNG tooling and the phone is Android/Chrome)
+ apple-mobile-web-app meta, and a **service worker** with a **network-first** strategy
for HTML (the dashboard must stay fresh) but cache-first for static assets and a
cached-shell fallback when the homelab is unreachable. The SW is served from **root**
(`/sw.js` + `Service-Worker-Allowed: /`) so its scope is the whole app; the manifest is
served as `application/manifest+json`. Rejected a cache-first/offline-first SW (would
show stale tasks). Shipped alongside, as plain UI (no separate ADRs): nav **badges**
(review-queue + voices-to-name counts, injected globally by `page()`), a dismissible
**device banner** (low battery / recently-gone-quiet, off the telemetry in ADR-031),
**bulk** review-queue add/dismiss + a batch assign form on `/unknown`, a Home **setup
checklist**, task→conversation **backlinks** (`intents.transcript_id`), an auto-added
**confidence chip**, and the Tuning card collapsed behind `<details>`.

### ADR-035 - Live tunables surface (dashboard-editable pipeline knobs)
**2026-06-05.** The thresholds and limits that were buried as module constants / env
vars are now **dashboard-editable** on a Settings "Tuning & behavior" card, each with a
plain-language description. Backed by a typed **meta-config layer** (`db.cfg/cfg_set/
cfg_clear`, keys `cfg_<name>`): a dashboard override wins, else the caller's default
(which still folds in any env var / constant), and consumers read at **runtime** - so
changes apply with **no restart** and across the worker's subprocesses (same SQLite
file). Exposed: auto-add (triage) + auto-complete (closure) + duplicate-similarity
thresholds, default event length + reminder lead, audio-retention days, voice-match
strictness (Q-S6), and the GPU gate's pause-above-util % + min-free-VRAM. Saves are
clamped to range; a value left at default is cleared (so `meta` holds only real
overrides) and a one-click Reset restores all. Rationale: the right values are only
knowable against real-world data, and the user wanted to tune without code edits or
SSH; centralizing the registry keeps the constants the single source of the defaults.

### ADR-034 - User controls: configurable brief time + Google sync shutoff valve
**2026-06-05.** Two Settings controls give the user direct authority over the two
"loops" that write outside the homelab. (1) The **nightly-brief send time** (ADR-024)
is now a Settings time picker, persisted in `meta.brief_time` and re-applied to the
live APScheduler job on save (default stays 23:50). (2) A **Google-sync shutoff valve**
(`meta.google_sync_enabled`, checked in `google_sync.sync_enabled`) - an emergency
toggle that pauses *all* Calendar/Tasks writes **and** deletes without disconnecting
OAuth; the email digest and dashboard/PWA keep working, and re-enabling flushes the
backlog. Rationale: continuous capture means the system writes to the user's real
calendar all day - they wanted a one-click "stop touching Google" that doesn't lose
data or force a re-auth. Extends ADR-024 (does not supersede it).

### ADR-033 - Confidence triage before auto-pushing to Google
**2026-06-05.** To stop all-day capture from cluttering the real calendar, the intent
extractor now returns a **calibrated `confidence`** per item and the homelab **gates**
on it (`intents.TRIAGE_THRESHOLD`, 0.75): high-confidence commitments auto-push to
Calendar/Tasks as before, while uncertain ones are stored `status='suggested'` and held
in a dashboard **Review queue** for one-tap *Add* or dismiss - they never reach Google
until approved. Followups (digest-only, low stakes) bypass the gate; manual adds are
confidence 1.0. Rejected always-auto-push (a noisy day floods the calendar) and
stage-everything (too much friction); the threshold is tunable as real-data volume is
seen. Builds on ADR-026 (kind-based routing).

### ADR-032 - Closure reconciliation (auto-complete items when heard done)
**2026-06-05.** Each new conversation runs a **reconciliation pass**
(`intents.reconcile_for_transcript`, a second local-LLM call) against the open items
*before* extraction: if the talk clearly says an item was **done or cancelled**
("I called the dentist"), tasks/followups **auto-close** and their Google item is
deleted, while **events require a one-tap confirm** ("looks done - remove?") since
deleting a calendar event is higher-stakes. Every auto-close is **logged with the
heard evidence and is undoable** (undo clears the Google linkage so the next sync
re-creates it); the reconciler must clear `CLOSE_THRESHOLD` (0.70) and is prompted to
be conservative (re-mentions/plans don't count). Rationale: without closure, a
continuously-recording device's task list only ever grows; conservative + logged +
undoable guards against a mis-hear silently deleting real work. Builds on ADR-028
(`remove_intent`) and ADR-026.

### ADR-031 - Device telemetry (status + battery)
**2026-06-05.** The wearable periodically reports health to the homelab on a signed
**`/telemetry`** endpoint (same HMAC scheme as `/ingest`, shared `_verify_sig`; Funnel-
exposed on :8443). Tiny JSON - `battery_mv, rssi, ssid, ip, uptime_s, free_heap, fw,
seq` - sent **more often than audio** (~5 min vs the 15–30 min audio bursts) since it's
cheap. The homelab stores the latest snapshot per device (`device_status` table) and
shows a **Device card** on Settings: online/last-seen, battery % (+bar+voltage), WiFi +
signal, IP, uptime, heap, firmware. **Battery % is computed server-side** from the raw
mV via a LiPo curve (`db.lipo_pct`) so it's tunable without reflashing; the board's ÷2
divider (R7=R8=220 kΩ) feeds VBAT→GPIO7 (**ADC1**, chosen over ADC2 which conflicts with
WiFi). Rough voltage→% is fine for a low-battery warning; a **MAX17048 fuel gauge** is
the v2 accuracy upgrade. Future fields worth adding: charging state (TP4056 STAT→GPIO),
buffered-but-unsent chunk count, last-upload time, time-to-empty from the discharge slope.

### ADR-030 - Durability: rotating DB backups + logon auto-start
**2026-06-04.** The homelab is about to be always-on, so two durability gaps close.
(1) **Backups** (`backup.py`): a daily 3:30 AM job snapshots `listener.db` via SQLite's
online backup API (consistent under WAL) into `backups/` (gitignored), keeping the last
14; offsite mirroring to **Backblaze B2** (or any rclone remote) is one env var away
(`LISTENER_B2_REMOTE`). Rationale: the DB is the entire memory and a single file - local
rotation guards corruption/accidental deletion, B2 adds offsite (disk/PC loss). (2)
**Auto-start on reboot**: a hidden `.vbs` in the user's **Startup folder** runs
`listener.sh up` at logon (Task Scheduler needs admin; the Startup folder doesn't) - for
fully headless recovery, enable Windows auto-login. Also shipped: full-text **search**
across all spoken text (`/search`) and multi-select **export** of conversations to
Markdown (`/export`, from the topic + multi-tag-filter views).

### ADR-029 - Conversations organized by multi-label topic tags
**2026-06-04.** Conversations are inherently multi-subject and arrive as snippets
through the day, so rather than threading snippets into single-topic "conversations,"
each transcript gets **multiple topic tags** (`tags` + `transcript_tags`) - the same
snippet can live under several topics ("house hunting" AND "in-law troubles"). A
local-LLM pass (`tagger.py`, one call per snippet) assigns tags (reusing existing
topics or coining new ones) and returns each topic's updated **running summary**,
which compounds like profiles (ADR-023). The dashboard browses by topic (`/topics`,
`/topics/{tag}` = summary + every snippet over time); snippets show tag chips with
inline add/remove; topics can be renamed or **merged** (the "join" op - re-tagging a
snippet is the "split"). The assistant queries it via MCP (`list_tags` + `get_topic`)
to answer "what did we decide about <subject>". Chosen over single-topic threading
(closer to how talk actually flows) and over within-snippet topic-splitting (deferred:
snippets are short/VAD-gated and usually single-subject; manual re-tagging covers the
rare mixed one).

### ADR-028 - Dashboard: activity feed + manage pipeline-created Google items
**2026-06-04.** Two dashboard additions. (1) **Activity feed** (`/activity`, header 🔔
badge) - "what's new since you last checked": conversations processed, action items found
(with where each was routed - Calendar / Task / digest), and newly heard people. A `meta`
key/value table holds `activity_seen_at`; the badge counts new transcripts + intents since
then and resets on view. (2) **Manage synced items** - each intent records its
`calendar_event_id` / `calendar_link` / `gtask_id`, so the Tasks page shows where it landed
and links to the Calendar event; **dismissing a task also deletes its Google event/task**
(`google_sync.remove_intent`) - one place to catch and remove a wrong entry. Editing is via
the Google link (Calendar's own UI), not re-implemented here.

### ADR-027 - Drop Tasker & Flutter; notifications via Google + email
**2026-06-04.** No phone-side notification app. Reminders are delivered by **Google
Calendar/Tasks** (ADR-026) and the nightly **email digest** (ADR-024) - both already
surfaced by Gemini's daily review across the user's devices - so ADR-005's Tasker
recipes and the (deferred) Flutter app are unnecessary. Phone involvement is now just
the ESP32 captive-portal for WiFi provisioning + the tailnet dashboard (PWA).
**Supersedes the Tasker/Flutter portion of ADR-005.** Separately, ADR-021's 30-day
audio purge is now implemented (`purge.py`; daily 3 AM scheduler job - audio deleted,
transcripts/profiles kept).

### ADR-026 - Intent routing: Google Calendar/Tasks for reminders, email = digest
**2026-06-04.** Time-based reminders move to **Google** (Calendar + Tasks) instead of
us emailing at a set time: Google fires the reminder across all devices, the homelab
needn't be awake at reminder time, and Gemini's daily review reads Calendar + Tasks
natively. The LLM tags each intent `kind`; **semantic routing** (`google_sync.py`):
`event`→**Calendar event** (exact time + popup reminder), `task`→**Google Task** (date
due - the Tasks API discards time-of-day), `followup`→**email digest** only. Every dated
item also appears as a heads-up in the nightly digest; per-action timed emails are
**dropped** (complements ADR-024, whose nightly brief becomes digest-only). Auth is
**OAuth 2.0** (Calendar+Tasks scopes) with a stored refresh token - the Gmail App
Password (ADR-024) is **SMTP-only** and does NOT reach these APIs; consumer Gmail can't
use a service account for Tasks, so it's user-OAuth (consent screen must be **Published**
or the refresh token dies in 7 days). Intents carry `calendar_event_id`/`gtask_id`/
`synced_at` so re-processing never re-pushes the *same row*; the worker pushes after
profiling and no-ops safely until connected. **Semantic dedup** runs at *insert* time
(`intents.py`): a new intent is dropped if an open one with a similar action
(difflib ≥0.82) falls on the same local day - so repeated mentions and references to
the same event across different conversations collapse to a single event/task.

### ADR-025 - End-to-end pipeline worker + GPU gate
**2026-06-04.** `/ingest` is a **queue handoff**, not synchronous processing: it
stores the chunk (`transcribed=0`) and ACKs instantly, and a background **worker**
(`worker.py`) drains the queue end-to-end - ffmpeg-normalize → `wordattribute`
(WhisperX + diarize + ID) → `intents` → `profiles` → mark done - one chunk at a time.
Chunks persist until processed, so a PC that was **off or gaming self-heals** its
backlog on the next clear window. The **GPU gate** (`gpu_gate.py`, implements
ADR-015) reads the Windows `nvidia-smi.exe` over WSL interop and defers when a game
is running. **Refines ADR-015's threshold:** `util>40%` stays the primary "is a game
rendering" signal, but the free-VRAM floor is lowered **6 GB → 3 GB** - this box's
baseline (Windows desktop + the resident Ollama model the pipeline itself needs,
≈5–6 GB) already leaves <6 GB free with no game, so a 6 GB floor would defer forever.
The worker is managed like the MCP server (autostart + Settings restart/stop, so it's
revivable remotely). Default ASR model = **large-v3**. Implements H2/H3. (Also fixed:
renamed `profile.py`→`profiles.py` - it shadowed Python's stdlib `profile`, breaking
`transformers`/`torch` imports in the CUDA venvs; pinned `transformers==4.48.0` since
4.57 broke whisperx's import path.)

### ADR-024 - Email transport: local SMTP + Gmail App Password; nightly brief 23:50
**2026-06-04.** Outbound email is a **local `smtplib` SSL client** to
`smtp.gmail.com:465` authenticated with a **Google App Password** - not a
third-party email API/SaaS. Credentials live in `~/.listener.env` (WSL home,
`chmod 600`, gitignored, never on the Windows drive or in git); `listener.sh`
sources them into the always-on app. A **nightly "daily brief"** of open tasks is
sent at **23:50 America/Chicago** via APScheduler (ADR-006) inside the FastAPI app,
timed just before midnight so the next-morning Google Daily Brief captures it.
Keeps privacy-first (ADR-016): outbound-only authenticated SMTP, no inbound
exposure, no SaaS dependency; app passwords are scoped + revocable; `smtplib` is
stdlib (only new dep: apscheduler). Closes Q-S2.

### ADR-023 - Continuously-enriched speaker profiles + privacy delete
**2026-06-04.** Wires up the long-planned per-person profiles (ADR-014): after each
transcript a **local-LLM pass MERGES** new info into each named speaker's dossier
(`profile.py`). The profile is a true *personality/relational* picture - summary,
**traits**, interests, dislikes, **important dates**, notable facts (family/pets/
job) + a transient "lately" mood - explicitly **NOT** a list of their tasks (those
live in `intents`). The merge is **non-destructive**: durable fields evolve slowly
and additively while only the transient mood is overwritten, so one bad day never
rewrites who someone is. Relationship is a user-set **dropdown** including
**"Myself"** (the `speakers.is_self` device-owner flag, which frames everyone else's
relationship); the LLM only fills relationship when unset. Honors the per-speaker
**`do_not_profile`** opt-out. A **privacy delete** (`delete_speaker`, smart cascade)
removes a person's tasks, profile, voiceprint, and their lines in every transcript;
transcripts left empty (and their audio) are removed while **shared conversations
keep other speakers** - a per-person "right to be forgotten." Delete is **UI-only**
(confirm dialog), NOT an assistant tool; the assistant can only *read* profiles
(`get_speaker_profile`, by name or id). Closes Q-S5.

### ADR-022 - Word-level speaker attribution via WhisperX
**2026-06-03.** Segment-level merging mis-tagged words on Whisper segments that
straddle a speaker change. Fix = **word-level**: **WhisperX** (faster-whisper +
wav2vec2 forced alignment) yields tight per-word timestamps; each word is assigned
to its diarization turn, then regrouped → segments split exactly at boundaries (and
per-speaker embeddings get cleaner). WhisperX pins torch to **CUDA 12 (cu128)** so
it coexists with CTranslate2 in one venv (`~/listener-wx`). `wordattribute.py`
supersedes `attribute.py`. True simultaneous/overlapping speech stays the hard limit.

### ADR-021 - Retention: audio 30 days, transcripts indefinite
**2026-06-03.** Raw **audio kept 30 days** (enough to replay snippets for speaker
tagging/re-tagging), then auto-purged by a daily job. **Transcripts, segments,
embeddings, and profiles kept indefinitely** (text + derived vectors, far less
sensitive than raw audio). Snippet playback degrades to text-only once a chunk's
audio is gone. Resolves Q-S4. Privacy: local-only (ADR-016) + tailnet-only
(ADR-019) + `do_not_profile` (Q-S5).

### ADR-020 - Page assistant: dedicated MCP server + small local model
**2026-06-03.** The dashboard's conversational helper is a **dedicated MCP server**
exposing scoped DB tools (find_profile, edit_task, tag/merge_speaker, …) - no raw
SQL. Driven by a **small fast local model via Ollama** (separate from the heavy
intent-split model; shortlist Qwen3-4B / Llama-3.2-3B / Phi-4-mini / Gemma-3-4B,
benchmark). **Restartable from the dashboard Settings page** (revive it remotely if
WSL drops it). Fully local now; Gemini Flash deferred (security paramount).

### ADR-019 - Web app: FastAPI + HTMX, Tailscale Serve (+ Funnel for /ingest)
**2026-06-03.** One FastAPI app = `/ingest` (signed device upload) + HTMX/Jinja
dashboard (profiles, tasks, speaker-tagging, edit) + the assistant. Server-rendered
HTMX (no JS build). **Security: zero port-forwarding.** Dashboard via **Tailscale
Serve** (tailnet-only HTTPS, reach from phone anywhere, invisible to public).
**Only `/ingest`** is exposed publicly via **Tailscale Funnel**, HMAC+token+replay
locked. Tailscale ACLs = the allowlist. Reads/writes `listener.db`; snippets sliced
on-demand from stored audio.

### ADR-018 - Upload cadence: batched bursts, radio off between
**2026-06-03.** Device records continuously (VAD) to NAND; the WiFi radio stays
**off** between uploads. Uploads in batched bursts: **default every ~15–30 min on
home WiFi, immediately on home-WiFi (re)connect, and early if the buffer exceeds
~8 MB.** Away (hotspot/Funnel) less often / opt-in; offline → keep buffering.
Uploads cost ~40 mAh/day (negligible - *listening* dominates battery). Ample lead
for SOON items (≤30 min + processing ≪ the typical 3–4 hr horizon). Config knob.

### ADR-017 - Time handling: LLM emits local, code resolves UTC via IANA zone
**2026-06-03.** The prompt gives the model the current local time + IANA tz
`America/Chicago`. The model returns a **local** time/phrase (`due_local`/`due_text`)
- never raw UTC arithmetic (LLMs are unreliable at offset/DST math). **Code** converts
to UTC via `zoneinfo`/`dateparser` (RELATIVE_BASE=now, PREFER_DATES_FROM=future); the
IANA zone resolves CST/CDT automatically so DST is never tracked by hand. **Store UTC**,
render Central. The model's `due_local` is kept as a cross-check.

### ADR-016 - Fully-local pipeline via Ollama; LLM model TBD from 12GB shortlist
**2026-06-03.** ALL processing stays on the homelab GPU - faster-whisper, pyannote,
ECAPA, and the LLM - for privacy: raw audio / transcripts / voice profiles never leave
the box (Gemini only ever sees the curated *outgoing email*). LLM served via **Ollama**
with grammar/JSON-constrained output. **Model not hard-committed** - benchmark a
12GB-class shortlist on real transcripts, pick by JSON validity + SOON/LATER accuracy:
**Phi-4 Reasoning 14B, Qwen3 14B, Mistral Small 3 7B, Gemma 3 12B**. (Kimi/MiniMax are
1T / hundreds-of-B MoE → off-hardware + API-only → excluded.) VRAM: run the audio stage
then the LLM stage (load/unload) to stay under 12 GB. Resolves Q-S3 → local; strengthens
Q-S5.

### ADR-015 - GPU-aware processing gate (auto-detect gaming), defer heavy work
**2026-06-03.** The homelab GPU is shared with gaming. The heavy lane checks a gate
**on-demand before each job** (not continuous polling): reads the **Windows
`nvidia-smi.exe`** via WSL interop (the Linux WSL `nvidia-smi` can't reliably see host
graphics apps). **Defer if free VRAM < ~6 GB OR avg GPU-util > ~40%**; when deferred,
sleep ~10–30 min and re-check (60 s averaged sample to confirm clear; hysteresis).
Gate is checked only when the worker is **idle**, so the pipeline never gates itself.
Backlog self-heals at the 3 AM idle window before the 6 AM summary. CPU work (ingest,
scheduler, email) never pauses → **timely emails always fire, even mid-game.** No fixed
quiet-hours cron needed.

### ADR-014 - Speaker diarization, identification & relational profiling
**2026-06-03.** Resolves issue #1. Every transcript is **speaker-attributed** and
the pipeline builds **per-person relational profiles**. Stack (homelab GPU):
**pyannote.audio** diarization + **SpeechBrain ECAPA-TDNN** 192-d voice embeddings
for cross-recording ID, aligned to faster-whisper word timestamps. Unknown voices
**auto-cluster**; the user labels a cluster once in the dashboard and future audio
auto-tags by name. Speaker-attributed text feeds the (now speaker-aware) LLM intent
split and accumulates profiles (topics, emotion, recurring asks, recency). **Built
into Phase 4 core.** Chose direct pyannote+ECAPA over WhisperX (more control) and
over vosk (GPU accuracy ≫ vosk's lighter CPU x-vectors). Opens Q-S5/Q-S6/Q-S7.

### ADR-013 - Firmware in Arduino (arduino-esp32), not ESP-IDF
**2026-06-03.** Chosen for faster bring-up and the rich Arduino library ecosystem
(WiFiManager, HTTPClient, ESP_I2S). Uses arduino-esp32 core v3.x. Trade-off: a bit
less low-level control than IDF, acceptable here. W25N01 NAND needs a custom/adapted
SPI driver (no clean Arduino lib). Closes Q-F1. Encoding (Opus vs ADPCM) still Q-F2.

### ADR-012 - INMP441 as a pre-made module on a 2×(1×3) header
**2026-06-02.** Mount the INMP441 breakout module (Amazon 5-pack ~$12) on the main
board via **two 1×3 through-hole headers** at the module's measured row spacing
(2.54mm within each row), instead of placing a bare INMP441 MEMS chip. Rationale:
avoids MEMS reflow + acoustic-port assembly risk and JLCPCB stock uncertainty,
beginner-friendly, cheap; the module handles its own decoupling + acoustic port.
Deliberately relaxes the original "no breakout boards" guideline **for the mic
only**. Tradeoff: taller/bulkier + a hand-assembly step. Closes Q-H7, Q-H11.

### ADR-011 - Power path: TP4056 charging + P-MOSFET load-share
**2026-06-02.** Chosen over the Hub board's diode-OR (which never charged the cell)
and over plain TP4056 (load-sharing problem). USB-C charges the LiPo in place via
**TP4056 @ 1A** (Rprog 1.2k); system rail `VSYS` is fed from **VBUS through a 1N5819
Schottky (D5)** when plugged, and from the **battery through a P-MOSFET load-share
(Q1)** when unplugged. Q1 orientation **source=VSYS, drain=VBAT, gate=VBUS w/ 100k
pulldown** removes the battery-path diode drop (better runtime + LDO headroom) and
blocks back-feed. Detail in `docs/hardware/POWER-SECTION.md`. Supersedes the
power-path portion of ADR-008 (keeps 3000mAh + TP4056 + AP2112K). Closes Q-H9.

### ADR-010 - NAND on standard SPI (single-bit), not QSPI quad
**2026-06-02.** Reuses the proven Hub wiring: W25N01 on plain SPI with **WP#(IO2)
and HOLD#(IO3) pulled to 3V3 via 10k**, and a 10k pull-up on CS#. On-device Opus
encoding (ADR-002) makes the data rate tiny, so quad I/O is unnecessary; single SPI
is simpler to route and **frees GPIO9 and GPIO14**. Supersedes the QSPI routing in
the original hand-off and PINOUT. Optional future quad upgrade is sacrificed.

### ADR-009 - Homelab pipeline runs on WSL2 (Ubuntu)
**2026-06-02.** The i5/4070 server is Windows, but the Python pipeline (faster-
whisper/CTranslate2, APScheduler, FastAPI) runs far more smoothly on Linux, and
the user already has WSL2 set up with GitHub auth (BuoyAI workflow). CUDA works in
WSL2 via the Windows NVIDIA driver. Daemonize via WSL2 systemd units. Closes Q-S1.

### ADR-008 - Battery 3000mAh protected LiPo + dedicated charge IC (TP4056)
**2026-06-02.** Power budget ≈865 mAh/16h ×1.5 margin → ~1300 mAh/day minimum;
chose **3.7V 3000mAh protected LiPo, JST-PH 2.0** for ~1.5-day runtime in a
credit-card footprint. Charging requires a real CC/CV charge IC - **an LDO
(AP2112K) cannot charge a LiPo**. Use **TP4056 @ 1A** (Rprog 1.2k, ~0.33C, ~4h
overnight); the AP2112K stays as the 3.3V LDO; the on-hand 1N5819 Schottky does
USB↔battery power-path. Closes Q-H2.

### ADR-007 - Module confirmed: ESP32-S3-WROOM-1U-N16R8 (octal PSRAM)
**2026-06-02.** Confirmed N16R8 (16MB flash, 8MB **octal** PSRAM, LCSC C3013946,
qty 3). Octal PSRAM consumes **GPIO33–37** internally - they are reserved and must
not be used externally. The preliminary pinout already avoids them. Closes Q-H1.

### ADR-006 - Timed delivery via APScheduler, not sleeping subprocesses
**2026-06-02.** Time-sensitive actions ("email at 7 PM") are scheduled jobs, not
upload-latency problems. Use APScheduler with a SQLite job store so one-off and
recurring jobs survive reboots. Rejected raw `subprocess`/`sleep` (fragile, dies
on restart) and OS cron (one-off jobs awkward, less portable).

### ADR-005 - Minimal phone footprint
**2026-06-02.** No custom native app initially. ESP32 captive-portal handles
provisioning; homelab PWA handles review/edit; Tasker handles notifications.
Flutter deferred until live BLE status is actually wanted. Maximizes capability
per unit of effort.

### ADR-004 - Connectivity ladder; NAND is the offline buffer
**2026-06-02.** Device prefers home-WiFi LAN, falls back to hotspot/other WiFi
via a public ingress, and buffers to flash when fully offline. **Tailscale is
not run on the ESP32** (no viable port); the homelab exposes a single signed
`/ingest` path via Tailscale Funnel (or Cloudflare Tunnel). Preserves the user's
existing tailnet/Termius workflow.

### ADR-003 - VAD-gated recording with pre-roll + manual override
**2026-06-02.** Default voice-activated to save power/flash, but a continuous RAM
pre-roll ring buffer ensures quiet lead-ins aren't lost. Buttons force continuous
or hard-mute. Chosen over pure-continuous (battery/flash/privacy cost) and pure
push-to-talk (misses spontaneous moments).

### ADR-002 - Encode audio on-device
**2026-06-02.** 128 MB NAND can't hold raw 16 kHz audio (~1 hr). Encode to Opus
(~16 kbps) on-device, ADPCM as cheap fallback. faster-whisper decodes either.

### ADR-001 - EasyEDA Pro as the EDA tool
**2026-06-02.** User has prior EasyEDA Pro experience, orders from LCSC, and the
two reference boards already live there. Direct LCSC/JLCPCB integration minimizes
part-matching friction. KiCad rejected for relearn cost + manual LCSC mapping.

## Open Questions (close before the dependent phase)

### Hardware (block before Phase 2)
- *Resolved:* Q-H1 → ADR-007 (N16R8). Q-H2 → ADR-008 (3000mAh + TP4056).
  Q-H3 → ADR-008 (TP4056). Q-H4 → AP2112K-3.3 confirmed on hand (3x).
  Q-H6 → **void**: reference boards are from an unrelated old project, not reused.
- **Q-H5: Form factor / wearable enclosure** - pendant? clip? Credit-card-ish
  outline assumed. Affects mic port, button/LED placement, antenna keep-out.
- *Resolved:* Q-H7 + Q-H11 → ADR-012 (INMP441 breakout module on a 2×(1×3)
  header; measure row spacing with calipers; mic port faces the enclosure opening).
- *Resolved:* Q-H8 → ADR-011 (TP4056). Q-H9 → ADR-011 (P-MOSFET load-share).
  Q-H10 → **AO3401A** confirmed (G=1, S=2, D=3) for load-share Q1.

### Homelab (block before Phase 4)
- *Resolved:* Q-S1 → ADR-009 (WSL2/Ubuntu).
- *Resolved:* Q-S2 → ADR-024 (local SMTP + Gmail App Password; nightly brief 23:50).
- *Resolved:* Q-S3 → ADR-016 (fully local via Ollama; model TBD from 12GB shortlist).
- *Resolved:* Q-S4 → ADR-021 (audio 30 days, transcripts/embeddings/profiles indefinite).
- *Resolved:* Q-S5 → ADR-023 (`do_not_profile` opt-out + per-person privacy delete;
  profiles stay local per ADR-016; embedding/transcript retention per ADR-021).
- **Q-S6: Speaker-match threshold** - working default **0.40** (ECAPA cosine; same
  speaker ≈0.5+, different <0.3). Now **dashboard-tunable** (ADR-035, "Voice-match
  strictness") so it can be dialed against real multi-speaker field audio without a
  code change; finalize the value once the device is feeding live conversations.
- *Resolved:* Q-S7 → HF account + `pyannote/speaker-diarization-community-1` terms
  accepted, HF token configured (`hf auth login`). One-time setup complete.

### Firmware (block before Phase 3)
- *Resolved:* Q-F1 → ADR-013 (Arduino / arduino-esp32 v3.x).
- *Resolved:* Q-F2 → ADR-045 (V1 = IMA ADPCM 4:1; Opus deferred to a later
  compression pass - no Arduino Opus encoder, and ADPCM already fits NAND).
- *Resolved:* Q-F3 (upload cadence) → ADR-018 (batched bursts; ~15–30 min on home
  WiFi + on-reconnect + size cap; radio off between).
