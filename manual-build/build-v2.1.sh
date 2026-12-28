#!/bin/bash
# Daemon-free build of Cassidy Signal Check v2.1 (resurrected-notification fix: the dismissal reassert and the refresh cycle now share ONE forced-snapshot routine — always re-register + requestCellInfoUpdate — whose completing evaluate is settle-scheduled 1.5 s out so it cannot race ahead of the re-registration redelivery the way v2.0's immediately-queued floor task could; the reassert no longer repaints/stamps the callback caches) (single-process AGP-steps method,
# same family as the Cassidy Lock manual builds).
#
# Why not Gradle: in this environment, direct TCP between processes is
# denied, which kills Gradle's client<->daemon socket. This script runs
# the equivalent steps with single-process tools only (aapt2, javac, d8,
# zipalign, apksigner — none of them open sockets).
#
# Signal Check is framework-only (no appcompat/material/kotlin deps), so
# unlike the Lock it needs no AGP intermediates: resources compile and
# link straight from source, and the dex contains only our own classes.
set -euo pipefail
P=/home/hatch/workspace/projects/signal-check
LP=/home/hatch/workspace/projects/cassidy-lock
BT=$LP/toolchain/sdk/build-tools/35.0.0
AJ=$LP/toolchain/sdk/platforms/android-35/android.jar
JDK=$LP/toolchain/jdk/bin
export PATH="$JDK:$PATH"
SRC=$P/app/src/main
W=$P/manual-build/work
rm -rf "$W"; mkdir -p "$W/gen" "$W/classes" "$W/dex"
OUT=$P/cassidy-signal-check-v2.1.apk

echo "== resources: compile + link"
$BT/aapt2 compile --dir "$SRC/res" -o "$W/res.zip"
$BT/aapt2 link -o "$W/base.apk" -I "$AJ" \
  --manifest "$SRC/AndroidManifest.xml" \
  --java "$W/gen" \
  "$W/res.zip"

echo "== BuildConfig"
cat > "$W/BuildConfig.java" <<'EOF'
package com.dewitt.signalcheck;
public final class BuildConfig {
  public static final boolean DEBUG = false;
  public static final String APPLICATION_ID = "com.dewitt.signalcheck";
  public static final String BUILD_TYPE = "release";
  public static final int VERSION_CODE = 12;
  public static final String VERSION_NAME = "2.1";
}
EOF

echo "== javac (framework only)"
find "$SRC/java" -name '*.java' > "$W/sources.txt"
find "$W/gen" -name 'R.java' >> "$W/sources.txt"
echo "$W/BuildConfig.java" >> "$W/sources.txt"
$JDK/javac -source 17 -target 17 -nowarn -encoding UTF-8 \
  -cp "$AJ" -d "$W/classes" @"$W/sources.txt"
$JDK/jar cf "$W/appclasses.jar" -C "$W/classes" .

echo "== d8"
$JDK/java -cp $BT/lib/d8.jar com.android.tools.r8.D8 --release --min-api 31 \
  --lib "$AJ" --output "$W/dex" "$W/appclasses.jar"

echo "== package + sign (prototype key, same as Cassidy Lock)"
cp "$W/base.apk" "$W/out.apk"
( cd "$W/dex" && zip -q "$W/out.apk" classes*.dex )
$BT/zipalign -f -p 4 "$W/out.apk" "$W/aligned.apk"
$BT/apksigner sign --ks $LP/cassidy-lock-prototype.jks \
  --ks-pass pass:cassidy-prototype --key-pass pass:cassidy-prototype \
  --ks-key-alias cassidylock \
  --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" "$W/aligned.apk"
echo "== DONE -> $OUT"
