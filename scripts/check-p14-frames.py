"""Collect P14 from the debug test process and verify actual rendered pixels offline or on CI."""
import argparse
import hashlib
import json
import os
import subprocess
from pathlib import Path


def names(prefix, suffixes):
    return [prefix + suffix for suffix in suffixes.split()]


STAR = names("P9-", "high-core-bulge new-high-core-pinned dormant white-dwarf accretion-disk binary multi-membership-companion")
SKY = names("P14-sky-", "0 100 1000 5000 orbit")
SEARCH = names("P14-search-", "empty miss hits alias")
DOSSIER = ["P14-dossier", "P14-dossier-open"]
TRANSITIONS = [
    names(f"P14-{object_name}-{direction}-", "start mid end")
    for object_name in ("atlas", "specimen") for direction in ("forward", "return")
]
# The current archive journey deliberately excludes the retired recent/proposal/history
# controls and captures the important filter. Keep the contract exact for the current UI.
FILTERS = names("P14-filter-", "by-galaxy drifting dormant review-galaxies archived-galaxies important")
ARCHIVE = names("P14-archive-", "day night 200 160 hits miss selection")
DETAIL = names("P14-detail-", "day night markdown long end")
CONTRACT = {
    "Sky": SKY + STAR + SEARCH + DOSSIER,
    "Continuity": [name for phases in TRANSITIONS for name in phases],
    "Archive": FILTERS + ARCHIVE + DETAIL + names("P14-", "review why why-folded"),
    "Governance": names("P14-", "ledger change change-facts undo-direct undo-cascade undo-manual "
                        "proposal proposal-error conflict conflict-large conflict-facts"),
    "Phenomena": names("P14-", "nebula-one nebula-info nebula-four nebula-fallback nebula-low "
                       "events events-log event event-facts"),
}
# These come from the original application journeys, independent of the component tests.
DEVICE = {
    "Sky": names("P9-", "focused-host markdown-atom long-detail edit-screen optimistic-conflict galaxy-card-read-only"),
    "Continuity": names("P8-", "overview current-focus focused atom-detail returned-overview"),
    # The management journey verifies the former manual lock/merge/split controls are
    # absent and captures the three remaining open/edit/archive surfaces.
    "Governance": names("P11-manage-", "open edit archived"),
    "Archive": names("P10-", "archive-multi-membership review-read-only search detail locate"),
}
DISTINCT = {
    "Sky": [STAR + DEVICE["Sky"], SKY, SEARCH, DOSSIER],
    "Continuity": TRANSITIONS + [DEVICE["Continuity"][:-1]],
    "Archive": [FILTERS, ARCHIVE, DETAIL, DEVICE["Archive"], ["P14-review", "P14-archive-day"], ["P14-why", "P14-why-folded"]],
    "Governance": [CONTRACT["Governance"], DEVICE["Governance"]],
    # A device without working AGSL may draw the same fallback as the explicit no-shader case.
    "Phenomena": [[name for name in CONTRACT["Phenomena"] if name != "P14-nebula-four"]],
}
IDLE = {"Phenomena": "nebula-low", "Continuity": "specimen-return"}


def check(ok, message):
    if not ok:
        raise ValueError(message)


def filename(name):
    return f"InfoSET-Memory-{name}.png"


def pull(remote, local):
    data = subprocess.check_output(
        ["adb", "exec-out", "run-as", "com.infoset.app.debug", "cat", "cache/p14-frames/" + remote],
        timeout=15,
    )
    local.write_bytes(data)


def instrument(group, root):
    cls = f"me.rerere.rikkahub.ui.software.MemoryUniverseP14{group}Test"
    result = subprocess.run([
        "timeout", "--kill-after=10s", "5m", "adb", "shell", "am", "instrument", "-w", "-r",
        "-e", "class", cls + "#capture", "-e", "captureSoftwareHome", "true",
        "com.infoset.app.debug.test/androidx.test.runner.AndroidJUnitRunner",
    ], stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    (root / "p14-instrumentation.txt").write_bytes(result.stdout)
    output = result.stdout.decode(errors="replace")
    fields, events = {}, []
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            key, _, value = line.removeprefix("INSTRUMENTATION_STATUS: ").partition("=")
            fields[key] = value
        if line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            if fields.get("class") == cls and fields.get("test") == "capture":
                events.append(int(line.rsplit(":", 1)[1]))
            fields = {}
    passed = (result.returncode == 0 and events == [1, 0] and "OK (1 test)" in output
              and "INSTRUMENTATION_CODE: -1" in output)
    if not passed:
        print(output[-5000:])
    # Preserve all completed frames even when the last assertion failed.
    manifest = root / "p14-frames.jsonl"
    pull("frames.jsonl", manifest)
    if group in IDLE:
        pull("idle.txt", root / "p14-idle.txt")
    for line in manifest.read_text().splitlines():
        row = json.loads(line)
        check(row["name"] in CONTRACT[group], "Unexpected P14 capture name")
        image = filename(row["name"])
        pull(image, root / image)
    check(passed, f"{cls}#capture returned {result.returncode} / events {events}")


def pixels(root, frame_names):
    files = [root / filename(name) for name in frame_names]
    for f in files:
        with f.open("rb") as stream:
            check(stream.read(8) == b"\x89PNG\r\n\x1a\n", f"Missing PNG header: {f}")
    command = ["java", "-Djava.awt.headless=true", str(Path(__file__).with_name("P14Pixels.java")), *map(str, files)]
    result = {}
    for line in subprocess.check_output(command, text=True, timeout=100).splitlines():
        file, width, height, inset, digest = line.split()
        result[file] = dict(widthPx=int(width), heightPx=int(height), excludedSystemRowsPerEdge=int(inset),
                            pixelSha256=digest, sha256=hashlib.sha256((root / file).read_bytes()).hexdigest())
    return {name: result[filename(name)] for name in frame_names}


def distinct(group, images):
    duplicates = []
    for sequence in DISTINCT[group]:
        seen = {}
        for name in sequence:
            first = seen.setdefault(images[name]["pixelSha256"], name)
            if first != name:
                duplicates.append(f"{first} = {name}")
    check(not duplicates, "Repeated rendered content: " + ", ".join(duplicates))


def validate(row, image):
    name = row["name"]
    width, height = image["widthPx"], image["heightPx"]
    check((width, height) == (row["widthPx"], row["heightPx"]), f"PNG dimensions changed: {name}")
    if not row["dialog"]:
        check((width, height) == (1.5 * row["widthDp"], 1.5 * row["heightDp"]), f"Clipped surface: {name}")
    if row["target"]:
        left, top, right, bottom = row["boundsPx"]
        check(-1 <= left < right <= width + 1 and -1 <= top < bottom <= height + 1, f"Target bounds: {row}")
    if row["noShader"]:
        check(row["nebulaShaderBrushes"] == 0, f"Shader used during fallback: {name}")
    if name in STAR:
        check(row["target"].startswith("memory.universe.semantic.atom/"), f"Missing star identity: {name}")
        check(left <= width / 2 <= right and top <= height / 2 <= bottom, f"Off-center star: {name}")
    for sequence in TRANSITIONS:
        if name in sequence:
            progress = [1.0, 0.5, 0.0] if "-return-" in name else [0.0, 0.5, 1.0]
            check(row["note"].startswith(f"progress={progress[sequence.index(name)]} "), f"Playhead: {name}")


def verify(group, root):
    rows = [json.loads(line) for line in (root / "p14-frames.jsonl").read_text().splitlines()]
    expected = CONTRACT[group]
    check(sorted(row["name"] for row in rows) == sorted(expected), f"Missing, extra or duplicate frames: {group}")
    if group in IDLE:
        idle = (root / "p14-idle.txt").read_text().strip()
        check(idle == IDLE[group] + " draws=0 intervalTestMs=1200", f"Idle check failed: {idle}")
    images = pixels(root, expected + DEVICE.get(group, []))
    for row in rows:
        validate(row, images[row["name"]])
        images[row["name"]].update(row)
    for name in DEVICE.get(group, []):
        check((images[name]["widthPx"], images[name]["heightPx"]) == (720, 1560), f"Device size: {name}")
    distinct(group, images)
    return images


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("group", choices=CONTRACT)
    parser.add_argument("--offline", type=Path, help="Recheck a downloaded SET artifact without a device")
    args = parser.parse_args()
    root = args.offline or Path("journey-results")
    if args.offline is None:
        instrument(args.group, root)
    images = verify(args.group, root)
    if args.offline is None:
        event_file = os.getenv("GITHUB_EVENT_PATH")
        event = json.loads(Path(event_file).read_text()) if event_file else {}
        tested = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
        head = event.get("pull_request", {}).get("head", {}).get("sha") or tested
        report = dict(group=args.group, source=head, checkout=tested, run=os.getenv("GITHUB_RUN_ID"),
                      attempt=os.getenv("GITHUB_RUN_ATTEMPT"), images=images)
        (root / "p14-index.json").write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n")
    else:
        index = json.loads((root / "p14-index.json").read_text())
        check(index["group"] == args.group and index["images"] == images, "Artifact changed after collection")
    print(f"P14 {args.group}: {len(images)} verified frames")


if __name__ == "__main__":
    main()
