#!/usr/bin/env bash
# One disposable emulator attempt. Never retry a failed launch or test assertion.
set -euo pipefail
out=build/migration-fence
mkdir -p "$out"
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
app=com.infoset.app.debug
test -z "$(adb shell pm list packages "$app" | tr -d '\r')"
apk="$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)"
testapk="$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)"
test -s "$apk" && test -s "$testapk"
# Retain diagnostics even when the launcher or instrumentation dies before JUnit starts.
adb logcat -v threadtime > "$out/live-logcat.txt" 2>&1 &
log_pid=$!
finish() {
  local status=$?
  trap - EXIT
  adb logcat -b crash -d -v threadtime > "$out/crashes.txt" 2>&1 || true
  adb logcat -d -t 5000 -v threadtime > "$out/logcat-tail.txt" 2>&1 || true
  adb shell dumpsys activity exit-info "$app" > "$out/exit-info.txt" 2>&1 || true
  adb shell dumpsys activity activities > "$out/activity-state.txt" 2>&1 || true
  adb shell dumpsys activity processes > "$out/process-state.txt" 2>&1 || true
  adb shell dumpsys package "$app" > "$out/package-state.txt" 2>&1 || true
  kill "$log_pid" 2>/dev/null || true
  wait "$log_pid" 2>/dev/null || true
  printf '%s\n' "$status" > "$out/script-exit.txt"
  if [ "$status" -ne 0 ]; then
    echo "::group::Emulator crash and exit evidence"
    cat "$out/crashes.txt"
    head -150 "$out/exit-info.txt"
    echo "::endgroup::"
  fi
  exit "$status"
}
trap finish EXIT
adb install -t "$apk" | tee "$out/install-app.txt"
adb install -t "$testapk" | tee "$out/install-test.txt"
# Match the proven V85 real-launch sequence: allow PackageManager/application providers to
# finish startup before instrumentation replaces the process. This is not a retry.
adb shell wm size 720x1560
adb shell wm density 320
component="$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)"
test "$component" != "" && test "$component" != "No activity found"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$out/launcher.txt"
grep -Fx 'Status: ok' "$out/launcher.txt"
adb shell input keyevent KEYCODE_HOME
timeout 90s adb shell am wait-for-broadcast-idle > "$out/broadcast-idle.txt"
sleep 2
adb shell pidof "$app" > "$out/pre-instrument-pid.txt" || true
adb shell dumpsys activity activities > "$out/pre-instrument-activity.txt"
adb shell am instrument -w -r -e class me.rerere.rikkahub.data.sync.MigrationWriteFenceDeviceTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrument.txt"
grep -Eq '^OK \(2 tests\)' "$out/instrument.txt"
