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
  timeout 25s adb logcat -d -s ActivityManager WindowManager AndroidRuntime PreflightUsage PreflightViewport ChatHistory ChatReplyJump > "$dir/system-window.txt" || true
  timeout 25s adb shell dumpsys activity exit-info "$app" > "$dir/exit-info.txt" || true
  timeout 25s adb shell dumpsys window windows > "$dir/windows.txt" || true
  timeout 25s adb exec-out screencap -p > "$dir/final-screen.png" || true
  for shot in latest-after-stream reading-before-refresh reading-after-refresh return-to-real-latest settings-visit-1-before-back settings-visit-2-before-back settings-visit-3-before-back settings-visit-1-returned-map settings-visit-2-returned-map settings-visit-3-returned-map settings-reading-before-158 settings-reading-after-158 settings-reading-before-94 settings-reading-after-94 settings-recreated-94 history-retry quote-before-jump quote-after-jump archive-initial-tail quote-failure; do
    if [[ ! -s "$dir/$shot.png" ]] && timeout 25s adb shell test -s "/sdcard/Download/InfoSET-native-preview/v1256-$shot.png"; then
      timeout 25s adb pull "/sdcard/Download/InfoSET-native-preview/v1256-$shot.png" "$dir/$shot.png" || true
    fi
  done
  for shot in cold-local-tail reading-before-deliberate-send outgoing-visible-before-first-delta stream-visible-before-terminal terminal-tail-after-return; do
    if [[ ! -s "$dir/$shot.png" ]] && timeout 25s adb shell test -s "/sdcard/Download/InfoSET-native-preview/v1260-$shot.png"; then
      timeout 25s adb pull "/sdcard/Download/InfoSET-native-preview/v1260-$shot.png" "$dir/$shot.png" || true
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
# This gate runs only on a disposable AOSP emulator. Resizing and package
# broadcasts during fresh boot can ANR Quickstep before InfoSET ever starts
# (artifact 18249036842). Restart the fixture HOME process once, *before*
# instrumentation; do not hide dialogs, click through errors, or retry a test.
qemu=$(adb shell getprop ro.kernel.qemu | tr -d '\r')
if [[ "$qemu" != 1 ]]; then
  qemu=$(adb shell getprop ro.boot.qemu | tr -d '\r')
fi
test "$qemu" = 1
home=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tr -d '\r' | tail -1)
home_pkg=${home%%/*}
test "$home_pkg" = com.android.launcher3
timeout 15s adb shell dumpsys window > "$dir/pre-home-restart-windows.txt"
timeout 15s adb exec-out screencap -p > "$dir/pre-home-restart.png"
adb shell am force-stop "$home_pkg"
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n "$home" | tr -d '\r' | tee "$dir/home-restart.txt"
grep -Fx 'Status: ok' "$dir/home-restart.txt"
wait_clean_focus() {
  local label="$1" package
  shift
  for _ in {1..30}; do
    if timeout 15s adb shell dumpsys window > "$dir/$label-windows.txt" &&
        ! grep -q 'Application Not Responding:' "$dir/$label-windows.txt"; then
      for package in "$@"; do
        if grep 'mCurrentFocus=' "$dir/$label-windows.txt" | grep -Fq "$package/"; then
          return 0
        fi
      done
    fi
    sleep 1
  done
  echo "::error::Emulator fixture did not obtain a clean focused window: $label"
  return 1
}
wait_clean_focus home-ready "$home_pkg"
component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$app" | tr -d '\r' | tail -1)
test -n "$component"
adb shell am start -W -n "$component" | tr -d '\r' | tee "$dir/launcher.txt"
grep -Fx 'Status: ok' "$dir/launcher.txt"
adb shell am wait-for-broadcast-idle > "$dir/launcher-idle.txt"
wait_clean_focus app-ready "$app"
# Leave the real app foregrounded; no popup dismissal or screenshot bypass.
sleep 3
run_test() {
  local label="$1" classes="$2" expected="$3"
  wait_clean_focus "$label-before" "$app" "$home_pkg"
  # All real interactions remain mandatory; a hung instrumentation must fail
  # with diagnostics rather than hold the runner for the whole 85-minute job.
  timeout --signal=TERM --kill-after=20s 420s adb shell am instrument -w -r -e captureSoftwareHome true -e captureAtlas true -e class "$classes" \
    "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$label.txt"
  grep -Eq "^OK \($expected tests?\)" "$dir/$label.txt"
}
suite=me.rerere.rikkahub.ui.software.ChatTimelineJourneyTest
run_test settings-recreate "$suite#returningFromMemorySettingsAndRecreatingKeepsNarrationViewport" 1
run_test long-unified-stream "$suite#longUnifiedTimelineKeepsLatestOrExactReadingKeyAcrossStreamingAndRoomRefresh" 1
run_test deliberate-send-visible "$suite#coldLongHistoryAndDeliberateSendExposeUserAndLiveDeltaBeforeTerminal" 1
run_test resume "$suite#resumeKeepsTheTailOrTheMessageBeingRead,$suite#switchingBetweenNarrationAndMemoryKeepsTheTailAndReadingAnchor" 2
run_test pages-search "$suite#readTwoOlderPagesAndOpenAnArchivedQuote,$suite#archiveSearchOpensOlderUnselectedMessage" 2
for shot in latest-after-stream reading-before-refresh reading-after-refresh return-to-real-latest settings-visit-1-before-back settings-visit-2-before-back settings-visit-3-before-back settings-visit-1-returned-map settings-visit-2-returned-map settings-visit-3-returned-map settings-reading-before-158 settings-reading-after-158 settings-reading-before-94 settings-reading-after-94 settings-recreated-94 history-retry quote-before-jump quote-after-jump archive-initial-tail; do
  adb pull "/sdcard/Download/InfoSET-native-preview/v1256-$shot.png" "$dir/$shot.png"
  python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/$shot.png"
done
for shot in cold-local-tail reading-before-deliberate-send outgoing-visible-before-first-delta stream-visible-before-terminal terminal-tail-after-return; do
  adb pull "/sdcard/Download/InfoSET-native-preview/v1260-$shot.png" "$dir/$shot.png"
  python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/$shot.png"
done
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
sha256sum "$dir"/*.png > "$dir/image-sha256.txt"
