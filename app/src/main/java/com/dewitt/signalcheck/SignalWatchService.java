package com.dewitt.signalcheck;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.telephony.CellInfo;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * Live widget watcher (v1.1, at Chris's explicit request).
 *
 * Android clamps every widget's periodic refresh to 30 minutes, so a
 * widget alone can never track the radio. This foreground service is
 * the honest way around that: it registers a TelephonyCallback and, the
 * moment the displayed state changes, repaints the home-screen widget
 * and its own persistent notification.
 *
 * Chris's requirement, exactly as specified: EVERY real change gets its
 * update — there is no time-based debounce and no sampling window. The
 * only coalescing is change detection: each callback recomputes the
 * displayed-state key (verdict + band + carrier + signal line — exactly
 * the values painted in the widget and the notification) and a callback
 * whose key is identical to what's already shown is dropped, because
 * nothing changed. A burst of callbacks carrying genuinely different
 * values produces one repaint per settled distinct value.
 *
 * v1.2: the Wi-Fi summary joins the state key, and WifiState's Wi-Fi
 * NetworkCallback feeds this same evaluate() path, so Wi-Fi connects,
 * disconnects, SSID/band/RSSI changes repaint exactly like cellular
 * changes — still event-driven, still no polling.
 *
 * The persistent notification is the Android-mandated price of a
 * foreground service; it earns its place by carrying the live verdict
 * and band itself, plus a Stop action.
 *
 * Foreground-service type: specialUse. The predefined types do not
 * fit — phoneCall is reserved for apps managing ongoing calls through
 * the Telecom framework, and no other type describes user-requested
 * radio-state monitoring — so the service declares specialUse with the
 * PROPERTY_SPECIAL_USE_FGS_SUBTYPE justification in the manifest.
 *
 * v1.8 — dismissed-notification self-heal (Chris's device report,
 * Dec 28, 2026): since Android 13 the watcher notification is
 * user-dismissible, and One UI's "Clear all" dismisses it. Dismissal
 * never stops this service, but until v1.8 the notification never
 * came back on its own — startForeground() ran only in
 * onStartCommand, and evaluate()'s repaints used
 * NotificationManager.notify(), which Android treats as an update to
 * the dismissed record and keeps suppressed for the rest of the
 * foreground run; even a genuine signal change did not revive it, so
 * the only cure was toggling the watcher off and on (a service
 * restart). Two fixes: (1) the notification carries a deleteIntent
 * (see WatcherNotificationReceiver) that fires at the moment of
 * dismissal and hands this service an ACTION_REASSERT start, which
 * re-asserts the notification through startForeground() immediately;
 * (2) evaluate() now re-asserts through startForeground() on every
 * repaint instead of notify(), so any disappearance self-heals on
 * the next state change at the latest.
 */
public class SignalWatchService extends Service {

    public static final String ACTION_START = "com.dewitt.signalcheck.action.WATCH_START";
    public static final String ACTION_STOP = "com.dewitt.signalcheck.action.WATCH_STOP";
    /** v1.8: re-assert the (user-dismissed) notification via startForeground. */
    public static final String ACTION_REASSERT = "com.dewitt.signalcheck.action.WATCH_REASSERT";

    private static final String CHANNEL_ID = "signal_watch";
    private static final int NOTIFICATION_ID = 1001;

    private TelephonyManager tm;
    private Executor executor;
    private WatchCallback callback;
    private boolean callbackRegistered;

    private TelephonyDisplayInfo lastDisplayInfo;
    private SignalStrength lastSignalStrength;
    private List<CellInfo> lastCells;

    /** Displayed-state key of the last repaint; null forces a paint. */
    private String lastStateKey;

    /**
     * v1.8: text of the last painted notification, kept so the
     * ACTION_REASSERT path can re-post it verbatim the instant a
     * dismissal is reported, before the next evaluate() runs.
     */
    private String lastNotificationText;

    /**
     * v1.2: Wi-Fi changes repaint on the same every-change discipline as
     * cellular. WifiState's NetworkCallback (Wi-Fi transport) fires on
     * connect / disconnect / capability changes — which include SSID,
     * frequency (band/channel) and RSSI moves — and this listener just
     * re-runs evaluate(); the extended state key decides whether
     * anything displayed actually changed. No polling is added.
     */
    private final WifiState.Listener wifiListener = new WifiState.Listener() {
        @Override
        public void onWifiChanged() {
            evaluate();
        }
    };

    private class WatchCallback extends TelephonyCallback implements
            TelephonyCallback.DisplayInfoListener,
            TelephonyCallback.SignalStrengthsListener,
            TelephonyCallback.ServiceStateListener,
            TelephonyCallback.CellInfoListener {

        @Override
        public void onDisplayInfoChanged(TelephonyDisplayInfo info) {
            lastDisplayInfo = info;
            requestCells();
            evaluate();
        }

        @Override
        public void onSignalStrengthsChanged(SignalStrength signalStrength) {
            lastSignalStrength = signalStrength;
            evaluate();
        }

        @Override
        public void onServiceStateChanged(ServiceState serviceState) {
            requestCells();
            evaluate();
        }

        @Override
        public void onCellInfoChanged(List<CellInfo> cellInfo) {
            lastCells = cellInfo;
            evaluate();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        executor = getMainExecutor();
        createChannel();
        WifiState.ensureRegistered(this);
        WifiState.addListener(wifiListener);
        WatcherState.setRunning(this, true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            WatcherState.setEnabled(this, false);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_REASSERT.equals(intent.getAction())) {
            // v1.8: the user dismissed the notification (deleteIntent
            // in WatcherNotificationReceiver). The service never
            // stopped; only its notification is gone, and notify()
            // cannot revive a dismissed FGS record — startForeground
            // can. Re-assert at once with the last painted text, then
            // force a full repaint so the text is fresh.
            startForegroundWith(buildNotification(
                    lastNotificationText != null ? lastNotificationText : "Reading…"));
            registerCallbackIfPossible();
            lastStateKey = null; // force the repaint below
            evaluate();
            return START_STICKY;
        }
        // Go foreground immediately (startForegroundService contract),
        // then paint the real state.
        startForegroundWith(buildNotification("Reading…"));
        registerCallbackIfPossible();
        requestCells();
        lastStateKey = null; // the widget always refreshes once at start
        evaluate();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        WifiState.removeListener(wifiListener);
        if (callbackRegistered && tm != null) {
            try {
                tm.unregisterTelephonyCallback(callback);
            } catch (RuntimeException ignored) {
            }
            callbackRegistered = false;
        }
        WatcherState.setRunning(this, false);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ------------------------------------------------------------------
    // Core: recompute, and repaint on every actual change
    // ------------------------------------------------------------------

    private void evaluate() {
        SignalReader.Snapshot snap = SignalReader.read(
                this, lastDisplayInfo, lastSignalStrength, lastCells);
        String key = snap.verdict + '|' + snap.bandText + '|'
                + snap.carrierText + '|' + snap.signalText + '|'
                + snap.wifiText;
        if (key.equals(lastStateKey)) {
            return; // displayed values unchanged — nothing to repaint
        }
        lastStateKey = key;
        lastNotificationText = notificationText(snap);
        SignalWidgetProvider.requestUpdate(this);
        // v1.8: re-assert through startForeground, NOT
        // NotificationManager.notify(). After the user dismisses the
        // notification (Clear all), notify() with the same ID is an
        // update to the dismissed record and Android keeps it hidden
        // for the rest of this foreground run — repaints alone never
        // revived it (Chris's report). startForeground() re-asserts
        // the service's notification and brings it back, so every
        // repaint now doubles as a self-heal.
        startForegroundWith(buildNotification(lastNotificationText));
    }

    private static String notificationText(SignalReader.Snapshot snap) {
        StringBuilder sb = new StringBuilder(snap.verdict);
        if (!snap.bandText.isEmpty()) sb.append(" · ").append(snap.bandText);
        if (!snap.signalText.isEmpty()) sb.append(" · ").append(snap.signalText);
        // v1.2: Wi-Fi summary rides at the end when connected — cellular
        // keeps priority at the front; BigTextStyle shows the full line.
        if (snap.wifiText != null && !snap.wifiText.isEmpty()) {
            sb.append(" · ").append(snap.wifiText);
        }
        return sb.toString();
    }

    private void requestCells() {
        if (tm == null || !SignalReader.hasLocation(this)) return;
        try {
            tm.requestCellInfoUpdate(executor, new TelephonyManager.CellInfoCallback() {
                @Override
                public void onCellInfo(List<CellInfo> cellInfo) {
                    lastCells = cellInfo;
                    evaluate();
                }

                @Override
                public void onError(int errorCode, Throwable detail) {
                    // Keep the last known cells; other callbacks still flow.
                }
            });
        } catch (RuntimeException ignored) {
            // OEM throttle/restriction — the callback listeners still flow.
        }
    }

    private void registerCallbackIfPossible() {
        if (callbackRegistered || tm == null) return;
        if (!SignalReader.hasPhone(this)) return;
        try {
            callback = new WatchCallback();
            tm.registerTelephonyCallback(executor, callback);
            callbackRegistered = true;
        } catch (RuntimeException e) {
            // Some OEM builds restrict registration; the service then
            // still paints on start and on cell-info deliveries.
            callbackRegistered = false;
        }
    }

    // ------------------------------------------------------------------
    // Notification
    // ------------------------------------------------------------------

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "Live signal watcher", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(
                "Shows the current network verdict while the live widget watcher runs.");
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private void startForegroundWith(Notification notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openIntent = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, SignalWatchService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        // v1.8: the deleteIntent is the dismissal alarm. The system
        // fires it only when the USER dismisses the notification
        // (swipe / Clear all) — never on programmatic removal, so the
        // Stop action above cannot trigger a resurrection (and the
        // receiver double-checks the enabled preference anyway).
        Intent dismissed = new Intent(this, WatcherNotificationReceiver.class)
                .setAction(WatcherNotificationReceiver.ACTION_DISMISSED);
        PendingIntent dismissIntent = PendingIntent.getBroadcast(this, 3, dismissed,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_signal)
                .setContentTitle("Cassidy Signal Check — live")
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(openIntent)
                .setDeleteIntent(dismissIntent)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat_signal),
                        "Stop watcher", stopIntent).build())
                .setOngoing(true)
                .setShowWhen(false)
                .build();
    }
}
