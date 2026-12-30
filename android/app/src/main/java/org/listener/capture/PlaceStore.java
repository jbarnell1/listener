package org.listener.capture;

import android.content.Context;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Saved places and reminders, encrypted beside the pairing. Coordinates never leave this file. */
final class PlaceStore {
    static final class Place {
        final String id, name;
        final double lat, lon;
        long last;
        String role = "";   // home, work, shop, fuel, pickup, worship or visit. Never leaves the phone.
        final LinkedHashSet<String> also = new LinkedHashSet<>(); // "the store", as spoken
        List<String> names() {
            List<String> all = new ArrayList<>(also);
            all.add(0, name);
            return all;
        }
        Place(String id, String name, double lat, double lon, long last) {
            this.id = id; this.name = name; this.lat = lat; this.lon = lon; this.last = last;
        }
    }

    interface Edit { void apply(PlaceStore store) throws Exception; }

    private static final Object LOCK = new Object();
    final List<Place> places = new ArrayList<>();
    final Reminders reminders = new Reminders();
    final Map<String, Long> shown = new HashMap<>();
    boolean on;
    String saturday = "", status = "";

    static PlaceStore load(Context c) {
        synchronized (LOCK) {
            PlaceStore s = new PlaceStore();
            try {
                byte[] raw = new Vault(c).load("places");
                if (raw == null) return s;
                JSONObject j = new JSONObject(new String(raw, StandardCharsets.UTF_8));
                s.on = j.optBoolean("on");
                s.saturday = j.optString("saturday");
                s.status = j.optString("status");
                JSONArray p = j.getJSONArray("places");
                for (int i = 0; i < p.length(); i++) {
                    JSONObject o = p.getJSONObject(i);
                    Place place = new Place(o.getString("id"), o.getString("name"), o.getDouble("lat"),
                            o.getDouble("lon"), o.optLong("last"));
                    place.role = o.optString("role");
                    JSONArray also = o.optJSONArray("also");
                    for (int k = 0; also != null && k < also.length(); k++) place.also.add(also.getString(k));
                    s.places.add(place);
                }
                for (Reminders.Item i : items(j.getJSONArray("open"))) s.reminders.open.put(i.key, i);
                for (Reminders.Item i : items(j.getJSONArray("added"))) s.reminders.added.put(i.key, i);
                JSONArray d = j.getJSONArray("done");
                for (int i = 0; i < d.length(); i++) s.reminders.done.add(d.getString(i));
                JSONObject seen = j.optJSONObject("shown");
                if (seen != null) for (Iterator<String> k = seen.keys(); k.hasNext(); ) {
                    String key = k.next();
                    s.shown.put(key, seen.getLong(key));
                }
                return s;
            } catch (Exception e) {
                // Never overwrite a list that could not be read.
                throw new IllegalStateException("Saved places could not be opened", e);
            }
        }
    }

    /** Every change is a locked read, edit and write: a sync and a button can overlap. */
    static PlaceStore edit(Context c, Edit change) {
        synchronized (LOCK) {
            PlaceStore s = load(c);
            try {
                change.apply(s);
                new Vault(c).save("places", s.json().toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IllegalStateException("Could not save", e);
            }
            return s;
        }
    }

    boolean known(String name) {
        for (Place p : places) if (Reminders.calls(name, p.names())) return true;
        return false;
    }

    Place place(String id) {
        for (Place p : places) if (p.id.equals(id)) return p;
        return null;
    }

    static JSONArray json(Collection<Reminders.Item> items) throws JSONException {
        JSONArray a = new JSONArray();
        for (Reminders.Item i : items)
            a.put(new JSONObject().put("key", i.key).put("place", i.place).put("text", i.text));
        return a;
    }

    static List<Reminders.Item> items(JSONArray a) throws JSONException {
        List<Reminders.Item> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            out.add(new Reminders.Item(o.getString("key"), o.getString("place"), o.getString("text")));
        }
        return out;
    }

    private JSONObject json() throws JSONException {
        JSONArray p = new JSONArray();
        for (Place x : places)
            p.put(new JSONObject().put("id", x.id).put("name", x.name).put("lat", x.lat).put("lon", x.lon)
                    .put("last", x.last).put("also", new JSONArray(x.also)).put("role", x.role));
        Set<String> live = new HashSet<>();
        for (Reminders.Item i : reminders.list()) live.add(i.key);
        shown.keySet().retainAll(live);
        return new JSONObject().put("on", on).put("saturday", saturday).put("status", status).put("places", p)
                .put("shown", new JSONObject(shown))
                .put("open", json(reminders.open.values())).put("added", json(reminders.added.values()))
                .put("done", new JSONArray(reminders.done));
    }
}
