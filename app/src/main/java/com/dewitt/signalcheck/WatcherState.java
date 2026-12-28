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
 *  - lastComplete (v2.3): the watcher notification's last COMPLETE
 *    paint — text plus wall-clock time — written by the service on
 *    every complete evaluate. The service seeds from it in onCreate
 *    so a process restart resumes from the last verdict actually read
 *    complete (with its true stamp) instead of "Reading…", and the
 *    retention gate can protect it across the restart boundary.
 */
public final class WatcherState {

    private static final String PREFS = "watcher";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_RUNNING = "running";
    private static final String KEY_LAST_COMPLETE_TEXT = "last_complete_text";
    private static final String KEY_LAST_COMPLETE_AT = "last_complete_at";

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

    /** v2.3: persist the watcher's last complete paint (see header). */
    public static void setLastComplete(Context c, String text, long atMs) {
        prefs(c).edit()
                .putString(KEY_LAST_COMPLETE_TEXT, text)
                .putLong(KEY_LAST_COMPLETE_AT, atMs)
                .apply();
    }

    public static String getLastCompleteText(Context c) {
        return prefs(c).getString(KEY_LAST_COMPLETE_TEXT, null);
    }

    public static long getLastCompleteAtMs(Context c) {
        return prefs(c).getLong(KEY_LAST_COMPLETE_AT, 0);
    }
}
