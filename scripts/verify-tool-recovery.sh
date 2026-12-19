#!/usr/bin/env bash
# Only retry dependency throttling. An application test, dex or code failure must be visible.
set -euo pipefail
log="$(mktemp)"
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
    if ./gradlew --no-configuration-cache --max-workers=2 "$@" 2>&1 | tee "$log"; then
        exit 0
    fi
    if [[ "$attempt" == 3 ]] ||
        ! grep -Eq 'Could not (GET|HEAD).+Received status code 429' "$log" ||
        grep -Eq 'Compilation error|DEX.*failed|There were failing tests|tests completed, .* failed' "$log"; then
        exit 1
    fi
    if [[ "${GITHUB_ACTIONS:-}" == true ]] &&
        grep -Eq 'Could not (GET|HEAD).*https://repo\.maven\.apache\.org/maven2/.*Received status code 429' "$log"; then
        # Only switch after a Central throttle. Keep coordinates and verification unchanged.
        export INFOSET_CENTRAL_MIRROR=google
        echo "::warning::Maven Central returned 429. Prefer its Google Cloud mirror on retry."
    fi
    echo "::warning::Dependency request rate-limited. Retrying after a cooldown."
    sleep "$((attempt * 45))"
done
