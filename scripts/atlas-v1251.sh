#!/usr/bin/env bash
# Real Android synthetic data and framework notification. No model network or account.
set -euo pipefail
bash scripts/test-v85-scoped-review.sh
dir=build/v1251-icon
mkdir -p "$dir"
app=com.infoset.app.debug
adb shell am instrument -w -r -e captureSoftwareHome true -e class me.rerere.rikkahub.ui.components.ui.GeneratingNotificationShadeTest "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/notification-test.txt"
grep -Eq '^OK \(1 test\)' "$dir/notification-test.txt"
adb pull /sdcard/Download/InfoSET-native-preview/v84-generating-notification-shade.png "$dir/V84-generating-notification-shade.png"
python3 -c 'import struct,sys; p=open(sys.argv[1],"rb").read(); assert p[:8]==bytes.fromhex("89504e470d0a1a0a") and min(struct.unpack(">II",p[16:24]))>=32 and len(p)>500' "$dir/V84-generating-notification-shade.png"
printf '%s\n' "${GITHUB_SHA:?}" > "$dir/source-head.txt"
sha256sum "$dir"/*.png build/v85-review/*.png > "$dir/image-sha256.txt"
