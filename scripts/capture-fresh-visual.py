#!/usr/bin/env python3
"""Dedicated before/after evidence; legacy Compose tests provide stills only."""
import argparse
import html
import importlib.util
import json
import os
from pathlib import Path
import sys
import time
import subprocess
import statistics

loader = importlib.util.spec_from_file_location("walk", Path(__file__).with_name("capture-dot-walkthrough.py"))
walk = importlib.util.module_from_spec(loader)
loader.loader.exec_module(walk)
BASE = "446b7a5fc782a018e943f498c582d274b4b643b9"
walk.BASE = BASE
source = {item["id"]: item for item in walk.SPEC["chapters"]}
CHAPTERS = []

def add(group, ident, title, method, images, *, realtime=False, theme="light", level="route", note=""):
    CHAPTERS.append(dict(group=group, id=ident, title=title, method=method, record=realtime,
                         images={name + ".png": name for name in images}, optional={}, theme=theme,
                         level=level, entry=title, ids=ident, note=note,
                         motion_clock="Android Choreographer / native input" if realtime else "still only; Compose test clock"))
# Generic image sanity check, not a subjective aesthetic threshold. Keep
# the native PNG unchanged; reject dimensions or practically blank buffers.
original_screen_image = walk.screen_image
def screen_image(filename, label, n, out, optional):
    shot = original_screen_image(filename, label, n, out, optional)
    if shot.get("missing"):
        return shot
    if shot["width"] != 720 or not (1300 <= shot["height"] <= 1560) or (filename.startswith("fresh-") and shot["height"] != 1560):
        raise ValueError("Unexpected native frame dimensions: " + filename)
    pixels = subprocess.check_output(["ffmpeg", "-v", "error", "-i", str(out / shot["file"]),
        "-vf", "scale=180:390", "-pix_fmt", "gray", "-f", "rawvideo", "-"], timeout=20)
    if len(pixels) != 180 * 390 or statistics.pstdev(pixels) < 2 or max(pixels) - min(pixels) < 20:
        raise ValueError("Practically blank or unreadable buffer: " + filename)
    return shot
walk.screen_image = screen_image

prefix = "me.rerere.rikkahub.ui.software."
for theme in ("light", "dark"):
    cap = theme.capitalize()
    add("memory", "sky-" + theme, "星图、唱片、转动、歌词、原子往返", prefix + "FreshVisualRealtimeTest#memoryMotion" + cap,
        ["fresh-" + n for n in ("sky", "disc", "orbit", "lyrics", "disc-return", "passage-arrival", "passage-return")],
        realtime=True, theme=theme, note="真实系统时钟；移动星体按实际无障碍边界发出普通触摸，转动用普通手势。原子打开/返回端点不单独证明中途过场或帧率。")
    add("habitat", "room-" + theme, "栖所、工作桌、旋转、返回", prefix + "FreshVisualRealtimeTest#habitatMotion" + cap,
        ["fresh-" + n for n in ("habitat", "desk", "desk-orbit", "habitat-return")],
        realtime=True, theme=theme)
    for ident, group, title, original, names in [
        ("archive", "memory", "总星图、唱片静帧与档案切换", "01-archive",
         "dot-memory-01-overview dot-memory-02-galaxy dot-memory-02-orbit dot-memory-02-lyrics dot-memory-03-folded dot-memory-03-galaxy-archive dot-memory-04-atom dot-memory-02-queue dot-memory-02-expanded"),
        ("compression", "chat", "压缩与缓存", "05-compression",
         "dot-chat-08-compression dot-chat-08-compression-zero dot-chat-11-cache-settings"),
        ("chat", "chat", "叙说与玻璃", "04-narration",
         "dot-chat-01-narration dot-chat-02-model-picker dot-chat-03-message-actions dot-chat-04-reactions dot-chat-05-composer-draft"),
        ("shelf", "life", "书架与阅读", "10-reading",
         "dot-life-01-bookshelf dot-life-01a-bookshelf-spine dot-life-02-book-detail dot-life-03-reader dot-life-04-reader-controls"),
        ("diary", "life", "日记", "11-diary",
         "dot-life-06-diary-curtain dot-life-07-diary-editor dot-life-08-diary-saved"),
        ("mail", "life", "信箱、信封和拆封", "16-mail",
         "InfoSET-Mail-write-window InfoSET-Mail-envelope InfoSET-Mail-sent InfoSET-Mail-inbox InfoSET-Mail-open"),
    ]:
        add(group, ident + "-" + theme, title, source[original]["method"], names.split(),
            theme=theme, level="component" if ident == "mail" else "route",
            note="静帧测试，不能证明真实动效。" + (" 真实生产信箱组件与本地内存数据库，非完整导航。" if ident == "mail" else ""))

for theme in ("light", "dark"):
    add("chat", "checkpoint-" + theme, "已存压缩检查点、光带与返回位置", prefix + "DotPreviewChatJourneyTest#savedCheckpointOrbitReturnsToChat",
        ["dot-chat-checkpoint-parked", "dot-chat-checkpoint-summary", "dot-chat-checkpoint-restored"],
        theme=theme, note="真实本地叙说入口与已保存合成压缩检查点；端点静帧，不执行压缩或伪称连续动效。")
    add("life", "observatory-route-" + theme, "真实天象台入口", prefix + "DotPreviewLifeJourneyTest#observatoryRoute",
        ["dot-life-observatory-route"], theme=theme, note="真实导航初始星盘；不触发随机抽取。")
    add("life", "observatory-events-" + theme, "天象台四个已知天象", prefix + "FreshVisualObservatoryTest#fixedEventStills" + theme.capitalize(),
        ["fresh-observatory-" + n for n in ("Pair", "Shower", "Aurora", "Eclipse")],
        level="component", theme=theme, note="生产绘制组件使用全测试窗口与真实主题背景；固定时刻，不是原生页面导航或连续动效。")
add("memory", "optics", "新光学着色器真机像素检验", prefix + "FreshVisualOpticsTest#filmChangesPixelsForThemeAndTilt",
    ["fresh-optics-" + n for n in ("night-face", "night-tilt", "day-face")],
    level="component", note="API35 硬件 Canvas 执行实际 AGSL；比较非背景像素、俯仰差异。仅改后，旧版无此着色器。")
CHAPTERS[-1]["after_only"] = True
for group, ident, title, method in [
    ("chat", "disk-ribbon-checks", "黑洞光带 · 四项真实像素断言", "me.rerere.rikkahub.ui.components.ai.DiskRibbonTest"),
    ("chat", "compression-checks", "压缩时间线回归", "me.rerere.rikkahub.ui.components.ai.CompressionTimelineTest"),
    ("habitat", "workbench-checks", "工作台物件打开真实来源", prefix + "HabitatWorkbenchObjectTest"),
]:
    add(group, ident, title, method, [], level="component",
        note="仅改后执行仪器化断言，证据为 JUnit 记录；不伪造截图。")
    CHAPTERS[-1]["after_only"] = True

def capture_group(group, variant, revision):
    root = Path("build/fresh-visual") / group
    root.mkdir(parents=True, exist_ok=True)
    selected = [ch for ch in CHAPTERS if ch["group"] == group and (variant == "after" or not ch.get("after_only"))]
    results = []
    try:
        walk.fixture_only()
        walk.install()
        for ch in selected:
            command = "yes" if ch["theme"] == "dark" else "no"
            walk.adb("shell", "cmd", "uimode", "night", command)
            observed = walk.adb("shell", "cmd", "uimode", "night").stdout
            if command not in observed.lower():
                raise RuntimeError("OS night mode not confirmed: " + observed)
            time.sleep(1)
            print("Capture", variant, ch["id"], flush=True)
            rec = walk.capture(ch, root, revision)
            # Reuse the existing strict Quickstep-only recovery. It requires a
            # failed instrumentation assertion plus matching real am_anr log
            # and a currently visible launcher ANR. Keep both attempts.
            # The shared fixture expects atlasVariant=after for V53 on both
            # sides; before only denotes the production source revision here.
            prior_variant = os.environ.get("ATLAS_VARIANT")
            try:
                os.environ["ATLAS_VARIANT"] = "after"
                rec = walk.retry_system_launcher(ch, root, revision, rec)
            finally:
                if prior_variant is None:
                    os.environ.pop("ATLAS_VARIANT", None)
                else:
                    os.environ["ATLAS_VARIANT"] = prior_variant
            rec["variant"] = variant
            rec["theme_os_observed"] = observed.strip()
            (root / ch["id"] / "证据.json").write_text(json.dumps(rec, ensure_ascii=False, indent=2), encoding="utf-8")
            results.append(rec)
    finally:
        (root / "coverage.json").write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    return int(len(results) != len(selected) or any(r["status"] != "已采集，测试通过" for r in results))

def compare(root, after_sha):
    esc = html.escape
    cards, failures = [], []
    for ch in CHAPTERS:
        parts = [f'<section><h2>{esc(ch["title"])} · {ch["theme"]}</h2><p>{esc(ch["note"])} · {esc(ch["motion_clock"])}</p><div class="pair">']
        for variant, revision in (("before", BASE), ("after", after_sha)):
            if variant == "before" and ch.get("after_only"):
                parts.append("<article><h3>旧版无此组件 · 不适用</h3></article>")
                continue
            parent = root / f"fresh-visual-{variant}-{ch['group']}" / ch["id"]
            evidence = parent / "证据.json"
            rec = json.loads(evidence.read_text()) if evidence.exists() else {}
            valid = rec.get("commit") == revision and rec.get("variant") == variant and bool(revision)
            status = rec.get("status", "未取得对应源码的证据") if valid else "未取得对应源码的证据"
            if status != "已采集，测试通过":
                failures.append(f'{variant}/{ch["id"]}: {status}')
            parts.append(f'<article><h3>{variant} · {esc(status)}</h3>')
            if valid:
                rel = parent.relative_to(root).as_posix()
                parts.append(f'<p><a href="{esc(rel)}/证据.json">源码与哈希</a> · <a href="{esc(rel)}/真实测试记录.txt">测试记录</a></p>')
                for shot in rec.get("images_done", []):
                    if shot.get("file") and (parent / shot["file"]).is_file():
                        link = esc(rel + "/" + shot["file"])
                        parts.append(f'<figure><a href="{link}"><img src="{link}" loading="lazy"></a><figcaption>{esc(shot["expected"])}</figcaption></figure>')
                    else:
                        parts.append(f'<p>缺帧：{esc(shot["expected"])}</p>')
                for video in rec.get("videos", []):
                    if (parent / video["file"]).is_file():
                        link = esc(rel + "/" + video["file"])
                        parts.append(f'<video controls playsinline preload="metadata" src="{link}"></video><p><a href="{link}">真实时钟原始操作录屏 · {video["seconds"]} 秒</a></p>')
            parts.append('</article>')
        cards.append("".join(parts) + '</div></section>')
    root.mkdir(parents=True, exist_ok=True)
    (root / "index.html").write_text(f'''<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>InfoSET native visual evidence</title>
<style>body{{font:15px/1.6 system-ui;background:#e9edf4;margin:auto;max-width:1100px;padding:16px}}section{{background:white;margin:20px 0;padding:16px;border-radius:18px}}.pair{{display:grid;grid-template-columns:1fr 1fr;gap:16px}}img,video{{width:100%;max-width:360px}}figure{{margin:0 0 16px}}article{{min-width:0}}code{{overflow-wrap:anywhere}}</style>
<h1>InfoSET 美化前后 · Android 35 合成数据</h1><p>Before <code>{BASE}</code> · After <code>{esc(after_sha)}</code>. 720×1560，非 vivo 真机。只在无 Compose 测试时钟的章节记录实时视频；其余为稳定截图。</p>
<p>不验证真实压缩、付费请求、同步、正式发行或帧率；原子往返截图只验证端点，视频供人工观察是否真实过场；主题静帧依据系统配置，独立实时测试另核验夜间资源配置。未采集、测试失败均保留并标明。</p>{"".join(cards)}<h2>缺项</h2><ul>{"".join("<li>" + esc(f) + "</li>" for f in failures)}</ul>''', encoding="utf-8")
    (root / "coverage-failures.json").write_text(json.dumps(failures, ensure_ascii=False, indent=2), encoding="utf-8")
    return int(bool(failures))

if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("group", choices=["memory", "habitat", "chat", "life", "index"])
    parser.add_argument("--variant", choices=["before", "after"])
    parser.add_argument("--revision", required=True)
    parser.add_argument("--root", type=Path, default=Path("build/fresh-visual-all"))
    args = parser.parse_args()
    if args.group == "index":
        sys.exit(compare(args.root, args.revision))
    if not args.variant or (args.variant == "before" and args.revision != BASE):
        parser.error("Capture requires variant and pinned revision")
    sys.exit(capture_group(args.group, args.variant, args.revision))
