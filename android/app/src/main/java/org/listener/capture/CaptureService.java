package org.listener.capture;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class CaptureService extends Service {
    static volatile boolean active, trial, capturing, paused;
    private volatile boolean pauseRequested;
    private final Object controls = new Object();
    static volatile int analyzed, selected;
    static volatile long start;
    static volatile int clips, initial;
    static volatile String state, waiting;
    private static final String CHANNEL = "capture";
    private final AtomicBoolean remember = new AtomicBoolean();
    private volatile String stopReason;
    private SharedPreferences prefs;
    private NotificationManager notices;
    private volatile String hold; // Keep listening: mic released until this clears.
    private final BroadcastReceiver power = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            synchronized (controls) { controls.notifyAll(); }
        }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    static int battery(Context c) {
        Intent status = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (status == null) return -1;
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / Math.max(1, scale);
    }

    private static boolean charging(Context c) {
        Intent status = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        return status != null && status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    private boolean keep() { return !trial && Resume.keep(this); }
    private int sticky() { return keep() ? START_STICKY : START_NOT_STICKY; }

    private Notification.Action action(String label, String command) {
        PendingIntent pending = PendingIntent.getService(this, 0,
                new Intent(this, CaptureService.class).setAction(command), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, label, pending)
                .setAuthenticationRequired("resume".equals(command)).build();
    }

    private Notification notification() {
        Notification.Builder note = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.wave).setOngoing(true).setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentTitle(paused ? "Listener · Paused" : waiting != null ? "Listener · Waiting" : trial ? "Listener · Battery trial" : "Listener · Microphone on")
                .setContentText(paused ? "Microphone off · Tap Resume to listen" : waiting != null ? waiting + " · Auto-resume on" : trial ? "Trial audio is discarded" : "Filtering for speech on this phone")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, ListenerActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
                .addAction(paused ? action("Resume", "resume") : action("Pause", "pause"));
        if (!paused && !trial && waiting == null) note.addAction(action("Remember", "mark"));
        return note.addAction(action("Stop", "stop")).build();
    }

    private boolean visibleControls() {
        return notices.areNotificationsEnabled()
                && notices.getNotificationChannel(CHANNEL).getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String command = intent == null ? "" : intent.getAction();
        if (active) {
            synchronized (controls) {
                if ("pause".equals(command)) {
                    // Saved before anything else, so a crash cannot turn a pause into a restart.
                    if (!trial) prefs.edit().putBoolean("held", true).commit();
                    pauseRequested = true;
                }
                if ("resume".equals(command) && paused) pauseRequested = false;
                if ("stop".equals(command)) {
                    if (!trial) prefs.edit().putBoolean("wanted", false).apply();
                    stopReason = "Session ended";
                }
                if ("mark".equals(command) && !pauseRequested && !paused && !trial && waiting == null)
                    remember.set(true);
                controls.notifyAll();
            }
            return sticky();
        }
        // Android restarted the service after ending the process. It may refuse the microphone,
        // in which case the owner gets a one-tap notification instead.
        boolean revived = intent == null && Resume.wanted(this) && !Resume.prefs(this).getBoolean("held", false);
        if (revived) command = "start";
        if (!"start".equals(command) && !"trial".equals(command)) {
            Resume.ask(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        prefs = getSharedPreferences("session", MODE_PRIVATE);
        notices = getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, "Microphone controls",
                NotificationManager.IMPORTANCE_LOW));
        trial = "trial".equals(command);
        initial = battery(this);
        clips = analyzed = selected = 0;
        capturing = false;
        paused = pauseRequested = false;
        waiting = hold = null;
        start = SystemClock.elapsedRealtime();
        stopReason = null;
        remember.set(false);
        try {
            if (!visibleControls() || checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) throw new SecurityException();
            startForeground(7, notification());
        } catch (RuntimeException e) {
            state = revived ? "Interrupted by Android" : "Enable microphone and notification controls";
            Resume.ask(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        state = trial ? "Battery trial" : "Listening";
        active = true;
        if (!trial) prefs.edit().putBoolean("wanted", true).putBoolean("held", false).apply();
        Resume.clear(this);
        registerReceiver(power, new IntentFilter(Intent.ACTION_POWER_CONNECTED));
        new Thread(this::record, "listener-capture").start();
        return sticky();
    }

    private void waitingFor(String reason) {
        if (java.util.Objects.equals(waiting, reason)) return;
        waiting = reason;
        notices.notify(7, notification());
    }

    private boolean controlsShown() {
        for (android.service.notification.StatusBarNotification n : notices.getActiveNotifications())
            if (n.getId() == 7) return true;
        return false;
    }

    private void checkLimits(long limit, Vault vault) {
        if (stopReason != null) return;
        boolean keep = keep();
        if (!visibleControls()) { stopReason = "Notifications disabled"; return; }
        if (keep) {
            // The microphone never runs without its controls: put a dismissed notification back.
            if (!controlsShown()) notices.notify(7, notification());
            hold = Limits.batteryHold("Battery low".equals(hold), battery(this), charging(this)) ? "Battery low"
                    : vault.full() ? "Storage full" : null;
            return;
        }
        hold = null;
        if (SystemClock.elapsedRealtime() - start >= limit)
            stopReason = trial ? "Trial complete" : "12-hour limit reached";
        else if (battery(this) <= Limits.STOP_AT) stopReason = "Stopped at 20% battery";
        else if (!trial && vault.full()) stopReason = "Storage limit reached";
        else if (!controlsShown()) stopReason = "Controls dismissed";
    }

    @SuppressLint("MissingPermission") // Checked before starting the foreground service.
    private void record() {
        long limit = (trial ? 1 : 12) * 3600_000L;
        Vault vault = new Vault(this);
        AudioRecord mic = null;
        // Android manages capture power while AudioRecord is active.
        try (SpeechDetector detector = new SpeechDetector()) {
            if (!keep() && initial <= Limits.STOP_AT) { stopReason = "Battery at or below 20%"; return; }
            if (!trial && (!vault.paired() || !keep() && vault.full())) {
                stopReason = "Check pairing or free space";
                return;
            }
            int min = AudioRecord.getMinBufferSize(Segmenter.RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            AudioManager audioManager = getSystemService(AudioManager.class);
            Segmenter gate = new Segmenter(trial ? null : (audio, marked) -> {
                vault.enqueue(audio, marked);
                SyncJob.schedule(this, false);
                if (vault.full()) {
                    if (keep()) hold = "Storage full";
                    else stopReason = "Storage limit reached";
                }
            });
            short[] frame = new short[Segmenter.FRAME];
            // Fewer blocking read calls while listening. Keep responsive 100 ms detector frames.
            short[] batch = new short[5 * frame.length];
            int frames = 0, used = 0, errors = 0;
            long nextCheck = keep() ? start : start + 10000, retryAfter = 0;
            boolean interrupted = false;
            while (stopReason == null) {
                long now = SystemClock.elapsedRealtime();
                if (now >= nextCheck) {
                    checkLimits(limit, vault);
                    nextCheck = now + 10000;
                    if (stopReason != null) break;
                }
                if (pauseRequested || hold != null) {
                    // Only advertise Resume once the recorder is released and the clip is closed.
                    if (mic != null) {
                        mic.release();
                        mic = null;
                    }
                    gate.interrupt();
                    updateStats(gate, frames);
                    remember.set(false);
                    used = errors = 0;
                    interrupted = false;
                    retryAfter = 0;
                    while ((pauseRequested || hold != null) && stopReason == null) {
                        boolean pausing = pauseRequested;
                        String why = pausing ? null : hold;
                        if (paused != pausing || !java.util.Objects.equals(waiting, why)) {
                            paused = pausing;
                            waiting = why;
                            if (!trial) prefs.edit().putBoolean("held", pausing).apply();
                            notices.notify(7, notification());
                        }
                        synchronized (controls) {
                            if (pausing == pauseRequested && stopReason == null) controls.wait(10000);
                        }
                        checkLimits(limit, vault);
                    }
                    if (stopReason != null) break;
                    // Recheck media and calls before opening a fresh AudioRecord.
                    paused = false;
                    if (!trial) prefs.edit().putBoolean("held", false).apply();
                    waiting = null;
                    waitingFor("Checking microphone");
                    continue;
                }
                if (mic == null && now < retryAfter) {
                    Thread.sleep(400);
                    continue;
                }
                // Check both before acquiring the mic and after each read. Drop the
                // whole in-flight batch if playback or a competing recorder starts.
                String reason = null;
                boolean keepStream = false;
                if (mic != null) {
                    int n = mic.read(batch, used, batch.length - used);
                    if (stopReason != null) break;
                    if (pauseRequested) continue; // Discard a read that raced Pause.
                    if (n <= 0) reason = "Mic unavailable";
                    else used += n;
                }
                if (audioManager.getMode() != AudioManager.MODE_NORMAL) reason = "Call in progress";
                else if (audioManager.isMusicActive()) reason = "Media playing";
                else if (reason == null && mic != null) {
                    AudioRecordingConfiguration cfg = mic.getActiveRecordingConfiguration();
                    if (cfg != null && cfg.isClientSilenced()) {
                        // Retain the silenced stream so restarting AudioRecord doesn't
                        // steal the microphone back from dictation.
                        reason = "Mic in use";
                        keepStream = true;
                    }
                }
                if (reason != null) {
                    if (!keepStream && mic != null) {
                        mic.release();
                        mic = null;
                    }
                    if (!interrupted) {
                        gate.interrupt();
                        updateStats(gate, frames);
                        interrupted = true;
                    }
                    used = 0;
                    remember.set(false);
                    waitingFor(reason);
                    boolean failing = "Mic unavailable".equals(reason) && ++errors >= 4;
                    if (failing && !keep()) {
                        stopReason = "Microphone unavailable";
                        break;
                    }
                    retryAfter = SystemClock.elapsedRealtime() + (failing ? 30_000 : 2000);
                    continue;
                }
                if (pauseRequested || stopReason != null) continue;
                if (mic == null) {
                    mic = new AudioRecord(MediaRecorder.AudioSource.MIC, Segmenter.RATE,
                            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 64000));
                    if (mic.getState() == AudioRecord.STATE_INITIALIZED) {
                        try { mic.startRecording(); } catch (IllegalStateException ignored) { /* retry below */ }
                    }
                    if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                        mic.release();
                        mic = null;
                        boolean failing = ++errors >= 4;
                        if (failing && !keep()) { stopReason = "Microphone unavailable"; break; }
                        waitingFor("Mic unavailable");
                        retryAfter = SystemClock.elapsedRealtime() + (failing ? 30_000 : 2000);
                    }
                    continue;
                }
                if (used < batch.length) continue;
                used = 0;
                errors = 0;
                if (interrupted) {
                    // Exclude a mixed batch when the other app releases its microphone.
                    interrupted = false;
                    waitingFor(null);
                    continue;
                }
                waitingFor(null);
                for (int offset = 0; offset < batch.length && stopReason == null && !pauseRequested; offset += frame.length) {
                    System.arraycopy(batch, offset, frame, 0, frame.length);
                    if (remember.getAndSet(false)) gate.remember();
                    gate.push(frame, detector.speech(frame));
                    frames++;
                }
                updateStats(gate, frames);
            }
            if (mic != null) mic.stop();
            gate.flush();
            updateStats(gate, frames);
        } catch (LinkageError e) {
            stopReason = "Speech detector unavailable";
        } catch (Exception e) {
            stopReason = "Interrupted. Check microphone and storage.";
        } finally {
            if (mic != null) mic.release();
            capturing = false;
            waiting = null;
            long elapsed = SystemClock.elapsedRealtime() - start;
            int end = battery(this);
            prefs.edit().putLong("elapsed", elapsed).putInt("initial", initial).putInt("end", end)
                    .putInt("analyzed", analyzed).putInt("selected", selected)
                    .putInt("clips", clips).putString("state", stopReason).putBoolean("trial", trial).apply();
            if (!trial) SyncJob.schedule(this, false);
            new Handler(getMainLooper()).post(() -> {
                state = stopReason;
                active = false;
                paused = false;
                stopForeground(STOP_FOREGROUND_REMOVE);
                // Anything but an explicit Stop leaves a one-tap way back.
                if (!trial) Resume.ask(this);
                stopSelf();
            });
        }
    }

    private static void updateStats(Segmenter gate, int frames) {
        capturing = gate.capturing();
        analyzed = frames;
        selected = gate.selected();
        clips = gate.clips();
    }

    @Override public void onDestroy() {
        try { unregisterReceiver(power); } catch (IllegalArgumentException ignored) { /* never started */ }
        synchronized (controls) {
            if (active && stopReason == null) stopReason = "System stopped capture";
            controls.notifyAll();
        }
        super.onDestroy();
    }
}
