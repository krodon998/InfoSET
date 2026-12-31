#!/usr/bin/env bash
# Isolated CPU/GPU emulator fixture, no real accounts, model calls, release keys or signing job.
set -euo pipefail
dir=build/v1252-checkpoint
mkdir -p "$dir"
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' | head -1)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' | head -1)
test -s "$apk" && test -s "$testapk"
collect_diagnostics() {
  adb logcat -b crash -d > "$dir/crashes.txt" || true
  adb shell dumpsys activity exit-info "$app" > "$dir/exit-info.txt" || true
  for mode in manual quiet; do
    for frame in before flight landed; do
      shot="v1256-$mode-$frame.png"
      if adb shell test -s "/sdcard/Download/InfoSET-native-preview/$shot"; then
        adb pull "/sdcard/Download/InfoSET-native-preview/$shot" "$dir/$shot" || true
      fi
    done
  done
}
trap collect_diagnostics EXIT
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
sleep 3
adb shell am instrument -w -r -e captureSoftwareHome true -e captureAtlas true -e class \
   me.rerere.rikkahub.ui.components.ai.CompressionTimelineTest \
   "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/journey.txt"
grep -Eq '^OK \(3 tests\)' "$dir/journey.txt"
for shot in flight landed; do
  adb pull "/sdcard/Download/InfoSET-native-preview/dot-checkpoint-v1252-$shot.png" "$dir/$shot.png"
done
# Actual entry point with durable local HTTP, not the component-only fixture.
run_actual() {
  local mode="$1" method="$2" movie="/sdcard/v1256-$1.mp4"
  adb shell screenrecord --bit-rate 3000000 --time-limit 120 "$movie" > "$dir/$mode-screenrecord.txt" 2>&1 &
  local recorder=$!
  set +e
  adb shell am instrument -w -r -e captureSoftwareHome true -e captureAtlas true     -e class "me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest#$method"     "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$mode-journey.txt"
  local result=${PIPESTATUS[0]}
  adb shell pkill -INT screenrecord > /dev/null 2>&1
  wait "$recorder"
  adb pull "$movie" "$dir/$mode-device.mp4" >> "$dir/$mode-screenrecord.txt" 2>&1
  set -e
  test "$result" -eq 0
  grep -Eq '^OK \(1 test\)' "$dir/$mode-journey.txt"
  for frame in before flight landed; do
    local shot="v1256-$mode-$frame.png"
    adb pull "/sdcard/Download/InfoSET-native-preview/$shot" "$dir/$shot"
    python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/$shot"
  done
  if test -s "$dir/$mode-device.mp4"; then
    ffprobe -v error -show_entries stream=codec_name,width,height,avg_frame_rate:format=duration       -of json "$dir/$mode-device.mp4" > "$dir/$mode-video-probe.json" || true
  fi
}
run_actual manual actualManualCompressionFallsIntoTheCommittedOneLineRecord
run_actual quiet actualQuietCompressionReservesEarlierRowWhileLaterChatContinues
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
sha256sum "$dir"/*.png > "$dir/image-sha256.txt"
