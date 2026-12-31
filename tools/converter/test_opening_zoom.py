"""Exercise two real touch contacts on a packaged converter preview in Chromium."""
import argparse
from pathlib import Path

from playwright.sync_api import sync_playwright

FACE = """() => {
  for (const {p,i} of drawn.slice().sort((a,b)=>polyArea(b.p)-polyArea(a.p))) {
    const x=p.reduce((s,v)=>s+v[0],0)/p.length, y=p.reduce((s,v)=>s+v[1],0)/p.length;
    const g=nearGeometry(x,y);
    if(x>10 && x<W-10 && y>10 && y<H-50 && g.face===i && g.vertex===null) return [x,y];
  }
}"""


def test(browser, url, fallback):
    page = browser.new_page(viewport={"width":390,"height":844},is_mobile=True,has_touch=True)
    if fallback:
        page.add_init_script("Object.defineProperty(window,'PointerEvent',{value:undefined})")
    page.goto(url)
    page.wait_for_function("typeof stage !== 'undefined' && stage?.diorama")
    page.evaluate("""window.paint=()=>{cancelAnimationFrame(raf);start=performance.now()-8000;
      frame(performance.now());cancelAnimationFrame(raf);raf=0}; paint()""")
    session=page.context.new_cdp_session(page)

    def send(kind, *points):
        session.send("Input.dispatchTouchEvent", {"type":kind,"touchPoints":[
            {"x":x,"y":y,"id":i} for i,x,y in points]})

    def pinch(x,y,start,end):
        send("touchStart",(1,x-start,y),(2,x+start,y))
        send("touchMove",(1,x-end,y),(2,x+end,y))
        send("touchEnd")
        page.evaluate("paint()")

    def tap(pos):
        send("touchStart",(1,*pos))
        send("touchEnd")

    def width():
        return page.evaluate("Math.max(...V.map(v=>project(v)[0]))-Math.min(...V.map(v=>project(v)[0]))")

    physical_scale=page.evaluate("stage.prism.scale.x")
    size=width()
    # Zoom over a room, away from the converter. Keep the same detail between
    # the fingers; geometry must gain screen pixels without changing its size.
    pinch(166,529,30,90)
    assert page.evaluate("route==='' && Math.abs(inspectView.zoom-3)<.01")
    assert abs(width()/size-3)<.01
    assert page.evaluate("Math.abs(inspectView.left+166/(390*3)-166/390)<.001")
    assert page.evaluate("Math.abs(inspectView.top+529/(844*3)-529/844)<.001")
    assert page.evaluate("stage.prism.scale.x")==physical_scale
    pinch(166,529,30,110)
    assert page.evaluate("inspectView.zoom===5 && phase==='inspect'")
    pinch(166,529,140,14)
    assert page.evaluate("inspectView.zoom===1 && inspectView.left===0 && inspectView.top===0")
    # Pinching directly on a tappable face used to launch the game.
    x,y=page.evaluate(FACE)
    tap([x,y])
    pinch(x,y,26,47)
    assert page.evaluate("phase==='inspect' && lastTap===null")
    x,y=page.evaluate(FACE)
    tap([x,y])
    assert page.evaluate("phase==='inspect'")
    tap([x,y])
    assert page.evaluate("route==='face'")
    page.evaluate("entry=performance.now()-2400;paint();returnToObject();paint()")
    assert page.evaluate("stage.camera.view.enabled && phase==='inspect'")
    edge=page.evaluate("""()=>{
      for(let i=0;i<E.length;i++){
        const [a,b]=E[i].map(j=>project(V[j])),x=(a[0]+b[0])/2,y=(a[1]+b[1])/2;
        const g=nearGeometry(x,y);
        if(g.vertex===null && g.edge?.i===i && x>48 && x<W-48 && y>48 && y<H-48)
          return [[x,y],[x+g.edge.ax*45,y+g.edge.ay*45]];
      }
    }""")
    send("touchStart",(1,*edge[0]))
    send("touchMove",(1,*edge[1]))
    send("touchEnd")
    assert page.evaluate("route==='line'")
    page.evaluate("returnToObject();paint()")
    vertex=page.evaluate("""()=>V.map(project).find(([x,y])=>x>0 && x<W && y>0 && y<H
        && nearGeometry(x,y).vertex!==null).slice(0,2)""")
    tap(vertex)
    assert page.evaluate("route==='point'")
    page.evaluate("returnToObject();paint()")
    # Third contact and partially lifted pinch must not be interpreted as a tap.
    send("touchStart",(1,150,590),(2,210,590))
    send("touchStart",(1,150,590),(2,210,590),(3,230,603))
    send("touchEnd",(2,210,590))
    send("touchEnd",(3,230,603))
    yaw=page.evaluate("yaw")
    send("touchMove",(1,199,590))
    send("touchEnd")
    assert page.evaluate("yaw")!=yaw and page.evaluate("route")==""
    page.evaluate("InfoSETGift.open(InfoSETGift.current)")
    page.wait_for_function("phase==='birth' || phase==='inspect'")
    page.evaluate("paint()")
    assert page.evaluate("inspectView.zoom===1 && !stage.camera.view?.enabled")
    print(("touch fallback" if fallback else "pointer events")+" passed", flush=True)
    page.close()


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("preview",type=Path)
    parser.add_argument("--chromium")
    args=parser.parse_args()
    with sync_playwright() as pw:
        browser=pw.chromium.launch(executable_path=args.chromium,args=["--use-angle=swiftshader","--enable-unsafe-swiftshader"])
        for fallback in (False,True):
            test(browser,args.preview.resolve().as_uri()+"?quality=low",fallback)
        browser.close()
