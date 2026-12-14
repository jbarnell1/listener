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
    static volatile boolean active, trial;
    static volatile long start;
    static volatile int clips, initial;
    static volatile String state;
    private static final String CHANNEL = "capture";
    private final AtomicBoolean remember = new AtomicBoolean();
    private volatile String stopReason;
    private SharedPreferences prefs;
    private NotificationManager notices;

    @Override public IBinder onBind(Intent intent) { return null; }

    static int battery(Context c) {
        Intent status = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (status == null) return -1;
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / Math.max(1, scale);
    }

    private Notification.Action action(String label, String command) {
        PendingIntent pending = PendingIntent.getService(this, 0,
                new Intent(this, CaptureService.class).setAction(command), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, label, pending).build();
    }

    private Notification notification() {
        Notification.Builder note = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.wave).setOngoing(true).setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentTitle(trial ? "Listener · Battery trial" : "Listener · Microphone on")
                .setContentText(trial ? "Trial audio is discarded" : "Recording sound for your homelab")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
                .addAction(action("Pause", "pause"));
        if (!trial) note.addAction(action("Remember", "mark"));
        return note.addAction(action("Stop", "stop")).build();
    }

    private boolean visibleControls() {
        return notices.areNotificationsEnabled()
                && notices.getNotificationChannel(CHANNEL).getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String command = intent == null ? "" : intent.getAction();
        if (active) {
            if ("pause".equals(command)) stopReason = "Paused";
            if ("stop".equals(command)) stopReason = "Session ended";
            if ("mark".equals(command) && !trial) remember.set(true);
            return START_NOT_STICKY;
        }
        if (!"start".equals(command) && !"trial".equals(command)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        prefs = getSharedPreferences("session", MODE_PRIVATE);
        notices = getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, "Microphone controls",
                NotificationManager.IMPORTANCE_LOW));
        trial = "trial".equals(command);
        initial = battery(this);
        clips = 0;
        start = SystemClock.elapsedRealtime();
        stopReason = null;
        remember.set(false);
        try {
            if (!visibleControls() || checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) throw new SecurityException();
            startForeground(7, notification());
        } catch (RuntimeException e) {
            state = "Enable microphone and notification controls";
            stopSelf();
            return START_NOT_STICKY;
        }
        state = trial ? "Battery trial" : "Listening";
        active = true;
        new Thread(this::record, "listener-capture").start();
        return START_NOT_STICKY;
    }

    @SuppressLint("MissingPermission") // Checked before starting the foreground service.
    private void record() {
        long limit = (trial ? 1 : 12) * 3600_000L;
        Vault vault = new Vault(this);
        PowerManager.WakeLock wake = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Listener:Capture");
        AudioRecord mic = null;
        try {
            if (initial <= 20) { stopReason = "Battery at or below 20%"; return; }
            if (!trial && (!vault.paired() || vault.full())) {
                stopReason = "Check pairing or free space";
                return;
            }
            wake.acquire(limit + 30_000);
            int min = AudioRecord.getMinBufferSize(Segmenter.RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            mic = new AudioRecord(MediaRecorder.AudioSource.MIC, Segmenter.RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 64_000));
            Segmenter gate = new Segmenter((audio, marked) -> {
                if (!trial) {
                    vault.enqueue(audio, marked);
                    SyncJob.schedule(this, false);
                    if (vault.full()) stopReason = "Storage limit reached";
                }
                clips++;
            });
            short[] frame = new short[Segmenter.FRAME];
            mic.startRecording();
            if (mic.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
            int frames = 0, used = 0;
            while (stopReason == null) {
                int count = mic.read(frame, used, frame.length - used);
                if (count <= 0) { stopReason = "Microphone interrupted"; break; }
                used += count;
                if (used < frame.length) continue;
                used = 0;
                if (remember.getAndSet(false)) gate.remember();
                gate.push(frame);
                if (++frames % 10 == 0) {
                    AudioRecordingConfiguration cfg = mic.getActiveRecordingConfiguration();
                    if (cfg != null && cfg.isClientSilenced()) stopReason = "Microphone interrupted";
                    if (SystemClock.elapsedRealtime() - start >= limit)
                        stopReason = trial ? "Trial complete" : "12-hour limit reached";
                    if (frames % 100 == 0) {
                        if (battery(this) <= 20) stopReason = "Stopped at 20% battery";
                        if (!visibleControls()) stopReason = "Notifications disabled";
                        if (notices.getActiveNotifications().length == 0) stopReason = "Controls dismissed";
                    }
                }
            }
            mic.stop();
            gate.flush();
        } catch (Exception e) {
            stopReason = "Interrupted. Check microphone and storage.";
        } finally {
            if (mic != null) mic.release();
            if (wake.isHeld()) wake.release();
            long elapsed = SystemClock.elapsedRealtime() - start;
            int end = battery(this);
            prefs.edit().putLong("elapsed", elapsed).putInt("initial", initial).putInt("end", end)
                    .putInt("clips", clips).putString("state", stopReason).putBoolean("trial", trial).apply();
            if (!trial) SyncJob.schedule(this, false);
            new Handler(getMainLooper()).post(() -> {
                state = stopReason;
                active = false;
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            });
        }
    }

    @Override public void onDestroy() {
        if (active && stopReason == null) stopReason = "System stopped capture";
        super.onDestroy();
    }
}
