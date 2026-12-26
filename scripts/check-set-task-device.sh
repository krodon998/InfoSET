#!/usr/bin/env bash
# Run on a pre-provisioned, synthetic-data AOSP API 35 device with matching debug app and tests installed.
set -euo pipefail
out=${1:?provide a new report directory}
mkdir "$out"
adb get-state | grep -qx device
[[ $(adb shell getprop ro.build.version.sdk | tr -d '\r') == 35 ]]
[[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]
adb shell pm path com.infoset.app.debug.test | grep -q '^package:'
adb shell pm path com.infoset.app.debug | grep -q '^package:'
adb shell getprop ro.build.fingerprint > "$out/fingerprint.txt"
home=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1)
[[ "$home" == */* ]]
adb shell am start -W -n "$home" > "$out/launcher.txt"
adb shell dumpsys window | grep 'mCurrentFocus=' | grep -F " ${home%%/*}/" > "$out/focus.txt"
migration=me.rerere.rikkahub.data.db.migrations.Migration_47_48_Test
ui=me.rerere.rikkahub.ui.software.ConverterJourneyTest
failed=0
for spec in "$migration#completedTaskSurvivesUpgradeReopenAndSnapshot" "$migration#legacyTaskKeepsIdentityAndCompletionWhenDatesAreEdited" "$migration#v49TaskTreeRollsBackAndSurvivesReopen" "$migration#publishedMemberResolvesOnlyCurrentOwnedTaskAndReturnsSafePlaceholders" "$ui#wanxiangTaskReopensCompletedAtTheSameId" "$ui#wanxiangMomentPublishesAndReopensFromTheSameRing"; do
    method=${spec#*#}
    report="$out/$method.txt"
    status=0
    timeout --kill-after=10s 9m adb shell am instrument -w -r -e class "$spec" com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner > "$report" 2>&1 || status=$?
    if [[ "$status" == 0 ]] && tr -d '\r' < "$report" | awk -v method="$method" -v clazz="${spec%#*}" '
        /^INSTRUMENTATION_STATUS: class=/ { c=substr($0,index($0,"=")+1) }
        /^INSTRUMENTATION_STATUS: test=/ { t=substr($0,index($0,"=")+1) }
        /^INSTRUMENTATION_STATUS_CODE:/ { if(c==clazz && t==method) events=events " " $NF; c=""; t="" }
        /^INSTRUMENTATION_CODE: -1$/ { ended=1 }
        END { exit !(ended && events==" 1 0") }'; then
        echo "$method PASS" >> "$out/results.txt"
    else
        echo "$method INCOMPLETE_OR_FAILED adb=$status" >> "$out/results.txt"
        failed=1
        if [[ $(timeout 5s adb get-state 2>/dev/null || true) != device ]]; then break; fi
    fi
done
exit "$failed"
