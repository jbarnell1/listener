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
        Place(String id, String name, double lat, double lon, long last) {
            this.id = id; this.name = name; this.lat = lat; this.lon = lon; this.last = last;
        }
    }

    interface Edit { void apply(PlaceStore store) throws Exception; }

    private static final Object LOCK = new Object();
    final List<Place> places = new ArrayList<>();
    final Reminders reminders = new Reminders();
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
                    s.places.add(new Place(o.getString("id"), o.getString("name"), o.getDouble("lat"),
                            o.getDouble("lon"), o.optLong("last")));
                }
                for (Reminders.Item i : items(j.getJSONArray("open"))) s.reminders.open.put(i.key, i);
                for (Reminders.Item i : items(j.getJSONArray("added"))) s.reminders.added.put(i.key, i);
                JSONArray d = j.getJSONArray("done");
                for (int i = 0; i < d.length(); i++) s.reminders.done.add(d.getString(i));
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
                    .put("last", x.last));
        return new JSONObject().put("on", on).put("saturday", saturday).put("status", status).put("places", p)
                .put("open", json(reminders.open.values())).put("added", json(reminders.added.values()))
                .put("done", new JSONArray(reminders.done));
    }
}
