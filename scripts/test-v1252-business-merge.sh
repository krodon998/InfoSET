#!/usr/bin/env bash
set -euo pipefail
out=build/business-merge
mkdir -p "$out"
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
app=com.infoset.app.debug
test -z "$(adb shell pm list packages "$app" | tr -d '\r')"
adb install -t "$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)"
adb install -t "$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)"
adb shell am instrument -w -r -e class me.rerere.rikkahub.data.ai.tools.ChatPointerRoomTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrument.txt"
adb logcat -d -t 1500 > "$out/logcat.txt"
grep -Eq '^OK \(3 tests\)' "$out/instrument.txt"
