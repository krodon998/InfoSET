"""Exercise only the standalone fixture on the newly booted Android emulator."""
import io
import re
import subprocess
import time
import traceback
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image, ImageChops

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


def capture():
    serials = re.findall(r"^(emulator-\d+)\s+device$", command("adb", "devices").decode(), re.M)
    if len(serials) != 1:
        raise RuntimeError(f"Expected one connected emulator, saw {serials}")
    def adb(*args):
        return command("adb", "-s", serials[0], *args)
    def shell(*args):
        return adb("shell", *args).decode().strip()
    def node(label):
        until = time.monotonic() + 35
        while time.monotonic() < until:
            shell("uiautomator", "dump", "/data/local/tmp/dock-fixture.xml")
            root = ET.fromstring(shell("cat", "/data/local/tmp/dock-fixture.xml"))
            for item in root.iter("node"):
                if item.get("package") == PACKAGE and label in (item.get("text"), item.get("content-desc")):
                    return tuple(map(int, re.findall(r"\d+", item.attrib["bounds"])))
            time.sleep(0.4)
        raise RuntimeError("Missing UI node: " + label)
    def tap(label):
        l, t, r, b = node(label)
        shell("input", "tap", str((l+r)//2), str((t+b)//2))
    def frame(label):
        bounds = node(label)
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
    adb("install", "-r", str(apks[0]))
    shell("am", "start", "-W", "-n", PACKAGE + "/" + ACTIVITY)
    a, bounds = frame("Dock solid")
    tap("B 折射")
    b, other = frame("Dock Haze")
    tap("A 实色")
    restored, last = frame("Dock solid")
    if bounds != other or bounds != last:
        raise RuntimeError("Dock moved")
    verify(a, b, restored, bounds)
    a.save(OUT / "A.png")
    b.save(OUT / "B.png")


if __name__ == "__main__":
    OUT.mkdir(exist_ok=True)
    try:
        capture()
    except Exception:
        (OUT / "capture.log").write_text(traceback.format_exc(), encoding="utf-8")
        raise
