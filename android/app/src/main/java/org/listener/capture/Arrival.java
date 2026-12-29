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
    private static final String CHANNEL = "places", EDGE = "org.listener.capture.EDGE",
            GOT = "org.listener.capture.GOT", LATER = "org.listener.capture.LATER";
    static final float RADIUS = 150;
    static final int LINGER = 3 * 60_000, MOST = 5;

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
                        .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_DWELL).build());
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
            if (event.getGeofenceTransition() != Geofence.GEOFENCE_TRANSITION_DWELL
                    || event.getTriggeringGeofences() == null) return;
            for (Geofence f : event.getTriggeringGeofences()) arrived(c, f.getRequestId());
            return;
        }
        String key = intent.getStringExtra("key");
        if (key == null) return;
        if (GOT.equals(action)) {
            PlaceStore.edit(c, s -> s.reminders.finish(key));
            CompanionJob.soon(c);
        }
        if (GOT.equals(action) || LATER.equals(action))
            c.getSystemService(NotificationManager.class).cancel(key, 20);
    }

    static void arrived(Context c, String id) {
        PlaceStore store = PlaceStore.load(c);
        PlaceStore.Place place = store.place(id);
        long now = System.currentTimeMillis();
        if (!store.on || place == null) return;
        List<Reminders.Item> here = store.reminders.at(place.name);
        // An empty visit uses nothing up: a reminder that syncs in later still gets its chance.
        if (here.isEmpty() || !Reminders.arrived(now, place.last)) return;
        PlaceStore.edit(c, s -> { if (s.place(id) != null) s.place(id).last = now; });
        for (Reminders.Item item : here.subList(0, Math.min(MOST, here.size()))) show(c, place.name, item);
    }

    private static Notification.Action button(Context c, String label, String action, String key) {
        Intent i = new Intent(c, Arrival.class).setAction(action).putExtra("key", key)
                .setData(android.net.Uri.fromParts("reminder", key, null));
        return new Notification.Action.Builder(null, label,
                PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE)).build();
    }

    private static void show(Context c, String place, Reminders.Item item) {
        NotificationManager notices = c.getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, "Reminders at a place",
                NotificationManager.IMPORTANCE_HIGH));
        Notification hidden = new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.wave)
                .setContentTitle("A reminder for this stop").build();
        notices.notify(item.key, 20, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.wave)
                .setContentTitle("While you’re at " + place).setContentText(item.text)
                .setStyle(new Notification.BigTextStyle().bigText(item.text))
                // On its own, or Android folds it under the microphone notice and hides the buttons.
                .setGroup(item.key)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(hidden)
                .setContentIntent(PendingIntent.getActivity(c, 4, new Intent(c, PlacesActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
                .addAction(button(c, "Got it", GOT, item.key))
                .addAction(button(c, "Next time", LATER, item.key)).build());
    }
}
