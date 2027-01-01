#!/bin/bash
# Builds build/uniflow-clipboard.apk with the Android SDK tools only (no Gradle). Needs JAVA_HOME.
set -euo pipefail
cd "$(dirname "$0")/.."
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"; BT="$SDK/build-tools/35.0.0"; JAR="$SDK/platforms/android-34/android.jar"
export PATH="$JAVA_HOME/bin:$PATH"
O=build/android; rm -rf "$O"; mkdir -p "$O/classes" "$O/dex"
"$BT/aapt2" compile --dir android/res -o "$O/res.zip"
"$BT/aapt2" link -I "$JAR" --manifest android/AndroidManifest.xml --java "$O/gen" -o "$O/app.apk" "$O/res.zip"
if [ "${1:-}" = resources ]; then exit; fi
javac -Xlint:all,-options -source 11 -target 11 -classpath "$JAR" -d "$O/classes" android/src/com/ujjwal/copysync/*.java "$O"/gen/com/ujjwal/copysync/R.java
"$BT/d8" --release --min-api 29 --lib "$JAR" --output "$O/dex" "$O"/classes/com/ujjwal/copysync/*.class
(cd "$O/dex" && zip -q ../app.apk classes.dex)
"$BT/zipalign" -f 4 "$O/app.apk" "$O/aligned.apk"
KS=build/debug.keystore
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Uniflow Clipboard" 2>/dev/null
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --out build/uniflow-clipboard.apk "$O/aligned.apk"
echo "Built build/uniflow-clipboard.apk"
