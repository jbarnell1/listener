package org.listener.capture;

import static org.junit.Assert.*;

import java.util.*;
import org.junit.Test;

public class CardsTest {
    private static final long NOW = 1_800_000_000_000L, MIN = 60_000L;

    private static Cards.Card card(String key, String when, long at, long until, boolean held, boolean urgent) {
        Cards.Card c = new Cards.Card();
        c.key = key; c.when = when; c.at = at; c.until = until; c.gone = until; c.held = held; c.urgent = urgent;
        c.channel = "reminder";
        return c;
    }

    @Test public void onlyHeldFreshUnseenCardsAreShown() {
        Map<String, Long> shown = new HashMap<>();
        List<Cards.Card> all = List.of(
                card("due", "", NOW - MIN, NOW + MIN, true, false),
                card("urgent", "", NOW, NOW + MIN, true, true),
                card("unheld", "", NOW - MIN, NOW + MIN, false, true),   // ntfy still sends this one
                card("late", "", NOW - 20 * MIN, NOW, true, true),       // ntfy stepped in at this minute
                card("early", "", NOW + 1, NOW + MIN, true, true),
                card("place", "arrive:home", NOW - MIN, NOW + MIN, true, true));
        List<Cards.Card> due = Cards.due(all, shown, NOW);
        assertEquals(List.of("urgent", "due"), List.of(due.get(0).key, due.get(1).key));
        assertEquals(2, due.size());
        shown.put("due", NOW);
        assertEquals(1, Cards.due(all, shown, NOW).size());
    }

    @Test public void nextAlarmSkipsWhatThisPhoneMayNotShow() {
        List<Cards.Card> all = List.of(card("unheld", "", NOW + MIN, NOW + 9 * MIN, false, false),
                card("held", "", NOW + 5 * MIN, NOW + 9 * MIN, true, false), card("place", "leave:work", NOW + 2, NOW + 9 * MIN, true, true));
        assertEquals(NOW + 5 * MIN, Cards.next(all, Map.of(), List.of(), NOW));
        assertEquals(NOW + 3 * MIN, Cards.next(all, Map.of(), List.of(NOW + 3 * MIN, NOW - MIN), NOW));
        assertEquals(0, Cards.next(all, Map.of("held", NOW), List.of(), NOW));
    }

    @Test public void oneUsefulPromptPerVisit() {
        Cards.Card support = card("support", "leave:work", NOW - MIN, NOW + MIN, false, false);
        Cards.Card pickup = card("pickup", "leave:work", NOW - MIN, NOW + MIN, false, true);
        Cards.Card stale = card("stale", "leave:work", NOW - 9 * MIN, NOW - MIN, false, true);
        assertEquals("pickup", Cards.pick(List.of(stale, support, pickup), "leave:work", Map.of(), NOW, true).key);
        assertEquals("pickup", Cards.pick(List.of(support, pickup), "leave:work", Map.of(), NOW, false).key);
        assertNull(Cards.pick(List.of(support), "leave:work", Map.of(), NOW, false));
        assertNull(Cards.pick(List.of(support), "arrive:work", Map.of(), NOW, true));
        assertNull(Cards.pick(List.of(pickup), "leave:work", Map.of("pickup", NOW), NOW, true));
    }

    @Test public void optionalPromptsAreFewAndDaytimeOnly() {
        assertTrue(Cards.room(List.of(NOW - MIN, NOW - 2 * MIN), NOW, 12));
        assertFalse(Cards.room(List.of(NOW - MIN, NOW - 2 * MIN, NOW - 3 * MIN), NOW, 12));
        assertTrue(Cards.room(List.of(NOW - Cards.DAY, NOW - Cards.DAY, NOW - Cards.DAY), NOW, 12));
        assertFalse(Cards.room(List.of(), NOW, 6));
        assertFalse(Cards.room(List.of(), NOW, 21));
        assertEquals(0, Cards.snooze(NOW, 22));
        assertEquals(NOW + 60 * MIN, Cards.snooze(NOW, 20));
    }

    @Test public void onlyFuelForAVehicleIsFuel() {
        for (String yes : new String[]{"Get gas", "Fill up the van", "Fill the tank", "Buy diesel"}) assertTrue(yes, Cards.fuel(yes));
        for (String no : new String[]{"Pay the gas bill", "Propane for the grill", "Gas can for the mower", "Get lemons"})
            assertFalse(no, Cards.fuel(no));
    }

    @Test public void onlyListItemsCanBeTakenDown() {
        Cards.Card c = card("a", "", 0, 1, true, false);
        c.actions = List.of("done", "hour");
        assertTrue(c.listed());
        c.channel = "scripture";
        assertFalse(c.listed());
    }
}
