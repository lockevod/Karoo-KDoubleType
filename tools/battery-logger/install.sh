#!/bin/sh
# Builds the logger without Gradle, installs it on the connected Karoo and starts it. 
# Remove (deletes the logs: run `karoo_battery.py log` first): adb uninstall com.enderthor.batterylogger
set -e
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT="$SDK/build-tools/$(ls "$SDK/build-tools" | sort -V | tail -1)"
JAR="$SDK/platforms/android-34/android.jar"
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 17)}"
OUT="$(mktemp -d)"
"$JAVA_HOME/bin/javac" -nowarn --release 8 -cp "$JAR" -d "$OUT/c" src/*.java
"$BT/d8" --min-api 26 --lib "$JAR" --output "$OUT" "$OUT"/c/com/enderthor/batterylogger/*.class
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml -o "$OUT/u.apk"
(cd "$OUT" && zip -q u.apk classes.dex)
"$BT/zipalign" -f 4 "$OUT/u.apk" "$OUT/a.apk"
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android "$OUT/a.apk"
P=com.enderthor.batterylogger
adb install --no-incremental -r "$OUT/a.apk"
adb shell pm grant $P android.permission.DUMP
adb shell pm grant $P android.permission.PACKAGE_USAGE_STATS
adb shell pm grant $P android.permission.INTERACT_ACROSS_USERS
adb shell am start-foreground-service -n $P/.Logger
rm -rf "$OUT"
