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
         "dot-life-01-bookshelf dot-life-01a-bookshelf-spine dot-life-02-book-detail dot-life-03-reader dot-life-04-reader-controls dot-life-05-reader-settings"),
        ("diary", "life", "日记", "11-diary",
         "dot-life-06-diary-curtain dot-life-07-diary-editor dot-life-08-diary-saved"),
        ("mail", "life", "信箱、信封和拆封", "16-mail",
         "InfoSET-Mail-write-window InfoSET-Mail-envelope InfoSET-Mail-sent InfoSET-Mail-inbox InfoSET-Mail-open"),
    ]:
        add(group, ident + "-" + theme, title, source[original]["method"], names.split(),
            theme=theme, level="component" if ident == "mail" else "route",
            note="静帧测试，不能证明真实动效。" + (" 真实生产信箱组件与本地内存数据库，非完整导航。" if ident == "mail" else ""))

        if ident == "shelf":
            CHAPTERS[-1]["motion_clock"] = "Android Choreographer / native input (unmodified stills only)"
            for suffix in ("01a-spine-failure-before-grid","01a-spine-failure-before-menu",
                           "01a-spine-failure-real-window","bookshelf-native-missing-target"):
                name="dot-life-"+suffix
                CHAPTERS[-1]["optional"][name+".png"] = name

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
    ("life", "legacy-ownership-checks", "旧分组不越权，书与双方阅读位置保留", "me.rerere.rikkahub.data.repository.ReadingRepositoryTest#legacySharedMigrationPreservesCollisionsBothPositionsAndTrash"),
    ("life", "task-reminder-checks", "同源待办 / 日历删除与提醒边界", "me.rerere.rikkahub.data.repository.HomeLifeRoomTest#directAgendaAndTaskDeletionCancelsRemindersAndDoesNotRestoreLegacy"),
    ("habitat", "workbench-checks", "工作台物件打开真实来源", prefix + "HabitatWorkbenchObjectTest"),
]:
    add(group, ident, title, method, [], level="component",
        note="仅改后执行仪器化断言，证据为 JUnit 记录；不伪造截图。")
    CHAPTERS[-1]["after_only"] = True

# Record Android wall-clock seconds at recorder launch and PNG write.
# Shortened previews are encoded from a single original segment with
# passthrough timestamps and a verified frame count. No transition is
# manufactured, speed/order are unchanged, originals are retained, and
# segment gaps stay separate.
original_start_recorder = walk.start_recorder
recording_starts = {}

def start_recorder(chapter, part):
    if part == 1:
        recording_starts.clear()
    mark = int(walk.adb("shell", "date", "+%s").stdout.strip())
    recorder = original_start_recorder(chapter, part)
    recording_starts[f"{chapter}-{part:02d}-真实操作.mp4"] = mark
    return recorder

walk.start_recorder = start_recorder

def frame_times(path):
    result = walk.command(["ffprobe","-v","error","-select_streams","v:0","-show_frames",
        "-show_entries","frame=best_effort_timestamp_time","-of","json",str(path)], timeout=60)
    return [float(frame["best_effort_timestamp_time"]) for frame in json.loads(result.stdout)["frames"]
            if "best_effort_timestamp_time" in frame]

def verified_trim(source, target, begin, finish):
    # Some screenrecord encoders emit very sparse keyframes, so stream-copy
    # seeking may unexpectedly retain the entire lead-in. Decode only the
    # selected interval, re-encode with original variable timestamps, then
    # verify every selected source frame survives and timing is unchanged.
    source_times = frame_times(source)
    if not source_times:
        raise ValueError("Source recording has no timestamps")
    origin = source_times[0]
    selected = [t for t in source_times if begin <= t-origin < finish]
    if not selected:
        raise ValueError("No source frames in selected interval")
    # Android MP4 screenrecord is variable frame rate: nominal fps can
    # be 90000/1 while the actual track clock is 1/90000. FFmpeg versions
    # otherwise pick different nominal-fps-derived encoder clocks even
    # with fps_mode=passthrough, quantizing the same selected frames.
    # Explicitly keep both the encoder and MP4 track on the exact source
    # time base (for these recordings, integer ticks on the MP4 clock).
    track = walk.command(["ffprobe","-v","error","-select_streams","v:0",
        "-show_entries","stream=time_base","-of","default=noprint_wrappers=1:nokey=1",
        str(source)], timeout=20).stdout.strip()
    numerator, denominator = map(int, track.split("/"))
    if numerator != 1 or denominator <= 0:
        raise ValueError(f"Unsupported exact Android MP4 track time base: {track}")
    walk.command(["ffmpeg","-v","error","-y","-i",str(source),"-map","0:v:0",
        "-vf",f"settb=expr={track},setpts=PTS-STARTPTS,trim=start={begin}:end={finish},setpts=PTS-STARTPTS",
        "-fps_mode","passthrough","-enc_time_base:v",f"{numerator}:{denominator}",
        "-c:v","libx264","-preset","veryfast","-crf","18",
        "-video_track_timescale",str(denominator),"-movflags","+faststart",str(target)], timeout=180)
    actual = frame_times(target)
    if len(actual) != len(selected):
        raise ValueError(f"Trim changed frame count: {len(selected)} -> {len(actual)}")
    error = max(abs((a-actual[0])-(b-selected[0])) for a,b in zip(actual,selected))
    # Keep the former 35 ms rejection bound and strengthen it to two
    # actual source ticks, allowing only microsecond ffprobe print rounding.
    tolerance = min(.035, max(2.0 / denominator, .000002))
    if error > tolerance:
        raise ValueError(f"Trim changed frame timing: {error:.9f}s > {tolerance:.9f}s at {track}")
    return len(actual)

def short_previews(ch, rec, out):
    if not ch.get("record") or not rec.get("videos"):
        return
    rec["recording_start_android_epoch_s"] = dict(recording_starts)
    rec["native_state_times"] = []
    rec["previews"] = []
    rec["highlights"] = []
    rec["preview_errors"] = []
    for shot in rec.get("images_done", []):
        if shot.get("missing") or not shot.get("file"):
            continue
        marker = shot["expected"]
        try:
            stamp = int(walk.adb("shell", "stat", "-c", "%Y", f"{walk.REMOTE}/{marker}").stdout.strip())
        except Exception as exc:
            rec["preview_errors"].append(f"{marker}: {exc}")
            continue
        hit = None
        for v in rec["videos"]:
            start = recording_starts.get(v["file"])
            if start is not None and 0 <= stamp-start <= v["seconds"] + 2:
                hit = dict(marker=marker, video=v["file"], seconds=round(stamp-start,2),
                           android_epoch_s=stamp, tolerance_seconds=2)
        if hit:
            rec["native_state_times"].append(hit)
        else:
            rec["preview_errors"].append(f"No original segment matches Android PNG time: {marker}")
    if not rec["native_state_times"]:
        return
    times = rec["native_state_times"]
    first, last = times[0], times[-1]
    complete = (first["marker"] == next(iter(ch["images"])) and
                last["marker"] == list(ch["images"])[-1] and
                len(times) == len(ch["images"]))
    rec["preview_complete_endpoints"] = complete
    first_index = next(i for i,v in enumerate(rec["videos"]) if v["file"] == first["video"])
    last_index = next(i for i,v in enumerate(rec["videos"]) if v["file"] == last["video"])
    for i in range(first_index,last_index+1):
        v = rec["videos"][i]
        # Preserve unbroken material between first and last real markers;
        # do not join the recorded segments or hide gaps.
        begin = max(0, first["seconds"] - 3) if i == first_index else 0
        finish = min(v["seconds"], last["seconds"] + 3) if i == last_index else v["seconds"]
        if finish - begin <= .2:
            continue
        target = out / f"{ch['id']}-preview-{i+1:02d}.mp4"
        try:
            frames = verified_trim(out/v["file"], target, begin, finish)
            rec["previews"].append({**walk.inspect_video(target), "source":v["file"],
                "requested_source_start_seconds":begin, "requested_source_end_seconds":finish,
                "verified_frames":frames, "complete_endpoints":complete})
        except Exception as exc:
            target.unlink(missing_ok=True)
            rec["preview_errors"].append(f"{v['file']}: {exc}")
    # Phone highlight reels are not montages. Every clip comes from one
    # contiguous original recording segment around an actual PNG anchor.
    anchors = [("fresh-desk-orbit.png",5,5)] if ch["id"].startswith("room-") else [
        ("fresh-disc.png",7,3), ("fresh-orbit.png",10,3), ("fresh-passage-arrival.png",4,9)]
    by_marker = {t["marker"]:t for t in times}
    by_video = {v["file"]:v for v in rec["videos"]}
    for marker, before, after in anchors:
        anchor = by_marker.get(marker)
        if not anchor:
            continue
        v = by_video[anchor["video"]]
        begin=max(0,anchor["seconds"]-before)
        finish=min(v["seconds"],anchor["seconds"]+after)
        if finish-begin <= .2 or finish-begin > 15:
            continue
        target=out / f"{ch['id']}-highlight-{marker.removeprefix('fresh-').removesuffix('.png')}.mp4"
        try:
            count=verified_trim(out / v["file"],target,begin,finish)
            info=walk.inspect_video(target)
            if info["seconds"] > 15.1:
                raise ValueError("Phone highlight exceeds 15 seconds")
            rec["highlights"].append({**info,"source":v["file"],"anchor":marker,
                "requested_source_start_seconds":begin,"requested_source_end_seconds":finish,
                "verified_frames":count})
        except Exception as exc:
            target.unlink(missing_ok=True)
            rec["preview_errors"].append(f"Highlight {marker}: {exc}")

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
            short_previews(ch, rec, root / ch["id"])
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
                    elif not shot.get("optional"):
                        parts.append(f'<p>缺帧：{esc(shot["expected"])}</p>')
                for clip in rec.get("highlights", []):
                    if (parent / clip["file"]).is_file():
                        link=esc(rel + "/" + clip["file"])
                        parts.append(f'<video controls playsinline preload="metadata" src="{link}"></video><p><a href="{link}">15 秒内真实状态精选 · {esc(clip["anchor"])} · {clip["seconds"]} 秒 · {clip["verified_frames"]} 帧</a></p>')
                for clip in rec.get("previews", []):
                    if (parent / clip["file"]).is_file():
                        link = esc(rel + "/" + clip["file"])
                        label = "全部所需端点" if clip.get("complete_endpoints") else "仅已取得端点"
                        parts.append(f'<video controls playsinline preload="metadata" src="{link}"></video><p><a href="{link}">手机短预览 · {label} · {clip["seconds"]} 秒</a>（原录屏逐帧校验无变速裁切；保留原片）</p>')
                if rec.get("native_state_times"):
                    parts.append("<ul>"+"".join(f'<li>{esc(t["marker"])}：{esc(t["video"])} · {t["seconds"]} 秒（±2 秒）</li>' for t in rec["native_state_times"])+"</ul>")
                if rec.get("preview_errors"):
                    parts.append("<p>短预览定位缺项："+esc("; ".join(rec["preview_errors"]))+"；原录屏仍在。</p>")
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
