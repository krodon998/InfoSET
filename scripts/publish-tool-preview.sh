#!/usr/bin/env bash
# One approved ARM64 preview. Use only the verified artifact from this run.
set -euo pipefail
[[ "${GITHUB_REPOSITORY,,}" == krodon998/infoset && "$GITHUB_EVENT_NAME" == push ]]
[[ "$GITHUB_REF" == refs/heads/fix/tool-efficiency-reliability ]]
[[ "$(git rev-parse HEAD)" == "$GITHUB_SHA" ]]
version=0.1.0-preview.1205-rc.1
tag=v$version
upgrade=v0.1.0-preview.1204-rc.1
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
base = Path('docs/maintenance')
def numbered(file, first, last):
    result = []
    for row in (base / file).read_text(encoding='utf-8').splitlines():
        match = re.match(r'^\| (\d+) ', row)
        if match and first <= int(match[1]) <= last:
            result.append((int(match[1]), row))
    assert [n for n, _ in result] == list(range(first, last + 1)), file
    return result
prior = numbered('software-71-rc31-feedback.md', 1, 63)
mid = numbered('software-72-release32.md', 64, 77)
draft = (base / 'software-73-preview.md').read_text(encoding='utf-8').strip()
numbered('software-73-preview.md', 78, 92)
labels = ['命名预设', '手选模型', '插话与排队', '思考星球', '触摸与光标', '原子记忆',
          '压缩历史', '分叉与审批', '代码与深色', '窗口与档案', '此刻', '私库', '生活迁移', '模型提供商']
changes = {
    70: '查看用量、上限与步进，确认取消可退回原文。数量现按第 83 项表示要压缩的条数。',
    75: '确认旧独立绑定仍可用，新增可选来源见第 91 项。用合成短句测试，不共享聊天上下文。',
    76: '从通用 → 数据管理 → 搬家核对来源、作者、时间、章节顺序、查重和回滚。先用样本预检。',
}
rows = []
for (n, row), label in zip(mid, labels, strict=True):
    item, original = row.strip('|').split('|', 1)
    rows.append(f"| {item.strip()} | {label} | {changes.get(n, original.strip())} |")
rows.extend(row for _, row in prior)
old_rows = '\n'.join(rows)
fields = dict(x.split('=',1) for x in Path(e['record']).read_text().splitlines())
repo = 'https://github.com/' + e['GITHUB_REPOSITORY']
sha, run = e['GITHUB_SHA'], e['GITHUB_RUN_ID']
body = f"""# InfoSET {e['version']} · 软件 73

com.infoset.app · arm64-v8a · 版本码 {fields['version_code']} · [源码]({repo}/commit/{sha}) · [签名与预发布]({repo}/actions/runs/{run})

本次为直接试玩预发布。已核对包名、版本码递增、架构、APK 签名及与 {e['upgrade']} 的证书一致性。未执行模拟器覆盖升级。上次确认安装为 1202，1203 和 1204 的安装情况待确认。

{draft}

### 跨版复测 · 64–77 与 1–63

| 编号 | 哪里改了 | 在 vivo 上怎么试、看哪里 |
| --- | --- | --- |
{old_rows}

## 未通过、待验与暂缓

- [源码检查 50066577160]({repo}/actions/runs/50066577160/job/154350781955) 的选定单测和 Android 调试构建通过。最后一个模拟器窗口用例等待回复超时，整轮检查失败。该次[截图和录屏]({repo}/actions/runs/50066577160/artifacts/17123677994) 为模拟器合成样本，保留期有限。
- [测试修复]({repo}/commit/e79ee343ae15fb5a625516b21d0cc5df2acd1a62) 补齐读取指定测试窗口时的单次审批。独立 JVM 授权检查通过。生产权限未放宽。按本次要求直接打包，未复跑完整回归和该模拟器旅程。
- [本包构建]({repo}/actions/runs/{run}) 通过签名与安装包校验。真机升级、实际动效、真实订阅与生活迁移仍待验证。未代为迁移私人内容。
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
    --target "$GITHUB_SHA" --prerelease --latest=false --title "InfoSET $version · 软件 73" --notes-file "$notes"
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
