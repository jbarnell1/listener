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

/** Trades reminders, notes and the day ahead with a private Saturday server. Never a location. */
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

    private static final class Refused extends IOException {
        final int code;
        Refused(int code) { this.code = code; }
    }

    static JSONObject post(String base, String path, JSONObject body) throws IOException, JSONException {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(base + path).openConnection();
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
            if (code != 200) throw new Refused(code);
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] b = new byte[8192];
                for (int n; (n = in.read(b)) > 0; ) {
                    text.write(b, 0, n);
                    if (text.size() > 1 << 20) throw new IOException();
                }
            }
            return new JSONObject(text.toString("UTF-8"));
        } finally { conn.disconnect(); }
    }

    private static String explain(Exception e) {
        int code = e instanceof Refused ? ((Refused) e).code : 0;
        return code == 403 ? "Saturday does not recognize this phone’s sign-in"
                : code == 404 || code == 405 ? "Saturday needs an update for this" : code > 0 ? "Saturday said " + code
                : "Can’t reach Saturday. Changes are saved here.";
    }

    /** Both lists. Retrying helps with a lost connection, not with a refusal. */
    static boolean sync(Context c) {
        try {
            boolean places = places(c), day = day(c);
            return places && day;
        } catch (IllegalStateException e) { return true; /* Retrying cannot open the store. */ }
    }

    private static boolean places(Context c) {
        String result = "Up to date";
        boolean ok = true, again = false;
        PlaceStore before = PlaceStore.load(c);
        if (before.saturday.isEmpty()) return true;
        try {
            List<String> adds = new ArrayList<>(before.reminders.added.keySet());
            List<String> done = new ArrayList<>(before.reminders.done);
            JSONObject reply = post(before.saturday, "/api/companion/sync", new JSONObject()
                    .put("add", PlaceStore.json(before.reminders.added.values())).put("done", new JSONArray(done)));
            List<Reminders.Item> open = PlaceStore.items(reply.getJSONArray("reminders"));
            PlaceStore.edit(c, s -> {
                // The address may have changed while this was in flight.
                if (s.saturday.equals(before.saturday)) s.reminders.confirm(adds, done, open);
            });
        } catch (IOException | JSONException e) {
            ok = false;
            again = !(e instanceof Refused);
            result = explain(e);
        }
        String message = result;
        PlaceStore.edit(c, s -> s.status = message);
        Arrival.recover(c);
        if (ok) Arrival.strays(c, PlaceStore.load(c));
        return ok || !again;
    }

    /** Send what changed and take the next day and a half. A card is shown only after a second
     *  exchange, when Saturday has agreed that this phone holds it and ntfy will not send it. */
    static boolean day(Context c) {
        String base = PlaceStore.load(c).saturday;
        if (base.isEmpty()) return true;
        String result = "Up to date";
        boolean again = false;
        try {
            for (int round = 0; round < 2; round++) {
                DayStore s = DayStore.edit(c, x -> { });      // makes the device id once
                List<JSONObject> presses = new ArrayList<>(s.presses.subList(0, Math.min(100, s.presses.size()))), notes = new ArrayList<>(s.notes);
                List<String> receipts = new ArrayList<>(s.receipts);
                JSONObject body = new JSONObject().put("device", new JSONObject().put("id", s.device)
                                .put("ready", Alerts.ready(c, s)).put("since", s.since))
                        .put("holding", new JSONArray(s.toHold())).put("presses", new JSONArray(presses))
                        .put("notes", new JSONArray(notes)).put("rules", s.newRules)
                        .put("shown", new JSONArray(receipts.subList(0, Math.min(200, receipts.size()))));
                String sentRules = s.newRules.toString();
                JSONObject reply = post(base, "/api/companion/day", body);
                List<Cards.Card> cards = new ArrayList<>();
                JSONArray rows = reply.getJSONArray("cards");
                for (int i = 0; i < rows.length(); i++) cards.add(DayStore.card(rows.getJSONObject(i), 1000));
                if (!PlaceStore.load(c).saturday.equals(base)) return true;
                Set<String> sent = new HashSet<>();
                for (JSONObject o : presses) sent.add(o.getString("id"));
                for (JSONObject o : notes) sent.add(o.getString("id"));
                s = DayStore.edit(c, x -> {
                    x.presses.removeIf(o -> sent.contains(o.optString("id")));
                    x.notes.removeIf(o -> sent.contains(o.optString("id")));
                    receipts.subList(0, Math.min(200, receipts.size())).forEach(x.receipts::remove);
                    if (x.newRules.toString().equals(sentRules)) x.newRules = new JSONObject();
                    // Saturday leaves out what was already shown. Keep it while its buttons are up.
                    List<Cards.Card> up = new ArrayList<>();
                    Set<String> have = new HashSet<>();
                    for (Cards.Card k : cards) have.add(k.key);
                    for (Cards.Card k : x.cards)
                        if (x.shown.containsKey(k.key) && !have.contains(k.key) && k.gone > System.currentTimeMillis()) up.add(k);
                    x.cards.clear();
                    x.cards.addAll(cards);
                    x.cards.addAll(up);
                    x.today = reply.getJSONObject("today");
                    x.checks = reply.getJSONObject("checks");
                    x.rules = reply.getJSONObject("rules");
                    x.sources = reply.getJSONObject("sources");
                    x.active = reply.getBoolean("active");
                    x.synced = System.currentTimeMillis();
                    // Anything pressed while this was in flight still counts on screen.
                    for (JSONObject o : new ArrayList<>(x.presses)) { x.presses.remove(o); x.press(o.getString("key"), o.getString("do")); }
                });
                boolean waiting = false;
                for (Cards.Card k : cards) waiting |= k.timed() && !k.held && !s.shown.containsKey(k.key);
                if (!s.active || !waiting) break;
            }
        } catch (IOException | JSONException e) {
            again = !(e instanceof Refused);
            result = explain(e);
        }
        String message = result;
        DayStore.edit(c, s -> s.status = message);
        if (message.equals("Up to date")) Alerts.sweep(c);
        Alerts.run(c);
        return !again;
    }
}
