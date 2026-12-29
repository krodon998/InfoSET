#!/usr/bin/env bash
set -euo pipefail
out=build/first-night
mkdir -p "$out"
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
app=com.infoset.app.debug
test -z "$(adb shell pm list packages "$app" | tr -d '\r')"
adb install -t "$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)"
adb install -t "$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)"
adb shell am instrument -w -r -e disposableFirstNight yes -e class me.rerere.rikkahub.data.repository.V1252FirstNightTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrument.txt"
adb logcat -d -t 1800 > "$out/logcat.txt"
adb exec-out run-as "$app" cat cache/v1252-first-night.json > "$out/first-night.json"
grep -Eq '^OK \(1 test\)' "$out/instrument.txt"
python3 -c 'import json; assert json.load(open("build/first-night/first-night.json"))["passed"] is True'
