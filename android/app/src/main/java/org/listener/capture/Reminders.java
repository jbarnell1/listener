package org.listener.capture;

import java.util.*;

/** Place reminders as plain values, with the sync and arrival rules. No Android types here.
 *
 *  `open` is what the server last sent. `added` and `done` are changes it has not confirmed,
 *  so the list keeps working with no connection. */
final class Reminders {
    static final long REVISIT = 2 * 3600_000L;

    static final class Item {
        final String key, place, text;
        Item(String key, String place, String text) { this.key = key; this.place = place; this.text = text; }
        @Override public boolean equals(Object o) { return o instanceof Item && ((Item) o).key.equals(key); }
        @Override public int hashCode() { return key.hashCode(); }
    }

    final LinkedHashMap<String, Item> open = new LinkedHashMap<>(), added = new LinkedHashMap<>();
    final LinkedHashSet<String> done = new LinkedHashSet<>();

    static String tidy(String s) { return s == null ? "" : s.trim().replaceAll("\\s+", " "); }
    static boolean same(String a, String b) { return tidy(a).equalsIgnoreCase(tidy(b)); }

    List<Item> list() {
        LinkedHashMap<String, Item> all = new LinkedHashMap<>(open);
        all.putAll(added);
        all.keySet().removeAll(done);
        return new ArrayList<>(all.values());
    }

    List<Item> at(String place) {
        List<Item> here = new ArrayList<>();
        for (Item i : list()) if (same(i.place, place)) here.add(i);
        return here;
    }

    void add(String key, String place, String text) { added.put(key, new Item(key, tidy(place), tidy(text))); }
    void finish(String key) { done.add(key); }

    /** Applies a server reply. Only what was in that request is confirmed; anything changed on
     *  the phone while it was in flight stays queued. */
    void confirm(Collection<String> sentAdds, Collection<String> sentDone, List<Item> server) {
        open.clear();
        for (Item i : server) open.put(i.key, i);
        added.keySet().removeAll(sentAdds);
        done.removeAll(sentDone);
    }

    /** One prompt per visit: crossing the edge of a car park twice is not two arrivals. */
    static boolean arrived(long now, long last) { return last <= 0 || now < last || now - last >= REVISIT; }
}
