#!/usr/bin/env bash
# Isolated CPU/GPU emulator fixture, no real accounts, model calls, release keys or signing job.
set -euo pipefail
dir=build/v1252-gestures
mkdir -p "$dir"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' | head -1)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' | head -1)
test -s "$apk" && test -s "$testapk"
adb install -r -t "$apk"
adb install -r -t "$testapk"
adb shell wm size 720x1560
adb shell wm density 320
adb shell am instrument -w -r -e captureSoftwareHome true -e captureAtlas true -e class \
   me.rerere.rikkahub.ui.software.DotPreviewMemoryJourneyTest#v1252OrbitAndArchive \
   "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/journey.txt"
grep -Eq '^OK \(1 test\)' "$dir/journey.txt"
for shot in record-edge entering-archive archive returning-sky return-sky; do
  adb pull "/sdcard/Download/InfoSET-native-preview/dot-memory-v1252-$shot.png" "$dir/$shot.png"
done
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
