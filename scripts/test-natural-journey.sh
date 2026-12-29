#!/usr/bin/env bash
# Run both semantic probes even if one misses goals. No release artifact or external provider.
set -euo pipefail
dir=build/print-shop-journey
mkdir -p "$dir"
app=com.infoset.app.debug
apk=$(find app/build/outputs/apk/github/debug -iname '*x86_64*.apk' -print -quit)
testapk=$(find app/build/outputs/apk/androidTest/github/debug -iname '*.apk' -print -quit)
adb install -r -t "$apk"
adb install -r -t "$testapk"
failed=0
one() {
  local method=$1 report=$2
  adb shell am instrument -w -r -e class "me.rerere.rikkahub.data.repository.PrintShopNaturalJourneyTest#$method" "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$dir/$report.txt" || failed=1
  grep -Eq '^OK \(1 test\)' "$dir/$report.txt" || failed=1
  adb exec-out run-as "$app" cat "cache/natural-$report.json" > "$dir/$report.json" || failed=1
  python3 -m json.tool "$dir/$report.json" || failed=1
}
one longitudinalShopConversation longitudinal
one firstExtractorAndVerifierCanBothMisreadANamedFriend two-bad-judges
exit "$failed"
