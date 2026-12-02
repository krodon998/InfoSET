"""Pack a single-place review from the same offline Android assets.

Pass an output directory for a content-versioned filename, or a path for a fixed name.
python tools/converter/preview.py villa downpour night /tmp/
"""
import argparse
import base64
import hashlib
import json
import re
from pathlib import Path

ASSETS = Path(__file__).resolve().parents[2] / "app/src/main/assets/converter"


def data(path):
    return base64.b64encode(path.read_bytes()).decode("ascii")


def build(scene, weather, time_of_day, destination):
    shell = (ASSETS / "index.html").read_text()
    opening = (ASSETS / "opening.js").read_text()
    if not re.search(r"^  " + re.escape(scene) + r': "', opening, re.M):
        raise ValueError("Unknown scene " + scene)
    environments = json.loads((Path(__file__).parent / "environments.json").read_text())
    if not any(e["weather"] == weather and e["timeOfDay"] == time_of_day for e in environments):
        raise ValueError(f"Unknown scene environment {weather} / {time_of_day}")
    # Embed the legacy plate/mesh only for a scene that still loads it.
    registry = (Path(__file__).parent / "places/index.js").read_text()
    config = {"scene": scene, "weather": weather, "timeOfDay": time_of_day}
    boot = "window.INFOSET_GIFT=" + json.dumps(config) + ";\n"
    if scene == "lodge" or not re.search(r"import\s*\{\s*" + re.escape(scene) + r"\s*\}", registry):
        boot += "window.INFOSET_PREVIEW_MODELS=" + json.dumps({scene: data(ASSETS / "models" / (scene + ".bin"))}) + ";\n"
        boot += "window.INFOSET_PREVIEW_PLATES=" + json.dumps({scene: "data:image/webp;base64," + data(ASSETS / "scenes" / (scene + ".webp"))}) + ";\n"
    # The fitting room lists the location actually included in this review.
    opening = opening.replace('["scene", "地点", places]', '["scene", "地点", {[window.INFOSET_GIFT.scene]: places[window.INFOSET_GIFT.scene]}]')
    # Stamp the whole offline page. Two exports only share an edition if the
    # player, geometry, weather, controls and any embedded legacy assets match.
    marker = "__INFOSET_REVIEW_EDITION__"
    shell = shell.replace("<title>Infoset · 转换器</title>", f"<title>InfoSET 转换器试玩 · {marker}</title>")
    controls = f"""<aside aria-label="试玩控制"><button id="replay">重播</button><button id="fit">试天气</button><small id="review-edition">试玩 {marker}</small></aside>"""
    shell = shell.replace("</style>", """
      aside {position:fixed;bottom:max(8px,env(safe-area-inset-bottom));left:50%;transform:translateX(-50%);display:grid;grid-template-columns:auto auto;gap:4px 8px}
      aside small {grid-column:span 2;text-align:center;white-space:nowrap;color:#e6edf2;text-shadow:0 1px 3px #10212c;font:11px system-ui;letter-spacing:.05em;pointer-events:none}
      aside button {padding:8px 14px;color:#eaf2f4;background:#213440de;border:1px solid #6e8590;border-radius:20px;font:13px system-ui}
    </style>""")
    events = "document.querySelector('#replay').onclick=()=>InfoSETGift.open(InfoSETGift.current);document.querySelector('#fit').onclick=openStudio;"
    sources = [boot, (ASSETS / "scene3d.min.js").read_text(), opening, events]
    sources = [re.sub(r"</script", r"<\\/script", js, flags=re.I) for js in sources]
    hashes = " ".join("'sha256-" + base64.b64encode(hashlib.sha256(js.encode()).digest()).decode() + "'" for js in sources)
    shell = shell.replace("script-src 'self'; img-src 'self'", "script-src " + hashes + "; img-src data:")
    shell = re.sub(r'<script src="scene3d.min.js"></script>\s*<script src="opening.js"></script>',
                   lambda _: controls + "\n" + "\n".join("<script>" + js + "</script>" for js in sources), shell)
    edition = hashlib.sha256(shell.encode("utf-8")).hexdigest()[:8].upper()
    if destination.is_dir():
        destination = destination / f"InfoSET-{scene.title()}-{weather.title()}-{time_of_day.title()}-{edition}.html"
    destination.write_text(shell.replace(marker, edition), encoding="utf-8")
    return destination


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("scene")
    parser.add_argument("weather")
    parser.add_argument("time_of_day")
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    print(build(args.scene, args.weather, args.time_of_day, args.output))

