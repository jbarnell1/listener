package org.listener.capture;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import com.google.android.gms.location.*;
import java.util.*;

/** Watches the edges of saved places and shows what was waiting there. Android reports the
 *  arrival; this app never polls or keeps a location. Independent of the microphone. */
public final class Arrival extends BroadcastReceiver {
    private static final String EDGE = "org.listener.capture.EDGE",
            GOT = "org.listener.capture.GOT", LATER = "org.listener.capture.LATER";
    static final float RADIUS = 150;
    static final int LINGER = 3 * 60_000;

    static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static PendingIntent edge(Context c) {
        // Play services fills in the event, so this one has to be mutable. It names its receiver.
        return PendingIntent.getBroadcast(c, 0, new Intent(c, Arrival.class).setAction(EDGE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
    }

    /** Replaces the whole set. Android forgets it on reboot and update, so call this again then. */
    @SuppressLint("MissingPermission") // permitted() checks both.
    static void watch(Context context) {
        Context c = context.getApplicationContext();
        PlaceStore store = PlaceStore.load(c);
        GeofencingClient client = LocationServices.getGeofencingClient(c);
        client.removeGeofences(edge(c)).addOnCompleteListener(x -> {
            if (!store.on || store.places.isEmpty() || !permitted(c)) return;
            List<Geofence> fences = new ArrayList<>();
            for (PlaceStore.Place p : store.places)
                fences.add(new Geofence.Builder().setRequestId(p.id).setCircularRegion(p.lat, p.lon, RADIUS)
                        .setExpirationDuration(Geofence.NEVER_EXPIRE).setLoiteringDelay(LINGER)
                        .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER
                                | Geofence.GEOFENCE_TRANSITION_DWELL | Geofence.GEOFENCE_TRANSITION_EXIT).build());
            client.addGeofences(new GeofencingRequest.Builder().setInitialTrigger(0).addGeofences(fences).build(),
                    edge(c)).addOnFailureListener(e -> note(c, "Turn on Location to get reminders on arrival"))
                    .addOnSuccessListener(ok -> note(c, ""));
        });
    }

    /** Android drops the watch when Location is switched off. Try again until it holds. */
    static void recover(Context c) {
        if (!c.getSharedPreferences("places", Context.MODE_PRIVATE).getString("problem", "").isEmpty()) watch(c);
    }

    private static void note(Context c, String problem) {
        c.getSharedPreferences("places", Context.MODE_PRIVATE).edit().putString("problem", problem).apply();
    }

    @Override public void onReceive(Context c, Intent intent) {
        try { handle(c, intent); }
        catch (IllegalStateException e) { note(c, "Saved places could not be opened"); }
    }

    private void handle(Context c, Intent intent) {
        String action = intent.getAction();
        if (EDGE.equals(action)) {
            GeofencingEvent event = GeofencingEvent.fromIntent(intent);
            if (event == null) return;
            if (event.hasError()) { note(c, "Turn on Location to get reminders on arrival"); return; }
            // Pulling in: fetch anything said on the way, ready for the stay that may follow.
            if (event.getGeofenceTransition() == Geofence.GEOFENCE_TRANSITION_ENTER) CompanionJob.soon(c);
            if (event.getTriggeringGeofences() == null) return;
            for (Geofence f : event.getTriggeringGeofences()) {
                if (event.getGeofenceTransition() == Geofence.GEOFENCE_TRANSITION_DWELL) arrived(c, f.getRequestId());
                if (event.getGeofenceTransition() == Geofence.GEOFENCE_TRANSITION_EXIT) left(c, f.getRequestId());
            }
            return;
        }
        String place = intent.getStringExtra("place");
        String[] keys = intent.getStringArrayExtra("keys");
        if (place == null || keys == null) return;
        if (GOT.equals(action)) {
            PlaceStore.edit(c, s -> { for (String key : keys) s.reminders.finish(key); });
            CompanionJob.soon(c);
        }
        if (GOT.equals(action) || LATER.equals(action)) dismiss(c, place);
    }

    /** Stopped somewhere long enough to count. */
    static void arrived(Context c, String id) {
        PlaceStore store = PlaceStore.load(c);
        PlaceStore.Place place = store.place(id);
        long now = System.currentTimeMillis();
        if (!store.on || place == null) return;
        DayStore day = DayStore.edit(c, d -> d.inside.put(id, now));
        List<Reminders.Item> here = Reminders.due(store.reminders.at(place.names()), store.shown, now);
        // At a pump the useful question comes afterwards.
        if (place.role.equals("fuel")) here.removeIf(i -> Cards.fuel(i.text));
        Cards.Card list = place.role.equals("shop") ? card(day, "arrive:shop", now, true) : null;
        if (!Reminders.arrived(now, place.last)) return;
        if (!here.isEmpty()) {
            boolean shopping = list != null && list.actions.isEmpty();
            PlaceStore.edit(c, s -> {
                if (s.place(id) != null) s.place(id).last = now;
                for (Reminders.Item i : here) s.shown.put(i.key, now);
            });
            if (shopping) DayStore.edit(c, d -> d.shown.put(list.key, now));
            show(c, place, here, shopping ? list.body : "", day.hide);
        } else if (!place.role.isEmpty()) prompt(c, place, "arrive:" + place.role, now);
        // An empty visit uses nothing up: a reminder that syncs in later still gets its chance.
    }

    /** Leaving counts only after a real stop, so passing the office is not leaving work. */
    static void left(Context c, String id) {
        PlaceStore store = PlaceStore.load(c);
        PlaceStore.Place place = store.place(id);
        long now = System.currentTimeMillis();
        Long since = DayStore.load(c).inside.get(id);
        if (since == null) return;
        DayStore.edit(c, d -> d.inside.remove(id));
        if (!store.on || place == null || now - since > 2 * Cards.DAY) return;
        if (place.role.equals("fuel")) {
            List<Reminders.Item> fuel = new ArrayList<>();
            for (Reminders.Item i : store.reminders.list()) if (Cards.fuel(i.text)) fuel.add(i);
            if (!fuel.isEmpty()) ask(c, place, fuel);
        } else if (place.role.equals("visit")) {
            if (!Reminders.arrived(now, place.last) || !Cards.room(DayStore.load(c).prompts, now, hour())) return;
            PlaceStore.edit(c, s -> { if (s.place(id) != null) s.place(id).last = now; });
            DayStore.edit(c, d -> d.prompts.add(now));
            NotificationManager notices = c.getSystemService(NotificationManager.class);
            Alerts.channels(c);
            notices.notify(id, 20, Alerts.builder(c, "places", DayStore.load(c).hide, "After your visit")
                    .setContentTitle("Anything to remember from the visit?").setContentText("Save a note while it is fresh.")
                    .setGroup(id).setAutoCancel(true).setTimeoutAfter(3 * 3600_000L)
                    .setContentIntent(Alerts.open(c, RememberActivity.class, 12)).build());
        } else if (!place.role.isEmpty()) prompt(c, place, "leave:" + place.role, now);
    }

    private static int hour() { return Calendar.getInstance().get(Calendar.HOUR_OF_DAY); }

    private static Cards.Card card(DayStore day, String when, long now, boolean room) {
        return day.on ? Cards.pick(day.cards, when, day.shown, now, room) : null;
    }

    /** At most one of Saturday's suggestions for a visit. Nothing is reported back about it. */
    private static void prompt(Context c, PlaceStore.Place place, String when, long now) {
        DayStore day = DayStore.load(c);
        Cards.Card pick = card(day, when, now, Cards.room(day.prompts, now, hour()));
        // Leaving with something urgent to do is worth saying even soon after another prompt.
        if (pick == null || !pick.urgent && !Reminders.arrived(now, place.last)) return;
        PlaceStore.edit(c, s -> { if (s.place(place.id) != null) s.place(place.id).last = now; });
        day = DayStore.edit(c, d -> { d.shown.put(pick.key, now); if (!pick.urgent) d.prompts.add(now); });
        Alerts.show(c, day, pick, false);
    }

    /** A stop at a pump is not proof. Only the answer finishes the reminder. */
    private static void ask(Context c, PlaceStore.Place place, List<Reminders.Item> fuel) {
        String[] keys = new String[fuel.size()];
        for (int i = 0; i < keys.length; i++) keys[i] = fuel.get(i).key;
        Alerts.channels(c);
        c.getSystemService(NotificationManager.class).notify(place.id, 20,
                Alerts.builder(c, "places", DayStore.load(c).hide, "A question about this stop")
                        .setContentTitle("Did you fill up?").setContentText(fuel.get(0).text)
                        .setGroup(place.id).setTimeoutAfter(6 * 3600_000L)
                        .setContentIntent(Alerts.open(c, PlacesActivity.class, 4))
                        .addAction(button(c, "Yes", GOT, place.id, keys))
                        .addAction(button(c, "Not yet", LATER, place.id, keys)).build());
    }

    static void dismiss(Context c, String place) {
        c.getSystemService(NotificationManager.class).cancel(place, 20);
    }

    /** A spoken place this phone does not know could never remind anyone. Say so once, silently. */
    static void strays(Context c, PlaceStore store) {
        List<String> fresh = new ArrayList<>();
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Reminders.Item i : store.reminders.list()) if (!store.known(i.place) && !store.shown.containsKey(i.key)) {
            fresh.add(i.key);
            names.add(i.place);
        }
        if (fresh.isEmpty() || !store.on) return;
        PlaceStore.edit(c, s -> { for (String key : fresh) s.shown.put(key, 1L); });
        NotificationManager notices = c.getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel("strays", "Places to match",
                NotificationManager.IMPORTANCE_LOW));
        notices.notify(21, new Notification.Builder(c, "strays").setSmallIcon(R.drawable.wave)
                .setContentTitle("Where is " + String.join(", ", names) + "?")
                .setContentText("Choose a saved place so the reminder can find you.")
                .setGroup("strays").setAutoCancel(true).setVisibility(Notification.VISIBILITY_SECRET)
                .setContentIntent(PendingIntent.getActivity(c, 5, new Intent(c, PlacesActivity.class),
                        PendingIntent.FLAG_IMMUTABLE)).build());
    }

    private static Notification.Action button(Context c, String label, String action, String place, String[] keys) {
        Intent i = new Intent(c, Arrival.class).setAction(action).putExtra("place", place).putExtra("keys", keys)
                .setData(android.net.Uri.fromParts("place", place, null));
        return new Notification.Action.Builder(null, label, PendingIntent.getBroadcast(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)).build();
    }

    /** One notification for the whole visit, however long the list is. */
    private static void show(Context c, PlaceStore.Place place, List<Reminders.Item> items, String shopping, boolean hide) {
        String[] keys = new String[items.size()];
        StringBuilder lines = new StringBuilder(), line = new StringBuilder();
        for (int i = 0; i < keys.length; i++) {
            keys[i] = items.get(i).key;
            lines.append(i == 0 ? "" : "\n").append(items.get(i).text);
            line.append(i == 0 ? "" : ", ").append(items.get(i).text);
        }
        if (!shopping.isEmpty()) {
            lines.append("\n\nShopping list\n").append(shopping);
            line.append(" and the shopping list");
        }
        Alerts.channels(c);
        c.getSystemService(NotificationManager.class).notify(place.id, 20, Alerts.builder(c, "places", hide,
                        keys.length == 1 ? "A reminder for this stop" : keys.length + " reminders for this stop")
                .setContentTitle("While you’re at " + place.name).setContentText(line)
                .setStyle(new Notification.BigTextStyle().bigText(lines))
                // On its own, or Android folds it under the microphone notice and hides the buttons.
                .setGroup(place.id).setContentIntent(Alerts.open(c, PlacesActivity.class, 4))
                .addAction(button(c, keys.length == 1 ? "Got it" : "Got them all", GOT, place.id, keys))
                .addAction(button(c, "Next time", LATER, place.id, keys)).build());
    }
}
