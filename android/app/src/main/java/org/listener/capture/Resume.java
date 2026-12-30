package org.listener.capture;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;

/** What survives a restart: whether the owner still wants a session, and the one-tap way back.
 *
 *  Android does not let an app open the microphone from the background after a reboot. Opening
 *  Listener or tapping an action on its own notification is allowed, so that is the way back. */
final class Resume {
    static final int NOTICE = 8;
    private static final String CHANNEL = "resume";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("session", Context.MODE_PRIVATE); }
    static boolean keep(Context c) { return prefs(c).getBoolean("keep", false); }
    static boolean wanted(Context c) { return keep(c) && prefs(c).getBoolean("wanted", false); }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && c.getSystemService(NotificationManager.class).areNotificationsEnabled()
                && new Vault(c).paired();
    }

    /** Only while the app is on screen. A manual pause is never undone here. */
    static void whenVisible(Context c) {
        if (CaptureService.active || !wanted(c) || prefs(c).getBoolean("held", false) || !allowed(c)) return;
        c.startForegroundService(new Intent(c, CaptureService.class).setAction("start"));
    }

    static void ask(Context c) {
        if (!wanted(c) || CaptureService.active || !allowed(c)) return;
        NotificationManager notices = c.getSystemService(NotificationManager.class);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, "Listening was interrupted",
                NotificationManager.IMPORTANCE_DEFAULT));
        boolean held = prefs(c).getBoolean("held", false);
        PendingIntent open = PendingIntent.getActivity(c, 1, new Intent(c, ListenerActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent start = PendingIntent.getForegroundService(c, 2,
                new Intent(c, CaptureService.class).setAction("start"), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent drop = PendingIntent.getBroadcast(c, 3,
                new Intent(c, BootReceiver.class).setAction(BootReceiver.NOT_NOW), PendingIntent.FLAG_IMMUTABLE);
        notices.notify(NOTICE, new Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.wave)
                .setContentTitle(held ? "Listener is still paused" : "Listener is off")
                .setContentText("Your phone or the app restarted. Tap to turn the microphone back on.")
                .setContentIntent(open).setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null, "Resume listening", start)
                        .setAuthenticationRequired(true).build())
                .addAction(new Notification.Action.Builder(null, "Not now", drop).build()).build());
    }

    static void clear(Context c) { c.getSystemService(NotificationManager.class).cancel(NOTICE); }

    private Resume() {}
}
