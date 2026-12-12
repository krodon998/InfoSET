#!/usr/bin/env bash
set -euo pipefail
case "$1" in
  wanxiang) class=ConverterJourneyTest; method=wanxiangNodesReturnToTheSameOrbitOnPhoneAndRail ;;
  github-mcp) class=SoftwareVisualSettingsTest; method=officialGitHubMcpCanBeOpenedSavedAndReopened ;;
  model-picker) class=SoftwareVisualSettingsTest; method=hundredModelPickerKeepsSaveVisibleAndPersistsTheLastCandidate ;;
  assistant-settings) class=SoftwareVisualSettingsTest; method=chatSettingsAndAssistant ;;
  settings-one) class=SoftwareVisualSettingsTest; method=settingsOne ;;
  settings-two) class=SoftwareVisualSettingsTest; method=settingsTwo ;;
  settings-three) class=SoftwareVisualSettingsTest; method=settingsThree ;;
  axis) class=ConverterJourneyTest; method=setAxisRetainsChatDraftAndHidesForKeyboardAndDetail ;;
  converter) class=ConverterJourneyTest; method=converterModeAvailabilityAndRootBackFollowExplicitModePolicy ;;
  video) class=ManagedMomentVideoTest; method=providerImportRequiresPlayableVideoTrackAndLeavesNoFailedRow ;;
  video-ui) class=ManagedMomentVideoUiTest; method=pickerCancelPublishAndOpenPlayer ;;
  moment-chat) class=SoftwareMomentJourneyTest; method=chatToolResultOpensOriginalPostAndReturnsToItsMessage ;;
  moment-photo) class=SoftwareMomentJourneyTest; method=choosePhotoPublishOpenAndHandleRemovedSource ;;
  moment-reply) class=SoftwareMomentJourneyTest; method=replyReturnsToSameTimelineItemWithUpdatedCount ;;
  context-recall) class=ChatTimelineJourneyTest; method=switchProviderRecallArchiveAndOpenOriginal ;;
  history-management) class=ChatTimelineJourneyTest; method=readPagedWindowAndDeleteSelectedWindows ;;
  archive-search) class=ChatTimelineJourneyTest; method=archiveSearchOpensOlderUnselectedMessage ;;
  assistant-edit) class=ChatTimelineJourneyTest; method=longPressAssistantBubbleAndCorrectWithoutModel ;;
  branch-set) class=ChatTimelineJourneyTest; method=softwareForkRoundTrip ;;
  branch-os) class=ChatTimelineJourneyTest; method=osForkRoundTrip ;;
  memory-library) class=ConverterJourneyTest; method=memoryAxisSwitchesOwnersAndDropsOpenFileOnGlobalToggle ;;
  memory-p7-parity) class=MemoryUniverseP7VisualTest; method=oldAndNewEngineKeepTheSameScreenshotStructure ;;
  memory-p8-overview) class=MemoryUniverseP8JourneyTest; method=u1_u12_overviewGalaxyAtomDetailAndBackUseRealSemanticsTree ;;
  memory-p9-detail) class=MemoryUniverseP9JourneyTest; method=p9VisualEvidenceAndConflictFlow ;;
  memory-p10-archive) class=MemoryUniverseP10JourneyTest; method=u3_archiveSearchFiltersMultiMembershipRestoreAndLocate ;;
  memory-p11-governance) class=MemoryUniverseP11ManageComposeTest; method=u6_manageJourneyUsesServiceForRenameLockArchiveRestoreMergeAndSpinOff ;;
  assistant-delete) class=SoftwareVisualSettingsTest; method=removingTheActiveAssistantKeepsTheVisibleListAnchor ;;
  vivo-long) class=ChatTimelineJourneyTest; method=longModeReopensAndReachesTheProviderFromALongConversation ;;
  chat-history) class=ChatTimelineJourneyTest; method=readTwoOlderPagesAndOpenAnArchivedQuote ;;
  surface-restart) class=SoftwareRestartJourneyTest; method=reopenNineSurfacesAfterProcessStop ;;
  mailbox) class=SoftwareMomentJourneyTest; method=futureMailSendReviewAndRecipientUnseal ;;
  *) exit 2 ;;
esac
mkdir -p journey-results
df -h . > journey-results/disk.txt
free -m > journey-results/memory.txt
adb logcat -v threadtime -s ConverterJourney:I MemorySource:I P7Parity:I ChatHistory:I ChatService:I ChatRequestFactory:I MailJourney:I SurfaceRestart:I MomentJourney:I VideoJourney:I CrashHandler:E TestRunner:I AndroidRuntime:E WindowManager:W ActivityManager:I lmkd:I libc:F DEBUG:F > journey-results/device.log &
log_pid=$!
# Copy completed native frames while ADB is live; a later disconnect should not erase earlier evidence.
snapshot_pid=""
capture_video=${CAPTURE_JOURNEY_VIDEO:-true}
if [[ "$capture_video" == true && ( "$1" == axis || "$1" == wanxiang ) ]]; then
    (
        while sleep 3; do
            timeout 5s adb pull -a /sdcard/Download/InfoSET-native-preview/. journey-results/ >/dev/null 2>&1 || true
        done
    ) &
    snapshot_pid=$!
fi
fixture_pid=""
trap 'kill "$log_pid" ${fixture_pid:+"$fixture_pid"} ${snapshot_pid:+"$snapshot_pid"} 2>/dev/null || true' EXIT
if [[ "$1" == context-recall || "$1" == vivo-long ]]; then
    python3 -u scripts/context-recall-fixture.py > journey-results/provider-fixture.log 2>&1 &
    fixture_pid=$!
    curl --retry 10 --retry-connrefused --retry-delay 1 --fail --silent http://127.0.0.1:18645/ready
    adb reverse tcp:18645 tcp:18645
fi
adb shell cat /proc/meminfo > journey-results/guest-memory.txt
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell wm size 720x1560
adb shell wm density 280
case "$1" in
    axis|wanxiang|branch-set|branch-os) adb shell settings put secure show_ime_with_hard_keyboard 1 ;;
esac
adb shell settings put system screen_off_timeout 1800000
adb install -t -r device-apks/app.apk
adb install -t -r device-apks/tests.apk
# Physical gestures wait for the actual Activity's window focus inside the journey.
# A cold emulator's launcher can ANR while resizing; dismiss that unrelated process before instrumentation.
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]; then
    home=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1)
    if [[ "$home" == */* ]]; then
        adb shell dumpsys window | grep -F 'mCurrentFocus=' > journey-results/launcher-focus.txt || true
        if grep -Fq "Application Not Responding: ${home%%/*}" journey-results/launcher-focus.txt; then
            adb shell am force-stop "${home%%/*}"
        fi
    fi
fi
fqcn="me.rerere.rikkahub.ui.software.$class"
extra_args=()
if [[ "$1" == memory-p11-governance ]]; then
    extra_args=(-e p14Manage true)
fi
if [[ "$1" == wanxiang ]]; then
    adb shell cmd overlay enable-exclusive --category com.android.internal.systemui.navbar.gestural
    adb shell settings put global enable_back_animation 1
    extra_args=(-e systemBackGesture true)
fi
if [[ "$1" == surface-restart ]]; then
    fixture=$(cat /proc/sys/kernel/random/uuid)
    extra_args=(-e restartFixture "$fixture")
    timeout 2m adb shell am instrument -w -r -e class "$fqcn#publishBeforeProcessStop" "${extra_args[@]}" \
        com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner > journey-results/before-restart.txt
    grep -Fq 'OK (1 test)' journey-results/before-restart.txt
    adb shell am force-stop com.infoset.app.debug
fi
status=0
timeout --kill-after=10s 9m adb shell am instrument -w -r -e class "$fqcn#$method" "${extra_args[@]}" -e captureSoftwareHome true -e captureJourneyVideo "$capture_video" com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner > journey-results/instrumentation.txt 2>&1 || status=$?
if [[ "$status" != 0 ]] || ! grep -Fq "OK (1 test)" journey-results/instrumentation.txt; then
    {
        cat /sys/fs/cgroup/memory.events 2>/dev/null || true
        sudo -n journalctl -b -u systemd-oomd --since '15 minutes ago' --no-pager 2>/dev/null | tail -12 || true
        find /tmp/android-runner -type f -name '*.dmp' -printf '%f %s bytes\n' 2>/dev/null || true
    } > journey-results/host-exit.txt
    timeout 6s adb logcat -b crash -d -t 150 > journey-results/crash.txt 2>/dev/null || true
    sudo -n dmesg --level=err,warn 2>/dev/null | grep -Ei "out of memory|oom-kill|killed process|segfault|qemu-system" | tail -30 > journey-results/host-errors.txt || true
fi
timeout 15s adb pull /sdcard/Download/InfoSET-native-preview/. journey-results/ || true
timeout 5s adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' > journey-results/focus.txt || true
python3 - "$fqcn" "$method" "$status" <<'CHECK'
import sys
from pathlib import Path
from xml.etree import ElementTree as ET
classname, method, status = sys.argv[1:]
result = Path("journey-results/instrumentation.txt").read_text(errors="replace")
fields = {}
events = []
for line in result.splitlines():
    if line.startswith("INSTRUMENTATION_STATUS: "):
        key, _, value = line[len("INSTRUMENTATION_STATUS: "):].partition("=")
        fields[key] = value
    elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
        if fields.get("class") == classname and fields.get("test") == method:
            events.append(int(line.split(":")[-1]))
        fields = {}
passed = status == "0" and events == [1, 0] and "INSTRUMENTATION_CODE: -1" in result
suite = ET.Element("testsuite", name=classname, tests="1", failures=str(int(not passed)))
case = ET.SubElement(suite, "testcase", classname=classname, name=method)
if not passed:
    ET.SubElement(case, "failure").text = result[-10000:]
ET.ElementTree(suite).write("journey-results/test.xml", encoding="utf-8", xml_declaration=True)
if not passed:
    sys.exit(f"Android runner status {status}, case events {events}; see instrumentation.txt")
CHECK

# Run separately so the original one-case journey and its XML stay independently verifiable.
case "$1" in
  memory-p7-parity) python3 scripts/check-p14-frames.py Phenomena ;;
  memory-p8-overview) python3 scripts/check-p14-frames.py Continuity ;;
  memory-p9-detail) python3 scripts/check-p14-frames.py Sky ;;
  memory-p10-archive) python3 scripts/check-p14-frames.py Archive ;;
  memory-p11-governance) python3 scripts/check-p14-frames.py Governance ;;
esac

case "$1" in
  mailbox) pictures=(Mail-sent Mail-inbox) ;;
  moment-photo) pictures=(Moment-photo Moment-missing) ;;
  moment-reply) pictures=(Home) ;;
  memory-p7-parity) pictures=(Memory-P7-old Memory-P7-new) ;;
  memory-p8-overview) pictures=(Memory-P8-overview Memory-P8-current-focus Memory-P8-focused Memory-P8-atom-detail Memory-P8-returned-overview) ;;
  memory-p9-detail) pictures=(Memory-P9-high-core-bulge Memory-P9-new-high-core-pinned Memory-P9-dormant Memory-P9-white-dwarf Memory-P9-accretion-disk Memory-P9-binary Memory-P9-multi-membership-companion Memory-P9-markdown-atom Memory-P9-long-detail Memory-P9-edit-screen Memory-P9-optimistic-conflict Memory-P9-galaxy-card-read-only) ;;
  memory-p10-archive) pictures=(Memory-P10-archive-multi-membership Memory-P10-review-read-only Memory-P10-search Memory-P10-detail Memory-P10-locate) ;;
  *) pictures=() ;;
esac
for picture in "${pictures[@]}"; do
    test -s "journey-results/InfoSET-$picture.png"
done
