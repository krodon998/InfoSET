#!/usr/bin/env bash
# The empty Actions AVD is the only target. Capture only the test package and named fixture files.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1 || test "$(adb shell getprop ro.boot.qemu | tr -d '\r')" = 1
out=build/atlas
mkdir -p "$out/p14-frames"
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell wm size 720x1560
adb shell wm density 280
adb shell settings put system screen_off_timeout 1800000
adb shell settings put global animator_duration_scale 1
adb install -t -r app/build/outputs/apk/github/debug/*x86_64*.apk
adb install -t -r app/build/outputs/apk/androidTest/github/debug/*.apk

runner=com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner
prefix=me.rerere.rikkahub.ui.software
movie=/sdcard/Download/Atlas.mp4
status=0
run_suite() {
    local name=$1 cases=$2
    shift 2
    adb shell am instrument -w -e class "$cases" "$@" "$runner" | tee "$out/$name.txt" || status=1
    grep -Eq '^OK \([1-9][0-9]* tests?\)' "$out/$name.txt" || status=1
}
frames() {
    adb exec-out run-as com.infoset.app.debug tar cf - cache/p14-frames |
        tar xf - --strip-components=2 -C "$out/p14-frames"
}
record() {
    movie="/sdcard/Download/$1.mp4"
    pid=$(adb shell "screenrecord --size 720x1560 --bit-rate 5200000 --time-limit 150 $movie >/dev/null 2>&1 </dev/null & echo \$!" | tr -d '\r')
}
stop_recording() {
    if [[ "$pid" =~ ^[0-9]+$ ]]; then
        adb shell "kill -2 $pid" || true
        for _ in {1..20}; do
            adb shell "test -d /proc/$pid" || break
            sleep .25
        done
    fi
    adb pull "$movie" "$out/" || status=1
}
if [[ "${ATLAS_VARIANT:-current}" == current ]]; then
    record Cache
    run_suite cache "$prefix.ChatTimelineJourneyTest#cacheSettingsAreScopedToTheCurrentChatAndNeedExplicitConsent" -e captureSoftwareHome true
    stop_recording
    for name in chat folder detail; do
        adb pull "/sdcard/Download/InfoSET-native-preview/cache-$name.png" "$out/" || status=1
    done
fi
record Atlas
run_suite atlas "$prefix.AtlasMotionTest#skyAndRecord"
stop_recording
frames || status=1
cp "$out/p14-frames/frames.jsonl" "$out/sky.jsonl" || status=1
record Journey
run_suite journey "$prefix.MemoryUniverseP8JourneyTest#orbitAndEnterFromSkyAndWave" -e captureSoftwareHome true -e atlasVariant "${ATLAS_VARIANT:-current}"
stop_recording
for name in overview focus wave return; do
    adb pull "/sdcard/Download/InfoSET-native-preview/sky-$name.png" "$out/" || status=1
done
test -s "$out/Journey.mp4" || status=1
record Habitat
run_suite habitat "$prefix.AtlasMotionTest#walkDownstairs"
stop_recording
frames || status=1
cp "$out/p14-frames/frames.jsonl" "$out/rooms.jsonl" || status=1
run_suite optics "$prefix.AtlasMotionTest#printedAndOpticalSurfaces"
frames || status=1
test -s "$out/Atlas.mp4" || status=1
cases="$prefix.SettingsControlsTest,$prefix.DockAndOrbitTest,$prefix.SoftwareCompactLayoutTest#actualDeskPapersFitBetweenBulbAndGlass"
if [[ "${ATLAS_VARIANT:-current}" == current ]]; then cases="$cases,$prefix.AtlasShaderTest"; fi
run_suite controls "$cases"
run_suite bubbles "$prefix.ChatTimelineJourneyTest#softwareChatPlacesPortraitsBesideBubblesWithModelIconsHidden" -e captureSoftwareHome true -e captureAtlas true
run_suite rings "$prefix.SoftwareVisualSettingsTest#armillaryTitleTogglesTheInstrumentInPlace" -e captureSoftwareHome true -e captureAtlas true
for name in bubbles rings-0 rings-1; do
    adb pull "/sdcard/Download/InfoSET-native-preview/atlas-$name.png" "$out/" || status=1
done
run_suite life "$prefix.SoftwareMomentJourneyTest#replyReturnsToSameTimelineItemWithUpdatedCount,$prefix.SoftwareMomentJourneyTest#futureMailSendReviewAndRecipientUnseal" -e captureSoftwareHome true -e captureAtlas true
for name in InfoSET-Home InfoSET-Mail-sent InfoSET-Mail-inbox InfoSET-Mail-open atlas-timeline; do
    adb pull "/sdcard/Download/InfoSET-native-preview/$name.png" "$out/" || status=1
done
bash scripts/capture-software72.sh || status=1
exit "$status"
