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
