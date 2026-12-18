#!/usr/bin/env bash
# Only the clean CI emulator creates this evidence. Copy exactly the files from this test.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1 || test "$(adb shell getprop ro.boot.qemu | tr -d '\r')" = 1
out=build/software74-preview
mkdir -p "$out"
runner=com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner
caseName='me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#scrubDraftWithGlassAndVisitArchive'
movie=/sdcard/Download/InfoSET-cursor-74.mp4
pid=""
finish() {
    if [[ "$pid" =~ ^[0-9]+$ ]]; then
        adb shell "kill -2 $pid" >/dev/null 2>&1 || true
        for _ in {1..12}; do
            adb shell "test -d /proc/$pid" || break
            sleep .25
        done
    fi
    adb shell settings put global animator_duration_scale "$original" || true
    for name in 1-editor 2-lens 3-caret 4-windows 5-archive; do
        adb pull "/sdcard/Download/InfoSET-native-preview/software74-$name.png" "$out/" || true
    done
    adb pull "$movie" "$out/" || echo "::warning::Screen recording unavailable, check the PNG frames."
}
original=$(adb shell settings get global animator_duration_scale | tr -d '\r')
trap finish EXIT
adb shell settings put global animator_duration_scale 1
pid=$(adb shell "screenrecord --size 720x1600 --bit-rate 6000000 --time-limit 55 $movie >/dev/null 2>&1 </dev/null & echo \$!" | tr -d '\r') || true
echo "Capturing $caseName"
result=$(adb shell am instrument -w -e class "$caseName" -e captureSoftwareHome true "$runner" 2>&1) || {
    printf '%s\n' "$result"
    adb logcat -d -t 120 -s AndroidRuntime:E TestRunner:E ActivityManager:W || true
    exit 1
}
printf '%s\n' "$result"
grep -Eq '^OK \([1-9][0-9]* tests?\)' <<< "$result"
