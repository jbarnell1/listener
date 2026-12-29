package org.listener.capture;

import android.app.job.*;
import android.content.*;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** Trades place reminders with a private Saturday server. Names and text only, never a location. */
public final class CompanionJob extends JobService {
    private static final ExecutorService SERIAL = Executors.newSingleThreadExecutor();
    private static final int SOON = 15, HOURLY = 16;

    private static JobInfo.Builder job(Context c, int id) {
        return new JobInfo.Builder(id, new ComponentName(c, CompanionJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
    }

    static void soon(Context c) {
        if (PlaceStore.load(c).saturday.isEmpty()) return;
        c.getSystemService(JobScheduler.class).schedule(job(c, SOON)
                .setBackoffCriteria(60_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build());
    }

    static void hourly(Context c) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (PlaceStore.load(c).saturday.isEmpty()) { s.cancel(HOURLY); s.cancel(SOON); return; }
        if (s.getPendingJob(HOURLY) == null) s.schedule(job(c, HOURLY).setPeriodic(3600_000).build());
    }

    @Override public boolean onStartJob(JobParameters params) {
        SERIAL.execute(() -> {
            boolean ok = sync(this);
            jobFinished(params, !ok && params.getJobId() == SOON);
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) { return true; }

    static boolean sync(Context c) {
        String result;
        boolean ok = false;
        try {
            PlaceStore before = PlaceStore.load(c);
            if (before.saturday.isEmpty()) return true;
            List<String> adds = new ArrayList<>(before.reminders.added.keySet());
            List<String> done = new ArrayList<>(before.reminders.done);
            JSONObject body = new JSONObject().put("add", PlaceStore.json(before.reminders.added.values()))
                    .put("done", new JSONArray(done));
            HttpsURLConnection conn = (HttpsURLConnection)
                    new URL(before.saturday + "/api/companion/sync").openConnection();
            try {
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(12_000);
                conn.setReadTimeout(20_000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("X-Saturday-Companion", "1");
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                int code = conn.getResponseCode();
                if (code == 200) {
                    ByteArrayOutputStream text = new ByteArrayOutputStream();
                    try (InputStream in = conn.getInputStream()) {
                        byte[] b = new byte[8192];
                        for (int n; (n = in.read(b)) > 0; ) {
                            text.write(b, 0, n);
                            if (text.size() > 1 << 20) throw new IOException();
                        }
                    }
                    List<Reminders.Item> open = PlaceStore.items(new JSONObject(
                            text.toString("UTF-8")).getJSONArray("reminders"));
                    PlaceStore.edit(c, s -> {
                        // The address may have changed while this was in flight.
                        if (s.saturday.equals(before.saturday)) s.reminders.confirm(adds, done, open);
                    });
                    ok = true;
                    result = "Up to date";
                } else result = code == 403 ? "Saturday does not recognize this phone’s sign-in"
                        : code == 404 ? "Saturday needs an update for reminders" : "Saturday said " + code;
            } finally { conn.disconnect(); }
        } catch (Exception e) {
            result = "Can’t reach Saturday. Changes are saved here.";
        }
        String message = result;
        try {
            PlaceStore.edit(c, s -> s.status = message);
            Arrival.recover(c);
            if (ok) Arrival.strays(c, PlaceStore.load(c));
        } catch (IllegalStateException e) { return true; /* Retrying cannot open the store. */ }
        return ok;
    }
}
