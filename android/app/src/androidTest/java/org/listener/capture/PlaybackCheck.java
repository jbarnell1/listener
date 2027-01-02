package org.listener.capture;

import android.app.Instrumentation;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Build;
import android.os.SystemClock;
import java.util.function.BooleanSupplier;

/** Only for a disposable emulator with host audio disabled. */
final class PlaybackCheck {
    private static void await(BooleanSupplier condition, String stage) {
        long until = SystemClock.elapsedRealtime() + 8000;
        while (!condition.getAsBoolean()) {
            if (SystemClock.elapsedRealtime() > until)
                throw new AssertionError(stage + " failed: " + CaptureService.state + ", " + CaptureService.waiting);
            SystemClock.sleep(100);
        }
    }

    private static Notification.Action action(Context ctx, String label) {
        for (android.service.notification.StatusBarNotification sbn :
                ctx.getSystemService(NotificationManager.class).getActiveNotifications()) {
            if (sbn.getId() != 7) continue;
            for (Notification.Action action : sbn.getNotification().actions)
                if (label.contentEquals(action.title)) return action;
        }
        return null;
    }

    private static void tap(Context ctx, String label) throws Exception {
        await(() -> action(ctx, label) != null, "Missing " + label);
        action(ctx, label).actionIntent.send();
    }

    static String run(Instrumentation test) throws Exception {
        if (!Build.HARDWARE.startsWith("ranchu") && !Build.HARDWARE.startsWith("goldfish"))
            throw new IllegalStateException("Requires a disposable emulator");
        Context ctx = test.getTargetContext();
        android.app.Activity activity = test.startActivitySync(new Intent(ctx, ListenerActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        Intent service = new Intent(ctx, CaptureService.class);
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(32000).build();
        try {
            short[] samples = new short[16000];
            java.util.Arrays.fill(samples, (short) 1);
            track.write(samples, 0, samples.length);
            track.setLoopPoints(0, samples.length, -1);
            ctx.startForegroundService(new Intent(service).setAction("trial"));
            await(() -> CaptureService.active && CaptureService.analyzed > 0, "Trial");
            track.play();
            await(() -> "Media playing".equals(CaptureService.waiting), "Media hold");
            int before = CaptureService.analyzed;
            SystemClock.sleep(2400);
            if (!CaptureService.active || CaptureService.analyzed != before)
                throw new AssertionError("Session ended or analyzed media");
            track.pause();
            await(() -> CaptureService.waiting == null && CaptureService.analyzed > before, "Resume");
            track.play();
            await(() -> "Media playing".equals(CaptureService.waiting), "Second hold");
            long session = CaptureService.start;
            test.runOnMainSync(() -> activity.moveTaskToBack(true));
            tap(ctx, "Pause");
            await(() -> CaptureService.paused && action(ctx, "Resume") != null, "Manual pause");
            track.pause();
            int held = CaptureService.analyzed;
            SystemClock.sleep(2600);
            if (!CaptureService.active || !CaptureService.paused || CaptureService.analyzed != held
                    || action(ctx, "Stop") == null || action(ctx, "Remember") != null)
                throw new AssertionError("Manual pause overridden or controls missing");
            tap(ctx, "Resume");
            await(() -> CaptureService.analyzed > held, "Resume in background");
            if (CaptureService.start != session || !CaptureService.trial)
                throw new AssertionError("Session reset");
            tap(ctx, "Pause");
            await(() -> CaptureService.paused && action(ctx, "Resume") != null, "Pause active mic");
            android.media.AudioManager audio = ctx.getSystemService(android.media.AudioManager.class);
            await(() -> audio.getActiveRecordingConfigurations().isEmpty(), "Mic still held");
            int pausedAt = CaptureService.analyzed;
            track.play();
            await(() -> audio.isMusicActive(), "New playback");
            tap(ctx, "Resume");
            await(() -> "Media playing".equals(CaptureService.waiting), "Resume respects playback");
            if (CaptureService.analyzed != pausedAt) throw new AssertionError("Media captured");
            track.pause();
            await(() -> CaptureService.analyzed > pausedAt, "Resume after playback");
            tap(ctx, "Pause");
            await(() -> action(ctx, "Resume") != null, "Third pause");
            tap(ctx, "Stop");
            await(() -> !CaptureService.active && action(ctx, "Resume") == null, "Stop while paused");
            return "PASS background shade pause, mic release, resume, media holds and stop";
        } finally {
            track.release();
            if (CaptureService.active) ctx.startService(new Intent(service).setAction("stop"));
        }
    }
}
