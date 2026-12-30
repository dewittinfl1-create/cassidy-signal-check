package com.dewitt.signalcheck;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.os.Handler;
import android.os.Looper;
import android.telephony.CellInfo;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

/**
 * One screen: a big verdict, the evidence under it, and a detail list
 * with only the rows the phone actually reported.
 *
 * Live updates come from a TelephonyCallback (display info = the SA/NSA
 * override source, signal strength, service state) plus a light 5 s
 * periodic refresh while the screen is up, because cell info is only
 * delivered on request.
 */
public class MainActivity extends Activity {

    private static final int REQ_PERMISSIONS = 42;
    private static final int REQ_NOTIFICATIONS = 43;
    private static final int REQ_BACKGROUND_LOCATION = 44;
    private static final long REFRESH_MS = 5000;

    private TextView verdictView;
    private TextView evidenceView;
    private TextView noteView;
    private Button grantButton;
    private LinearLayout detailsBox;
    private TextView updatedView;
    private Switch watcherSwitch;
    private TextView watcherStatus;
    private boolean syncingSwitch;
    private TextView bgLocStatus;
    private Button bgLocButton;
    private Button phoneInfoButton;
    private TextView phoneInfoStatus;

    private TelephonyManager tm;
    private Executor mainExecutor;
    private SignalCallback callback;
    private boolean callbackRegistered;

    private TelephonyDisplayInfo lastDisplayInfo;
    private SignalStrength lastSignalStrength;
    private List<CellInfo> lastCells;

    /** v1.2: repaint promptly when the Wi-Fi association changes. */
    private final WifiState.Listener wifiListener = new WifiState.Listener() {
        @Override
        public void onWifiChanged() {
            refresh();
        }
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable periodic = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    private class SignalCallback extends TelephonyCallback implements
            TelephonyCallback.DisplayInfoListener,
            TelephonyCallback.SignalStrengthsListener,
            TelephonyCallback.ServiceStateListener {

        @Override
        public void onDisplayInfoChanged(TelephonyDisplayInfo info) {
            lastDisplayInfo = info;
            refresh();
        }

        @Override
        public void onSignalStrengthsChanged(SignalStrength signalStrength) {
            lastSignalStrength = signalStrength;
            refresh();
        }

        @Override
        public void onServiceStateChanged(ServiceState serviceState) {
            refresh();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        SystemBarInsets.applyToContentRoot(this);

        // v2.0: self-identifying build — the version under the
        // title comes straight from BuildConfig, so it can never
        // drift from the build actually installed.
        ((TextView) findViewById(R.id.version)).setText("v" + BuildConfig.VERSION_NAME);

        verdictView = findViewById(R.id.verdict);
        evidenceView = findViewById(R.id.evidence);
        noteView = findViewById(R.id.perm_note);
        grantButton = findViewById(R.id.grant_btn);
        detailsBox = findViewById(R.id.details);
        updatedView = findViewById(R.id.updated);

        tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        mainExecutor = getMainExecutor();
        WifiState.ensureRegistered(this);

        grantButton.setOnClickListener(v -> requestPermissionsNow());
        findViewById(R.id.refresh_btn).setOnClickListener(v -> refresh());

        watcherSwitch = findViewById(R.id.watcher_switch);
        watcherStatus = findViewById(R.id.watcher_status);
        watcherSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (syncingSwitch) return;
            if (checked) {
                startWatcher();
            } else {
                stopWatcher();
            }
        });
        syncWatcherUi();

        bgLocStatus = findViewById(R.id.bg_loc_status);
        bgLocButton = findViewById(R.id.bg_loc_btn);
        bgLocButton.setOnClickListener(v -> openBackgroundLocationGrant());
        syncBgLocUi();

        phoneInfoButton = findViewById(R.id.phone_info_btn);
        phoneInfoStatus = findViewById(R.id.phone_info_status);
        phoneInfoButton.setOnClickListener(v -> openPhoneInfo());

        if (!SignalReader.hasPhone(this) || !SignalReader.hasLocation(this)) {
            // One plain sentence of explanation, then the system prompt.
            noteView.setVisibility(View.VISIBLE);
            noteView.setText("Cassidy Signal Check reads your phone's own radio state: "
                    + "Phone permission for the network type, Location for the "
                    + "cell bands (Android hides them without it). Nothing "
                    + "leaves the phone — this app has no internet permission.");
            grantButton.setVisibility(View.VISIBLE);
        }
        refresh();
    }

    private void requestPermissionsNow() {
        requestPermissions(new String[]{
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.ACCESS_FINE_LOCATION}, REQ_PERMISSIONS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BACKGROUND_LOCATION) {
            // v2.4: the Android 10 direct-request path landed (or
            // not) — the row re-reads the grant either way.
            syncBgLocUi();
            return;
        }
        if (requestCode != REQ_PERMISSIONS) return;
        if (SignalReader.hasPhone(this) && SignalReader.hasLocation(this)) {
            noteView.setVisibility(View.GONE);
            grantButton.setVisibility(View.GONE);
        }
        // A Wi-Fi callback registered before the Location grant keeps
        // receiving a redacted SSID; re-register so it arrives whole.
        WifiState.reregister(this);
        startCallbackIfPossible();
        syncBgLocUi();
        refresh();
    }

    // ------------------------------------------------------------------
    // Background location (v2.4)
    // ------------------------------------------------------------------

    /**
     * v2.4: keep the background-location row honest. Granted: the row
     * says On and the button is gone. Not granted: the row says what
     * the grant is FOR (without it Android blanks the watcher's
     * background cell scans — the v2.3 diagnosis — so the shade can
     * only hold the last verdict read while the app was open) and
     * the button offers the one route to it. The row is re-synced
     * from onResume, so returning from Settings shows the result.
     * Nothing anywhere else in the app mentions it — no nagging.
     */
    private void syncBgLocUi() {
        if (bgLocStatus == null) return;
        if (SignalReader.hasBackgroundLocation(this)) {
            bgLocStatus.setText("Background location: On — the watcher gets "
                    + "real cell scans in the background, so the notification "
                    + "tracks the radio live, even while this app stays closed.");
            bgLocButton.setVisibility(View.GONE);
        } else {
            bgLocStatus.setText("Background location: Off — needed for live "
                    + "shade updates. Without it Android blanks the watcher's "
                    + "cell scans in the background, so the notification can "
                    + "only hold the last verdict read while this app was open.");
            bgLocButton.setVisibility(View.VISIBLE);
        }
    }

    /**
     * v2.4: the grant route. Android 11+ gives apps no in-app way to
     * grant ACCESS_BACKGROUND_LOCATION — requestPermissions() for it
     * is silently ignored — so the button deep-links to this app's
     * system Settings page, where the path is Permissions →
     * Location → "Allow all the time". Android 10 (API 29) still
     * allowed the runtime dialog; that branch is unreachable at
     * minSdk 31 and is kept only so the flow stays correct if
     * minSdk ever drops.
     */
    private void openBackgroundLocationGrant() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_BACKGROUND_LOCATION},
                    REQ_BACKGROUND_LOCATION);
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (RuntimeException ignored) {
            // No settings surface answered; the row keeps the state.
        }
    }

    // ------------------------------------------------------------------
    // Phone info launcher (v2.5)
    // ------------------------------------------------------------------

    /**
     * v2.5 (Chris's ask, Dec 30, 2026): the one trick of the "2G 3G 4G
     * LTE Switch" apps is opening Android's hidden system Phone info
     * (RadioInfo) page — the one carrying "Set Preferred Network
     * Type", Mobile Radio Power and the NR state details. Android
     * gives third-party apps no API for that page and no way to set
     * the preferred network type themselves (MODIFY_PHONE_STATE is
     * privileged-only, so this app does not even try), so all an app
     * can honestly do is ask the system to open its own page.
     *
     * The routes below are the standard explicit-component routes the
     * switcher apps use, tried in order. Each is a plain
     * startActivity; a route the OEM or carrier has removed or
     * locked throws (ActivityNotFoundException / SecurityException)
     * and the next is tried. com.android.phone exists on Samsung
     * builds too (it is the telephony service app, distinct from
     * Samsung's dialer UI), so the RadioInfo route is first. If
     * every route fails, the status line under the button says so
     * plainly and shows the manual dialer-code route — displayed as
     * text for Chris to type, never dialed by the app.
     */
    private void openPhoneInfo() {
        String[][] routes = {
            // The Phone info (RadioInfo) activity in the phone app.
            {"com.android.phone", "com.android.phone.settings.RadioInfo"},
            // Settings' Testing activity, which hosts the same page.
            {"com.android.settings", "com.android.settings.TestingSettings"},
            // The activity-alias form of the same Settings page.
            {"com.android.settings",
                    "com.android.settings.Settings$TestingSettingsActivity"},
        };
        for (String[] route : routes) {
            try {
                Intent intent = new Intent(Intent.ACTION_MAIN)
                        .setComponent(new ComponentName(route[0], route[1]));
                startActivity(intent);
                phoneInfoStatus.setVisibility(View.GONE);
                return;
            } catch (ActivityNotFoundException | SecurityException e) {
                // Route absent or locked on this build — try the next.
            } catch (RuntimeException e) {
                // Any other launch refusal — the next route may differ.
            }
        }
        phoneInfoStatus.setText("Android's Phone info page is locked on "
                + "this phone from inside an app — Samsung/Verizon block "
                + "these routes on many builds. Manual route: open the "
                + "Phone dialer and type *#*#4636#*#* — that code is also "
                + "disabled on many Samsung/Verizon phones, and if nothing "
                + "opens, the page is fully carrier-locked on this device.");
        phoneInfoStatus.setVisibility(View.VISIBLE);
    }

    // ------------------------------------------------------------------
    // Live widget watcher (v1.1)
    // ------------------------------------------------------------------

    private void startWatcher() {
        if (!SignalReader.hasPhone(this)) {
            // The watcher reads the same radio state; without Phone
            // permission it could only ever paint "Permission needed".
            watcherStatus.setText("Grant Phone permission first — the watcher "
                    + "reads the same radio state as this screen.");
            syncWatcherUi();
            return;
        }
        WatcherState.setEnabled(this, true);
        // Android 13+: without POST_NOTIFICATIONS the watcher's
        // notification still runs (visible in the system's foreground-
        // service list) but stays out of the notification drawer, which
        // would hide the live verdict it carries. Ask once, at the
        // moment the user turns the watcher on.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_NOTIFICATIONS);
        }
        Intent intent = new Intent(this, SignalWatchService.class)
                .setAction(SignalWatchService.ACTION_START);
        startForegroundService(intent);
        syncWatcherUi();
    }

    private void stopWatcher() {
        WatcherState.setEnabled(this, false);
        stopService(new Intent(this, SignalWatchService.class));
        syncWatcherUi();
    }

    /**
     * The switch mirrors the user's persisted intent; the status line
     * mirrors ground truth from the service itself. If the system killed
     * the watcher, the switch stays on (that's what the user asked for)
     * and the status says plainly that it isn't running and how to
     * restart it — no pretending.
     */
    private void syncWatcherUi() {
        if (watcherSwitch == null) return;
        boolean enabled = WatcherState.isEnabled(this);
        syncingSwitch = true;
        watcherSwitch.setChecked(enabled);
        syncingSwitch = false;
        if (!enabled) {
            watcherStatus.setText("Watcher off — the widget refreshes on its "
                    + "30-minute schedule, when you tap its refresh corner, "
                    + "or when this app refreshes.");
        } else if (WatcherState.isRunning(this)) {
            watcherStatus.setText("Watcher on — the widget and the Cassidy Signal Check "
                    + "notification update the moment the signal changes.");
        } else {
            watcherStatus.setText("Watcher is on but not running right now — "
                    + "Android may have stopped it. Flip the switch off and "
                    + "back on to restart it.");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        startCallbackIfPossible();
        WifiState.addListener(wifiListener);
        syncWatcherUi();
        // v2.4: returning from the Settings grant route re-reads
        // the background-location grant for the status row.
        syncBgLocUi();
        refresh();
        handler.removeCallbacks(periodic);
        handler.postDelayed(periodic, REFRESH_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        WifiState.removeListener(wifiListener);
        handler.removeCallbacks(periodic);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (callbackRegistered && tm != null) {
            try {
                tm.unregisterTelephonyCallback(callback);
            } catch (RuntimeException ignored) {
            }
            callbackRegistered = false;
        }
    }

    private void startCallbackIfPossible() {
        if (callbackRegistered || tm == null) return;
        if (!SignalReader.hasPhone(this)) return;
        try {
            callback = new SignalCallback();
            tm.registerTelephonyCallback(mainExecutor, callback);
            callbackRegistered = true;
        } catch (RuntimeException e) {
            // Some OEM builds restrict registration; the periodic refresh
            // and synchronous reads still cover the screen.
            callbackRegistered = false;
        }
    }

    /** Re-read everything and repaint. Also nudges the widget. */
    private void refresh() {
        if (tm != null && SignalReader.hasLocation(this)) {
            try {
                tm.requestCellInfoUpdate(mainExecutor,
                        new TelephonyManager.CellInfoCallback() {
                            @Override
                            public void onCellInfo(List<CellInfo> cellInfo) {
                                lastCells = cellInfo;
                                render();
                            }

                            @Override
                            public void onError(int errorCode, Throwable detail) {
                                render();
                            }
                        });
            } catch (RuntimeException e) {
                // Fall through: render with whatever we already have.
            }
        }
        render();
        SignalWidgetProvider.requestUpdate(this);
    }

    private void render() {
        SignalReader.Snapshot snap =
                SignalReader.read(this, lastDisplayInfo, lastSignalStrength, lastCells);

        verdictView.setText(snap.verdict);

        StringBuilder ev = new StringBuilder();
        for (String line : snap.evidence) {
            if (ev.length() > 0) ev.append('\n');
            ev.append(line);
        }
        evidenceView.setText(ev.toString());
        evidenceView.setVisibility(ev.length() == 0 ? View.GONE : View.VISIBLE);

        if (snap.note != null) {
            noteView.setVisibility(View.VISIBLE);
            noteView.setText(snap.note);
            // Keep the grant button available whenever a permission is missing.
            grantButton.setVisibility(
                    (!snap.hasPhonePermission || !snap.hasLocationPermission)
                            ? View.VISIBLE : View.GONE);
        } else if (SignalReader.hasPhone(this) && SignalReader.hasLocation(this)) {
            noteView.setVisibility(View.GONE);
            grantButton.setVisibility(View.GONE);
        }

        detailsBox.removeAllViews();
        for (SignalReader.Row row : snap.rows) {
            detailsBox.addView(makeRow(row.label, row.value));
        }

        updatedView.setText("Updated "
                + new SimpleDateFormat("h:mm:ss a", Locale.US).format(new Date()));
    }

    private View makeRow(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(5), 0, dp(5));

        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextSize(13);
        labelView.setTextColor(getColor(R.color.text_secondary));
        labelView.setLayoutParams(
                new LinearLayout.LayoutParams(dp(130), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setTextSize(15);
        valueView.setTypeface(Typeface.DEFAULT_BOLD);
        valueView.setTextColor(getColor(R.color.text_primary));
        valueView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(labelView);
        row.addView(valueView);
        return row;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
