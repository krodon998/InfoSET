#!/usr/bin/env bash
set -euo pipefail
exec > >(tee receipt.txt) 2>&1
pkg=com.infoset.app
abis=$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')
echo "Android $(adb shell getprop ro.build.version.release | tr -d '\r'), supported ABIs $abis"
case ",$abis," in
    *,arm64-v8a,*) candidate=arm ;;
    *) candidate=universal ;;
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
grep -F 'versionName=0.1.0-preview.355' upgraded-package.txt
grep -F 'versionCode=898108566' upgraded-package.txt
if [[ "$candidate" == arm ]]; then grep -F 'primaryCpuAbi=arm64-v8a' upgraded-package.txt; fi
adb shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p "$pkg" | tee activity.txt
grep -F 'Status: ok' activity.txt
sleep 4
adb shell pidof "$pkg"
echo "Upgrade preserved firstInstallTime, UID and the notification grant."
