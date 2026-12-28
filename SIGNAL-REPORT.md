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

---

# Cassidy Signal Check v1.4 — watcher restart fix (Dec 27, 2026, late night)

**Chris's device report (~23:44 ET):** after installing the v1.3 update
over the top, the live widget watcher was dead — the widget stopped
updating and the "Cassidy Signal Check — live" notification was gone.
Flipping the watcher switch **off and back on** restarted it, and
everything resumed.

## Root cause (confirmed in source)

An in-place app update (`MY_PACKAGE_REPLACED`) kills the app's process,
foreground service included. The watcher's persisted `enabled`
preference survives the update, but **nothing restarted the service**:
v1.1 deliberately shipped with no boot/update receiver ("manual start
from the app only"), and the manifest contained no
`MY_PACKAGE_REPLACED` or `BOOT_COMPLETED` receiver at all. The toggle
was the only start path, so an update (or a reboot) silently left the
watcher off until Chris cycled it by hand — exactly what he reported.

## Fix

- **New `WatcherRestartReceiver`** handling both
  `android.intent.action.MY_PACKAGE_REPLACED` and
  `android.intent.action.BOOT_COMPLETED`. On either broadcast it:
  1. pushes a widget refresh (`SignalWidgetProvider.requestUpdate`),
     so the home-screen widget repaints with current state immediately
     instead of waiting for the next telephony callback; and
  2. **only if the watcher preference is enabled**, restarts
     `SignalWatchService` via `startForegroundService`. Both broadcast
     contexts are Android's exempt cases for background
     foreground-service starts, so this is the sanctioned route. A
     platform refusal is caught and swallowed (widget repaint already
     happened; the in-app status line keeps its honest "on but not
     running — flip the switch" wording for that case).
  If the preference is off, the receiver restarts nothing — the user's
  off stays off; only the widget repaint runs.
- **New permission `RECEIVE_BOOT_COMPLETED`** (normal, install-time,
  no runtime prompt) — required for the `BOOT_COMPLETED` half of the
  receiver. That is the **only** permission change.
- The stale manifest comment claiming the service is "started only
  from the in-app toggle… this app does not try" was corrected.
- Nothing else changed: cellular/Wi-Fi detection logic, UI, naming
  ("Cassidy Signal Check"), widget, and watcher semantics are all
  untouched.

## Artifact

- File: `cassidy-signal-check-v1.4.apk` (named to match the GitHub
  release asset naming)
- Size: **41,928 bytes**
- SHA-256: **545433b8739158f1de748938328d8d6e4ce98fef7cdb534c41fa01ec3d1d621b**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **5** /
  versionName **1.4** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v1.3, so it installs as
  an in-place **update over v1.3**.
- Built with `manual-build/build-v1.4.sh` (same daemon-free pipeline);
  `app/build.gradle` bumped to vc 5 / 1.4 to match.

## Verification (against the shipped APK)

- `zipalign -c -v 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.0–v1.3 / the Lock prototype cert. **v3 scheme: true**;
  v2 false, expected and correct for minSdk 31 (see the v1.0 section).
- `aapt dump badging`: package/version/label as above.
- **Permission diff vs v1.3: exactly +1 — RECEIVE_BOOT_COMPLETED.**
  Full set: READ_PHONE_STATE, ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**.
- Manifest xmltree evidence: a receiver `.WatcherRestartReceiver`
  with `exported=false` and an intent-filter carrying **both**
  `android.intent.action.BOOT_COMPLETED` and
  `android.intent.action.MY_PACKAGE_REPLACED` is present in the merged
  manifest. (Both are protected system broadcasts — only the system
  can send them — so `exported=false` still receives them.)
- Dex check: `WatcherRestartReceiver` class and the
  `android.intent.action.MY_PACKAGE_REPLACED` string are present in
  the shipped dex.

## First-run steps for v1.4 (for Chris)

1. Install `cassidy-signal-check-v1.4.apk` over v1.3 (My Files →
   Downloads → tap it → Update). No new permission prompt
   (RECEIVE_BOOT_COMPLETED is install-time).
2. **The test that matters:** with the watcher ON, install this
   update and then *don't touch the toggle* — within a few seconds
   the "Cassidy Signal Check — live" notification should be back and
   the widget live again, with no off/on flip needed. (That is the
   exact sequence that failed on v1.3.)
3. Optional reboot check: restart the phone with the watcher left on
   — after boot, the watcher should resume on its own the same way.

## Publish state

- Publish staging under `~/workspace/projects/signal-check-publish/`
  refreshed to the v1.4 tree the same way as before (env-var keystore
  lookups, no plaintext passwords, secrets-scanned).
- **Nothing is published yet** — the GitHub v1.4 release follows
  Chris's on-device verification, like every earlier version.

---

# Cassidy Signal Check v1.5 — Data network tells the truth (Dec 28, 2026)

**Chris's device report (~14:21 ET):** in Rhinebeck the app showed
**"Data network: LTE"** on a connection that was plainly 5G NSA — his
screenshot's own evidence lines read "LTE B2 anchor + NR n77 leg
connected" and "override NR_ADVANCED". His order: change the Data
network field to what it's actually using — 5G, NSA, SA.

## Root cause (confirmed in source)

The detail row printed `networkTypeName(tm.getDataNetworkType())`
verbatim. Under NSA, `getDataNetworkType()` returns **LTE** because
the LTE anchor is the registered data bearer — the NR leg rides
secondary and doesn't change the reported data type. So the row named
the anchor, not the connection. The verdict was already right (it
combines the override + cell pattern); only this row used the raw
value.

## Fix

- **New `SignalReader.dataNetworkLabel(dataType, netType, override,
  facts)`** — derives the row's value from the same signals as the
  verdict, under the same honesty rules:
  - override `NR_NSA` → **"5G NSA"**
  - display type NR: LTE anchor serving + NR leg → **"5G NSA"**;
    NR serving with no LTE anchor → **"5G SA"**; pattern unavailable
    → **"5G"**
  - display type LTE with an NR leg connected → **"5G NSA"** (the
    reported case); LTE with no NR leg → **"LTE"**, unchanged
  - NR_ADVANCED override / NR data type on any other branch → the
    cell pattern decides SA vs NSA, else **"5G"**
  - everything else → the raw type's existing name (legacy labels
    untouched)
- The value is computed once in `SignalReader.fill()`, stored on the
  Snapshot as `dataText`, and used for the "Data network" row. That
  one computation feeds every surface — the app detail list renders
  the row; the widget and the watcher notification carry the same
  determination in the verdict (they never rendered this row). All
  evidence lines, the Voice network row, and every other detail row
  are byte-for-byte unchanged.
- Version bump in **both** places the manual pipeline reads:
  `app/build.gradle` (vc 6 / 1.5) and `AndroidManifest.xml`
  (vc 6 / 1.5 — the manifest is what aapt2 link actually stamps; a
  first pass that bumped only build.gradle/BuildConfig produced a
  vc5/1.4 badging and was rebuilt).

## Artifact

- File: `cassidy-signal-check-v1.5.apk`
- Size: **41,928 bytes**
- SHA-256: **19cc45a126f172d514970503348a0cbde4255ee0782adbab46f82980ad71d5f2**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **6** /
  versionName **1.5** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v1.4, so it installs as
  an in-place **update over v1.4**.
- Built with `manual-build/build-v1.5.sh` (same daemon-free pipeline).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v1.5.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.0–v1.4 / the Lock prototype cert.
- `aapt dump badging`: package/version/label as above.
- **Permission diff vs v1.4: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  no new permissions.
- Dex check: the "5G SA" and "5G NSA" literals and the
  `dataNetworkLabel` method ship in classes.dex.

## Unchanged from v1.4

- Verdict logic and evidence lines, Wi-Fi section, widget lines and
  behavior, watcher semantics (including the v1.4 restart receiver),
  naming. This build changes only the Data network row's value and
  the version.

## First-run steps for v1.5 (for Chris)

1. Install `cassidy-signal-check-v1.5.apk` over v1.4 (My Files →
   Downloads → tap it → Update). No new permission prompt.
2. Where you are now (Rhinebeck, LTE anchor + n77 leg): the detail
   list should now read **Data network: 5G NSA** — the same screen
   that said LTE today.
3. At home in an SA spot: **Data network: 5G SA**. On plain LTE with
   no NR leg it still honestly reads **LTE**.

## Publish state

- **Nothing is published** — the GitHub v1.5 release follows Chris's
  on-device verification, like every earlier version.

---

# Cassidy Signal Check v1.6 — Data network leg test fixed (Dec 28, 2026)

**Chris's device report (14:35 ET, after installing v1.5 over v1.4):**
the Data network row **still read "LTE"** in the exact state v1.5 was
built for — headline "5G", Display info "LTE · override NR_ADVANCED",
Serving "LTE B2 anchor + NR n77 leg connected", NR band n77 live
(SS-RSRP −87 dBm). The v1.5 label logic was in the shipped dex; its
inputs were wrong.

## Diagnosis (proven from the screenshot against the source)

Suspect (b) — a second rendering path — is ruled out: `MainActivity`
renders rows straight from `Snapshot.rows`, and the only "Data network"
row in the codebase is the one in `SignalReader.fill()` using
`Snapshot.dataText`. One path, and it did call `dataNetworkLabel()`.

Suspect (a) is the cause, in two stacked parts:

1. **`dataNetworkLabel()` keyed its NR-leg test on
   `CellFacts.nrConnected`, which the Serving line does not use.**
   `nrConnected` is set in `CellFacts.absorb()` only when an NR cell
   is registered or reports connection status PRIMARY_SERVING /
   SECONDARY_SERVING. The Serving line (`applyCellPatternEvidence`)
   instead tests presence: `f.nr != null && f.lte != null`. On Chris's
   Samsung the EN-DC NR leg is delivered present but unregistered,
   with a connection status that is neither PRIMARY_SERVING nor
   SECONDARY_SERVING — so `nrConnected` stayed false while the leg was
   up and carrying traffic. Two independent tells in the screenshot
   pin both facts at once: the NR rows render and the Serving line
   prints "leg connected" (so `f.nr != null`), while the LTE band row
   reads "LTE band", not "LTE anchor band" — that label is gated on
   `lteServing && nrConnected`, so `nrConnected` was false.
2. **The branch order made the fallback unreachable.** With
   netType = LTE (display info) the label enters the `netType == LTE`
   branch, whose only exits are `nrConnected → "5G NSA"` or the raw
   name. With `nrConnected` false it returned `networkTypeName(LTE)` =
   "LTE"; the NR_ADVANCED branch below — which also consulted the cell
   pattern — is never reached from this state.

So v1.5 fixed the value's source but kept a leg test stricter than the
determination the rest of the screen already stood behind.

## Fix

- **New `CellFacts.nrLegPresent()`** — `nr != null`: an NR cell
  present in the serving pattern, the same determination the Serving
  line prints. Documented in code as deliberately distinct from
  `nrConnected` (registration/status-based), with the Dec 28 Samsung
  behaviour recorded as the reason.
- **`dataNetworkLabel()` now uses `nrLegPresent()`** in all three
  pattern branches (display type NR, display type LTE, and the
  NR_ADVANCED / NR-data-type fallback). Nothing else in the function
  changed; the SA test (`nrServing && !lteServing`) and the raw-name
  fallback for non-NR states are untouched.
- The verdict logic, evidence lines, Wi-Fi section, widget and
  watcher behaviour are unchanged. (The verdict's own LTE/NR branches
  still consult `nrConnected`; in Chris's state the verdict comes from
  the NR_ADVANCED branch, which does not, and the headline "5G" is the
  designed honest output there.)

## Proof — label traces against the exact conditions

`dataNetworkLabel(dataType, netType, override, facts)`, evaluated in
source order (first matching branch returns):

**Trace 1 — Chris's screenshot state (the bug):**
dataType = LTE, netType = LTE (display info), override = NR_ADVANCED;
facts: lteServing = true, nr = NR n77 cell present, nrConnected =
false (device behaviour above), nrLegPresent() = true.
→ override NR_NSA? no → netType NR? no → **netType LTE branch:
nrLegPresent() true → "5G NSA"** ✔ (v1.5: nrConnected false → returned
"LTE" ✗; the NR_ADVANCED branch was unreachable from here.)

**Trace 2 — NR standalone:** dataType = NR, netType = NR, override =
NONE; facts: nrServing = true, lteServing = false, nr present.
→ override NR_NSA? no → **netType NR branch: lteServing &&
nrLegPresent()? no → nrServing && !lteServing → "5G SA"** ✔

**Trace 3 — LTE only:** dataType = LTE, netType = LTE, override =
NONE; facts: nr = null (nrLegPresent() = false), lteServing = true.
→ override NR_NSA? no → netType NR? no → **netType LTE branch:
nrLegPresent() false → networkTypeName(LTE) = "LTE"** ✔

## Artifact

- File: `cassidy-signal-check-v1.6.apk`
- Size: **41,928 bytes**
- SHA-256: **b1132651fbc0f7e47b3efeb3a009b25a2c8f7d80d81819c0d29ddb89a22de83c**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **7** /
  versionName **1.6** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v1.5, so it installs as
  an in-place **update over v1.5**.
- Built with `manual-build/build-v1.6.sh` (same daemon-free pipeline;
  version bumped in `app/build.gradle`, `AndroidManifest.xml` — the
  manifest is what aapt2 link stamps — and the script's BuildConfig).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v1.6.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.5 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **7**, versionName **1.6**, label "Cassidy Signal Check".
- **Permission diff vs v1.5: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  no new permissions.
- Dex check: classes.dex string table contains "5G NSA", "5G SA",
  `dataNetworkLabel` and the new `nrLegPresent`.

## First-run steps for v1.6 (for Chris)

1. Install `cassidy-signal-check-v1.6.apk` over v1.5 (My Files →
   Downloads → tap it → Update). No new permission prompt.
2. In Rhinebeck (LTE B2 anchor + NR n77 leg): the detail list should
   now read **Data network: 5G NSA** — the screen that said LTE on
   both v1.4 and v1.5.
3. At home in an SA spot: **Data network: 5G SA**. On plain LTE with
   no NR cell in the pattern it still honestly reads **LTE**.

## Publish state

- **Nothing is published** — the GitHub v1.6 release follows Chris's
  on-device verification, like every earlier version.

---

# Cassidy Signal Check v1.7 — Headline and notification make the same call (Dec 28, 2026)

**Chris's device report (after installing v1.6):** the Data network
row now reads **"5G NSA"** — the v1.6 fix works — but the big headline
at the very top of the app still reads plain **"5G"**, and so does the
watcher's notification. His words: "I'm seeing 5G NSA but in the very
top I just see 5G. The same goes for the notification on top. I would
like to know if it's NSA or SA in a notification or the very top of
the app."

## Root cause (confirmed in source)

The verdict and the row were never the same determination:

1. **Chris's state reaches the verdict through the NR_ADVANCED
   branch**, which hardcoded `s.verdict = "5G"` — the override alone
   doesn't prove a flavour, so the headline stopped there and never
   consulted the serving pattern the row uses.
2. **The verdict's own NR and LTE branches still keyed their NSA
   test on `nrConnected`** — the registration/status-based flag v1.6
   retired from the row after proving it never fires on Chris's
   Samsung in exactly this state. So even off the NR_ADVANCED branch,
   the headline could say "5G" (NR branch) or "LTE" (LTE branch)
   while the row said "5G NSA".
3. The old determined-flavour strings also differed in form:
   "5G NSA (LTE-anchored)" and "5G Standalone (SA)" vs the row's
   "5G NSA" / "5G SA".

Every surface renders the one verdict — `MainActivity` sets the big
headline from `Snapshot.verdict`, `SignalWidgetProvider` paints it
into the widget, and `SignalWatchService.notificationText()` leads
the watcher notification with it — so aligning the verdict aligns
all three at once. No other file produces a verdict string.

## Fix (SignalReader.java only)

- **New `nrHeadline(CellFacts)`** — the headline flavour for an
  NR-involved state, applying exactly the pattern tests
  `dataNetworkLabel()` applies, in the same order: LTE anchor serving
  + NR leg present (`nrLegPresent()`) → **"5G NSA"**; NR serving with
  no LTE anchor → **"5G SA"**; anything less determined → **"5G"**.
- **NR_ADVANCED branch** now sets the verdict from `nrHeadline(facts)`
  instead of the hardcoded "5G".
- **NR branch**: NSA test switched from `nrConnected` to
  `nrLegPresent()` (same tests/order as the helper, inline next to
  its evidence lines); verdicts renamed to "5G NSA" / "5G SA".
- **LTE branch**: leg test switched from `nrConnected` to
  `nrLegPresent()`; verdict renamed to "5G NSA".
- **NR_NSA override branch**: verdict renamed "5G NSA (LTE-anchored)"
  → "5G NSA" (same string the row returns for that override).
- **Untouched**: the Data network row logic (`dataNetworkLabel`,
  v1.6), every evidence/explanation line's text, "LTE-Advanced",
  "LTE", "Wi-Fi (cellular idle)", "No service", "Permission needed",
  the Wi-Fi section, widget layout, and watcher semantics (the
  notification leads with the verdict, so it inherits the alignment;
  the verdict is also part of the watcher's change-detection key, so
  an NSA↔SA flip now repaints — previously a flavour change under a
  steady "5G" headline could leave the key unchanged if band/signal
  lines happened to match).

## Proof — verdict traces against the exact conditions

Verdict chain in `fill()`, evaluated in source order. The watcher
notification text is `verdict + " · " + band + " · " + signal (+
Wi-Fi)`, and the widget paints the same verdict via `readWidget()`
(displayInfo null → netType mirrors the data type, override NONE).

**Trace 1 — Chris's screenshot state:** dataType = LTE, display
netType = LTE, override = NR_ADVANCED; facts: lteServing = true,
nr = NR n77 present (nrLegPresent() = true), nrServing = false,
nrConnected = false.
→ Wi-Fi branch? no → no-service? no → NR_NSA override? no →
**NR_ADVANCED branch: nrHeadline → lteServing && nrLegPresent() →
"5G NSA"** ✔ Headline "5G NSA"; notification "5G NSA · n77 · …" ✔
(v1.6 headline/notification: "5G" ✗.) Widget path for the same radio
state: netType = LTE, override NONE → LTE branch: nrLegPresent()
true → "5G NSA" ✔ Row: "5G NSA" — all surfaces agree.

**Trace 2 — NR standalone:** dataType = NR, netType = NR, override =
NONE; facts: nrServing = true, lteServing = false, nr present.
→ **NR branch: lteServing && nrLegPresent()? no → nrServing &&
!lteServing → "5G SA"** ✔ (Under an NR_ADVANCED override instead:
nrHeadline's second test → "5G SA" ✔.) Row: "5G SA" ✔

**Trace 3 — LTE only:** dataType = LTE, netType = LTE, override =
NONE; facts: nr = null (nrLegPresent() = false), lteServing = true.
→ **LTE branch: nrLegPresent() false → "LTE"** ✔ Row: "LTE" ✔

**Trace 4 — NR present, flavour undeterminable:** netType = NR,
override = NONE; facts: nr present but nrServing = false and
lteServing = false (cell seen, nothing registered — the throttled /
pattern-less read).
→ **NR branch: both flavour tests fail → "5G"** ✔ (NR_ADVANCED
variant: nrHeadline → both tests fail → "5G" ✔.) The headline stays
honestly undecided, as before.

## Artifact

- File: `cassidy-signal-check-v1.7.apk`
- Size: **41,928 bytes**
- SHA-256: **8ec67be72221311832682ea90e1fce871423650fd89c4a6254838b8fd418a698**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **8** /
  versionName **1.7** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v1.6, so it installs as
  an in-place **update over v1.6**.
- Built with `manual-build/build-v1.7.sh` (same daemon-free pipeline;
  version bumped in `app/build.gradle`, `AndroidManifest.xml` — the
  manifest is what aapt2 link stamps — and the script's BuildConfig).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v1.7.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.6 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **8**, versionName **1.7**, label "Cassidy Signal Check".
- **Permission diff vs v1.6: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  no new permissions.
- Dex check: classes.dex string table contains "5G NSA", "5G SA" and
  the new `nrHeadline`; the retired verdict strings
  "5G NSA (LTE-anchored)" and "5G Standalone (SA)" are **gone**.

## First-run steps for v1.7 (for Chris)

1. Install `cassidy-signal-check-v1.7.apk` over v1.6 (My Files →
   Downloads → tap it → Update). No new permission prompt.
2. In Rhinebeck (LTE B2 anchor + NR n77 leg): the big headline at the
   top should now read **5G NSA**, and the watcher notification should
   lead with **5G NSA** too — the same call the Data network row has
   made since v1.6.
3. At home in an SA spot: headline and notification read **5G SA**.
   On plain LTE the headline still honestly reads **LTE**, and where
   the phone won't prove the flavour it stays **5G**.

## Publish state

- **Nothing is published** — the GitHub v1.7 release follows Chris's
  on-device verification, like every earlier version.

---

# Cassidy Signal Check v1.8 — Dismissed watcher notification brings itself back (Dec 28, 2026)

**Chris's device report (on v1.7):** "Cassidy's signal check is
running perfectly" — except the watcher notification. His words:
"If I clear all of the notifications in one shot it should be able
to come right back — it doesn't do that unless I turn it off and
turn it back on." Correction minutes later, which governs: "when
the signal changes it still doesn't come back up — the only time it
can come back up is if I shut it off and shut it on." So during a
single service run, once the notification is cleared it is NEVER
re-posted — not by waiting, and not by a state-change repaint.

## Root cause (confirmed in source + Chris's correction)

Since Android 13, a foreground-service notification is
user-dismissible, and One UI's "Clear all" dismisses it. Dismissal
does not stop the service — the watcher kept running and the widget
kept repainting throughout Chris's tests. The notification stayed
gone because of how the v1.7 service posted it:

1. **`startForeground()` ran exactly once per service run** — in
   `onStartCommand()`. It is the only call that asserts the
   service's foreground notification.
2. **Every repaint in `evaluate()` used
   `NotificationManager.notify(NOTIFICATION_ID, …)`.** After a user
   dismissal, Android keeps that notification record in its
   dismissed state for the rest of the foreground run; a `notify()`
   with the same ID is processed as an *update to the dismissed
   record* and stays suppressed in the shade. That is why even a
   genuine signal change — a real repaint — did not revive it
   (Chris's correction rules out the simpler "no repaint happened"
   theory).
3. **No `setDeleteIntent` existed** on the notification, and no
   other dismissal handling: the app was never told the
   notification had been dismissed, so nothing even attempted a
   recovery. And when the displayed-state key was unchanged,
   `evaluate()` early-returned and attempted nothing at all.
4. **The toggle was the only cure** because turning the watcher off
   and on restarts the service → `onStartCommand()` →
   `startForeground()` — the one call that re-asserts a dismissed
   FGS notification. Chris's "shut it off and shut it on" is that
   restart, exactly.

## Fix (SignalWatchService.java + new WatcherNotificationReceiver.java + manifest)

1. **DeleteIntent — revival at the moment of dismissal.** The
   watcher notification now carries
   `setDeleteIntent(PendingIntent.getBroadcast(…,
   WatcherNotificationReceiver, ACTION_DISMISSED, requestCode 3))`.
   The system fires a notification's deleteIntent only on user
   dismissal (swipe / Clear all), never on programmatic removal.
   The new `WatcherNotificationReceiver` (manifest-declared,
   `exported=false` — the only sender is our own PendingIntent)
   checks `WatcherState.isEnabled()` and, if the watcher is on,
   delivers an `ACTION_REASSERT` start to the still-running
   service.
2. **ACTION_REASSERT in `onStartCommand`** immediately calls
   `startForegroundWith(buildNotification(lastNotificationText))`
   — re-asserting the notification with the last painted text —
   then forces a full repaint (`lastStateKey = null; evaluate()`)
   so the text is fresh. A new `lastNotificationText` field,
   updated on every repaint, feeds that instant re-post.
3. **Repaints re-assert through `startForeground()`.**
   `evaluate()` no longer calls `nm.notify(...)`; every repaint
   goes through `startForegroundWith(buildNotification(...))`, so
   any disappearance self-heals on the next genuine state change
   even if a deleteIntent delivery were somehow missed.
4. **No resurrection of a stopped watcher, by construction:** the
   Stop action and the in-app toggle remove the notification via
   `stopForeground(STOP_FOREGROUND_REMOVE)`, which does not fire a
   deleteIntent — and both set `enabled=false` first, so the
   receiver's guard would no-op regardless.
5. **Untouched:** verdict logic, the Data network row, all evidence
   lines, the widget, channel, notification text format, the Stop
   action, watcher change-detection semantics. **No
   NotificationListenerService** (would need special user-granted
   access). **No new permissions** — a receiver declaration is not
   a permission.

## Proof — the clear-all sequence traced through the fixed code

1. Watcher running; notification posted by `startForeground()` at
   service start and re-asserted by `startForeground()` on every
   repaint, each instance carrying the deleteIntent (requestCode 3).
2. Chris taps **Clear all** → SystemUI dismisses notification
   1001 → the system fires its deleteIntent → the broadcast reaches
   `WatcherNotificationReceiver` (same-UID PendingIntent delivery to
   an `exported=false` receiver).
3. Receiver: action matches; `WatcherState.isEnabled()` is true
   (the watcher was never turned off — dismissal is not stopping)
   → `startForegroundService(ACTION_REASSERT)`.
4. Service `onStartCommand(ACTION_REASSERT)`:
   `startForegroundWith(buildNotification(lastNotificationText))`
   → **the notification is back in the shade immediately**, with
   the current verdict text; then `lastStateKey = null` +
   `evaluate()` repaints widget + notification with a fresh read.
   No toggle touched. ✔
5. Belt-and-braces path: if step 3's start were refused by a
   platform quirk (caught deliberately in the receiver), the
   service is still running — dismissal never stops it — and its
   next genuine state change repaints through `startForeground()`
   (fix 3), which re-asserts the notification then. Revival is
   guaranteed on the next repaint at the latest. ✔
6. Stop path stays final: Chris taps **Stop watcher** (or the
   in-app toggle) → `enabled=false` is persisted →
   `stopForeground(REMOVE)` removes the notification
   programmatically → no deleteIntent fires → nothing comes back.
   ✔
7. Pre-v1.8 behaviour in the same trace, for contrast: step 2
   fires nothing (no deleteIntent existed); step 4 never happens;
   the next repaint calls `nm.notify(1001, …)`, an update to the
   dismissed record → stays hidden; only a manual off/on restart
   reaches `startForeground()` again. Matches Chris's report word
   for word. ✗ → ✔

## Artifact

- File: `cassidy-signal-check-v1.8.apk`
- Size: **41,928 bytes**
- SHA-256: **0b3731ddd29542404a6aff018a9e42545115a49f407e57af59214292e84679fe**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **9** /
  versionName **1.8** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v1.7, so it installs as
  an in-place **update over v1.7**.
- Built with `manual-build/build-v1.8.sh` (same daemon-free pipeline;
  version bumped in `app/build.gradle`, `AndroidManifest.xml` — the
  manifest is what aapt2 link stamps — and the script's BuildConfig).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v1.8.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.7 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **9**, versionName **1.8**, label "Cassidy Signal Check".
- **Permission diff vs v1.7: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  no new permissions.
- Manifest check: `.WatcherNotificationReceiver` present with
  `exported=false` and the NOTIFICATION_DISMISSED intent-filter.
- Dex check: classes.dex contains `WatcherNotificationReceiver`,
  `com.dewitt.signalcheck.action.NOTIFICATION_DISMISSED` and
  `com.dewitt.signalcheck.action.WATCH_REASSERT`.

## First-run steps for v1.8 (for Chris)

1. Install `cassidy-signal-check-v1.8.apk` over v1.7 (My Files →
   Downloads → tap it → Update). No new permission prompt.
2. With the watcher on, pull the shade down and tap **Clear all**.
   The watcher notification should **come right back on its own** —
   no toggling. (The widget watcher restarts itself after the
   update per the v1.4 receiver, as before.)
3. Tap **Stop watcher** in the notification (or flip the in-app
   toggle off): the notification goes away and **stays** away —
   dismissal-revival never resurrects a watcher you turned off.

## Publish state

- **Nothing is published** — the GitHub v1.8 release follows Chris's
  on-device verification, like every earlier version.

# Cassidy Signal Check v1.9 — Shade notification cannot go stale (Dec 28, 2026)

**Chris's device report (on v1.8, minutes after verifying the
clear-all fix: "I swipe and it comes back"):** "in the
notifications on the top it's not updating unless I click on it
and then it's the new updates there — so when I click on the
notifications or swipe down it's not updated." The watcher
notification sitting in the shade showed STALE content; swiping
down to look at it did not refresh it; only tapping it (opening
the app) revealed the current state.

## What the notification displays

Title "Cassidy Signal Check — live"; text (ContentText +
BigTextStyle) is `verdict · band · signal level [· Wi-Fi]` —
e.g. "5G NSA · n77 · Signal: Good (2/4)" — plus the Stop watcher
action. The signal value shown is the coarse 0–4 level, not dBm
numbers. After this fix the text can change the moment any of
those values changes on a callback, and is re-derived from a
fresh read at least every 15 seconds while the watcher runs.

## Diagnosis (traced in source; two suspects cleared, one confirmed)

**Suspect 1 — repaint path painting cached text: CLEARED.**
`evaluate()` builds the notification text fresh from the new
snapshot on every repaint (`lastNotificationText =
notificationText(snap)` → `buildNotification(...)`). The cached
`lastNotificationText` is used only by the v1.8 ACTION_REASSERT
instant re-post, and that path immediately nulls the state key
and forces a fresh `evaluate()` repaint. No repaint path paints
the cache.

**Suspect 2 — change-detection key coarser than the text:
CLEARED as the direct cause.** The v1.8 key was
`verdict|bandText|carrierText|signalText|wifiText` — every field
the notification displays (verdict, bandText, signalText,
wifiText) was in it. Had `evaluate()` run with fresh inputs and
any displayed value changed, the key would have changed and the
notification would have repainted. (v1.9 still rebuilds the key
from the full notification text itself — see Fix 2 — so the
invariant is structural rather than a hand-maintained field
list.)

**Suspect 3 — callback coverage/delivery: CONFIRMED, in three
stacked parts.**

1. **No re-read, ever, after the first cell delivery.** The
   service's `evaluate()` feeds `SignalReader.read()` three
   callback-cached fields — `lastDisplayInfo`,
   `lastSignalStrength`, `lastCells`. `read()` takes its live
   `tm.getAllCellInfo()` fallback ONLY when the cells argument
   is null; once the first cell delivery lands, the service
   never takes a fresh synchronous read again for the rest of
   the run. `requestCells()` (requestCellInfoUpdate) is invoked
   only from the display-info and service-state listeners, and
   that API is platform rate-limited besides.
2. **No timer.** All four relevant listeners are registered
   (DisplayInfo, SignalStrengths, ServiceState, CellInfo) —
   coverage on paper is complete — but the service repainted
   ONLY when a callback fired. Android throttles/coalesces
   TelephonyCallback delivery to background processes; during a
   callback drought the radio can drift (level moves, cell
   pattern changes) while `evaluate()` never runs at all, so
   the shade keeps the last painted text indefinitely.
3. **The app looks fresh by contrast, which is exactly Chris's
   report.** MainActivity registers the same callbacks while
   FOREGROUND (prompt delivery) AND re-reads every 5 s
   (REFRESH_MS) with a fresh `requestCellInfoUpdate` on every
   refresh. Tapping the notification opens that activity and an
   immediate fresh render — "the new updates are there" — while
   the shade behind it still shows the service's last paint.

## Fix (SignalWatchService.java only)

1. **15-second self-refresh tick.** A main-looper Handler
   runnable is armed in `onCreate` and re-arms itself each run.
   Each tick: synchronously refresh `lastCells` via
   `tm.getAllCellInfo()` (the same live read `read()` itself
   uses; the system keeps that cache current — cheap, no modem
   wake), nudge `requestCells()` for an async modem-fresh
   delivery, then `evaluate()`. A non-empty fresh list replaces
   the cache; an empty one is ignored so a momentarily empty
   system cache cannot flap the painted state. Callbacks still
   repaint the instant a real change arrives — the tick adds no
   debounce; it only bounds shade staleness to ≤15 s when
   callbacks are throttled. Interval rationale: the activity's
   5 s cadence serves a screen being looked at; 15 s keeps the
   shade never visibly behind at the cost of one cached read +
   recompute per tick, repainting only on actual change.
   Lifecycle: the handler is disarmed in `onDestroy`, and the
   tick body no-ops unless `WatcherState.isEnabled()` — a
   stopped watcher is never resurrected by it.
2. **Repaint key = the full notification text.** `evaluate()`
   now computes `text = notificationText(snap)` first and keys
   on `text + '|' + carrierText` (carrier is the one extra
   field the widget shows). If any displayed character changes,
   the notification repaints — by construction, not by field
   bookkeeping.
3. **Untouched, per the v1.8 contract:** the deleteIntent →
   ACTION_REASSERT clear-all revival, startForeground-based
   repaints (no `notify()` anywhere in the repaint path), the
   Stop action and its no-resurrection guards, verdict logic,
   the Data network row, the widget, all evidence lines, the
   notification text format. **No new permissions.**

## Proof — Chris's scenario traced through old and fixed code

**Old (v1.8):** watcher paints "5G NSA · n77 · Signal: Good
(2/4)" from the registration-time callbacks. Chris walks to a
weaker spot; the level drops and the cell pattern shifts, but
One UI delivers no telephony callback to the background service
for a long stretch, and nothing else calls `evaluate()` — there
is no timer and `lastCells` is never re-read (the live fallback
in `read()` is unreachable once cells are non-null). Shade:
unchanged, indefinitely. Chris taps the notification →
MainActivity (foreground callbacks + 5 s periodic + fresh
requestCellInfoUpdate per refresh) renders the current state at
once. Matches his report word for word. ✗

**Fixed (v1.9):** same walk. At the next tick — at most 15 s
later — the service re-reads the cells synchronously, `fill()`
re-derives verdict/band/level from the fresh pattern (it also
re-reads the live data/voice/service types from
TelephonyManager on every evaluate, as before), the text
differs from the last painted text, the key differs, and
`evaluate()` re-asserts the notification through
`startForeground()` with the new text. Swipe down at any point
after that tick: the shade already matches what the app would
show. If a callback fires first, the repaint is immediate and
the tick simply finds nothing to change. Clear-all behaviour is
the v1.8 trace unchanged: dismissal → deleteIntent →
ACTION_REASSERT → instant re-post, now also guaranteed fresh
within one tick. Stop stays final: toggle off persists
`enabled=false`, `stopForeground(REMOVE)` fires no
deleteIntent, `onDestroy` disarms the tick. ✔

## Artifact

- File: `cassidy-signal-check-v1.9.apk`
- Size: **41,928 bytes**
- SHA-256: **e93b91218d1de2f144ee7d2d2fb64704f6ef24a587f18b3d905cec0530cb5037**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **10** /
  versionName **1.9** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v1.8, so it installs as
  an in-place **update over v1.8**.
- Built with `manual-build/build-v1.9.sh` (same daemon-free pipeline;
  version bumped in `app/build.gradle`, `AndroidManifest.xml` — the
  manifest is what aapt2 link stamps — and the script's BuildConfig).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v1.9.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.8 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **10**, versionName **1.9**, label "Cassidy Signal Check".
- **Permission diff vs v1.8: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  no new permissions.
- Dex check: classes.dex still contains the v1.8 machinery
  (`WATCH_REASSERT`, `NOTIFICATION_DISMISSED`) — the clear-all
  revival ships intact alongside the new tick.

## First-run steps for v1.9 (for Chris)

1. Install `cassidy-signal-check-v1.9.apk` over v1.8 (My Files →
   Downloads → tap it → Update). No new permission prompt.
2. With the watcher on, note what the shade notification says,
   then walk somewhere the signal changes (or wait and watch it
   across a band flip). Swipe down within half a minute: the
   notification should already show the new state — **no tap
   needed**. It re-reads itself every 15 seconds now.
3. Re-run the v1.8 checks to confirm no regression: **Clear all**
   → the notification comes right back on its own; **Stop
   watcher** → it goes away and stays away.

## Publish state

- **Nothing is published** — v1.9 waits for Chris's on-device
  verification, like every earlier version. (The store-program
  run in flight is publishing v1.8; if Chris verifies v1.9, a
  later run updates the release.)

---

# Cassidy Signal Check v2.0 — Watcher refresh rebuilt (Dec 28, 2026)

**Chris's device report (on v1.9, minutes after installing):**
"It still did it — it showed 5G and then when I clicked on it
it opened the app and put 5G NSA, then I checked the
notification and it showed 5G NSA. So it's still not
updating." The shade notification sat at a stale plain "5G"
while the phone sat idle; only opening the app flipped it to
"5G NSA", after which the shade updated too. **Caveat, stated
plainly:** it is not 100% certain the phone was running v1.9
for that test (an install-over that didn't take would show the
identical symptom on v1.8, which has no tick at all). v2.0
cannot retroactively settle which build he ran — so v2.0 makes
the app self-identifying (version line on the app screen, set
from BuildConfig) and makes staleness itself visible (the
Updated stamp), so the next report carries its own evidence.

## Diagnosis — v1.9's tick, traced to the failure

All three suspects are facets of one architecture flaw:
**everything in the v1.9 service rode the main looper, and its
only synchronous re-read could not cover display info.**

- **(a) Main-looper Handler stalls while idle — SUPPORTED,
  primary.** The v1.9 tick was `Handler(Looper.getMainLooper())`
  + `postDelayed(15 s)`. `postDelayed` is timed on
  `SystemClock.uptimeMillis()`, which **stops advancing while
  the CPU is suspended** — on an idle, screen-off phone the
  15 s delay stretches to many minutes of wall time, and One
  UI's background deferral of a foreground-service process's
  main looper compounds it. Decisively, the TelephonyCallback
  was registered with `getMainExecutor()`, so callback
  delivery stalled on the same looper. When Chris opened the
  app, the process foregrounded, the looper drained, the
  overdue tick and the queued callbacks ran, and the service
  repainted — "it updated once I opened the app," exactly as
  reported.
- **(b) Tick read stale data — SUPPORTED, contributing.** The
  tick's only guaranteed-fresh input was `tm.getAllCellInfo()`,
  the synchronous system cache. The verdict's SA/NSA
  distinction also needs the display info (NR override), which
  has **no synchronous getter** — it only ever arrives via
  `DisplayInfoListener`. And `requestCellInfoUpdate` is
  asynchronous and platform rate-limited; the v1.9 tick called
  `evaluate()` synchronously right after requesting, so it
  judged with whatever the caches already held.
- **(c) evaluate() ran on unchanged callback-cached inputs —
  SUPPORTED, same mechanism as (b).** `lastDisplayInfo` and
  `lastSignalStrength` mutate only inside callbacks; with
  delivery stalled per (a), evaluate() recomputed from stale
  inputs, the full-text key was unchanged, and nothing
  repainted — indefinitely.

## Fix (SignalWatchService.java rebuilt; MainActivity + both layouts + SignalWidgetProvider touched)

1. **The watcher owns a thread now.** A single-thread
   `ScheduledExecutorService` ("signal-watch") owns ALL watcher
   work: the TelephonyCallback is registered with **this
   executor** (never `getMainExecutor()`), Wi-Fi events are
   posted to it, `requestCellInfoUpdate` delivers to it, and
   every `evaluate()` runs on it, serialized. `onStartCommand`
   still posts the immediate `startForeground()` on the main
   thread (the FGS contract), then hands everything else to the
   watcher thread. Nothing in the refresh path depends on the
   main looper being awake or drained — suspect (a)'s stall
   surface is gone.
2. **Every cycle forces a fresh snapshot** (every 30 s,
   `scheduleWithFixedDelay` — no catch-up bursts after a
   stall):
   - **Re-register the TelephonyCallback.** Registration makes
     the system deliver the CURRENT display info, service
     state, signal strength and cell info immediately. This is
     the only route to a fresh `TelephonyDisplayInfo` (no
     synchronous getter exists) and it is immune to the
     ongoing-delivery throttling that starved v1.8/v1.9. Each
     delivery evaluates on arrival — this is what "repaint from
     its delivered result" means here, and it defeats suspects
     (b) and (c): the inputs are force-refreshed, not merely
     re-read from callback caches.
   - **`requestCellInfoUpdate`** for a modem-fresh cell scan;
     its delivery likewise evaluates on arrival.
   - **A synchronous floor** queued behind those deliveries on
     the same thread: `getAllCellInfo()` re-read + a **forced**
     `evaluate()`, so every cycle completes with a repaint
     derived from a fresh read even if both async paths are
     throttled — and re-arms the backstop (below).
   Callbacks still repaint the instant a real change is
   delivered; the cycle is a staleness bound, not a debounce —
   the v1.1 discipline is unchanged.
3. **AlarmManager backstop for the suspended CPU.** A thread
   cannot wake a suspended processor, so a chained
   `setAndAllowWhileIdle(ELAPSED_REALTIME_WAKEUP, …)` alarm is
   armed +90 s out and **re-armed after every completed cycle
   and at every start**: while the executor is healthy the
   alarm stays ~90 s in the future and effectively never fires
   (no extra wakeups); if the schedule itself stalls — frozen
   process, suspended CPU — the alarm fires, delivers
   `ACTION_REFRESH` to the service, and a cycle runs (if the
   process was killed while enabled, the same intent restarts
   the service through the full start path, consistent with
   v1.4's restart philosophy). Deliberate exclusions, both
   because they would break the no-new-permissions rule:
   **no exact alarms** (`SCHEDULE_EXACT_ALARM`) and **no wake
   lock** (`WAKE_LOCK`). Honest floor: in deep Doze the system
   may defer while-idle alarms to its ~9-minute per-app quota,
   so the worst-case stamp cadence in deep Doze is ~9 minutes;
   in ordinary screen-off idle it is ~90 s, and whenever the
   CPU is awake the executor's 30 s cycle governs. The backstop
   is cancelled in `onDestroy`, and an `ACTION_REFRESH`
   arriving with the watcher disabled stops the service
   without painting — a stopped watcher is never resurrected.
4. **Staleness is now VISIBLE.** The notification carries
   **"Updated HH:MM:SS"** — as the sub-text and as a second
   line of the expanded BigText — set at every repaint from a
   fresh read. (The v1.8 ACTION_REASSERT instant re-post keeps
   the previous stamp: a re-assertion is not a fresh read, and
   the notification must not claim otherwise; a fresh evaluate
   follows immediately.) Because the stamp is a displayed value
   that changes every cycle, cycle-completion evaluates repaint
   unconditionally (`force`); callback evaluates remain
   change-driven on the v1.9 full-text key. The widget gains a
   compact **"as of h:mm a"** line (`widget_line5`), stamped at
   every repaint — the service repaints the widget on every
   evaluate, so it advances on the same cadence while the
   watcher runs, and otherwise honestly shows the last repaint.
5. **Self-identifying build.** The app screen shows **"v2.0"**
   under the title, set from `BuildConfig.VERSION_NAME` in
   `MainActivity.onCreate` — it cannot drift from the installed
   build, so any future screenshot or report names its build.

**Preserved, per the brief:** the v1.8 clear-all revival
(deleteIntent → ACTION_REASSERT → startForeground re-assert),
the v1.9 full-notification-text repaint key, the Stop action
and its no-resurrection guards (enabled persisted before
stop; programmatic removal never fires the deleteIntent; the
new backstop checks the same preference), verdict logic, the
Data network row, all evidence lines, widget behaviour beyond
the added as-of line. **No new permissions; no INTERNET.**

## Proof — Chris's scenario traced through v1.9 and v2.0

**v1.9 (failing):** watcher paints "5G" from registration-time
callbacks. The phone sits idle; the radio settles into the
EN-DC pattern (LTE anchor + NR leg → "5G NSA"). The CPU
suspends; uptime freezes; the 15 s main-looper tick stretches
indefinitely, and display-info/cell callbacks queue on the
same stalled looper. `evaluate()` either never runs or runs
on the stale `lastDisplayInfo`/cached cells — key unchanged,
no repaint. Shade: "5G", indefinitely. Chris taps the
notification → the process foregrounds, the looper drains,
MainActivity's own foreground callbacks + 5 s re-reads render
"5G NSA", the service's queued work runs and repaints the
shade. Matches his report word for word. ✗

**v2.0 (fixed):** same idle sit. The watcher thread's 30 s
cycle re-registers the callback; the system redelivers the
current display info + cell pattern on the watcher thread;
`evaluate()` repaints "5G NSA" with a fresh Updated stamp —
no app open, no main looper involved. If the CPU is
suspended when the cycle comes due, the chained
while-idle WAKEUP alarm (≤90 s out, or the ~9-minute Doze
quota at worst) fires `ACTION_REFRESH` and the same cycle
runs. The stamp advancing on its own, phone untouched, is
the on-device proof; a stamp frozen for many minutes in
ordinary idle is the on-device disproof, and it will be
visible in any screenshot Chris sends because the app screen
now also names its build. ✔ (by construction — see the
honesty note)

## What cannot be proven without the device

The build VM has no Samsung hardware and no One UI freezer to
test against. What is proven here: the code paths above, the
APK's contents and signature, and the removal of every
main-looper dependency from the refresh path. What only
Chris's phone can prove: that One UI lets the watcher thread
and the while-idle alarm run as designed on his unit. That is
precisely why the Updated stamp exists — it is the proof
instrument. His test: install v2.0 (the screen will say
"v2.0"), turn the watcher on, leave the phone untouched,
screen off, for several minutes, then swipe down: the verdict
should already read the current state and the Updated time
should be within the last cycle or two — never older than
~90 s in ordinary idle. Then Clear all (must revive, v1.8)
and Stop watcher (must stay away).

## Artifact

- File: `cassidy-signal-check-v2.0.apk`
- Size: **41,928 bytes**
- SHA-256: **e2c9bd6e0889449915c150ed6738b70e390f35429c7a0ef9a32b59d5a8a11818**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **11** /
  versionName **2.0** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v1.9, so it installs as
  an in-place **update over v1.9**.
- Built with `manual-build/build-v2.0.sh` (same daemon-free pipeline;
  version bumped in `app/build.gradle`, `AndroidManifest.xml` — the
  manifest is what aapt2 link stamps — and the script's BuildConfig).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v2.0.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v1.9 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **11**, versionName **2.0**, label "Cassidy Signal Check".
- **Permission diff vs v1.9: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  and specifically **no WAKE_LOCK and no SCHEDULE_EXACT_ALARM** —
  the backstop is built from `setAndAllowWhileIdle`, which needs
  neither.
- Dex check: classes.dex contains the new machinery
  (`WATCH_REFRESH`, `setAndAllowWhileIdle`, the "signal-watch"
  thread name, the "Updated " and "as of " literals) AND the
  retained v1.8 machinery (`WATCH_REASSERT`,
  `NOTIFICATION_DISMISSED`).

## First-run steps for v2.0 (for Chris)

1. Install `cassidy-signal-check-v2.0.apk` over v1.9 (My Files →
   Downloads → tap it → Update). No new permission prompt.
   Confirm the screen says **v2.0** under the title.
2. Watcher on. Note the shade notification: it should read the
   current verdict plus an **Updated** time a few seconds old.
3. **The idle test:** leave the phone untouched, screen off,
   for several minutes. Swipe down — the verdict should
   already be current (e.g. "5G NSA" if that's the pattern)
   and the Updated time recent — **no tap needed**. If you
   cross an NSA↔SA/LTE boundary (drive, move between spots),
   the shade should show it within a cycle or two on its own.
4. Re-run the earlier checks: **Clear all** → the notification
   comes right back (with its previous Updated stamp, then a
   fresh one within a cycle); **Stop watcher** → it goes away
   and stays away.

## Publish state

- **Nothing is published** — v2.0 waits for Chris's on-device
  verification, like every earlier version.

---

# Cassidy Signal Check v2.1 — Resurrected notification must not settle on stale text (Dec 28, 2026)

**Chris's device report (isolated precisely by his own testing):**
"when I clear the notifications and it stays, that's when it
goes back to just showing 5G, when on the app it's 5G NSA. So
every time I clear the notifications and it comes back, it's
not updating." Sequence: watcher notification current in the
shade → Clear all → the v1.8 reassert resurrects it → the
resurrected notification shows plain **"5G"** while the live
state (and the app) say **"5G NSA"** — and it stays stale.
**Caveat, stated plainly (same as v2.0's):** it is not certain
whether this test ran on v1.9 or on the just-delivered v2.0.
Both holes below exist in the v2.0 source regardless (and the
reassert hole exists in v1.9 in stronger form — cache re-post,
cache-only evaluate, no forced snapshot anywhere), so v2.1
fixes them there.

## Diagnosis — Chris's clear-and-return traced through the v2.0 code

1. Shade current: `lastNotificationText` holds the last painted
   text, `lastStateKey` its key, `lastFreshPaintAtMs` its stamp.
2. Clear all → the notification's deleteIntent fires →
   `WatcherNotificationReceiver` (watcher still enabled) →
   `startForegroundService(ACTION_REASSERT)`.
3. The REASSERT branch instantly re-posts the **cached**
   `lastNotificationText` with its original stamp — by design,
   for foreground-service continuity. That part is fine *only
   if* a forced fresh snapshot follows. In v2.0 it did not:
4. The follow-up was
   `postToWatcher(() -> { registerCallbackIfPossible();
   lastStateKey = null; evaluate(false); })`.
   - **`registerCallbackIfPossible()` is a no-op here.** It
     returns at once when `callbackRegistered` is true — and a
     dismissal never unregisters the callback. So the reassert
     triggers **no re-registration and no forced redelivery**
     of display info, and the path never calls
     `requestCells()` either. No fresh data is requested,
     anywhere, in the whole path.
   - **`evaluate(false)` then certifies the cache as fresh.**
     With `lastStateKey` nulled, the key cannot match, so the
     evaluate force-repaints from the same callback caches
     (`lastDisplayInfo`, `lastSignalStrength`, `lastCells`) —
     and `evaluate()` sets `lastFreshPaintAtMs = now`. If the
     caches held the "5G" inputs, the resurrected notification
     is repainted "5G" **with a brand-new Updated stamp**: the
     stale frame doesn't just come back, it settles in looking
     verified. The v2.0 report's "a fresh evaluate follows
     immediately" was true about timing and false about data.
5. **How the cache came to hold "5G" while the radio already
   said NSA — the cycle ordering race.** `runRefreshCycle()`
   ran `reregisterCallback(); requestCells();
   postToWatcher(floor)`. The re-registration's initial
   redelivery is posted to the watcher executor **by the
   telephony framework, asynchronously** — no code ordered it
   against the floor task posted a moment later; the v2.0
   report's "queued BEHIND those deliveries" was an assertion
   the code never enforced. When the floor won the race, its
   completing `evaluate(true)` computed from the
   pre-redelivery `lastDisplayInfo` (its synchronous
   `getAllCellInfo()` re-read could refresh cells, never
   display info — there is no synchronous getter) and
   force-painted + fresh-stamped that verdict. In Chris's
   EN-DC state the NSA call needs the NR_ADVANCED display info
   *together with* the LTE-anchor + NR-leg cell pattern
   (`nrHeadline`); a floor ahead of the display-info
   redelivery paints plain "5G" into `lastNotificationText` —
   the exact cache step 3 resurrects.

**Which hole produced the frame Chris saw? Both, in sequence:**
hole 2 (the cycle race) is how the cache diverged from the
radio; hole 1 (the reassert's cache re-post + cache-only,
fresh-stamping evaluate, with no forced snapshot anywhere in
the path) is what resurrected that cache on Clear all and made
it *stay* wrong instead of healing within seconds.

## Fix (SignalWatchService.java only)

- **One routine: `forceFreshSnapshot()`.** The cycle, the
  AlarmManager backstop refresh, and now the dismissal
  reassert all drive the same forced snapshot:
  1. **Always re-register** the TelephonyCallback (unregister
     + register via `reregisterCallback()`) — never the
     register-if-possible no-op — forcing immediate redelivery
     of the current display info / service state / signal /
     cells onto the watcher thread, each delivery evaluating
     on arrival;
  2. **`requestCellInfoUpdate`** for a modem-fresh cell scan,
     its delivery likewise evaluating on arrival;
  3. **A completing task scheduled `SNAPSHOT_SETTLE_MS`
     (1.5 s) out**: a synchronous `getAllCellInfo()` re-read
     taken at completion time, then a forced `evaluate(true)`
     and the backstop re-arm. The settle removes the ordering
     race by construction — the redelivery posts at
     registration time, effectively immediately, so it is
     always enqueued (and, evaluating on arrival, usually
     already painted) long before the completion runs, and the
     completion's cell input is a fresh synchronous read, not
     a cache. 1.5 s keeps the corrected repaint within a
     couple of seconds of the trigger while being un-losable
     by an immediate-delivery post.
- **The reassert path, fixed:** the instant cached re-post is
  kept (foreground-service continuity), still carrying its
  **original** Updated stamp — honest, because a re-assertion
  is not a fresh read. The v2.0 cache-evaluate is **gone**:
  nothing in the reassert path repaints from the caches or
  stamps them fresh anymore. Instead the branch posts
  `forceFreshSnapshot()`, so the corrected text (from the
  delivered redelivery / cell update) and a truthful fresh
  stamp land within ~a second typically, 1.5 s at the floor,
  every time.
- **Preserved, per the brief:** the clear-all revival itself
  (the notification still comes back — instantly), the Stop
  action and every no-resurrection guard (the enabled
  preference is checked in the receiver, in `onStartCommand`,
  and inside `forceFreshSnapshot()` and its completion), the
  v2.0 watcher thread + 30 s cycle + while-idle backstop, the
  v1.9 full-text repaint key, the Updated stamp, verdict
  logic, the Data network row, all evidence lines, widget
  behaviour. **No new permissions; no INTERNET.**

## Proof — the fixed sequence

Same clear: deleteIntent → receiver → REASSERT → instant
re-post of the cached text with its **old** stamp (the shade
is back, visibly as-of its last true read) → watcher thread
runs `forceFreshSnapshot()`: unregister + register forces the
system to redeliver the *current* display info (NR_ADVANCED)
and cell pattern (LTE B2 anchor + NR n77 leg) → the display
-info delivery evaluates on arrival and repaints **"5G NSA"**
with a fresh stamp, typically within a second of the clear →
the settle completion at 1.5 s re-reads cells synchronously
and force-evaluates from the delivered data, confirming the
same text and stamp even if a delivery was throttled. The
resurrected notification can still *appear* with the old text
for the instant the FGS re-assertion requires — it can no
longer *settle* there, and its stamp never claims a freshness
the data doesn't have. In the cycle, the same settle means a
completing evaluate can never again run ahead of the
redelivery it was supposed to judge.

**What cannot be proven without the device** (unchanged
honesty): that One UI delivers the re-registration redelivery
as promptly on Chris's unit as the platform contract says.
The Updated stamp remains the proof instrument — after Clear
all, it must show a time within a couple of seconds of the
clear, next to the corrected verdict.

## Artifact

- File: `cassidy-signal-check-v2.1.apk`
- Size: **41,928 bytes**
- SHA-256: **dd5750648c31308fa4c0d03bb36db0074f8e8549ef778df0c6abfb2b331bd5ea**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **12** /
  versionName **2.1** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v2.0, so it installs as
  an in-place **update over v2.0**.
- Built with `manual-build/build-v2.1.sh` (same daemon-free pipeline;
  version bumped in `app/build.gradle`, `AndroidManifest.xml` — the
  manifest is what aapt2 link stamps — and the script's BuildConfig;
  the app screen's version line reads BuildConfig, so it shows
  "v2.1" automatically).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v2.1.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v2.0 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **12**, versionName **2.1**, label "Cassidy Signal Check".
- **Permission diff vs v2.0: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  no WAKE_LOCK, no SCHEDULE_EXACT_ALARM.
- Dex check: classes.dex contains the new machinery
  (`forceFreshSnapshot` — definition + call reference,
  `reregisterCallback`, the "signal-watch" thread name) AND the
  retained machinery (`WATCH_REASSERT`, `WATCH_REFRESH`,
  `NOTIFICATION_DISMISSED`, `setAndAllowWhileIdle`, the
  "Updated " stamp literal).

## First-run steps for v2.1 (for Chris)

1. Install `cassidy-signal-check-v2.1.apk` over v2.0 (My Files →
   Downloads → tap it → Update). No new permission prompt.
   Confirm the screen says **v2.1** under the title.
2. Watcher on, shade showing the current verdict (where you
   are: **5G NSA**).
3. **The exact test that failed:** hit **Clear all**. The
   notification comes right back — possibly wearing the
   previous text for a moment — and within a couple of seconds
   it must correct itself to the live verdict (**5G NSA**)
   with an **Updated** time a couple of seconds old. It should
   never sit at plain "5G" while the app says NSA.
4. Repeat Clear all a few times, and once after the phone has
   sat idle a while — same result each time.
5. Unchanged checks: **Stop watcher** → the notification goes
   away and stays away; the idle test from v2.0 (stamp keeps
   advancing on its own) still applies.

## Publish state

- **Nothing is published** — v2.1 waits for Chris's on-device
  verification, like every earlier version.

---

# Cassidy Signal Check v2.2 — One canonical read path: the watcher now eats what the app eats (Dec 28, 2026)

**Chris's device report (two screenshots in the same minute,
~3:56 PM ET, on v2.1 — the app header itself reads "v2.1"):**
- **App (foreground):** headline **"5G NSA"**; Display info:
  LTE, override NR_ADVANCED; Serving: LTE B2 anchor + NR n77
  leg connected; Data network: **5G NSA**; NR band n77,
  NR-ARFCN 647328, NR PCI 75, SS-RSRP −96 dBm; LTE B2,
  EARFCN 1150, RSRP −92 dBm; Signal level 3 of 4 (Great);
  Wi-Fi Off.
- **Notification (shade, same moment):** the watcher
  notification's content text reads **"LTE"** — not a stale
  "5G", not "5G NSA". The watcher computed a *different
  verdict* from the app at the same moment on the same
  radio. This is not (only) a refresh-timing problem: the
  service's snapshot inputs diverge from the activity's.

## Diagnosis — input by input, service vs activity

Both paths end in the same `SignalReader.read()` /
`fill()`; the verdict rules are shared and, as the app
proves on this radio, correct. The inputs are not shared.
Compared against **MainActivity** (the canonical path):

| Input | MainActivity (app) | SignalWatchService (v2.1) |
|---|---|---|
| Display info | Own `SignalCallback.onDisplayInfoChanged` (MainActivity.java, SignalCallback) | Own `WatchCallback.onDisplayInfoChanged` — same class of source |
| Signal strength | Own callback | Own callback — same |
| **Cell list** | **ONLY `requestCellInfoUpdate` deliveries** (`refresh()` → `tm.requestCellInfoUpdate(...)`, MainActivity.java:288; stored verbatim in `lastCells`); before the first delivery `lastCells == null`, so `read()` takes its synchronous `getAllCellInfo()` fallback (SignalReader.java:138) | **THREE writers**: (1) `WatchCallback.onCellInfoChanged` — the callback implemented `TelephonyCallback.CellInfoListener` (SignalWatchService.java:359, :381), which MainActivity's callback does **not** implement; (2) `requestCells()`' `requestCellInfoUpdate` delivery (:735) — the one shared source; (3) the `forceFreshSnapshot` settle task's synchronous `tm.getAllCellInfo()` overwrite (:599) |
| Listener set | DisplayInfo + SignalStrengths + ServiceState | DisplayInfo + SignalStrengths + ServiceState + **CellInfoListener** |

**The divergent inputs, named:**

1. **The CellInfoListener (cache-fed cells).**
   `TelephonyCallback.CellInfoListener` deliveries hand
   over the system's **cached** cell list — the same list
   `getAllCellInfo()` serves — not a modem-fresh scan.
   Every such delivery overwrote the service's cell input,
   at any time, for the whole run.
2. **The settle task's `getAllCellInfo()` overwrite.**
   Every `forceFreshSnapshot` (the 30 s cycle, the backstop,
   the reassert) completed by replacing the cell input with
   the cached list whenever non-empty and then
   force-evaluating — so the cycle's completing paint, the
   one carrying the freshest Updated stamp, was computed
   from the cache **even when `requestCells()` had
   delivered a fuller scan moments earlier**. The scan list
   could only win in the window between its delivery and
   the next cache write. The divergence was not a rare
   race; it was the cycle's designed final input.

**Why the cache loses the leg on this phone.** Chris's
EN-DC NR leg is present but **unregistered**, with a
connection status that is neither PRIMARY_SERVING nor
SECONDARY_SERVING (the device behaviour documented since
v1.6). The modem-fresh `requestCellInfoUpdate` scan returns
it — the app's NR-ARFCN 647328 / PCI 75 / SS-RSRP −96 are
read off exactly that list. The cached list omits it, so a
cache-fed `CellFacts.absorb()` never sees a `CellInfoNr`:
`facts.nr == null`, hence **`nrLegPresent()` is false**.

**Branch arithmetic on Chris's exact state** (display
type LTE, override NR_ADVANCED, B2 anchor + n77 leg),
through `SignalReader.fill()`:

- **Activity:** displayInfo = (LTE, NR_ADVANCED) → the
  NR_ADVANCED branch → `nrHeadline(facts)`: scan-fed facts
  give `lteServing == true` (B2 registered) and
  `nrLegPresent() == true` → **"5G NSA"**. ✔ the app
  screenshot.
- **Service (v2.1), best case:** display info current
  (NR_ADVANCED) but cells cache-fed → `nrHeadline`:
  `lteServing` true, `nrLegPresent()` false, `nrServing`
  false → **"5G"** — already a verdict the app never
  reaches on this radio.
- **Service (v2.1), the photographed frame:** with the
  display-info input also not presenting NR_ADVANCED at
  paint time (null → `netType` falls back to
  `getDataNetworkType()` = LTE, override NONE; or a
  pre-redelivery display info), `fill()` takes the LTE
  branch: `nrLegPresent()` false → **"LTE"**, evidence
  "Display info: LTE, no NR leg connected." The bare
  one-word content text in the screenshot is that branch's
  signature: with no NR cell in facts, `bandText` carries
  no NR band and the verdict stands alone at the front of
  the notification text.

Either way, no cache-fed paint can reach "5G NSA": the
leg that decides the verdict is invisible to the service's
dominant cell sources, while the activity — which never
touches the cache once its scan deliveries start — sees
it on every read.

## Fix (SignalWatchService.java only — SignalReader and MainActivity untouched)

ONE canonical read path: the service now obtains every
input exactly as MainActivity does.

- **`CellInfoListener` removed.** `WatchCallback` now
  implements exactly the activity's listener set
  (DisplayInfo, SignalStrengths, ServiceState). Cell
  changes reach the service the way they reach the
  activity: the display-info and service-state callbacks
  each trigger a fresh scan.
- **The cell input is scan-only.** The field (renamed
  `lastScanCells`, so the invariant is greppable) is
  written **only** by `requestCells()`'
  `requestCellInfoUpdate` delivery, stored verbatim —
  precisely MainActivity's `lastCells` discipline. It
  stays null until the first delivery lands, in which
  window `SignalReader.read()` takes its synchronous
  fallback — the same window and the same fallback as the
  activity's first render.
- **The settle task no longer reads cells.**
  `forceFreshSnapshot`'s completing task now only forces
  `evaluate(true)` from the delivered inputs (the
  re-registration's display info + the scan delivery) and
  re-arms the backstop. If a scan delivery is throttled
  past the settle, the completion evaluates with the
  previous scan list — which is also what the activity
  renders with between deliveries — and the delivery
  repaints on arrival.
- **No `getAllCellInfo()` call remains anywhere in the
  service.** The only ones left in the app are
  `SignalReader.read()`'s null-cells fallback and
  `readWidget()`'s widget read — both pre-existing, both
  shared with / identical for the foreground path.
- **Preserved entire:** the watcher thread, the 30 s
  forced cycle, the AlarmManager while-idle backstop,
  clear-all revival (instant cached re-post with its
  original stamp, then the same `forceFreshSnapshot`), the
  Updated stamp, the full-text repaint key, the Stop /
  no-resurrection guards, verdict logic, the Data network
  row, all evidence lines, widget behaviour. **No new
  permissions; no INTERNET.**

**Honest limit, stated plainly:** what the code proves is
that the two paths ate different inputs and that the
cache-fed inputs make "5G NSA" unreachable — the branch
arithmetic above is deterministic. Which individual paint
produced the photographed frame (a cycle completion vs an
interim cache-fed evaluate, and the exact display-info
value it held) cannot be reconstructed from off-device;
the fix removes the whole class rather than one instance
of it: with scan-only inputs there is no longer a second
cell source for the service to disagree with the app
about. (Out of scope, noted for completeness: the
home-screen *widget's* own `readWidget()` read is a
separate pre-existing surface that also reads the cached
list; it is not the notification and was not part of
Chris's report.)

## Proof — the unified path on Chris's exact state

Same radio (B2 anchor + unregistered n77 leg + NR_ADVANCED
override), v2.2 service: cycle/reassert fires
`forceFreshSnapshot` → callback re-registration redelivers
display info (LTE, NR_ADVANCED) → `requestCells()` issues
`requestCellInfoUpdate` → the scan delivery — the same list
the app reads, n77 leg present — lands in `lastScanCells`
and evaluates on arrival: NR_ADVANCED branch →
`nrHeadline`: `lteServing && nrLegPresent()` → **"5G NSA"**,
painted as "5G NSA · n77 · Signal: Great (3/4)" — the
app's verdict, from the app's inputs. The settle completion
1.5 s later force-evaluates the same delivered inputs and
confirms the same text with a fresh Updated stamp. The
shade and the screen now share one read path; they can
differ only by the ≤30 s cycle cadence, never by verdict
rules or cell sources.

## Artifact

- File: `cassidy-signal-check-v2.2.apk`
- Size: **41,928 bytes**
- SHA-256: **c1fcee2179d5b9642a5ec358f7fd16a58dca36cef22bd0a7fd5de251e149bfd6**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **13** /
  versionName **2.2** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v2.1, so it installs as
  an in-place **update over v2.1**.
- Built with `manual-build/build-v2.2.sh` (same daemon-free pipeline;
  version bumped in `app/build.gradle`, `AndroidManifest.xml` — the
  manifest is what aapt2 link stamps — and the script's BuildConfig;
  the app screen's version line reads BuildConfig, so it shows
  "v2.2" automatically).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v2.2.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v2.1 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **13**, versionName **2.2**, label "Cassidy Signal Check".
- **Permission diff vs v2.1: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  no WAKE_LOCK, no SCHEDULE_EXACT_ALARM.
- Dex check: classes.dex contains the new field
  (`lastScanCells`) and all retained machinery
  (`forceFreshSnapshot`, `reregisterCallback`,
  `WATCH_REASSERT`, `WATCH_REFRESH`, `NOTIFICATION_DISMISSED`,
  `setAndAllowWhileIdle`, the "Updated " stamp literal, the
  "signal-watch" thread name) — and **`onCellInfoChanged`
  occurs 0 times** (v2.1's dex: 1) — no class in the app
  implements CellInfoListener anymore.

## First-run steps for v2.2 (for Chris)

1. Install `cassidy-signal-check-v2.2.apk` over v2.1 (My Files →
   Downloads → tap it → Update). No new permission prompt.
   Confirm the screen says **v2.2** under the title.
2. Watcher on. Where you are (NSA coverage), open the app and
   check the shade in the same moment: **both must say
   5G NSA** — the notification may trail a change by up to
   one 30 s cycle, but it must never settle on "LTE" (or
   plain "5G") while the app says NSA.
3. Repeat the Clear-all test from v2.1: the notification
   returns at once and corrects itself from the forced
   snapshot within a couple of seconds — to the same verdict
   the app shows.
4. Unchanged checks: the idle test (Updated stamp keeps
   advancing on its own, phone untouched) and **Stop
   watcher** (notification goes away and stays away).

## Publish state

- **Nothing is published** — v2.2 waits for Chris's on-device
  verification, like every earlier version.

---

# Cassidy Signal Check v2.3 — Starved inputs can no longer corrupt the shade (Dec 28, 2026)

**Chris's device report (video, 4:11 PM ET, on v2.2 — the
app NOT opened before the shade check):**
- **Shade:** watcher notification reads **"5G · Signal:
  Fair (1/4)"** — plain "5G" headline, **no band text**.
- **App (opened after):** headline **"5G SA"**; Display
  info: NR (5G), override NR_ADVANCED; Serving: NR n77
  only — no LTE anchor; Data network 5G SA; Voice NR (5G);
  NR-ARFCN 653952, PCI 75, SS-RSRP −99 dBm; Signal level
  1 of 4 (Fair) — the SAME level as the notification, so
  both describe the same moment.
- Pattern across the v2.1→v2.2 videos: after he opens the
  app, the notification heals to the app's verdict
  ("5G SA · n77"); left alone, it decays back to the
  less-specific headline. The app visit is still the
  healer. The v2.2 divergence itself is VERIFIED dead —
  the shade never says "LTE" anymore.

## Diagnosis — display info audited first, and not convicted

The prime suspect was the service's display-info input:
the SA verdict turns on TelephonyDisplayInfo (networkType
NR vs LTE, override NR_ADVANCED), and if the service's
snapshot were stale — e.g. still the pre-flip (LTE,
NR_ADVANCED) object — the flip to SA would be invisible
to it. Audited input by input against MainActivity:

| Aspect | MainActivity (app) | SignalWatchService (v2.2) |
|---|---|---|
| Registration site | `startCallbackIfPossible()`, from onResume/onRequestPermissionsResult | `registerCallbackIfPossible()`, from onStartCommand / forceFreshSnapshot |
| Executor | `getMainExecutor()` (main looper) | `watcherThread` (v2.0: deliberately off the main looper) |
| Registration lifetime | Registered once per onResume; unregistered only in onDestroy (onPause does NOT unregister) | Unregistered + re-registered every 30 s cycle by `reregisterCallback()` |
| Fresh pull | Registration itself (initial delivery) + change deliveries while foreground | Registration redelivery every cycle — the ONLY pull that exists: **TelephonyDisplayInfo has no synchronous getter** (SignalReader.read() receives it only as a callback-supplied parameter) |

So the service already exercises the platform maximum for
display info: a real unregister+register redelivery every
cycle (since v2.1, never the register-if-possible no-op),
on a live executor. No code path in the app can force it
further.

**And staleness there cannot produce the frame anyway.**
Trace the suspect combination — NR-only scan cells
(nrServing=true, lteServing=false) + STALE display info
(LTE, NR_ADVANCED) — through `SignalReader.fill()`:
netType=LTE, override=NR_ADVANCED → the NR_ADVANCED
branch → verdict = `nrHeadline(facts)`, which **never
looks at netType**: `lteServing` false, `nrServing &&
!lteServing` true → **"5G SA"**. The stale object yields
the RIGHT verdict off fresh cells. (The combination
yields "5G" only if the NR cell is present-but-not-
serving — but then `bandText` would read "n77", and the
shade showed no band text at all.)

**The combination that reproduces the photographed text
exactly** — verdict "5G", bandText EMPTY, level Fair:
the paint's effective cell input was **empty**
(facts.nr == null && facts.lte == null → bandText "",
every pattern test false). Under an empty cell input,
display info (LTE, NR_ADVANCED), (NR, NR_ADVANCED) and
(NR, NONE) ALL yield plain "5G" (the first two via
nrHeadline on all-false facts, the third via the NR
branch's undetermined else), and the level stays correct
because it comes from `lastSignalStrength` — and
SignalStrength is not location-gated. The band text is
the fingerprint: the service's last background paint ran
on no cells at all, whatever its display info held.

**Why the service's cell input is empty in the
background — the mechanism, with evidence:**
1. Cell info is location-gated data. The manifest's own
   ACCESS_FINE_LOCATION comment: "Android gates cell
   info (bands, PCI, RSRP) behind location permission:
   without it the OS returns an empty cell list." The app
   holds that permission in foreground-only form — the
   manifest declares **no ACCESS_BACKGROUND_LOCATION** —
   so while the process is background, this build serves
   the watcher's `requestCellInfoUpdate` an **empty
   list**: a redaction, provably not a measurement,
   because `fill()` reads `getServiceState()` and
   `getDataNetworkType()` synchronously (neither is
   location-gated) and the phone is in service — and an
   in-service phone has a serving cell by definition.
2. v2.2 made the redaction fatal: `requestCells()`'
   `onCellInfo` assigned `lastScanCells = cellInfo`
   **unconditionally** (SignalWatchService.java,
   requestCells). Every empty background delivery ERASED
   the last real scan; every later cycle — and the
   settle's forced evaluate — then computed from the
   erasure and repainted "5G" (fresh stamp and all).
3. **Heal-on-open:** the manifest declares no
   `android:process` — activity and service are ONE
   process. Opening MainActivity makes the process
   foreground, which un-gates location-gated delivery
   process-wide (and flushes deferred telephony change
   deliveries with it); the service's next scan lands
   real (NR-only, serving) and its own evaluate paints
   "5G SA · n77" — the v2.2 video's ending. Closing the
   app re-gates the process; the next empty delivery
   erases; the shade decays — the 4:11 video. The
   intermittency in the v2.2 video (an SA paint surviving
   some background cycles, decaying in others) is the
   platform's redaction/rate-limiting landing unevenly;
   the erase made any single empty delivery fatal.

## Fix (SignalWatchService.java + WatcherState.java — SignalReader and MainActivity untouched; verdict rules unchanged)

1. **Empty deliveries are no data.** `requestCells()`'
   `onCellInfo` now ignores null/empty lists wholesale:
   no overwrite of `lastScanCells`, no evaluate. A
   non-empty delivery is stored verbatim, stamps the new
   `lastScanAtMs`, and evaluates on arrival — exactly as
   before. The retained list is the last real measurement
   indefinitely; it can no longer be erased by a
   redaction.
2. **Completeness-aware painting.** `evaluate()` now
   computes COMPLETE = a non-empty scan list is on hand
   AND a delivery landed within **FRESH_SCAN_MS (45 s** —
   one cycle + settle + margin). A complete snapshot
   paints exactly as before and is recorded as the last
   complete paint (`lastCompleteText`/`lastCompleteAtMs`,
   persisted via the new `WatcherState.setLastComplete`).
   A STARVED snapshot (no fresh scan) may **not**
   overwrite a complete paint younger than **RETAIN_MS
   (5 min)**: the evaluate pokes the widget (which runs
   its own read) and returns without repainting — the
   shade keeps the last complete verdict with its true,
   visibly aging Updated stamp. Only when no complete
   paint exists, or it has expired, does a starved
   snapshot paint (fresh stamp; never recorded as
   complete). Stamp semantics, refined and stated
   plainly: the Updated stamp now means "when the
   displayed text was last produced from a complete read"
   — through a starvation gap it freezes, honestly,
   instead of advancing over a cell-less recompute.
3. **Persistence across process death.** `onCreate`
   seeds `lastCompleteText`/`lastCompleteAtMs` (and the
   displayed text/stamp) from WatcherState, and the
   start branch's initial foreground post carries the
   seed instead of "Reading…" when one exists — so a
   Samsung kill or a backstop revival resumes from the
   last complete verdict, protected by the same gate.
- **Preserved entire:** scan-only cells (v2.2 — still no
  CellInfoListener, still no `getAllCellInfo()` anywhere
  in the service), the watcher thread, the 30 s forced
  cycle, the settle, the AlarmManager backstop, clear-all
  revival + reassert (the reassert re-posts the complete
  text with its original stamp, and the follow-up forced
  snapshot can no longer corrupt it), the full-text
  repaint key, the Stop / no-resurrection guards, widget
  behaviour (SignalWidgetProvider and readWidget()
  untouched). **No new permissions; no INTERNET.**

**Honest limit, stated plainly:** the literal acceptance
scenario — phone flips NSA→SA with the app closed and
never opened, no prior complete read, notification
reaches "5G SA" within one cycle — is NOT achievable on
this platform without ACCESS_BACKGROUND_LOCATION, a new
permission this build may not add: while the process
stays background its scan deliveries are redactions
(empty), and every SA path in `fill()` stands on
`facts.nrServing` from a real cell list. What v2.3
guarantees instead is the strongest behaviour the
platform permits: starvation can no longer corrupt the
shade (no erase, no overwrite, no falsely fresh stamp),
and convergence is monotone — the first complete read
after a change paints the true verdict from that
delivery's own evaluate, and from then on it cannot
decay.

## Proof — Chris's filmed sequence traced through v2.3

- ~4:08 PM, app open (process foreground): the service's
  scan delivery lands non-empty (NR n77 only, serving) →
  `onCellInfo` stores it, stamps `lastScanAtMs` →
  evaluate: COMPLETE → NR_ADVANCED branch →
  `nrHeadline`: `nrServing && !lteServing` → **"5G SA"**,
  text "5G SA · n77 · Signal: Fair (1/4)", stamp T0,
  recorded + persisted as the last complete paint.
- App closed; cycles at T0+30 s, T0+60 s, …: scan
  requests go out; background deliveries are empty →
  **ignored** (no erase). Display-info/service-state
  evaluates and each settle's `evaluate(true)` compute
  off the retained list with `lastScanAtMs` aging past
  FRESH_SCAN_MS → STARVED; complete paint age < RETAIN_MS
  → **no repaint**. The shade is untouched.
- **4:11 PM shade check, no app interaction since T0:**
  the notification still reads **"5G SA · n77 · Signal:
  Fair (1/4)"**, Updated stamp T0 — the true verdict,
  honestly dated. Under v2.2 this is the exact frame that
  read "5G · Signal: Fair (1/4)".
- Any later change (SA→NSA, band move, level change):
  the first complete read after it — a foreground moment,
  or any background cycle in which the platform releases
  a real scan (Chris's v2.2 video shows those occur) —
  repaints from that delivery's own evaluate; if no
  complete read arrives within RETAIN_MS of the last
  one, starved paints resume with fresh stamps rather
  than letting an expired verdict stand.

## Artifact

- File: `cassidy-signal-check-v2.3.apk`
- Size: **41,928 bytes**
- SHA-256: **902971291585cb887014a7b696c80438f4df71351207832060679ad5f17a0ebd**
- Package: `com.dewitt.signalcheck` — unchanged · versionCode **14** /
  versionName **2.3** · minSdk 31 · targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v2.2, so it installs as
  an in-place **update over v2.2**.
- Built with `manual-build/build-v2.3.sh` (same daemon-free pipeline;
  version bumped in `app/build.gradle`, `AndroidManifest.xml` — the
  manifest is what aapt2 link stamps — and the script's BuildConfig;
  the app screen's version line reads BuildConfig, so it shows
  "v2.3" automatically).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v2.3.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v2.2 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **14**, versionName **2.3**, label "Cassidy Signal Check".
- **Permission diff vs v2.2: IDENTICAL** — exactly READ_PHONE_STATE,
  ACCESS_FINE_LOCATION, FOREGROUND_SERVICE,
  FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
  ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no INTERNET**,
  no WAKE_LOCK, no SCHEDULE_EXACT_ALARM, and — the point of the
  honest limit above — no ACCESS_BACKGROUND_LOCATION.
- Dex check: classes.dex contains the new machinery
  (`lastScanAtMs`, `lastCompleteText`, `lastCompleteAtMs`,
  `last_complete_text`, `last_complete_at`, `setLastComplete`,
  `getLastCompleteText`) and all retained machinery
  (`forceFreshSnapshot`, `reregisterCallback`,
  `WATCH_REASSERT`, `setAndAllowWhileIdle`, the "Updated "
  stamp literal, the "signal-watch" thread name) — and
  **`onCellInfoChanged` occurs 0 times** (as in v2.2) — no
  class in the app implements CellInfoListener; the single
  `getAllCellInfo` occurrence is SignalReader.read()'s
  pre-existing null-cells fallback, shared with the
  activity, exactly as in v2.2.

## First-run steps for v2.3 (for Chris)

1. Install `cassidy-signal-check-v2.3.apk` over v2.2 (My Files →
   Downloads → tap it → Update). No new permission prompt.
   Confirm the screen says **v2.3** under the title.
2. Watcher on. Open the app once (this gives the watcher one
   complete read), confirm the shade agrees with the app —
   where you are now that's **5G SA · n77**.
3. **The 4:11 test, replayed:** close the app, leave the phone
   alone for 3–5 minutes, pull the shade WITHOUT opening the
   app. The notification must still say **5G SA · n77** — the
   Updated stamp will show the time of that complete read
   (a few minutes old, honestly) instead of decaying to
   plain "5G". That frozen-but-true stamp is the design:
   it advances again the moment a fresh scan lands.
4. Unchanged checks: the Clear-all test (notification returns
   at once with the complete text, then corrects from the
   forced snapshot) and **Stop watcher** (notification goes
   away and stays away).

## Publish state

- **Nothing is published** — v2.3 waits for Chris's on-device
  verification, like every earlier version.

# Cassidy Signal Check v2.4 — All-the-time location: the redaction itself is lifted (Dec 28, 2026)

**Authorization:** Chris, Dec 28, 2026, in his own words:
"Build v2.4 with all-the-time location" — the one new
permission below is explicitly his call, made after the
v2.3 report stated plainly that the literal acceptance
trace (flip caught with the app never opened) was not
achievable without it.

## The change

1. **Manifest — one permission added.**
   `ACCESS_BACKGROUND_LOCATION`, declared immediately after
   `ACCESS_FINE_LOCATION` with a comment recording the
   authorization and the reason. **Permission set diff vs
   v2.3, explicit: exactly one line added** —
   ACCESS_BACKGROUND_LOCATION. The v2.4 set is
   READ_PHONE_STATE, ACCESS_FINE_LOCATION,
   ACCESS_BACKGROUND_LOCATION, FOREGROUND_SERVICE,
   FOREGROUND_SERVICE_SPECIAL_USE, POST_NOTIFICATIONS,
   ACCESS_WIFI_STATE, RECEIVE_BOOT_COMPLETED. Still **no
   INTERNET**; nothing else added, nothing removed.
2. **Grant flow (MainActivity + activity_main.xml +
   SignalReader.hasBackgroundLocation).** Android 11+
   gives apps no in-app grant for background location —
   `requestPermissions()` for it is silently ignored — so
   the flow is the platform's own:
   - A status row under the watcher controls, re-synced
     from `onCreate`, `onResume` and the permission-result
     paths, so it always shows ground truth:
     - **Granted:** "Background location: On — the watcher
       gets real cell scans in the background, so the
       notification tracks the radio live, even while this
       app stays closed." Button gone.
     - **Not granted:** "Background location: Off — needed
       for live shade updates. Without it Android blanks
       the watcher's cell scans in the background, so the
       notification can only hold the last verdict read
       while this app was open." Button shown.
   - The button ("Grant background location") deep-links
     to this app's system Settings page
     (`ACTION_APPLICATION_DETAILS_SETTINGS` with the
     package URI), where the path is **Permissions →
     Location → "Allow all the time"**. Returning to the
     app re-syncs the row in `onResume` — no restart, no
     watcher toggle needed.
   - Android 10's direct-request path is implemented
     (API ≤ 29 requests ACCESS_FINE_LOCATION +
     ACCESS_BACKGROUND_LOCATION and lands in
     `onRequestPermissionsResult` → row re-sync); it is
     unreachable at minSdk 31 and kept only so the flow
     stays correct if minSdk ever drops. The Settings
     route above is the live one.
   - No nagging anywhere: the row and button are the whole
     surface. Nothing pops up, nothing repeats.
3. **Watcher behaviour — no logic changed.** The v2.3
   machinery is the safety net, untouched: empty
   deliveries still never erase `lastScanCells`, starved
   evaluates still cannot overwrite an unexpired complete
   paint, the last complete paint still persists. What
   changes is the OS input, not the code: with the grant,
   background `requestCellInfoUpdate` deliveries arrive
   **non-empty**, so the redaction the whole v2.3 design
   defended against simply stops occurring. The
   WatcherRestartReceiver path (BOOT_COMPLETED /
   MY_PACKAGE_REPLACED) benefits identically — the
   restarted watcher's scans are real from its first
   cycle, because the grant is an app-level state, not a
   process state. If the grant is later revoked in
   Settings, deliveries revert to empty redactions and
   behaviour degrades gracefully to exact v2.3 semantics
   until it is granted again; the in-app row shows Off
   the next time the app is opened.
4. **Unchanged:** verdict rules and SignalReader's read
   logic (one check-only helper added), the watcher
   thread, the 30 s forced cycle, the settle, the
   AlarmManager backstop, clear-all revival + reassert,
   the Updated stamp, the full-text repaint key, the
   widget, the Stop / no-resurrection guards, and the
   rest of the UI layout.

## Proof — the acceptance trace, by code path

Precondition: v2.4 installed over v2.3; watcher enabled;
background location granted via the flow above (row reads
On). The app is then closed and never reopened.

- The radio sits in EN-DC: serving LTE B2 anchor + NR n77
  leg; display info LTE + override NR_ADVANCED. The
  watcher's cycles paint and re-paint the complete verdict
  "5G NSA · n77 · …" from real background scans — each
  cycle's `requestCells()` delivery is non-empty (the
  grant un-gates it), stores verbatim in `lastScanCells`,
  stamps `lastScanAtMs`, and evaluates on arrival:
  COMPLETE, so the paint is recorded as the last complete
  paint with a current Updated stamp.
- **The radio flips to standalone:** the LTE anchor drops;
  serving becomes NR n77 only; display info becomes NR +
  NR_ADVANCED. The re-registration redelivery in the next
  `forceFreshSnapshot` (≤ 30 s out) delivers the new
  display info to `WatchCallback.onDisplayInfoChanged`,
  which calls `requestCells()`; the scan delivery lands
  **real** — NR-only, serving — stores, stamps, evaluates:
  `fill()` takes the NR_ADVANCED branch to `nrHeadline`:
  `nrServing && !lteServing` → **"5G SA"**; band text
  "n77"; the full text differs from `lastStateKey`, so the
  notification repaints **"5G SA · n77 · Signal: …"** with
  a fresh Updated stamp. Even if that delivery were
  throttled, the cycle's settle evaluate (1.5 s behind the
  re-registration) computes from the same delivered inputs
  and the display-info callback's own evaluate covers the
  change from the other side — three paths, one input set.
- **Total elapsed: within one 30 s cycle of the flip, no
  app interaction of any kind.** This is precisely the
  trace v2.3's honest limit said the platform forbade
  without this permission; the permission is now held, so
  the forbidding condition is gone. (In deep Doze the
  AlarmManager backstop remains subject to the system's
  ~9-minute while-idle deferral, as documented since
  v2.0 — unchanged, and the stamp still shows it.)

## Artifact

- File: `cassidy-signal-check-v2.4.apk`
- Size: **46,024 bytes** (grew from v2.3's 41,928 — the new
  status row/button resources, the grant-flow code and the
  manifest line; the first size change since v1.5's
  constant 41,928, and accounted for entirely by the
  additions above)
- SHA-256: **0c70aba09fba3934abe345b340d5f54e4a884627e1d6116fce0ce71e8f9b1c6d**
- Package: `com.dewitt.signalcheck` — unchanged ·
  versionCode **15** / versionName **2.4** · minSdk 31 ·
  targetSdk 35
- Label: **"Cassidy Signal Check"**
- Same Cassidy Lock prototype keystore as v1.0–v2.3, so it
  installs as an in-place **update over v2.3**.
- Built with `manual-build/build-v2.4.sh` (same daemon-free
  pipeline; version bumped in `app/build.gradle`,
  `AndroidManifest.xml` — the manifest is what aapt2 link
  stamps — and the script's BuildConfig; the app screen's
  version line reads BuildConfig, so it shows "v2.4"
  automatically).
- Copy for delivery: `~/workspace/your_files/cassidy-signal-check-v2.4.apk`
  (SHA-256 identical).

## Verification (against the shipped APK)

- `zipalign -c 4`: **Verification successful**.
- `apksigner verify --print-certs`: signer cert SHA-256
  **37ea9f22e8c64afa282cb8eabb445f6d0181b74131181d014989e1f9fe0333ba** —
  identical to v2.3 / the Lock prototype cert.
- `aapt dump badging`: package `com.dewitt.signalcheck`,
  versionCode **15**, versionName **2.4**, label "Cassidy
  Signal Check".
- **Permission diff vs v2.3 (`aapt dump permissions`,
  diffed): exactly one line added** —
  `android.permission.ACCESS_BACKGROUND_LOCATION`. The
  other seven are byte-for-byte v2.3's. Still **no
  INTERNET**, no WAKE_LOCK, no SCHEDULE_EXACT_ALARM.
- Dex check: classes.dex contains the new grant-flow
  machinery (`hasBackgroundLocation`,
  `android.settings.APPLICATION_DETAILS_SETTINGS`,
  `ACCESS_BACKGROUND_LOCATION`, both "Background location:
  On" / "Background location: Off" row texts) and all
  retained machinery (`forceFreshSnapshot`,
  `setAndAllowWhileIdle`, the "Updated " stamp literal,
  `lastCompleteText`) — and **`onCellInfoChanged` still
  occurs 0 times** (as in v2.2/v2.3); the single
  `getAllCellInfo` occurrence remains SignalReader.read()'s
  pre-existing null-cells fallback, exactly as before.

## First-run steps for v2.4 (for Chris)

1. Install `cassidy-signal-check-v2.4.apk` over v2.3 (My
   Files → Downloads → tap it → Update). No new permission
   prompt at install. Confirm the screen says **v2.4**
   under the title.
2. Under the watcher controls, find the new row:
   **"Background location: Off — needed for live shade
   updates…"** Tap **Grant background location** → the
   app's system Settings page opens → **Permissions →
   Location → Allow all the time**. Back out to the app:
   the row now reads **"Background location: On — …"**.
   (One trip to Settings is the whole grant — Android
   offers no in-app way to give this one, by design.)
3. **The acceptance test — the 4:11 test, final form:**
   watcher on, close the app, and leave it closed. When
   the radio changes on its own — the NSA↔SA flips your
   drives produce — pull the shade WITHOUT opening the
   app: the notification must show the new verdict (e.g.
   **5G SA · n77**) with an Updated stamp from after the
   flip, never having needed the app visit that healed
   every build through v2.3.
4. Unchanged checks: the Clear-all test (notification
   returns at once with the complete text, then corrects
   from the forced snapshot) and **Stop watcher**
   (notification goes away and stays away). Bonus check,
   if a reboot happens anyway: after it, the watcher's
   scans are real from the first cycle — no app visit
   needed to prime it.

## Publish state

- **Nothing is published** — v2.4 waits for Chris's
  on-device verification, like every earlier version.
