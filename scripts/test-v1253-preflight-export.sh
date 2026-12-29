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
adb shell am instrument -w -r -e class me.rerere.rikkahub.ui.software.MigrationPreparationEntryTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/entry.txt"
grep -Eq '^OK \(1 test\)' "$dir/entry.txt"
adb exec-out run-as "$app" cat cache/v1253-preflight-entry.png > "$dir/migration-preparation-entry.png"
python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/migration-preparation-entry.png"
adb shell am instrument -w -r -e class 'me.rerere.rikkahub.data.sync.BackupManagerTest#oldSideDraftPreservesTypedCellsAndRejectsAnUnknownTable' "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/typed-draft.txt"
grep -Eq '^OK \(1 test\)' "$dir/typed-draft.txt"
adb shell am instrument -w -r -e class me.rerere.rikkahub.data.sync.MigrationWriteFenceDeviceTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/fence-device.txt"
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$dir/fence-device.txt"
adb shell am instrument -w -r -e class me.rerere.rikkahub.data.sync.MigrationMailSealInspectionTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/mail-device.txt"
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$dir/mail-device.txt"
adb shell am instrument -w -r -e class 'me.rerere.rikkahub.data.sync.BackupManagerTest#preparationNeverPublishesUnclassifiedOrdinaryMaterialWhenMailExists' "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/sealed-preparation.txt"
grep -Eq '^OK \(1 test\)' "$dir/sealed-preparation.txt"
