package org.listener.capture;

import android.app.Instrumentation;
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

    static String run(Instrumentation test) {
        if (!Build.HARDWARE.startsWith("ranchu") && !Build.HARDWARE.startsWith("goldfish"))
            throw new IllegalStateException("Requires a disposable emulator");
        Context ctx = test.getTargetContext();
        test.startActivitySync(new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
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
            ctx.startService(new Intent(service).setAction("pause"));
            await(() -> !CaptureService.active, "Manual pause");
            track.pause();
            SystemClock.sleep(2600);
            if (CaptureService.active) throw new AssertionError("Manual pause overridden");
            return "PASS media hold, resume and manual pause";
        } finally {
            track.release();
            if (CaptureService.active) ctx.startService(new Intent(service).setAction("stop"));
        }
    }
}
