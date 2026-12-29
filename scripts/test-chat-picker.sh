#!/usr/bin/env bash
set -euo pipefail
dir=build/chat-picker
mkdir -p "$dir"
adb install -r -t "$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)"
adb install -r -t "$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)"
adb shell wm size 720x1560
adb shell wm density 280
adb shell cmd connectivity airplane-mode enable || true
adb shell am instrument -w -r -e class 'me.rerere.rikkahub.ui.software.DotPreviewChatJourneyTest#chatPickerUsesLocalTaskAndPersistsSelection' com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "$dir/result.txt"
adb pull /sdcard/Download/InfoSET-native-preview "$dir/"
grep -Eq '^OK \(1 tests?\)' "$dir/result.txt"
test -s "$dir/InfoSET-native-preview/dot-chat-local-picker.png"
test -s "$dir/InfoSET-native-preview/dot-chat-local-picked.png"
