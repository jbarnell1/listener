package org.listener.capture;

import android.content.Context;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Today, the planned cards and everything waiting to be sent, encrypted beside the pairing. */
final class DayStore {
    interface Edit { void apply(DayStore store) throws Exception; }
    private static final Object LOCK = new Object();

    // From Saturday.
    final List<Cards.Card> cards = new ArrayList<>();
    JSONObject today = new JSONObject(), checks = new JSONObject(), rules = new JSONObject(), sources = new JSONObject();
    long synced;
    boolean active;
    // Waiting to be sent. Each has its own id, so sending twice is harmless.
    final List<JSONObject> presses = new ArrayList<>(), notes = new ArrayList<>();
    final LinkedHashSet<String> receipts = new LinkedHashSet<>();
    JSONObject newRules = new JSONObject();
    // Only on this phone.
    final Map<String, Long> shown = new HashMap<>();
    final Map<String, Long> inside = new HashMap<>();      // where it has stopped now, not where it has been
    final List<Long> prompts = new ArrayList<>();
    final LinkedHashMap<String, Cards.Card> snoozed = new LinkedHashMap<>();
    String device = "", status = "";
    boolean on, hide = true;
    long since;

    static DayStore load(Context c) {
        synchronized (LOCK) {
            DayStore s = new DayStore();
            try {
                byte[] raw = new Vault(c).load("day");
                if (raw != null) s.read(new JSONObject(new String(raw, StandardCharsets.UTF_8)));
                return s;
            } catch (Exception e) {
                throw new IllegalStateException("Today could not be opened", e);
            }
        }
    }

    static DayStore edit(Context c, Edit change) {
        synchronized (LOCK) {
            DayStore s = load(c);
            try {
                change.apply(s);
                new Vault(c).save("day", s.json().toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IllegalStateException("Could not save", e);
            }
            return s;
        }
    }

    static String id() { return UUID.randomUUID().toString().replace("-", ""); }

    void press(String key, String action) throws JSONException {
        presses.add(new JSONObject().put("id", id()).put("key", key).put("do", action));
        snoozed.remove(key);
        // Show the result now. The next sync brings Saturday's own answer.
        JSONArray items = today.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject o = items.getJSONObject(i);
            if (o.getString("key").equals(key)) {
                if (action.equals("tomorrow")) { items.remove(i); break; }
                if (action.equals("done") || action.equals("undo")) o.put("done", action.equals("done")).put("urgent", false);
            }
        }
        for (String name : new String[]{"idea", "offer"}) {
            JSONObject o = today.optJSONObject(name);
            if (o != null && o.optString("key").equals(key)) today.put(name, JSONObject.NULL);
        }
        for (String name : new String[]{"ask", "finished"}) {
            JSONArray a = checks.optJSONArray(name);
            for (int i = 0; a != null && i < a.length(); i++)
                if (a.getJSONObject(i).getString("key").equals(key)) { a.remove(i); break; }
        }
    }

    void note(String kind, String person, String text) throws JSONException {
        if (notes.size() >= 50) throw new IllegalStateException("Full");
        notes.add(new JSONObject().put("id", id()).put("kind", kind).put("person", person).put("text", text));
    }

    /** The list row behind a key, or null when it is no longer on today's list. */
    JSONObject item(String key) {
        JSONArray items = today.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o != null && o.optString("key").equals(key)) return o;
        }
        return null;
    }

    boolean fresh(long now) { return today.optLong("good_until") * 1000 > now && today.has("day"); }

    List<String> toHold() {
        List<String> keys = new ArrayList<>();
        for (Cards.Card c : cards) if (c.timed() && !shown.containsKey(c.key) && keys.size() < 200) keys.add(c.key);
        return keys;
    }

    /** A different or removed server: nothing from the old one may linger. */
    void forget() {
        cards.clear(); presses.clear(); notes.clear(); receipts.clear(); snoozed.clear();
        today = new JSONObject(); checks = new JSONObject(); rules = new JSONObject();
        newRules = new JSONObject(); sources = new JSONObject();
        synced = 0; active = false; on = false; status = "";
    }

    // --- JSON -----------------------------------------------------------------------------------

    /** Saturday counts in seconds. The phone's own copy is in milliseconds. */
    static Cards.Card card(JSONObject o, long unit) throws JSONException {
        Cards.Card c = new Cards.Card();
        c.key = o.getString("key"); c.channel = o.getString("channel"); c.title = o.getString("title");
        c.body = o.optString("body"); c.when = o.optString("when"); c.go = o.optString("go");
        c.at = o.getLong("at") * unit; c.until = o.getLong("until") * unit; c.gone = o.getLong("gone") * unit;
        c.urgent = o.optBoolean("urgent"); c.held = o.optBoolean("held");
        JSONArray a = o.optJSONArray("actions");
        for (int i = 0; a != null && i < a.length(); i++) c.actions.add(a.getString(i));
        JSONArray alts = o.optJSONArray("alts");
        for (int i = 0; alts != null && i < alts.length(); i++)
            c.alts.add(new String[]{alts.getJSONObject(i).getString("title"), alts.getJSONObject(i).getString("body")});
        return c;
    }
    static Cards.Card copy(Cards.Card c) {
        try { return card(json(c), 1); } catch (JSONException e) { throw new IllegalStateException(e); }
    }
    private static JSONObject json(Cards.Card c) throws JSONException {
        JSONArray alts = new JSONArray();
        for (String[] x : c.alts) alts.put(new JSONObject().put("title", x[0]).put("body", x[1]));
        return new JSONObject().put("key", c.key).put("channel", c.channel).put("title", c.title).put("body", c.body)
                .put("when", c.when).put("go", c.go).put("at", c.at).put("until", c.until).put("gone", c.gone)
                .put("urgent", c.urgent).put("held", c.held).put("actions", new JSONArray(c.actions)).put("alts", alts);
    }
    private static void rows(JSONArray a, List<JSONObject> into) throws JSONException {
        for (int i = 0; a != null && i < a.length(); i++) into.add(a.getJSONObject(i));
    }
    private static void times(JSONObject o, Map<String, Long> into) throws JSONException {
        if (o != null) for (Iterator<String> k = o.keys(); k.hasNext(); ) { String key = k.next(); into.put(key, o.getLong(key)); }
    }
    private static JSONObject object(JSONObject o, String name) {
        JSONObject x = o.optJSONObject(name);
        return x == null ? new JSONObject() : x;
    }

    private void read(JSONObject j) throws JSONException {
        JSONArray a = j.getJSONArray("cards");
        for (int i = 0; i < a.length(); i++) cards.add(card(a.getJSONObject(i), 1));
        a = j.getJSONArray("snoozed");
        for (int i = 0; i < a.length(); i++) { Cards.Card c = card(a.getJSONObject(i), 1); snoozed.put(c.key, c); }
        today = object(j, "today"); checks = object(j, "checks"); rules = object(j, "rules");
        newRules = object(j, "newRules"); sources = object(j, "sources");
        rows(j.optJSONArray("presses"), presses);
        rows(j.optJSONArray("notes"), notes);
        a = j.getJSONArray("receipts");
        for (int i = 0; i < a.length(); i++) receipts.add(a.getString(i));
        a = j.getJSONArray("prompts");
        for (int i = 0; i < a.length(); i++) prompts.add(a.getLong(i));
        times(j.optJSONObject("shown"), shown);
        times(j.optJSONObject("inside"), inside);
        device = j.optString("device"); status = j.optString("status");
        on = j.optBoolean("on"); active = j.optBoolean("active"); hide = j.optBoolean("hide", true);
        since = j.optLong("since"); synced = j.optLong("synced");
    }

    private JSONObject json() throws JSONException {
        long now = System.currentTimeMillis();
        if (device.isEmpty()) device = id();
        shown.values().removeIf(at -> now - at > 30 * Cards.DAY);
        prompts.removeIf(at -> now - at > Cards.DAY);
        cards.removeIf(c -> c.gone < now - Cards.DAY);
        JSONArray c = new JSONArray(), later = new JSONArray();
        for (Cards.Card x : cards) c.put(json(x));
        for (Cards.Card x : snoozed.values()) later.put(json(x));
        return new JSONObject().put("cards", c).put("snoozed", later).put("today", today).put("checks", checks)
                .put("rules", rules).put("newRules", newRules).put("sources", sources)
                .put("presses", new JSONArray(presses)).put("notes", new JSONArray(notes))
                .put("receipts", new JSONArray(receipts)).put("prompts", new JSONArray(prompts))
                .put("shown", new JSONObject(shown)).put("inside", new JSONObject(inside))
                .put("device", device).put("status", status).put("on", on).put("active", active).put("hide", hide)
                .put("since", since).put("synced", synced);
    }
}
