#!/usr/bin/env bash
set -euo pipefail
out=build/migration-fence
mkdir -p "$out"
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
app=com.infoset.app.debug
test -z "$(adb shell pm list packages "$app" | tr -d '\r')"
adb install -t "$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)"
adb install -t "$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)"
adb shell am instrument -w -r -e class me.rerere.rikkahub.data.sync.MigrationWriteFenceDeviceTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrument.txt"
grep -Eq '^OK \(2 tests\)' "$out/instrument.txt"
