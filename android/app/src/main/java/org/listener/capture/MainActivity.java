package org.listener.capture;

import android.content.*;
import android.graphics.Paint;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.text.DateFormat;
import java.util.*;
import org.json.*;

/** Today: one thing worth doing, anything urgent, then the rest. Readable with no signal. */
public final class MainActivity extends Screen {
    private LinearLayout page;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long drawn = -1;
    private String drawnStatus = "";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        page = page();
    }

    private final Runnable watch = new Runnable() {
        @Override public void run() {
            try {
                DayStore s = DayStore.load(MainActivity.this);
                if (s.synced != drawn || !s.status.equals(drawnStatus)) draw();
            } catch (IllegalStateException e) { /* Shown by draw(). */ }
            handler.postDelayed(this, 1500);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        SyncJob.schedule(this, false);
        Resume.whenVisible(this);
        draw();
        handler.postDelayed(watch, 1500);
    }
    @Override protected void onPause() {
        handler.removeCallbacks(watch);
        super.onPause();
    }

    private void press(String key, String action) {
        Alerts.press(this, key, action);
        draw();
    }

    private void draw() {
        page.removeAllViews();
        title(page, "Today");
        try {
            DayStore s = DayStore.load(this);
            PlaceStore places = PlaceStore.load(this);
            draw(s, places);
            if (!places.saturday.isEmpty()) full(places.saturday, s.sources.optBoolean("library"));
        }
        catch (IllegalStateException | JSONException e) {
            text(page, "Today could not be opened on this phone. Recording and its queue are not affected.", 16, INK, 12);
        }
    }

    private void draw(DayStore s, PlaceStore places) throws JSONException {
        drawn = s.synced;
        drawnStatus = s.status;
        long now = System.currentTimeMillis();
        JSONObject t = s.today;
        boolean fresh = s.fresh(now);
        text(page, DateFormat.getDateInstance(DateFormat.FULL).format(new Date(now)), 15, GRAY, 2);
        if (places.saturday.isEmpty()) {
            LinearLayout c = card(page);
            strong(text(c, "Connect Saturday", 18, INK, 0));
            text(c, "Bring your list, family schedule and readings to this phone. Recording and Places work without it.", 15, GRAY, 6);
            button(box(c, true, 14), "Open Settings", PINE, PAPER, v -> startActivity(new Intent(this, SettingsActivity.class)));
            return;
        }
        if (!s.status.isEmpty() && !s.status.equals("Up to date") || fresh && now - s.synced > 12 * 3600_000L)
            text(page, (s.status.isEmpty() || s.status.equals("Up to date") ? "" : s.status + " ") + (s.synced == 0 ? ""
                    : "Last updated " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(s.synced)) + "."),
                    13, 0xff7a4a12, 8);
        if (!fresh) {
            text(page, s.synced == 0 ? "Getting today from Saturday…" : "The saved copy is too old to rely on. It updates when Saturday is in reach.", 16, INK, 16);
            return;
        }
        boolean yesterday = !t.getString("day").equals(new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date(now)));
        if (yesterday) text(page, "This list is from " + t.getString("day") + ".", 14, 0xff7a4a12, 8);

        List<JSONObject> urgent = new ArrayList<>(), rest = new ArrayList<>(), done = new ArrayList<>();
        JSONArray items = t.getJSONArray("items");
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.getJSONObject(i);
            (o.optBoolean("done") ? done : o.optBoolean("urgent") && !yesterday ? urgent : rest).add(o);
        }
        if (!urgent.isEmpty()) {
            LinearLayout c = card(page);
            c.setBackground(shape(0xfffff1d6, 22));
            strong(text(c, "Now", 14, 0xff7a4a12, 0));
            for (JSONObject o : urgent) row(c, o);
        }
        JSONObject idea = t.optJSONObject("idea");
        if (idea != null && !yesterday) {
            LinearLayout c = box(page, false, 16);
            c.setPadding(dp(22), dp(20), dp(22), dp(20));
            c.setBackground(shape(PINE, 28));
            text(c, idea.getString("why"), 13, MINT, 0);
            TextView head = text(c, idea.getString("title"), 25, PAPER, 8), body = text(c, idea.getString("body"), 16, CLOUD, 6);
            head.setTypeface(android.graphics.Typeface.SERIF);
            LinearLayout row = box(c, true, 18);
            String key = idea.getString("key");
            button(row, "Done", MINT, INK, v -> press(key, "done"));
            JSONArray alts = idea.optJSONArray("alts");
            if (alts != null && alts.length() > 0) {
                int[] at = {0};
                button(row, "Another", 0xff29594f, PAPER, v -> {
                    JSONObject next = alts.optJSONObject(at[0]++ % alts.length());
                    head.setText(next.optString("title"));
                    body.setText(next.optString("body"));
                });
            }
            button(row, "Not for me", 0xff29594f, PAPER, v -> press(key, "wrong"));
        }
        JSONArray ask = s.checks.optJSONArray("ask"), finished = s.checks.optJSONArray("finished");
        if (ask != null && ask.length() + finished.length() > 0) {
            LinearLayout c = card(page);
            strong(text(c, "Looks finished", 17, INK, 0));
            for (int i = 0; i < ask.length(); i++) {
                JSONObject o = ask.getJSONObject(i);
                text(c, o.getString("title"), 16, INK, 10);
                text(c, o.getString("why") + ".", 13, GRAY, 0);
                LinearLayout row = box(c, true, 8);
                button(row, "Yes, done", PINE, PAPER, v -> press(o.optString("key"), "done"));
                button(row, "Not yet", 0xffe7eee6, PINE, v -> press(o.optString("key"), "wrong"));
            }
            for (int i = 0; i < finished.length(); i++) {
                JSONObject o = finished.getJSONObject(i);
                text(c, o.getString("title"), 16, INK, 10);
                text(c, "Finished by your rule.", 13, GRAY, 0);
                button(box(c, true, 8), "Undo", 0xffe7eee6, PINE, v -> press(o.optString("key"), "undo"));
            }
        }
        LinearLayout list = card(page);
        strong(text(list, "On your list", 17, INK, 0));
        for (JSONObject o : rest) row(list, o);
        if (rest.isEmpty()) text(list, done.isEmpty() ? "Nothing else today." : "Everything else is done.", 15, GRAY, 6);
        for (JSONObject o : done) row(list, o);

        JSONObject offer = t.optJSONObject("offer");
        if (offer != null) {
            LinearLayout c = card(page);
            text(c, offer.getString("why"), 13, 0xff116556, 0);
            strong(text(c, offer.getString("title"), 18, INK, 4));
            text(c, offer.getString("body"), 15, GRAY, 4);
            LinearLayout row = box(c, true, 12);
            button(row, "Add to plan", PINE, PAPER, v -> { press(offer.optString("key"), "accept"); toast("Saved here. Saturday checks that it is still free."); });
            button(row, "Not this time", 0xffe7eee6, PINE, v -> press(offer.optString("key"), "skip"));
        }
        JSONArray outing = t.getJSONArray("outing"), ahead = t.getJSONArray("ahead");
        if (outing.length() > 0 || ahead.length() > 0 || t.optString("context").equals("stale")) {
            LinearLayout c = card(page);
            strong(text(c, "Coming up", 17, INK, 0));
            for (int i = 0; i < ahead.length(); i++) {
                JSONObject d = ahead.getJSONObject(i);
                JSONArray events = d.getJSONArray("events");
                if (events.length() == 0 && d.optString("supper").isEmpty()) continue;
                text(c, i == 0 && !yesterday ? "Today" : d.getString("day"), 13, GRAY, 10);
                for (int k = 0; k < events.length(); k++)
                    text(c, events.getJSONObject(k).getString("when") + "  " + events.getJSONObject(k).getString("title"), 15, INK, 3);
                if (!d.optString("supper").isEmpty()) text(c, "Supper  " + d.getString("supper"), 15, INK, 3);
            }
            if (t.optString("context").equals("stale")) text(c, "The family calendar has not updated lately, so it is left out.", 14, GRAY, 8);
            for (int i = 0; i < outing.length(); i++) {
                JSONObject o = outing.getJSONObject(i);
                text(c, o.getString("name") + ", leave " + o.getString("leave") + " on " + o.getString("day"), 15, INK, 10);
                button(box(c, true, 8), "Directions", 0xffe7eee6, PINE, v -> {
                    try { startActivity(Alerts.map(o.optString("go"))); }
                    catch (ActivityNotFoundException e) { toast("No map app is installed"); }
                });
            }
        }
        JSONObject verse = t.optJSONObject("verse");
        if (verse != null) {
            LinearLayout c = card(page);
            TextView words = text(c, verse.getString("text"), 19, PINE, 0);
            words.setTypeface(android.graphics.Typeface.SERIF);
            text(c, verse.getString("ref"), 13, GRAY, 6);
            text(c, verse.getString("practice"), 15, INK, 8);
        }
        int waiting = s.presses.size() + s.notes.size();
        if (waiting > 0) text(page, waiting + (waiting == 1 ? " change" : " changes") + " saved here, waiting to reach Saturday.", 13, GRAY, 14);
    }

    /** Shown even when the saved day is too old, since the web page may still be in reach. */
    private void full(String saturday, boolean library) {
        LinearLayout c = card(page);
        strong(text(c, "Full pages", 17, INK, 0));
        text(c, "These open in your browser.", 13, GRAY, 2);
        LinearLayout row = box(c, true, 12);
        button(row, "Weekend plan", 0xffe7eee6, PINE, v -> web(saturday + "/"));
        button(row, "Family schedule", 0xffe7eee6, PINE, v -> web(saturday + "/time"));
        if (library) button(box(c, true, 8), "Commonplace", 0xffe7eee6, PINE, v -> web(saturday + "/commonplace"));
    }

    private void row(LinearLayout parent, JSONObject o) throws JSONException {
        CheckBox c = new CheckBox(this);
        boolean done = o.optBoolean("done");
        String at = o.optString("at"), detail = o.optString("detail");
        c.setText((at.isEmpty() ? "" : clock(at) + "  ") + o.getString("title") + (detail.isEmpty() || done ? "" : "\n" + detail));
        c.setTextSize(16);
        c.setTextColor(done ? GRAY : INK);
        c.setMinHeight(dp(48));
        c.setChecked(done);
        if (done) c.setPaintFlags(c.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        c.setOnClickListener(v -> press(o.optString("key"), done ? "undo" : "done"));
        add(parent, c, 4);
    }

    private String clock(String at) {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(at.substring(0, 2)));
        c.set(Calendar.MINUTE, Integer.parseInt(at.substring(3, 5)));
        return android.text.format.DateFormat.getTimeFormat(this).format(c.getTime());
    }
}
