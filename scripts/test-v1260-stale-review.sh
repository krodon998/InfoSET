#!/usr/bin/env bash
# Disposable emulator and synthetic test IDs only. No external model, app signing or release.
set -euo pipefail
dir=build/1260-stale-review
mkdir -p "$dir"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' | head -1)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' | head -1)
test -s "$apk" && test -s "$testapk"
adb install -r -t "$apk"
adb install -r -t "$testapk"
adb shell wm size 720x1560
adb shell wm density 320
# On freshly provisioned Android, PackageManager may still be resolving
# application providers after installation. Prove the real launcher starts,
# wait for the startup broadcasts, then instrument in the background. Preserve
# any actual crash evidence rather than retrying a failed test.
trap 'adb logcat -b crash -d > "$dir/crashes.txt" || true; adb shell dumpsys activity exit-info "$app" > "$dir/exit-info.txt" || true' EXIT
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
adb shell input keyevent KEYCODE_HOME
adb shell am wait-for-broadcast-idle > "$dir/broadcast-idle.txt"
sleep 2
failures=()
run_test () {
  local name="$1"
  local target="$2"
  local expected="$3"
  if ! adb shell am instrument -w -r -e class "$target" "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$name.txt" || ! grep -Eq "^OK \\($expected tests?\\)" "$dir/$name.txt"; then
    echo "::error::Failed: $target (expected $expected tests)"
    failures+=("$name")
  fi
}
run_test old-report me.rerere.rikkahub.ui.software.MemoryUniverseV85ReviewScopeComposeTest#completedOldReportShowsFourStaleNotesNotPendingOrGlobalDecisionAndRetriesOnlyThose 1
run_test own-commit me.rerere.rikkahub.data.repository.V85ReviewWorkerLoopbackTest#ownCommittedMoveKeepsUnchangedEarlierPendingNoteButNotExternalRevisionGap 1
run_test full-local-ledger me.rerere.rikkahub.data.repository.V85ReviewWorkerLoopbackTest#interruptedScopedLedgerCanResumeFromItsOwnGalaxyWithoutRepeatingReview 1
run_test incremental-local-ledger me.rerere.rikkahub.data.repository.V85ReviewWorkerLoopbackTest#legacyLedgerFinishReusesCanonicalAtomRatherThanReprojectingAReviewedFact 1
run_test pending-native me.rerere.rikkahub.ui.software.PendingMemoryDeleteComposeTest 1
if (( ${#failures[@]} )); then printf "Failed gate: %s\n" "${failures[@]}"; exit 1; fi
