package org.listener.capture;

import android.content.*;

/** After a reboot or an app update: queued uploads, saved places and the offer to resume. */
public final class BootReceiver extends BroadcastReceiver {
    static final String NOT_NOW = "org.listener.capture.NOT_NOW";

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (NOT_NOW.equals(action)) {
            Resume.prefs(context).edit().putBoolean("wanted", false).apply();
            Resume.clear(context);
            return;
        }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))
            return;
        SyncJob.schedule(context, false);
        Resume.ask(context);
        try {
            CompanionJob.hourly(context);
            Arrival.watch(context);
            Alerts.run(context);
            CompanionJob.soon(context);
        } catch (IllegalStateException e) { /* The Places screen explains it. */ }
    }
}
