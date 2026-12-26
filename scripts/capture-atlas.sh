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
    mkdir -p "$out/p14-frames"
    adb exec-out run-as com.infoset.app.debug tar cf - cache/p14-frames |
        tar xf - --strip-components=2 -C "$out/p14-frames"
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
cases="$cases,$prefix.SoftwareVisualSettingsTest#armillaryTitleTogglesTheInstrumentInPlace"
if [[ "${ATLAS_VARIANT:-current}" == current ]]; then cases="$cases,$prefix.AtlasShaderTest"; fi
adb shell am instrument -w -e class "$cases" -e captureSoftwareHome true -e captureAtlas true "$runner" | tee "$out/controls.txt"
for name in bubbles rings-0 rings-1; do
    adb pull "/sdcard/Download/InfoSET-native-preview/atlas-$name.png" "$out/" || true
done
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$out/controls.txt"
