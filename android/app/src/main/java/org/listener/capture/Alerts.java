package org.listener.capture;

import android.app.*;
import android.content.*;
import android.net.Uri;
import java.util.*;

/** Saturday's personal notifications, shown by this phone from its own encrypted copy. They need
 *  no signal at the time and no push service, and have nothing to do with the microphone. */
public final class Alerts extends BroadcastReceiver {
    private static final String WAKE = "org.listener.capture.WAKE", DO = "org.listener.capture.DO",
            WORKS = "org.listener.capture.WORKS";
    private static final int ID = 30, TEST = 31;

    static void channels(Context c) {
        List<NotificationChannel> all = new ArrayList<>();
        String[][] rows = {{"reminder", "Reminders"}, {"family", "Family schedule"}, {"places", "Reminders at a place"},
                {"scripture", "Scripture (WEB)"}, {"suggestion", "Thoughtful suggestions"}};
        for (int i = 0; i < rows.length; i++)
            all.add(new NotificationChannel(rows[i][0], rows[i][1],
                    i < 3 ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_DEFAULT));
        c.getSystemService(NotificationManager.class).createNotificationChannels(all);
    }

    /** Ready to replace ntfy: switched on, checked, and Android still lets reminders through. */
    static boolean ready(Context c, DayStore s) {
        NotificationManager n = c.getSystemService(NotificationManager.class);
        NotificationChannel r = n.getNotificationChannel("reminder"), f = n.getNotificationChannel("family");
        return s.on && n.areNotificationsEnabled() && (r == null || r.getImportance() > 0) && (f == null || f.getImportance() > 0);
    }

    static boolean exact(Context c) { return c.getSystemService(AlarmManager.class).canScheduleExactAlarms(); }

    /** One alarm for whatever is next. Everything else is worked out when it goes off. */
    static void arm(Context c) {
        DayStore s = DayStore.load(c);
        AlarmManager alarms = c.getSystemService(AlarmManager.class);
        PendingIntent wake = PendingIntent.getBroadcast(c, 0, new Intent(c, Alerts.class).setAction(WAKE),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        List<Long> later = new ArrayList<>();
        for (Cards.Card x : s.snoozed.values()) later.add(x.at);
        long at = ready(c, s) ? Cards.next(s.cards, s.shown, later, System.currentTimeMillis()) : 0;
        if (at == 0) alarms.cancel(wake);
        else if (exact(c)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake);
        // Without that permission Android may be some minutes late. ntfy steps in at twenty.
        else alarms.setWindow(AlarmManager.RTC_WAKEUP, at, 600_000, wake);
    }

    /** Show what is due, then set the next alarm. Safe to call at any time. */
    static void run(Context c) {
        channels(c);
        long now = System.currentTimeMillis();
        List<Cards.Card> due = new ArrayList<>();
        DayStore s = DayStore.edit(c, x -> {
            if (!ready(c, x)) return;
            due.addAll(Cards.due(x.cards, x.shown, now));
            for (Cards.Card d : due) { x.shown.put(d.key, now); x.receipts.add(d.key); }
            for (Iterator<Cards.Card> i = x.snoozed.values().iterator(); i.hasNext(); ) {
                Cards.Card d = i.next();
                if (d.at > now) continue;
                i.remove();
                if (now < d.at + 3600_000L) due.add(d);
            }
        });
        for (int i = 0; i < due.size(); i++) show(c, s, due.get(i), i > 0);   // one sound, however many
        if (!due.isEmpty()) CompanionJob.soon(c);
        arm(c);
    }

    /** Take down anything finished, moved or removed somewhere else. */
    static void sweep(Context c) {
        DayStore s = DayStore.load(c);
        NotificationManager notices = c.getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification n : notices.getActiveNotifications()) {
            if (n.getId() != ID || n.getNotification().extras == null
                    || !n.getNotification().extras.getBoolean("listed")) continue;
            org.json.JSONObject item = s.item(n.getTag());
            if (item == null || item.optBoolean("done")) notices.cancel(n.getTag(), ID);
        }
        DayStore.edit(c, x -> x.snoozed.keySet().removeIf(k -> x.item(k) == null || x.item(k).optBoolean("done")));
    }

    static Notification.Builder builder(Context c, String channel, boolean hide, String publicTitle) {
        return new Notification.Builder(c, channel).setSmallIcon(R.drawable.wave)
                .setVisibility(hide ? Notification.VISIBILITY_SECRET : Notification.VISIBILITY_PRIVATE)
                .setPublicVersion(new Notification.Builder(c, channel).setSmallIcon(R.drawable.wave)
                        .setContentTitle(publicTitle).build());
    }

    static PendingIntent open(Context c, Class<?> screen, int code) {
        return PendingIntent.getActivity(c, code, new Intent(c, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static Intent map(String where) { return new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(where))); }

    static void show(Context c, DayStore s, Cards.Card card, boolean silent) {
        channels(c);
        String channel = card.channel.equals("place") ? "places" : card.channel;
        android.os.Bundle extra = new android.os.Bundle();
        extra.putBoolean("listed", card.listed());
        String outside = card.channel.equals("family") ? "Family schedule" : card.channel.equals("scripture")
                ? "A reading for today" : card.channel.equals("suggestion") ? "A thought for today" : "A reminder";
        Notification.Builder b = builder(c, channel, s.hide, outside)
                .setContentTitle(card.title).setContentText(card.body).addExtras(extra)
                .setStyle(new Notification.BigTextStyle().bigText(card.body)).setGroup(card.key)
                .setWhen(System.currentTimeMillis()).setShowWhen(true)
                .setContentIntent(open(c, MainActivity.class, 10)).setAutoCancel(!card.listed());
        long left = card.gone - System.currentTimeMillis();
        if (left > 0) b.setTimeoutAfter(left);
        // The channel decides the sound. This only keeps a second card at the same minute quiet.
        if (silent) b.setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
        int buttons = 0;
        for (String action : card.actions) {
            Notification.Action made = action(c, s, card, action);
            if (made != null && buttons++ < 3) b.addAction(made);
        }
        c.getSystemService(NotificationManager.class).notify(card.key, ID, b.build());
    }

    private static Notification.Action action(Context c, DayStore s, Cards.Card card, String action) {
        String label;
        switch (action) {
            case "done": label = "Done"; break;
            case "hour": label = "In an hour"; break;
            case "tomorrow": label = "Tomorrow"; break;
            case "skip": label = "Skip"; break;
            case "wrong": label = "Not for me"; break;
            case "other": label = card.alts.isEmpty() ? null : "Something else"; break;
            case "directions": label = where(c, card).isEmpty() ? null : "Directions"; break;
            case "change": label = "Reschedule"; break;
            default: label = null;    // A newer Saturday may know more than this version.
        }
        if (label == null) return null;
        Uri id = Uri.fromParts("card", card.key, action);
        PendingIntent intent;
        if (action.equals("directions"))
            intent = PendingIntent.getActivity(c, 0, map(where(c, card)), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        else if (action.equals("change")) {
            String base = PlaceStore.load(c).saturday;
            if (base.isEmpty()) return null;
            intent = PendingIntent.getActivity(c, 0, new Intent(Intent.ACTION_VIEW, Uri.parse(base + "/time")),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        } else intent = PendingIntent.getBroadcast(c, 0, new Intent(c, Alerts.class).setAction(DO).setData(id)
                .putExtra("key", card.key).putExtra("do", action), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null, label, intent).build();
    }

    /** An outing brings its own address. For a pickup, the saved place on this phone is enough. */
    private static String where(Context c, Cards.Card card) {
        if (!card.go.isEmpty()) return card.go;
        for (PlaceStore.Place p : PlaceStore.load(c).places)
            if (p.role.equals("pickup")) return p.lat + "," + p.lon + "(" + p.name + ")";
        return "";
    }

    /** The owner sees a real notification before anything moves away from ntfy. */
    static void test(Context c) {
        channels(c);
        PendingIntent yes = PendingIntent.getBroadcast(c, 0, new Intent(c, Alerts.class).setAction(WORKS), PendingIntent.FLAG_IMMUTABLE);
        c.getSystemService(NotificationManager.class).notify(TEST, builder(c, "reminder", false, "A test reminder")
                .setContentTitle("Reminders will look like this").setContentText("Tap It works to move them to this phone.")
                .setContentIntent(open(c, SettingsActivity.class, 11)).setGroup("test")
                .addAction(new Notification.Action.Builder(null, "It works", yes).build()).build());
    }

    static void turn(Context c, boolean on) {
        DayStore.edit(c, s -> { s.on = on; if (on) s.since = System.currentTimeMillis(); else s.snoozed.clear(); });
        c.getSystemService(NotificationManager.class).cancel(TEST);
        CompanionJob.soon(c);
        arm(c);
    }

    @Override public void onReceive(Context c, Intent intent) {
        try { handle(c, intent); } catch (IllegalStateException e) { /* The Today screen explains it. */ }
    }

    private void handle(Context c, Intent intent) {
        String action = intent.getAction();
        if (WAKE.equals(action)) { run(c); return; }
        if (WORKS.equals(action)) { turn(c, true); return; }
        String key = intent.getStringExtra("key"), what = intent.getStringExtra("do");
        if (!DO.equals(action) || key == null || what == null) return;
        press(c, key, what);
    }

    static void press(Context c, String key, String what) {
        NotificationManager notices = c.getSystemService(NotificationManager.class);
        long now = System.currentTimeMillis();
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (what.equals("hour") || what.equals("other")) {
            Cards.Card[] found = new Cards.Card[1];
            DayStore s = DayStore.edit(c, x -> {
                for (Cards.Card k : x.cards) if (k.key.equals(key)) found[0] = k;
                if (found[0] == null) return;
                if (what.equals("other")) {
                    if (found[0].alts.isEmpty()) return;
                    String[] next = found[0].alts.remove(0);
                    found[0].alts.add(new String[]{found[0].title, found[0].body});
                    found[0].title = next[0];
                    found[0].body = next[1];
                } else {
                    long at = Cards.snooze(now, hour);
                    if (at == 0) return;
                    Cards.Card later = DayStore.copy(found[0]);
                    later.at = at;
                    later.gone = Math.max(later.gone, at + 3600_000L);
                    x.snoozed.put(key, later);
                }
            });
            if (what.equals("other") && found[0] != null) { show(c, s, found[0], true); return; }
            notices.cancel(key, ID);
            arm(c);
            return;
        }
        DayStore.edit(c, x -> x.press(key, what));
        notices.cancel(key, ID);
        CompanionJob.soon(c);
        arm(c);
    }
}
