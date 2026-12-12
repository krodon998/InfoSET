#!/usr/bin/env bash
# Prepare the exact published arm64 baseline plus an emulator-compatible baseline for RC upgrade checks.
set -Eeuo pipefail
trap 'echo "Upgrade baseline preparation failed at line $LINENO" >&2' ERR
: "${GH_TOKEN:?}" "${GITHUB_REPOSITORY:?}" "${UPGRADE_FROM:?}" "${RUNNER_TEMP:?}" "${ANDROID_HOME:?}"

old_dir="$RUNNER_TEMP/infoset-upgrade-base"
download_dir="$old_dir/downloaded"
old_src="$RUNNER_TEMP/infoset-upgrade-source"
build_tools="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)"
aapt="$build_tools/aapt"
mkdir -p "$download_dir"

gh release download "$UPGRADE_FROM" --repo "$GITHUB_REPOSITORY" --pattern '*.apk' --dir "$download_dir"

native_line() {
    "$aapt" dump badging "$1" | sed -n '/^native-code:/p' | head -1
}
version_name() {
    "$aapt" dump badging "$1" | sed -n "s/^package: .* versionName='\([^']*\)'.*/\1/p" | head -1
}
select_exact_abi() {
    local abi=$1 file line
    for file in "$download_dir"/*.apk; do
        [[ -e "$file" ]] || continue
        line=$(native_line "$file")
        if [[ "$line" == "native-code: '$abi'" ]]; then
            printf '%s\n' "$file"
            return 0
        fi
    done
    return 1
}
select_containing_abi() {
    local abi=$1 file line
    for file in "$download_dir"/*.apk; do
        [[ -e "$file" ]] || continue
        line=$(native_line "$file")
        if [[ "$line" == *"'$abi'"* ]]; then
            printf '%s\n' "$file"
            return 0
        fi
    done
    return 1
}

arm64=$(select_exact_abi arm64-v8a || select_containing_abi arm64-v8a)
test -n "$arm64"
[[ "$(version_name "$arm64")" == "${UPGRADE_FROM#v}" ]]
cp "$arm64" "$old_dir/published-arm64-v8a.apk"
echo "OLD_ARM64_APK=$old_dir/published-arm64-v8a.apk" >> "$GITHUB_ENV"

if x86=$(select_exact_abi x86_64); then
    cp "$x86" "$old_dir/published-x86_64.apk"
    echo "OLD_EMULATOR_APK=$old_dir/published-x86_64.apk" >> "$GITHUB_ENV"
    echo "UPGRADE_EMULATOR_BASELINE_KIND=published-x86_64" >> "$GITHUB_ENV"
else
    echo "Published release $UPGRADE_FROM has no x86_64 APK; rebuilding the same tag for emulator-only upgrade verification."
    git fetch --force --tags origin
    rm -rf "$old_src"
    git worktree add --detach "$old_src" "$UPGRADE_FROM"
    (
        cd "$old_src/web-ui"
        pnpm install --frozen-lockfile
    )
    old_code=$(( $(git -C "$old_src" show -s --format=%ct) / 2 ))
    (
        cd "$old_src"
        chmod +x gradlew
        INFOSET_VERSION_CODE="$old_code" INFOSET_VERSION_NAME="${UPGRADE_FROM#v}" \
            ./gradlew :app:assembleGithubRelease
    )
    rebuilt="$old_src/app/build/outputs/apk/github/release/app-github-x86_64-release.apk"
    test -s "$rebuilt"
    [[ "$(version_name "$rebuilt")" == "${UPGRADE_FROM#v}" ]]
    cp "$rebuilt" "$old_dir/source-rebuilt-x86_64.apk"
    echo "OLD_EMULATOR_APK=$old_dir/source-rebuilt-x86_64.apk" >> "$GITHUB_ENV"
    echo "UPGRADE_EMULATOR_BASELINE_KIND=source-rebuilt-x86_64" >> "$GITHUB_ENV"
fi

echo "Published arm64 baseline: $(basename "$arm64")"
echo "Emulator baseline kind will be recorded in the release verification artifact."
