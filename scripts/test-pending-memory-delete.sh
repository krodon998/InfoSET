#!/usr/bin/env bash
set -euo pipefail
dir=build/pending-memory-delete
mkdir -p "$dir"
app=com.infoset.app.debug
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
trap 'adb logcat -b crash -d > "$dir/crashes.txt" || true; adb logcat -d -t 7500 > "$dir/logcat.txt" || true' EXIT
adb install -r -t "$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)"
adb install -r -t "$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)"
adb shell wm size 720x1560
adb shell wm density 320
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
adb shell input keyevent KEYCODE_HOME
adb shell am wait-for-broadcast-idle > "$dir/broadcast-idle.txt"
sleep 2
adb shell am instrument -w -r -e class me.rerere.rikkahub.ui.software.PendingMemoryDeleteComposeTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/instrument.txt"
grep -Eq '^OK \(1 test\)' "$dir/instrument.txt"
adb exec-out run-as "$app" cat cache/pending-memory-delete.png > "$dir/pending-memory-delete.png"
test -s "$dir/pending-memory-delete.png"
