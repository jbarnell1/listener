package org.listener.capture;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONObject;

/** One drain at a time, including across JobService recreation. */
public final class SyncJob extends JobService {
    private static final ExecutorService SERIAL = Executors.newSingleThreadExecutor();
    private static final int ID = 14;
    private volatile JobParameters current;

    static void cancel(Context context) {
        context.getSystemService(JobScheduler.class).cancel(ID);
    }

    static void schedule(Context context, boolean now) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (new Vault(context).files().length == 0) return;
        if (!now && scheduler.getPendingJob(ID) != null) return;
        scheduler.schedule(new JobInfo.Builder(ID, new ComponentName(context, SyncJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setMinimumLatency(now ? 0 : 5 * 60_000)
                .setBackoffCriteria(60_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setRequiresBatteryNotLow(true).build());
    }

    private boolean wifi() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    private void status(String message) {
        getSharedPreferences("session", 0).edit().putString("sync", message).apply();
    }

    @Override public boolean onStartJob(JobParameters job) {
        current = job;
        SERIAL.execute(() -> {
            Vault vault = new Vault(this);
            boolean retry = false;
            try {
                JSONObject config = vault.connection();
                for (File file : vault.files()) {
                    if (job != current) return;
                    if (!wifi()) { status("Waiting for unmetered Wi-Fi"); retry = true; break; }
                    status("Sending to Listener…");
                    int result = send(config, file.getName(), vault.read(file));
                    if (result != 200) {
                        status(result == 401 ? "Check device key and phone clock" : "Upload failed (" + result + ")");
                        retry = true;
                        break;
                    }
                    if (!file.delete() && file.exists()) throw new java.io.IOException();
                    status("Received by Listener");
                }
                retry |= vault.files().length > 0;
            } catch (Exception e) {
                status("Could not sync. Check the address and connection.");
                retry = true;
            } finally {
                if (current == job) jobFinished(job, retry);
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        current = null;
        return true;
    }

    static int send(JSONObject settings, String name, byte[] wav) throws Exception {
        String ts = Long.toString(System.currentTimeMillis() / 1000);
        String signature = Protocol.signature(settings.getString("key"), ts, wav);
        HttpsURLConnection conn = (HttpsURLConnection) new URL(settings.getString("url")).openConnection();
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(12_000);
            conn.setReadTimeout(30_000);
            conn.setDoOutput(true);
            conn.setRequestMethod("POST");
            conn.setFixedLengthStreamingMode(wav.length);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("X-Device", settings.getString("device"));
            conn.setRequestProperty("X-Sig", signature);
            conn.setRequestProperty("X-Ts", ts);
            conn.setRequestProperty("X-Seq", name.substring(0, name.indexOf('-')));
            conn.setRequestProperty("X-Mark", name.endsWith("-1.clip") ? "1" : "0");
            try (OutputStream out = conn.getOutputStream()) { out.write(wav); }
            int code = conn.getResponseCode();
            if (code != 200) return code;
            try (InputStream in = conn.getInputStream()) {
                byte[] buffer = new byte[1024];
                int count = 0, n;
                while (count < buffer.length && (n = in.read(buffer, count, buffer.length - count)) > 0)
                    count += n;
                JSONObject response = new JSONObject(new String(buffer, 0, count, StandardCharsets.UTF_8));
                if (count == buffer.length || response.optLong("acked", 0) <= 0) throw new java.io.IOException();
                return 200;
            }
        } finally { conn.disconnect(); }
    }
}
