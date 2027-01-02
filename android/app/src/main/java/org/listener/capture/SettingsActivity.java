package org.listener.capture;

import android.Manifest;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;
import org.json.JSONObject;

/** Each permission and each automatic behavior is its own choice, and each one starts off. */
public final class SettingsActivity extends Screen {
    private LinearLayout page;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String drawn = "";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        page = page();
    }
    private final Runnable watch = new Runnable() {
        @Override public void run() {
            try { if (!state().equals(drawn)) draw(); } catch (IllegalStateException e) { /* Shown by draw(). */ }
            handler.postDelayed(this, 1500);
        }
    };
    @Override protected void onResume() {
        super.onResume();
        draw();
        handler.postDelayed(watch, 1500);
    }
    @Override protected void onPause() {
        handler.removeCallbacks(watch);
        super.onPause();
    }

    private String state() {
        DayStore s = DayStore.load(this);
        return s.on + s.status + s.active + s.rules + s.newRules + Alerts.ready(this, s) + Alerts.exact(this) + s.sources;
    }

    private void draw() {
        page.removeAllViews();
        title(page, "Settings");
        DayStore s;
        PlaceStore places;
        try { s = DayStore.load(this); places = PlaceStore.load(this); drawn = state(); }
        catch (IllegalStateException e) {
            text(page, "Saved settings could not be opened on this phone.", 16, INK, 12);
            return;
        }
        LinearLayout link = card(page);
        strong(text(link, "Saturday", 18, INK, 0));
        text(link, places.saturday.isEmpty() ? "Your private planner. Everything here still works without it."
                : s.status.isEmpty() ? "Connected. Waiting for the first sync." : s.status, 14, GRAY, 4);
        button(box(link, true, 12), places.saturday.isEmpty() ? "Connect" : "Change address", 0xffe7eee6, PINE,
                v -> connect(places.saturday));

        LinearLayout note = card(page);
        strong(text(note, "Personal notifications", 18, INK, 0));
        boolean ready = Alerts.ready(this, s);
        toggle(note, "Show them on this phone", s.on, 6, (v, on) -> { if (on) begin(); else { Alerts.turn(this, false); draw(); } });
        text(note, !s.on ? "Off. Saturday keeps using ntfy. Turning this on sends a test first, and ntfy stops only after you confirm it."
                : !ready ? "Android is blocking them, so ntfy is still in use. Allow Reminders and Family schedule below."
                : !s.active ? "Waiting for Saturday to agree. ntfy is still in use until then."
                : "This phone delivers them. If it goes quiet for 20 minutes past a reminder, ntfy steps in once.", 13, GRAY, 2);
        if (s.on) {
            button(box(note, true, 12), "Choose sounds and types", 0xffe7eee6, PINE, v -> open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
            if (!Alerts.exact(this)) {
                text(note, "Reminders may be a few minutes late until Android allows alarms.", 13, GRAY, 12);
                button(box(note, true, 8), "Allow on-time reminders", 0xffe7eee6, PINE, v -> open(new Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName()))));
            }
        }
        toggle(note, "Hide from the lock screen", s.hide, 8, (v, on) -> DayStore.edit(this, x -> x.hide = on));
        text(note, "On: nothing shows until you unlock. Off: Android’s own lock screen setting decides.", 13, GRAY, 2);

        LinearLayout rules = card(page);
        strong(text(rules, "Finish errands for me", 18, INK, 0));
        text(rules, "Off unless you choose it. Being at a place never counts. Anything unclear is only a question, and you can undo for two days.", 13, GRAY, 4);
        rule(rules, s, "errand", "When I clearly say I got it");
        rule(rules, s, "fuel", "When a fuel purchase fits a fuel reminder");
        if (!s.sources.optString("fuel").equals("ok")) text(rules, "No fuel purchase source is connected, so only your answer or your words count.", 13, GRAY, 2);

        LinearLayout more = card(page);
        strong(text(more, "Location and microphone", 18, INK, 0));
        text(more, "These are separate choices. Turning reminders on or off never touches the microphone, and Places has its own location switch.", 14, GRAY, 4);
        LinearLayout row = box(more, true, 12);
        button(row, "Places", 0xffe7eee6, PINE, v -> startActivity(new Intent(this, PlacesActivity.class)));
        button(row, "Listener", 0xffe7eee6, PINE, v -> startActivity(new Intent(this, ListenerActivity.class)));
        text(page, "Version " + BuildConfig.VERSION_NAME, 13, GRAY, 18);
    }

    private void rule(LinearLayout card, DayStore s, String name, String label) {
        boolean on = s.newRules.has(name) ? s.newRules.optBoolean(name) : s.rules.optBoolean(name);
        toggle(card, label, on, 6, (v, want) -> {
            DayStore.edit(this, x -> x.newRules.put(name, want));
            CompanionJob.soon(this);
        });
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (ActivityNotFoundException e) { toast("Open it from Android settings"); }
    }

    private void begin() {
        if (PlaceStore.load(this).saturday.isEmpty()) { toast("Connect Saturday first"); draw(); return; }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        Alerts.test(this);
        toast("Look for a test notification and tap It works");
        draw();
    }
    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) begin();
        else { toast("Allow notifications in Android app settings"); draw(); }
    }

    private void connect(String current) {
        LinearLayout form = box(null, false, 0);
        form.setPadding(dp(22), 0, dp(22), dp(10));
        text(form, "Your private Saturday address. The phone must be on the same private network.", 14, GRAY, 10);
        EditText url = field(form, "https://", InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(current);
        new AlertDialog.Builder(this).setTitle("Connect Saturday").setView(form).setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, n) -> {
                    String typed = url.getText().toString().trim(), address;
                    try { address = typed.isEmpty() ? "" : Protocol.origin(typed); }
                    catch (IllegalArgumentException e) { toast("Use an https:// address"); return; }
                    if (address.equals(current)) { CompanionJob.soon(this); return; }
                    DayStore s = DayStore.load(this);
                    if (current.isEmpty() || s.notes.isEmpty() && s.presses.isEmpty()) { save(address, current); return; }
                    new AlertDialog.Builder(this).setTitle("Leave unsent changes behind?")
                            .setMessage("Notes and changes that have not reached the current Saturday will be deleted from this phone.")
                            .setNegativeButton("Keep", null).setPositiveButton("Delete", (x, y) -> save(address, current)).show();
                }).show();
    }

    private void save(String address, String old) {
        PlaceStore.edit(this, s -> { s.saturday = address; s.status = ""; });
        // Notes written before the first connection are still wanted. Another server's data is not.
        if (!old.isEmpty()) DayStore.edit(this, DayStore::forget);
        Alerts.arm(this);
        CompanionJob.hourly(this);
        CompanionJob.soon(this);
        draw();
    }
}
