package org.listener.capture;

import android.app.NotificationManager;
import android.content.Context;
import android.service.notification.StatusBarNotification;
import java.util.*;
import org.json.*;

/** Today, the handover from ntfy and place moments, with invented rows and an isolated store. */
final class DayCheck {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static List<StatusBarNotification> up(Context c) throws InterruptedException {
        Thread.sleep(400);
        List<StatusBarNotification> out = new ArrayList<>();
        for (StatusBarNotification n : c.getSystemService(NotificationManager.class).getActiveNotifications())
            if (n.getId() == 30 || n.getId() == 20) out.add(n);
        return out;
    }
    private static void clear(Context c) throws InterruptedException {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        for (StatusBarNotification n : up(c)) m.cancel(n.getTag(), n.getId());
        Thread.sleep(400);
    }
    private static Cards.Card card(String key, String when, boolean urgent, String... actions) {
        long now = System.currentTimeMillis();
        Cards.Card c = new Cards.Card();
        c.key = key; c.channel = when.isEmpty() ? "reminder" : "place"; c.title = key; c.body = "Private words";
        c.when = when; c.at = now - 60_000; c.until = now + 3600_000; c.gone = now + 3600_000;
        c.urgent = urgent; c.held = when.isEmpty(); c.actions.addAll(List.of(actions));
        return c;
    }

    /** Needs the test server, which plans at least one timed reminder. */
    static void handover(Context c) throws Exception {
        DayStore.edit(c, s -> { s.on = false; });
        check(CompanionJob.day(c), DayStore.load(c).status);
        DayStore s = DayStore.load(c);
        check(s.fresh(System.currentTimeMillis()) && s.status.equals("Up to date"), "No day: " + s.status);
        check(!s.cards.isEmpty() && !s.active, "Not ready, yet Saturday handed over");
        for (Cards.Card k : s.cards) check(!k.held, "Held before the owner agreed");
        DayStore.edit(c, x -> { x.on = true; x.since = System.currentTimeMillis(); });
        Alerts.channels(c);
        CompanionJob.day(c);
        s = DayStore.load(c);
        check(s.active, "Saturday did not accept a ready phone");
        int timed = 0;
        for (Cards.Card k : s.cards) if (k.timed()) { timed++; check(k.held, "Not held after two exchanges"); }
        check(timed > 0, "No timed cards");
        // A note and a press survive a lost connection and arrive once.
        DayStore.edit(c, x -> x.note("thought", "", "Invented note"));
        String base = PlaceStore.load(c).saturday;
        PlaceStore.edit(c, p -> p.saturday = "https://localhost:1");
        check(!CompanionJob.day(c) && DayStore.load(c).notes.size() == 1, "Offline note was lost");
        check(DayStore.load(c).fresh(System.currentTimeMillis()), "Offline copy was lost");
        PlaceStore.edit(c, p -> p.saturday = base);
        check(CompanionJob.day(c) && DayStore.load(c).notes.isEmpty(), "Note did not arrive");
        // A server without Today answers 404. Places keeps working and nothing is retried.
        PlaceStore.edit(c, p -> p.saturday = base + "/missing");
        check(CompanionJob.day(c) && DayStore.load(c).status.contains("needs an update"), DayStore.load(c).status);
        PlaceStore.edit(c, p -> p.saturday = base);
    }

    static void alerts(Context c) throws Exception {
        clear(c);
        DayStore.edit(c, s -> {
            s.cards.clear(); s.shown.clear(); s.receipts.clear(); s.prompts.clear(); s.inside.clear(); s.hide = false;
            s.cards.add(card("held", "", false, "done", "hour"));
            Cards.Card ntfy = card("ntfy", "", true, "done");
            ntfy.held = false;
            s.cards.add(ntfy);
        });
        Alerts.run(c);
        Alerts.run(c);
        List<StatusBarNotification> up = up(c);
        check(up.size() == 1 && up.get(0).getTag().equals("held"), "Expected only the held card, saw " + up.size());
        android.app.Notification n = up.get(0).getNotification();
        check(n.visibility == android.app.Notification.VISIBILITY_PRIVATE && !n.publicVersion.extras.toString().contains("Private words"),
                "Lock screen copy is not generic");
        check(DayStore.load(c).receipts.equals(Set.of("held")), "Missing receipt");
        Alerts.press(c, "held", "done");
        check(up(c).isEmpty() && DayStore.load(c).presses.size() == 1, "Done did not clear it");
        DayStore.edit(c, s -> { s.presses.clear(); s.receipts.clear(); });
    }

    static void moments(Context c) throws Exception {
        clear(c);
        DayStore.edit(c, s -> {
            s.cards.clear(); s.shown.clear(); s.receipts.clear(); s.prompts.clear(); s.inside.clear();
            s.cards.add(card("Next: pickup", "leave:work", true, "done"));
            s.cards.add(card("home", "arrive:home", false));
            s.cards.add(card("list", "arrive:shop", false));
        });
        PlaceStore.edit(c, s -> {
            s.on = true; s.places.clear(); s.shown.clear();
            s.reminders.added.clear();
            for (String role : new String[]{"work", "home", "shop", "fuel", "visit"}) {
                PlaceStore.Place p = new PlaceStore.Place(role, role, 40, -100, 0);
                p.role = role;
                s.places.add(p);
            }
            s.reminders.add("c".repeat(32), "fuel", "Fill up the van");
            s.reminders.add("d".repeat(32), "shop", "Birthday candles");
        });
        Arrival.left(c, "work");
        check(up(c).isEmpty(), "Passing by counted as leaving");
        Arrival.arrived(c, "work");
        check(up(c).isEmpty(), "Arriving at work prompted");
        Arrival.left(c, "work");
        check(up(c).size() == 1, "No pickup reminder on leaving work");
        clear(c);
        Arrival.arrived(c, "work");
        Arrival.left(c, "work");
        check(up(c).isEmpty(), "Pickup asked twice");

        Arrival.arrived(c, "shop");
        List<StatusBarNotification> up = up(c);
        String words = up.isEmpty() ? "" : up.get(0).getNotification().extras.getCharSequence("android.bigText").toString();
        check(up.size() == 1 && words.contains("Birthday candles") && words.contains("Private words"), "Shopping not grouped");
        clear(c);

        Arrival.arrived(c, "fuel");
        check(up(c).isEmpty(), "Asked about fuel before the stop was over");
        Arrival.left(c, "fuel");
        up = up(c);
        check(up.size() == 1 && up.get(0).getNotification().extras.getString("android.title").equals("Did you fill up?"), "No fuel question");
        check(PlaceStore.load(c).reminders.list().stream().anyMatch(i -> i.text.contains("van")), "A stop finished the reminder");
        clear(c);

        Arrival.arrived(c, "home");
        check(up(c).size() == 1, "No home card");
        clear(c);
        Arrival.arrived(c, "visit");
        Arrival.left(c, "visit");
        check(up(c).size() == 1, "No visit note");
        check(DayStore.load(c).receipts.isEmpty() && DayStore.load(c).presses.isEmpty(), "A visit was reported");
        check(DayStore.load(c).inside.keySet().equals(Set.of("shop", "home")), "Wrong presence");
        Arrival.left(c, "shop");
        Arrival.left(c, "home");
        check(DayStore.load(c).inside.isEmpty(), "Presence was kept after leaving");
        clear(c);
    }
}
