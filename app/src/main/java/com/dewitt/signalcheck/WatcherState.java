package com.dewitt.signalcheck;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persisted watcher state, shared by MainActivity (the toggle) and
 * SignalWatchService (the worker).
 *
 *  - enabled: the user's intent, set by the toggle / the notification's
 *    Stop action. Survives process death.
 *  - running: ground truth, set by the service itself in onCreate /
 *    onDestroy. The app reads it to reflect reality — if Android (or
 *    Samsung's battery manager) killed the service, enabled stays true
 *    but running goes false, and the app says so instead of pretending.
 */
public final class WatcherState {

    private static final String PREFS = "watcher";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_RUNNING = "running";

    private WatcherState() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, false);
    }

    public static void setEnabled(Context c, boolean value) {
        prefs(c).edit().putBoolean(KEY_ENABLED, value).apply();
    }

    public static boolean isRunning(Context c) {
        return prefs(c).getBoolean(KEY_RUNNING, false);
    }

    public static void setRunning(Context c, boolean value) {
        prefs(c).edit().putBoolean(KEY_RUNNING, value).apply();
    }
}
