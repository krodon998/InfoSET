#!/usr/bin/env bash
# Isolated CPU/GPU emulator fixture, no real accounts, model calls, release keys or signing job.
set -euo pipefail
dir=build/v1256-chat-viewport
mkdir -p "$dir"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' | head -1)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' | head -1)
test -s "$apk" && test -s "$testapk"
# A newly booted Launcher can still be doing package/display initialization.
# Capture diagnostics even when instrumentation or a screenshot fails.
collect_diagnostics() {
  timeout 25s adb logcat -b crash -d > "$dir/crashes.txt" || true
  timeout 25s adb logcat -d -s ActivityManager WindowManager AndroidRuntime PreflightUsage PreflightViewport > "$dir/system-window.txt" || true
  timeout 25s adb shell dumpsys activity exit-info "$app" > "$dir/exit-info.txt" || true
  timeout 25s adb shell dumpsys window windows > "$dir/windows.txt" || true
  timeout 25s adb exec-out screencap -p > "$dir/final-screen.png" || true
  for shot in latest-after-stream reading-before-refresh reading-after-refresh return-to-real-latest; do
    if [[ ! -s "$dir/$shot.png" ]] && timeout 25s adb shell test -s "/sdcard/Download/InfoSET-native-preview/v1256-$shot.png"; then
      timeout 25s adb pull "/sdcard/Download/InfoSET-native-preview/v1256-$shot.png" "$dir/$shot.png" || true
    fi
  done
}
trap collect_diagnostics EXIT
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
adb shell am wait-for-broadcast-idle > "$dir/boot-idle.txt"
adb install -r -t "$apk"
adb install -r -t "$testapk"
adb shell wm size 720x1560
adb shell wm density 320
adb shell am wait-for-broadcast-idle > "$dir/package-display-idle.txt"
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
adb shell am wait-for-broadcast-idle > "$dir/launcher-idle.txt"
# Leave the real app foregrounded; no popup dismissal or screenshot bypass.
sleep 3
run_test() {
  local label="$1" classes="$2" expected="$3"
  # All real interactions remain mandatory; a hung instrumentation must fail
  # with diagnostics rather than hold the runner for the whole 85-minute job.
  timeout --signal=TERM --kill-after=20s 420s adb shell am instrument -w -r -e captureSoftwareHome true -e captureAtlas true -e class "$classes" \
    "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$label.txt"
  grep -Eq "^OK \($expected tests?\)" "$dir/$label.txt"
}
suite=me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest
run_test settings-recreate "$suite#returningFromMemorySettingsAndRecreatingKeepsNarrationViewport" 1
run_test long-unified-stream "$suite#longUnifiedTimelineKeepsLatestOrExactReadingKeyAcrossStreamingAndRoomRefresh" 1
run_test resume "$suite#resumeKeepsTheTailOrTheMessageBeingRead,$suite#switchingBetweenNarrationAndMemoryKeepsTheTailAndReadingAnchor" 2
run_test pages-search "$suite#readTwoOlderPagesAndOpenAnArchivedQuote,$suite#archiveSearchOpensOlderUnselectedMessage" 2
for shot in latest-after-stream reading-before-refresh reading-after-refresh return-to-real-latest; do
  adb pull "/sdcard/Download/InfoSET-native-preview/v1256-$shot.png" "$dir/$shot.png"
  python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/$shot.png"
done
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
sha256sum "$dir"/*.png > "$dir/image-sha256.txt"
