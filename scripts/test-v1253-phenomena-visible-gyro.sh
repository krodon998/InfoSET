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
  adb shell dumpsys activity exit-info com.android.launcher3 > "$dir/launcher-exit-info.txt" || true
  adb logcat -b events -d -s am_anr > "$dir/anr-events.txt" || true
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
# Quickstep once ANRed before our app was even installed. Quiesce the fresh
# emulator before resizing/installing, and retain the original boot diagnostics.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
timeout 90s adb shell am wait-for-broadcast-idle > "$dir/boot-idle.txt"
sleep 10
adb install -r -t "$apk"
adb install -r -t "$testapk"
adb shell wm size 720x1560
adb shell wm density 320
timeout 90s adb shell am wait-for-broadcast-idle > "$dir/package-display-idle.txt"

# Infrastructure-only preflight, before any app startup or test assertion.
# The existing set-journey script uses the same stock launcher isolation.
# Never suppress dialogs, stop InfoSET, or retry a failed product assertion.
home=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1)
test "${home%%/*}" = com.android.launcher3
timeout 20s adb shell dumpsys window windows > "$dir/preflight-launcher-before.txt"
timeout 20s adb logcat -b events -d -s am_anr > "$dir/preflight-anr-events.txt"
if grep -Eq 'Application Not Responding: com\.android\.launcher3' "$dir/preflight-launcher-before.txt"; then
  # Only stop the stock emulator launcher when its own ANR is evidenced;
  # preserve the before-state and boot log instead of hiding the issue.
  grep -Eq 'am_anr.*com\.android\.launcher3' "$dir/preflight-anr-events.txt"
  timeout 20s adb shell am force-stop com.android.launcher3
fi
timeout 40s adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n "$home" | tr -d '\r' | tee "$dir/preflight-launcher-start.txt"
grep -Fx 'Status: ok' "$dir/preflight-launcher-start.txt"
timeout 90s adb shell am wait-for-broadcast-idle > "$dir/preflight-launcher-idle.txt"
sleep 8
timeout 20s adb shell dumpsys window > "$dir/preflight-launcher-after.txt"
grep -E 'mCurrentFocus=.*com\.android\.launcher3/' "$dir/preflight-launcher-after.txt"
if grep -Eiq 'Window #[0-9]+.*(Application Not Responding|Quickstep isn.t responding)|mCurrentFocus=.*(Application Not Responding|Quickstep isn.t responding)' "$dir/preflight-launcher-after.txt"; then
  echo "ANR window remains before instrumentation; failing preflight" >&2
  exit 1
fi

component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
adb shell am wait-for-broadcast-idle > "$dir/launcher-idle.txt"
# Leave the real app foregrounded; no popup dismissal or screenshot bypass.
sleep 3
timeout 20s adb shell dumpsys window > "$dir/preflight-app-focus.txt"
grep -F "mCurrentFocus=" "$dir/preflight-app-focus.txt" | grep -F "$app/"
if grep -Eiq 'Window #[0-9]+.*(Application Not Responding|Quickstep isn.t responding)|mCurrentFocus=.*(Application Not Responding|Quickstep isn.t responding)' "$dir/preflight-app-focus.txt"; then
  echo "ANR window remains before instrumentation; failing preflight" >&2
  exit 1
fi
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
