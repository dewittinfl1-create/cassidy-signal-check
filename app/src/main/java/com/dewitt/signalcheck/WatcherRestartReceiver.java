package com.dewitt.signalcheck;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Watcher restart (v1.4 — Chris's device report, Dec 27, 2026).
 *
 * Bug: installing an in-place update (MY_PACKAGE_REPLACED) kills the
 * app's process, foreground service included. The watcher's persisted
 * "enabled" preference survives the update, but until v1.4 nothing
 * restarted the service — Chris had to flip the in-app toggle off and
 * back on after the v1.3 update before the widget and notification
 * came back to life. The same gap existed across a reboot
 * (BOOT_COMPLETED), which this receiver closes at the same time.
 *
 * Fix: on either broadcast —
 *   1. repaint the widget immediately, so the home screen shows the
 *      current state without waiting for the next telephony callback;
 *   2. if (and only if) the user left the watcher enabled, start
 *      SignalWatchService again. Both broadcasts are cases where
 *      Android explicitly permits a background foreground-service
 *      start, so startForegroundService is the correct call here.
 *
 * If a platform/OEM quirk still refuses the start, the failure is
 * swallowed deliberately: the widget repaint above already happened,
 * and the app's status line keeps its honest "on but not running —
 * flip the switch" wording for that case. The receiver never crashes.
 */
public class WatcherRestartReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        SignalWidgetProvider.requestUpdate(context);
        if (!WatcherState.isEnabled(context)) {
            return; // the user left the watcher off — respect that
        }
        try {
            Intent start = new Intent(context, SignalWatchService.class)
                    .setAction(SignalWatchService.ACTION_START);
            context.startForegroundService(start);
        } catch (RuntimeException ignored) {
            // Platform refused the background FGS start; the widget is
            // refreshed and the in-app status line tells the truth.
        }
    }
}
