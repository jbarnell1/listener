package org.listener.capture;

import java.util.*;

/** What Saturday planned for this phone, and the rules for showing it. No Android types here.
 *
 *  A card with a time belongs to this phone only once Saturday says it is `held`. Until then
 *  ntfy still sends it, so showing it here would be a second copy. A card that waits for a
 *  place has no such copy, and showing one is never reported. */
final class Cards {
    static final int DAILY = 3;                       // optional prompts about places in one day
    static final long DAY = 86400_000L;

    static final class Card {
        String key = "", channel = "", title = "", body = "", when = "", go = "";
        long at, until, gone;                         // epoch milliseconds
        boolean urgent, held;
        List<String> actions = new ArrayList<>();
        List<String[]> alts = new ArrayList<>();
        boolean timed() { return when.isEmpty(); }
        /** Shown on the Today list too, so a finished one can be taken back down. */
        boolean listed() { return actions.contains("done") && (channel.equals("reminder") || channel.equals("family")); }
    }

    /** Due now, still fresh, held here and not shown before. */
    static List<Card> due(Collection<Card> cards, Map<String, Long> shown, long now) {
        List<Card> out = new ArrayList<>();
        for (Card c : cards)
            if (c.timed() && c.held && !shown.containsKey(c.key) && c.at <= now && now < c.until) out.add(c);
        out.sort((a, b) -> Boolean.compare(b.urgent, a.urgent));
        return out;
    }

    /** When to wake next, or 0. */
    static long next(Collection<Card> cards, Map<String, Long> shown, Collection<Long> snoozed, long now) {
        long best = 0;
        for (Card c : cards)
            if (c.timed() && c.held && !shown.containsKey(c.key) && c.at > now && (best == 0 || c.at < best)) best = c.at;
        for (long at : snoozed) if (at > now && (best == 0 || at < best)) best = at;
        return best;
    }

    /** The one thing worth saying on this visit. Saturday already put the most useful first. */
    static Card pick(Collection<Card> cards, String when, Map<String, Long> shown, long now, boolean room) {
        Card best = null;
        for (Card c : cards) {
            if (!c.when.equals(when) || shown.containsKey(c.key) || now < c.at || now >= c.until) continue;
            if (!c.urgent && !room) continue;
            if (best == null || c.urgent && !best.urgent) best = c;
        }
        return best;
    }

    /** Optional prompts keep civil hours and stop after a few. Urgent ones and lists do not count. */
    static boolean room(Collection<Long> prompts, long now, int hour) {
        int today = 0;
        for (long at : prompts) if (at <= now && now - at < DAY) today++;
        return hour >= 7 && hour < 21 && today < DAILY;
    }

    /** An hour later, unless that is bedtime. */
    static long snooze(long now, int hour) { return hour >= 21 ? 0 : now + 3600_000L; }

    static boolean fuel(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        return s.matches(".*\\b(gas|gasoline|petrol|fuel|diesel|fill up|fill (up )?the (tank|car|van|truck))\\b.*")
                && !s.matches(".*\\b(propane|grill|mower|bill|leak|stove|heater|can|company|utility|fireplace)\\b.*");
    }

    private Cards() {}
}
