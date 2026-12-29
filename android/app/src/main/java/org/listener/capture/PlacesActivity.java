package org.listener.capture;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.location.*;
import android.os.*;
import android.text.InputType;
import android.widget.*;
import com.google.android.gms.location.*;
import java.util.*;

/** Saved places and what to remember at each one. */
public final class PlacesActivity extends Screen {
    private LinearLayout page;
    private Runnable afterLocation;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        page = page();
    }

    @Override protected void onResume() {
        super.onResume();
        try {
            CompanionJob.hourly(this);
            CompanionJob.soon(this);
            Arrival.recover(this);
            draw();
        } catch (IllegalStateException e) {
            toast("Saved places could not be opened on this phone");
            finish();
        }
    }

    private void draw() {
        PlaceStore store = PlaceStore.load(this);
        page.removeAllViews();
        TextView title = text(page, "Places", 30, PINE, 0);
        title.setTypeface(android.graphics.Typeface.SERIF);
        text(page, "Remember something when you get there. Works whether or not Listener is recording.",
                15, GRAY, 4);

        Switch on = new Switch(this);
        on.setText("Remind me when I arrive");
        on.setTextSize(17);
        on.setTextColor(INK);
        on.setMinHeight(dp(48));
        on.setChecked(store.on && Arrival.permitted(this));
        on.setOnCheckedChangeListener((v, want) -> { if (want) turnOn(); else set(false); });
        add(page, on, 14);
        String problem = getSharedPreferences("places", 0).getString("problem", "");
        text(page, store.on && !problem.isEmpty() ? problem + "."
                : "After about three minutes at a saved place. Driving past does not count. "
                + "Your location stays on this phone and is not recorded.", 13, GRAY, 0);

        LinearLayout actions = box(page, true, 16);
        button(actions, "Add reminder", PINE, PAPER, v -> addReminder(null));
        button(actions, "Save a place", 0xffe7eee6, PINE, v -> addPlace());

        for (PlaceStore.Place p : store.places) {
            LinearLayout card = card();
            strong(text(card, p.name, 18, INK, 0));
            if (!p.also.isEmpty()) text(card, "Also: " + String.join(", ", p.also), 13, GRAY, 2);
            rows(card, store.reminders.at(p.names()));
            LinearLayout foot = box(card, true, 10);
            button(foot, "Add here", 0xffe7eee6, PINE, v -> addReminder(p.name));
            button(foot, "Remove place", 0xffffffff, GRAY, v -> removePlace(p));
        }
        LinkedHashMap<String, List<Reminders.Item>> loose = new LinkedHashMap<>();
        for (Reminders.Item i : store.reminders.list()) {
            if (!store.known(i.place)) loose.computeIfAbsent(Reminders.plain(i.place), k -> new ArrayList<>()).add(i);
        }
        for (List<Reminders.Item> items : loose.values()) {
            LinearLayout card = card();
            strong(text(card, items.get(0).place, 18, INK, 0));
            text(card, "This phone doesn’t know where that is yet.", 13, GRAY, 4);
            rows(card, items);
            if (!store.places.isEmpty()) button(box(card, true, 10), "Choose places", 0xffe7eee6, PINE,
                    v -> match(items.get(0).place));
        }
        LinearLayout link = card();
        strong(text(link, "Saturday", 17, INK, 0));
        text(link, store.saturday.isEmpty() ? "Optional. Share reminders with your private planner. "
                + "Only the place name and the reminder are sent."
                : store.status.isEmpty() ? "Connected. Waiting for the first sync." : store.status, 14, GRAY, 6);
        button(box(link, true, 12), store.saturday.isEmpty() ? "Connect" : "Change address",
                0xffe7eee6, PINE, v -> connect(store.saturday));
    }

    private LinearLayout card() {
        LinearLayout card = box(page, false, 16);
        card.setPadding(dp(18), dp(16), dp(18), dp(14));
        card.setBackground(shape(0xffffffff, 22));
        return card;
    }

    private void rows(LinearLayout card, List<Reminders.Item> items) {
        for (Reminders.Item i : items) {
            CheckBox c = new CheckBox(this);
            c.setText(i.text);
            c.setTextSize(16);
            c.setTextColor(INK);
            c.setMinHeight(dp(48));
            c.setOnClickListener(v -> {
                PlaceStore.edit(this, s -> s.reminders.finish(i.key));
                // A visit's notice may list this one. The rest are on this screen.
                for (PlaceStore.Place p : PlaceStore.load(this).places)
                    if (Reminders.calls(i.place, p.names())) Arrival.dismiss(this, p.id);
                CompanionJob.soon(this);
                draw();
            });
            add(card, c, 4);
        }
    }

    private void set(boolean on) {
        PlaceStore.edit(this, s -> s.on = on);
        Arrival.watch(this);
        draw();
    }

    // --- permissions: precise location first, then, separately, all the time --------------------

    private boolean precise() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void withLocation(Runnable next) {
        if (precise()) { next.run(); return; }
        afterLocation = next;
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, 1);
    }

    private void turnOn() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3);
            return;
        }
        withLocation(() -> {
            if (Arrival.permitted(this)) { set(true); return; }
            new AlertDialog.Builder(this).setTitle("Notice arrivals in the background?")
                    .setMessage("Android checks whether you are near a place you saved, including when this app "
                            + "is closed. No location history is kept, and coordinates are not sent to Saturday "
                            + "or Listener.\n\nOn the next screen choose “Allow all the time”.")
                    .setNegativeButton("Not now", (d, n) -> draw()).setOnCancelListener(d -> draw())
                    .setPositiveButton("Continue", (d, n) -> requestPermissions(
                            new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 2)).show();
        });
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] grants) {
        super.onRequestPermissionsResult(code, names, grants);
        if (code == 3 && grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) { turnOn(); return; }
        if (code == 1 && precise() && afterLocation != null) {
            Runnable next = afterLocation;
            afterLocation = null;
            next.run();
            return;
        }
        if (code == 2 && Arrival.permitted(this)) { set(true); return; }
        toast(code == 3 ? "Allow notifications in Android app settings"
                : code == 2 ? "Choose “Allow all the time” in Android app settings"
                : "Saving a place needs precise location");
        draw();
    }

    // --- places ---------------------------------------------------------------------------------

    private LinearLayout form() {
        LinearLayout form = box(null, false, 0);
        form.setPadding(dp(22), 0, dp(22), dp(10));
        return form;
    }

    private void addPlace() {
        if (PlaceStore.load(this).places.size() >= 50) { toast("Keep up to 50 places"); return; }
        LinearLayout form = form();
        EditText name = field(form, "Name, such as Corner market", InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        EditText address = field(form, "Address (blank if you’re there now)",
                InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS);
        text(form, "Looking up an address sends it to your phone’s map service.", 13, GRAY, 6);
        new AlertDialog.Builder(this).setTitle("Save a place").setView(form).setNegativeButton("Cancel", null)
                .setPositiveButton("Next", (d, n) -> {
                    String label = Reminders.tidy(name.getText().toString());
                    String where = Reminders.tidy(address.getText().toString());
                    if (label.isEmpty() || label.length() > 60) { toast("Use a name up to 60 characters"); return; }
                    for (PlaceStore.Place p : PlaceStore.load(this).places)
                        if (Reminders.same(p.name, label)) { toast("That name is already saved"); return; }
                    if (where.isEmpty()) withLocation(() -> here(label)); else lookUp(label, where);
                }).show();
    }

    @SuppressLint("MissingPermission") // Reached through withLocation().
    private void here(String name) {
        toast("Finding where you are…");
        LocationServices.getFusedLocationProviderClient(this).getCurrentLocation(
                new CurrentLocationRequest.Builder().setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                        .setMaxUpdateAgeMillis(30_000).setDurationMillis(20_000).build(), null)
                .addOnCompleteListener(t -> {
                    Location at = t.isSuccessful() ? t.getResult() : null;
                    if (at == null || at.getAccuracy() > Arrival.RADIUS) toast("Couldn’t get a precise location. Try outside.");
                    else save(name, at.getLatitude(), at.getLongitude());
                });
    }

    @SuppressWarnings("deprecation") // The listener version needs Android 13.
    private void lookUp(String name, String where) {
        new Thread(() -> {
            List<Address> found = null;
            try { found = new Geocoder(this).getFromLocationName(where, 1); } catch (Exception ignored) { /* below */ }
            Address match = found == null || found.isEmpty() ? null : found.get(0);
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (match == null) { toast("Couldn’t find that address"); return; }
                String line = match.getMaxAddressLineIndex() >= 0 ? match.getAddressLine(0) : where;
                new AlertDialog.Builder(this).setTitle("Is this " + name + "?").setMessage(line)
                        .setNegativeButton("No", null).setPositiveButton("Save",
                                (d, n) -> save(name, match.getLatitude(), match.getLongitude())).show();
            });
        }).start();
    }

    private void save(String name, double lat, double lon) {
        PlaceStore.edit(this, s -> s.places.add(new PlaceStore.Place(UUID.randomUUID().toString(), name, lat, lon, 0)));
        Arrival.watch(this);
        if (!isDestroyed()) draw();
        toast("Saved " + name);
    }

    /** "The store" can be several places. Whichever comes first reminds you. */
    private void match(String spoken) {
        List<PlaceStore.Place> places = PlaceStore.load(this).places;
        String[] names = new String[places.size()];
        boolean[] picked = new boolean[places.size()];
        for (int i = 0; i < names.length; i++) names[i] = places.get(i).name;
        new AlertDialog.Builder(this).setTitle("Where is “" + spoken + "”?")
                .setMultiChoiceItems(names, picked, (d, i, on) -> picked[i] = on)
                .setNegativeButton("Cancel", null).setPositiveButton("Save", (d, n) -> {
                    PlaceStore.edit(this, s -> {
                        for (int i = 0; i < picked.length; i++) {
                            PlaceStore.Place p = s.place(places.get(i).id);
                            if (picked[i] && p != null) p.also.add(Reminders.plain(spoken));
                        }
                    });
                    getSystemService(android.app.NotificationManager.class).cancel(21);
                    draw();
                }).show();
    }

    private void removePlace(PlaceStore.Place p) {
        new AlertDialog.Builder(this).setTitle("Remove " + p.name + "?")
                .setMessage("Its location is deleted from this phone. Reminders for it stay in the list.")
                .setNegativeButton("Keep", null).setPositiveButton("Remove", (d, n) -> {
                    PlaceStore.edit(this, s -> s.places.removeIf(x -> x.id.equals(p.id)));
                    Arrival.watch(this);
                    draw();
                }).show();
    }

    // --- reminders and Saturday -------------------------------------------------------------------

    private void addReminder(String at) {
        List<String> names = new ArrayList<>();
        for (PlaceStore.Place p : PlaceStore.load(this).places) names.add(p.name);
        if (names.isEmpty()) { toast("Save a place first"); addPlace(); return; }
        LinearLayout form = form();
        EditText what = field(form, "What to remember", InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        Spinner place = new Spinner(this);
        place.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        if (at != null) place.setSelection(names.indexOf(at));
        add(form, place, 12);
        new AlertDialog.Builder(this).setTitle("Add a reminder").setView(form).setNegativeButton("Cancel", null)
                .setPositiveButton("Add", (d, n) -> {
                    String note = Reminders.tidy(what.getText().toString());
                    if (note.isEmpty() || note.length() > 200) { toast("Use up to 200 characters"); return; }
                    PlaceStore.edit(this, s -> s.reminders.add(UUID.randomUUID().toString().replace("-", ""),
                            (String) place.getSelectedItem(), note));
                    CompanionJob.soon(this);
                    draw();
                }).show();
    }

    private void connect(String current) {
        LinearLayout form = form();
        text(form, "Your private Saturday address. The phone must be on the same private network.", 14, GRAY, 10);
        EditText url = field(form, "https://", InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(current);
        new AlertDialog.Builder(this).setTitle("Connect Saturday").setView(form).setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, n) -> {
                    String typed = url.getText().toString().trim(), address;
                    try { address = typed.isEmpty() ? "" : Protocol.origin(typed); }
                    catch (IllegalArgumentException e) { toast("Use an https:// address"); return; }
                    PlaceStore.edit(this, s -> { s.saturday = address; s.status = ""; });
                    CompanionJob.hourly(this);
                    CompanionJob.soon(this);
                    draw();
                }).show();
    }
}
