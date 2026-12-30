#!/usr/bin/env bash
set -euo pipefail
out=build/provider-privacy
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
privacy_failed=0
adb shell am instrument -w -r -e disposableChatWire yes -e class me.rerere.rikkahub.data.repository.V1256ProviderPrivacyJourneyTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrument.txt" || privacy_failed=1
adb exec-out run-as "$app" cat cache/v1256-provider-privacy.json > "$out/privacy-wire.json" || privacy_failed=1
grep -Eq '^OK \(2 tests\)' "$out/instrument.txt" || privacy_failed=1
python3 -c 'import json; d=json.load(open("build/provider-privacy/privacy-wire.json")); assert d["passed"] is True and d["externalProviderCalls"] == 0; assert all(d["routes"][r]["requests"] == d["routes"][r]["storeFalse"] == 5 and d["routes"][r]["localGenericRequestLogs"]==0 and d["routes"][r]["safeHttpFailureRequests"]==(12 if r=="subscription" else 24) for r in ["responses","completions","subscription"]); assert d["routes"]["responses"]["http200ErrorRequests"]==6 and d["routes"]["compatible"]["requests"]==6 and d["routes"]["compatible"]["omittedStore"]==5 and d["routes"]["compatible"]["explicitStoreTrue"]==1' || privacy_failed=1

adb shell am force-stop "$app"
adb shell am instrument -w -r -e disposableChatWire yes -e class me.rerere.rikkahub.data.repository.V1257HistoricalToolCacheJourneyTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/tool-history-instrument.txt"
grep -Eq '^OK \(1 test\)' "$out/tool-history-instrument.txt"

adb shell am instrument -w -r -e class me.rerere.rikkahub.ui.software.OfficialTextControlsTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/controls-instrument.txt"
grep -Eq '^OK \(1 test\)' "$out/controls-instrument.txt"
adb exec-out run-as "$app" cat cache/v1256-official-privacy-controls.png > "$out/official-privacy-controls.png"
test -s "$out/official-privacy-controls.png"

test "$privacy_failed" = 0
