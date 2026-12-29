#!/usr/bin/env bash
# Disposable emulator / synthetic detached DB only. No providers, signing or real mailbox.
set -euo pipefail
dir=build/phase0-mailseal
mkdir -p "$dir"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' | head -1)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' | head -1)
test -s "$apk" && test -s "$testapk"
adb install -r -t "$apk"
adb install -r -t "$testapk"
trap 'adb logcat -b crash -d > "$dir/crashes.txt" || true' EXIT
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
adb shell input keyevent KEYCODE_HOME
adb shell am wait-for-broadcast-idle > "$dir/broadcast-idle.txt"
adb shell am instrument -w -r -e class me.rerere.rikkahub.data.sync.MigrationMailSealInspectionTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/inspection.txt"
grep -Eq '^OK \(9 tests?\)' "$dir/inspection.txt"
