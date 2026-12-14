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
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        testCert = arguments.getString("loopbackCert");
        start();
    }

    // Optional isolated integration check. Only the test process trusts the supplied
    // self-signed localhost certificate. Production code always uses platform trust.
    private void loopback(String key) throws Exception {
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
        org.json.JSONObject cfg = new org.json.JSONObject().put("device", "test").put("key", key)
                .put("url", "https://localhost:18346/ingest");
        Segmenter gate = new Segmenter((audio, marked) -> {
            if (SyncJob.send(cfg, "1234567890123-1.clip", audio) != 200)
                throw new AssertionError("No acknowledgement");
        });
        gate.remember();
        gate.push(new short[Segmenter.FRAME]);
        gate.flush();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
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
            if (testCert != null) loopback(key);
            result.putString("result", "PASS encrypted queue, pairing and integrity" +
                    (testCert == null ? "" : ", HTTPS ingest"));
            finish(Activity.RESULT_OK, result);
        } catch (Throwable e) {
            result.putString("result", android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, result);
        }
    }
}
