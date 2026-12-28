package com.dewitt.signalcheck;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.TransportInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Live Wi-Fi state for Signal Check (v1.2), read the modern way.
 *
 * Since Android 12, WifiManager.getConnectionInfo() hands ordinary apps
 * a redacted WifiInfo (SSID "<unknown ssid>", no BSSID) unless the app
 * goes through the sanctioned route: a ConnectivityManager
 * NetworkCallback registered with FLAG_INCLUDE_LOCATION_INFO, whose
 * NetworkCapabilities carry the unredacted WifiInfo as transport info.
 * That route needs ACCESS_FINE_LOCATION (which Signal Check already
 * holds for cell info) — deliberately NOT NEARBY_WIFI_DEVICES, which
 * exists for device discovery, not for reading your own connection.
 *
 * This class registers that callback once per process and keeps the
 * latest WifiInfo. current() prefers the callback's info and falls back
 * to WifiManager.getConnectionInfo() (still functional on many builds,
 * and the only source in a cold widget process where the callback has
 * not delivered yet). Everything is best-effort and labelled honestly:
 * a redacted SSID is reported as system-redacted, never guessed.
 *
 * ACCESS_WIFI_STATE (a normal, install-time permission) covers the
 * WifiManager calls (isWifiEnabled / getConnectionInfo).
 */
public final class WifiState {

    /** Notified (on the main thread) whenever the Wi-Fi state changes. */
    public interface Listener {
        void onWifiChanged();
    }

    public static final class Facts {
        public boolean enabled;          // Wi-Fi radio on
        public boolean connected;        // associated with a network
        public String ssid;              // null when unknown/redacted
        public boolean ssidRedacted;     // connected but SSID hidden by the OS
        public int frequencyMhz = -1;
        public String band;              // "2.4 GHz" / "5 GHz" / "6 GHz", or null
        public Integer channel;          // derived only when unambiguous
        public int rssi = Integer.MIN_VALUE;
        public int level = -1;           // 0..4, or -1
        public int txLinkMbps = -1;
        public int rxLinkMbps = -1;
        public int linkMbps = -1;
        public String standard;          // "Wi-Fi 6 (802.11ax)" etc., or null
        /** Compact one-liner for the widget / watcher notification. */
        public String summary = "";
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS =
            new CopyOnWriteArrayList<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static boolean registered;
    private static ConnectivityManager callbackCm;
    private static ConnectivityManager.NetworkCallback callback;
    private static volatile WifiInfo callbackInfo;
    private static volatile boolean callbackNetworkPresent;

    private WifiState() {
    }

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    private static void notifyListeners() {
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                try {
                    l.onWifiChanged();
                } catch (RuntimeException ignored) {
                    // One bad listener must not break the others.
                }
            }
        });
    }

    /**
     * Register the location-flagged Wi-Fi NetworkCallback once per
     * process. Safe to call repeatedly and from any context.
     */
    public static synchronized void ensureRegistered(Context ctx) {
        if (registered) return;
        register(ctx);
    }

    /**
     * Force a fresh registration — needed after Location permission is
     * granted, because a callback registered before the grant keeps
     * receiving redacted transport info.
     */
    public static synchronized void reregister(Context ctx) {
        if (registered && callbackCm != null && callback != null) {
            try {
                callbackCm.unregisterNetworkCallback(callback);
            } catch (RuntimeException ignored) {
            }
            registered = false;
            callbackInfo = null;
            callbackNetworkPresent = false;
        }
        register(ctx);
    }

    private static ConnectivityManager.NetworkCallback newCallback(int flags) {
        return new ConnectivityManager.NetworkCallback(flags) {
            @Override
            public void onAvailable(Network network) {
                callbackNetworkPresent = true;
                notifyListeners();
            }

            @Override
            public void onCapabilitiesChanged(
                    Network network, NetworkCapabilities caps) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    callbackNetworkPresent = true;
                    TransportInfo ti = caps.getTransportInfo();
                    if (ti instanceof WifiInfo) {
                        callbackInfo = (WifiInfo) ti;
                    }
                }
                notifyListeners();
            }

            @Override
            public void onLost(Network network) {
                callbackNetworkPresent = false;
                callbackInfo = null;
                notifyListeners();
            }
        };
    }

    private static void register(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getApplicationContext()
                    .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            NetworkRequest request = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build();
            // FLAG_INCLUDE_LOCATION_INFO goes in the NetworkCallback
            // constructor (API 31+) — it is what makes the transport
            // info arrive unredacted. If that constructor is somehow
            // unavailable, fall back to a plain callback: capabilities
            // still flow, the SSID just stays redacted and is labelled
            // as such.
            ConnectivityManager.NetworkCallback cb;
            try {
                cb = newCallback(
                        ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO);
            } catch (RuntimeException | LinkageError e) {
                cb = newCallback(0);
            }
            cm.registerNetworkCallback(request, cb, MAIN);
            callbackCm = cm;
            callback = cb;
            registered = true;
        } catch (RuntimeException ignored) {
            // Wi-Fi detail is best-effort; current() still has the
            // WifiManager fallback.
            registered = false;
        }
    }

    // ------------------------------------------------------------------
    // Reading
    // ------------------------------------------------------------------

    public static Facts current(Context ctx) {
        ensureRegistered(ctx);
        Facts f = new Facts();
        WifiManager wm = null;
        try {
            wm = (WifiManager) ctx.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
        } catch (RuntimeException ignored) {
        }
        if (wm != null) {
            try {
                f.enabled = wm.isWifiEnabled();
            } catch (RuntimeException ignored) {
            }
        }

        WifiInfo wi = pickInfo(wm);
        if (wi == null) {
            // No WifiInfo at all: fall back to the transport-level fact.
            f.connected = callbackNetworkPresent;
            if (f.connected) f.summary = "Wi-Fi connected";
            return f;
        }

        try {
            f.connected = wi.getNetworkId() != -1 || callbackNetworkPresent;
        } catch (RuntimeException ignored) {
            f.connected = callbackNetworkPresent;
        }
        if (!f.connected) return f;

        String rawSsid = null;
        try {
            rawSsid = wi.getSSID();
        } catch (RuntimeException ignored) {
        }
        f.ssid = cleanSsid(rawSsid);
        f.ssidRedacted = f.ssid == null;

        try {
            f.frequencyMhz = wi.getFrequency();
        } catch (RuntimeException ignored) {
        }
        f.band = bandFor(f.frequencyMhz);
        f.channel = channelFor(f.frequencyMhz);

        try {
            int r = wi.getRssi();
            if (r != -127 && r != Integer.MAX_VALUE) f.rssi = r;
        } catch (RuntimeException ignored) {
        }
        if (f.rssi != Integer.MIN_VALUE && wm != null) {
            try {
                // Two-arg form: deterministic 0..4 scale matching the
                // cellular level names. (Deprecated in API 34 in favour
                // of a per-device scale; still functional.)
                f.level = WifiManager.calculateSignalLevel(f.rssi, 5);
            } catch (RuntimeException ignored) {
            }
        }

        try {
            f.txLinkMbps = wi.getTxLinkSpeedMbps();
        } catch (RuntimeException ignored) {
        }
        try {
            f.rxLinkMbps = wi.getRxLinkSpeedMbps();
        } catch (RuntimeException ignored) {
        }
        try {
            f.linkMbps = wi.getLinkSpeed();
        } catch (RuntimeException ignored) {
        }
        try {
            f.standard = standardName(wi.getWifiStandard());
        } catch (RuntimeException ignored) {
        }

        f.summary = buildSummary(f);
        return f;
    }

    private static WifiInfo pickInfo(WifiManager wm) {
        WifiInfo fromCallback = callbackInfo;
        if (fromCallback != null) {
            try {
                if (fromCallback.getNetworkId() != -1
                        || fromCallback.getFrequency() > 0) {
                    return fromCallback;
                }
            } catch (RuntimeException ignored) {
                return fromCallback;
            }
        }
        if (wm != null) {
            try {
                WifiInfo legacy = wm.getConnectionInfo();
                if (legacy != null) return legacy;
            } catch (RuntimeException ignored) {
                // ACCESS_WIFI_STATE missing or OEM restriction.
            }
        }
        return fromCallback;
    }

    private static String buildSummary(Facts f) {
        if (!f.connected) return "";
        StringBuilder sb = new StringBuilder("Wi-Fi");
        if (f.ssid != null) sb.append(' ').append(f.ssid);
        if (f.band != null) sb.append(" · ").append(f.band);
        if (f.level >= 0) {
            sb.append(" · ").append(SignalReader.levelName(f.level));
        } else if (f.rssi != Integer.MIN_VALUE) {
            sb.append(" · ").append(f.rssi).append(" dBm");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Frequency mapping — only where the standard channel plan is
    // unambiguous; otherwise the channel stays unknown rather than
    // guessed.
    // ------------------------------------------------------------------

    static String bandFor(int freqMhz) {
        if (freqMhz <= 0) return null;
        if (freqMhz < 4900) return "2.4 GHz";
        if (freqMhz < 5945) return "5 GHz";
        return "6 GHz";
    }

    static Integer channelFor(int freqMhz) {
        if (freqMhz <= 0) return null;
        if (freqMhz >= 2412 && freqMhz <= 2472 && (freqMhz - 2412) % 5 == 0) {
            return (freqMhz - 2412) / 5 + 1;              // 2.4 GHz ch 1–13
        }
        if (freqMhz == 2484) return 14;                   // 2.4 GHz ch 14
        if (freqMhz >= 4900 && freqMhz < 5945 && (freqMhz - 5000) % 5 == 0) {
            int ch = (freqMhz - 5000) / 5;                // 5 GHz plan
            return (ch >= 32 && ch <= 177) ? ch : null;
        }
        if (freqMhz >= 5955 && (freqMhz - 5955) % 5 == 0) {
            int ch = (freqMhz - 5955) / 5 + 1;            // 6 GHz plan
            return (ch >= 1 && ch <= 233) ? ch : null;
        }
        return null;
    }

    static String standardName(int standard) {
        // Documented WifiInfo.getWifiStandard() values (the named
        // WIFI_STANDARD_* constants are stripped from the SDK stub jar,
        // so the values are matched directly): 0 UNKNOWN, 1 LEGACY,
        // 4 = 802.11n, 5 = 802.11ac, 6 = 802.11ax, 7 = 802.11ad,
        // 8 = 802.11be.
        switch (standard) {
            case 1: return "Legacy (802.11a/b/g)";
            case 4: return "Wi-Fi 4 (802.11n)";
            case 5: return "Wi-Fi 5 (802.11ac)";
            case 6: return "Wi-Fi 6 (802.11ax)";
            case 7: return "WiGig (802.11ad)";
            case 8: return "Wi-Fi 7 (802.11be)";
            default: return null; // UNKNOWN or unreported — omit the row
        }
    }

    /** Strip the quotes Android wraps SSIDs in; map redaction to null. */
    private static String cleanSsid(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);
        }
        if (s.isEmpty() || "<unknown ssid>".equals(s)) return null;
        return s;
    }
}
