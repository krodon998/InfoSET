#!/usr/bin/env bash
# Same signed-off emulator startup and original strict phenomenon/sky tests.
set -euo pipefail
bash scripts/test-v1253-phenomena-visible-gyro.sh

dir=build/v1254-galaxy-identity
mkdir -p "$dir"
app=com.infoset.app.debug
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
shots=(overview 1-disc 1-lyrics 2-disc 2-lyrics 3-disc 3-lyrics 4-disc 4-lyrics 5-disc 5-lyrics 6-disc 6-lyrics 7-disc 7-lyrics queue switched-disc returned-overview)
collect() {
  adb logcat -b crash -d > "$dir/crashes.txt" || true
  adb logcat -b events -d -s am_anr > "$dir/anr-events.txt" || true
  adb shell dumpsys window windows > "$dir/windows.txt" || true
  adb exec-out screencap -p > "$dir/final-screen.png" || true
  for shot in "${shots[@]}"; do
    if [[ ! -s "$dir/$shot.png" ]] && adb shell test -s "/sdcard/Download/InfoSET-native-preview/v1254-identity-$shot.png"; then
      adb pull "/sdcard/Download/InfoSET-native-preview/v1254-identity-$shot.png" "$dir/$shot.png" || true
    fi
  done
}
trap collect EXIT
run_case() {
  local label="$1" target="$2" count="$3"
  timeout 850s adb shell am instrument -w -r -e captureSoftwareHome true -e captureAtlas true -e class "$target" \
    "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$label.txt"
  grep -Eq "^OK \($count tests?\)" "$dir/$label.txt"
  ! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|INSTRUMENTATION_CODE: 0' "$dir/$label.txt"
}
run_case all-identity me.rerere.rikkahub.ui.software.MemoryUniverseV1254GalaxyIdentityJourneyTest 1
for shot in "${shots[@]}"; do
  adb pull "/sdcard/Download/InfoSET-native-preview/v1254-identity-$shot.png" "$dir/$shot.png"
  test -s "$dir/$shot.png"
done
sha256sum $(printf "$dir/%s.png " "${shots[@]}") > "$dir/image-sha256.txt"
