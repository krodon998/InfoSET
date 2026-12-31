"""Probe finished surfaces, circulation and weather in the actual offline villa.

Build the preview with preview.py. The probes intersect rendered triangles so
they also exercise the low-tier mesh batching and the cut in the upper floor.
"""
import argparse
import re
from pathlib import Path

from playwright.sync_api import sync_playwright


# Vertical intersections through the specified meshes, in world metres.
# Only triangles whose x/z bounds contain the probe can contribute a hit.
SURFACES = """({samples, name}) => {
  const root=stage.kit.root, coordinates=Object.entries(samples);
  const hits=Object.fromEntries(coordinates.map(([id])=>[id,[]]));
  const a=stage.target.clone(), b=a.clone(), c=a.clone();
  root.updateMatrixWorld(true);
  root.traverse(m=>{
    if(!m.isMesh || (name && m.name!==name)) return;
    const g=m.geometry, pos=g.attributes.position, ids=g.index;
    if(!g.boundingBox) g.computeBoundingBox();
    const box=g.boundingBox.clone().applyMatrix4(m.matrixWorld);
    const probes=coordinates.filter(([, [x,z]])=>
      x>=box.min.x && x<=box.max.x && z>=box.min.z && z<=box.max.z);
    if(!probes.length) return;
    const vertex=(v,i)=>v.fromBufferAttribute(pos,ids?ids.getX(i):i).applyMatrix4(m.matrixWorld);
    for(let i=0;i<(ids?ids.count:pos.count);i+=3) {
      vertex(a,i);vertex(b,i+1);vertex(c,i+2);
      const bx=b.x-a.x, bz=b.z-a.z, cx=c.x-a.x, cz=c.z-a.z;
      const det=bx*cz-cx*bz;
      if(Math.abs(det)<1e-10) continue;
      const left=Math.min(a.x,b.x,c.x),right=Math.max(a.x,b.x,c.x);
      const back=Math.min(a.z,b.z,c.z),front=Math.max(a.z,b.z,c.z);
      for(const [id,[x,z]] of probes) {
        if(x<left || x>right || z<back || z>front) continue;
        const u=((x-a.x)*cz-(z-a.z)*cx)/det, v=(bx*(z-a.z)-bz*(x-a.x))/det;
        if(u>=-1e-6 && v>=-1e-6 && u+v<=1.000001)
          hits[id].push(Math.round((a.y+u*(b.y-a.y)+v*(c.y-a.y))*10000)/10000);
      }
    }
  });
  return Object.fromEntries(Object.entries(hits).map(([id,ys])=>[id,[...new Set(ys)].sort((a,b)=>a-b)]));
}"""


def paint(page, time):
    page.evaluate("t=>paintAt(t)", time)


def weather(page, name, period):
    pair={"weather":name,"timeOfDay":period}
    page.evaluate("p=>InfoSETGift.open({scene:'villa',...p})",pair)
    page.wait_for_function("p=>stage?.weather===p.weather && stage?.timeOfDay===p.timeOfDay && phase!=='loading'",arg=pair,polling=25)
    paint(page,7)


def at_height(hits, expected, tolerance=.006):
    assert any(abs(y-expected)<tolerance for y in hits), (expected, hits)


def walkable(hits, level):
    at_height(hits, level)
    assert not any(level+.055<h<level+1.90 for h in hits), (level, hits)


def inspect_room_and_route(page):
    samples = {
        "pillow_left": [-2.90,-3.67], "pillow_right": [-2.14,-3.67],
        "pillow_edge": [-2.65,-3.51],
        "tabletop": [-.60,-1.48], "table_foot": [-.83,-1.25], "seat": [-.45,-2.36],
        "sofa": [-3.278,-1.884], "coffee": [-2.61,-.74],
        "counter": [-3.20,-3.96], "basin": [-2.81,-4.05], "breakfast_bar": [-3.64,-3.45],
        "cook_aisle": [-2.15,-3.15], "wardrobe": [-.91,-3.85],
        "closet_aisle": [-.70,-3.10], "east_window": [.28,-1.48], "bedroom_turn": [.34,-2.84],
        "stair_planter":[3.237,-1.232], "window_passage":[2.30,.52],
        "tea_chair_front": [5.73,.09], "tea_chair_back": [5.88,-1.41],
        "study_aisle": [6.78,-.58],
        "landing_post_left": [1.80,-3.36], "landing_post_right": [2.78,-3.36],
        "landing": [2.29,-3.49], "bedroom_door": [.82,-3.58],
        "rear_hall": [1.06,-3.85], "cellar_entry": [2.29,-3.70],
        "cellar_landing": [2.29,-1.24], "cellar_door": [2.29,-.90],
        "veranda": [3.55,1.52], "passage1": [3.96,1.52],
        "passage2": [4.55,1.52], "passage3": [5.17,1.52],
        "porch": [6.78,1.82], "path": [6.82,3.57],
        "rungs": [2.77,9.50], "rungs_a": [2.77,9.26], "rungs_b": [2.77,9.74],
        "arch_a": [3.095,9.22], "arch_b": [3.095,9.78],
        "socket_a": [3.47,9.22], "socket_b": [3.47,9.78],
    }
    levels = {"landing":3.32,"bedroom_door":3.32,"veranda":.60,
              "passage1":.60,"passage2":.70,"passage3":.80,"porch":.80,"path":.16,
              "cook_aisle":.60,"closet_aisle":3.32,"bedroom_turn":3.32,"study_aisle":.80,
              "east_window":3.32,"window_passage":.60,"rear_hall":.60,"cellar_entry":.60,"cellar_landing":-.84}
    for i in range(13):
        for j, offset in enumerate((-.27, .27)):
            name = f"house_stair_{i}_{j}"
            samples[name] = [2.29+offset, -.10-(i+.5)*.24]
            levels[name] = .60+(i+1)*(3.32-.60)/14
    # Walk down the opposite way in the same stairwell. A solid slab,
    # forgotten paver or low stringer anywhere in this path is a regression.
    for i in range(7):
        for j, offset in enumerate((-.32, 0, .32)):
            name = f"cellar_step_{i}_{j}"
            samples[name] = [2.29+offset, -3.48+(i+.5)*.25]
            levels[name] = .60-(i+1)*.18
    for i in range(3):
        for j, x in enumerate((6.40, 7.10)):
            name = f"garden_stair_{i}_{j}"
            samples[name] = [x, 2.10+(i+.5)*.37]
            levels[name] = .80-(i+1)*.16
    hits = page.evaluate(SURFACES, {"samples":samples,"name":None})
    for name, level in levels.items():
        try:
            walkable(hits[name], level)
        except AssertionError as error:
            raise AssertionError((name, error)) from error
    for name,level in levels.items():
        if name.startswith("cellar"):
            above=min(y for y in hits[name] if y>level+.055)
            assert above-level>1.99, (name,level,above)
    at_height(hits["cellar_door"], -.84+.979+.974)
    assert page.evaluate("!!stage.kit.root.getObjectByName('cellar-level-marker')")
    for side in ("pillow_left", "pillow_right"):
        for level in [3.32+.43, 3.32+.45, 3.32+.58]:
            at_height(hits[side], level)
    edge=max(y for y in hits["pillow_edge"] if 3.75<y<3.91)
    assert 3.78<edge<3.88, (edge,hits["pillow_edge"])
    at_height(hits["seat"], .60+.45+.033)
    at_height(hits["tabletop"], .60+.74)
    at_height(hits["table_foot"], .60)
    at_height(hits["table_foot"], .60+.74-.045)
    at_height(hits["sofa"], .628+.399)
    at_height(hits["coffee"], .628+.345)
    at_height(hits["counter"], .60+.90)
    at_height(hits["basin"], .60+.783)
    assert not any(1.40<y<1.52 for y in hits["basin"]), hits["basin"]
    at_height(hits["breakfast_bar"], .60+.988)
    at_height(hits["wardrobe"], 3.32+2.0545)
    at_height(hits["stair_planter"], .60+.316)
    # Probe across the entire approach, from the first nosing to the
    # window track, and through the turn at the bedroom door.
    circulation={f"foot{x}/{z}":[x,z] for x in (1.82,2.10,2.39,2.70) for z in (-.075,.10,.35,.59,.83,.90)}
    circulation.update({f"bed{x}/{z}":[x,z] for x in (.12,.38,.58) for z in (-3.80,-3.53,-3.21)})
    for name,ys in page.evaluate(SURFACES,{"samples":circulation,"name":None}).items():
        try:
            walkable(ys,3.32 if name.startswith("bed") else .60)
        except AssertionError as error:
            raise AssertionError((name,error)) from error
    mounting=page.evaluate(SURFACES,{"samples":{"wall":[-.91,-4.24],"case":[-.91,-4.14]},"name":None})
    at_height(mounting["wall"],5.49)
    at_height(mounting["case"],3.32+2.0545)
    furniture=page.evaluate(SURFACES,{"name":None,"samples":{
        "round_table":[-2.30,-.70],"rocker":[-3.21,-.84],"second_rocker":[-1.35,-.78],
        "window_aisle":[-.43,-1.56],"bedside":[-1.43,-3.78],
        "rug":[-2.58,-1.37],"door_mat":[.35,-3.60],"wardrobe_front":[-.53,-3.68]}})
    for name,h in (("round_table",.4925),("rocker",.4565),("second_rocker",.4565),("bedside",.433),
                   ("rug",.016),("door_mat",.011)):
        at_height(furniture[name],3.32+h)
    walkable(furniture["wardrobe_front"],3.32)
    walkable(furniture["window_aisle"],3.32)
    # Check the sewn headers and the entire billowing fabric against both
    # actual glazing planes throughout the gust, including the held pose.
    curtains=page.evaluate("""()=>{
      const meshes=['upstairs-drape','bedroom-side-drape'].map(n=>stage.kit.root.getObjectByName(n));
      let min=99,maxHeader=0,maxHem=0,frontLeft=Infinity,frontRight=-Infinity;
      for(const t of [.1,.7,2.8,4.6,7]){
        stage.kit.tick(t);stage.kit.root.updateMatrixWorld(true);
        meshes.forEach((m,i)=>{
          const p=m.geometry.attributes.position,v=stage.target.clone();
          for(let j=0;j<p.count;j++){
            m.localToWorld(v.fromBufferAttribute(p,j));
            if(i===0){frontLeft=Math.min(frontLeft,v.x);frontRight=Math.max(frontRight,v.x)}
            const gap=i?v.x+3.99:.08-v.z;
            min=Math.min(min,gap);
            if(p.getY(j)>-.01)maxHeader=Math.max(maxHeader,gap);
            if(p.getY(j)<-1.65)maxHem=Math.max(maxHem,gap);
          }
        });
      }
      return [min,maxHeader,maxHem,frontLeft,frontRight]}""")
    assert .025<curtains[0]<.10 and curtains[1]<.17 and curtains[2]>curtains[1],curtains
    assert -3.94<curtains[3]<curtains[4]<-3.43 and curtains[4]-curtains[3]<.34,curtains
    for name in ("tea_chair_front","tea_chair_back"):
        at_height(hits[name], .80+.4685)
    for name in ("landing_post_left","landing_post_right"):
        at_height(hits[name],3.32+.008)
        at_height(hits[name],3.32+.87)
    for name in ("arch_a","arch_b"):
        assert any(.96<y<1.02 for y in hits[name]), (name,hits[name])
    for name in ("rungs","rungs_a","rungs_b"):
        for i in range(4):
            at_height(hits[name], -.105-.225*i+.021)
    # The sloping rails pass through the storey inside the actual floor cut.
    rails={}
    for i in range(13):
        for side in (-1,1):
            rails[f"{i}/{side}"]=[2.29+side*.49,-.10-(i+.5)*.24]
    shell=page.evaluate(SURFACES,{"samples":rails,"name":"folded-shell"})
    for name,ys in shell.items():
        i=int(name.split("/")[0])
        rail=.60+(i+1)*(3.32-.60)/14+.87
        assert all(abs(y-rail)>.03 for y in ys), (name,rail,ys)
    for name in ("socket_a", "socket_b"):
        at_height(hits[name], .16)
        at_height(hits[name], .16+.034)
    desk = page.evaluate("""()=>{const root=stage.kit.root, m=root.getObjectByName('weather-monitor');
        m.geometry.computeBoundingBox();const v=stage.target.clone();
        return {size:m.geometry.boundingBox.getSize(v).toArray(),normal:m.getWorldDirection(v).toArray(),
            chair:root.getObjectByName('desk-chair').getWorldPosition(v).z,
            monitor:m.getWorldPosition(v).z,paper:stage.spec.trace}}""")
    assert abs(desk["size"][0]-.522)<.001 and abs(desk["size"][1]-.294)<.001, desk
    assert desk["normal"][2]<-.99 and desk["chair"]+.65<desk["monitor"], desk
    assert abs(desk["paper"][0]-.24)<.001 and abs(desk["paper"][2]+1.67)<.001, desk


def winter(page, quality):
    weather(page, "downpour", "night")
    assert page.evaluate("""()=>!!stage.kit.root.getObjectByName('rain-through-stair-channel')
      && !!stage.kit.root.getObjectByName('overturned-umbrella')
      && !stage.kit.root.getObjectByName('settled-snow')""")
    samples = {
        "print":[6.884,2.325], "uncrossed":[6.39,2.325],
        "lee":[7.98,2.325], "windward":[5.62,2.325],
        "court":[5.16,6.1], "ladder":[3.16,9.4], "pool":[-.50,7.1],
        "shelter":[7.15,10.81], "indoors":[-2.52,-3.67], "roof":[.61,-2.12],
    }
    previous = {}
    for season in ("day","dusk","night"):
        weather(page,"snow",season)
        assert page.evaluate("""()=>!stage.kit.root.getObjectByName('rain-through-stair-channel')
          && !stage.kit.root.getObjectByName('overturned-umbrella')
          && !stage.kit.root.getObjectByName('pane-runnels')""")
        h=page.evaluate(SURFACES,{"samples":samples,"name":"settled-snow"})
        tracks=page.evaluate(SURFACES,{"samples":{"tyre":[12.4,-5.98],"centre":[12.4,-5.25]},"name":"snow-on-drive"})
        assert tracks["centre"][-1]-tracks["tyre"][-1]>.035, (season,tracks)
        seams=page.evaluate(SURFACES,{"name":"settled-snow","samples":{
            "bay":[10.69,-3.611],"turn":[10.69,-3.571],"turn_exit":[10.69,-2.321],
            "walk":[10.69,-2.279],"walked":[10.60,-3.27],"shoulder":[11.34,-3.27]}})
        assert all(seams.values()),seams
        for a,b in (("bay","turn"),("turn_exit","walk")):
            assert abs(seams[a][-1]-seams[b][-1])<.007,(season,seams)
        assert seams["shoulder"][-1]-seams["walked"][-1]>.046,seams
        sheltered=page.evaluate(SURFACES,{"name":"snow-on-drive","samples":{
            "sheltered":[9.76,-5.25],"outside":[10.76,-5.25]}})
        assert sheltered["outside"][-1]-sheltered["sheltered"][-1]>.042,sheltered
        for key in ("print","uncrossed","lee","windward","court","ladder","roof"):
            assert h[key], (season,key)
        assert h["uncrossed"][-1]-h["print"][-1]>.022, h
        assert h["lee"][-1]-h["windward"][-1]>.096, h
        assert h["court"][-1]>h["ladder"][-1]+.023, h
        assert not h["pool"] and not h["shelter"], h
        assert all(y>5.74 for y in h["indoors"]) and h["roof"][-1]>5.88, h
        if previous:
            assert h["lee"][-1]>previous["lee"][-1]+.024, h
        previous=h

        motion="""()=>[...stage.kit.root.getObjectByName('spindrift-at-eave')
          .children[0].geometry.attributes.position.array.slice(0,12),
          stage.kit.root.getObjectByName('powder-deposit').children[0].geometry.attributes.position.getY(0)]"""
        paint(page,.4)
        flying=page.evaluate(motion)
        paint(page,1.1)
        later=page.evaluate(motion)
        assert flying[:-1]!=later[:-1] and flying[-1]<later[-1]
        paint(page,7)
        hanging=page.evaluate(motion)
        paint(page,11)
        assert hanging==page.evaluate(motion)
        # Native mode entry feeds a negative elapsed clock back to the same motions.
        page.evaluate("stage.kit.tick(-.8)")
        assert hanging!=page.evaluate(motion)
        triangles=page.evaluate("stage.kit.root.getObjectByName('settled-snow').geometry.index.count/3")
        print(f"{quality} snow/{season}: {triangles:,} snow triangles, imprint {(h['uncrossed'][-1]-h['print'][-1])*100:.1f} cm,"
              f" leeward stair {(h['lee'][-1]-.64)*100:.1f} cm", flush=True)


def inspect_court_and_hillside(page):
    probes={"seat":[4.22,7.55], "foot":[4.22,8.09], "back":[4.55,7.55],
            "well":[4.04,-1.29], "well_rear":[4.04,-3.02],
            "door_aisle":[7.45,-4.08], "apron":[3.50,-5.06],
            "drive":[11.45,-5.22]}
    for axle in (6.36,8.72):
        for side in (-1,1):
            probes[f"wheel{axle}/{side}"]=[axle,-5.25+side*.73]
    for index,z in enumerate((.39,.13,-.31,-.67,-.95,-1.60,-2.77)):
        for side,x in enumerate((1.435,3.155)):
            probes[f"guard{index}/{side}"]=[x,z]
    h=page.evaluate(SURFACES,{"samples":probes,"name":None})
    at_height(h["seat"],.16+.459)
    at_height(h["foot"],.16)
    assert any(.99<y<1.05 for y in h["back"]), h["back"]
    for name in ("well","well_rear"):
        at_height(h[name],-.69)
        at_height(h[name],.142+.0145)
        assert not any(-.68<y<.12 for y in h[name]), (name,h[name])
    walkable(h["door_aisle"],.20)
    walkable(h["apron"],.20)
    at_height(h["drive"],.20)
    for name,ys in h.items():
        if name.startswith("wheel"):
            at_height(ys,.20)
            assert any(.20<=y<.24 for y in ys) and any(.76<y<.81 for y in ys), (name,ys)
        if name.startswith("guard"):
            z=probes[name][1]
            roof=3.94+(.65-z)*1.81/5.12
            guard=min(4.22,roof-.145)
            assert any(guard-.01<y<guard+.035 for y in ys), (name,ys)
            assert all(not (guard+.035<y<roof-.05) for y in ys), (name,ys)
    direction=page.evaluate("""()=>{const b=stage.kit.root.getObjectByName('poolside-bench');
        return b.getWorldDirection(stage.target.clone()).toArray()}""")
    assert direction[0]<-.99


def inspect_pool_reflection(page):
    # Compare rendered pixels with the optical source on/off. Locate the
    # reflection by intersecting the eye-to-virtual-image line with the water.
    # This catches an inert white decal in both the mirror and cheaper tiers.
    result=page.evaluate("""()=>{
      const st=stage,w=390,h=844;
      if(st.images.length) throw new Error('A surface decal remains in the villa');
      const ctx=document.createElement('canvas').getContext('2d',{willReadFrequently:true});
      ctx.canvas.width=w;ctx.canvas.height=h;
      function draw(t,yaw,pitch,gain){
        const image=ConverterWorld.draw(st,{w,h,d:1,azimuth:yaw,elevation:pitch,
          clock:t,environment:t,world:0,solid:t<2.98?0:ConverterWorld.opacity,ghost:gain});
        ctx.drawImage(image,0,0,w,h);return ctx.getImageData(0,0,w,h).data;
      }
      function sample(t,yaw,pitch){
        const on=draw(t,yaw,pitch,1),off=draw(t,yaw,pitch,0),eye=st.camera.position;
        const pose=st.water.userData.echo.position,virtual=pose.clone();
        virtual.y=2*st.water.position.y-virtual.y;
        const hit=eye.clone().lerp(virtual,(eye.y-st.water.position.y)/(eye.y-virtual.y));
        const screen=hit.clone().project(st.camera),x=(1+screen.x)*w/2,y=(1-screen.y)*h/2;
        let count=0,mass=0,sx=0,sy=0;
        for(let j=0;j<w*h;j++) {
          const i=j*4,delta=Math.abs(on[i]-off[i])+Math.abs(on[i+1]-off[i+1])+Math.abs(on[i+2]-off[i+2]);
          if(delta<4) continue;
          count++;mass+=delta;sx+=(j%w)*delta;sy+=Math.floor(j/w)*delta;
        }
        return {count,mass,miss:Math.hypot(sx/mass-x,sy/mass-y),x:hit.x,z:hit.z,
          realGap:pose.distanceTo(st.prism.position)};
      }
      return [sample(1,0,0),sample(1,1.03,.23),sample(7,-.12,1.1),sample(1,0,0)];
    }""")
    early,turned,frozen,replayed=result
    for frame in result:
        assert frame["count"]>70 and frame["miss"]<8, frame
    assert abs(turned["x"]-early["x"])+abs(turned["z"]-early["z"])>1.5, result
    assert early["realGap"]>5 and frozen["realGap"]<.001, result
    assert replayed==early, result


def inspect_garden_route(page):
    probes={"high":[7.72,11.06],"low":[6.61,10.47],
            "original_1":[4.91,4.83],"original_2":[4.91,9.70],"original_3":[8.43,12.28]}
    probes.update({f"lamp{i}":pos for i,pos in enumerate(([5.15,2.48],[3.35,10.62],[3.40,15.39]))})
    for i,z in enumerate((13.22,14.75)):
        probes[f"toe{i}"]=[5.90,z]
        probes[f"back{i}"]=[7.00,z]
    h=page.evaluate(SURFACES,{"samples":probes,"name":None})
    at_height(h["high"],1.00)
    at_height(h["low"],.65)
    for i in range(3):
        walkable(h[f"original_{i+1}"],.16)
        at_height(h[f"lamp{i}"],.25)
    for i in range(2):
        at_height(h[f"toe{i}"],.16+.402)
        assert any(.81<y<1.16 for y in h[f"back{i}"]), h[f"back{i}"]
    route={}
    for j,z in enumerate((13.88,12.65,11.58,10.29,9.07,8.15)):
        for i,x in enumerate((5.10,5.46,5.78)):
            route[f"court{j}/{i}"]=([x,z],.16)
    for i,x in enumerate((6.17,7.40,8.71,9.16,9.33,9.54,9.76,10.15,10.57)):
        for j,z in enumerate((7.72,8.16,8.58)):
            route[f"crossing{i}/{j}"]=([x,z],.16+.035*max(0,min(1,(x-9.235)/.595)))
    for j,z in enumerate((8.72,7.53,5.93,3.90,1.94,-.61,-2.68,-3.48)):
        for i,x in enumerate((10.23,10.63,11.00)):
            route[f"garden{j}/{i}"]=([x,z],.195)
    for i,(x,z) in enumerate(((10.22,-3.69),(9.52,-3.99),(8.42,-4.02),(7.63,-4.00),
          (6.50,-4.01),(5.32,-4.03),(4.95,-4.58),(4.91,-5.02),(4.02,-5.04),(2.99,-5.02),(1.43,-5.04))):
        route[f"home{i}"]=([x,z],.20)
    h=page.evaluate(SURFACES,{"samples":{n:v[0] for n,v in route.items()},"name":None})
    for name,(_,level) in route.items():
        at_height(h[name],level,.018)
        assert all(not level+.055<y<level+1.90 for y in h[name]), (name,h[name])
    # Span the whole crossing and the old dark notch, on both sides of
    # every slab joint. Only the exposed road beyond the walk may slope.
    footprint={f"turn{x}/{z}":[x,z] for x in (9.18,9.69,10.17,10.43,10.83,11.30)
               for z in (-4.01,-3.79,-3.61,-3.57,-3.43,-3.04,-2.51)}
    footprint.update({f"road{x}":[x,-5.21] for x in (10.42,11.42,11.83,11.86,12.47,14.31)})
    for name,ys in page.evaluate(SURFACES,{"samples":footprint,"name":None}).items():
        x=footprint[name][0]
        target=.20-max(0,x-11.84)*1.03/(20.30-11.84)
        at_height(ys,target,.012)
        assert all(not target+.055<y<target+1.90 for y in ys), (name,ys)
    motion="""()=>stage.kit.root.getObjectsByProperty('name','pergola-lanterns').map(o=>o.rotation.x)"""
    paint(page,.42)
    early=page.evaluate(motion)
    paint(page,1.14)
    blowing=page.evaluate(motion)
    assert len(early)==2 and all(a!=b for a,b in zip(early,blowing))
    paint(page,7)
    frozen=page.evaluate(motion)
    paint(page,11)
    assert page.evaluate(motion)==frozen
    page.evaluate("stage.kit.tick(-.72)")
    assert page.evaluate(motion)!=frozen
    paint(page,7)


def inspect_sky(page, weather_name, period):
    # Read the same patch of the production opening canvas before and
    # after the pullback. Use a quiet interval of the distant lightning.
    start,middle,end,horizon,rows=page.evaluate("""()=>{
      const fx=stage.weatherFx,offset=fx.flashOffset;
      if(offset!==null)fx.flashOffset=20;
      const im=document.querySelector('#opening'),cv=document.createElement('canvas');
      cv.width=24;cv.height=24;const ctx=cv.getContext('2d');
      const sky=(x=.05,y=.04,w=.14,h=.08)=>{
        ctx.drawImage(im,x*im.width,y*im.height,w*im.width,h*im.height,0,0,24,24);
        const px=ctx.getImageData(0,0,24,24).data,out=[0,0,0];
        for(let i=0;i<px.length;i+=4)for(let c=0;c<3;c++)out[c]+=px[i+c]/576;
        return out;
      };
      try{
        paintAt(.33);const start=sky();
        paintAt(5.54);const middle=sky();
        paintAt(7);
        const rows=stage.timeOfDay==='dusk' ? [.08,.29,.50,.71,.92].map(y=>{
          // In the middle rows the house and the prism cover the centre.
          const columns=y>.32&&y<.82 ? [.045,.955] : [.045,.50,.955];
          return [y,columns.map(x=>sky(x-.01,y-.008,.02,.016))];
        }) : [];
        return [start,middle,sky(),sky(.036,.42,.058,.06),rows];
      }finally{fx.flashOffset=offset;paintAt(7)}
    }""")
    if period=="dusk":
        top,bottom={"clear":((233,190,170),(243,227,218)),
                    "snow":((217,185,177),(241,219,216))}[weather_name]
        for y,patches in rows:
            assert max(max(channel)-min(channel) for channel in zip(*patches))<1.2,(y,patches)
            # The linear-light mix stays within three sRGB levels of this ramp.
            expected=[(1-y)*a+y*b for a,b in zip(top,bottom)]
            for rgb in patches:
                assert max(abs(a-b) for a,b in zip(rgb,expected))<3,(y,rgb,expected)
    elif weather_name=="after_rain":
        assert max(abs(a-b) for a,b in zip(horizon,(241,232,218)))<2, horizon
        assert .5<horizon[0]-end[0]<7, (horizon,end)
    else:
        assert max(abs(a-b) for a,b in zip(start,end))<(12 if weather_name=="downpour" else 4),(start,end)
        return
    remaining=sum(abs(a-b) for a,b in zip(middle,end))
    assert 1<remaining<sum(abs(a-b) for a,b in zip(start,end)),(start,middle,end)


def inspect_sunlight(page, period):
    values=page.evaluate("""()=>{
      const s=stage,rays=s.diorama.rays,p=rays.geometry.attributes.position;
      const centres=[];
      for(let band=0;band<3;band++){
        const ring=k=>{const out=s.target.clone().set(0,0,0),tmp=out.clone();
          for(let j=0;j<10;j++)out.add(tmp.fromBufferAttribute(p,(band*3+k)*10+j));
          return out.divideScalar(10)};
        centres.push(ring(2).sub(ring(0)).normalize());
      }
      const prior=s.scene.onBeforeRender;let renderer;
      try{
        s.scene.onBeforeRender=r=>{renderer=r};paintAt(7);
        const c=document.createElement('canvas');c.width=195;c.height=422;
        const ctx=c.getContext('2d'),capture=on=>{rays.visible=on;renderer.render(s.scene,s.camera);
          ctx.drawImage(renderer.domElement,0,0,c.width,c.height);
          return ctx.getImageData(0,0,c.width,c.height).data};
        const a=capture(true),b=capture(false);let changed=0;
        for(let i=0;i<a.length;i+=4)
          if(Math.abs(a[i]-b[i])+Math.abs(a[i+1]-b[i+1])+Math.abs(a[i+2]-b[i+2])>2)changed++;
        return {angle:centres[0].angleTo(centres[2]),height:-centres[0].y,changed};
      }finally{rays.visible=true;s.scene.onBeforeRender=prior;paintAt(7)}
    }""")
    assert values["angle"]>.12 and values["changed"]>35,values
    assert (values["height"]<.40 if period=="dusk" else values["height"]>.54),values


def inspect_environments(page):
    pairs=[("clear","day"),("clear","dusk"),("after_rain","day"),("downpour","night"),
           ("snow","day"),("snow","dusk"),("snow","night")]
    actual=page.evaluate("ConverterWorld.environments.map(e=>[e.weather,e.timeOfDay])")
    assert actual==[list(pair) for pair in pairs], actual
    frames={}
    for name,period in pairs:
        weather(page,name,period)
        info=page.evaluate("""()=>{
          const s=stage,c=s.kit.climate,f=s.weatherFx;
          const im=document.querySelector('#opening'),cv=document.createElement('canvas');
          cv.width=48;cv.height=68;const ctx=cv.getContext('2d');ctx.drawImage(im,0,0,48,68);
          const pix=ctx.getImageData(0,0,48,68).data,rgb=[];
          for(let i=0;i<pix.length;i+=4) rgb.push(pix[i],pix[i+1],pix[i+2]);
          return {rgb,wet:c.wet,lamps:c.lamps,snow:c.snow,wind:c.wind,direct:s.sun.position.toArray(),
            streaks:f.rain.visible,beads:!!s.kit.root.getObjectByName('pane-runnels'),
            eave:!!s.kit.root.getObjectByName('last-eave-drop'),snowfall:f.specks.visible && f.specks.material.uniforms.kind.value===1,
            flash:f.flashOffset!==null,near:!!f.near,count:f.meta.length,low:s.low};
        }""")
        assert info["streaks"]==info["near"]==info["flash"]==(name=="downpour"), (name,period,info.keys())
        assert info["beads"]==(name in ("after_rain","downpour")) and info["eave"]==(name=="after_rain")
        assert info["snowfall"]==(name=="snow") and (info["snow"]>0)==(name=="snow")
        if name=="downpour":
            assert info["count"]==(540 if info["low"] else 1920)
            samples=page.evaluate("""()=>{const s=stage,fx=s.weatherFx;
              const positions=()=>[...fx.near.geometry.attributes.position.array.slice(0,24),...fx.drops.slice(150,168)];
              paintAt(.38);const early=positions();paintAt(1.02);const moving=positions();
              paintAt(7);const held=positions();paintAt(10);const later=positions();
              ConverterWorld.draw(s,{w:390,h:844,d:1,azimuth:0,elevation:0,clock:7,environment:-.82,world:0,solid:.2,ghost:0});
              const resumed=positions();paintAt(7);return [early,moving,held,later,resumed]}""")
            assert samples[0]!=samples[1] and samples[2]==samples[3] and samples[4]!=samples[2]
        inspect_sky(page,name,period)
        if (name,period) in (("clear","dusk"),("after_rain","day")):
            inspect_sunlight(page,period)
        frames[(name,period)]=info
    for i,first in enumerate(pairs):
        for second in pairs[i+1:]:
            delta=sum(abs(a-b) for a,b in zip(frames[first]["rgb"],frames[second]["rgb"]))/len(frames[first]["rgb"])
            assert delta>1.1, (first,second,delta)
    for name in ("clear","snow"):
        assert frames[(name,"dusk")]["lamps"]>frames[(name,"day")]["lamps"]
        assert frames[(name,"dusk")]["direct"][1]<frames[(name,"day")]["direct"][1]
    assert frames[("after_rain","day")]["wet"]>frames[("clear","day")]["wet"]+.50
    # Illegal pairs cannot evict an active stage or reset its camera.
    assert page.evaluate("""async()=>{const before=stage,g=InfoSETGift.current;
      for(const [weather,timeOfDay] of [['clear','night'],['after_rain','dusk'],['after_rain','night'],['downpour','day'],['downpour','dusk'],['gale','day'],['thunder','night']]){
        InfoSETGift.open({...g,weather,timeOfDay});
        try{await ConverterWorld.load({...g,weather,timeOfDay});return false}catch(e){if(!(e instanceof RangeError))return false}
      }
      return stage===before && phase==='inspect' && InfoSETGift.current.timeOfDay===g.timeOfDay}""")
    weather(page,"downpour","night")


def inspect_pergola_rain(page):
    # A terrace is open from the sides. A drop underneath may enter at an
    # edge, but tracing it back up must never lead straight through the glass.
    result=page.evaluate("""()=>{
      let above=0,pierced=0,wetTable=0;
      for(let frame=0;frame<=32;frame++){
        paintAt(frame*.106);
        const fx=stage.weatherFx,a=fx.drops;
        for(let i=0;i<fx.meta.length;i++){
          const n=6*i,x=a[n],y=a[n+1],z=a[n+2];
          const roof=2.89-.04*(z-10.76),{tiltX,tiltZ}=fx.meta[i];
          if(x>5.94 && x<8.44 && z>9.65 && z<11.87 && y>=roof)above++;
          const rise=(roof-y)/(1-.04*tiltZ),cx=x-rise*tiltX,cz=z-rise*tiltZ;
          if(rise>.025 && cx>5.94 && cx<8.44 && cz>9.65 && cz<11.87)pierced++;
          if(y<1.6 && x>6.76 && x<7.91 && z>10.56 && z<11.33)wetTable++;
        }
      }
      paintAt(7);return {above,pierced,wetTable};
    }""")
    assert result["above"]>0 and result["pierced"]==0 and result["wetTable"]==0, result
    driven=page.evaluate("""()=>{
      const fx=stage.weatherFx,umbrella=stage.kit.root.getObjectByName('overturned-umbrella');
      const pose=t=>{stage.kit.tick(t);return [...umbrella.position.toArray(),...umbrella.quaternion.toArray()]};
      const initial=pose(.18),held=pose(7),later=pose(12),resumed=pose(-.43);
      const d=fx.drops[1]-fx.drops[4];
      return {initial,held,later,resumed,rain:[(fx.drops[3]-fx.drops[0])/d,(fx.drops[5]-fx.drops[2])/d],
        bearing:stage.spec.rainBearing,alpha:fx.rain.material.opacity,nearAlpha:fx.near.material.uniforms.opacity.value,
        fine:fx.rain.geometry.drawRange.count/2,wide:fx.near.geometry.index.count/6,total:fx.meta.length};
    }""")
    delta=[driven["held"][i]-driven["initial"][i] for i in (0,2)]
    vx,vz=driven["bearing"]["x"],driven["bearing"]["z"]
    assert min(delta)>1. and abs(delta[0]*vz-delta[1]*vx)<.001, driven
    rx,rz=driven["rain"]
    assert min(rx,rz)>0 and abs(rx*vz-rz*vx)<.0001, driven
    assert driven["held"]==driven["later"]!=driven["resumed"], driven
    assert driven["alpha"]==driven["nearAlpha"]==.5, driven
    assert driven["wide"]+driven["fine"]==driven["total"] in (540,1920),driven
    paint(page,7)




def inspect_pool_window(page):
    # The front reveal should expose the water all the way to its liner.
    probes={f"bank{x}/{z}":[x,z] for x in (-4,-1,1) for z in (16.45,16.85,17.30)}
    probes["shoulder"]=[6.1,16.52]
    terrain=page.evaluate(SURFACES,{"samples":probes,"name":"garden-cut-bank"})
    assert all(ys and ys[-1]<-.97 for k,ys in terrain.items() if k!="shoulder"), terrain
    assert terrain["shoulder"] and terrain["shoulder"][-1]>-.65, terrain
    tiles=page.evaluate(SURFACES,{"samples":{"tile":[.05,14.34],"drain":[.28,13.4]},"name":None})
    at_height(tiles["tile"],-.933)
    assert any(-.925<y<-.912 for y in tiles["drain"]), tiles

    # Render the actual moving section alone. The two faces must agree at
    # every vertex along the waterline, including on the cheaper mobile grid.
    result=page.evaluate("""()=>{
      const st=stage,w=st.water,face=w.getObjectByName('pool-water-section');
      const g=w.geometry,fg=face.geometry,cols=g.parameters.widthSegments,rows=g.parameters.heightSegments;
      const p=st.target.clone(),q=p.clone();let seam=0,renderer;
      w.updateWorldMatrix(true,true);
      for(let i=0;i<=cols;i++){
        p.fromBufferAttribute(g.attributes.position,rows*(cols+1)+i).applyMatrix4(w.matrixWorld);
        q.fromBufferAttribute(fg.attributes.position,i).applyMatrix4(face.matrixWorld);
        seam=Math.max(seam,p.distanceTo(q));
      }
      const clock=w.material.uniforms.time,shared=['time','wind','snow','rainWet','source']
        .every(key=>w.material.uniforms[key]===face.material.uniforms[key]);
      const oldHook=st.scene.onBeforeRender;
      try{st.scene.onBeforeRender=r=>renderer=r;paintAt(7)}finally{st.scene.onBeforeRender=oldHook}
      const oldTime=clock.value,objects=st.scene.children.map(o=>[o,o.visible]);
      const oldMat=w.material.visible,oldFace=face.visible;
      try{
        for(const [o] of objects) o.visible=o===w;
        w.material.visible=false;
        const c=st.camera.clone();c.clearViewOffset();c.fov=54;c.updateProjectionMatrix();
        const z=w.position.z+g.parameters.height/2;
        c.position.set(w.position.x,-.42,z+5);c.lookAt(w.position.x,-.42,z);c.updateMatrixWorld(true);
        const ctx=document.createElement('canvas').getContext('2d',{willReadFrequently:true});
        ctx.canvas.width=136;ctx.canvas.height=150;
        function frame(t,visible=true){
          face.visible=visible;clock.value=t;renderer.setRenderTarget(null);renderer.render(st.scene,c);
          ctx.drawImage(renderer.domElement,0,0,136,150);return ctx.getImageData(0,0,136,150).data;
        }
        function changed(a,b){let n=0;for(let i=0;i<a.length;i+=4)
          if(Math.abs(a[i]-b[i])+Math.abs(a[i+1]-b[i+1])+Math.abs(a[i+2]-b[i+2])>5)n++;
          return n}
        const early=frame(.23),windy=frame(.99),still=frame(7),later=frame(11),resumed=frame(-.85);
        return {seam,shared,cols,sectionCols:fg.parameters.widthSegments,moving:changed(early,windy),
          held:changed(still,later),resumed:changed(still,resumed),visible:changed(still,frame(7,false))};
      }finally{
        clock.value=oldTime;w.material.visible=oldMat;face.visible=oldFace;
        for(const [o,visible] of objects)o.visible=visible;paintAt(7);
      }
    }""")
    assert result["shared"] and result["cols"]==result["sectionCols"] and result["seam"]<.00003, result
    assert result["held"]==0 and min(result[k] for k in ("moving","resumed","visible"))>100, result



def releases_on_switch(page):
    # Each previous scene must release its exact GPU owners, including the
    # detached reflection targets, monitor texture and both settled and airborne snow meshes.
    watch="""()=>{
      const owned=new Map();
      const count=(kind,obj)=>{
        if(!obj || owned.has(obj)) return;
        owned.set(obj,kind);
      };
      stage.scene.traverse(o=>{
        count('geometry',o.geometry);
        for(const m of [].concat(o.material||[])) {
          count('material',m);count('texture',m.map);
        }
        if(o.isInstancedMesh) count('instances',o);
      });
      count('target',stage.depth);count('target',stage.reflection);
      count('target',stage.sun.shadow.map);count('texture',stage.photo);
      const all={},released={};
      for(const [obj,kind] of owned) {
        all[kind]=(all[kind]||0)+1;
        obj.addEventListener('dispose',()=>{released[kind]=(released[kind]||0)+1});
      }
      window.releaseCounts={all,released};
    }"""
    # Warm the same camera poses and formation phases on each visit. A mesh
    # at the back of the house only takes GPU memory once it has been drawn.
    page.evaluate("""()=>{cancelAnimationFrame(raf);raf=0;
      window.previousRaf=window.requestAnimationFrame;window.requestAnimationFrame=()=>0}""")
    baseline=None
    try:
        for name,period in (("clear","day"),("downpour","night"),("after_rain","day"),("clear","dusk"),
                            ("snow","day"),("snow","dusk"),("downpour","night"),("snow","night"),("downpour","night")):
            page.evaluate(watch)
            weather(page,name,period)
            counts=page.evaluate("releaseCounts")
            assert counts["all"]==counts["released"], (name,counts)
            page.evaluate("()=>[.1,3.3,5.8,7].forEach(paintAt)")
            if name=="downpour":
                now=page.evaluate("ConverterWorld.resources()")
                if baseline is None:
                    baseline=now
                assert now==baseline, (baseline,now)
    finally:
        page.evaluate("()=>{window.requestAnimationFrame=previousRaf;delete window.previousRaf}")


def run(preview, executable):
    # Exercise the exact file handed to the reader, including the visible
    # edition and the production engine embedded inside its offline page.
    html=preview.read_text(encoding="utf-8")
    bundled=Path(__file__).resolve().parents[2]/"app/src/main/assets/converter/scene3d.min.js"
    assert re.sub(r"</script", r"<\\/script", bundled.read_text(), flags=re.I) in html
    label=re.search(r'<small id="review-edition">试玩 ([0-9A-F]{8})</small>',html)
    assert label and f"InfoSET 转换器试玩 · {label[1]}</title>" in html
    with sync_playwright() as playwright:
        browser=playwright.chromium.launch(executable_path=executable, args=[
            "--use-angle=swiftshader","--enable-unsafe-swiftshader","--disable-dev-shm-usage"])
        for quality in ("low","high"):
            page=browser.new_page(is_mobile=True,has_touch=True,viewport={"width":390,"height":844})
            errors=[]
            page.on("pageerror", lambda error: errors.append(str(error)))
            page.on("console", lambda msg: errors.append(msg.text) if msg.type=="error" else None)
            page.goto(preview.as_uri()+"?quality="+quality)
            page.wait_for_function("typeof stage!=='undefined' && stage?.diorama")
            assert page.locator("#review-edition").inner_text()==f"试玩 {label[1]}"
            page.evaluate("""window.paintAt=t=>{cancelAnimationFrame(raf);start=performance.now()-1000*t;
                frame(performance.now());cancelAnimationFrame(raf);raf=0}""")
            paint(page,7)
            inspect_environments(page)
            inspect_room_and_route(page)
            inspect_court_and_hillside(page)
            inspect_pool_reflection(page)
            inspect_garden_route(page)
            inspect_pool_window(page)
            inspect_pergola_rain(page)
            releases_on_switch(page)
            winter(page,quality)
            assert not errors, errors
            page.close()
        browser.close()


if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("preview",type=Path)
    parser.add_argument("--chromium")
    options=parser.parse_args()
    run(options.preview.resolve(),options.chromium)
