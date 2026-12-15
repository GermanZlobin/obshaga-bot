#!/bin/bash
set -eu
cd "$(dirname "$0")/.."
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
bt="$sdk/build-tools/36.0.0"
api="$sdk/platforms/android-36/android.jar"
out=.cache/apk
mkdir -p "$out"
tmp=$(mktemp -d "$out/build.XXXXXX")
trap 'rm -rf "$tmp"' EXIT
mkdir "$tmp/classes"
for file in Aim.java Score.java Vision.java Screen.java Tower.java; do
    sed '1i package local.tower.player;' "$file" > "$tmp/$file"
done
javac --release 11 -encoding UTF-8 -cp "$api" -d "$tmp/classes" "$tmp"/*.java android/*.java
"$bt/d8" --lib "$api" --min-api 29 --output "$tmp" "$tmp"/classes/local/tower/player/*.class
"$bt/aapt2" compile --dir android/res -o "$tmp/res.zip"
"$bt/aapt2" link -I "$api" --manifest android/AndroidManifest.xml -o "$tmp/base.apk" "$tmp/res.zip"
python3 - "$tmp" <<'PY'
import sys, zipfile
from pathlib import Path
root = Path(sys.argv[1])
with zipfile.ZipFile(root/'base.apk', 'a') as apk:
    apk.write(root/'classes.dex', 'classes.dex')
PY
"$bt/zipalign" 4 "$tmp/base.apk" "$tmp/aligned.apk"
if [[ ! -f "$out/local.jks" ]]; then
    keytool -genkeypair -alias tower -keystore "$out/local.jks" -storepass android \
        -keypass android -keyalg RSA -validity 3650 -dname CN=Tower
fi
"$bt/apksigner" sign --ks "$out/local.jks" --ks-pass pass:android --out "$out/Tower.apk" "$tmp/aligned.apk"
"$bt/apksigner" verify "$out/Tower.apk"
