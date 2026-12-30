#!/usr/bin/env bash
set -euo pipefail
out=build/first-night
mkdir -p "$out"
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
app=com.infoset.app.debug
test -z "$(adb shell pm list packages "$app" | tr -d '\r')"
adb install -t "$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)"
adb install -t "$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)"
# Fresh Android boot can still be resolving application DocumentsProviders after installation.
# Wait for the real launcher to render before starting instrumentation (which replaces the process);
# do not disable app providers, suppress crashes, or retry a failed journey.
trap 'adb logcat -b crash -d > "$out/crashes.txt" || true; adb logcat -d -t 7500 > "$out/logcat.txt" || true; adb shell dumpsys activity exit-info "$app" > "$out/exit-info.txt" || true' EXIT
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$out/launcher.txt"
grep -Fx 'Status: ok' "$out/launcher.txt"
adb shell input keyevent KEYCODE_HOME
adb shell am wait-for-broadcast-idle > "$out/broadcast-idle.txt"
sleep 2
adb shell am instrument -w -r -e disposableFirstNight yes -e class me.rerere.rikkahub.data.repository.V1252FirstNightTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrument.txt"
adb exec-out run-as "$app" cat cache/v1252-first-night.json > "$out/first-night.json"
grep -Eq '^OK \(1 test\)' "$out/instrument.txt"
python3 - <<'PYTHON'
import json
j=json.load(open("build/first-night/first-night.json"))
assert j["passed"] is True
assert j["nightDriftRows"] == j["nightDriftDistinctRows"] == 324
assert j["nightDriftKeptReceipts"] == 323
assert 0 < j["independentChallengePosts"]["nightDriftConfirmedBeforePause"] < 324
assert j["independentChallengePosts"]["nextNightAdditionalPosts"] == 0
PYTHON
