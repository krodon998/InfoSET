"""Check the real villa mesh and default roof silhouette in its offline preview.

Build with preview.py first. Run with a Playwright Chromium installation, or
supply the path to a Chromium binary with --chromium.
"""
import argparse
from pathlib import Path

from playwright.sync_api import sync_playwright


MEASURE = """() => {
  const st = stage, center = st.diorama.center, pivot = st.prism.position;
  st.kit.root.updateMatrixWorld(true);
  const v = center.clone(), size = {radius: 0, nearest: Infinity};
  st.prism.traverse(o => {
    if (!o.isMesh) return;
    const attr = o.geometry.attributes.position;
    for (let i = 0; i < attr.count; i++)
      size.radius = Math.max(size.radius, v.fromBufferAttribute(attr, i)
        .applyMatrix4(o.matrixWorld).distanceTo(center));
  });
  // Triangle AABBs give a conservative lower bound, including transparent
  // glass and each currently displaced branch, curtain and water crown.
  st.kit.root.traverse(o => {
    if (!o.isMesh) return;
    const g = o.geometry, p = g.attributes.position, index = g.index;
    const box = g.boundingBox || (g.computeBoundingBox(), g.boundingBox);
    if (box.clone().applyMatrix4(o.matrixWorld).distanceToPoint(center) >= size.nearest) return;
    const a = center.clone(), b = center.clone(), c = center.clone();
    const lo = center.clone(), hi = center.clone();
    const vertex = (dest, n) => dest.fromBufferAttribute(p, index ? index.getX(n) : n)
      .applyMatrix4(o.matrixWorld);
    for (let i = 0; i < (index ? index.count : p.count); i += 3) {
      vertex(a,i); vertex(b,i+1); vertex(c,i+2);
      v.copy(center).clamp(lo.copy(a).min(b).min(c), hi.copy(a).max(b).max(c));
      size.nearest = Math.min(size.nearest, v.distanceTo(center));
    }
  });
  return {...size, offset:pivot.distanceTo(center), limit:st.spec.clearRadius};
}"""

ROOF_GAP = """() => {
  const st = stage, v = st.target.clone();
  const toScreen = (obj, attr, i) =>
    (1 - v.fromBufferAttribute(attr,i).applyMatrix4(obj.matrixWorld).project(st.camera).y) * innerHeight/2;
  let lowestTip = -Infinity, highestRoof = Infinity;
  for (const mesh of st.prism.children) {
    const a = mesh.geometry.attributes.position;
    for (let i=0; i<a.count; i++) lowestTip=Math.max(lowestTip,toScreen(mesh,a,i));
  }
  st.kit.root.traverse(mesh => {
    if (mesh.name !== 'folded-shell') return;
    const a = mesh.geometry.attributes.position;
    for (let i=0; i<a.count; i++) highestRoof=Math.min(highestRoof,toScreen(mesh,a,i));
  });
  return highestRoof - lowestTip;
}"""


def run(preview, executable):
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=executable, args=[
            "--enable-unsafe-swiftshader", "--use-angle=swiftshader",
        ])
        for quality in ("low", "high"):
            page = browser.new_page(is_mobile=True, has_touch=True, viewport={"width":390,"height":844})
            page.goto(preview.as_uri() + "?quality=" + quality)
            page.wait_for_function("typeof stage !== 'undefined' && stage && stage.diorama")
            page.evaluate("""window.paintAt=(t,angle=0)=>{
              cancelAnimationFrame(raf); yaw=-.53+angle; pitch=.44; start=performance.now()-1000*t;
              frame(performance.now()); cancelAnimationFrame(raf); raf=0;
            }""")
            worst = float("inf")
            for time in (1, 3.3, 4.65, 5.8, 7):
                page.evaluate("t=>paintAt(t)", time)
                sample = page.evaluate(MEASURE)
                assert sample["offset"] < 1e-6, sample
                assert sample["radius"] <= sample["limit"] + 1e-5, sample
                worst = min(worst, sample["nearest"] - sample["limit"])
            assert worst > .25, worst
            gaps = []
            for width, height in [(360,800),(390,844),(412,915),(844,390)]:
                page.set_viewport_size({"width":width,"height":height})
                for yaw in (0, 1.57, 3.14, 4.71):
                    page.evaluate("a=>paintAt(7,a)", yaw)
                    scale = page.evaluate("stage.prism.scale.x / stage.maxScale")
                    assert scale <= 1.000001, (width, height, yaw, scale)
                    if yaw == 0 and height > width:
                        gap = page.evaluate(ROOF_GAP)
                        assert gap >= 4, (width, height, gap)
                        gaps.append(round(gap, 1))
            print(f"{quality}: spare radius >= {worst:.2f} m; portrait roof gaps {gaps} px", flush=True)
            page.close()
        browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("preview", type=Path)
    parser.add_argument("--chromium")
    args = parser.parse_args()
    run(args.preview.resolve(), args.chromium)
