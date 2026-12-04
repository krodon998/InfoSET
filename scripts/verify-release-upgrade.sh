#!/usr/bin/env bash
# Run against a disposable Android emulator booted by the release workflow.
set -Eeuo pipefail
trap 'echo "Upgrade verification failed at line $LINENO" >&2' ERR
: "${UPGRADE_FROM:?}" "${INFOSET_VERSION_CODE:?}" "${INFOSET_VERSION_NAME:?}"
build_tools="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)"
old_dir="$RUNNER_TEMP/infoset-upgrade-base"
new_dir=app/build/outputs/apk/github/release
package=com.infoset.app

cert() {
    "$build_tools/apksigner" verify --print-certs "$1" | sed -nE 's/^(Signer #[0-9]+|V[0-9.]+ Signer:) certificate SHA-256 digest: ([[:xdigit:]]{64})$/\2/p' | sort -u
}
verify_pair() {
    local abi=$1 old new old_badge new_badge old_code old_cert
    old="$old_dir/app-github-$abi-release.apk"
    new="$new_dir/app-github-$abi-release.apk"
    old_cert=$(cert "$old")
    [[ "$old_cert" =~ ^[[:xdigit:]]{64}$ && "$old_cert" == "$(cert "$new")" ]]
    old_badge=$("$build_tools/aapt" dump badging "$old")
    new_badge=$("$build_tools/aapt" dump badging "$new")
    grep -Fx "native-code: '$abi'" <<< "$old_badge"
    grep -Fx "native-code: '$abi'" <<< "$new_badge"
    grep -F "package: name='$package' " <<< "$old_badge"
    grep -F " versionName='${UPGRADE_FROM#v}'" <<< "$old_badge"
    old_code=$(sed -n "s/^package: name='$package' versionCode='\([0-9]*\)' .*/\1/p" <<< "$old_badge")
    [[ "$old_code" =~ ^[0-9]+$ && "$INFOSET_VERSION_CODE" -gt "$old_code" ]]
    grep -F "package: name='$package' versionCode='$INFOSET_VERSION_CODE' versionName='$INFOSET_VERSION_NAME'" <<< "$new_badge"
    echo "$abi signing SHA-256 $old_cert, versionCode $old_code -> $INFOSET_VERSION_CODE"
    sha256sum "$new"
}

verify_pair arm64-v8a
abis=$(adb shell getprop ro.product.cpu.abilist | tr -d '\r')
if [[ ",$abis," == *,arm64-v8a,* ]]; then
    abi=arm64-v8a
else
    abi=x86_64
    verify_pair "$abi"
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
adb install --abi "$abi" "$old_dir/app-github-$abi-release.apk"
launch_app
old_install=$(install_identity)
[[ -n "$old_install" ]]
adb install -r --abi "$abi" "$new_dir/app-github-$abi-release.apk"
[[ "$(install_identity)" == "$old_install" ]]
installed=$(adb shell dumpsys package "$package" | tr -d '\r')
grep -F "versionCode=$INFOSET_VERSION_CODE " <<< "$installed"
grep -Fx "versionName=$INFOSET_VERSION_NAME" <<< "$(sed 's/^[[:space:]]*//' <<< "$installed")"
launch_app
echo "In-place upgrade passed on $abi, Android $(adb shell getprop ro.build.version.release), first install $old_install"
