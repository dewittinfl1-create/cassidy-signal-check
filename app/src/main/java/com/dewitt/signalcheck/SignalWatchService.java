package com.dewitt.signalcheck;

import android.app.AlarmManager;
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
import android.os.SystemClock;
import android.telephony.CellInfo;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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
 *
 * v1.9 — shade notification must not go stale (Chris's device
 * report, Dec 28, 2026, on v1.8): the notification in the shade
 * kept showing old values; swiping down to look at it did not
 * update it; only tapping it (opening the app) revealed the new
 * state. Root cause: this service repainted ONLY from its
 * TelephonyCallback, and every evaluate() input was a
 * callback-cached field (lastDisplayInfo / lastSignalStrength /
 * lastCells). Android throttles telephony-callback delivery to
 * background processes, and SignalReader.read() takes its live
 * getAllCellInfo() fallback only when the cells argument is null —
 * so after the first cell delivery the service never re-read
 * anything for the rest of the run, and during a callback drought
 * evaluate() never ran at all. The activity looks fresh by
 * contrast because it re-reads every 5 s while open, with a fresh
 * requestCellInfoUpdate each time. Fix: a 15-second self-refresh
 * tick (see TICK_MS) re-reads the cells synchronously and
 * re-evaluates while the watcher runs, bounding shade staleness
 * to one tick even if every callback is throttled; callbacks still
 * repaint the moment a real change arrives — the tick is a
 * staleness bound, not a debounce. The repaint key is also now
 * built from the full notification text itself, so any change to
 * any displayed character repaints.
 *
 * v2.0 — the v1.9 tick did not survive the idle phone (Chris's
 * device report, Dec 28, 2026, minutes after installing v1.9):
 * "It still did it — it showed 5G and then when I clicked on it
 * it opened the app and put 5G NSA, then I checked the
 * notification and it showed 5G NSA. So it's still not updating."
 * The shade sat at a stale plain "5G" while the phone sat idle;
 * opening the app flipped everything to "5G NSA" at once.
 * Diagnosis, traced through the v1.9 code — all three suspects
 * are one architecture flaw: EVERYTHING in the v1.9 service rode
 * the main looper, and its only synchronous re-read could not
 * cover display info.
 *   (a) The tick was a main-looper Handler.postDelayed.
 *       postDelayed is timed on SystemClock.uptimeMillis, which
 *       STOPS advancing while the CPU is suspended — on an idle,
 *       screen-off phone a 15 s delay stretches to many minutes
 *       of wall time; One UI's background deferral of a
 *       foreground-service process's main looper makes it worse.
 *       The TelephonyCallback was also registered with
 *       getMainExecutor(), so callback delivery stalled on the
 *       same looper. Foregrounding the app drained the looper
 *       and everything repainted at once — Chris's report,
 *       exactly.
 *   (b) Even when the tick fired, its only guaranteed-fresh
 *       input was the synchronous getAllCellInfo() cache. The
 *       verdict's SA/NSA distinction also needs the display
 *       info (the NR override), which has NO synchronous
 *       getter — it only ever arrives via DisplayInfoListener.
 *       requestCellInfoUpdate is asynchronous and platform
 *       rate-limited, and the tick evaluated synchronously with
 *       whatever the caches already held.
 *   (c) So evaluate() kept recomputing from callback-cached
 *       inputs that only mutate inside (stalled) callbacks; the
 *       key never changed and nothing repainted, indefinitely.
 * v2.0 mechanism:
 *   1. A dedicated single-thread ScheduledExecutorService (the
 *      "signal-watch" thread) owns ALL watcher work: the
 *      TelephonyCallback is registered with THIS executor (never
 *      the main looper), Wi-Fi events are posted to it, and every
 *      evaluate() runs on it, serialized. Nothing in the refresh
 *      path depends on the main looper being awake or drained.
 *   2. A refresh cycle every CYCLE_MS FORCES a fresh snapshot
 *      instead of waiting for deliveries: it re-registers the
 *      TelephonyCallback — registration makes the system deliver
 *      the CURRENT display info, service state, signal strength
 *      and cell info immediately, which is the only way to
 *      obtain a fresh TelephonyDisplayInfo — and calls
 *      requestCellInfoUpdate for a modem-fresh cell scan; a
 *      synchronous getAllCellInfo() floor read plus a forced
 *      evaluate() are queued behind those deliveries on the same
 *      thread, so every cycle completes with a repaint derived
 *      from a fresh read even if both async paths are throttled.
 *      Callbacks still repaint the instant a real change is
 *      delivered — the cycle is a staleness bound, not a
 *      debounce, exactly as before.
 *   3. An AlarmManager backstop covers the one thing a thread
 *      cannot do: wake a suspended CPU. A chained
 *      setAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP) alarm is
 *      armed BACKSTOP_MS out and re-armed after every completed
 *      cycle, so while the executor is healthy the alarm stays
 *      ~90 s in the future and effectively never fires (no extra
 *      wakeups); if the schedule itself stalls — frozen process,
 *      suspended CPU — the alarm fires, delivers ACTION_REFRESH
 *      to this service, and a cycle runs. It is deliberately NOT
 *      an exact alarm (those need SCHEDULE_EXACT_ALARM, a new
 *      permission) and there is deliberately NO wake lock
 *      (WAKE_LOCK would also be a new permission); in deep Doze
 *      the system may defer while-idle alarms to its ~9-minute
 *      per-app quota, which is the honest floor of what a
 *      permission-free design can promise — and the new Updated
 *      stamp (below) makes even that gap visible instead of
 *      silent. The alarm is cancelled in onDestroy, and an
 *      ACTION_REFRESH that arrives with the watcher disabled
 *      stops the service without painting anything, so a stopped
 *      watcher is never resurrected by it.
 *   4. The notification now carries an "Updated HH:MM:SS" stamp
 *      (sub-text, and a second line in the expanded BigText)
 *      showing when it last repainted from a fresh read; the
 *      widget carries a compact "as of h:mm a" line on the same
 *      cadence. A stale shade is now self-evident at a glance —
 *      and on Chris's phone it is the proof instrument for this
 *      fix: with the phone untouched for several minutes, the
 *      stamp must keep advancing on its own.
 *
 * v2.1 — the resurrected notification settled on stale text
 * (Chris's device report, Dec 28, 2026, isolated by his own
 * testing): "when I clear the notifications and it stays,
 * that's when it goes back to just showing 5G, when on the app
 * it's 5G NSA — so every time I clear the notifications and it
 * comes back, it's not updating." Two holes in the v2.0 code
 * composed into that frame:
 *   1. The reassert never forced fresh data. Its follow-up was
 *      registerCallbackIfPossible() — a no-op while the callback
 *      is still registered, and dismissal never unregisters it —
 *      plus an immediate evaluate() from the callback caches,
 *      with lastStateKey nulled so the cached verdict was
 *      force-repainted AND stamped with a fresh Updated time.
 *      No re-registration, no requestCellInfoUpdate: if the
 *      cache was behind the radio, the resurrection re-posted
 *      the cache and the follow-up evaluate certified it as
 *      fresh. Nothing in the path could ever correct it.
 *   2. The cache could be behind. The cycle's completing floor
 *      task was queued immediately behind the re-registration
 *      and requestCells() calls, but the re-registration's
 *      initial redelivery is posted to the watcher executor by
 *      the framework asynchronously — unordered against that
 *      floor task. When the floor won, its forced evaluate
 *      computed from the pre-redelivery display info and
 *      painted + fresh-stamped the old verdict (in the EN-DC
 *      state: plain "5G") into lastNotificationText — exactly
 *      the cache a later Clear all would resurrect.
 * v2.1 fix: ONE forced-snapshot routine (forceFreshSnapshot)
 * now serves the cycle, the backstop refresh and the reassert.
 * It always re-registers (never the no-op), always requests
 * cells, and its completing evaluate is scheduled
 * SNAPSHOT_SETTLE_MS out — behind the redelivery by
 * construction, with a synchronous cell re-read taken at
 * completion time. The reassert keeps its instant cached
 * re-post (foreground-service continuity; the OLD stamp stays
 * on it, honestly) and then drives the same snapshot, so the
 * corrected text and a truthful fresh stamp land within a
 * couple of seconds of the clear, every time. The revival
 * itself, the Stop guards, the backstop, the 30 s cycle and
 * the Updated stamp are all unchanged.
 *
 * v2.2 — the watcher computed a DIFFERENT verdict from the app
 * at the same moment (Chris's device report, Dec 28, 2026, two
 * screenshots in the same minute, on v2.1 — the app header
 * itself reads "v2.1"): the foreground app showed headline
 * "5G NSA" (display info LTE + override NR_ADVANCED; serving
 * LTE B2 anchor + NR n77 leg; Data network "5G NSA"), while
 * the watcher notification in the shade read "LTE". Not a
 * refresh-timing failure: the service's snapshot INPUTS
 * diverged from the activity's. Input-by-input comparison
 * against MainActivity — the canonical read path, whose
 * verdict is correct on this radio — found the service
 * feeding SignalReader.read() from sources the activity
 * never touches:
 *   1. WatchCallback implemented CellInfoListener and
 *      onCellInfoChanged wrote lastCells. MainActivity's
 *      callback has NO CellInfoListener. Those deliveries
 *      hand over the system's CACHED cell list — the same
 *      list getAllCellInfo() serves — not a fresh modem scan.
 *   2. forceFreshSnapshot's completing settle task REPLACED
 *      lastCells with a synchronous getAllCellInfo() read
 *      whenever it was non-empty, then force-evaluated — so
 *      every cycle's completing paint, the one carrying the
 *      freshest Updated stamp, was computed from the cached
 *      list even when requestCells() had delivered a fuller
 *      scan moments earlier; and onCellInfoChanged kept
 *      re-asserting the cache between cycles. The scan list
 *      could only win in the window between its delivery and
 *      the next cache write.
 * On Chris's Samsung the cached list omits the EN-DC NR leg:
 * the leg is present but UNREGISTERED (the v1.6-documented
 * device behaviour), and it is the modem-fresh
 * requestCellInfoUpdate scan — the activity's ONLY cell
 * source — that returns it (the app reads NR-ARFCN 647328 /
 * PCI 75 / SS-RSRP −96 off exactly that list). From the
 * cache, CellFacts never sees a CellInfoNr, so
 * nrLegPresent() is false: with display info current the
 * NR_ADVANCED branch's nrHeadline() floors the service at
 * "5G", and whenever the service's display-info input is
 * not the current NR_ADVANCED value at paint time, fill()
 * takes the LTE branch and the same missing leg drops the
 * verdict to "LTE" — the photographed frame — while the
 * activity, same fill(), same radio, takes the NR_ADVANCED
 * branch to nrHeadline with lteServing && nrLegPresent and
 * paints "5G NSA".
 * v2.2 fix — ONE canonical read path: the service now
 * obtains every input exactly as MainActivity does. The
 * listener set is identical (DisplayInfo, SignalStrengths,
 * ServiceState — CellInfoListener is GONE); the cell input
 * (lastScanCells) is written ONLY by requestCellInfoUpdate
 * deliveries, verbatim, exactly like the activity's
 * lastCells; the settle task no longer re-reads cells at
 * all — it completes the snapshot by evaluating the
 * delivered inputs, and if a scan delivery is throttled it
 * evaluates with the previous scan list, which is also what
 * the activity renders with between deliveries. No code
 * path in this service calls getAllCellInfo() anymore; the
 * only getAllCellInfo() left in the app is SignalReader's
 * null-cells fallback inside read(), which fires
 * identically for activity and service before the first
 * scan delivery lands. Verdict logic (SignalReader) is
 * untouched — the app proved it correct; the inputs were
 * the bug. The v2.0/v2.1 machinery — watcher thread, 30 s
 * forced cycle, AlarmManager backstop, clear-all revival
 * with its reassert fresh snapshot, the Updated stamp, the
 * full-text repaint key — is unchanged.
 *
 * v2.3 — the watcher still did not converge on its own (Chris's
 * device report, Dec 28, 2026, video at 4:11 PM ET, on v2.2 —
 * the app NOT opened before the shade check): the shade read
 * "5G · Signal: Fair (1/4)" — plain "5G", NO band text —
 * while the app, opened after, read "5G SA" off NR-only
 * serving (display NR + override NR_ADVANCED; NR-ARFCN
 * 653952, PCI 75, SS-RSRP −99 dBm; signal level 1 of 4 Fair
 * — the SAME level the notification showed, so both describe
 * the same moment). The v2.2 cell divergence is dead (the
 * shade never says "LTE" anymore); what remains is that the
 * app visit is still the healer: after he opens the app the
 * notification heals to "5G SA · n77", left alone it decays
 * back to the less-specific headline.
 * Diagnosis — the display-info input was audited first, as
 * the prime suspect, and is NOT convicted: registration site
 * and executor are registerCallbackIfPossible() with the
 * watcher thread (v2.0); the cycle's re-registration is a
 * real unregister+register (reregisterCallback, since v2.1),
 * and registration redelivery is the ONLY pull that exists
 * for TelephonyDisplayInfo — it has no synchronous getter —
 * so the service already exercises the platform maximum
 * every 30 s. And staleness there cannot produce the frame
 * anyway: traced through SignalReader.fill(), display
 * (LTE, NR_ADVANCED) — the pre-flip object — takes the
 * NR_ADVANCED branch to nrHeadline(), which never looks at
 * netType; with fresh NR-only serving cells it returns
 * "5G SA" even off the stale object. The photographed text
 * convicts a different input: NO band text means the paint
 * ran with facts.nr == null && facts.lte == null — an
 * effectively EMPTY cell input — under which (LTE, ADV),
 * (NR, ADV) and (NR, NONE) display info ALL yield plain
 * "5G", while the level stays right because SignalStrength
 * is not location-gated. Why the service's cell input is
 * empty in the background: cell info is location-gated data
 * (the manifest's ACCESS_FINE_LOCATION comment says the OS
 * returns an empty list without location permission), this
 * app holds fine location in foreground-only form (NO
 * ACCESS_BACKGROUND_LOCATION is declared), and on this
 * build a background reader is served EMPTY scan lists —
 * a redaction, provably not a measurement: fill() reads
 * getServiceState()/getDataNetworkType() synchronously and
 * the phone is in service, and an in-service phone has a
 * serving cell by definition. v2.2 then made it fatal:
 * requestCells()' onCellInfo assigned lastScanCells
 * UNCONDITIONALLY, so every empty background delivery
 * ERASED the last real scan, and every later cycle computed
 * from the erasure. Heal-on-open is the same mechanism with
 * the sign flipped: activity and service are ONE process
 * (no android:process in the manifest), so opening
 * MainActivity un-gates location-gated delivery process-
 * wide, the service's next scan lands real, and it paints
 * "5G SA · n77" — until the app closes, the process is
 * background again, and the next empty delivery erases it.
 * v2.3 fix — input integrity + completeness-aware painting
 * (this file + WatcherState's persisted last complete
 * paint; SignalReader and MainActivity untouched, verdict
 * rules unchanged):
 *   1. An empty (or null) scan delivery is NO DATA: it is
 *      ignored wholesale — it never overwrites lastScanCells
 *      and never triggers an evaluate. A non-empty delivery
 *      is stored verbatim and evaluates on arrival, exactly
 *      as before.
 *   2. evaluate() knows whether its snapshot is COMPLETE
 *      (a real scan list freshly delivered — see
 *      FRESH_SCAN_MS). A complete
 *      snapshot paints as always and is recorded (and
 *      persisted) as the last complete paint. A STARVED
 *      snapshot (cells empty) may NOT overwrite a complete
 *      paint younger than RETAIN_MS: the evaluate returns
 *      without repainting, so the shade keeps the last
 *      complete verdict with its true, visibly aging Updated
 *      stamp. Only when no complete paint exists, or it has
 *      expired, does a starved snapshot paint (fresh stamp;
 *      the rules' own undetermined "5G" is the honest output
 *      when nothing better has ever been read) — and it is
 *      never recorded as complete.
 *   3. The last complete paint is persisted (WatcherState)
 *      and seeded back in onCreate, so a process restart or
 *      a backstop revival resumes from it instead of from
 *      "Reading…".
 * Honest limit, stated plainly: the literal flip-with-the-
 * app-never-opened trace is NOT achievable on this platform
 * without ACCESS_BACKGROUND_LOCATION — a NEW permission,
 * out of bounds for this build: while the process stays
 * background, its scan deliveries are redactions, and every
 * SA path in fill() stands on facts.nrServing from a real
 * cell list. What v2.3 guarantees instead: starvation can
 * no longer CORRUPT the shade (no erase, no overwrite), and
 * the first complete read after any change — a foreground
 * moment of the process, or any background cycle in which
 * the platform releases a real scan (Chris's v2.2 video
 * shows those occur) — paints the true verdict from that
 * delivery's own evaluate, after which it cannot decay.
 *
 * v2.4 — the redaction itself is lifted (Chris's explicit
 * authorization, Dec 28, 2026: "Build v2.4 with all-the-time
 * location"). The manifest now declares
 * ACCESS_BACKGROUND_LOCATION — the one new permission, no
 * INTERNET, nothing else added. This file's logic is
 * UNCHANGED: the mechanism is the OS grant state, not new
 * watcher code. With the grant ("Allow all the time" in
 * system Settings; the main screen carries the status row
 * and the deep link), the platform stops redacting
 * background scans: every cycle's requestCellInfoUpdate
 * delivery arrives NON-EMPTY, stamps lastScanAtMs, and
 * evaluates on arrival — so every evaluate is COMPLETE,
 * the full-text repaint key fires on any real change, the
 * Updated stamp stays current, and an NSA<->SA flip with
 * the app never opened reaches the shade within one cycle.
 * The WatcherRestartReceiver path benefits identically:
 * post-boot and post-update, the restarted watcher's scans
 * are real from the first cycle. If the grant is later
 * revoked, deliveries go back to empty redactions and the
 * v2.3 machinery degrades exactly as designed — empties
 * never erase, starved evaluates never overwrite an
 * unexpired complete paint — until the row in the app is
 * used to grant it again.
 */
public class SignalWatchService extends Service {

    public static final String ACTION_START = "com.dewitt.signalcheck.action.WATCH_START";
    public static final String ACTION_STOP = "com.dewitt.signalcheck.action.WATCH_STOP";
    /** v1.8: re-assert the (user-dismissed) notification via startForeground. */
    public static final String ACTION_REASSERT = "com.dewitt.signalcheck.action.WATCH_REASSERT";
    /** v2.0: AlarmManager backstop poke — run a refresh cycle now. */
    public static final String ACTION_REFRESH = "com.dewitt.signalcheck.action.WATCH_REFRESH";

    private static final String CHANNEL_ID = "signal_watch";
    private static final int NOTIFICATION_ID = 1001;
    private static final int BACKSTOP_REQUEST_CODE = 4;

    private TelephonyManager tm;
    private WatchCallback callback;
    private boolean callbackRegistered;

    private TelephonyDisplayInfo lastDisplayInfo;
    private SignalStrength lastSignalStrength;
    /**
     * v2.2: the service's ONLY cell input — written exclusively by
     * requestCellInfoUpdate deliveries (see requestCells), verbatim,
     * exactly like MainActivity's lastCells. Through v2.1 this field
     * was also written by the CellInfoListener (cached-list
     * deliveries) and overwritten by the snapshot settle task with a
     * synchronous getAllCellInfo() read; on Chris's Samsung that
     * cached list omits the unregistered EN-DC NR leg, so the
     * watcher computed "LTE"/"5G" while the app — scan-fed — read
     * "5G NSA" off the same radio (see the class doc). Null until
     * the first scan delivery lands, in which window
     * SignalReader.read() takes its synchronous fallback — the same
     * window, and the same fallback, as the activity's first render.
     * Only touched on the watcher thread.
     * v2.3: an empty scan delivery NEVER overwrites this field
     * (see requestCells) — on this build a background reader is
     * served empty lists (location-gated redaction), and through
     * v2.2 each such delivery erased the last real scan, so the
     * watcher decayed to a cell-less "5G" paint between app
     * visits. Null here therefore means "no real scan has ever
     * landed", never "the radio has no cells".
     */
    private List<CellInfo> lastScanCells;

    /**
     * v2.3: the last COMPLETE paint — a snapshot computed with
     * a real, non-empty scan list on hand — and when it was
     * painted (wall clock, the same basis as the Updated
     * stamp). While a complete paint younger than RETAIN_MS is
     * on screen, a starved evaluate (cells empty — the
     * platform is redacting background scans) must not
     * overwrite it: the displayed text at that moment IS this
     * text, by construction, because every paint since was
     * either this one or a newer complete one. Mirrored to
     * WatcherState on every complete paint and seeded back in
     * onCreate, so a process restart resumes from it. Written
     * on the watcher thread; the onCreate seed happens before
     * the watcher thread starts.
     */
    private String lastCompleteText;
    private long lastCompleteAtMs;

    /**
     * v2.3: wall-clock time of the last NON-EMPTY scan
     * delivery (watcher thread only). Together with the
     * retained lastScanCells this defines scan freshness for
     * evaluate()'s completeness gate: the list is the last
     * real measurement forever (empty deliveries never erase
     * it), but it only counts as a CURRENT input while a
     * delivery landed within FRESH_SCAN_MS — after that the
     * watcher is starved, however good the retained list is,
     * and the Updated stamp must stop claiming otherwise.
     */
    private long lastScanAtMs;

    /**
     * Displayed-state key of the last repaint; null forces a paint.
     * v1.9: the key is the full notification text plus the carrier
     * (the one extra field the widget shows), so the repaint
     * decision is provably "a displayed character changed".
     * Only touched on the watcher thread.
     */
    private String lastStateKey;

    /**
     * v1.8: text of the last painted notification, kept so the
     * ACTION_REASSERT path can re-post it verbatim the instant a
     * dismissal is reported, before the next evaluate() runs.
     * Volatile: read on the main thread in onStartCommand.
     */
    private volatile String lastNotificationText;

    /**
     * v2.0: wall-clock time of the last repaint that came from a
     * fresh read — which in v2.0 is every repaint (callbacks
     * deliver fresh data; cycle repaints are forced fresh reads).
     * v2.3 refinement: the stamp is the time the DISPLAYED text
     * was produced from a complete read. Starved evaluates no
     * longer repaint at all while an unexpired complete paint
     * stands (see evaluate), so the stamp now ages honestly
     * through a background-starvation gap instead of advancing
     * over a cell-less recompute; it advances again the moment
     * a fresh scan lands and a complete snapshot repaints.
     * Painted into the notification as "Updated HH:MM:SS" so
     * staleness is visible at a glance. The one exception is the
     * ACTION_REASSERT instant re-post, which re-posts the previous
     * text with THIS stamp unchanged (it is a re-assertion, not a
     * fresh read); v2.1: it is immediately followed by a forced
     * fresh snapshot (forceFreshSnapshot) whose delivered-data
     * repaint — fresh text, fresh stamp — lands within a couple
     * of seconds. (v2.0's reassert instead evaluated the caches at
     * once and stamped THAT as fresh; see the ACTION_REASSERT
     * branch.)
     */
    private volatile long lastFreshPaintAtMs;

    /**
     * v2.0: the watcher's own thread. Every callback delivery,
     * refresh cycle and evaluate() is serialized here; nothing in
     * the refresh path rides the main looper (the v1.9 failure —
     * see the class doc). Created in onCreate, shut down in
     * onDestroy.
     */
    private ScheduledExecutorService watcherThread;
    private volatile boolean destroyed;

    /**
     * v2.0: refresh-cycle period. Callbacks remain the primary
     * repaint path and fire the moment the radio reports a change;
     * the cycle exists to bound staleness when callback delivery
     * is throttled, by forcing a fresh snapshot (see the class
     * doc). 30 s: half the requestCellInfoUpdate pressure of the
     * v1.9 tick, still far inside "never visibly behind" for a
     * shade readout, and each cycle is one re-registration + one
     * cached read + a recompute, repainting the verdict text only
     * when it changed — the Updated stamp is what advances every
     * cycle.
     */
    private static final long CYCLE_MS = 30_000;

    /**
     * v2.1: delay between a forced snapshot's re-registration /
     * cell request and its completing evaluate (see
     * forceFreshSnapshot). The re-registration redelivery is an
     * immediate-delivery callback posted at registration time; a
     * 1.5 s settle puts the completion un-losably behind it —
     * the completion can no longer race ahead of the delivered
     * data the way v2.0's immediately-queued floor task could —
     * while keeping the corrected repaint within a couple of
     * seconds of the trigger (a cycle tick, a backstop poke, or
     * a notification dismissal). Deliveries evaluate on arrival
     * in the interim, so in the common case the repaint lands
     * well before the settle fires; the completion is the floor
     * that guarantees it, not the usual path.
     */
    private static final long SNAPSHOT_SETTLE_MS = 1_500;

    /**
     * v2.3: how long a COMPLETE paint (real scan list on hand)
     * is protected from starved overwrites (see evaluate).
     * Five minutes: long enough to carry the verdict through
     * the background-starvation gaps Chris filmed (app visit
     * ~4:08 PM, shade check 4:11 PM), short enough that a
     * genuinely changed radio is not misreported for long
     * once complete reads resume — and a complete read
     * overrides the retained paint the moment it lands,
     * regardless of age. The retained paint's Updated stamp
     * keeps aging visibly the whole time; nothing about the
     * retention is hidden.
     */
    private static final long RETAIN_MS = 5 * 60_000;

    /**
     * v2.3: freshness window for the scan input (see
     * evaluate). A scan is requested every CYCLE_MS and on
     * every display-info / service-state delivery; in a
     * healthy flow its delivery lands within the snapshot
     * settle (~1.5 s) or, for a between-cycles evaluate, is
     * at most one cycle old. 45 s = one cycle + settle +
     * margin: inside it, the on-hand list is a current input;
     * past it, the platform is starving the watcher and the
     * completeness gate — not the retained list — decides
     * what may paint.
     */
    private static final long FRESH_SCAN_MS = 45_000;

    /**
     * v2.0: AlarmManager backstop delay. Re-armed after every
     * completed cycle and at every start, so a healthy watcher
     * keeps it perpetually ~90 s in the future and it fires only
     * when the in-process schedule has itself stalled (frozen
     * process, suspended CPU). 90 s = three missed cycles: long
     * enough to never compete with the executor, short enough
     * that a stalled shade heals within a couple of minutes of
     * ordinary idle (deep Doze may defer it to the system's
     * ~9-minute while-idle quota — see the class doc).
     */
    private static final long BACKSTOP_MS = 90_000;

    /**
     * v1.2: Wi-Fi changes repaint on the same every-change discipline as
     * cellular. WifiState's NetworkCallback (Wi-Fi transport) fires on
     * connect / disconnect / capability changes — which include SSID,
     * frequency (band/channel) and RSSI moves — and this listener just
     * re-runs evaluate(); the extended state key decides whether
     * anything displayed actually changed. No polling is added.
     * v2.0: the callback arrives on a ConnectivityManager thread, so
     * it is posted to the watcher thread like everything else.
     */
    private final WifiState.Listener wifiListener = new WifiState.Listener() {
        @Override
        public void onWifiChanged() {
            postToWatcher(() -> evaluate(false));
        }
    };

    /**
     * v2.2: the listener set is now IDENTICAL to
     * MainActivity.SignalCallback's — DisplayInfo, SignalStrengths,
     * ServiceState, and deliberately NO CellInfoListener. Through
     * v2.1 this callback also implemented CellInfoListener and
     * onCellInfoChanged fed the snapshot from the system's cached
     * cell list, an input the activity never uses; on Chris's
     * Samsung that list omits the unregistered EN-DC NR leg, which
     * is how the watcher reached "LTE" on a radio the app read as
     * "5G NSA" (see the class doc). Cell changes now reach this
     * service the same way they reach the activity: the display-
     * info and service-state callbacks each trigger a fresh
     * requestCellInfoUpdate scan (requestCells), whose delivery is
     * the snapshot's only cell input.
     */
    private class WatchCallback extends TelephonyCallback implements
            TelephonyCallback.DisplayInfoListener,
            TelephonyCallback.SignalStrengthsListener,
            TelephonyCallback.ServiceStateListener {

        @Override
        public void onDisplayInfoChanged(TelephonyDisplayInfo info) {
            lastDisplayInfo = info;
            requestCells();
            evaluate(false);
        }

        @Override
        public void onSignalStrengthsChanged(SignalStrength signalStrength) {
            lastSignalStrength = signalStrength;
            evaluate(false);
        }

        @Override
        public void onServiceStateChanged(ServiceState serviceState) {
            requestCells();
            evaluate(false);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        createChannel();
        WifiState.ensureRegistered(this);
        WifiState.addListener(wifiListener);
        WatcherState.setRunning(this, true);
        // v2.3: seed the last complete paint (persisted by
        // WatcherState on every complete evaluate) so a process
        // restart — Samsung kill, backstop revival — resumes
        // from the last verdict actually read complete, with
        // its true stamp, instead of "Reading…". The retention
        // gate in evaluate() then protects it exactly as if
        // this process had painted it.
        String savedText = WatcherState.getLastCompleteText(this);
        long savedAtMs = WatcherState.getLastCompleteAtMs(this);
        if (savedText != null && savedAtMs > 0) {
            lastCompleteText = savedText;
            lastCompleteAtMs = savedAtMs;
            lastNotificationText = savedText;
            lastFreshPaintAtMs = savedAtMs;
        }
        // v2.0: start the watcher's own thread and its refresh
        // cycle (see CYCLE_MS). Registration of the telephony
        // callback happens on that thread from onStartCommand.
        startWatcherThread();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP.equals(action)) {
            WatcherState.setEnabled(this, false);
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_REASSERT.equals(action)) {
            // v1.8: the user dismissed the notification (deleteIntent
            // in WatcherNotificationReceiver). The service never
            // stopped; only its notification is gone, and notify()
            // cannot revive a dismissed FGS record — startForeground
            // can. Re-assert at once with the last painted text and
            // its ORIGINAL Updated stamp (a re-assertion is not a
            // fresh read).
            startForegroundWith(buildNotification(
                    lastNotificationText != null ? lastNotificationText : "Reading…",
                    lastFreshPaintAtMs));
            // v2.1: then force a FRESH snapshot — the same routine
            // the refresh cycle uses. v2.0 instead posted an
            // immediate evaluate() from the callback caches, after a
            // registerCallbackIfPossible() that NO-OPS while the
            // callback is still registered (dismissal never
            // unregisters it): no fresh data was ever requested, the
            // cached verdict was repainted, and — worse — stamped
            // with a fresh Updated time, so a stale resurrection
            // settled in looking verified (Chris's Dec 28 report:
            // after Clear all the notification came back showing
            // plain "5G" while the app read "5G NSA", and stayed
            // there). The forced snapshot re-registers (real
            // redelivery of the current display info), re-requests
            // cells, and completes with an evaluate on the DELIVERED
            // data — the corrected text lands within a couple of
            // seconds of the clear, every time.
            postToWatcher(this::forceFreshSnapshot);
            return START_STICKY;
        }
        if (ACTION_REFRESH.equals(action)) {
            // v2.0: the AlarmManager backstop fired — the in-process
            // schedule stalled (or the process was killed while the
            // watcher was enabled and the alarm is restarting it).
            // A stopped watcher is never resurrected by it: the
            // enabled preference is the user's intent, checked first.
            if (!WatcherState.isEnabled(this)) {
                stopSelf();
                return START_NOT_STICKY;
            }
            startWatcherThread();
            startForegroundWith(buildNotification(
                    lastNotificationText != null ? lastNotificationText : "Reading…",
                    lastFreshPaintAtMs));
            postToWatcher(() -> {
                registerCallbackIfPossible();
                forceFreshSnapshot();
            });
            armBackstop();
            return START_STICKY;
        }
        // Go foreground immediately (startForegroundService contract),
        // then paint the real state from the watcher thread.
        // v2.3: when a last complete paint was seeded in onCreate,
        // the initial post carries it (with its true stamp) rather
        // than "Reading…" — the same seeded values the REASSERT and
        // REFRESH branches above already post.
        startForegroundWith(buildNotification(
                lastNotificationText != null ? lastNotificationText : "Reading…",
                lastFreshPaintAtMs));
        postToWatcher(() -> {
            registerCallbackIfPossible();
            requestCells();
            lastStateKey = null; // the widget always refreshes once at start
            evaluate(false);
        });
        armBackstop();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        destroyed = true;
        // v2.0: the backstop dies with the service — a stopped
        // watcher leaves no alarm behind (and any alarm already in
        // flight hits the enabled check in onStartCommand).
        cancelBackstop();
        // v2.0: the watcher thread dies with the service — a stopped
        // watcher is never resurrected by it.
        if (watcherThread != null) {
            watcherThread.shutdownNow();
            watcherThread = null;
        }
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
    // v2.0: watcher thread + forced-fresh snapshot + backstop
    // (v2.1: the snapshot is one shared routine — cycle, backstop and
    // dismissal-reassert all drive it, and its completion is
    // settle-scheduled so it cannot race the redelivery)
    // ------------------------------------------------------------------

    /** Create the watcher thread and arm its refresh cycle, once. */
    private void startWatcherThread() {
        if (watcherThread != null && !watcherThread.isShutdown()) {
            return;
        }
        watcherThread = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "signal-watch");
            t.setDaemon(true);
            return t;
        });
        watcherThread.scheduleWithFixedDelay(
                this::forceFreshSnapshot, CYCLE_MS, CYCLE_MS, TimeUnit.MILLISECONDS);
    }

    /** Run r on the watcher thread; silently drop it after destroy. */
    private void postToWatcher(Runnable r) {
        ScheduledExecutorService ex = watcherThread;
        if (ex == null || ex.isShutdown()) {
            return;
        }
        try {
            ex.execute(r);
        } catch (RejectedExecutionException ignored) {
            // Destroy raced the post; the watcher is going away anyway.
        }
    }

    /**
     * v2.0/v2.1: one forced fresh snapshot (runs on the watcher
     * thread). Used by the periodic cycle, by the AlarmManager
     * backstop refresh, and — new in v2.1 — by the ACTION_REASSERT
     * path after a dismissal, so a resurrected notification is
     * corrected from live data within a couple of seconds instead
     * of settling on the cached text it was re-posted with.
     * Forces fresh inputs instead of trusting the callback caches:
     *   1. Re-register the TelephonyCallback (unregister +
     *      register — NEVER the register-if-possible no-op, which
     *      is the v2.1 reassert hole). Registration makes the
     *      system deliver the CURRENT display info, service
     *      state, signal strength and cell info to the callback
     *      immediately — the only way to obtain a fresh
     *      TelephonyDisplayInfo, which has no synchronous
     *      getter — and immune to the ongoing-delivery throttling
     *      that starved v1.8/v1.9. The deliveries land on this
     *      same thread and each evaluates on arrival.
     *   2. requestCellInfoUpdate for a modem-fresh cell scan; its
     *      delivery likewise evaluates on arrival.
     *   3. A completing task scheduled SNAPSHOT_SETTLE_MS out:
     *      a forced evaluate() from the delivered inputs, so the
     *      snapshot always completes with a repaint derived from
     *      the delivered fresh data — and the backstop is
     *      re-armed.
     * v2.2 change to step 3: through v2.1 the completing task
     * first REPLACED the cell input with a synchronous
     * getAllCellInfo() re-read — the system's cached list, which
     * on Chris's Samsung omits the unregistered EN-DC NR leg —
     * so the completing paint was computed from the cache even
     * when step 2's scan had delivered the leg moments earlier
     * (see the class doc). The completion no longer reads cells
     * at all: it evaluates the DELIVERED inputs (the
     * re-registration's display info + the scan delivery), and
     * if the scan delivery was throttled past the settle it
     * evaluates with the previous scan list — exactly what
     * MainActivity renders with between its own deliveries.
     * v2.1 ordering fix: v2.0 queued step 3's floor task
     * immediately behind steps 1–2 via postToWatcher and asserted
     * it ran "behind those deliveries" — but the re-registration
     * redelivery is posted to this executor BY THE FRAMEWORK,
     * asynchronously, and nothing ordered it against the floor
     * task. When the floor won the race, its forced evaluate
     * computed from the pre-redelivery display info and painted +
     * fresh-stamped that verdict (in Chris's EN-DC state: plain
     * "5G" instead of "5G NSA"). Scheduling the completion
     * SNAPSHOT_SETTLE_MS out removes the race by construction:
     * the redelivery posts at registration time, effectively
     * immediately, so it is always enqueued — and, via its own
     * evaluate-on-arrival, usually already painted — long before
     * the completion runs. (v2.1's completion took its cell input
     * from a synchronous re-read at completion time; v2.2 removed
     * that read entirely — see the step-3 note above — because
     * the re-read served the cached list that omits the NR leg.
     * The settle's ordering purpose is unchanged: the completion
     * still cannot race ahead of the redelivery.)
     * The enabled check guards the stop-in-flight window; the
     * executor is shut down in onDestroy regardless.
     */
    private void forceFreshSnapshot() {
        if (destroyed || !WatcherState.isEnabled(this)) {
            return;
        }
        reregisterCallback();
        requestCells();
        ScheduledExecutorService ex = watcherThread;
        if (ex == null || ex.isShutdown()) {
            return;
        }
        try {
            ex.schedule(() -> {
                if (destroyed || !WatcherState.isEnabled(this)) {
                    return;
                }
                // v2.2: NO synchronous cell re-read here. Through
                // v2.1 this task overwrote the cell input with
                // tm.getAllCellInfo() — the cached list that omits
                // Chris's unregistered NR leg — immediately before
                // the forced evaluate, clobbering the scan delivery
                // requestCells() had just obtained. The snapshot's
                // cell input is now the scan delivery alone
                // (lastScanCells), exactly as in MainActivity; if
                // that delivery is still in flight, this evaluate
                // uses the previous scan list and the delivery
                // repaints on arrival.
                evaluate(true);
                armBackstop();
            }, SNAPSHOT_SETTLE_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException ignored) {
            // Destroy raced the schedule; the watcher is going away anyway.
        }
    }

    /**
     * v2.0: unregister + register the telephony callback so the
     * system redelivers the current radio state at once (see
     * forceFreshSnapshot). Runs on the watcher thread; the callback is
     * registered with the watcher thread as its executor, so the
     * redelivery lands here too, never on the main looper.
     */
    private void reregisterCallback() {
        if (tm == null) {
            return;
        }
        if (callbackRegistered) {
            try {
                tm.unregisterTelephonyCallback(callback);
            } catch (RuntimeException ignored) {
            }
            callbackRegistered = false;
        }
        registerCallbackIfPossible();
    }

    /**
     * v2.0: (re-)arm the AlarmManager backstop BACKSTOP_MS out.
     * Called at every start and after every completed cycle, so a
     * healthy watcher keeps the alarm perpetually in the future;
     * it fires only when the in-process schedule has stalled.
     * setAndAllowWhileIdle is used deliberately: it needs no
     * permission (unlike the exact-alarm APIs) and its WAKEUP
     * variant pulls the CPU out of suspend to deliver.
     */
    private void armBackstop() {
        AlarmManager am = getSystemService(AlarmManager.class);
        if (am == null) {
            return;
        }
        try {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + BACKSTOP_MS, backstopIntent());
        } catch (RuntimeException ignored) {
            // The in-process cycle still runs; only the backstop is lost.
        }
    }

    private void cancelBackstop() {
        AlarmManager am = getSystemService(AlarmManager.class);
        if (am == null) {
            return;
        }
        try {
            am.cancel(backstopIntent());
        } catch (RuntimeException ignored) {
        }
    }

    private PendingIntent backstopIntent() {
        Intent intent = new Intent(this, SignalWatchService.class)
                .setAction(ACTION_REFRESH);
        return PendingIntent.getService(this, BACKSTOP_REQUEST_CODE, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    // ------------------------------------------------------------------
    // Core: recompute, and repaint on every actual change
    // (watcher thread only)
    // ------------------------------------------------------------------

    /**
     * Recompute the snapshot from the latest inputs and repaint if
     * anything displayed changed. force=true (refresh-cycle
     * completion) repaints unconditionally: the Updated stamp is
     * itself a displayed value and it changes every cycle, which
     * is exactly what makes shade staleness visible — and, on a
     * healthy build, impossible to miss healing.
     */
    private void evaluate(boolean force) {
        if (destroyed) {
            return;
        }
        SignalReader.Snapshot snap = SignalReader.read(
                this, lastDisplayInfo, lastSignalStrength, lastScanCells);
        // v1.9: key on the full notification text itself (plus the
        // carrier, the one widget-only field) instead of a hand-
        // picked field list — if any character the shade displays
        // changes, this changes and the notification repaints.
        String text = notificationText(snap);
        String key = text + '|' + snap.carrierText;
        long nowMs = System.currentTimeMillis();
        // v2.3: completeness gate. A snapshot is COMPLETE when
        // it stands on a FRESH real scan — a non-empty delivery
        // within FRESH_SCAN_MS (see lastScanAtMs) — because the
        // scan list is the input every SA/NSA pattern test in
        // SignalReader stands on. A STARVED snapshot (no fresh
        // scan: this build redacts background scan deliveries
        // to empty lists, see the class doc, so in the
        // background the on-hand list ages past the window)
        // must not overwrite a complete paint younger than
        // RETAIN_MS: the shade already shows that paint, with
        // its true stamp, and a recompute off an aging or
        // absent scan could only make it vaguer ("5G" for a
        // radio the last complete read resolved as
        // "5G SA · n77") — or, worse, re-stamp that vagueness
        // as fresh. The widget is still poked — it runs its
        // own read — but the notification, its text and its
        // stamp are left exactly as the last complete read
        // left them. Once the complete paint expires (or none
        // exists), a starved snapshot paints as before: better
        // a fresh undetermined verdict than an ancient
        // specific one.
        boolean complete = lastScanCells != null && !lastScanCells.isEmpty()
                && nowMs - lastScanAtMs <= FRESH_SCAN_MS;
        if (!complete && lastCompleteText != null
                && nowMs - lastCompleteAtMs <= RETAIN_MS) {
            SignalWidgetProvider.requestUpdate(this);
            return;
        }
        if (!force && key.equals(lastStateKey)) {
            return; // displayed values unchanged — nothing to repaint
        }
        lastStateKey = key;
        lastNotificationText = text;
        lastFreshPaintAtMs = nowMs;
        if (complete) {
            // Record (and persist) the last complete paint —
            // the retention gate above and the onCreate seed
            // both stand on these.
            lastCompleteText = text;
            lastCompleteAtMs = nowMs;
            WatcherState.setLastComplete(this, text, nowMs);
        }
        SignalWidgetProvider.requestUpdate(this);
        // v1.8: re-assert through startForeground, NOT
        // NotificationManager.notify(). After the user dismisses the
        // notification (Clear all), notify() with the same ID is an
        // update to the dismissed record and Android keeps it hidden
        // for the rest of this foreground run — repaints alone never
        // revived it (Chris's report). startForeground() re-asserts
        // the service's notification and brings it back, so every
        // repaint now doubles as a self-heal.
        startForegroundWith(buildNotification(lastNotificationText, lastFreshPaintAtMs));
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

    /**
     * v2.2: the snapshot's ONLY cell source — a modem-fresh
     * requestCellInfoUpdate scan, exactly the call MainActivity
     * makes on every refresh. Its delivery is stored verbatim in
     * lastScanCells (the activity stores its delivery verbatim in
     * lastCells) and evaluates on arrival. Through v2.1 this was
     * one of three cell writers, and the two cache-serving ones
     * (CellInfoListener deliveries, the settle task's
     * getAllCellInfo overwrite) could clobber its fuller list at
     * any time; both are gone (see the class doc).
     * v2.3: a NULL or EMPTY delivery is ignored wholesale — it
     * neither overwrites lastScanCells nor evaluates. On this
     * build an empty list is the platform's redaction for a
     * background reader of location-gated cell data, never a
     * radio measurement (the phone is in service — fill() reads
     * that synchronously — and an in-service phone has a serving
     * cell by definition). Through v2.2 the unconditional
     * assignment let every background redaction ERASE the last
     * real scan, which is the whole v2.3 diagnosis (see the
     * class doc). A non-empty delivery also stamps lastScanAtMs,
     * the freshness input to evaluate()'s completeness gate.
     */
    private void requestCells() {
        if (tm == null || watcherThread == null || !SignalReader.hasLocation(this)) return;
        try {
            tm.requestCellInfoUpdate(watcherThread, new TelephonyManager.CellInfoCallback() {
                @Override
                public void onCellInfo(List<CellInfo> cellInfo) {
                    if (cellInfo == null || cellInfo.isEmpty()) {
                        // v2.3: no data (background redaction) —
                        // never an erase, never a repaint trigger.
                        return;
                    }
                    lastScanCells = cellInfo;
                    lastScanAtMs = System.currentTimeMillis();
                    evaluate(false);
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
        if (callbackRegistered || tm == null || watcherThread == null) return;
        if (!SignalReader.hasPhone(this)) return;
        try {
            callback = new WatchCallback();
            // v2.0: deliveries go to the watcher thread, NOT the
            // main executor — the main looper is exactly what
            // stalls on an idle phone (see the class doc).
            tm.registerTelephonyCallback(watcherThread, callback);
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

    /**
     * Build the watcher notification. v2.0: when stampMs &gt; 0 the
     * notification carries "Updated HH:MM:SS" — as the sub-text
     * (visible beside the app name in the shade) and as a second
     * line of the expanded BigText — showing when the text was
     * last repainted from a fresh read. stampMs == 0 (the very
     * first "Reading…" post) shows no stamp: nothing has been
     * read yet, and the notification must not pretend otherwise.
     */
    private Notification buildNotification(String text, long stampMs) {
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

        String bigText = text;
        String subText = null;
        if (stampMs > 0) {
            String updated = "Updated " + new SimpleDateFormat("HH:mm:ss", Locale.US)
                    .format(new Date(stampMs));
            subText = updated;
            bigText = text + "\n" + updated;
        }

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_signal)
                .setContentTitle("Cassidy Signal Check — live")
                .setContentText(text)
                .setSubText(subText)
                .setStyle(new Notification.BigTextStyle().bigText(bigText))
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
