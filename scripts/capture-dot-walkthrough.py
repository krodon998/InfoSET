#!/usr/bin/env python3
"""CI-only real Android UI capture; no signing, no production database."""
import argparse
import hashlib
import html
import json
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import time

MANIFEST = Path(__file__).with_name("dot-walkthrough-manifest.json")
SPEC = json.loads(MANIFEST.read_text(encoding="utf-8"))
APP = "com.infoset.app.debug"
RUNNER = APP + ".test/androidx.test.runner.AndroidJUnitRunner"
REMOTE = "/sdcard/Download/InfoSET-native-preview"
BASE = SPEC["base"]


def command(args, timeout=20, check=True):
    return subprocess.run(args, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          timeout=timeout, check=check)


def adb(*args, timeout=20, check=True):
    return command(["adb", *args], timeout=timeout, check=check)


def secure(text):
    text = re.sub(r'(?i)(authorization[":=\s]+(?:bearer\s+)?)[^\s,;"]+', r'\1[REDACTED]', text)
    text = re.sub(r'(?i)(api[_-]?key[":=\s]+)[^\s,;"]+', r'\1[REDACTED]', text)
    return re.sub(r'sk-[A-Za-z0-9_-]{12,}', '[REDACTED]', text)


def diagnostic(out):
    streams = [
        ["logcat", "-b", "crash", "-d", "-t", "240", "-v", "threadtime"],
        ["logcat", "-b", "main", "-b", "system", "-d", "-t", "1600", "-v", "threadtime",
         "AndroidRuntime:E", "TestRunner:E", "DotMemoryPreview:I", "ActivityManager:W", "ActivityTaskManager:W", "libc:F", "DEBUG:F", "*:S"],
        ["logcat", "-b", "events", "-d", "-t", "1200", "-v", "threadtime",
         "am_crash:I", "am_proc_died:I", "am_kill:I", "am_anr:I", "*:S"],
    ]
    with out.open("w", encoding="utf-8") as handle:
        for args, limit in zip(streams, [240, 250, 100]):
            try:
                lines = adb(*args, check=False).stdout.splitlines()[-limit:]
                handle.write(secure("\n".join(lines)) + "\n\n")
            except (subprocess.TimeoutExpired, OSError) as exc:
                handle.write("Diagnostic unavailable: " + str(exc) + "\n")


def sha256(path):
    dig = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1 << 20), b""):
            dig.update(chunk)
    return dig.hexdigest()


def inspect_video(path):
    r = command(["ffprobe", "-v", "error", "-select_streams", "v:0",
                 "-show_entries", "format=duration:stream=width,height,codec_name",
                 "-of", "json", str(path)], timeout=20)
    info = json.loads(r.stdout)
    duration = float(info["format"]["duration"])
    video = info["streams"][0]
    if duration <= 0.15 or duration > 181 or video["width"] <= 0 or video["height"] <= 0:
        raise ValueError("invalid recording")
    # Validate that a frame can actually decode; not merely an MP4 container.
    command(["ffmpeg", "-v", "error", "-i", str(path), "-frames:v", "1", "-f", "null", "-"], timeout=25)
    return {"file": path.name, "seconds": round(duration, 2), "width": video["width"],
            "height": video["height"], "bytes": path.stat().st_size, "sha256": sha256(path)}


def alive(pid):
    return adb("shell", f"kill -0 {pid}", check=False).returncode == 0


def start_recorder(chapter, part):
    remote = f"/sdcard/Download/dot-walkthrough-{chapter}-{part}.mp4"
    cmd = (f"screenrecord --size 720x1560 --bit-rate 3600000 --time-limit 145 {remote} "
           ">/dev/null 2>&1 </dev/null & echo $!")
    pid = adb("shell", cmd).stdout.strip()
    if not pid.isdecimal():
        raise RuntimeError("screenrecord did not supply a PID")
    return int(pid), remote


def finish_recorder(recorder, chapter, part, out):
    pid, remote = recorder
    adb("shell", f"kill -2 {pid}", check=False)
    for _ in range(30):
        if not alive(pid):
            break
        time.sleep(.25)
    else:
        raise RuntimeError("screenrecord did not close its file")
    temporary = out / f".raw-{part:02d}.mp4"
    final = out / f"{chapter}-{part:02d}-真实操作.mp4"
    adb("pull", remote, str(temporary), timeout=90)
    try:
        # Lossless H.264 remux, making the start of the clip playable on phones.
        command(["ffmpeg", "-v", "error", "-y", "-i", str(temporary),
                 "-map", "0:v:0", "-c", "copy", "-movflags", "+faststart", str(final)], timeout=60)
        return inspect_video(final)
    except Exception:
        final.unlink(missing_ok=True)
        raise
    finally:
        temporary.unlink(missing_ok=True)
        adb("shell", "rm", "-f", remote, check=False)


def fixture_only():
    if os.environ.get("GITHUB_ACTIONS") != "true":
        raise RuntimeError("This capture only runs on the GitHub synthetic AVD.")
    if not any(adb("shell", "getprop", key, check=False).stdout.strip() == "1"
               for key in ("ro.kernel.qemu", "ro.boot.qemu")):
        raise RuntimeError("Refusing to use a non-emulator device.")
    argv = adb("devices").stdout.splitlines()
    devices = [x for x in argv if re.match(r"emulator-\d+\tdevice$", x)]
    if len(devices) != 1:
        raise RuntimeError("Expected precisely one synthetic emulator.")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard", check=False)
    adb("shell", "wm", "size", "720x1560")
    adb("shell", "wm", "density", "280")
    adb("shell", "settings", "put", "system", "screen_off_timeout", "1800000")
    for setting in ("animator_duration_scale", "window_animation_scale", "transition_animation_scale"):
        adb("shell", "settings", "put", "global", setting, "1")
    # The preview has no real credentials and never calls inference. Disable
    # mobile/Wi-Fi connectivity too; localhost-only synthetic fixtures remain local.
    adb("shell", "svc", "wifi", "disable", check=False)
    adb("shell", "svc", "data", "disable", check=False)
    adb("shell", "cmd", "connectivity", "airplane-mode", "enable", check=False)


def install():
    apks = sorted(Path("build/walkthrough-apks").rglob("*.apk"))
    debug = [p for p in apks if "androidTest" not in p.name and "x86_64" in p.name]
    test = [p for p in apks if "androidTest" in p.name]
    if len(debug) != 1 or len(test) != 1:
        raise RuntimeError("Unexpected debug APK outputs: " + str(apks))
    for apk in debug + test:
        adb("install", "-t", "-r", str(apk), timeout=120)


def screen_image(filename, label, n, out, optional):
    target = out / f"{n:02d}-{label.replace('/', '／')}.png"
    r = adb("pull", f"{REMOTE}/{filename}", str(target), timeout=25, check=False)
    if r.returncode or not target.is_file():
        return {"expected": filename, "label": label, "missing": True, "optional": optional}
    with target.open("rb") as stream:
        header = stream.read(24)
    if len(header) != 24 or header[:8] != b"\x89PNG\r\n\x1a\n":
        target.unlink(missing_ok=True)
        return {"expected": filename, "label": label, "missing": True, "optional": optional}
    width, height = struct.unpack(">II", header[16:24])
    if os.environ.get("ATLAS_VARIANT"):
        pixels = subprocess.check_output(["ffmpeg", "-v", "error", "-i", str(target), "-vf",
            "crop=iw:ih*0.82:0:ih*0.08,scale=180:320", "-pix_fmt", "rgb24", "-f", "rawvideo", "-"], timeout=20)
        import statistics
        light = [(r*3+g*6+b)//10 for r,g,b in zip(pixels[::3], pixels[1::3], pixels[2::3])]
        if statistics.pstdev(light) < 4 or max(light) - min(light) < 45:
            raise ValueError("empty or illegible frame: " + filename)
        if filename == "dot-habitat-01-atelier.png":
            warm = sum(r > b+20 and r > g+5 and g > b for r,g,b in zip(pixels[::3], pixels[1::3], pixels[2::3]))
            if warm < 330:
                raise ValueError("atelier warm desk absent")
    return {"file": target.name, "expected": filename, "label": label,
            "width": width, "height": height, "bytes": target.stat().st_size,
            "sha256": sha256(target), "optional": optional}


def keep_gesture_clip(out, videos, starts, marker, target_name="gesture.mp4", cleanup=True):
    # Screenshot mtimes and recorder launch times come from the same Android clock.
    target = out / target_name
    try:
        frame = int(adb("shell", "stat", "-c", "%Y", f"{REMOTE}/{marker}.png").stdout.strip())
        for video in reversed(videos):
            offset = frame - starts[video["file"]]
            if 0 <= offset <= video["seconds"] + 2:
                command(["ffmpeg", "-v", "error", "-y", "-ss", str(max(0, offset - 7)),
                         "-i", str(out / video["file"]), "-t", "9", "-an", "-c:v", "libx264",
                         "-preset", "veryfast", "-crf", "18", "-movflags", "+faststart", str(target)], timeout=60)
                return [{**inspect_video(target), "anchor": marker}]
        raise ValueError("No video spans gesture " + marker)
    except Exception:
        target.unlink(missing_ok=True)
        raise
    finally:
        if cleanup:
            for video in videos:
                (out / video["file"]).unlink(missing_ok=True)


def capture(chapter, root, revision):
    out = root / chapter["id"]
    out.mkdir(parents=True, exist_ok=True)
    result = {**chapter, "base": BASE, "commit": revision, "images_done": [], "videos": [],
              "status": "未执行", "diagnostic_errors": []}
    recorder = None
    proc = None
    part = 1
    starts = {}
    def begin(part):
        if chapter.get("clip"):
            starts[f"{chapter['id']}-{part:02d}-真实操作.mp4"] = int(adb("shell", "date", "+%s").stdout.strip())
        return start_recorder(chapter["id"], part)
    nav_package = None
    restore_nav = None
    start = time.monotonic()
    rawlog = out / ".raw-test.txt"
    try:
        # Every method gets a fresh debug application instance and synthetic
        # database; do NOT clear any non-debug package.
        adb("shell", "pm", "clear", APP, timeout=30)
        if chapter.get("nav_mode"):
            prefix = "com.android.internal.systemui.navbar."
            nav_package = prefix + chapter["nav_mode"]
            old = adb("shell", "cmd", "overlay", "list", "--user", "0").stdout
            prior = re.search(r"^\[x\] (" + re.escape(prefix) + r"\S+)$", old, re.M)
            restore_nav = prior.group(1) if prior else None
            assert re.search(r"^\[[ x]\] " + re.escape(nav_package) + r"$", old, re.M), "Expected native navigation overlay unavailable"
            if restore_nav != nav_package:
                adb("shell", "cmd", "overlay", "enable-exclusive", "--user", "0", "--category", nav_package)
                time.sleep(2)
            active = adb("shell", "cmd", "overlay", "list", "--user", "0").stdout
            assert re.search(r"^\[x\] " + re.escape(nav_package) + r"$", active, re.M), "Navigation overlay did not activate"
            result["navigation_overlay"] = nav_package
        # Public Downloads can survive pm clear. Never reuse stale expected
        # images from a prior chapter, first failed attempt or retry.
        expected = set(chapter["images"]) | set(chapter["optional"])
        if chapter.get("clip"):
            expected.add(chapter["clip"] + ".png")
        for filename in sorted(expected):
            if not re.fullmatch(r"[A-Za-z0-9_-]+\.png", filename):
                raise ValueError("Unexpected screenshot filename: " + filename)
            adb("shell", "rm", "-f", f"{REMOTE}/{filename}")
        adb("shell", "wm", "size", "720x1560")
        compact = chapter["id"] == "28-compact"
        adb("shell", "wm", "density", "360" if compact else "280")
        adb("shell", "settings", "put", "system", "font_scale", "2.0" if compact else "1.0")
        if compact:
            time.sleep(2)
        recorder = begin(part) if chapter.get("record", True) else None
        time.sleep(.8)
        with rawlog.open("w", encoding="utf-8") as sink:
            proc = subprocess.Popen(
                ["adb", "shell", "am", "instrument", "-w", "-e", "class", chapter["method"],
                 "-e", "captureSoftwareHome", "true", "-e", "captureAtlas", "true",
                 "-e", "atlasVariant", os.environ.get("ATLAS_VARIANT", "after"),
                 "-e", "atlasFollowup", os.environ.get("ATLAS_FOLLOWUP", "0"),
                 "-e", "atlas1249", os.environ.get("ATLAS_1249", "0"),
                 "-e", "captureWalkthrough", "true", "-e", "deliveryPhase", "both", RUNNER],
                stdout=sink, stderr=subprocess.STDOUT, text=True)
            end = time.monotonic() + 415
            while proc.poll() is None and time.monotonic() < end:
                if recorder and not alive(recorder[0]):
                    try:
                        result["videos"].append(finish_recorder(recorder, chapter["id"], part, out))
                    except Exception as exc:
                        result["diagnostic_errors"].append(f"segment {part}: {exc}")
                    part += 1
                    recorder = None
                    if part <= 3:
                        recorder = begin(part)
                    else:
                        result["diagnostic_errors"].append("Exceeded three 145-second recording segments")
                time.sleep(1)
            if proc.poll() is None:
                result["diagnostic_errors"].append("instrumentation exceeded 415 seconds")
                proc.terminate()
                try:
                    proc.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    proc.kill()
                    proc.wait()
                adb("shell", "am", "force-stop", APP, check=False)
                result["adb_exit"] = 124
            else:
                result["adb_exit"] = proc.returncode
        if recorder:
            time.sleep(.4)
            try:
                result["videos"].append(finish_recorder(recorder, chapter["id"], part, out))
            except Exception as exc:
                result["diagnostic_errors"].append(f"segment {part}: {exc}")
            recorder = None
    except Exception as exc:
        result["diagnostic_errors"].append(str(exc))
        if proc and proc.poll() is None:
            proc.terminate()
        result["adb_exit"] = 1
    finally:
        if recorder:
            try:
                result["videos"].append(finish_recorder(recorder, chapter["id"], part, out))
            except Exception as exc:
                result["diagnostic_errors"].append(f"finalize segment: {exc}")
        output = rawlog.read_text(encoding="utf-8", errors="replace") if rawlog.exists() else ""
        rawlog.unlink(missing_ok=True)
        (out / "真实测试记录.txt").write_text(secure(output), encoding="utf-8")
        passed = result.get("adb_exit") == 0 and bool(re.search(r"^OK \([1-9]\d* tests?\)", output, re.M)) and not re.search(
            r"^(INSTRUMENTATION_FAILED:|INSTRUMENTATION_RESULT: shortMsg=|INSTRUMENTATION_CODE: 0\s*$|FAILURES!!!)", output, re.M)
        result["test_passed"] = passed
        for n, (filename, label) in enumerate({**chapter["images"], **chapter["optional"]}.items(), 1):
            try:
                shot = screen_image(filename, label, n, out, filename in chapter["optional"])
            except Exception as exc:
                shot = {"expected": filename, "label": label, "missing": True, "optional": filename in chapter["optional"]}
                result["diagnostic_errors"].append(f"{filename}: {exc}")
            result["images_done"].append(shot)
        if chapter["id"] == "22-action-receipts":
            frames = {shot["expected"]: shot.get("sha256") for shot in result["images_done"]}
            if frames.get("dot-chat-53-success.png") and frames.get("dot-chat-53-held.png") == frames["dot-chat-53-success.png"]:
                result["diagnostic_errors"].append("held screenshot equals the resting screenshot; pressed frame not verified")
        if chapter.get("clip"):
            raw, result["videos"] = result["videos"], []
            markers = chapter.get("clip_markers", [chapter["clip"]])
            try:
                for i, marker in enumerate(markers):
                    name = "gesture.mp4" if len(markers) == 1 else f"gesture-{i+1}.mp4"
                    result["videos"].extend(keep_gesture_clip(out, raw, starts, marker, name, cleanup=False))
            except Exception as exc:
                result["diagnostic_errors"].append(str(exc))
            finally:
                for video in raw:
                    (out / video["file"]).unlink(missing_ok=True)
        if restore_nav and restore_nav != nav_package:
            adb("shell", "cmd", "overlay", "enable-exclusive", "--user", "0", "--category", restore_nav, check=False)
        if not passed or result["diagnostic_errors"]:
            diagnostic(out / "失败诊断.txt")
        mandatory_missing = any(x.get("missing") and not x["optional"] for x in result["images_done"])
        result["status"] = "已采集，测试通过" if passed and (result["videos"] or not chapter.get("record", True)) and not mandatory_missing and not result["diagnostic_errors"] else "有缺项或测试未通过"
        result["wall_seconds"] = round(time.monotonic() - start, 2)
        (out / "证据.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    return result


def retry_system_launcher(chapter, root, revision, result):
    """One genuine retake after a proven external Quickstep input blocker.
    The guard in fixture_only() already restricts this to the synthetic CI AVD.
    Keep the complete failed attempt; never retry an ordinary app assertion.
    """
    if not os.environ.get("ATLAS_VARIANT") or result["test_passed"]:
        return result
    if os.environ.get("GITHUB_ACTIONS") != "true" or not any(
            adb("shell", "getprop", key, check=False).stdout.strip() == "1"
            for key in ("ro.kernel.qemu", "ro.boot.qemu")):
        return result
    out = root / chapter["id"]
    raw = (out / "真实测试记录.txt").read_text(encoding="utf-8")
    if not re.search(r"Tests run: 1,\s+Failures: 1", raw):
        return result
    if not re.search(r"Targeted input event injection .* was not directed at a window owned by uid|Atlas system launcher ANR overlay", raw):
        return result
    events = adb("logcat", "-b", "events", "-d", "-t", "1200", "-v", "threadtime",
                 "am_anr:I", "*:S", check=False).stdout
    windows = adb("shell", "dumpsys", "-t", "5", "window", "windows", check=False).stdout
    pattern = r"Application Not Responding.*com\.android\.launcher3|com\.android\.launcher3.*Application Not Responding|Quickstep isn.t responding"
    if not re.search(r"am_anr.*com\.android\.launcher3.*Input dispatching timed out", events):
        return result
    if not re.search(pattern, windows, re.I):
        return result
    (out / "系统ANR证据.txt").write_text(secure(events + "\n" + "\n".join(
        line for line in windows.splitlines() if re.search(pattern, line, re.I))), encoding="utf-8")
    print("Stock Quickstep ANR overlay confirmed; retake chapter once:", chapter["id"], flush=True)
    adb("shell", "am", "force-stop", "com.android.launcher3")
    for _ in range(10):
        windows = adb("shell", "dumpsys", "-t", "5", "window", "windows").stdout
        if not re.search(pattern, windows, re.I):
            break
        time.sleep(1)
    else:
        print("Stock launcher ANR modal did not disappear; chapter remains failed.", flush=True)
        return result
    first = root / (chapter["id"] + "-first-failed")
    out.rename(first)
    try:
        retake = capture(chapter, root, revision)
    finally:
        out.mkdir(parents=True, exist_ok=True)
        first.rename(out / "首次系统故障")
    retake["retry"] = {
        "reason": "confirmed synthetic Quickstep input ANR; complete capture repeated once",
        "prior_attempt": "首次系统故障/证据.json",
    }
    (out / "证据.json").write_text(json.dumps(retake, ensure_ascii=False, indent=2), encoding="utf-8")
    return retake


def esc(value):
    return html.escape(str(value), quote=True)


def write_index(root, chapters, title):
    cards = []
    count = 0
    length = 0
    for chapter, prefix in chapters:
        errors = ""
        record = chapter
        images = []
        videos = []
        for shot in record.get("images_done", []):
            if shot.get("missing"):
                images.append(f'<p class="missing">{esc(shot["label"])}：{"条件未满足或未拍" if shot["optional"] else "未取得"}。</p>')
            else:
                count += 1
                src = esc(prefix + "/" + shot["file"])
                label = esc(shot["label"])
                images.append(f'<figure><a href="{src}"><img loading="lazy" src="{src}" alt="{label}"></a><figcaption>{label}</figcaption></figure>')
        if not record.get("images_done"):
            images = ["<p class=missing>此章无实际截图。</p>"]
        for clip in record.get("videos", []):
            length += clip["seconds"]
            src = esc(prefix + "/" + clip["file"])
            videos.append(f'<video controls playsinline preload="metadata" src="{src}"></video><p><a href="{src}">下载本段 MP4</a> · {clip["seconds"]:.2f} 秒 · {clip["width"]}×{clip["height"]}</p>')
        if not videos:
            videos = ["<p class=missing>此章无经验证的 MP4。</p>"]
        if record.get("diagnostic_errors"):
            errors = "<p class=missing>" + esc("; ".join(record["diagnostic_errors"])) + "</p>"
        level = "完整应用真实入口" if chapter["level"] == "route" else "真实生产组件直入（不是完整页面导航）"
        log = f'<a href="{esc(prefix + "/真实测试记录.txt")}">测试记录</a> · <a href="{esc(prefix + "/证据.json")}">源与证据</a>' if record.get("test_passed") is not None else ""
        cards.append(f'''<section id="{esc(chapter["id"])}"><h2>{esc(chapter["id"])} · {esc(chapter["title"])}</h2>
<p><b>{esc(chapter["status"])}</b> · {level}</p><p>{esc(chapter["entry"])} · {esc(chapter["ids"])}</p>
<p>{esc(chapter["note"])} {log}</p>{errors}<div class="videos">{"".join(videos)}</div>
<div class="grid">{"".join(images)}</div></section>''')
    gaps = "".join("<li><b>" + esc(code + " " + label) + "</b>：" + esc(note) + "</li>" for code, label, note in SPEC["gaps"])
    toc = "".join(f'<li><a href="#{esc(ch["id"])}">{esc(ch["title"])}</a></li>' for ch, _ in chapters)
    html_doc = f'''<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>{esc(title)}</title><style>body{{margin:0 auto;max-width:1200px;background:#edf2f7;color:#203347;font:16px/1.65 system-ui,sans-serif;padding:20px}}section{{background:white;border-radius:18px;padding:18px;margin:20px 0}}h1,h2{{line-height:1.25}}a{{color:#1769a1}}.grid{{display:grid;grid-template-columns:repeat(auto-fit,minmax(155px,1fr));gap:14px}}figure{{margin:0}}img{{display:block;width:100%;height:auto;border-radius:9px;box-shadow:0 4px 16px #20334722}}figcaption{{font-size:.94em;margin-top:.35em}}video{{width:min(100%,360px);max-height:75vh;background:#10151f;border-radius:12px}}.missing{{color:#ac4838}}code{{overflow-wrap:anywhere}}.videos{{display:flex;gap:12px;flex-wrap:wrap;align-items:end}}ol{{columns:2}}@media(max-width:550px){{ol{{columns:1}}body{{padding:10px}}}}</style>
<body><h1>{esc(title)}</h1><p>实际抽取 {count} 张截图 · 经解码核验 MP4 合计 {length:.1f} 秒（首尾和加载时长保留）</p>
<p>Android 35 GitHub Actions 合成数据模拟器，720×1560 竖屏；非 vivo 真机。设计源 <code>{BASE}</code>（P22 独立美化线），不是新发布 APK。本结果不安装、不签名；只录真实页面、实际生产组件及测试操作。每段最多145秒，长章连续分段，存在短暂分段间隙。</p>
<p><a href="{esc(SPEC["atlas"])}">同设计 SHA 的 Atlas #9 独立比较（另含星图/波纹/栖所/光学，区分真实路由与真实组件）</a> · <a href="{esc(SPEC["functionalContract"])}">功能总表</a></p><ol>{toc}</ol>
{"".join(cards)}<section><h2>未覆盖或仅部分覆盖：不得视为完成</h2><ul>{gaps}</ul></section>
<p>测试失败或录屏缺失时保留已取得的真图，不用静态设计稿替代。完整真机体验与签名发行仍需严格红绿。</p></body></html>'''
    root.mkdir(exist_ok=True, parents=True)
    (root / "index.html").write_text(html_doc, encoding="utf-8")
    (root / "预览清单.txt").write_text(f"{title}\n{count} 张实际截图，{length:.1f} 秒实际录屏\n" +
        "\n".join(f"{c['id']} {c['title']}：{c['status']}" for c, _ in chapters) +
        "\n\n未覆盖：\n" + "\n".join(f"{a} {b}: {c}" for a, b, c in SPEC["gaps"]), encoding="utf-8")


def report(root, selected):
    chapters = []
    for ch in selected:
        groupdir = root / ("dot-walkthrough-part-" + ch["group"])
        rel = groupdir.name + "/" + ch["id"]
        evidence = root / rel / "证据.json"
        if evidence.exists():
            record = json.loads(evidence.read_text(encoding="utf-8"))
        else:
            record = {**ch, "status": "未取得证据（构建/模拟器/章节未执行）"}
        chapters.append((record, rel))
    write_index(root, chapters, "InfoSET 真实界面与操作 · " + ("完整分章预览" if len(selected) == len(SPEC["chapters"]) else "本轮补拍"))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("group", choices=["memory", "chat", "life", "settings", "report"])
    parser.add_argument("--out", type=Path, default=Path("build/walkthrough"))
    parser.add_argument("--only", default="all", help="all or comma-separated exact chapter IDs")
    args = parser.parse_args()
    known = {x["id"] for x in SPEC["chapters"]}
    ids = known if args.only == "all" else {x.strip() for x in args.only.split(",") if x.strip()}
    if not ids or ids - known:
        parser.error("Unknown or empty chapter selection: " + str(ids - known))
    selected = [x for x in SPEC["chapters"] if x["id"] in ids]
    if args.group == "report":
        report(args.out, selected)
        return
    root = args.out / args.group
    root.mkdir(parents=True, exist_ok=True)
    revision = os.environ.get("ATLAS_SOURCE") or command(["git", "rev-parse", "HEAD"]).stdout.strip()
    selected = [x for x in selected if x["group"] == args.group]
    if not selected:
        parser.error("No selected chapters in group " + args.group)
    results = []
    try:
        fixture_only()
        install()
        for ch in selected:
            print("Starting", ch["id"], ch["method"], flush=True)
            result = capture(ch, root, revision)
            result = retry_system_launcher(ch, root, revision, result)
            results.append(result)
            print(ch["id"], result["status"], flush=True)
    except Exception as exc:
        print("Capture group failed:", exc, file=sys.stderr)
    finally:
        done = {x["id"]: x for x in results}
        rows = [(done.get(ch["id"], {**ch, "status": "未取得证据（章节未执行）"}), ch["id"]) for ch in selected]
        write_index(root, rows, "InfoSET · " + args.group + " · 实录")
    if len(results) != len(selected) or any(x["status"] != "已采集，测试通过" for x in results):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
