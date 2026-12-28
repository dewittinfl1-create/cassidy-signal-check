package com.dewitt.signalcheck;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Bundle;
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
    private static final long REFRESH_MS = 5000;

    private TextView verdictView;
    private TextView evidenceView;
    private TextView noteView;
    private Button grantButton;
    private LinearLayout detailsBox;
    private TextView updatedView;

    private TelephonyManager tm;
    private Executor mainExecutor;
    private SignalCallback callback;
    private boolean callbackRegistered;

    private TelephonyDisplayInfo lastDisplayInfo;
    private SignalStrength lastSignalStrength;
    private List<CellInfo> lastCells;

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

        verdictView = findViewById(R.id.verdict);
        evidenceView = findViewById(R.id.evidence);
        noteView = findViewById(R.id.perm_note);
        grantButton = findViewById(R.id.grant_btn);
        detailsBox = findViewById(R.id.details);
        updatedView = findViewById(R.id.updated);

        tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        mainExecutor = getMainExecutor();

        grantButton.setOnClickListener(v -> requestPermissionsNow());
        findViewById(R.id.refresh_btn).setOnClickListener(v -> refresh());

        if (!SignalReader.hasPhone(this) || !SignalReader.hasLocation(this)) {
            // One plain sentence of explanation, then the system prompt.
            noteView.setVisibility(View.VISIBLE);
            noteView.setText("Signal Check reads your phone's own radio state: "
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
        if (requestCode != REQ_PERMISSIONS) return;
        if (SignalReader.hasPhone(this) && SignalReader.hasLocation(this)) {
            noteView.setVisibility(View.GONE);
            grantButton.setVisibility(View.GONE);
        }
        startCallbackIfPossible();
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        startCallbackIfPossible();
        refresh();
        handler.removeCallbacks(periodic);
        handler.postDelayed(periodic, REFRESH_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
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
