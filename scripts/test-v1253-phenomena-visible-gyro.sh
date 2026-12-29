#!/usr/bin/env bash
# Isolated CPU/GPU emulator fixture, no real accounts, model calls, release keys or signing job.
set -euo pipefail
dir=build/v1253-phenomena
mkdir -p "$dir"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' | head -1)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' | head -1)
test -s "$apk" && test -s "$testapk"
# A newly booted Launcher can still be doing package/display initialization.
# Capture diagnostics even when instrumentation or a screenshot fails.
collect_diagnostics() {
  adb logcat -b crash -d > "$dir/crashes.txt" || true
  adb logcat -d -s ActivityManager WindowManager AndroidRuntime > "$dir/system-window.txt" || true
  adb shell dumpsys activity exit-info "$app" > "$dir/exit-info.txt" || true
  adb shell dumpsys window windows > "$dir/windows.txt" || true
  adb exec-out screencap -p > "$dir/final-screen.png" || true
  # Earlier failed journeys can already have observed a real mid-frame.
  # Preserve it for diagnosis, never let partial images pass the strict gate.
  for shot in overview-starburst overview-capture focused-capture; do
    if [[ ! -s "$dir/$shot.png" ]] && adb shell test -s "/sdcard/Download/InfoSET-native-preview/v1253-phenomena-$shot.png"; then
      adb pull "/sdcard/Download/InfoSET-native-preview/v1253-phenomena-$shot.png" "$dir/$shot.png" || true
    fi
  done
}
trap collect_diagnostics EXIT
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
adb shell am wait-for-broadcast-idle > "$dir/boot-idle.txt"
adb install -r -t "$apk"
adb install -r -t "$testapk"
adb shell wm size 720x1560
adb shell wm density 320
adb shell am wait-for-broadcast-idle > "$dir/package-display-idle.txt"
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
adb shell am wait-for-broadcast-idle > "$dir/launcher-idle.txt"
# Leave the real app foregrounded; no popup dismissal or screenshot bypass.
sleep 3
adb shell settings put global animator_duration_scale 1
adb shell settings put global window_animation_scale 1
adb shell settings put global transition_animation_scale 1

run_case() {
  local label="$1" target="$2" count="$3"
  timeout 600s adb shell am instrument -w -r -e captureSoftwareHome true -e captureAtlas true -e class "$target" \
    "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$label.txt"
  grep -Eq "^OK \($count tests?\)" "$dir/$label.txt"
  ! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_CODE: 0' "$dir/$label.txt"
}
run_case actual-route me.rerere.rikkahub.ui.software.MemoryUniverseV1253PhenomenaJourneyTest 1
for shot in overview-starburst overview-capture focused-capture; do
  adb pull "/sdcard/Download/InfoSET-native-preview/v1253-phenomena-$shot.png" "$dir/$shot.png"
done
run_case prior-overview me.rerere.rikkahub.ui.software.MemoryUniverseP8JourneyTest#orbitAndEnterFromSkyAndWave 1
run_case policy-and-history me.rerere.rikkahub.ui.software.MemoryUniverseP12ComposeTest 3
run_case low-gpu-renderer me.rerere.rikkahub.ui.software.MemoryUniverseP12VisualTest 1
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
sha256sum "$dir"/overview-starburst.png "$dir"/overview-capture.png "$dir"/focused-capture.png > "$dir/image-sha256.txt"
