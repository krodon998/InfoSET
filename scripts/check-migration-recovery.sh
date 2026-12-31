#!/usr/bin/env bash
# CI only. The runner owns a clean AVD and a debug installation with synthetic data.
set -eu -o pipefail
test "${GITHUB_ACTIONS:-}" = true
test "$(timeout 20s adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1 || test "$(timeout 20s adb shell getprop ro.boot.qemu | tr -d '\r')" = 1
if [[ "${INFOSET_PREBUILT_TEST_APKS:-}" == 1 ]]; then
    timeout 90s adb install -r app/build/outputs/apk/github/debug/app-github-x86_64-debug.apk
    timeout 90s adb install -r app/build/outputs/apk/androidTest/github/debug/app-github-debug-androidTest.apk
else
    bash scripts/verify-tool-recovery.sh :app:installGithubDebug :app:installGithubDebugAndroidTest
fi

runner=com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner

# am instrument can report "Process crashed" and INSTRUMENTATION_CODE: 0
# while the adb command itself exits successfully. Capture every failed case
# before android-emulator-runner tears down this CI-only synthetic device.
# Collect only exception/crash/process evidence, never app preferences or DB
# contents. Mask accidental credential-shaped text even in synthetic logs.
redact_failure_diagnostics() {
    sed -E \
        -e 's/([Aa]uthorization[":=[:space:]]+([Bb]earer[[:space:]]+)?)[^[:space:],";]+/\1[REDACTED]/g' \
        -e 's/([Aa][Pp][Ii][_-]?[Kk][Ee][Yy][":=[:space:]]+)[^[:space:],";]+/\1[REDACTED]/g' \
        -e 's/sk-[[:alnum:]_-]{12,}/[REDACTED]/g'
}
case_failure_diagnostics() {
    local status=$1
    printf '\nInstrumentation failed (adb exit %s); bounded synthetic-emulator diagnostics:\n' "$status"
    timeout 20s adb devices -l || true
    printf '\n--- Java/native crash buffer (last 240 lines) ---\n'
    timeout 20s adb logcat -b crash -d -t 240 -v threadtime | redact_failure_diagnostics || true
    printf '\n--- Runtime, test runner, process and emulator failures (last 250 filtered lines) ---\n'
    timeout 20s adb logcat -b main -b system -d -t 1600 -v threadtime \
        AndroidRuntime:E TestRunner:E ActivityManager:W ActivityTaskManager:W libc:F DEBUG:F lmkd:I '*:S' \
        | tail -n 250 | redact_failure_diagnostics || true
    printf '\n--- Process death and ANR events (last 100 filtered lines) ---\n'
    timeout 20s adb logcat -b events -d -t 1200 -v threadtime am_crash:I am_proc_died:I am_kill:I am_anr:I '*:S' \
        | tail -n 100 | redact_failure_diagnostics || true
}

# Only a proven system launcher ANR can disrupt the platform's foreground
# clipboard permission. This script's CI + qemu guards above must remain in
# force. Never retry ordinary application assertions or touch a real device.
clipboard_launcher_anr_active() {
    local events windows
    events=$(timeout 20s adb logcat -b events -d -t 1200 -v threadtime am_anr:I '*:S') || return 1
    grep -Eq 'am_anr.*com\.android\.launcher3.*Input dispatching timed out' <<< "$events" || return 1
    windows=$(timeout 20s adb shell dumpsys window windows) || return 1
    grep -Eiq 'Application Not Responding.*com\.android\.launcher3|com\.android\.launcher3.*Application Not Responding|Quickstep isn.t responding' <<< "$windows"
}

recover_clipboard_launcher_anr() {
    local windows
    printf '%s\n' 'Stock Quickstep ANR overlay confirmed on synthetic CI emulator; clearing only that launcher process'
    timeout 20s adb shell am force-stop com.android.launcher3 || return 1
    for ((i=0; i<10; i++)); do
        windows=$(timeout 20s adb shell dumpsys window windows) || return 1
        if ! grep -Eiq 'Application Not Responding|Quickstep isn.t responding' <<< "$windows"; then
            return 0
        fi
        sleep 1
    done
    printf '%s\n' 'System ANR dialog did not disappear; no clipboard retry' >&2
    return 1
}

run_case() {
    local result status=0
    local clipboard_case=me.rerere.rikkahub.ui.pages.chat.ChatExportSheetTest
    if [[ "$1" == "$clipboard_case" && "${3:-}" != launcher-retry ]] && clipboard_launcher_anr_active; then
        recover_clipboard_launcher_anr || return 1
    fi
    printf 'Running %s (%s)\n' "$1" "$2"
    result=$(timeout 360s adb shell am instrument -w -e class "$1" -e deliveryPhase "$2" "$runner" 2>&1) || status=$?
    printf '%s\n' "$result"
    if (( status != 0 )) ||
        ! grep -Eq '^OK \([1-9][0-9]* tests?\)' <<< "$result" ||
        grep -Eq '(^INSTRUMENTATION_FAILED:|^INSTRUMENTATION_RESULT: shortMsg=|^INSTRUMENTATION_CODE: 0[[:space:]]*$|^FAILURES!!!)' <<< "$result"
    then
        case_failure_diagnostics "$status"
        if [[ "$1" == "$clipboard_case" && "${3:-}" != launcher-retry ]] &&
            grep -q 'copySelectionIncludesToolsOnlyWhenRequested' <<< "$result" &&
            grep -q 'ComposeTimeoutException' <<< "$result" &&
            clipboard_launcher_anr_active
        then
            recover_clipboard_launcher_anr || return 1
            printf '%s\n' 'Retrying the full clipboard class once; original failed instrumentation and ANR logs retained above.'
            run_case "$1" "$2" launcher-retry
            return $?
        fi
        return 1
    fi
}

shard=${1:-all}
case "$shard" in all|1|2|3|4) ;; *) echo 'Unknown test shard' >&2; exit 2 ;; esac
if [[ "$shard" == all || "$shard" == 1 ]]; then
    run_case me.rerere.rikkahub.ui.pages.setting.ModelSelectionPageTest both
    run_case me.rerere.rikkahub.ui.pages.reading.MixedShelfTest both
    run_case 'me.rerere.rikkahub.ui.software.DotPreviewChatJourneyTest#agentSettings' both
    run_case me.rerere.rikkahub.ui.components.ui.LauncherIconTest both
    run_case me.rerere.rikkahub.ui.components.ui.SetGlassActionTest both
    run_case me.rerere.rikkahub.ui.pages.mailbox.LetterMenuTest both
    run_case me.rerere.rikkahub.ui.pages.chat.ReaderOrbitTest both
    run_case me.rerere.rikkahub.data.vault.IntentModelAccessTest both
    run_case me.rerere.rikkahub.ui.software.PrivatePagesTest both
    run_case 'me.rerere.rikkahub.data.repository.HomeLifeRoomTest#segmentOwnershipAndReminders' both
    run_case me.rerere.rikkahub.data.repository.DiaryToolAccessTest both
    run_case me.rerere.rikkahub.data.db.dao.SharedStateDAOTest both
    run_case me.rerere.rikkahub.data.db.dao.AireEventRestoreTest both
    run_case 'me.rerere.rikkahub.ui.pages.software.DiaryLeavesTest' both
    run_case 'me.rerere.rikkahub.data.repository.HouseholdReopenTest' both
    run_case 'me.rerere.rikkahub.data.db.dao.DynamicPostDAOTest#nowToolsRetryRestoreReadAndUndoOnRealRoom' both
    run_case 'me.rerere.rikkahub.data.db.dao.DynamicPostDAOTest#nowPagingHandlesTimestampTiesAndLiteralSearch' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#mixedContinuationIsVerifiedBeforeCleanupAndSurvivesReopen' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#readingToolsCommitRealMembershipAndRejectEmptyOrPartialSeries' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#newBookAndEditsAreSearchableWithoutOpeningOrSyncing' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#readingAnOpenSeriesSeesEveryCommittedChapterChange' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#appendedChapterRetainsBothCollectionsAndSharedBookFavorite' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#sharedGroupsUseOneIdentityAcrossActors' both
    # P30 additions; retain the R16 stateful sequences above.
    run_case me.rerere.rikkahub.ui.software.DiscountReviewChoiceTest both
    run_case me.rerere.rikkahub.data.repository.AtomWorkHandoffRoomTest both
    run_case 'me.rerere.rikkahub.data.repository.HomeLifeRoomTest#agendaToolBrowsesOwnedMonthsAndExactDetails' both
    run_case 'me.rerere.rikkahub.data.repository.HomeLifeRoomTest#fixedTaskReviewNeedsExplicitApprovalAndExactScheduleAndTarget' both
    run_case 'me.rerere.rikkahub.data.repository.HomeLifeRoomTest#fixedMcpToolRejectsUnapprovedChangedOrExpiredPlans' both
    run_case me.rerere.rikkahub.data.memory.MemoryAtomEditServiceTest both
    run_case me.rerere.rikkahub.data.db.dao.MemoryAtomDAOTest both
fi
if [[ "$shard" == all || "$shard" == 2 ]]; then
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#authoredLongTextStaysExactAcrossRetriesEditsAndPinnedPages' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#sharedTrashRoundTripsFromDiscoveryWithoutKnowingIds' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#knownSeriesAutoGroupAsPermanentOngoing' both
    run_case me.rerere.rikkahub.data.repository.IntentTaskRoomTest both
    run_case me.rerere.rikkahub.ui.pages.setting.ContextPresetGestureTest both
    run_case me.rerere.rikkahub.ui.pages.setting.ContextSlotDragTest both
    run_case me.rerere.rikkahub.ui.components.intelligent.InlineAnswerTest both
    run_case me.rerere.rikkahub.ui.components.QuietFeedbackTest both
    run_case me.rerere.rikkahub.data.sync.DatabaseBackupTest both
    run_case me.rerere.rikkahub.ui.pages.chat.ChatExportSheetTest both
    run_case me.rerere.rikkahub.ui.pages.chat.ChatProcessingIndicatorTest both
    run_case me.rerere.rikkahub.ui.pages.chat.MessageInteractionTest both
    run_case 'me.rerere.rikkahub.data.vault.VaultActorSessionTest#localJournalSurvivesReopenWithoutRemoteAndIsActorScoped' both
    run_case 'me.rerere.rikkahub.data.sync.BackupManagerTest#skillsRoundTripAndPruneMissingNames' both
    run_case me.rerere.rikkahub.ui.software.ModeInjectionSelectionTest both
    run_case me.rerere.rikkahub.ui.software.DockAndOrbitTest both
    run_case me.rerere.rikkahub.ui.components.message.OrbitBubbleOutlineTest both
    timeout 720s bash scripts/capture-software72.sh
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#savedProjectIsReadFromDiskAndStaleEditsCannotOverwriteIt' both
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#projectSurvivesProcessRestart' write
    timeout 30s adb shell am force-stop com.infoset.app.debug
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#projectSurvivesProcessRestart' read
    # P30 additions; retain the R16 stateful sequences above.
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#sharedAdministrationRemovesOnlySelectedLinksAndPreservesIndependentNotes' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#wholeBookClassificationIncludesCrossChapterSharedLinks' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#readingToolSourcesUseSameMaterializedPathsAsShelfAndNeverConfusePersonalGroups' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#legacySharedMigrationPreservesCollisionsBothPositionsAndTrash' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#batchesKeepOrderAndRejectReservedGroupsOrUnknownBooksAtomically' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#chatBookReferenceRevalidatesEditionAndBothRemovedScopes' both
    run_case me.rerere.rikkahub.ui.pages.reading.ReaderMarkInteractionTest both
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#archiveSearchOpensOlderUnselectedMessage' both
    run_case 'me.rerere.rikkahub.ui.software.DotPreviewChatJourneyTest#compressionAndCache' both
fi
if [[ "$shard" == all || "$shard" == 3 ]]; then
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#removingJoinedBranchKeepsMainAndRestoresRecordExactlyOnce' both
    run_case 'me.rerere.rikkahub.data.repository.LifeRandomRepositoryTest#sameGitLetterHasOneTargetInEitherOrder' both
    run_case 'me.rerere.rikkahub.data.repository.LifeRandomRepositoryTest#exactNewerLetterUndoIsScopedIdempotentAndRestorable' both
    run_case 'me.rerere.rikkahub.data.db.fts.MessageFtsManagerTest#atomizationIsOneAtomicReplayableAndReversibleBatch' both
    run_case 'me.rerere.rikkahub.data.db.fts.MessageFtsManagerTest#activeRecallReturnsCompactPreviewsAndPagesAuthorizedOriginals' both
    run_case 'me.rerere.rikkahub.data.repository.LifeRandomRepositoryTest#offlineZipImportCanMoveRepeatAndUndoWithoutLosingSource' both
    run_case me.rerere.rikkahub.data.repository.MonthlyLetterTransactionTest both
    run_case me.rerere.rikkahub.service.DeliveryRestartTest write
    timeout 30s adb shell am force-stop com.infoset.app.debug
    run_case me.rerere.rikkahub.service.DeliveryRestartTest read
    run_case me.rerere.rikkahub.data.ai.tools.ScopedGrantStorageTest both
    run_case me.rerere.rikkahub.ui.pages.chat.ApprovalNavigationTest both
    run_case 'me.rerere.rikkahub.data.repository.SourceMigrationStoreTest#invalidStoredBytesAbortTheEntireCommit' both
    run_case 'me.rerere.rikkahub.data.repository.SourceMigrationStoreTest#repeatedImportIsIdempotent' both
    run_case me.rerere.rikkahub.ui.components.ai.DiskRibbonTest both
    run_case me.rerere.rikkahub.ui.components.ai.CompressionTimelineTest both
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#archivedPrimaryRestartsOnWritableMain' both
    run_case 'me.rerere.rikkahub.ui.software.SoftwareMomentJourneyTest#replyReturnsToSameTimelineItemWithUpdatedCount' both
    run_case 'me.rerere.rikkahub.ui.software.SoftwareVisualSettingsTest#armillaryTitleTogglesTheInstrumentInPlace' both
    run_case 'me.rerere.rikkahub.ui.software.DotPreviewChatJourneyTest#providerDiscountControls' both
    run_case 'me.rerere.rikkahub.data.runtime.ModelRoutingEngineAcceptanceTest#toolUnavailableRecoveryAutoResumesOnlySafeRetryableWork' both
    run_case 'me.rerere.rikkahub.data.runtime.ModelRoutingEngineAcceptanceTest#compressionWaitingNoCandidateRefreshesCurrentExplicitPoolWithoutFallback' both
    run_case me.rerere.rikkahub.ui.software.MemoryOrganizationJourneyTest both
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#resumeKeepsTheTailOrTheMessageBeingRead' both
    # P30 additions; retain the R16 stateful sequences above.
    run_case 'me.rerere.rikkahub.data.db.fts.MessageFtsManagerTest#favoriteToolKeepsAssistantOwnershipAndRollsBackBulkChanges' both
    run_case me.rerere.rikkahub.data.db.migrations.Migration_61_62_Test both
    run_case me.rerere.rikkahub.data.db.dao.UsageRecordDAOTest both
fi
if [[ "$shard" == all || "$shard" == 4 ]]; then
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#returningFromMemorySettingsAndRecreatingKeepsNarrationViewport' both
    run_case 'me.rerere.rikkahub.data.db.fts.MessageFtsManagerTest#segmentEditsShareLedgerAndRestoreSourceLinksAcrossRestart' both
    run_case me.rerere.rikkahub.data.repository.GalaxyLedgerRoomTest both
    run_case 'me.rerere.rikkahub.data.db.dao.ObjectReferenceDAOTest#ledgerEvidenceQueryReturnsOnlyOwningLibraryAtomSources' both
    run_case 'me.rerere.rikkahub.ui.software.SoftwareVisualSettingsTest#ledgerRecallSearchRevealsIndependentSwitch' both
    run_case 'me.rerere.rikkahub.ui.software.SoftwareVisualSettingsTest#recallSettingSearchRevealsTheActualSliderAndReturnsToTheGroupList' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#authoredBooksKeepVersionsOrderAndOwnership' both
    run_case 'me.rerere.rikkahub.data.memory.MemoryGalaxyServiceTest#boundedHistoryKeepsManualRemovalAndFilteredPageOrder' both
    run_case 'me.rerere.rikkahub.data.memory.MemoryGalaxyServiceTest#d12_chainedUndoRunsNewestFirstInOneTransaction' both
    run_case 'me.rerere.rikkahub.data.memory.MemoryGalaxyServiceTest#d12_cascadeFailureRollsBackEarlierUndoSteps' both
    run_case 'me.rerere.rikkahub.data.memory.MemoryGalaxyServiceTest#d15_autoOnlyAddsAndDoesNotUndoManualRemoval' both
    run_case 'me.rerere.rikkahub.data.memory.MemoryGalaxyServiceTest#ledgerRefreshIsScopedVersionedAndPreservesManualPlacement' both
    run_case 'me.rerere.rikkahub.data.memory.MemoryGalaxyServiceTest#transferOfLastMembershipIsAtomicAndOneUndoRestoresAllMemberships' both
    run_case 'me.rerere.rikkahub.data.memory.MemoryUniverseP6Test#consolidationBindsMultipleEvidenceTurnsAndRevocationScrubsDependentSummary' both
    run_case 'me.rerere.rikkahub.data.repository.LifeRandomRepositoryTest#skyKeepsTenDrawsAndPreservesSavedSnapshotsAndPool' both
    run_case 'me.rerere.rikkahub.data.repository.LifeRandomRepositoryTest#datedBoxUsesOriginalScheduleOnFirstImportAndRetry' both
    run_case 'me.rerere.rikkahub.data.repository.LifeRandomRepositoryTest#prizeRequestIsIdempotentAndIsolated' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#repairTwoImportedVolumesOnceAndNeverIncludeIndexes' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#removalAndRestorePreserveBothReadersAndOriginalNoteVersions' both
    run_case 'me.rerere.rikkahub.data.repository.ReadingRepositoryTest#recentlyRemovedEventKeepsOwnerCompletionAndReminderUntilPurged' both
    run_case 'me.rerere.rikkahub.data.repository.LifeRandomRepositoryTest#pendingFutureLetterRemainsUnreadAfterMigration' both
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#readPagedWindowAndDeleteSelectedWindows' both
    run_case me.rerere.rikkahub.ui.pages.mailbox.ImmersiveLetterReaderTest both
    run_case me.rerere.rikkahub.ui.software.MemoryUniverseP10JourneyTest both
    run_case me.rerere.rikkahub.ui.software.MemoryUniverseP11GovernanceComposeTest both
    run_case me.rerere.rikkahub.ui.software.MemoryUniverseP11ManageComposeTest both
    run_case me.rerere.rikkahub.ui.software.MemoryUniverseP11ReviewComposeTest both
    run_case me.rerere.rikkahub.ui.software.MemoryUniverseP14ArchiveTest both
    run_case 'me.rerere.rikkahub.ui.software.DotPreviewMemoryJourneyTest#settingsFolders' both
    run_case me.rerere.rikkahub.ui.components.ai.PaperComposerSizingTest both
    run_case 'me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#composerMeasuresNarrowGlyphsAndKeepsFocusedDraftAcrossLayoutChanges' both
fi
