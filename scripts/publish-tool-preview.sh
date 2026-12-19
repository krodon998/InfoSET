#!/usr/bin/env bash
# One approved ARM64 preview. Use only the verified artifact from this run.
set -euo pipefail
[[ "${GITHUB_REPOSITORY,,}" == krodon998/infoset && "$GITHUB_EVENT_NAME" == push ]]
[[ "$GITHUB_REF" == refs/heads/fix/tool-efficiency-reliability ]]
[[ "$(git rev-parse HEAD)" == "$GITHUB_SHA" ]]
version=0.1.0-preview.1207-rc.1
tag=v$version
upgrade=v0.1.0-preview.1206-rc.1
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
latest = numbered('software-74.md', 93, 100)
current = (base / 'software-75.md').read_text(encoding='utf-8')
assert [int(n) for n in re.findall(r'^\| (\d+) ', current, re.M)] == [*range(101, 115), 116, 117]
previous = numbered('software-73-preview.md', 78, 92)
draft = """### 本次更新与试玩

重点试本机 ZIP 搬家与上下文编排。ZIP 在设备上分类，不发送标题和正文给模型。项目指令按会话保存，原成人模式保持不变，许可层按项目或模式启用。

""" + current.split('\n', 1)[1] + """

### 跨版复测 · 78–100

| 编号 | 去哪里 | 操作与预期 |
| --- | --- | --- |
""" + '\n'.join(row for _, row in latest + previous)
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
body = f"""# InfoSET {e['version']} · 软件 75

com.infoset.app · arm64-v8a · 版本码 {fields['version_code']} · [源码]({repo}/commit/{sha}) · [签名与预发布]({repo}/actions/runs/{run})

**本次为直接试玩预发布，模拟器未验完。** 已核对包名、版本码递增、架构、APK 签名及与 {e['upgrade']} 的证书一致性。未执行模拟器覆盖升级。1206 为上版签名基准，实际安装版本待确认。

{draft}

### 跨版复测 · 64–77 与 1–63

| 编号 | 哪里改了 | 在 vivo 上怎么试、看哪里 |
| --- | --- | --- |
{old_rows}

## 未通过、待验与暂缓

- [源码验证]({repo}/actions/runs/50522727473) 的定向单测、调试构建与设备测试包编译已通过。决定直接打包时，模拟器尚未验完。本次签名构建未重跑模拟器。真实手机与线上 6.3 Astra 待验。独立私库服务端未改动。Aire Hand 本版限信箱与来源迁移，其他应用后续逐项验收。
- ZIP 单批最多 512 项、合计 16 MiB。请先用样本试验。合并和拆分只提示可能的关联，短文或重写可能无法识别。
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
    --target "$GITHUB_SHA" --prerelease --latest=false --title "InfoSET $version · 软件 75" --notes-file "$notes"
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
