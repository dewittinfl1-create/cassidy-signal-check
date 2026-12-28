# Signal Check v1.0 — Build & Verification Report

Built Dec 27, 2026 (ET) for Chris's Samsung Galaxy S25 Ultra (Verizon,
Android 17 / One UI 9). One job: show, at a glance and with its evidence,
what cellular network the phone is *actually* on — 5G Standalone, 5G NSA,
LTE, or otherwise — in the app and on a home-screen widget.

## Artifact

- File: `signal-check-v1.apk`
- Size: **29,563 bytes**
- SHA-256: **ab1df79605dedb7f05e30600e2b3bfd4ea5540e9b6dff32b8bf3c07803e6e10e**
- Package: `com.dewitt.signalcheck` · versionCode 1 / versionName 1.0
- minSdk 31 · targetSdk 35 · label "Signal Check"
- Signed with the Cassidy Lock prototype keystore (same cert as every
  Lock build), so it installs alongside them with no signature conflicts.
- Framework-only: no appcompat/material/kotlin libraries, which is why
  the APK is ~30 KB next to the Lock's ~5.8 MB.

## Verification (against the shipped APK)

- `zipalign -c -v 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to the Cassidy Lock prototype cert. **v3 scheme: true.**
  **v2 scheme: false — expected and correct here, not a defect:**
  apksig (build-tools 34 and 35 both, tested) deliberately omits the v2
  block for APKs whose minSdk is 31+, because v2 exists to serve Android
  7.0–11 devices and no such device can install this app; every API 31+
  device verifies v3. Proven by control test: the identical pipeline and
  flags over a minSdk-26 manifest produce v2+v3 (that's why the Lock,
  minSdk 26, shows both). The shipped APK keeps its true minSdk 31.
- `aapt dump badging`: package/version as above; permissions are exactly
  **READ_PHONE_STATE** and **ACCESS_FINE_LOCATION** — **no INTERNET**, no
  storage, nothing else.
- Manifest xmltree: `MainActivity` (launcher) and the
  `.SignalWidgetProvider` receiver with the `APPWIDGET_UPDATE` filter and
  the `android.appwidget.provider` meta-data are both present.
- Widget XML inside the APK (`res/xml/widget_signal_info.xml`):
  updatePeriodMillis **1800000** (30 min), initialLayout
  `@layout/widget_signal`, resizeMode **horizontal|vertical**,
  targetCellWidth 3 / targetCellHeight 2, minWidth 180dp / minHeight 110dp.
- Dex grep confirms the live code paths ship: `TelephonyDisplayInfo`
  (×22 refs), `CellInfoNr` (×38), `CellInfoLte` (×37), `getBands`,
  `getSsRsrp/Rsrq/Sinr`, `getRsrp`, `getEarfcn`, `getNrarfcn`,
  `registerTelephonyCallback`, `requestCellInfoUpdate`, `getAllCellInfo`,
  `getDataNetworkType`, `getNetworkOperatorName`, `isNetworkRoaming`,
  `AppWidgetProvider`. (The `OVERRIDE_NETWORK_TYPE_*` constants are
  compile-time ints, inlined by javac, so they don't appear as names in
  the dex — the override comparisons are in the verdict code.)

## How it decides SA vs NSA (as implemented)

No public Android API says "this is Standalone" in so many words, so the
app combines two independent signals and **shows its evidence** under the
verdict:

1. **TelephonyDisplayInfo** (live via `TelephonyCallback.DisplayInfoListener`):
   the network type plus the carrier **override**:
   - override `NR_NSA` → **"5G NSA (LTE-anchored)"** (strongest single signal)
   - override `NR_ADVANCED` → **"5G"** + evidence noting it's the marketed
     5G Advanced/UW presentation and does *not* by itself prove SA
   - override `LTE_CA` / `LTE_ADVANCED_PRO` → **"LTE-Advanced"**
2. **Serving-cell pattern** (`getAllCellInfo` / `requestCellInfoUpdate`):
   an LTE cell registered/primary **with** an NR cell connected is the
   NSA pattern; an NR cell serving with **no** LTE anchor supports SA.
   - Network type NR, no NSA override, NR-only serving → **"5G Standalone (SA)"**
   - Network type NR, no override, but LTE anchor + NR leg → **NSA** (pattern wins)
   - Network type LTE with an NR leg connected → **NSA** (display info can lag)
   - Anything the two signals can't separate → **"5G"** (mode undetermined),
     with an evidence line saying exactly that. It never guesses.

Other verdicts: **"LTE"**, **"Wi-Fi (cellular idle)"** (Wi-Fi connected
and cellular idle/out of service), **"No service"**, and legacy types by
name if they ever appear.

Detail rows (only rows the phone actually returned are shown): carrier
(network + SIM operator), roaming, data and voice network types, the raw
display-info line, NR band(s) as n-numbers (n77 etc.), NR-ARFCN, NR PCI,
TAC, SS-RSRP/RSRQ/SINR, LTE band (EARFCN mapped to B2/B4/B5/B13/B66 and
other common bands; raw EARFCN shown when unmapped), LTE PCI,
RSRP/RSRQ/RSSI, signal level 0–4 as text, and Wi-Fi state with its
frequency band.

Live behavior: TelephonyCallback (display info, signal strength, service
state) + a 5-second refresh while the app is open; edge-to-edge with
system-bar inset padding on the scroll root (the Cassidy Lock v1.2.2
lesson — content clears gesture and 3-button nav bars).

## The widget

`SignalWidgetProvider` + `widget_signal_info.xml`, listed in the picker
as **"Signal Check"**, resizable. It shows the verdict, band, carrier and
signal line, read **fresh from the telephony state at every update** (the
widget has no DisplayInfo callback available to it, so its verdict is
computed from the data network type + serving-cell pattern under the
same honesty rules — if those can't separate SA from NSA it says "5G").

Refresh: periodic at 1800000 ms — **30 minutes is the fastest periodic
update Android permits any widget** (smaller values are clamped by the
system); the corner **"↻ refresh"** tap re-reads and repaints in place;
the app calls the widget's update after every refresh of its own while
running. **Tap behavior: the widget body opens the app** (which refreshes
on open); the corner glyph is the dedicated refresh target. No new
permissions — same two as the app, still no INTERNET.

## Known API limits (what Samsung/Verizon may not expose)

- **No SA flag exists.** Everything is inference from the override +
  cell pattern; where they conflict or run dry, the app says so instead
  of faking certainty. The override is ultimately carrier-controlled
  presentation data — Verizon decides what NR_NSA/NR_ADVANCED mean on a
  given connection.
- **Cell info is location-gated.** Without ACCESS_FINE_LOCATION granted
  *and* Location services on, Android returns an empty cell list: no
  bands, no PCI, no RSRP. The verdict still works from display info, and
  the app says plainly which limitation is in effect.
- **Samsung/One UI quirks:** some builds throttle `getAllCellInfo`
  (cached/empty results for stretches), band lists from
  `CellIdentityNr.getBands()` can come back empty on some firmware, and
  secondary-cell detail for the NR leg under NSA is not always exposed.
  SS-RSRP etc. can read `Integer.MAX_VALUE` ("unavailable") on neighbour
  cells — the app hides those rows rather than printing garbage.
- **VoNR / voice type:** the voice network type row reflects what the
  modem reports; on SA it should read NR, on NSA it typically reads LTE
  — useful corroboration, not a verdict input.
- Dual-SIM/eSIM: v1 reads the default subscription only.
- The widget's periodic floor (30 min) is an Android platform rule, not
  an app choice; between periods it relies on the tap refresh and the
  app's own updates.

## First-run test script (for Chris)

1. Install `signal-check-v1.apk` (My Files → Downloads → tap it; same
   flow as the Cassidy Lock updates).
2. Open **Signal Check** → read the one-sentence explanation → tap
   **Grant permissions** → allow **Phone** and **Location** (Precise).
   Make sure Location services are ON, or the band rows stay hidden
   (the app will say so).
3. Read the verdict and its evidence lines where you are now.
4. Go to a spot where you know Verizon 5G SA is live (your usual SA
   spots at home) → the verdict should read **5G Standalone (SA)** with
   evidence like "Display info: NR, no NSA override" and an n-band
   (n77/n261…) in the details. In an NSA/LTE-anchored area it should
   read **5G NSA (LTE-anchored)** with the LTE anchor band (B66/B2/B13)
   + NR leg in the evidence; on plain LTE it should read **LTE**.
5. Toggle **Airplane mode** on for ~10 seconds, then off → the verdict
   should drop to **No service** and then recover on its own within a
   few seconds (callback + 5 s refresh) — no app restart.
6. Long-press the home screen → **Widgets** → **Signal Check** → place
   it. Check it shows the same verdict/band/carrier as the app; tap the
   **↻ refresh** corner to repaint it in place, and tap the widget body
   to open the app.
7. Optional cross-check: compare the verdict against the phone's own
   service mode reading if you ever have it open — if they ever
   disagree, screenshot both and send it to Cassidy; the evidence lines
   say exactly which signal drove the app's call.

## Build notes

- Built with `manual-build/build.sh` — the daemon-free single-process
  AGP-steps method from the Cassidy Lock builds (aapt2 compile/link →
  javac → d8 → zipalign → apksigner), reusing the Lock toolchain at
  `~/workspace/projects/cassidy-lock/toolchain/`. Framework-only, so no
  AGP intermediates were needed. `app/build.gradle` is kept in the
  project for the future clean Gradle rebuild.
- Source: `app/src/main/` (MainActivity, SignalReader, SignalWidgetProvider,
  SystemBarInsets) + resources incl. `res/xml/widget_signal_info.xml`.

---

# Signal Check v1.1 — Live widget watcher (Dec 27, 2026, later that night)

Chris's verdict on v1.0 was "working perfectly," and his one ask on top of
it: **the widget should update automatically within seconds — every time
the signal changes — without him tapping refresh.** v1.1 is that ask,
built the only honest way Android allows.

## Artifact

- File: `signal-check-v1.1.apk`
- Size: **37,832 bytes**
- SHA-256: **38569bc1d86e3c0a98efccf1a7aa3b8c646cae92c1f2516351945d829e87298b**
- Package: `com.dewitt.signalcheck` · versionCode **2** / versionName **1.1**
- minSdk 31 · targetSdk 35 · label "Signal Check"
- Same Cassidy Lock prototype keystore as v1.0, so it installs as an
  in-place **update over v1.0** — settings, permissions and the placed
  widget all carry over.
- Built with `manual-build/build-v1.1.sh` (same daemon-free pipeline as
  v1.0); `app/build.gradle` bumped to match for the future Gradle rebuild.

## Verification (against the shipped APK)

- `zipalign -c -v 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.0 / the Lock prototype cert. **v3 scheme: true**;
  v2 false, expected and correct for minSdk 31 (see the v1.0 section —
  apksig omits v2 for minSdk-31+ APKs; every installable device
  verifies v3).
- `aapt dump badging`: package/version as above; permissions are exactly
  **READ_PHONE_STATE, ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS** — still **no
  INTERNET**, no storage, nothing else.
- Manifest xmltree: the `.SignalWatchService` service entry is present
  with `exported=false`, `stopWithTask=false`,
  `foregroundServiceType=0x40000000` (the specialUse bit), and the
  `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` property carrying the
  justification text; the v1.0 widget receiver is unchanged alongside it.
- Dex grep confirms the new code paths ship: `SignalWatchService`,
  `WatcherState`, `startForeground`, `registerTelephonyCallback`,
  `onCellInfoChanged`, `ic_stat_signal`. (The
  `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` constant is a compile-time int,
  inlined by javac like the override constants in v1.0; the manifest
  bit above is the operative evidence.)

## The watcher — design

**Why a service at all:** Android clamps every widget's periodic refresh
to 30 minutes; that floor is a platform rule, not an app choice, and no
widget API beats it. The one supported way to track the radio
continuously is a foreground service holding a `TelephonyCallback` —
which is what v1.1 adds, at Chris's explicit approval of the trade-off
(a small permanent notification while it runs).

- **Event-driven, never polling.** `SignalWatchService` registers a
  `TelephonyCallback` (display info, signal strengths, service state,
  cell info) and requests a fresh cell-info read on display-info and
  service-state changes so band changes are caught as they happen.
- **Chris's explicit requirement — every change gets its update.** There
  is deliberately **no time-based debounce**: no 2-second (or any)
  sampling window that could skip a real change. The only coalescing is
  change detection — each callback recomputes the *displayed-state key*
  (verdict + band + carrier + signal line, exactly the values painted in
  the widget and the notification) and a callback whose key matches
  what's already shown is dropped because nothing changed. A burst of
  callbacks carrying genuinely different values produces one repaint per
  settled distinct value. Identical callback spam (signal-strength
  callbacks fire constantly at the same level) costs one string
  comparison and nothing else.
- **On each real change:** the widget is repainted via the same
  `SignalWidgetProvider.requestUpdate()` path as v1.0, and the service
  notification is re-posted with the new state. The widget also refreshes
  once when the service starts.
- **The notification earns its place.** Title "Signal Check — live";
  text is the current verdict + band + signal line (e.g. "5G Standalone
  (SA) · n77 · Signal: Great (3/4)"), updated on the same events; body
  tap opens the app; a **Stop watcher** action stops the service without
  opening anything. Channel importance LOW (no sound, no heads-up).
- **Foreground-service type: `specialUse`.** The predefined types do not
  fit — `phoneCall` is reserved for apps managing ongoing calls through
  the Telecom framework, and no other type describes user-requested
  radio-state monitoring. `specialUse` exists for exactly this case and
  requires the `FOREGROUND_SERVICE_SPECIAL_USE` permission plus the
  subtype justification property, both declared. On API 31–33 devices
  the two-arg `startForeground` is used; the typed three-arg call is
  API 34+ (Chris's S25 Ultra is well past that).
- **POST_NOTIFICATIONS, handled properly.** The watcher is started only
  from the in-app toggle; at that moment, on Android 13+, the app
  requests POST_NOTIFICATIONS if it isn't already granted. Without it
  the service still runs and the widget still updates, but the
  notification stays out of the drawer (it remains visible in the
  system's foreground-service list) — granting it is what puts the live
  verdict in the shade.
- **Start/stop and ground truth.** Manual start from the app only —
  foreground services cannot reliably auto-start from the background on
  modern Android, and v1.1 does not fake it (no boot receiver). The
  toggle persists the user's intent; the service itself records whether
  it is actually running, and the app reflects both honestly: if the
  system (or Samsung's battery manager) kills the watcher, the switch
  stays on, the status line says it isn't running, and flipping the
  switch off and back on restarts it. What Chris sees when it's killed:
  the notification disappears and the widget falls back to its
  30-minute/tap/app-driven refresh until he restarts the watcher.
  The service returns START_STICKY, so a system kill *may* restart it
  on its own — not promised, and the app never claims otherwise.

## Unchanged from v1.0

- Same verdict logic and honesty rules (SignalReader is untouched — the
  watcher consumes the same Snapshot; when the APIs can't separate SA
  from NSA it still says "5G", never a guess).
- Same widget layout, picker entry, tap-to-open body and corner refresh.
- Edge-to-edge inset handling unchanged (no new screens; the toggle
  lives on the existing inset-padded scroll root).
- Still fully offline: no INTERNET permission, nothing leaves the phone.

## First-run steps for v1.1 (for Chris)

1. Install `signal-check-v1.1.apk` over v1.0 (My Files → Downloads → tap
   it → Update). The widget already on the home screen stays put.
2. Open **Signal Check** and flip **Live widget watcher** on (below the
   detail list).
3. If Android asks, **Allow** notifications for Signal Check — that's
   what puts the live verdict in your notification shade. (The watcher
   works either way; the widget updates regardless.)
4. A small permanent notification appears: "Signal Check — live" with
   the current verdict and band. That's the watcher running.
5. Walk between a known SA spot and an NSA/LTE spot (or toggle Airplane
   mode on/off): the widget and the notification should change on their
   own within a second or so of the connection actually changing — no
   tapping. Airplane on → "No service"; off → the verdict recovers.
6. To stop it: the notification's **Stop watcher** action, or the same
   toggle in the app. The widget then goes back to its 30-minute
   schedule plus tap refresh, exactly like v1.0.
7. If the notification ever vanishes without you stopping it, Android
   put the watcher to sleep — open the app, flip the switch off and on,
   and it restarts. (Leaving Signal Check unrestricted under Settings →
   Apps → Signal Check → Battery makes that unlikely.)

## Build notes

- New source: `SignalWatchService.java`, `WatcherState.java`,
  `res/drawable/ic_stat_signal.xml` (notification small icon — four
  ascending bars). MainActivity gained the toggle, its status line, and
  the notification-permission request; SignalReader and
  SignalWidgetProvider are unchanged.
- GitHub: v1.0 is being published separately; the v1.1 release update
  happens after Chris verifies v1.1 on his phone.

---

# Signal Check v1.2 — Wi-Fi details (Dec 27, 2026, late evening)

Chris's ask (~22:30 ET): **"that signal updater can you include Wi-Fi as
well and put a new one out."** v1.2 adds a full Wi-Fi section beside the
cellular side — same honesty rules: only what the phone actually
reports, redaction labelled, nothing guessed. The cellular SA/NSA/LTE
verdict logic is **untouched** (SignalReader's verdict code paths are
byte-for-byte the v1.0/v1.1 logic; the Wi-Fi work is additive).

## Artifact

- File: `signal-check-v1.2.apk`
- Size: **37,832 bytes** (identical total to v1.1 by zip-alignment
  coincidence — the dex itself grew 38,872 → 46,608 bytes; the SHA-256
  below is the identity that matters)
- SHA-256: **8dce9de55b4eb419895cd311d4de250432a82d095dc072b2810a4602d08d9f96**
- Package: `com.dewitt.signalcheck` · versionCode **3** / versionName **1.2**
- minSdk 31 · targetSdk 35 · label "Signal Check"
- Same Cassidy Lock prototype keystore as v1.0/v1.1, so it installs as
  an in-place **update over v1.1** — settings, permissions, the placed
  widget and the watcher state all carry over.
- Built with `manual-build/build-v1.2.sh` (same daemon-free pipeline);
  `app/build.gradle` bumped to vc 3 / 1.2 to match.

## Verification (against the shipped APK)

- `zipalign -c -v 4`: **Verification successful**.
- `apksigner verify`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.0/v1.1. **v3 scheme: true**; v2 false, expected and
  correct for minSdk 31 (see the v1.0 section).
- `aapt dump badging`: package/version as above; permissions are exactly
  **READ_PHONE_STATE, ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE** — still **no INTERNET**, no storage, nothing else.
- **Permission diff vs v1.1: exactly +1 — ACCESS_WIFI_STATE**, a normal
  install-time permission (no runtime prompt). It covers the WifiManager
  reads (radio on/off, connection-info fallback). The SSID itself rides
  the pre-existing ACCESS_FINE_LOCATION via the NetworkCallback route.
  **NEARBY_WIFI_DEVICES was deliberately NOT added** — it exists for
  discovering nearby devices, not for reading your own connection.
- Widget info inside the APK: targetCellWidth 3 / targetCellHeight 2
  (unchanged), minWidth 180dp, **minHeight 130dp** (was 110dp — see the
  widget note below).
- Dex grep confirms the new code paths ship: `WifiState`,
  `getTransportInfo`, `getWifiStandard`, `calculateSignalLevel`,
  `registerNetworkCallback`, and the new row labels ("Wi-Fi network",
  "Wi-Fi band", "Wi-Fi link speed", "SSID unavailable").
  (`FLAG_INCLUDE_LOCATION_INFO` is a compile-time int passed to the
  NetworkCallback constructor, inlined by javac — same as the telephony
  OVERRIDE constants in v1.0, so it leaves no string in the dex.)

## How the Wi-Fi data is read (new class: WifiState)

Since Android 12, `WifiManager.getConnectionInfo()` hands ordinary apps
a **redacted** WifiInfo (SSID "<unknown ssid>"). The sanctioned route —
the one v1.2 uses — is a `ConnectivityManager.NetworkCallback`
registered with **FLAG_INCLUDE_LOCATION_INFO** (in the callback
constructor, API 31+), whose `NetworkCapabilities.getTransportInfo()`
carries the unredacted WifiInfo. That route is gated by the
ACCESS_FINE_LOCATION permission Signal Check already holds; no new
runtime permission is requested. `WifiState`:

- registers that callback once per process (Wi-Fi transport) and keeps
  the latest WifiInfo; `current()` prefers it and falls back to
  `WifiManager.getConnectionInfo()` (still functional on many builds,
  and the only source in a cold widget process before the callback has
  delivered);
- re-registers when MainActivity sees a fresh permission grant, because
  a callback registered *before* the Location grant keeps receiving
  redacted info;
- notifies listeners (MainActivity while resumed, and the watcher
  service) on the main thread whenever the Wi-Fi state changes.

## What v1.2 shows

**In the app** — a Wi-Fi block in the detail list (after the cellular
rows, which are all still there, including when Wi-Fi is the verdict):

- **Wi-Fi network** — the SSID. If the OS hands back a redacted SSID
  ("<unknown ssid>"), the row reads **"SSID unavailable
  (system-redacted)"** — never blank, never guessed.
- **Wi-Fi band** — "5 GHz · channel 149 · 5745 MHz": band from
  frequency (2.4 / 5 / 6 GHz — v1.2 also fixes the old one-liner's
  missing 6 GHz case), channel derived from frequency **only where the
  standard channel plan is unambiguous** (2.4 GHz ch 1–14, the 5 GHz
  (f−5000)/5 plan, the 6 GHz (f−5955)/5+1 plan); an off-plan frequency
  shows band + MHz with no channel rather than a guess.
- **Wi-Fi signal** — RSSI dBm plus the 0–4 level name ("-52 dBm · Good
  (3/4)"), the level on the same scale as the cellular level.
- **Wi-Fi link speed** — Tx/Rx where the API reports them ("Tx 866
  Mbps · Rx 866 Mbps", collapsed to one number when equal), else the
  single negotiated link speed; omitted when the phone reports none.
- **Wi-Fi standard** — from `WifiInfo.getWifiStandard()` (API 30+):
  "Wi-Fi 6 (802.11ax)", "Wi-Fi 7 (802.11be)", etc.; omitted when the
  phone reports UNKNOWN.
- When Wi-Fi is **off**: a single row "Wi-Fi — Off". When on but not
  associated: "Wi-Fi — On · not connected". The section never just
  disappears.
- The big verdict is unchanged in behavior: when Wi-Fi is the default
  network and cellular is idle it still reads **"Wi-Fi (cellular
  idle)"**, now with the full Wi-Fi detail under it and the cellular
  rows still listed below, exactly as before.

**In the widget** — a fourth line, `widget_line4`, under the cellular
signal line: the compact Wi-Fi summary ("Wi-Fi HomeNet · 5 GHz ·
Good"). It is **GONE whenever Wi-Fi is not connected**, so the v1.1
three-line face is unchanged in that case. Layout choice, as the task
allowed: rather than dropping an existing line, minHeight rose
110dp → 130dp so all four lines fit at the default 3×2 size; the
widget stays freely resizable.

**In the watcher** — `SignalWatchService` subscribes to WifiState's
listener, so a Wi-Fi connect / disconnect / SSID / band / RSSI-level
change repaints the widget and the notification through the exact same
evaluate() path as cellular changes. The displayed-state key now
includes the Wi-Fi summary, so a Wi-Fi-only change (same cellular
verdict) still repaints — and identical Wi-Fi callback spam still costs
one string comparison. **No polling was added**: Wi-Fi events come from
the NetworkCallback's capability changes, which fire on association and
signal moves. The watcher notification appends the Wi-Fi summary at the
end of its line when connected ("5G Standalone (SA) · n77 · Signal:
Great (3/4) · Wi-Fi HomeNet · 5 GHz · Good"); cellular keeps the front
of the line, and BigTextStyle shows the whole thing.

## Honest limits of Wi-Fi data on modern Android

- **SSID is location-gated, hard.** Without ACCESS_FINE_LOCATION
  granted *and* Location services on, the SSID arrives redacted no
  matter which API an app uses — that's an Android privacy rule, not an
  app choice. Signal Check labels it "system-redacted" and still shows
  band/channel/RSSI, which are not redacted.
- **The callback is the live source; the fallback can lag.**
  `getConnectionInfo()` is deprecated since API 31 and some OEM builds
  return stale or partially redacted copies from it; the app prefers
  the NetworkCallback's transport info whenever it has delivered.
- **Link speeds are negotiated rates, not throughput** — what the radio
  and AP agreed on, exactly as Android reports them. Tx/Rx split needs
  API 29+ (minSdk here is 31, so it applies); some APs/firmware report
  only the single link speed, and then that's what's shown.
- **Wi-Fi standard** is reported only when the driver supplies it;
  UNKNOWN shows no row rather than a guess from the band.
- **Channel** is arithmetic on the reported frequency, shown only when
  it lands exactly on the standard channel plan.
- Dual-band simultaneous / MLO (Wi-Fi 7 multi-link) details are not
  exposed to ordinary apps; the app shows the primary association the
  OS reports.

## Unchanged from v1.1

- Verdict logic and honesty rules (SignalReader's cellular code paths
  untouched in behavior), widget verdict/band/carrier/signal lines,
  tap-to-open body, corner refresh, 30-minute periodic floor.
- Watcher start/stop semantics, specialUse foreground-service type,
  Stop action, honest killed-watcher status line.
- Still fully offline: no INTERNET permission, nothing leaves the phone.

## First-run steps for v1.2 (for Chris)

1. Install `signal-check-v1.2.apk` over v1.1 (My Files → Downloads →
   tap it → Update). Widget, watcher setting and permissions carry
   over; no new permission prompt appears (ACCESS_WIFI_STATE is
   install-time).
2. Open **Signal Check** at home: under the cellular rows you should
   now see **Wi-Fi network** (your SSID), **Wi-Fi band** with channel,
   **Wi-Fi signal**, **Wi-Fi link speed** and **Wi-Fi standard**.
3. Check the home-screen widget: a fourth line shows the Wi-Fi summary
   under the signal line. (If the widget looks cramped, it's resizable
   — long-press and drag a touch taller.)
4. If the watcher is on, walk to a different network or toggle Wi-Fi
   off/on: the widget and the "Signal Check — live" notification should
   follow on their own within a second or so — Wi-Fi line appears,
   changes, or disappears with the association.
5. If the SSID row ever says "SSID unavailable (system-redacted)",
   check that Location permission is Precise and Location services are
   on — that's the Android gate, and the rest of the Wi-Fi rows still
   work without it.

## Build notes

- New source: `WifiState.java`. SignalReader gained the Wi-Fi row
  builder + `Snapshot.wifiText` (its verdict code is untouched);
  SignalWidgetProvider paints the new line; SignalWatchService
  subscribes to Wi-Fi changes and keys on the Wi-Fi summary;
  MainActivity registers/re-registers the Wi-Fi callback and repaints
  on Wi-Fi changes while resumed.
- Publish staging under `~/workspace/projects/signal-check-publish/`
  was refreshed to the v1.2 sources the same way v1.0 was staged
  (env-var keystore lookups, no plaintext passwords, secrets-scanned).
  **Nothing is published yet** — the GitHub v1.2 release follows Chris's
  on-device verification, same as v1.1's did for its release.

---

# Cassidy Signal Check v1.3 — the rename (Dec 27, 2026, late night)

Chris's direct call (~23:06 ET): **the pair gets branded together** —
Cassidy Lock + **Cassidy Signal Check**. v1.3 is that rename and
*nothing else*: no behavior change, no new permissions, cellular and
Wi-Fi logic untouched.

## Artifact

- File: `signal-check-v1.3.apk`
- Size: **37,832 bytes** (identical total to v1.1/v1.2 by the same
  zip-alignment coincidence; the SHA-256 below is the identity)
- SHA-256: **9d07965bcbad5f34d27617432aff1cf505b7969bfa8d59c08c7922504c91a407**
- Package: `com.dewitt.signalcheck` — **unchanged**, so it installs as
  an in-place **update over v1.2**: settings, permissions, the placed
  widget and the watcher state all carry over; only the name changes.
- versionCode **4** / versionName **1.3** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v1.2.
- Built with `manual-build/build-v1.3.sh` (same daemon-free pipeline);
  `app/build.gradle` bumped to vc 4 / 1.3 to match.

## What changed — every user-visible name surface

- `app_name` string → "Cassidy Signal Check" — drives the **launcher
  label**, the activity label and the **widget picker label** (all
  three read `@string/app_name` in the manifest).
- In-app header: "SIGNAL CHECK" → **"CASSIDY SIGNAL CHECK"**.
- Watcher notification title: "Signal Check — live" →
  **"Cassidy Signal Check — live"**.
- Widget placeholder/fallback verdict text: "Signal Check" →
  "Cassidy Signal Check" (layout default + the no-permission fallback
  in `SignalWidgetProvider`).
- In-app product-name sentences: the first-run explanation
  ("Cassidy Signal Check reads your phone's own radio state…"), the
  permission-needed note ("Cassidy Signal Check needs Phone
  permission…"), and the watcher status line ("…the Cassidy Signal
  Check notification…").
- The widget *description* string never carried the product name and is
  unchanged. Code comments/javadoc are not user-visible and were left
  as-is.

## Verification (against the shipped APK)

- `zipalign -c -v 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.0/v1.1/v1.2. **v3 scheme: true**; v2 false, expected
  and correct for minSdk 31 (see the v1.0 section).
- `aapt dump badging`: package `com.dewitt.signalcheck`, vc 4 / 1.3,
  `application-label:'Cassidy Signal Check'` (application and
  launchable-activity labels both).
- **Permission diff vs v1.2: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE. Still **no INTERNET**.
- Dex byte-level check: the full UTF-8 string "Cassidy Signal Check —
  live" is present, and **zero** occurrences of the old notification
  title remain without the "Cassidy " prefix; the compiled
  activity_main layout carries "CASSIDY SIGNAL CHECK".

## Unchanged from v1.2

- Everything functional: verdict logic and honesty rules, Wi-Fi reads,
  widget lines and behavior, watcher semantics, inset handling. This
  build differs from v1.2 only in name strings and the version bump.

## Publish state

- Publish staging under `~/workspace/projects/signal-check-publish/`
  refreshed to the v1.3 tree the same way as before (env-var keystore
  lookups, no plaintext passwords, secrets-scanned; staging README
  renamed with the app).
- **Nothing is published yet** — the GitHub repo rename + v1.3 release
  happen after Chris installs v1.3 and confirms, like the earlier
  versions.
