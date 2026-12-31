#!/usr/bin/env bash
set -euo pipefail
out=build/chat-wire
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
adb shell am instrument -w -r -e disposableChatWire yes -e class me.rerere.rikkahub.data.repository.V1253ChatWireJourneyTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrument.txt"
adb exec-out run-as "$app" cat cache/v1253-chat-wire.json > "$out/chat-wire.json"
grep -Eq '^OK \(1 test\)' "$out/instrument.txt"
python3 -c 'import json; assert json.load(open("build/chat-wire/chat-wire.json"))["passed"] is True'

# Confirm explicit history growth using the actual default runtime and real tool calls.
adb shell am instrument -w -r -e disposableChatWire yes -e class me.rerere.rikkahub.data.repository.V1260DefaultRuntimeCacheJourneyTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/default-runtime-cache-instrument.txt"
grep -Eq '^OK \(1 test\)' "$out/default-runtime-cache-instrument.txt"
adb exec-out run-as "$app" cat cache/v1260-default-runtime-cache.json > "$out/default-runtime-cache.json"
python3 -c 'import json; x=json.load(open("build/chat-wire/default-runtime-cache.json")); assert x["passed"] is True and x["externalProviderCalls"]==0 and x["actualRequests"]==13 and x["toolTurns"]==4 and x["sameTurnToolGroupsGrow"] and x["explicitDefaultHistoryGrows"] and x["liveTimeUnmarked"] and x["noCacheHistoryStops"]'

# Run the actual copy controls on the disposable Android emulator.
adb shell am instrument -w -r -e class me.rerere.rikkahub.ui.software.RequestCopyActionsTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/request-copy-instrument.txt"
grep -Eq '^OK \(1 test\)' "$out/request-copy-instrument.txt"
adb exec-out run-as "$app" cat cache/request-copy.png > "$out/request-copy.png"
test -s "$out/request-copy.png"
