#!/bin/bash
set -eu
cd "$(dirname "$0")"
sdk="${ANDROID_HOME:-$HOME/Android/Sdk}"
api="$sdk/platforms/android-36/android.jar"
mkdir -p .cache/classes
javac --release 11 -encoding UTF-8 -cp "$api" -d .cache/classes ./*.java
"$sdk/build-tools/36.0.0/d8" --lib "$api" --min-api 29 --output .cache/obshaga.jar .cache/classes/*.class
