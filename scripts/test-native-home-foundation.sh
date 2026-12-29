#!/usr/bin/env bash
set -euo pipefail
dir=build/native-home-foundation
mkdir -p "$dir"
app=com.infoset.home
apk=native-home-app/build/outputs/apk/debug/native-home-app-debug.apk
testapk=native-home-app/build/outputs/apk/androidTest/debug/native-home-app-debug-androidTest.apk
test -s "$apk" && test -s "$testapk"
# Verify installed packages: old app/legacy adapter never loaded.
! adb shell pm list packages | grep -Eq '^package:com\.infoset\.app(\.|\r?$)'
adb install -t "$apk"
adb install -t "$testapk"
trap 'adb logcat -b crash -d > "$dir/crashes.txt" || true; adb shell dumpsys activity exit-info "$app" > "$dir/exit-info.txt" || true' EXIT
adb shell wm size 720x1560
adb shell wm density 320
adb shell am instrument -w -r -e class com.infoset.home.FoundationEntryTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/entry.txt"
grep -Fx 'OK (1 test)' "$dir/entry.txt"
adb exec-out run-as "$app" cat cache/native-home-foundation-entry.png > "$dir/native-home-foundation-entry.png"
python3 -c 'import struct,sys;p=open(sys.argv[1],"rb").read();assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/native-home-foundation-entry.png"
