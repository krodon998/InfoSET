#!/usr/bin/env bash
set -euo pipefail
dir=build/v1253-preflight-export
mkdir -p "$dir"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' | head -1)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' | head -1)
test -s "$apk" && test -s "$testapk"
adb install -r -t "$apk"
adb install -r -t "$testapk"
trap 'adb logcat -b crash -d > "$dir/crashes.txt" || true' EXIT
adb shell am instrument -w -r -e class 'me.rerere.rikkahub.data.sync.BackupManagerTest#preparationUsesRealBackupManagerAndNeverMislabelsInventoryAsComplete' "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/preparation.txt"
grep -Eq '^OK \(1 test\)' "$dir/preparation.txt"
adb shell am instrument -w -r -e class 'me.rerere.rikkahub.data.sync.BackupManagerTest#fullBackupTwentyThousandSyntheticNodesAndCompressedMediaMeasuresActualPath' "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/performance.txt"
grep -Eq '^OK \(1 test\)' "$dir/performance.txt"
