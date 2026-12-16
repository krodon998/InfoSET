#!/usr/bin/env bash
# One approved ARM64 preview. Use only the verified artifact from this run.
set -euo pipefail
[[ "${GITHUB_REPOSITORY,,}" == krodon998/infoset && "$GITHUB_EVENT_NAME" == push ]]
[[ "$GITHUB_REF" == refs/heads/fix/tool-efficiency-reliability ]]
[[ "$(git rev-parse HEAD)" == "$GITHUB_SHA" ]]
version=0.1.0-preview.1204-rc.1
tag=v$version
upgrade=v0.1.0-preview.1203-rc.1
root=InfoSET-$version
apk=$root-arm64-v8a.apk
record=$root-verification.txt
notes=$root-checklist.md
input=candidate/app/build/outputs/apk/github/release/app-github-arm64-v8a-release.apk
test -s "$input"
cp candidate/release-verification.txt "$record"
for field in verification_state=signature_and_package_only "source_head=$GITHUB_SHA" "workflow_run_id=$GITHUB_RUN_ID" \
    "certificate_baseline=$upgrade" "version_name=$version" "version_code=$(( $(git show -s --format=%ct) / 2 ))"; do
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
draft = Path('docs/maintenance/software-72-release32.md').read_text()
rows = draft[draft.index('| 编号与图 |'):draft.index('全程保留软件')].strip()
assert re.findall(r'^\| (\d+) ', rows, re.M) == list(map(str, range(64, 78)))
fields = dict(x.split('=',1) for x in Path(e['record']).read_text().splitlines())
repo = 'https://github.com/' + e['GITHUB_REPOSITORY']
sha, run = e['GITHUB_SHA'], e['GITHUB_RUN_ID']
body = f"""# InfoSET {e['version']} · 软件 72

com.infoset.app · arm64-v8a · 版本码 {fields['version_code']} · [源码]({repo}/commit/{sha}) · [打包与签名]({repo}/actions/runs/{run})

沿用 {e['upgrade']} 的签名，已核对包名、版本、arm64 架构和证书。直接试玩预发布，未跑整套回归及覆盖升级测试。安装前建议备份，遇到签名或版本异常请保留原安装和数据。

## 先试这三处

- 上下文编排保存命名预设，退出重开，检查活动项、开关和预算。
- 叙说输入文字后横滑定位光标，观察镜片、蓝色光标与上下反光。长按选词仍用系统手柄。
- 模型提供商中核对已有配置。新加的测试项可删除，重启后不会自己回来。

## 1203 之后的试玩清单

{rows}

## 验证范围

- [上轮源码检查]({repo}/actions/runs/49789603737) 的 426 项应用测试中 1 项失败。预设时间问题已修，独立回读 60 次通过，本包按要求跳过独立 CI。
- 未验证真机动效、已有数据覆盖升级、真实模型及来源迁入，没有代为搬动个人内容。若从 1202 升级，另参考[前 63 项]({repo}/blob/{sha}/docs/maintenance/software-71-rc31-feedback.md)。
- APK SHA-256 为 `{fields['arm64_sha256']}`。
"""
assert len(body.encode()) < 65000
Path(e['notes']).write_text(body)
PY
remote="repos/$GITHUB_REPOSITORY"
# Refuse a stale branch, an existing tag or a reused release. Nothing is overwritten.
[[ "$(gh api "$remote/git/ref/heads/fix/tool-efficiency-reliability" --jq .object.sha)" == "$GITHUB_SHA" ]]
[[ "$(gh api "$remote/git/matching-refs/tags/$tag" --jq 'length')" == 0 ]]
gh release create "$tag" "$apk" "$record" "$notes" --repo "$GITHUB_REPOSITORY" \
    --target "$GITHUB_SHA" --prerelease --latest=false --title "InfoSET $version · 软件 72" --notes-file "$notes"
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
