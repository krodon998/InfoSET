#!/usr/bin/env bash
set -euo pipefail
dir=build/chat-object-read
mkdir -p "$dir"
adb install -r -t "$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)"
adb install -r -t "$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)"
adb shell wm size 720x1560
adb shell wm density 280
adb shell cmd connectivity airplane-mode enable || true
run_check() {
  local name="$1" target="$2"
  adb shell am instrument -w -r -e class "$target" com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "$dir/$name.txt"
  grep -Eq '^OK \([1-9][0-9]* tests?\)' "$dir/$name.txt"
}
suite=me.rerere.rikkahub.data
failed=0
run_check pointers "$suite.ai.tools.ChatPointerRoomTest" || failed=1
run_check object_state "$suite.db.dao.ObjectReferenceDAOTest#lifecycleMarkersAndActorPolicyProduceSafePlaceholders" || failed=1
run_check book "$suite.repository.ReadingRepositoryTest#chatBookReferenceRevalidatesEditionAndBothRemovedScopes" || failed=1
run_check diary "$suite.repository.DiaryToolAccessTest" || failed=1
exit "$failed"
