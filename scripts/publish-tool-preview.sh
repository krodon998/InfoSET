#!/usr/bin/env bash
# One approved ARM64 preview. Use only the verified artifact from this run.
set -euo pipefail
[[ "${GITHUB_REPOSITORY,,}" == krodon998/infoset && "$GITHUB_EVENT_NAME" == push ]]
[[ "$GITHUB_REF" == refs/heads/fix/tool-efficiency-reliability ]]
[[ "$(git rev-parse HEAD)" == "$GITHUB_SHA" ]]
version=0.1.0-preview.1255-rc.1
tag=v$version
upgrade=v0.1.0-preview.1254-rc.1
[[ "${INFOSET_NEXT_VERSION_NAME:?}" == "$version" && "${INFOSET_BASELINE_TAG:?}" == "$upgrade" ]]
[[ "${INFOSET_NEXT_VERSION_CODE:?}" =~ ^[0-9]+$ && "${INFOSET_BASELINE_VERSION_CODE:?}" =~ ^[0-9]+$ ]]
[[ "$INFOSET_NEXT_VERSION_CODE" -gt "$INFOSET_BASELINE_VERSION_CODE" && "$INFOSET_NEXT_VERSION_CODE" -le 2100000000 ]]
[[ "${INFOSET_BASELINE_ARM64_SHA256:?}" =~ ^[[:xdigit:]]{64}$ && "$INFOSET_BASELINE_ARM64_SHA256" != 0000000000000000000000000000000000000000000000000000000000000000 ]]
[[ "${INFOSET_BASELINE_SOURCE_HEAD:?}" == 4a7a4cd618fb2e3db1bc8b90d1aaa03da5218b51 ]]
root=InfoSET-$version
apk=$root-arm64-v8a.apk
record=$root-verification.txt
notes=$root-checklist.md
input=candidate/app/build/outputs/apk/github/release/app-github-arm64-v8a-release.apk
test -s "$input"
cp candidate/release-verification.txt "$record"
for field in verification_state=signature_and_package_only "source_head=$GITHUB_SHA" "workflow_run_id=$GITHUB_RUN_ID" \
    "certificate_baseline=$upgrade" "baseline_arm64_sha256=$INFOSET_BASELINE_ARM64_SHA256" \
    "baseline_version_code=$INFOSET_BASELINE_VERSION_CODE" "baseline_source_head=$INFOSET_BASELINE_SOURCE_HEAD" \
    "version_name=$version" "version_code=$INFOSET_NEXT_VERSION_CODE" \
    "check_run=$GITHUB_RUN_ID" "check_head=$GITHUB_SHA" check_result=independent_check_job \
    emulator_upgrade=not_run; do
    grep -Fxq "$field" "$record"
done
grep -Eq '^signing_certificate_sha256=[[:xdigit:]]{64}$' "$record"
grep -Fxq "arm64_sha256=$(sha256sum "$input" | cut -d' ' -f1)" "$record"
cp "$input" "$apk"
export version tag upgrade record notes
python3 - <<'PY'
import os, re
from pathlib import Path
e = os.environ
base = Path('docs/maintenance')
draft = (base / 'software-1255.md').read_text(encoding='utf-8')
assert [int(n) for n in re.findall(r'^\| (\d+) ', draft, re.M)] == list(range(610, 616))
fields = dict(x.split('=',1) for x in Path(e['record']).read_text().splitlines())
repo = 'https://github.com/' + e['GITHUB_REPOSITORY']
sha, run = e['GITHUB_SHA'], e['GITHUB_RUN_ID']
draft = draft.replace('../software-visual-checks/', f'{repo}/blob/{sha}/docs/software-visual-checks/')
body = f"""# InfoSET {e['version']} · 旧家 · 星系本体、漂流归类与连续会话时间修复

com.infoset.app · arm64-v8a · 版本码 {fields['version_code']} · [源码]({repo}/commit/{sha}) · [签名与预发布]({repo}/actions/runs/{run})

本包为预发布版。签名、包名、架构和版本码已经与已发布基线 {e['upgrade']} 核对。实际安装基线以手机为准。

{draft}

## 验证与未验项

- [APK 签名与独立验证]({repo}/actions/runs/{run}) 已通过签名校验。JVM 和模拟器检查是独立作业，真实结论见同一运行的 check 作业；签名通过不代表检查全绿或手机已验。未执行模拟器覆盖升级。
- 真机覆盖安装、在线工具链、服务端实际命中和整轮费用待验。实际外部服务可用性、价格、账单、真机和真机视觉仍待核对，见本次清单。
- APK SHA-256 为 `{fields['arm64_sha256']}`。
"""
assert len(body.encode()) < 65000
Path(e['notes']).write_text(body)
PY
remote="repos/$GITHUB_REPOSITORY"
# Refuse a stale branch, an existing tag or a reused release. Nothing is overwritten.
[[ "$(gh api "$remote/commits/$upgrade" --jq .sha)" == "$INFOSET_BASELINE_SOURCE_HEAD" ]]
[[ "$(gh api "$remote/git/ref/heads/fix/tool-efficiency-reliability" --jq .object.sha)" == "$GITHUB_SHA" ]]
[[ "$(gh api "$remote/git/matching-refs/tags/$tag" --jq 'length')" == 0 ]]
gh release create "$tag" "$apk" "$record" "$notes" --repo "$GITHUB_REPOSITORY" \
    --target "$GITHUB_SHA" --prerelease --latest=false --title "InfoSET $version · 旧家 · 星系本体、漂流归类与连续会话时间修复" --notes-file "$notes"
[[ "$(gh api "$remote/commits/$tag" --jq .sha)" == "$GITHUB_SHA" ]]
gh api "$remote/releases/tags/$tag" |
    jq -e --arg tag "$tag" '.tag_name == $tag and .prerelease and (.draft | not) and (.assets | length == 3)' >/dev/null
gh api "$remote/releases/tags/$tag" | jq -e --rawfile expected "$notes" \
    '(.body | gsub("\\r\\n"; "\n") | rtrimstr("\n")) == ($expected | rtrimstr("\n"))' >/dev/null
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
gh release download "$tag" --repo "$GITHUB_REPOSITORY" --dir "$dir"
for file in "$apk" "$record" "$notes"; do
    cmp "$file" "$dir/$file"
    sha256sum "$dir/$file"
    echo "[$file](https://github.com/$GITHUB_REPOSITORY/releases/download/$tag/$file)" >> "$GITHUB_STEP_SUMMARY"
done
