#!/usr/bin/env bash
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1 || test "$(adb shell getprop ro.boot.qemu | tr -d '\r')" = 1
bash scripts/verify-tool-recovery.sh :app:installGithubDebug :app:installGithubDebugAndroidTest
adb shell wm size 720x1560
adb shell wm density 280
adb shell settings put global animator_duration_scale 1
out=build/atlas
mkdir -p "$out"
movie=/sdcard/Download/Atlas.mp4
pid=$(adb shell "screenrecord --size 720x1560 --bit-rate 6000000 --time-limit 100 $movie >/dev/null 2>&1 </dev/null & echo \$!" | tr -d '\r')
finish() {
    if [[ "$pid" =~ ^[0-9]+$ ]]; then
        adb shell "kill -2 $pid" || true
        for _ in {1..20}; do
            adb shell "test -d /proc/$pid" || break
            sleep .25
        done
    fi
    adb pull "$movie" "$out/" || true
    adb exec-out run-as com.infoset.app.debug tar cf - -C cache p14-frames | tar xf - -C "$out"
}
trap finish EXIT
runner=com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner
adb shell am instrument -w -e class me.rerere.rikkahub.ui.software.AtlasMotionTest "$runner" | tee "$out"/result.txt
finish
trap - EXIT
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$out/result.txt"
test -s "$out/Atlas.mp4"
bash scripts/capture-software72.sh
prefix=me.rerere.rikkahub.ui.software
cases="$prefix.SettingsControlsTest,$prefix.DockAndOrbitTest,$prefix.SoftwareCompactLayoutTest#actualDeskPapersFitBetweenBulbAndGlass"
cases="$cases,$prefix.ChatTimelineJourneyTest#softwareChatPlacesPortraitsBesideBubblesWithModelIconsHidden"
adb shell am instrument -w -e class "$cases" "$runner" | tee "$out/controls.txt"
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$out/controls.txt"
