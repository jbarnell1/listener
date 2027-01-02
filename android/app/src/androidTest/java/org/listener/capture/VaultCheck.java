package org.listener.capture;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.File;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;

/** Uses an isolated cache directory. Never touches a paired installation. */
public final class VaultCheck extends Instrumentation {
    private String testCert;
    private boolean playback, saturday;
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        testCert = arguments.getString("loopbackCert");
        playback = "yes".equals(arguments.getString("playback"));
        saturday = "yes".equals(arguments.getString("saturday"));
        start();
    }

    /** Place reminders against a real Saturday server on localhost, with invented rows. */
    private static void reminders(android.content.Context isolated) throws Exception {
        String mine = DayStore.id();
        PlaceStore.edit(isolated, s -> {
            s.saturday = "https://localhost:18346";
            s.places.add(new PlaceStore.Place("p", "Corner market", 40.0, -100.0, 0));
            s.reminders.add(mine, "Corner market", "Lemons");
        });
        if (!CompanionJob.sync(isolated)) throw new AssertionError(PlaceStore.load(isolated).status);
        PlaceStore s = PlaceStore.load(isolated);
        // The server also holds one reminder added on its web page.
        if (!s.reminders.added.isEmpty() || s.reminders.at(s.places.get(0).names()).size() != 2)
            throw new AssertionError("Reminders did not sync");
        PlaceStore.edit(isolated, x -> x.reminders.finish(mine));
        if (!CompanionJob.sync(isolated)) throw new AssertionError("Second sync failed");
        s = PlaceStore.load(isolated);
        if (!s.reminders.done.isEmpty() || s.reminders.list().size() != 1 || s.places.get(0).lat != 40.0)
            throw new AssertionError("Finished reminder came back");
        // An unknown place asks once, on one notice, and never again for the same reminder.
        android.app.NotificationManager notices = isolated.getSystemService(android.app.NotificationManager.class);
        PlaceStore.edit(isolated, x -> { x.on = true; x.places.clear(); });
        Arrival.strays(isolated, PlaceStore.load(isolated));
        Thread.sleep(500);
        if (!asked(notices)) throw new AssertionError("Unknown place was not raised");
        notices.cancel(21);
        Thread.sleep(500);
        Arrival.strays(isolated, PlaceStore.load(isolated));
        Thread.sleep(500);
        if (asked(notices)) throw new AssertionError("Unknown place asked twice");
    }

    private static boolean asked(android.app.NotificationManager notices) {
        for (android.service.notification.StatusBarNotification n : notices.getActiveNotifications())
            if (n.getId() == 21) return true;
        return false;
    }

    // Optional isolated integration check. Only the test process trusts the supplied
    // self-signed localhost certificate. Production code always uses platform trust.
    private void trustLoopback() throws Exception {
        java.security.KeyStore local = java.security.KeyStore.getInstance("PKCS12");
        local.load(null, null);
        byte[] der = android.util.Base64.decode(testCert, android.util.Base64.DEFAULT);
        local.setCertificateEntry("localhost", java.security.cert.CertificateFactory.getInstance("X.509")
                .generateCertificate(new java.io.ByteArrayInputStream(der)));
        javax.net.ssl.TrustManagerFactory factory = javax.net.ssl.TrustManagerFactory.getInstance(
                javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm());
        factory.init(local);
        javax.net.ssl.SSLContext context = javax.net.ssl.SSLContext.getInstance("TLS");
        context.init(null, factory.getTrustManagers(), null);
        javax.net.ssl.HttpsURLConnection.setDefaultSSLSocketFactory(context.getSocketFactory());
    }
    private void loopback(String key) throws Exception {
        trustLoopback();
        org.json.JSONObject cfg = new org.json.JSONObject().put("device", "test").put("key", key)
                .put("url", "https://localhost:18346/ingest");
        Segmenter gate = new Segmenter((audio, marked) -> {
            if (SyncJob.send(cfg, "1234567890123-1.clip", audio) != 200)
                throw new AssertionError("No acknowledgement");
        });
        gate.remember();
        gate.push(new short[Segmenter.FRAME], false);
        gate.flush();
    }
    private String checkSpeech() throws Exception {
        // Reproducible noise mix. An optional generated voice goes in the debug app cache.
        File speech = new File(getTargetContext().getCacheDir(), "test.pcm");
        byte[] pcm = speech.isFile() ? Files.readAllBytes(speech.toPath()) : new byte[0];
        java.nio.ShortBuffer words = java.nio.ByteBuffer.wrap(pcm)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        int wordFrames = words.remaining() / Segmenter.FRAME;
        short[] frame = new short[Segmenter.FRAME];
        Segmenter trial = new Segmenter(null);
        Random noise = new Random(42);
        try (SpeechDetector detector = new SpeechDetector()) {
            for (int i = 0; i < 300; i++) {
                for (int k = 0; k < frame.length; k++) {
                    double hum = Math.sin(k * 2 * Math.PI * 120 / Segmenter.RATE);
                    frame[k] = (short) (i < 100 ? 0 : i < 200 ? 1400 * hum : noise.nextInt(2001) - 1000);
                }
                trial.push(frame, detector.speech(frame));
            }
            trial.interrupt();
            if (trial.selected() > 10) throw new AssertionError("Noise passed: " + trial.selected());
            int noiseFrames = trial.selected();
            for (int i = 0; i < wordFrames; i++) {
                words.get(frame);
                trial.push(frame, detector.speech(frame));
            }
            trial.flush();
            int voice = trial.selected() - noiseFrames;
            if (wordFrames > 0 && voice < wordFrames * .70) throw new AssertionError("Speech lost: " + voice);
            return "Noise " + noiseFrames + "/300, voice " + voice + "/" + wordFrames + " (100 ms frames)";
        }
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            result.putString("detector", checkSpeech());
            if (playback) result.putString("playback", PlaybackCheck.run(this));
            File temp = Files.createTempDirectory(getTargetContext().getCacheDir().toPath(), "fixture").toFile();
            Vault v = new Vault(new android.content.ContextWrapper(getTargetContext()) {
                @Override public File getNoBackupFilesDir() { return temp; }
            });
            String key = "ab".repeat(32);
            v.pair("https://example.org/listener", "test", key);
            if (!key.equals(v.connection().getString("key"))) throw new AssertionError("Config round trip");
            byte[] data = new byte[90 * 32000 + 44];
            new Random(42).nextBytes(data);
            v.enqueue(data, true);
            File clip = v.files()[0];
            byte[] encrypted = Files.readAllBytes(clip.toPath());
            if (Arrays.equals(data, encrypted) || !Arrays.equals(data, v.read(clip)))
                throw new AssertionError("Audio round trip");
            try {
                v.pair("https://example.net", "other", key);
                throw new AssertionError("Queue redirected");
            } catch (IllegalStateException expected) { /* destination locked */ }
            encrypted[200] ^= 1;
            Files.write(clip.toPath(), encrypted);
            try {
                v.read(clip);
                throw new AssertionError("Tampered data accepted");
            } catch (java.security.GeneralSecurityException expected) { /* integrity verified */ }
            Files.delete(clip.toPath());
            if (saturday) {
                trustLoopback();
                android.content.Context isolated = new android.content.ContextWrapper(getTargetContext()) {
                    @Override public File getNoBackupFilesDir() { return temp; }
                };
                java.util.TimeZone zone = java.util.TimeZone.getDefault();
                try {
                    // Optional prompts keep daytime hours, so the check always runs at noon.
                    int hour = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.HOUR_OF_DAY);
                    java.util.TimeZone.setDefault(new java.util.SimpleTimeZone((12 - hour) * 3600_000, "noon"));
                    reminders(isolated);
                    DayCheck.handover(isolated);
                    DayCheck.alerts(isolated);
                    DayCheck.moments(isolated);
                } finally { java.util.TimeZone.setDefault(zone); }
                result.putString("saturday", "PASS place reminders, handover, alerts and place moments");
            } else if (testCert != null) loopback(key);
            result.putString("result", "PASS encrypted queue, pairing and integrity" +
                    (testCert == null || saturday ? "" : ", HTTPS ingest"));
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("result", android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
