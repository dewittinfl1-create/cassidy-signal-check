# Signal Check

**Know what your phone is actually connected to.** Signal Check reads your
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
- **A home-screen widget** — the same verdict, band, carrier, and signal at a
  glance, with a tap-to-refresh corner and a body tap that opens the app.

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

- Permissions: **READ_PHONE_STATE** and **ACCESS_FINE_LOCATION** only
  (Android gates cell details behind the location permission).
- **No INTERNET permission.** Nothing leaves the phone — no analytics, no
  ads, no servers. The app is ~30 KB of framework-only code with zero
  third-party libraries.

## Install

1. Download `signal-check-v1.apk` from the
   [Releases](../../releases) page.
2. Open it on your phone and allow the install (you may need to allow
   installs from your browser/files app for this one install).
3. Open Signal Check and grant the two permissions it asks for — phone state
   and location. Without them Android won't hand it the tower details; the
   verdict still works, but the band/signal rows will be limited, and the app
   tells you so.
4. **Widget:** long-press your home screen → **Widgets** → **Signal Check** →
   place it. It refreshes on Android's standard widget schedule, whenever the
   app itself refreshes, and any time you tap its refresh corner.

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

**v1.0** — package `com.dewitt.signalcheck`, versionCode 1, minSdk 31,
targetSdk 35.
