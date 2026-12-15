#!/usr/bin/env bash
# One approved ARM64 preview. Use only the verified artifact from this run.
set -euo pipefail
[[ "${GITHUB_REPOSITORY,,}" == krodon998/infoset && "$GITHUB_EVENT_NAME" == push ]]
[[ "$GITHUB_REF" == refs/heads/fix/tool-efficiency-reliability ]]
[[ "$(git rev-parse HEAD)" == "$GITHUB_SHA" ]]
version=0.1.0-preview.1203-rc.1
tag=v$version
upgrade=v0.1.0-preview.1202-rc.1
root=InfoSET-$version
apk=$root-arm64-v8a.apk
record=$root-verification.txt
notes=$root-checklist.md
input=candidate/app/build/outputs/apk/github/release/app-github-arm64-v8a-release.apk
test -s "$input"
cp candidate/release-verification.txt "$record"
for field in verification_state=passed "source_head=$GITHUB_SHA" "workflow_run_id=$GITHUB_RUN_ID" \
    "upgrade_from=$upgrade" "version_name=$version" "version_code=$(( $(git show -s --format=%ct) / 2 ))"; do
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
draft = Path('docs/maintenance/software-71-rc31-feedback.md').read_text()
rows = draft[draft.index('## 已装上次试玩版'):draft.index('## 实现边界与验证')]
assert re.findall(r'^\| (\d+) \|', rows, re.M) == list(map(str, range(1, 64)))
fields = dict(x.split('=',1) for x in Path(e['record']).read_text().splitlines())
repo = 'https://github.com/' + e['GITHUB_REPOSITORY']
sha, run = e['GITHUB_SHA'], e['GITHUB_RUN_ID']
body = f"""# InfoSET {e['version']} · 软件 71

com.infoset.app · arm64-v8a · 版本码 {fields['version_code']} · [源码]({repo}/commit/{sha}) · [测试、签名与覆盖升级]({repo}/actions/runs/{run})

沿用 {e['upgrade']} 的签名。已核对发布包的证书与版本，在 Android 15 x86_64 模拟器完成覆盖安装。基线类型为 {fields['emulator_upgrade_baseline']}。ARM64 真机体验待验。

{rows}
## 待验与暂缓

- 模拟器使用测试库。真实 GitHub 网络、模型延迟、vivo 键盘与通知、长聊耗时及累计 63 项仍需设备复测。
- 书架、天象沿用已确认版本，保留各页英文艺术字。封存信件仅核对批次与解锁时间。
- [第 32 份反馈的核对记录]({repo}/blob/{sha}/docs/maintenance/software-71-32-audit.md)
"""
assert len(body.encode()) < 65000
Path(e['notes']).write_text(body)
PY
remote="repos/$GITHUB_REPOSITORY"
# Refuse a stale branch, an existing tag or a reused release. Nothing is overwritten.
[[ "$(gh api "$remote/git/ref/heads/fix/tool-efficiency-reliability" --jq .object.sha)" == "$GITHUB_SHA" ]]
[[ "$(gh api "$remote/git/matching-refs/tags/$tag" --jq 'length')" == 0 ]]
gh release create "$tag" "$apk" "$record" "$notes" --repo "$GITHUB_REPOSITORY" \
    --target "$GITHUB_SHA" --prerelease --latest=false --title "InfoSET $version · 软件 71" --notes-file "$notes"
[[ "$(gh api "$remote/commits/$tag" --jq .sha)" == "$GITHUB_SHA" ]]
gh api "$remote/releases/tags/$tag" |
    jq -e --arg tag "$tag" '.tag_name == $tag and .prerelease and (.draft | not) and (.assets | length == 3)' >/dev/null
dir=$(mktemp -d)
trap 'rm -rf "$dir"' EXIT
gh release download "$tag" --repo "$GITHUB_REPOSITORY" --dir "$dir"
for file in "$apk" "$record" "$notes"; do
    cmp "$file" "$dir/$file"
    sha256sum "$dir/$file"
    echo "[$file](https://github.com/$GITHUB_REPOSITORY/releases/download/$tag/$file)" >> "$GITHUB_STEP_SUMMARY"
done
