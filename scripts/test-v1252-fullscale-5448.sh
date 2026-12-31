#!/usr/bin/env bash
# Fresh emulator owned by this workflow. No release artifacts or external model.
set -euo pipefail
out=build/fullscale-5448; mkdir -p "$out"
app=com.infoset.app.debug
trap 'adb logcat -b crash -d > "$out/crashes.txt" || true; adb shell dumpsys activity exit-info "$app" > "$out/exit-info.txt" || true; adb logcat -d -t 7500 > "$out/full-logcat-tail.txt" || true' EXIT
apk=$(find app/build/outputs/apk/github/debug -type f -iname '*x86_64*.apk' -print -quit)
tests=$(find app/build/outputs/apk/androidTest/github/debug -type f -iname '*.apk' -print -quit)
test -s "$apk" && test -s "$tests"
adb install -r -t "$apk"
adb install -r -t "$tests"
# Turn off WAN transport AFTER install and boot. adb and 127.0.0.1 remain local.
adb shell svc wifi disable
adb shell svc data disable
adb shell settings get global airplane_mode_on > "$out/emulator-airplane-state.txt"
# First actual launcher startup on an empty emulator is part of the gate. WAN
# is already disabled and fixture data is not yet seeded. Fail if it cannot
# start or exits; save OS diagnostics even before instrumentation begins.
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$out/launcher.txt"
grep -Fx 'Status: ok' "$out/launcher.txt"
timeout 90s adb shell am wait-for-broadcast-idle > "$out/broadcast-idle.txt"
adb shell pidof "$app" | tee "$out/launcher-pid.txt"
test -s "$out/launcher-pid.txt"
adb shell dumpsys activity exit-info "$app" > "$out/launcher-exit-info.txt"
adb shell input keyevent KEYCODE_HOME
adb shell am instrument -w -r -e class me.rerere.rikkahub.data.repository.V1252FullScale5448JourneyTest "$app.test/androidx.test.runner.AndroidJUnitRunner" > "$out/instrumentation.txt" 2>&1 &
testpid=$!
sample() {
  if adb exec-out run-as "$app" cat cache/v1252-fullscale-5448.json > "$out/current.tmp" 2>/dev/null && python3 -m json.tool "$out/current.tmp" >/dev/null 2>&1; then
    cp "$out/current.tmp" "$out/checkpoint.json"
    python3 - "$out/checkpoint.json" <<'PY'
import json,sys
p=json.load(open(sys.argv[1])); keys=['status','elapsedMillis','seededMemberships','individuallyAuthorized','totalPosts','disjointPeak','overlapObserved','workers']
print({k:p.get(k) for k in keys},flush=True)
PY
  fi
}
while kill -0 "$testpid" 2>/dev/null; do
  sample || true
  # Avoid an extra 30 seconds on normal completion.
  for sec in $(seq 1 15); do kill -0 "$testpid" 2>/dev/null || break; sleep 2; done
done
rc=0; wait "$testpid" || rc=$?
sample
adb logcat -d -s V1252FullScale:I AndroidRuntime:E WM-WorkerWrapper:E '*:S' > "$out/test-logcat.txt"
cat "$out/instrumentation.txt"
test "$rc" = 0
grep -Eq '^OK \(1 test\)' "$out/instrumentation.txt"
python3 - "$out/checkpoint.json" <<'PY'
import json,sys
p=json.load(open(sys.argv[1])); assert p['status']=='completed', p
assert [r['before'] for r in p['galaxies']]==[1286,684,1009,1381,478,505,105]
assert p['sourceRefsPreserved']==p['uniqueBefore']==5424
assert p['budgetStopPosts']==2 and p['resumeAdvancedWithoutFirstPageReplay']
assert p['disjointPeak']>=2 and not p['overlapObserved']
assert p['unchangedDecisionNewPosts']==0 and p['actualPostsByKind']['decision']>0
print(json.dumps(p,ensure_ascii=False,indent=2))
PY
