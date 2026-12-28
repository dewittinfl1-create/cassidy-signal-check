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
