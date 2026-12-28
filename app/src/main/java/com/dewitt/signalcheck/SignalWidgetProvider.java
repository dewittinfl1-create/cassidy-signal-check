package com.dewitt.signalcheck;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Home-screen widget: the same headline facts as the app — verdict,
 * band, signal, carrier — read fresh from the telephony state at every
 * update.
 *
 * Refresh rules, honestly within Android's widget limits:
 *  - periodic: updatePeriodMillis = 1800000 (30 min, the fastest the
 *    system allows a widget; smaller values are clamped),
 *  - the corner "↻ refresh" tap re-reads and repaints in place,
 *  - the app calls requestUpdate() after every refresh of its own,
 *  - the body tap opens the app (which refreshes on open anyway).
 */
public class SignalWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_REFRESH =
            "com.dewitt.signalcheck.ACTION_WIDGET_REFRESH";

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (ACTION_REFRESH.equals(intent.getAction())) {
            requestUpdate(context);
        }
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            manager.updateAppWidget(id, buildViews(context));
        }
    }

    /** Re-read the radio state and repaint every placed widget. */
    public static void requestUpdate(Context context) {
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(context);
            ComponentName name = new ComponentName(context, SignalWidgetProvider.class);
            int[] ids = manager.getAppWidgetIds(name);
            for (int id : ids) {
                manager.updateAppWidget(id, buildViews(context));
            }
        } catch (RuntimeException ignored) {
            // No widget placed yet, or the manager is unavailable.
        }
    }

    private static RemoteViews buildViews(Context context) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_signal);

        SignalReader.Snapshot snap = SignalReader.readWidget(context);
        if (!snap.hasPhonePermission) {
            views.setTextViewText(R.id.widget_verdict, "Cassidy Signal Check");
            views.setTextViewText(R.id.widget_line2, "Open the app to grant permission");
            views.setTextViewText(R.id.widget_line3, "");
            views.setViewVisibility(R.id.widget_line4, android.view.View.GONE);
            views.setViewVisibility(R.id.widget_line5, android.view.View.GONE);
        } else {
            views.setTextViewText(R.id.widget_verdict, snap.verdict);
            String line2 = joinNonEmpty(" · ", snap.bandText, snap.carrierText);
            views.setTextViewText(R.id.widget_line2, line2);
            views.setTextViewText(R.id.widget_line3, snap.signalText);
            // v1.2: compact Wi-Fi line when connected; hidden otherwise.
            if (snap.wifiText != null && !snap.wifiText.isEmpty()) {
                views.setTextViewText(R.id.widget_line4, snap.wifiText);
                views.setViewVisibility(R.id.widget_line4, android.view.View.VISIBLE);
            } else {
                views.setViewVisibility(R.id.widget_line4, android.view.View.GONE);
            }
            // v2.0: "as of" — this repaint just re-read the radio
            // (buildViews is only called at repaint time), so the
            // stamp is the moment of that fresh read. While the
            // watcher runs it advances on the watcher's cadence;
            // otherwise it honestly shows the last repaint.
            views.setTextViewText(R.id.widget_line5, "as of "
                    + new SimpleDateFormat("h:mm a", Locale.US).format(new Date()));
            views.setViewVisibility(R.id.widget_line5, android.view.View.VISIBLE);
        }

        // Body tap: open the app.
        Intent open = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openIntent = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_root, openIntent);

        // Corner glyph: refresh the widget in place.
        Intent refresh = new Intent(context, SignalWidgetProvider.class)
                .setAction(ACTION_REFRESH);
        PendingIntent refreshIntent = PendingIntent.getBroadcast(context, 1, refresh,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        views.setOnClickPendingIntent(R.id.widget_refresh, refreshIntent);

        return views;
    }

    private static String joinNonEmpty(String sep, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(sep);
            sb.append(p);
        }
        return sb.toString();
    }
}
