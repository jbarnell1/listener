# Voice review and private observations

The owner-only `tailnet:app` installation adds **People → Voice review** at `/listener/listening`. A transcript also has **Check voice** beside each turn. Review is optional. Five recent clips are offered at a time with no unread count or reminders. Existing speaker groups can contain several people. Listen to the clip before choosing a name.

## Corrections and training

* **Save label** changes only one line. **Leave unidentified** removes that line's assignment. Earlier tasks, summaries, exports, calendar events and the underlying recording stay as they were.
* **Teach this voice** uses one 2–18 second excerpt with permission, rechecks it on the private diarization GPU and saves a separate local example. Avoid overlapping speakers, background media and character voices. A new name requires an example and creates a person in Listener's existing profile system. Passive observations still require separate permission.
* For a useful starting set, choose a few clear clips from different conversations at typical phone distances. Skip ambiguous clips. Corrections alone create no samples. No GPU model weights are updated.
* **Undo** on a reviewed clip restores its previous assignment where available and deletes that example. Existing enrollment centroids are untouched. For a new person the roster entry remains. Delete from People to remove the person. Stored examples survive ordinary audio expiry. Backups have separate retention.
* On the homelab GPU path, enrollment vectors and the latest eight verified examples per person are compared locally. One example needs cosine similarity of at least 0.72. With two or more, the top two must average at least 0.61. Both need a 0.10 lead over the next named voice. Similarity is not a probability. The previous matcher remains the fallback. Ignored voices and profiling opt-outs cannot be overridden by the new path. A wrong example can still affect future matches.
* A suggestion beside a clip is a guess. Previously recorded clips have no stored match margin. They can still be reviewed while audio remains. The pre-existing whole-group merge changes a full group and its centroid. It has no per-clip undo.

## Observations

The scheduled collector starts disabled. Enable yourself or another consenting adult on the private review page. Only future recordings from active phone devices qualify. Child relationship labels are excluded. The collector starts after consent and checks new turns every five minutes. It examines short first-person phrases with either a verified label or a named match of at least 0.55, a margin of 0.10 and two seconds of voice evidence. Play, media, private turns, commands and ambiguous speech are screened locally. A manually confirmed adult turn can qualify in a play window. There is no guarantee of perfect attribution or media detection.

The initial vocabulary covers drawing, crafts, flowers, cafés, nature, books, time together, personal space and help after work. The rules intentionally miss many natural paraphrases. The store keeps topic, speaker and segment references, dates and expiry. There are no copies of the utterance. A single interest expires after seven days. A repeat on another day during that window can extend it to 45 days. Workday support expires at midnight. Use **Forget**, **Block topic**, or **Turn off & forget** to remove active observations. This does not remove the original transcript, historical backups or separate profile data.

Commonplace reads only the currently allowed topics for its configured device through the existing Listener feed. Revoking that feed stops sharing. The next successful refresh reflects deletions, with stale feed data expiring in at most 20 minutes. The private picker can select a predefined suggestion for Today. Observations never call the task extractor, write to calendar or notification queues, or turn into permanent memories. Explicit voice commands use the separate existing pipeline.
