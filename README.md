# Cassidy Signal Check

**Know what your phone is actually connected to.** Cassidy Signal Check reads your
phone's live telephony state and gives you a straight verdict — **5G
Standalone (SA)**, **5G NSA (LTE-anchored)**, **LTE**, and more — with the
evidence shown right under the verdict, not hidden behind it.

Built by [DeWitt Digital & Creative Services](https://github.com/dewittinfl1-create).

## What it shows

- **The big verdict** — 5G Standalone (SA) / 5G NSA (LTE-anchored) / 5G
  (mode undetermined) / LTE / LTE-A / Wi-Fi / No service, updated live.
- **The evidence** — the exact signals the verdict was decided from, printed
  under it.
- **The details** — carrier/operator, roaming state, NR band (n-numbers),
  NR-ARFCN, PCI and TAC, SS-RSRP / SS-RSRQ / SS-SINR, the LTE anchor band
  (EARFCN mapped to band for common Verizon bands 2/4/5/13/66), and signal
  level.
- **Wi-Fi details (v1.2)** — SSID (labelled "system-redacted" when Android
  hides it), band (2.4 / 5 / 6 GHz) with the channel derived from the
  frequency where the channel plan is unambiguous, RSSI and signal level,
  Tx/Rx link speeds, and the Wi-Fi standard (Wi-Fi 6 / 7 …) when the phone
  reports it. Off or disconnected, the section says so plainly.
- **A home-screen widget** — the same verdict, band, carrier, and signal at a
  glance (plus a compact Wi-Fi line when connected), with a tap-to-refresh
  corner and a body tap that opens the app.
- **A live watcher (v1.1)** — an optional foreground service that repaints
  the widget and its own notification the moment the cellular *or* Wi-Fi
  state changes, instead of waiting for Android's 30-minute widget floor.

## Honest detection — no guessing

Android gives apps **no single "standalone" flag**, so any app that claims a
one-tap SA/NSA answer is inferring it, whether it tells you or not. Signal
Check infers it in the open:

- It combines the telephony display-info override (an `NR_NSA` override means
  NSA outright; `NR_ADVANCED` is reported as 5G without pretending it proves
  SA) with a serving-cell cross-check (LTE anchor + NR leg = the NSA pattern;
  NR-only serving = SA).
- When the signals can't separate SA from NSA, the verdict honestly stays
  **"5G (mode undetermined)"** and an evidence line says why — it never
  dresses a guess up as a reading.

## Privacy

- Permissions: **READ_PHONE_STATE** and **ACCESS_FINE_LOCATION** (Android
  gates cell details — and the Wi-Fi SSID — behind the location permission),
  the foreground-service permissions and **POST_NOTIFICATIONS** for the
  optional live watcher, and **ACCESS_WIFI_STATE** (install-time, no prompt)
  for the Wi-Fi radio reads.
- **No INTERNET permission.** Nothing leaves the phone — no analytics, no
  ads, no servers. The app is ~38 KB of framework-only code with zero
  third-party libraries.

## Install

1. Download the latest `signal-check-v*.apk` from the
   [Releases](../../releases) page.
2. Open it on your phone and allow the install (you may need to allow
   installs from your browser/files app for this one install).
3. Open Cassidy Signal Check and grant the two permissions it asks for — phone state
   and location. Without them Android won't hand it the tower details; the
   verdict still works, but the band/signal rows will be limited, and the app
   tells you so.
4. **Widget:** long-press your home screen → **Widgets** → **Cassidy Signal Check** →
   place it. It refreshes on Android's standard widget schedule, whenever the
   app itself refreshes, and any time you tap its refresh corner — or turn on
   the in-app **Live widget watcher** to have it follow every change.

Requires Android 12 (API 31) or newer.

## Building

Framework-only — no Gradle dependencies, no libraries. The shipping APK is
produced by `manual-build/build.sh`, a daemon-free script that runs the
equivalent single-process AGP steps (aapt2 → javac → d8 → zipalign →
apksigner) against an Android SDK platform and build-tools. `app/build.gradle`
is kept for a future clean Gradle rebuild.

The signing key is **not** in this repository and never will be: the build
scripts read the keystore path and passwords from environment variables
(`KS_FILE`, `KS_PASS`, `KEY_PASS`, `KS_KEY_ALIAS` for the shell script;
`KEYSTORE_FILE`, `KEYSTORE_STORE_PASSWORD`, `KEYSTORE_KEY_PASSWORD`,
`KEYSTORE_KEY_ALIAS` for Gradle).

See [SIGNAL-REPORT.md](SIGNAL-REPORT.md) for the full build and verification
record, the SA/NSA decision logic, the known API limits, and a first-run test
script.

## Version

**v2.5** — package `com.dewitt.signalcheck`, versionCode 16, minSdk 31,
targetSdk 35. (v2.5 adds a **Phone Info** button that opens Android's hidden
RadioInfo page — the `*#*#4636#*#*` screen — so you can see the phone's own
radio details and preferred-network setting; normal apps cannot change the
network type themselves, and the app says so plainly when a carrier build
locks the page. v1.8 fixes the watcher notification never coming back after
a notification Clear all: since Android 13 the foreground-service
notification is user-dismissible, and repaints through
NotificationManager.notify() stayed suppressed on the dismissed record —
only toggling the watcher off/on (a service restart) brought it back. The
notification now carries a deleteIntent that hands the still-running
service a re-assert the moment it is dismissed, and every repaint
re-asserts through startForeground; turning the watcher off still removes
it for good. No new permissions. v1.7 completes the real-connection fix: the big headline
verdict, the home-screen widget, the watcher notification and the Data
network row now all show the connection you actually have — **5G SA** /
**5G NSA** / **5G** / **LTE** — from one shared determination, instead of
Android's raw data-network label, which reads "LTE" on an NSA
connection even while data rides the 5G leg; v1.6 brought that same
determination to the Data network row and v1.5 introduced it; v1.4
fixes the watcher not restarting after an in-place app update or a
reboot — a restart receiver now revives it when the user left it
enabled; v1.3 is the rename to Cassidy Signal Check, branding the pair
with Cassidy Lock — same app, same package, in-place update; v1.2
added the Wi-Fi details; v1.1 added the live widget watcher.)
