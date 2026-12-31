#!/usr/bin/env bash
# Disposable emulator and synthetic test IDs only. No external model, app signing or release.
set -euo pipefail
dir=build/v85-review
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
run_test historical-unknown-budget me.rerere.rikkahub.data.runtime.MemoryHistoricalUnknownMeterTest 1
run_test budget-stop-journey me.rerere.rikkahub.data.repository.V1252BudgetStopJourneyTest 2
run_test database me.rerere.rikkahub.data.repository.V85GroupedAtomMergeRoomTest 1
run_test ledger-disclosure me.rerere.rikkahub.data.repository.V1252LedgerDisclosureAndDispatchTest 2
run_test dream-undo-source me.rerere.rikkahub.data.repository.V1252DreamUndoSourceTest 1
run_test history-receipts me.rerere.rikkahub.data.repository.V85ReviewHistoryReceiptTest 2
run_test own-mutation me.rerere.rikkahub.data.repository.V85OwnMutationLedgerTest 1
run_test disjoint me.rerere.rikkahub.data.repository.V85DisjointGalaxyLoopbackTest 4
run_test worker me.rerere.rikkahub.data.repository.V85ReviewWorkerLoopbackTest 7
run_test cross-plan me.rerere.rikkahub.data.repository.CrossGalaxyDecisionPlannerRoomTest 1
run_test cross-apply me.rerere.rikkahub.data.repository.V85CrossGalaxyApplyRoomTest 4
run_test observed-date me.rerere.rikkahub.data.repository.V1252ObservedDateWorkerTest 1
run_test cross-ui me.rerere.rikkahub.ui.software.CrossGalaxyDecisionComposeTest 2
run_test deferred-replay-safety me.rerere.rikkahub.data.repository.DeferredExtractionReplaySafetyRoomTest 1
run_test disposition-reuse me.rerere.rikkahub.data.repository.ReviewDispositionReuseRoomTest 1
run_test deferred-page me.rerere.rikkahub.data.repository.DeferredExtractionReplayRoomTest 2
run_test manual-proof me.rerere.rikkahub.data.repository.V1252ManualReviewOriginalTest 1
run_test atom-interpretation me.rerere.rikkahub.data.repository.AtomInterpretationReviewRoomTest 1
run_test atom-digest me.rerere.rikkahub.data.repository.AtomDigestRevocationWorkerTest 4
run_test dream-author me.rerere.rikkahub.data.repository.DreamAuthorRoomTest 1
run_test compound-author me.rerere.rikkahub.data.repository.CompoundVerifiedRewriteRoomTest 1
run_test split-source me.rerere.rikkahub.data.repository.V85VerifiedSplitRoomTest 1
run_test compound-receipt me.rerere.rikkahub.data.repository.V1252CompoundReceiptTest 1
run_test natural-extraction me.rerere.rikkahub.data.repository.AtomSemanticWorkerRoomTest 2
run_test atom-assertion me.rerere.rikkahub.data.repository.AtomAssertionWorkerRoomTest 1
run_test merge-move-undo me.rerere.rikkahub.data.repository.V85ReviewMergeMoveUndoTest 1
run_test atom-no-implicit-join me.rerere.rikkahub.data.db.fts.MessageFtsManagerTest#candidateCreatesNeverTouchHiddenFixedOrIndependentSameTextAtoms 1
run_test atom-batch-undo me.rerere.rikkahub.data.db.fts.MessageFtsManagerTest#atomizationIsOneAtomicReplayableAndReversibleBatch 1
run_test atom-dispatch me.rerere.rikkahub.data.repository.AtomDispatchFenceWorkerTest 2
run_test atom-hidden me.rerere.rikkahub.data.repository.AtomHiddenSegmentWorkerTest 2
run_test ui me.rerere.rikkahub.ui.software.MemoryUniverseV85ReviewScopeComposeTest 7
run_test dispositions me.rerere.rikkahub.ui.software.ReviewRetentionAuditComposeTest 1
run_test drift-originals me.rerere.rikkahub.data.repository.V1252DriftOriginalDisclosureTest 4
run_test drift me.rerere.rikkahub.data.memory.MemoryUniverseP6Test#p6_backgroundConsolidationCreateAndUpdateWriteMinimalAssistantAudit 1


run_test cross-fairness me.rerere.rikkahub.data.repository.V85CrossGalaxyFairnessRoomTest 2
run_test seven-galaxy-journey me.rerere.rikkahub.data.repository.V1252SevenGalaxyJourneyTest 1
run_test long-review me.rerere.rikkahub.data.repository.V85LongReviewEditRoomTest 1

run_test decision-outcome me.rerere.rikkahub.data.repository.V1252DecisionOutcomeRoomTest 1

run_test paid-post me.rerere.rikkahub.data.repository.V1252SingleDispatchRoomTest 2

run_test scoped-read-cost me.rerere.rikkahub.data.repository.V1252LedgerScopedReadRoomTest 1
run_test semantic-disposition me.rerere.rikkahub.data.repository.V1252SemanticDispositionJourneyTest 3
run_test semantic-schema me.rerere.rikkahub.data.repository.V85SemanticSchemaRoomTest 1
run_test short-entity me.rerere.rikkahub.data.repository.ShortEntityRecallRoomTest 1
run_test full-selection me.rerere.rikkahub.data.repository.V85ReviewStartExclusionRoomTest 1
run_test disclosed-candidates me.rerere.rikkahub.data.repository.V85CandidateDisclosureRoomTest 1
run_test large-galaxy me.rerere.rikkahub.data.repository.V1252LargeGalaxyJourneyTest 1
for name in InfoSET-cross-theme-facts InfoSET-cross-galaxy-confirmation InfoSET-V1252-cross-day-budget-confirmation InfoSET-V85-review-scope InfoSET-V85-whole-library-confirmation InfoSET-V85-production-review-scope InfoSET-V85-production-whole-disclosure InfoSET-V85-group-evidence InfoSET-V1252-independent-review-0 InfoSET-V1252-independent-review-1 InfoSET-V1252-observed-review-timing InfoSET-V1252-galaxy-observer-preview; do
  adb exec-out run-as "$app" cat "cache/v85-review-frames/$name.png" > "$dir/$name.png" || failures+=("$name-pull")
  python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/$name.png" || failures+=("$name-png")
done
for report in v1252-seven-galaxy-journey v1252-budget-stop-journey v1252-round-budget-stop-journey v1252-semantic-disposition-journey v1252-large-galaxy-journey v1259-review-output-recovery v1259-review-consolidation-target; do
  adb exec-out run-as "$app" cat "cache/$report.json" > "$dir/$report.json" || failures+=("$report-pull")
  python3 -m json.tool "$dir/$report.json" >/dev/null || failures+=("$report-json")
done
if (( ${#failures[@]} )); then printf "Failed gate: %s\n" "${failures[@]}"; exit 1; fi
