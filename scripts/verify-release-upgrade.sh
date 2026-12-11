#!/usr/bin/env bash
# Run against a disposable Android emulator booted by the release workflow.
set -Eeuo pipefail
trap 'echo "Upgrade verification failed at line $LINENO" >&2' ERR
: "${UPGRADE_FROM:?}" "${INFOSET_VERSION_CODE:?}" "${INFOSET_VERSION_NAME:?}" "${OLD_ARM64_APK:?}" "${OLD_EMULATOR_APK:?}"
build_tools="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)"
new_dir=app/build/outputs/apk/github/release
package=com.infoset.app

cert() {
    "$build_tools/apksigner" verify --print-certs "$1" | sed -nE 's/^(Signer #[0-9]+|V[0-9.]+ Signer:) certificate SHA-256 digest: ([[:xdigit:]]{64})$/\2/p' | sort -u
}
verify_pair() {
    local abi=$1 old=$2 new=$3 old_badge new_badge old_code old_cert
    old_cert=$(cert "$old")
    [[ "$old_cert" =~ ^[[:xdigit:]]{64}$ && "$old_cert" == "$(cert "$new")" ]]
    old_badge=$("$build_tools/aapt" dump badging "$old")
    new_badge=$("$build_tools/aapt" dump badging "$new")
    grep -F "'$abi'" <<< "$(sed -n '/^native-code:/p' <<< "$old_badge")"
    grep -F "'$abi'" <<< "$(sed -n '/^native-code:/p' <<< "$new_badge")"
    grep -F "package: name='$package' " <<< "$old_badge"
    grep -F " versionName='${UPGRADE_FROM#v}'" <<< "$old_badge"
    old_code=$(sed -n "s/^package: name='$package' versionCode='\([0-9]*\)' .*/\1/p" <<< "$old_badge")
    [[ "$old_code" =~ ^[0-9]+$ && "$INFOSET_VERSION_CODE" -gt "$old_code" ]]
    grep -F "package: name='$package' versionCode='$INFOSET_VERSION_CODE' versionName='$INFOSET_VERSION_NAME'" <<< "$new_badge"
    echo "$abi signing SHA-256 $old_cert, versionCode $old_code -> $INFOSET_VERSION_CODE"
    sha256sum "$new"
}

new_arm64="$new_dir/app-github-arm64-v8a-release.apk"
new_x86="$new_dir/app-github-x86_64-release.apk"
verify_pair arm64-v8a "$OLD_ARM64_APK" "$new_arm64"

abis=$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')
if [[ ",$abis," == *,arm64-v8a,* ]]; then
    abi=arm64-v8a
    old_apk="$OLD_ARM64_APK"
    new_apk="$new_arm64"
else
    abi=x86_64
    old_apk="$OLD_EMULATOR_APK"
    new_apk="$new_x86"
    verify_pair "$abi" "$old_apk" "$new_apk"
fi

launch_app() {
    local component
    component=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER "$package" | tr -d '\r' | tail -1)
    [[ "$component" == "$package/"* ]]
    adb shell am start -W -n "$component" | tr -d '\r' | grep -Fx 'Status: ok'
}
install_identity() {
    adb shell dumpsys package "$package" | tr -d '\r' | sed -n 's/^[[:space:]]*firstInstallTime=//p' | head -1
}
adb install --abi "$abi" "$old_apk"
launch_app
old_install=$(install_identity)
[[ -n "$old_install" ]]
adb install -r --abi "$abi" "$new_apk"
[[ "$(install_identity)" == "$old_install" ]]
installed=$(adb shell dumpsys package "$package" | tr -d '\r')
grep -F "versionCode=$INFOSET_VERSION_CODE " <<< "$installed"
grep -Fx "versionName=$INFOSET_VERSION_NAME" <<< "$(sed 's/^[[:space:]]*//' <<< "$installed")"
launch_app
echo "In-place upgrade passed on $abi, Android $(adb shell getprop ro.build.version.release), first install $old_install"
echo "Emulator baseline kind: ${UPGRADE_EMULATOR_BASELINE_KIND:-unknown}"
