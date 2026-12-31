#!/usr/bin/env bash
# Disposable emulator, synthetic data only. Every product gate must report
# its exact test count; preserve diagnostics even when an individual gate fails.
set -euo pipefail
dir=build/v1253-preflight-export
mkdir -p "$dir"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' | head -1)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' | head -1)
test -s "$apk" && test -s "$testapk"
adb install -r -t "$apk"
adb install -r -t "$testapk"
adb shell wm size 720x1560
adb shell wm density 320
trap 'adb logcat -b crash -d > "$dir/crashes.txt" || true; adb shell dumpsys activity exit-info "$app" > "$dir/exit-info.txt" || true' EXIT
# Same real launcher readiness proof as the existing V85 journey; not a
# retry or an excuse to ignore a native startup crash.
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
adb shell input keyevent KEYCODE_HOME
adb shell am wait-for-broadcast-idle > "$dir/broadcast-idle.txt"
sleep 2
failures=()
run_test () {
  local name="$1" target="$2" expected="$3"
  if ! adb shell am instrument -w -r -e class "$target" "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$name.txt" || ! grep -Eq "^OK \\($expected tests?\\)" "$dir/$name.txt"; then
    echo "::error::Failed $target (expected $expected tests)"
    adb logcat -b crash -d > "$dir/$name-crashes.txt" || true
    adb shell dumpsys activity exit-info "$app" > "$dir/$name-exit-info.txt" || true
    failures+=("$name")
  fi
}
run_test preparation 'me.rerere.rikkahub.data.sync.BackupManagerTest#preparationUsesRealBackupManagerAndNeverMislabelsInventoryAsComplete' 1
run_test performance 'me.rerere.rikkahub.data.sync.BackupManagerTest#fullBackupTwentyThousandSyntheticNodesAndCompressedMediaMeasuresActualPath' 1
adb exec-out run-as "$app" cat cache/v1253-backup-performance.json > "$dir/backup-performance.json" || failures+=("performance-artifact")
python3 -c 'import json,sys; p=json.load(open(sys.argv[1])); assert p["nodes"]==20000 and p["fixtureMediaBytes"]==8*1024*1024 and p["archiveMs"]>0 and p["verifiedSaveMs"]>=0 and p["archiveBytes"]>0' "$dir/backup-performance.json" || failures+=("performance-json")
run_test entry me.rerere.rikkahub.ui.software.MigrationPreparationEntryTest 1
adb exec-out run-as "$app" cat cache/v1253-preflight-entry.png > "$dir/migration-preparation-entry.png" || failures+=("entry-artifact")
python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/migration-preparation-entry.png" || failures+=("entry-png")
run_test typed-draft 'me.rerere.rikkahub.data.sync.BackupManagerTest#oldSideDraftPreservesTypedCellsAndRejectsAnUnknownTable' 1
run_test fence-device me.rerere.rikkahub.data.sync.MigrationWriteFenceDeviceTest 2
run_test mail-device me.rerere.rikkahub.data.sync.MigrationMailSealInspectionTest 9
run_test sealed-preparation 'me.rerere.rikkahub.data.sync.BackupManagerTest#preparationNeverPublishesUnclassifiedOrdinaryMaterialWhenMailExists' 1
run_test unified-draft-receiver me.rerere.rikkahub.data.sync.MigrationLegacyHomeDraftDeviceTest 1
if (( ${#failures[@]} )); then
  printf 'Failed gate: %s\n' "${failures[@]}"
  exit 1
fi
