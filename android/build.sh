#!/bin/bash
# Builds VioraPlay.apk without Android Studio (Ubuntu: apt install android-sdk-platform-23 aapt apksigner zipalign dalvik-exchange).
# Usage: KEYSTORE=/path/vioraplay.jks KEYPASS=... ./build.sh   (keep the same keystore for every update)
set -euo pipefail
cd "$(dirname "$0")"
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
OUT=build; rm -rf $OUT; mkdir -p $OUT/gen $OUT/classes
aapt package -f -m -J $OUT/gen -M AndroidManifest.xml -S res -I $JAR -F $OUT/app.unsigned.apk
javac -nowarn -source 8 -target 8 -bootclasspath $JAR -d $OUT/classes $(find src $OUT/gen -name '*.java') 2>&1 | grep -v "warning: \[options\]" || true
dalvik-exchange --dex --output=$OUT/classes.dex $OUT/classes
(cd $OUT && aapt add app.unsigned.apk classes.dex >/dev/null)
zipalign -f 4 $OUT/app.unsigned.apk $OUT/app.aligned.apk
apksigner sign --ks "$KEYSTORE" --ks-pass env:KEYPASS --key-pass env:KEYPASS --out $OUT/VioraPlay.apk $OUT/app.aligned.apk
apksigner verify $OUT/VioraPlay.apk && echo "Built $OUT/VioraPlay.apk"
