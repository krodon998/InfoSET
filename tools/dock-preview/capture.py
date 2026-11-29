"""Exercise only the standalone fixture on the newly booted Android emulator."""
import io
import re
import subprocess
import time
import traceback
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw

OUT = Path("dock-results")
PACKAGE = "dev.infosetlab.dockprobe"
ACTIVITY = "sample.dock.DockLabActivity"


def command(*args, timeout=30):
    return subprocess.check_output(args, timeout=timeout)


def changed_fraction(first, second):
    bands = ImageChops.difference(first, second).split()
    strongest = ImageChops.lighter(ImageChops.lighter(bands[0], bands[1]), bands[2])
    return sum(strongest.histogram()[12:]) / (first.width * first.height)


def verify(a, b, restored, bounds):
    if a.size != b.size or a.size != restored.size:
        raise ValueError("Screen geometry changed")
    x1, y1, x2, y2 = bounds
    if not (0 <= x1 < x2 <= a.width and 0 <= y1 < y2 <= a.height):
        raise ValueError("Invalid Dock bounds")
    a, b, restored = [frame.crop(bounds) for frame in (a, b, restored)]
    difference = changed_fraction(a, b)
    drift = changed_fraction(a, restored)
    print(f"Dock bounds={bounds}, A/B difference={difference:.4f}, A/restore drift={drift:.4f}", flush=True)
    if difference < 0.02 or drift > 0.005:
        raise ValueError("Dock pixel comparison failed")


ENTRY_LABELS = ("聊天", "记忆", "信箱", "设置", "应用抽屉")


def box_of(item):
    return tuple(map(int, re.findall(r"-?\d+", item.attrib["bounds"])))


def check_slots(nodes, bounds, expected, density):
    left, top, right, bottom = bounds
    buttons = [n for n in nodes if n.get("package") == PACKAGE and n.get("content-desc") in ENTRY_LABELS]
    buttons.sort(key=lambda n: box_of(n)[0])
    if [n.get("content-desc") for n in buttons] != list(expected):
        raise ValueError("Wrong entry order/count: " + str([n.get("content-desc") for n in buttons]))
    previous_right = left
    for i, button in enumerate(buttons):
        x1, y1, x2, y2 = box_of(button)
        target = (i + 1) / 3 if len(buttons) == 2 else (i + 0.5) / len(buttons)
        if abs((x1 + x2) / 2 - (left + target * (right - left))) > max(2, density):
            raise ValueError(f"Wrong center for {expected[i]}: {box_of(button)}")
        if (button.get("clickable") != "true" or button.get("enabled") != "true"
                or min(x2-x1, y2-y1) < 48*density
                or not (previous_right <= x1 < x2 <= right and top <= y1 < y2 <= bottom)):
            raise ValueError(
                f"Invalid touch target for {expected[i]}: {box_of(button)}, "
                f"class={button.get('class')}, clickable={button.get('clickable')}, "
                f"enabled={button.get('enabled')}, measured_px={x2-x1}x{y2-y1}, "
                f"required_px={48*density}, density={density}, dock={bounds}, "
                f"previous_right={previous_right}, count={len(buttons)}"
            )
        previous_right = x2


def save_count_sheet(crops):
    width, height = crops[0].size
    sheet = Image.new("RGB", (width + 80, height * len(crops)), "white")
    draw = ImageDraw.Draw(sheet)
    for index, crop in enumerate(crops):
        if crop.size != (width, height):
            raise ValueError("Dock crop dimensions changed")
        y = index * height
        draw.text((14, y + height // 2 - 6), f"{index+1} / 5", fill="black")
        sheet.paste(crop, (80, y))
    sheet.save(OUT / "Counts.png")


def capture():
    serials = re.findall(r"^(emulator-\d+)\s+device$", command("adb", "devices").decode(), re.M)
    if len(serials) != 1:
        raise RuntimeError(f"Expected one connected emulator, saw {serials}")
    def adb(*args):
        return command("adb", "-s", serials[0], *args)
    def shell(*args):
        return adb("shell", *args).decode().strip()
    def node(label, seconds=55, with_tree=False):
        until = time.monotonic() + seconds
        remote = "/data/local/tmp/dock-fixture.xml"
        details = "No hierarchy returned"
        while time.monotonic() < until:
            try:
                shell("rm", "-f", remote)
                dump = shell("uiautomator", "dump", remote)
                if "dumped to" not in dump:
                    details = dump
                    time.sleep(0.6)
                    continue
                root = ET.fromstring(shell("cat", remote))
                nodes = list(root.iter("node"))
                for item in nodes:
                    if item.get("package") == PACKAGE and label in (item.get("text"), item.get("content-desc")):
                        bounds = tuple(map(int, re.findall(r"\d+", item.attrib["bounds"])))
                        if len(bounds) == 4 and bounds[2] > bounds[0] and bounds[3] > bounds[1]:
                            return (bounds, nodes) if with_tree else bounds
                packages = sorted({item.get("package", "") for item in nodes})
                labels = sorted({item.get("text") or item.get("content-desc") or "" for item in nodes if item.get("package") == PACKAGE})
                details = f"Visible packages: {packages}; fixture labels: {labels}"
            except (subprocess.SubprocessError, ET.ParseError) as exc:
                details = str(exc)
            time.sleep(0.6)
        raise RuntimeError(f"Missing UI node: {label}; {details}")
    def tap(label):
        l, t, r, b = node(label)
        shell("input", "tap", str((l+r)//2), str((t+b)//2))
    def frame(label, seconds=55):
        bounds = node(label, seconds)
        time.sleep(1)
        return Image.open(io.BytesIO(adb("exec-out", "screencap", "-p"))).convert("RGB"), bounds
    if shell("getprop", "sys.boot_completed") != "1" or shell("getprop", "ro.build.version.sdk") != "35":
        raise RuntimeError("API 35 boot check failed")
    for key in ("animator_duration_scale", "transition_animation_scale", "window_animation_scale"):
        shell("settings", "put", "global", key, "1.0")
        if float(shell("settings", "get", "global", key)) != 1.0:
            raise RuntimeError("Animation scale did not apply")
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    apks = list(Path("tools/dock-preview/build/outputs/apk/debug").glob("*.apk"))
    if len(apks) != 1:
        raise RuntimeError("Expected one debug APK")
    install = adb("install", "-r", str(apks[0])).decode().strip()
    if "Success" not in install:
        raise RuntimeError("Fixture install did not succeed: " + install)
    def launch(count=5, drawer=True):
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        shell("cmd", "statusbar", "collapse")
        result = shell("am", "start", "-W", "-S", "-n", PACKAGE + "/" + ACTIVITY,
                       "--ei", "count", str(count), "--ez", "drawer", str(drawer).lower())
        print(result, flush=True)
        if "Status: ok" not in result:
            raise RuntimeError("Fixture launch failed: " + result)
    launch()
    try:
        a, bounds = frame("Dock solid", seconds=30)
    except RuntimeError as exc:
        print(f"Retrying initial launch once: {exc}", flush=True)
        launch()
        try:
            a, bounds = frame("Dock solid", seconds=55)
        except RuntimeError:
            crash = shell("logcat", "-b", "crash", "-d", "-t", "120")
            (OUT / "emulator-crash.log").write_text(crash, encoding="utf-8")
            raise
    tap("B 折射")
    b, other = frame("Dock Haze")
    tap("A 实色")
    restored, last = frame("Dock solid")
    if bounds != other or bounds != last:
        raise RuntimeError("Dock moved")
    verify(a, b, restored, bounds)
    densities = re.findall(r"(?:Physical|Override) density:\s*(\d+)", shell("wm", "density"))
    if not densities:
        raise RuntimeError("Cannot read display density")
    density = int(densities[-1]) / 160
    print(f"Effective wm density: {densities[-1]} dpi ({density} px/dp)", flush=True)
    crops = []
    for count in range(1, 6):
        launch(count)
        tap("B 折射")
        box, nodes = node("Dock Haze", with_tree=True)
        expected = ENTRY_LABELS[:count-1] + ("应用抽屉",)
        check_slots(nodes, box, expected, density)
        image, settled = frame("Dock Haze")
        if settled != box:
            raise ValueError("Dock moved before capture")
        crops.append(image.crop(box))
        for label in (expected if count == 5 else ("应用抽屉",)):
            tap(label)
            node("已打开 " + label)
    launch(4, drawer=False)
    box, nodes = node("Dock solid", with_tree=True)
    check_slots(nodes, box, ENTRY_LABELS[:4], density)
    save_count_sheet(crops)
    a.save(OUT / "A.png")
    b.save(OUT / "B.png")


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    try:
        capture()
    except Exception:
        (OUT / "capture.log").write_text(traceback.format_exc(), encoding="utf-8")
        raise
