package org.listener.capture;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import org.json.JSONObject;

public final class ListenerActivity extends Screen {
    private TextView mode, heading, desc, clock, change, count, last, queue, info, badge, filtered;
    private Button primary, secondary, sync, setup, dashboard;
    private Vault vault;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String pending;
    private boolean showingPaused;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        vault = new Vault(this);
        prefs = getSharedPreferences("session", MODE_PRIVATE);
        LinearLayout page = page();
        LinearLayout bar = box(page, true, 0);
        TextView logo = text(bar, "Listener", 25, PINE, 0);
        logo.setTypeface(Typeface.SERIF, Typeface.BOLD);
        badge = text(bar, "", 13, GRAY, 0);
        badge.setGravity(Gravity.END);

        LinearLayout card = box(page, false, 24);
        card.setPadding(dp(24), dp(22), dp(24), dp(22));
        card.setBackground(shape(PINE, 30));
        LinearLayout top = box(card, true, 0);
        mode = text(top, "", 12, MINT, 0);
        mode.setLetterSpacing(.12f);
        ImageView wave = new ImageView(this);
        wave.setImageResource(R.drawable.wave);
        wave.setColorFilter(MINT);
        wave.setScaleType(ImageView.ScaleType.FIT_END);
        add(top, wave, 0);
        heading = text(card, "", 34, PAPER, 22);
        heading.setTypeface(Typeface.SERIF);
        desc = text(card, "", 15, CLOUD, 8);
        LinearLayout buttons = box(card, true, 24);
        primary = button(buttons, "", MINT, INK, v -> {
            if (CaptureService.active) send(showingPaused ? "resume" : "pause");
            else if (vault.paired()) requestStart("start");
            else configure();
        });
        secondary = button(buttons, "", 0xff29594f, PAPER, v -> {
            if (!CaptureService.active) requestStart("trial");
            else if (CaptureService.trial || showingPaused) send("stop");
            else if (CaptureService.paused) return;
            else {
                send("mark");
                toast("Marked this clip and the next 15 seconds");
            }
        });

        last = text(page, "", 17, INK, 24);
        strong(last);
        LinearLayout stats = box(page, true, 12);
        stats.setBackground(shape(Color.WHITE, 20));
        stats.setPadding(dp(16), dp(16), dp(12), dp(16));
        clock = stat(stats, "Duration");
        change = stat(stats, "Phone battery");
        count = stat(stats, "Clips");
        filtered = text(page, "", 14, PINE, 10);
        strong(filtered);
        info = text(page, "", 13, GRAY, 8);

        Switch keep = new Switch(this);
        keep.setText("Keep listening");
        keep.setTextSize(17);
        keep.setTextColor(INK);
        keep.setMinHeight(dp(48));
        keep.setChecked(prefs.getBoolean("keep", false));
        keep.setOnCheckedChangeListener((v, on) -> {
            prefs.edit().putBoolean("keep", on)
                    .putBoolean("wanted", on && CaptureService.active && !CaptureService.trial).apply();
            if (CaptureService.active) send("refresh");
            else if (!on) Resume.clear(this);
        });
        add(page, keep, 18);
        text(page, "Waits out a low battery and picks up again once charged, with no 12-hour limit. "
                + "After a phone restart, Android needs one tap on a notification first. "
                + "Pause and Stop still stay off until you say otherwise.", 13, GRAY, 0);

        LinearLayout connection = box(page, false, 20);
        connection.setPadding(dp(18), dp(18), dp(18), dp(18));
        connection.setBackground(shape(0xffe7eee6, 22));
        strong(text(connection, "Homelab", 17, INK, 0));
        queue = text(connection, "", 14, GRAY, 6);
        LinearLayout actions = box(connection, true, 16);
        setup = button(actions, "Connection", Color.WHITE, PINE, v -> configure());
        sync = button(actions, "Sync now", PINE, PAPER, v -> {
            SyncJob.schedule(this, true);
            toast("Sync requested on unmetered Wi-Fi");
        });
        dashboard = button(box(connection, true, 8), "Recordings and transcripts", Color.WHITE, PINE, v -> {
            try { web(Protocol.origin(vault.connection().getString("url")) + "/"); }
            catch (Exception e) { toast("Could not open saved connection"); }
        });
        text(page, "Only record with everyone’s permission. Pause before private conversations. "
                + "TV voices and some noise can still trigger capture.", 13, GRAY, 18);
    }

    private final Runnable update = new Runnable() {
        @Override public void run() {
            boolean live = CaptureService.active, paired = vault.paired();
            boolean test = live ? CaptureService.trial : prefs.getBoolean("trial", false);
            long secs = (live ? SystemClock.elapsedRealtime() - CaptureService.start :
                    prefs.getLong("elapsed", 0)) / 1000;
            int percent = CaptureService.battery(ListenerActivity.this);
            dashboard.setVisibility(paired ? View.VISIBLE : View.GONE);
            badge.setText("Battery  " + percent + "%");
            String reason = CaptureService.state != null ? CaptureService.state : prefs.getString("state", "");
            String waiting = live ? CaptureService.waiting : null;
            boolean paused = live && CaptureService.paused;
            showingPaused = paused;
            mode.setText(paused ? "MIC OFF" : waiting != null ? "AUTO-RESUME" : live ? "MIC ON" : "MIC OFF");
            heading.setText(paused ? "Paused" : waiting != null ? waiting : live ? (test ? "Battery trial" :
                    CaptureService.capturing ? "Capturing speech" : "Listening") :
                    ("Paused".equals(reason) ? "Paused" : paired ? "Ready to listen" : "Start here"));
            desc.setText(paused ? "The microphone is off. Resume here or from the notification. Session limits still apply."
                    : waiting != null ? "Skipping audio. Listener will resume automatically. Tap Pause to keep it off."
                    : live ? test ? "Trial audio is discarded. This trial ends after an hour."
                    : "Speech detection runs here. Clips sync over Wi-Fi. Media playback pauses capture."
                    : paired ? "Start a new session or run a one-hour trial without saving new audio."
                    : "Connect your server or try the microphone for an hour without saving audio.");
            primary.setText(paused ? "Resume" : live ? "Pause" : paired ? "Start" : "Connect");
            secondary.setVisibility(waiting != null && !test ? View.GONE : View.VISIBLE);
            secondary.setText(paused ? "Stop" : live ? test ? "End trial" : "Remember" : "Battery trial");
            last.setText(live ? "This session" : reason.isEmpty() ? "Session summary" : reason);
            clock.setText(String.format(Locale.ROOT, "%d:%02d:%02d", secs/3600, secs/60%60, secs%60));
            int begin = live ? CaptureService.initial : prefs.getInt("initial", -1);
            int end = live ? percent : prefs.getInt("end", 0);
            change.setText(begin < 0 ? "–" : begin + "→" + end + "%");
            count.setText(String.valueOf(live ? CaptureService.clips : prefs.getInt("clips", 0)));
            int scanned = live ? CaptureService.analyzed : prefs.getInt("analyzed", 0);
            int kept = live ? CaptureService.selected : prefs.getInt("selected", 0);
            filtered.setText(scanned == 0 ? "On-device speech detection" : String.format(Locale.ROOT,
                    "%.1f s %s  ·  %.0f%% filtered out", kept / 10.0,
                    test ? "would be kept" : "selected", 100.0 * (scanned - kept) / scanned));
            info.setText((test ? "Trial clips are discarded. " : "") + "Battery includes all phone use. " +
                    (Resume.keep(ListenerActivity.this) && !(live && test)
                            ? "Listening waits at 20% and resumes at 25%, or sooner on a charger."
                            : "Recording stops at 20% or after " + (live && test ? "1 hour." : "12 hours.")));
            int n = vault.files().length;
            queue.setText(!paired ? "No server connected. You can run a trial offline." :
                    n == 0 ? prefs.getString("sync", "Connection saved") + " · Queue empty" :
                    n + " waiting · " + prefs.getString("sync", "Unmetered Wi-Fi only"));
            sync.setEnabled(n > 0);
            sync.setAlpha(n > 0 ? 1 : .45f);
            setup.setEnabled(!live);
            setup.setAlpha(live ? .45f : 1);
            handler.postDelayed(this, 1000);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(update);
        update.run();
        SyncJob.schedule(this, false);
        Resume.whenVisible(this);
    }
    @Override protected void onPause() {
        handler.removeCallbacks(update);
        super.onPause();
    }

    private void send(String action) {
        startService(new Intent(this, CaptureService.class).setAction(action));
    }
    private void requestStart(String action) {
        if (CaptureService.battery(this) <= Limits.STOP_AT && !("start".equals(action) && Resume.keep(this))) { toast("Charge above 20% to begin"); return; }
        pending = action;
        if (!prefs.getBoolean("consent", false)) {
            new AlertDialog.Builder(this).setTitle("Before turning on the mic")
                    .setMessage("Get permission from everyone present. A battery trial discards new audio. "
                            + "Listening resumes after media or mic interruptions. A regular session sends speech clips to your server, where configured integrations may share extracted information.")
                    .setPositiveButton("I understand", (d, n) -> {
                        prefs.edit().putBoolean("consent", true).apply();
                        permissions();
                    }).setNegativeButton("Cancel", null).show();
        } else permissions();
    }
    private void permissions() {
        String[] wanted = Build.VERSION.SDK_INT >= 33 ?
                new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.RECORD_AUDIO};
        for (String p : wanted) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(wanted, 1);
            return;
        }
        if (pending != null) {
            startForegroundService(new Intent(this, CaptureService.class).setAction(pending));
            pending = null;
        }
    }
    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        for (int g : grants) if (g != PackageManager.PERMISSION_GRANTED) {
            toast("Allow microphone and notifications in Android app settings");
            return;
        }
        if (grants.length > 0) permissions();
    }

    private void confirmDiscard() {
        new AlertDialog.Builder(this).setTitle("Delete unsent clips?")
                .setMessage("This permanently deletes the clips waiting on this phone. Uploads already in progress may finish. Server copies are unaffected.")
                .setNegativeButton("Keep", null).setPositiveButton("Delete", (d, n) -> {
                    if (CaptureService.active) return;
                    SyncJob.cancel(this);
                    for (java.io.File file : vault.files()) {
                        if (!file.delete() && file.exists()) { toast("Could not delete every clip"); return; }
                    }
                    prefs.edit().remove("sync").apply();
                    toast("Queue cleared");
                }).show();
    }

    private void configure() {
        LinearLayout form = box(null, false, 0);
        form.setPadding(dp(22), 0, dp(22), dp(10));
        text(form, "In the Listener dashboard, open Settings → Device keys. Issue a new key just for this phone.", 14, GRAY, 10);
        EditText url = field(form, "HTTPS dashboard URL", InputType.TYPE_TEXT_VARIATION_URI);
        EditText device = field(form, "Device ID", InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        EditText key = field(form, "64-character device key", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (vault.paired()) try {
            JSONObject cfg = vault.connection();
            url.setText(cfg.getString("url"));
            device.setText(cfg.getString("device"));
        } catch (Exception e) { toast("Could not open saved connection"); }
        else device.setText("phone-01");
        TextView error = text(form, "", 13, 0xff952e17, 6);
        ScrollView scroller = new ScrollView(this);
        scroller.addView(form);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Connect Listener").setView(scroller)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null).create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (vault.files().length > 0) dialog.setButton(DialogInterface.BUTTON_NEUTRAL, "Clear queue",
                (d, which) -> confirmDiscard());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                vault.pair(url.getText().toString(), device.getText().toString().trim(), key.getText().toString().trim());
                key.getText().clear();
                prefs.edit().remove("sync").apply();
                dialog.dismiss();
                SyncJob.schedule(this, true);
                toast("Saved. The first upload will check your connection.");
            } catch (IllegalStateException e) {
                error.setText("Sync pending clips before changing the destination.");
            } catch (Exception e) {
                error.setText("Check the HTTPS address, device ID and 64-character key.");
            }
        });
    }
}
