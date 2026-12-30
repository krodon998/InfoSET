#!/usr/bin/env bash
set -euo pipefail
dir=build/v1253-drift-factory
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
  if ! adb shell am instrument -w -r -e class "$target" "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$name.txt" || ! grep -Eq "^OK \($expected tests?\)" "$dir/$name.txt"; then
    failures+=("$name")
    echo "::error::Instrumentation failed: $name (expected $expected passing tests)"
    adb logcat -b crash -d | tee "$dir/$name-crash.txt" || true
    adb shell dumpsys activity exit-info "$app" | tee "$dir/$name-exit-info.txt" || true
  fi
}
run_test drift me.rerere.rikkahub.data.repository.V1252DriftOriginalDisclosureTest 4
run_test atom-factory me.rerere.rikkahub.data.repository.AtomInterpretationReviewRoomTest 1
for name in drift-refused drift-partial drift-truncated drift-empty drift-length-recovery drift-compact-complete drift-uncapped-80; do
  adb exec-out run-as "$app" cat "cache/v1253-drift-factory/$name.png" > "$dir/$name.png" || failures+=("$name-screenshot")
  python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/$name.png" || failures+=("$name-screenshot-invalid")
done
adb exec-out run-as "$app" cat cache/v1253-drift-factory/factory-selected.png > "$dir/factory-selected.png" || failures+=("screenshot")
python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/factory-selected.png" || failures+=("screenshot-invalid")
if (( ${#failures[@]} )); then printf "Failed gate: %s\n" "${failures[@]}"; exit 1; fi
