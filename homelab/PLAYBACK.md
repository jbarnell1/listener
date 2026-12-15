# Playback and worker resilience

Run the optional Cast observer on the same multicast network as the TVs. Set
`LISTENER_CAST_IDS` to the comma-separated receiver UUIDs in the host environment.
Create `television/` writable by UID 1000 and run the separate Compose project
in `television.yaml`. Mount that directory read-only at `/run/television` in Listener
and set `LISTENER_TV_STATE=/run/television/playback.json`. Keep the state directory
out of backups. Only the observer needs host networking. Do not publish any ports.

The observer asks Cast for playback state. It stores aggregate playing intervals
for up to 72 hours, a heartbeat and the connected receiver count. There are no
titles or room names in this file. Native TV apps may hide playback. Guest networks
and sleeping TVs can disappear. Check Voice review while playing and pausing a
show. An unobserved interval falls back to the usual explicit speech rules.

A Pixel clip overlapping a known interval gets a persistent flag, including after
delayed upload. The guard applies anywhere the phone is. Voice tasks still require
a deliberate enrolled-owner cue and the usual validation. They stay in local
review. Explicit memory drafts still require approval. No passive interest,
speaker training via Voice review, profile update, automatic task closure or
automatic task export is triggered by that clip. This does not stop recording.
Use Pause for private conversations or if you want no recording during a show.

## Speech fallback

Set `LISTENER_ASR_FALLBACK=1` only when the trusted general GPU gateway supports
multipart transcription. The default backup model is `small.en` and can be
overridden with `LISTENER_BACKUP_MODEL`. The dedicated node receives raw WAVs
with its token. The backup never receives the node token. On a transient failure
Listener uses the backup for 90 seconds, then probes the primary on the next clip.
If both are down, or the general gateway cannot supply speaker identification,
the queue waits. Never change BIOS power settings remotely without console access.
