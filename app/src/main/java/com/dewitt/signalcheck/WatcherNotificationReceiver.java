package com.dewitt.signalcheck;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Watcher notification self-heal (v1.8 — Chris's device report,
 * Dec 28, 2026).
 *
 * Bug: since Android 13 the watcher's foreground-service notification
 * is user-dismissible, and One UI's "Clear all" dismisses it like any
 * other. Dismissal does NOT stop the service — the watcher keeps
 * running and the widget keeps repainting — but the notification
 * never comes back on its own: the only startForeground() call in the
 * service's life was in onStartCommand, and the repaints in
 * evaluate() go through NotificationManager.notify(), which Android
 * treats as an update to the dismissed notification record and keeps
 * suppressed for the rest of that foreground run. Chris's words: "the
 * only time it can come back up is if I shut it off and shut it on" —
 * the toggle restarted the service, onStartCommand ran
 * startForeground() again, and only that re-asserted the
 * notification.
 *
 * Fix, part 1 (this receiver): the watcher notification now carries a
 * deleteIntent pointing here. The system fires a notification's
 * deleteIntent the moment the user dismisses it (swipe or Clear
 * all), so the dismissal itself becomes the trigger: if the watcher
 * is still enabled, this receiver hands SignalWatchService an
 * ACTION_REASSERT start, and the service immediately re-asserts its
 * notification through startForeground() — the notification comes
 * right back, no toggle, no waiting for the next signal change.
 *
 * Fix, part 2 lives in SignalWatchService.evaluate(): every repaint
 * now re-asserts through startForeground() instead of notify(), so
 * even a dismissal this intent somehow misses self-heals on the next
 * genuine state change.
 *
 * Safety: the deleteIntent fires ONLY on user dismissal. The
 * notification's Stop action and the in-app toggle remove the
 * notification programmatically via stopForeground(), which never
 * fires a deleteIntent — and both set the enabled preference false
 * before doing so, so even a stray delivery lands on the guard below
 * and does nothing. A dismissed notification can never resurrect a
 * watcher the user actually turned off.
 *
 * The receiver is exported=false: the only sender is our own
 * PendingIntent, which the system delivers with our own identity, so
 * no other app can trigger it. No NotificationListenerService is
 * involved — that would need special user-granted access, which this
 * fix deliberately avoids.
 */
public class WatcherNotificationReceiver extends BroadcastReceiver {

    public static final String ACTION_DISMISSED =
            "com.dewitt.signalcheck.action.NOTIFICATION_DISMISSED";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_DISMISSED.equals(intent.getAction())) {
            return;
        }
        if (!WatcherState.isEnabled(context)) {
            return; // the watcher is off — a dismissal must never revive it
        }
        try {
            Intent reassert = new Intent(context, SignalWatchService.class)
                    .setAction(SignalWatchService.ACTION_REASSERT);
            context.startForegroundService(reassert);
        } catch (RuntimeException ignored) {
            // Platform refused the start (background FGS-start limits).
            // The service is in fact still running — dismissal never
            // stops it — so its next repaint re-asserts the
            // notification through startForeground() anyway (fix part
            // 2 in SignalWatchService.evaluate()).
        }
    }
}
