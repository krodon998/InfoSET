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
collect_diagnostics() {
  adb logcat -b crash -d > "$dir/crashes.txt" || true
  adb logcat -d -s NativeHomeProof ActivityManager WindowManager AndroidRuntime > "$dir/system-window.txt" || true
  adb shell dumpsys activity exit-info "$app" > "$dir/exit-info.txt" || true
  adb shell dumpsys activity exit-info com.android.launcher3 > "$dir/launcher-exit-info.txt" || true
  adb logcat -b events -d -s am_anr > "$dir/anr-events.txt" || true
  adb shell dumpsys window windows > "$dir/windows.txt" || true
  adb exec-out screencap -p > "$dir/final-screen.png" || true
  adb exec-out run-as "$app" cat cache/native-home-foundation-timeout.png > "$dir/timeout-screen.png" 2>/dev/null || rm -f "$dir/timeout-screen.png"
}
trap collect_diagnostics EXIT
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
timeout 90s adb shell am wait-for-broadcast-idle > "$dir/boot-idle.txt"
sleep 10
adb install -t "$apk"
adb install -t "$testapk"
adb shell wm size 720x1560
adb shell wm density 320
timeout 90s adb shell am wait-for-broadcast-idle > "$dir/package-display-idle.txt"

# Quiesce the stock emulator launcher before starting the actual app.
# Recover it only when its own ANR is evidenced; never suppress an app failure.
home=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1)
test "${home%%/*}" = com.android.launcher3
timeout 20s adb shell dumpsys window windows > "$dir/preflight-launcher-before.txt"
timeout 20s adb logcat -b events -d -s am_anr > "$dir/preflight-anr-events.txt"
if grep -Eq 'Application Not Responding: com\.android\.launcher3' "$dir/preflight-launcher-before.txt"; then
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
  echo "ANR window remains before instrumentation" >&2
  exit 1
fi
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
timeout 40s adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
timeout 90s adb shell am wait-for-broadcast-idle > "$dir/launcher-idle.txt"
sleep 3
timeout 20s adb shell dumpsys window > "$dir/preflight-app-focus.txt"
grep -F "mCurrentFocus=" "$dir/preflight-app-focus.txt" | grep -F "$app/"
if grep -Eiq 'Window #[0-9]+.*(Application Not Responding|Quickstep isn.t responding)|mCurrentFocus=.*(Application Not Responding|Quickstep isn.t responding)' "$dir/preflight-app-focus.txt"; then
  echo "ANR window remains before instrumentation" >&2
  exit 1
fi
adb shell am instrument -w -r -e class com.infoset.home.FoundationEntryTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/entry.txt"
grep -Fx 'OK (1 test)' "$dir/entry.txt"
adb exec-out run-as "$app" cat cache/native-home-foundation-entry.png > "$dir/native-home-foundation-entry.png"
python3 -c 'import struct,sys;p=open(sys.argv[1],"rb").read();assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/native-home-foundation-entry.png"
