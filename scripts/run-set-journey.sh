#!/usr/bin/env bash
set -euo pipefail
case "$1" in
  wanxiang) class=ConverterJourneyTest; method=wanxiangNodesReturnToTheSameOrbitOnPhoneAndRail ;;
  axis) class=ConverterJourneyTest; method=setAxisRetainsChatDraftAndHidesForKeyboardAndDetail ;;
  converter) class=ConverterJourneyTest; method=converterHandsOffToBothShellsAndReturnsThroughTheLock ;;
  video) class=ManagedMomentVideoTest; method=providerImportRequiresPlayableVideoTrackAndLeavesNoFailedRow ;;
  video-ui) class=ManagedMomentVideoUiTest; method=pickerCancelPublishAndOpenPlayer ;;
  mailbox) class=SoftwareMomentJourneyTest; method=futureMailSendReviewAndRecipientUnseal ;;
  *) exit 2 ;;
esac
mkdir -p journey-results
df -h . > journey-results/disk.txt
free -m > journey-results/memory.txt
adb logcat -v threadtime -s ConverterJourney:I MailJourney:I VideoJourney:I TestRunner:I AndroidRuntime:E WindowManager:W > journey-results/device.log &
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
trap 'kill "$log_pid" ${snapshot_pid:+"$snapshot_pid"} 2>/dev/null || true' EXIT
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell wm size 720x1560
adb shell wm density 280
if [[ "$1" == axis || "$1" == wanxiang ]]; then adb shell settings put secure show_ime_with_hard_keyboard 1; fi
adb shell settings put system screen_off_timeout 1800000
adb install -t -r device-apks/app.apk
adb install -t -r device-apks/tests.apk
# A boot-complete broadcast can precede a usable launcher. Probe the actual HOME
# window before the converter starts, outside the timed return-and-swipe journey.
if [[ "$1" == converter || "$1" == axis || "$1" == wanxiang ]]; then
    home=$(timeout 10s adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1)
    [[ "$home" == */* ]] || exit 1
    timeout 15s adb shell am start -W -n "$home" > journey-results/launcher-start.txt
    ready=false
    for _ in {1..20}; do
        timeout 5s adb shell dumpsys window | grep -F 'mCurrentFocus=' > journey-results/launcher-focus.txt || true
        if grep -Fq " ${home%%/*}/" journey-results/launcher-focus.txt; then ready=true; break; fi
        sleep 1
    done
    if [[ "$ready" != true ]]; then echo "Launcher failed to acquire foreground" >&2; exit 1; fi
fi
fqcn="me.rerere.rikkahub.ui.software.$class"
status=0
timeout --kill-after=10s 9m adb shell am instrument -w -r -e class "$fqcn#$method" -e captureSoftwareHome true -e captureJourneyVideo "$capture_video" com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner > journey-results/instrumentation.txt 2>&1 || status=$?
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
