#!/usr/bin/env bash
set -euo pipefail
build_tools=${1:?Android build-tools directory required}
shopt -s nullglob
apks=(app/build/outputs/apk/github/preview/*arm64-v8a*.apk)
[[ ${#apks[@]} == 1 ]]
apk=${apks[0]}
badge=$("$build_tools/aapt" dump badging "$apk")
grep -F "package: name='com.infoset.app' versionCode='$INFOSET_VERSION_CODE' versionName='$INFOSET_VERSION_NAME'" <<< "$badge"
grep -Fx "native-code: 'arm64-v8a'" <<< "$badge"
for name in maps.json index.html opening-loader.js opening.js scene3d.min.js; do
    unzip -p "$apk" "assets/converter/$name" | cmp - "app/src/main/assets/converter/$name"
done
sha256sum "$apk"
