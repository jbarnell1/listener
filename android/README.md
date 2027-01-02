# Saturday for Android

The app was called Listener before 1.7. Listener is now the name of its recording screen
(ADR-067). Updating keeps the pairing, queue, places and notes.

This optional microphone client works with the existing homelab ingest endpoint (ADR-058).
Android 12 or newer. No account, analytics SDK, Bluetooth peripheral or vendor speech service
is needed. Android chooses the active microphone, so check the input if a headset is attached.

## First session

1. Install a signed APK. Open **Battery trial** to check capture without pairing.
   Grant microphone and notification permissions. Get permission from everyone present.
   You can lock the screen. The trial counts speech clips and discards them in memory.
   It ends after one hour or at 20% battery. Previously queued uploads can still run.
2. For regular sessions, open the private Listener dashboard in your phone browser.
   In **Settings → Device keys** give this phone its own unused ID such as
   `phone-01` and choose **Issue key**. Copy the one-time key directly into **Connect**.
   Enter the same ID and HTTPS dashboard base URL with the proxy prefix if applicable,
   for example `https://example.org/listener`. Do not include a page such as /settings.
   An explicit HTTPS URL ending in /ingest also works. Revoke a lost phone in Settings.
3. Tap **Start**. Speak an invented reminder with **Remember** and pause. The mark flags
   the current clip and holds capture open for 15 seconds. Use **Sync now** on unmetered
   Wi-Fi. Check the queue status and dashboard transcript before relying on capture.
   Pairing saves values locally. The server authenticates the first upload.
4. Pause from the app, notification or optional Quick Settings tile (edit
   Quick Settings to add Listener). Pause closes the clip and turns the microphone off.
   The paused notification stays in the shade. Expand it to tap **Resume** (unlock
   first if needed) or **Stop**. Resume continues the same session, including its
   time and battery limits. Pause never resumes on its own. Stop ends the session
   and removes the notification. The Quick Settings tile stays pause-only.
   During an active session,
   Android-reported media playback and call mode temporarily release the mic.
   Listener waits through a silenced stream when another recorder has priority.
   The notification shows the interruption and the service resumes automatically
   when Android clears it. Pause during a hold to prevent resumption. Short or
   unreported playback and speech from external speakers can still be captured.
   A regular session ends after 12 hours, at 20% battery or when storage is low,
   unless **Keep listening** is on.

## Keep listening

Turn on **Keep listening** to have a session wait instead of ending (ADR-062):

| What happened | What Listener does |
|---|---|
| Battery at 20% | Turns the mic off and waits. Resumes at 25%, or above 20% on a charger. |
| Storage full, or the mic keeps failing | Waits and tries again. |
| 12 hours passed | Keeps going. |
| Android ended the app | Restarts, or shows a notification if Android refuses. |
| Phone restarted or app updated | Shows **Listener is off**. Tap **Resume listening**. |

Android does not allow an app to turn the microphone on by itself after a restart, so that
last case needs one tap. Opening the app also resumes. Pause and Stop are never undone.
Force-stopping the app in Android settings ends everything until you open it again.

## Screens

| Screen | What it does |
|---|---|
| **Today** | One suggestion, anything urgent, your list, what is coming up, a reading, links to the full pages |
| **Remember** | Saves a thought, moment, task, preference or prayer, even offline |
| **Places** | Reminders for a place |
| **Listener** | Recording, and a link to recordings and transcripts |
| **Settings** | Saturday address, notifications, automatic finishing |

Today needs a private [Saturday](https://github.com/jbarnell1/saturday-planner) server with
`/api/companion/day`. With an older one, Today says it needs an update and Places keeps syncing.
Recording never depends on Saturday, and reminders never depend on recording.

The links open in your phone's browser at the addresses you already saved, so the phone must be
on the private network. **Commonplace** appears only when Saturday says you have access to it.

## Personal notifications

Off at first, so your server keeps using ntfy. In **Settings**, turn on **Show them on this
phone** and tap **It works** on the test notification. The phone then shows a reminder only after
Saturday agrees that ntfy will not. If the phone goes quiet, ntfy steps in after 20 minutes.

- Reminders, Family schedule, Reminders at a place, Scripture (WEB) and Thoughtful suggestions
  are separate Android notification types with their own sounds.
- They are set from an encrypted copy on the phone, so they work with no signal and are set
  again after a restart or an update.
- **Allow on-time reminders** lets Android show them to the minute. Without it they can be about
  ten minutes late.
- **Hide from the lock screen** is on at first.

See ADR-065.

## Places and reminders

**Places** shows a note when you arrive somewhere, such as a shopping item at a
store. It works whether or not Listener is recording, and is off until you turn it on.

1. Tap **Save a place** while you are there, or type its address. An address lookup goes to
   your phone's map service.
2. Add a reminder to the place.
3. Turn on **Remind me when I arrive** and choose **Allow all the time** for location.

After about three minutes within 150 m, one notification lists everything waiting there, with
**Got it** (or **Got them all**) and **Next time**. A place prompts at most once every two hours
and the same reminder at most once a day. Android can take a few more
minutes to notice an arrival. Contents are hidden on the lock screen if your phone hides
sensitive notifications.

Tap **What kind of place?** to mark home, work, shopping, fuel, a pickup, church or friends. Then
Saturday can offer one card that fits, such as a pickup on leaving work or supper on reaching
home. Leaving counts only after a real stop. After a fuel stop with an open fuel reminder, the
phone asks **Did you fill up?** and finishes it only if you say yes. Optional cards stop at three
a day and keep to 7 AM to 9 PM.

Places and their coordinates are encrypted on the phone, never uploaded, and not backed up.
No visits are recorded beyond the time of the last prompt for each place and, while you are there, when you arrived. Optionally, connect
Saturday in **Settings** to share the list.
Only place names and reminder text are sent, over HTTPS, and your private network identifies
you. Capitals and a leading "the" do not matter. If a reminder names a place this phone does
not know, such as "the store", you get one silent notice. **Choose places** links the name to one
or more saved places from then on. The phone syncs about hourly, after each change and on reaching a saved place, and
keeps changes made offline. See ADR-063.

## Power and recording quality

Compare a one-hour screen-off trial while unplugged with a similar idle hour. Subtract
the idle percentage-point drop from the trial drop. This estimates the capture overhead.
Repeat with a normal session for encryption and upload costs. Battery percentages are coarse
and include everything on the phone. Android manages capture power. Listener uses
half-second blocking reads and no separate app wake lock. Mic sampling still costs power.
A trial cannot predict power consumption in noisy places or the cost of uploading.

Compare a short phrase with names and times in your usual pocket and on a table.
A quiet and steady-noise check screens 100 ms frames, then a local WebRTC detector
votes on 20 ms windows. Two consecutive speech decisions open a clip with up to a
second of recent audio. Pauses below 1.6 seconds stay intact. Longer gaps retain
0.4 seconds of tail. Clips are capped at 90 seconds. Remember bypasses the gate.
The session summary shows selected time (including lead-in, pauses and marks) and
the fraction of analyzed audio filtered out. Media holds are excluded. A trial
calculates both figures without encoding or saving audio. See ADR-059.
It can miss quiet speech or record music, traffic or other voices. The gate is not a
privacy filter. Pause before sensitive situations. Force-stopping loses an unfinished clip.

## Storage and delivery

Each 16 kHz mono PCM WAV uses about 1.9 MB per recorded minute. Finalized clips and
connection settings are encrypted with an Android Keystore AES-GCM key in no-backup
storage. Capture stops at about 512 MiB queued or below 64 MiB free. Connection → Clear
queue permanently drops unsent audio. A request already in progress may finish.
Changing server or device ID requires an empty queue. You can replace the key in place.

Android schedules batches after five minutes with unmetered Wi-Fi and sufficient battery.
Sync now requests an earlier run under the same constraints. Keep your VPN connected if
needed. Check that the network reports unmetered Wi-Fi. Reopen the app after a reboot
to reschedule pending uploads. Sync can continue after pausing. Only a successful signed
request with a positive server acknowledgement removes a clip automatically.
A lost acknowledgement can cause a duplicate. The existing API uses upload time for
ts_start. Offline clips can therefore appear later on the dashboard. X-Seq carries the
clip completion time in epoch milliseconds. Existing server retention, Google sync,
email and other integrations still apply. Review those settings before enabling capture.
The Android app sends no audio to an LLM or third-party transcription endpoint.

## Build and test

Use JDK 17 or newer, Android SDK 36 and the checked-in Gradle wrapper from this directory.

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w org.listener.capture.test/org.listener.capture.VaultCheck
```

The device check uses invented data in a temporary cache directory and requires no
microphone. Use a disposable emulator. For a private release, run `./gradlew assembleRelease`,
then sign the unsigned APK with Android build-tools apksigner. Keep your signing key
outside the repository. Install upgrades signed with the same key.


For a full localhost upload check, install both test builds above on a disposable emulator,
put adb on PATH and run the following from the repository root in the homelab web test
environment. Use the emulator serial from `adb devices`. Port 18346 must be free. The
fixture uses an isolated database, temporary TLS certificate and synthetic audio. It never
starts the worker, transcription or sync services.

```sh
python android/test_ingest_emulator.py emulator-5554
```

### Optional detector and playback checks

The instrumentation check runs a synthetic silence, hum and hiss fixture. To include
speech, copy a locally synthesized mono 16 kHz signed 16-bit little-endian raw file
into the disposable debug app's cache as `test.pcm`. Keep the file out of Git.
On a disposable emulator started with `-no-audio`, grant the debug app microphone
and notification permissions and pass `-e playback yes` to the instrumentation
command above to exercise background notification controls, mic release, media holds and Stop.

### Moving an existing paired installation

For a private build only, pass both Gradle project properties
`listenerMoveFROM` and `listenerMoveTO` with HTTPS Listener base URLs.
Leave both unset for an ordinary build. The client rewrites only the exact old
ingest URL, on the same tailnet and path, when it next reads the connection.
Only use this after migrating the paired server and verifying the target.
The two URLs are visible in that APK. Keep it private. The device identity,
encrypted queue and pairing stay on the phone. Install over the existing app
using the original signing identity. Keep the old relay available through
the first successful direct upload.
