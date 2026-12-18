#!/bin/bash
# Signs the APK that GitHub built (unsigned) with the app's own key. Every update must use the same key.
# Usage: KEYSTORE=/path/vioraplay.jks KEYPASS=... ./sign.sh VioraPlay-unsigned.apk VioraPlay.apk
set -euo pipefail
zipalign -f -p 4 "$1" "$2.aligned"
apksigner sign --ks "$KEYSTORE" --ks-pass env:KEYPASS --key-pass env:KEYPASS --out "$2" "$2.aligned"
rm -f "$2.aligned" "$2.idsig"
apksigner verify "$2" && echo "Signed $2"
