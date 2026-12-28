package com.dewitt.signalcheck;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellInfo;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Reads the phone's live cellular state and turns it into an honest
 * verdict.
 *
 * SA/NSA honesty rule: no single public API says "this is Standalone".
 * The verdict combines (a) TelephonyDisplayInfo — the network type plus
 * the carrier override (NR_NSA / NR_ADVANCED / LTE_CA…), which is the
 * strongest single signal — and (b) the serving-cell pattern from cell
 * info: an LTE cell as primary anchor with an NR leg riding secondary is
 * the NSA pattern; an NR cell serving alone supports SA. Every verdict
 * carries the evidence lines that produced it, and when the APIs cannot
 * distinguish SA from NSA the verdict stays "5G" (mode undetermined)
 * rather than guessing.
 *
 * v1.5: the "Data network" detail row uses the same determination
 * (dataNetworkLabel) instead of the raw getDataNetworkType() name —
 * that raw value reads "LTE" under NSA, because the LTE anchor is the
 * registered data bearer there, even with an NR leg connected and
 * carrying traffic.
 *
 * v1.7: the headline verdict now makes the same call as the Data
 * network row. Through v1.6 the verdict was the more conservative of
 * the two: in the NR_ADVANCED state (LTE anchor + NR leg) the row
 * said "5G NSA" while the headline — and with it the widget and the
 * watcher notification, which render the verdict — said plain "5G",
 * and the verdict's own NR/LTE branches still keyed their NSA test
 * on nrConnected, the registration-based flag v1.6 had already
 * retired from the row for exactly this device behaviour. Chris's
 * ask (Dec 28, 2026): know whether it's NSA or SA at the very top of
 * the app and in the notification. So the verdict's NSA test is now
 * nrLegPresent() everywhere, the determined flavours headline as
 * "5G NSA" / "5G SA", and plain "5G" remains only for the genuinely
 * undeterminable NR states. Evidence lines are unchanged.
 */
public final class SignalReader {

    private SignalReader() {
    }

    // ------------------------------------------------------------------
    // Snapshot
    // ------------------------------------------------------------------

    public static final class Row {
        public final String label;
        public final String value;

        Row(String label, String value) {
            this.label = label;
            this.value = value;
        }
    }

    public static final class Snapshot {
        public String verdict = "Reading…";
        public final List<String> evidence = new ArrayList<>();
        public final List<Row> rows = new ArrayList<>();
        public String note;              // permission / location limitation note, or null
        // Widget one-liners.
        public String bandText = "";
        public String carrierText = "";
        public String signalText = "";
        /** v1.2: compact Wi-Fi one-liner for the widget/notification. */
        public String wifiText = "";
        /**
         * v1.5: the "Data network" value as the connection actually is —
         * "5G SA" / "5G NSA" / "5G" when NR is involved, instead of the
         * raw getDataNetworkType() name (which reads "LTE" under NSA,
         * because the LTE anchor is the registered data type there).
         * Computed by dataNetworkLabel() from the same determination as
         * the verdict; rendered by the app detail list. Since v1.7 the
         * verdict itself makes the same call, so the widget and the
         * watcher notification — which carry the verdict — agree with
         * this row in every state.
         */
        public String dataText = "";
        public boolean hasPhonePermission;
        public boolean hasLocationPermission;
    }

    public static boolean hasPhone(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean hasLocation(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * v2.4: "Allow all the time" location. While this is missing,
     * the OS redacts the watcher's background cell scans to empty
     * lists (the v2.3 diagnosis); with it granted, background scans
     * arrive real and the watcher tracks the radio on its own.
     * Check only — the grant itself is made by the user in system
     * Settings (Android 11+ offers apps no in-app path to it).
     */
    public static boolean hasBackgroundLocation(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    // ------------------------------------------------------------------
    // Main entry points
    // ------------------------------------------------------------------

    /**
     * Full read for the app. displayInfo / signalStrength come from the
     * activity's TelephonyCallback (may be null before the first
     * callback lands); cells come from the latest cell-info delivery
     * (may be null/empty — the reader falls back to a synchronous
     * getAllCellInfo()).
     */
    public static Snapshot read(Context ctx, TelephonyDisplayInfo displayInfo,
                                SignalStrength signalStrength, List<CellInfo> cells) {
        Snapshot s = new Snapshot();
        s.hasPhonePermission = hasPhone(ctx);
        s.hasLocationPermission = hasLocation(ctx);
        TelephonyManager tm =
                (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) {
            s.verdict = "No service";
            s.evidence.add("No telephony service on this device.");
            return s;
        }
        if (cells == null && s.hasLocationPermission) {
            try {
                cells = tm.getAllCellInfo();
            } catch (RuntimeException ignored) {
                cells = null;
            }
        }
        fill(ctx, tm, s, displayInfo, signalStrength, cells);
        return s;
    }

    /**
     * Synchronous read for the widget: no TelephonyDisplayInfo exists
     * outside a registered callback, so the widget verdict is computed
     * from the data network type + serving-cell pattern only. Same
     * honesty rules — if those cannot separate SA from NSA, the widget
     * says "5G" too.
     */
    public static Snapshot readWidget(Context ctx) {
        Snapshot s = new Snapshot();
        s.hasPhonePermission = hasPhone(ctx);
        s.hasLocationPermission = hasLocation(ctx);
        TelephonyManager tm =
                (TelephonyManager) ctx.getSystemService(Context.TELEPHONY_SERVICE);
        if (tm == null) {
            s.verdict = "No service";
            return s;
        }
        List<CellInfo> cells = null;
        if (s.hasLocationPermission) {
            try {
                cells = tm.getAllCellInfo();
            } catch (RuntimeException ignored) {
                cells = null;
            }
        }
        fill(ctx, tm, s, null, null, cells);
        return s;
    }

    // ------------------------------------------------------------------
    // Core
    // ------------------------------------------------------------------

    private static void fill(Context ctx, TelephonyManager tm, Snapshot s,
                             TelephonyDisplayInfo displayInfo,
                             SignalStrength signalStrength, List<CellInfo> cells) {
        // ---- Wi-Fi state ----------------------------------------------
        // The verdict's wifiConnected keeps its v1.0 meaning: Wi-Fi is
        // the active (default) network. The Wi-Fi detail section is
        // served separately by WifiState (v1.2), which reads the actual
        // association — SSID, band, channel, RSSI, link speed, Wi-Fi
        // standard — whether or not Wi-Fi is the default route.
        boolean wifiConnected = false;
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network n = cm.getActiveNetwork();
                NetworkCapabilities caps = n == null ? null : cm.getNetworkCapabilities(n);
                wifiConnected = caps != null
                        && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            }
        } catch (RuntimeException ignored) {
            // Wi-Fi state is a detail section only; never break the read.
        }
        WifiState.Facts wifi = WifiState.current(ctx);

        // ---- Permission-limited mode ----------------------------------
        if (!s.hasPhonePermission) {
            s.verdict = wifiConnected ? "Wi-Fi (cellular idle)" : "Permission needed";
            s.note = "Cassidy Signal Check needs Phone permission to read the network type "
                    + "and Location permission for cell bands — Android hides cell "
                    + "details without it. Nothing is sent anywhere; this app has "
                    + "no internet permission.";
            addWifiRows(s, wifi);
            if (wifiConnected) {
                s.carrierText = "Wi-Fi";
                s.signalText = "Cellular: permission needed";
            }
            return;
        }

        // ---- Service state ---------------------------------------------
        boolean inService = false;
        try {
            ServiceState ss = tm.getServiceState();
            inService = ss != null && ss.getState() == ServiceState.STATE_IN_SERVICE;
        } catch (RuntimeException ignored) {
        }

        int dataType = TelephonyManager.NETWORK_TYPE_UNKNOWN;
        int voiceType = TelephonyManager.NETWORK_TYPE_UNKNOWN;
        try {
            dataType = tm.getDataNetworkType();
        } catch (RuntimeException ignored) {
        }
        try {
            voiceType = tm.getVoiceNetworkType();
        } catch (RuntimeException ignored) {
        }

        // ---- Cell pattern ----------------------------------------------
        CellFacts facts = new CellFacts();
        if (cells != null) facts.absorb(cells);

        // ---- Verdict ----------------------------------------------------
        int netType = displayInfo != null ? displayInfo.getNetworkType() : dataType;
        int override = displayInfo != null
                ? displayInfo.getOverrideNetworkType()
                : TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE;

        if (wifiConnected && (!inService
                || netType == TelephonyManager.NETWORK_TYPE_UNKNOWN)) {
            s.verdict = "Wi-Fi (cellular idle)";
            s.evidence.add("Wi-Fi is connected and cellular data is idle.");
        } else if (!inService
                && netType == TelephonyManager.NETWORK_TYPE_UNKNOWN
                && !facts.anyServing()) {
            s.verdict = "No service";
            s.evidence.add("The modem reports no service and no serving cell.");
        } else if (override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA) {
            s.verdict = "5G NSA";
            s.evidence.add("Display info: " + networkTypeName(netType)
                    + ", override NR_NSA — the carrier is presenting this "
                    + "connection as non-standalone 5G.");
        } else if (override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED) {
            // v1.7: the headline makes the same call as the Data
            // network row. The override alone proves neither flavour,
            // but the serving pattern can separate them (nrHeadline
            // applies the row's own tests); when it can't, the
            // headline stays "5G", exactly as the row does.
            s.verdict = nrHeadline(facts);
            s.evidence.add("Display info: " + networkTypeName(netType)
                    + ", override NR_ADVANCED (marketed as 5G Advanced / UW) — "
                    + "the override alone does not prove standalone.");
            applyCellPatternEvidence(s, facts, netType);
        } else if (override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO
                || override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA) {
            s.verdict = "LTE-Advanced";
            s.evidence.add("Display info: LTE with carrier aggregation "
                    + "(override " + overrideName(override) + ").");
        } else if (netType == TelephonyManager.NETWORK_TYPE_NR) {
            // No NSA override. Let the cell pattern speak — with the
            // same tests, in the same order, as nrHeadline() and the
            // Data network row (v1.7): the NSA test is nrLegPresent(),
            // not the registration-based nrConnected this branch used
            // through v1.6, so headline and row cannot disagree.
            if (facts.lteServing && facts.nrLegPresent()) {
                s.verdict = "5G NSA";
                s.evidence.add("Display info: NR, no NSA override, BUT the "
                        + "serving pattern is an LTE anchor with an NR leg — "
                        + "the NSA pattern.");
            } else if (facts.nrServing && !facts.lteServing) {
                s.verdict = "5G SA";
                s.evidence.add("Display info: NR, no NSA override, and the "
                        + "only serving cell is NR — no LTE anchor.");
            } else {
                s.verdict = "5G";
                s.evidence.add("Display info: NR with no NSA override. Cell "
                        + "details are not available to confirm the anchor, "
                        + "so the mode stays undetermined rather than guessed.");
            }
            applyCellPatternEvidence(s, facts, netType);
        } else if (netType == TelephonyManager.NETWORK_TYPE_LTE) {
            if (facts.nrLegPresent()) {
                // LTE is the registered data type but an NR leg is in
                // the serving pattern: classic NSA where display info
                // lags. v1.7: the leg test is nrLegPresent(), the same
                // one the Data network row has used since v1.6 — this
                // branch stayed on nrConnected through v1.6, so the
                // headline could still say "LTE" in the state where
                // the row already said "5G NSA".
                s.verdict = "5G NSA";
                s.evidence.add("Data network is LTE-anchored with an NR leg "
                        + "connected — the NSA pattern.");
            } else {
                s.verdict = "LTE";
                s.evidence.add("Display info: LTE, no NR leg connected.");
            }
            applyCellPatternEvidence(s, facts, netType);
        } else if (netType == TelephonyManager.NETWORK_TYPE_UNKNOWN) {
            s.verdict = inService ? "5G" : "No service";
            s.evidence.add(inService
                    ? "The modem is in service but is not reporting a network "
                    + "type right now."
                    : "The modem reports no service.");
        } else {
            s.verdict = networkTypeName(netType);
            s.evidence.add("Display info: " + networkTypeName(netType) + ".");
        }

        // ---- Detail rows -------------------------------------------------
        String operator = safe(tm::getNetworkOperatorName);
        String simOperator = safe(tm::getSimOperatorName);
        if (notEmpty(operator)) s.rows.add(new Row("Carrier", operator));
        if (notEmpty(simOperator) && !simOperator.equals(operator)) {
            s.rows.add(new Row("SIM operator", simOperator));
        }
        s.rows.add(new Row("Roaming", tm.isNetworkRoaming() ? "Yes" : "No"));
        // v1.5: the Data network row shows the connection as it actually
        // is (5G SA / 5G NSA / 5G), not the raw reported data type —
        // under NSA getDataNetworkType() returns LTE because the LTE
        // anchor is the registered bearer, which is how Chris's phone
        // could show "Data network: LTE" with an NR n77 leg connected.
        s.dataText = dataNetworkLabel(dataType, netType, override, facts);
        if (dataType != TelephonyManager.NETWORK_TYPE_UNKNOWN) {
            s.rows.add(new Row("Data network", s.dataText));
        }
        if (voiceType != TelephonyManager.NETWORK_TYPE_UNKNOWN) {
            s.rows.add(new Row("Voice network", networkTypeName(voiceType)));
        }
        if (displayInfo != null) {
            s.rows.add(new Row("Display info",
                    networkTypeName(displayInfo.getNetworkType())
                            + " · override " + overrideName(displayInfo.getOverrideNetworkType())));
        }

        if (facts.nr != null) {
            CellIdentityNr id = (CellIdentityNr) facts.nr.getCellIdentity();
            CellSignalStrengthNr sig = (CellSignalStrengthNr) facts.nr.getCellSignalStrength();
            String bands = nrBands(id);
            if (bands != null) s.rows.add(new Row("NR band", bands));
            if (ok(id.getNrarfcn())) s.rows.add(new Row("NR-ARFCN", String.valueOf(id.getNrarfcn())));
            if (ok(id.getPci())) s.rows.add(new Row("NR PCI", String.valueOf(id.getPci())));
            if (ok(id.getTac())) s.rows.add(new Row("NR TAC", String.valueOf(id.getTac())));
            if (ok(sig.getSsRsrp())) s.rows.add(new Row("SS-RSRP", sig.getSsRsrp() + " dBm"));
            if (ok(sig.getSsRsrq())) s.rows.add(new Row("SS-RSRQ", sig.getSsRsrq() + " dB"));
            if (ok(sig.getSsSinr())) s.rows.add(new Row("SS-SINR", sig.getSsSinr() + " dB"));
        }
        if (facts.lte != null) {
            CellIdentityLte id = (CellIdentityLte) facts.lte.getCellIdentity();
            CellSignalStrengthLte sig = (CellSignalStrengthLte) facts.lte.getCellSignalStrength();
            String band = lteBandLabel(id.getEarfcn());
            s.rows.add(new Row(facts.lteServing && facts.nrConnected
                            ? "LTE anchor band" : "LTE band",
                    band != null ? band : "EARFCN " + id.getEarfcn()));
            if (ok(id.getEarfcn())) s.rows.add(new Row("EARFCN", String.valueOf(id.getEarfcn())));
            if (ok(id.getPci())) s.rows.add(new Row("LTE PCI", String.valueOf(id.getPci())));
            if (ok(sig.getRsrp())) s.rows.add(new Row("RSRP", sig.getRsrp() + " dBm"));
            if (ok(sig.getRsrq())) s.rows.add(new Row("RSRQ", sig.getRsrq() + " dB"));
            if (ok(sig.getRssi())) s.rows.add(new Row("RSSI", sig.getRssi() + " dBm"));
        }

        int level = -1;
        if (signalStrength != null) {
            try {
                level = signalStrength.getLevel();
            } catch (RuntimeException ignored) {
            }
        }
        if (level < 0 && facts.nr != null) level = ((CellSignalStrengthNr) facts.nr.getCellSignalStrength()).getLevel();
        if (level < 0 && facts.lte != null) level = ((CellSignalStrengthLte) facts.lte.getCellSignalStrength()).getLevel();
        if (level >= 0) {
            s.rows.add(new Row("Signal level", level + " of 4 (" + levelName(level) + ")"));
            s.signalText = "Signal: " + levelName(level) + " (" + level + "/4)";
        }

        addWifiRows(s, wifi);

        // ---- Limitation note ---------------------------------------------
        if (!s.hasLocationPermission) {
            s.note = "Location permission is off, so Android hides the cell "
                    + "bands and signal numbers. The verdict above still uses "
                    + "the network/display info. Grant Location to see bands.";
        } else if (!locationEnabled(ctx)) {
            s.note = "Location services are off, so Android returns no cell "
                    + "details (bands, PCI, RSRP). The verdict still uses the "
                    + "network/display info; turn Location on for full detail.";
        } else if (cells != null && cells.isEmpty()) {
            s.note = "Android returned no cell info on the last read — some "
                    + "carriers/devices throttle it. The verdict uses the "
                    + "network/display info; tap Refresh to try again.";
        }

        // ---- Widget one-liners ----------------------------------------------
        s.carrierText = notEmpty(operator) ? operator : "";
        if (facts.nr != null) {
            String bands = nrBands((CellIdentityNr) facts.nr.getCellIdentity());
            s.bandText = bands != null ? bands : "5G NR";
        } else if (facts.lte != null) {
            String band = lteBandLabel(((CellIdentityLte) facts.lte.getCellIdentity()).getEarfcn());
            s.bandText = band != null ? band
                    : "LTE · EARFCN " + ((CellIdentityLte) facts.lte.getCellIdentity()).getEarfcn();
        }
        if (s.signalText.isEmpty() && wifiConnected && s.wifiText.isEmpty()) {
            // Only when the v1.2 Wi-Fi one-liner has nothing to say.
            s.signalText = "Wi-Fi connected";
        }
    }

    /**
     * v1.7: the headline flavour for an NR-involved state whose
     * display branch does not split the flavours itself (the
     * NR_ADVANCED override branch). Applies exactly the pattern tests
     * dataNetworkLabel() applies — LTE anchor serving with an NR leg
     * present is NSA; NR serving with no LTE anchor is SA; anything
     * less determined stays "5G" — so the headline, and with it the
     * widget and the watcher notification (both render the verdict),
     * make the same call as the Data network row. The NR and LTE
     * verdict branches in fill() apply these same tests inline, in
     * the same order, next to their own evidence lines.
     */
    private static String nrHeadline(CellFacts f) {
        if (f.lteServing && f.nrLegPresent()) return "5G NSA";
        if (f.nrServing && !f.lteServing) return "5G SA";
        return "5G";
    }

    /**
     * v1.5: the "Data network" label, derived from the same signals as
     * the verdict (display-info type + override + serving-cell pattern),
     * so the detail row names the connection the phone is actually
     * using:
     *   - NR serving alone (no LTE anchor)        -> "5G SA"
     *   - LTE anchor with an NR leg (EN-DC)       -> "5G NSA"
     *     (includes the case where the raw data type reports LTE —
     *     the registered bearer under NSA — with an NR leg connected,
     *     and the explicit NR_NSA override)
     *   - NR present, SA/NSA not separable        -> "5G"
     *   - anything else                           -> the raw type's name
     *     ("LTE" stays "LTE"; legacy types keep their existing labels)
     * Same honesty rule as the verdict: when the signals cannot
     * separate SA from NSA, the label says "5G", never a guess.
     *
     * v1.6: "NR leg connected" in these branches means
     * CellFacts.nrLegPresent() — an NR cell present in the serving
     * pattern, the same determination behind the "Serving:" evidence
     * line — NOT CellFacts.nrConnected (registered / serving-status
     * based). On Chris's Samsung the EN-DC leg is delivered
     * unregistered with an unreported connection status, so
     * nrConnected stayed false in the exact state v1.5 was built for
     * and the LTE branch fell back to the raw "LTE".
     */
    private static String dataNetworkLabel(int dataType, int netType,
                                           int override, CellFacts f) {
        if (override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA) {
            return "5G NSA";
        }
        if (netType == TelephonyManager.NETWORK_TYPE_NR) {
            if (f.lteServing && f.nrLegPresent()) return "5G NSA";
            if (f.nrServing && !f.lteServing) return "5G SA";
            return "5G";
        }
        if (netType == TelephonyManager.NETWORK_TYPE_LTE) {
            // LTE-anchored with an NR leg connected is NSA, even though
            // the raw data type reads LTE (Chris's Dec 28 screenshot).
            // v1.6: the leg test is nrLegPresent() — the serving
            // pattern's own determination, the one the "Serving:" line
            // prints — not nrConnected. On Chris's phone the EN-DC leg
            // arrives unregistered with an unreported connection
            // status, so nrConnected never fired and v1.5 fell through
            // to the raw "LTE" here (and the NR_ADVANCED fallback
            // branch below was unreachable: this branch returns first).
            if (f.nrLegPresent()) return "5G NSA";
            return networkTypeName(dataType);
        }
        if (override == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED
                || dataType == TelephonyManager.NETWORK_TYPE_NR) {
            // NR is in play but the display type took another branch
            // (e.g. widget reads, where netType mirrors the data type):
            // let the cell pattern separate SA from NSA if it can.
            if (f.lteServing && f.nrLegPresent()) return "5G NSA";
            if (f.nrServing && !f.lteServing) return "5G SA";
            if (f.nrLegPresent()) return "5G";
            return networkTypeName(dataType);
        }
        return networkTypeName(dataType);
    }

    private static void applyCellPatternEvidence(Snapshot s, CellFacts f, int netType) {
        if (f.nr != null && f.lte != null) {
            s.evidence.add("Serving: " + describeLte(f.lte) + " anchor + "
                    + describeNr(f.nr) + " leg connected.");
        } else if (f.nr != null) {
            s.evidence.add("Serving: " + describeNr(f.nr) + " only — no LTE anchor seen.");
        } else if (f.lte != null) {
            s.evidence.add("Serving: " + describeLte(f.lte) + ".");
        }
    }

    private static String describeNr(CellInfoNr nr) {
        String bands = nrBands((CellIdentityNr) nr.getCellIdentity());
        return "NR " + (bands != null ? bands : "(band n/a)");
    }

    private static String describeLte(CellInfoLte lte) {
        String band = lteBandLabel(((CellIdentityLte) lte.getCellIdentity()).getEarfcn());
        return "LTE " + (band != null ? band : "EARFCN " + ((CellIdentityLte) lte.getCellIdentity()).getEarfcn());
    }

    // ------------------------------------------------------------------
    // Cell facts
    // ------------------------------------------------------------------

    private static final class CellFacts {
        CellInfoNr nr;          // best NR cell (serving preferred)
        CellInfoLte lte;        // best LTE cell (serving preferred)
        boolean nrServing;
        boolean nrConnected;
        boolean lteServing;

        boolean anyServing() {
            return nrServing || lteServing;
        }

        /**
         * v1.6: the NR leg as the serving pattern itself shows it —
         * an NR cell present in the pattern. This is the same test
         * applyCellPatternEvidence() uses when it prints "NR … leg
         * connected", and it is NOT the same as nrConnected: on some
         * devices (Chris's Samsung, Dec 28, 2026) the EN-DC NR leg is
         * delivered present but unregistered, with a connection status
         * that is neither PRIMARY_SERVING nor SECONDARY_SERVING, so
         * nrConnected stays false while the leg is up and carrying
         * traffic. v1.5's Data network label keyed on nrConnected and
         * fell back to the raw "LTE" for exactly that state, while the
         * Serving line — keyed on presence — said the leg was
         * connected. Pattern descriptions (the Data network label) use
         * this test, so the label and the Serving line can never
         * disagree again.
         */
        boolean nrLegPresent() {
            return nr != null;
        }

        void absorb(List<CellInfo> cells) {
            for (CellInfo ci : cells) {
                if (ci instanceof CellInfoNr) {
                    CellInfoNr n = (CellInfoNr) ci;
                    boolean serving = n.isRegistered()
                            || n.getCellConnectionStatus() == CellInfo.CONNECTION_PRIMARY_SERVING
                            || n.getCellConnectionStatus() == CellInfo.CONNECTION_SECONDARY_SERVING;
                    if (serving) nrConnected = true;
                    if (n.isRegistered()
                            || n.getCellConnectionStatus() == CellInfo.CONNECTION_PRIMARY_SERVING) {
                        nrServing = true;
                    }
                    if (nr == null || (serving && !nrWasServing(nr))) nr = n;
                } else if (ci instanceof CellInfoLte) {
                    CellInfoLte l = (CellInfoLte) ci;
                    boolean serving = l.isRegistered()
                            || l.getCellConnectionStatus() == CellInfo.CONNECTION_PRIMARY_SERVING;
                    if (serving) lteServing = true;
                    if (lte == null || (serving && !lteWasServing(lte))) lte = l;
                }
            }
        }

        private boolean nrWasServing(CellInfoNr n) {
            return n.isRegistered()
                    || n.getCellConnectionStatus() == CellInfo.CONNECTION_PRIMARY_SERVING
                    || n.getCellConnectionStatus() == CellInfo.CONNECTION_SECONDARY_SERVING;
        }

        private boolean lteWasServing(CellInfoLte l) {
            return l.isRegistered()
                    || l.getCellConnectionStatus() == CellInfo.CONNECTION_PRIMARY_SERVING;
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private interface Getter {
        String get();
    }

    private static String safe(Getter g) {
        try {
            return g.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean notEmpty(String v) {
        return v != null && !v.trim().isEmpty();
    }

    /** CellInfo uses Integer.MAX_VALUE for "unavailable". */
    private static boolean ok(int v) {
        return v != Integer.MAX_VALUE && v != Integer.MIN_VALUE;
    }

    private static boolean locationEnabled(Context ctx) {
        try {
            LocationManager lm =
                    (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
            return lm != null && lm.isLocationEnabled();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * v1.2 Wi-Fi detail rows, plus the widget/notification one-liner
     * (Snapshot.wifiText). Only facts the phone actually reported get a
     * row; a system-redacted SSID is labelled, never blank or guessed.
     * When Wi-Fi is off or unassociated the section still says so
     * plainly, in a single row.
     */
    private static void addWifiRows(Snapshot s, WifiState.Facts wf) {
        if (wf == null) return;
        s.wifiText = wf.summary;
        if (!wf.connected) {
            s.rows.add(new Row("Wi-Fi", wf.enabled ? "On · not connected" : "Off"));
            return;
        }
        s.rows.add(new Row("Wi-Fi network",
                wf.ssid != null ? wf.ssid : "SSID unavailable (system-redacted)"));
        if (wf.band != null) {
            StringBuilder b = new StringBuilder(wf.band);
            if (wf.channel != null) b.append(" · channel ").append(wf.channel);
            if (wf.frequencyMhz > 0) b.append(" · ").append(wf.frequencyMhz).append(" MHz");
            s.rows.add(new Row("Wi-Fi band", b.toString()));
        } else if (wf.frequencyMhz > 0) {
            s.rows.add(new Row("Wi-Fi frequency", wf.frequencyMhz + " MHz"));
        }
        if (wf.rssi != Integer.MIN_VALUE || wf.level >= 0) {
            StringBuilder v = new StringBuilder();
            if (wf.rssi != Integer.MIN_VALUE) v.append(wf.rssi).append(" dBm");
            if (wf.level >= 0) {
                if (v.length() > 0) v.append(" · ");
                v.append(levelName(wf.level))
                        .append(" (").append(wf.level).append("/4)");
            }
            s.rows.add(new Row("Wi-Fi signal", v.toString()));
        }
        String link = wifiLinkText(wf);
        if (link != null) s.rows.add(new Row("Wi-Fi link speed", link));
        if (wf.standard != null) s.rows.add(new Row("Wi-Fi standard", wf.standard));
    }

    private static String wifiLinkText(WifiState.Facts wf) {
        boolean tx = wf.txLinkMbps > 0;
        boolean rx = wf.rxLinkMbps > 0;
        if (tx && rx) {
            return wf.txLinkMbps == wf.rxLinkMbps
                    ? wf.txLinkMbps + " Mbps"
                    : "Tx " + wf.txLinkMbps + " Mbps · Rx " + wf.rxLinkMbps + " Mbps";
        }
        if (tx) return "Tx " + wf.txLinkMbps + " Mbps";
        if (rx) return "Rx " + wf.rxLinkMbps + " Mbps";
        if (wf.linkMbps > 0) return wf.linkMbps + " Mbps";
        return null;
    }

    private static String nrBands(CellIdentityNr id) {
        try {
            int[] bands = id.getBands();
            if (bands == null || bands.length == 0) return null;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < bands.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append('n').append(bands[i]);
            }
            return sb.toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * DL EARFCN → LTE band for the bands that matter here (Verizon's
     * 2/4/5/13/66 first, plus common neighbours). Returns null when the
     * EARFCN falls outside the mapped ranges — the raw EARFCN is shown
     * instead of a guess.
     */
    static String lteBandLabel(int earfcn) {
        if (!ok(earfcn) || earfcn < 0) return null;
        int[][] ranges = {
                {0, 599, 1}, {600, 1199, 2}, {1200, 1949, 3}, {1950, 2399, 4},
                {2400, 2649, 5}, {2650, 2749, 53}, {2750, 3449, 7},
                {3450, 3799, 22}, {3800, 4149, 42}, {4150, 4749, 43},
                {4750, 4949, 44}, {5010, 5179, 12}, {5180, 5279, 13},
                {5280, 5379, 14}, {5730, 5849, 17}, {6150, 6449, 20},
                {6600, 7399, 25}, {8040, 8689, 25}, {8690, 9039, 26},
                {9040, 9599, 27}, {9770, 9869, 30}, {9870, 9919, 31},
                {39650, 41589, 41}, {46790, 54539, 46}, {55240, 56709, 48},
                {66436, 67335, 66}, {67336, 68585, 70}, {68586, 68935, 71},
        };
        for (int[] r : ranges) {
            if (earfcn >= r[0] && earfcn <= r[1]) return "B" + r[2];
        }
        return null;
    }

    static String levelName(int level) {
        switch (level) {
            case 0: return "Poor";
            case 1: return "Fair";
            case 2: return "Good";
            case 3: return "Great";
            case 4: return "Excellent";
            default: return "Unknown";
        }
    }

    static String overrideName(int override) {
        switch (override) {
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE: return "NONE";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA: return "LTE_CA";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO: return "LTE_ADVANCED_PRO";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA: return "NR_NSA";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED: return "NR_ADVANCED";
            default: return "UNKNOWN(" + override + ")";
        }
    }

    static String networkTypeName(int t) {
        switch (t) {
            case TelephonyManager.NETWORK_TYPE_UNKNOWN: return "Unknown";
            case TelephonyManager.NETWORK_TYPE_GPRS: return "GPRS (2G)";
            case TelephonyManager.NETWORK_TYPE_EDGE: return "EDGE (2G)";
            case TelephonyManager.NETWORK_TYPE_UMTS: return "UMTS (3G)";
            case TelephonyManager.NETWORK_TYPE_CDMA: return "CDMA (3G)";
            case TelephonyManager.NETWORK_TYPE_EVDO_0: return "EVDO rev.0 (3G)";
            case TelephonyManager.NETWORK_TYPE_EVDO_A: return "EVDO rev.A (3G)";
            case TelephonyManager.NETWORK_TYPE_1xRTT: return "1xRTT (3G)";
            case TelephonyManager.NETWORK_TYPE_HSDPA: return "HSDPA (3G)";
            case TelephonyManager.NETWORK_TYPE_HSUPA: return "HSUPA (3G)";
            case TelephonyManager.NETWORK_TYPE_HSPA: return "HSPA (3G)";
            case TelephonyManager.NETWORK_TYPE_IDEN: return "iDEN";
            case TelephonyManager.NETWORK_TYPE_EVDO_B: return "EVDO rev.B (3G)";
            case TelephonyManager.NETWORK_TYPE_LTE: return "LTE";
            case TelephonyManager.NETWORK_TYPE_EHRPD: return "eHRPD";
            case TelephonyManager.NETWORK_TYPE_HSPAP: return "HSPA+ (3G)";
            case TelephonyManager.NETWORK_TYPE_GSM: return "GSM (2G)";
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA: return "TD-SCDMA (3G)";
            case TelephonyManager.NETWORK_TYPE_IWLAN: return "IWLAN (Wi-Fi)";
            case TelephonyManager.NETWORK_TYPE_NR: return "NR (5G)";
            default: return "Type " + t;
        }
    }
}
