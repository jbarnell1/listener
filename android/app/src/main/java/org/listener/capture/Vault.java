package org.listener.capture;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

final class Vault {
    private static final String ALIAS = "listener.capture.v1";
    private final File dir;
    Vault(Context context) { dir = context.getNoBackupFilesDir(); }

    private static synchronized SecretKey key() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (store.containsAlias(ALIAS)) return (SecretKey) store.getKey(ALIAS, null);
        KeyGenerator generator = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private void write(File file, byte[] bytes) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key());
        c.updateAAD(file.getName().getBytes(StandardCharsets.UTF_8));
        byte[] data = c.doFinal(bytes);
        AtomicFile atomic = new AtomicFile(file);
        FileOutputStream stream = atomic.startWrite();
        try {
            stream.write(c.getIV());
            stream.write(data);
            atomic.finishWrite(stream);
        } catch (Exception e) {
            atomic.failWrite(stream);
            throw e;
        }
    }

    byte[] read(File file) throws Exception {
        byte[] blob = Files.readAllBytes(file.toPath());
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, blob, 0, 12));
        c.updateAAD(file.getName().getBytes(StandardCharsets.UTF_8));
        return c.doFinal(blob, 12, blob.length - 12);
    }

    /** Small private records kept beside the pairing, such as saved places. Null when absent. */
    byte[] load(String name) throws Exception {
        File file = new File(dir, name);
        return file.isFile() ? read(file) : null;
    }
    void save(String name, byte[] bytes) throws Exception { write(new File(dir, name), bytes); }

    private File config() { return new File(dir, "connection"); }
    boolean paired() { return config().isFile(); }
    JSONObject connection() throws Exception {
        synchronized (Vault.class) { return readConnection(); }
    }

    private JSONObject readConnection() throws Exception {
        JSONObject settings = new JSONObject(new String(read(config()), StandardCharsets.UTF_8));
        // The same backend and pairing moved to a new host. Keep queued audio encrypted.
        String current = settings.getString("url");
        String target = Protocol.migrated(current, BuildConfig.MOVE_FROM, BuildConfig.MOVE_TO);
        if (!current.equals(target)) {
            settings.put("url", target);
            write(config(), settings.toString().getBytes(StandardCharsets.UTF_8));
        }
        return settings;
    }

    void pair(String url, String device, String secret) throws Exception {
        if (!device.matches("[A-Za-z0-9_-]{1,64}") || !secret.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException();
        JSONObject settings = new JSONObject().put("url", Protocol.endpoint(url))
                .put("device", device).put("key", secret);
        if (paired() && files().length > 0) {
            JSONObject old = connection();
            if (!old.getString("url").equals(settings.getString("url"))
                    || !old.getString("device").equals(device)) throw new IllegalStateException();
        }
        write(config(), settings.toString().getBytes(StandardCharsets.UTF_8));
    }

    File[] files() {
        File[] list = dir.listFiles((folder, name) -> name.endsWith(".clip"));
        if (list == null) throw new IllegalStateException("Storage unavailable");
        Arrays.sort(list);
        return list;
    }

    boolean full() {
        long total = 0;
        for (File f : files()) total += f.length();
        return total >= 512L * 1024 * 1024 || dir.getUsableSpace() < 64L * 1024 * 1024;
    }

    void enqueue(byte[] wav, boolean marked) throws Exception {
        long seq = System.currentTimeMillis();
        String suffix = marked ? "-1.clip" : "-0.clip";
        while (new File(dir, seq + suffix).exists()) seq++;
        write(new File(dir, seq + suffix), wav);
    }
}
