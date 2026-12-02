#!/usr/bin/env bash
set -euo pipefail
exec > >(tee receipt.txt) 2>&1
pkg=com.infoset.app
abis=$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')
echo "Android $(adb shell getprop ro.build.version.release | tr -d '\r'), supported ABIs $abis"
case ",$abis," in
    *,arm64-v8a,*) candidate=arm ;;
    *) echo "This AVD must support the arm64-v8a artifact"; exit 1 ;;
esac
echo "upgrade artifact: $candidate"
sha256sum base/*.apk "$candidate/"*.apk
adb install base/*.apk
adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
identity() {
    adb shell dumpsys package "$pkg" | tr -d '\r' | sed -n '/^[[:space:]]*firstInstallTime=/p; s/^[[:space:]]*android\.permission\.POST_NOTIFICATIONS: granted=true\([, ].*\)\?$/android.permission.POST_NOTIFICATIONS: granted=true/p'
    adb shell cmd package list packages -U "$pkg" | tr -d '\r'
}
identity > before.txt
grep -F 'firstInstallTime=' before.txt
grep -F 'POST_NOTIFICATIONS: granted=true' before.txt
grep -F 'uid:' before.txt
adb install -r "$candidate/"*.apk
identity > after.txt
diff -u before.txt after.txt
adb shell dumpsys package "$pkg" | tr -d '\r' > upgraded-package.txt
grep -E 'versionCode=|versionName=|primaryCpuAbi=' upgraded-package.txt
grep -F "versionName=0.1.0-preview.$EXPECTED_RUN_NUMBER" upgraded-package.txt
grep -F 'versionCode=898109755' upgraded-package.txt
if [[ "$candidate" == arm ]]; then grep -F 'primaryCpuAbi=arm64-v8a' upgraded-package.txt; fi
adb shell am start -W -n "$pkg/me.rerere.rikkahub.RouteActivity" -a android.intent.action.MAIN -c android.intent.category.LAUNCHER | tee activity.txt
grep -F 'Status: ok' activity.txt
sleep 8
if ! adb shell pidof "$pkg"; then
    adb logcat -b crash -d -t 120
    exit 1
fi
echo "Upgrade preserved firstInstallTime, UID and the notification grant."
