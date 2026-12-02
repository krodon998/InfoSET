import * as T from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import { conditionsFor } from "../weather.js";
import { localClock } from "../atmosphere.js";

export const wood = "#a27954", dark = "#39474b", stone = "#a2a398", cream = "#e4d9bd",
  leaf = "#657d48", brass = "#c19355", blue = "#567f89", lamp = "#ffc37c";
const shapes = {
  box: new T.BoxGeometry(), oval: new T.SphereGeometry(.5, 12, 8),
  rock: new T.DodecahedronGeometry(.5), tube: new T.CylinderGeometry(.5,.5,1,12),
  cone: new T.ConeGeometry(.5,1,10), ring: new T.TorusGeometry(.45,.055,6,20),
};
const mobileShapes = {
  ...shapes, oval:new T.SphereGeometry(.5,7,4), tube:new T.CylinderGeometry(.5,.5,1,7),
  cone:new T.ConeGeometry(.5,1,6), ring:new T.TorusGeometry(.45,.055,4,10),
};
const up = new T.Vector3(0,1,0);
export const v = (a) => new T.Vector3(...a);
export const fract = (n) => n - Math.floor(n);

// Bake geometry per moving assembly and finish. Colour lives on vertices, so
// hundreds of boards, book spines or leaves need only a few mobile draw calls.
export class Workshop {
  constructor(weather, low) {
    this.root = new T.Group();
    this.climate = conditionsFor(weather);
    this.low = low;
    this.batches = new Map();
    this.motions = [];
    this.materials = {};
    this.ghosts = [];
    this.lights = [];
  }
  group(name, at, parent=this.root) {
    const g = new T.Group();
    g.name = name;
    g.position.fromArray(at);
    parent.add(g);
    return g;
  }
  motion(node, update, far=false) {
    this.motions.push({node, update, far, radius:0});
  }
  material(finish) {
    if (this.materials[finish]) return this.materials[finish];
    const c = this.climate;
    const opts = { vertexColors:true, roughness:.78 };
    if (finish === "wet") Object.assign(opts,{roughness:.8-.62*c.wet,metalness:.06+.22*c.wet});
    if (finish === "metal") Object.assign(opts,{roughness:.37,metalness:.46});
    if (finish === "glass") Object.assign(opts,{roughness:.14,metalness:.15,transparent:true,opacity:.11+.11*c.snow,depthWrite:false,side:T.DoubleSide});
    if (finish === "drop") Object.assign(opts,{roughness:.14,transparent:true,opacity:.56,depthWrite:false});
    if (finish === "glow") Object.assign(opts,{emissive:lamp,emissiveIntensity:c.lamps*1.35});
    return this.materials[finish] = new T.MeshStandardMaterial(opts);
  }
  part(shape, at, size, color, finish="dry", parent=this.root, rotation=[0,0,0]) {
    const source = typeof shape === "string" ? (this.compact && this.low ? mobileShapes : shapes)[shape] : shape;
    const geo = source.index ? source.toNonIndexed() : source.clone();
    geo.deleteAttribute("uv");
    const quat = rotation.isQuaternion ? rotation : new T.Quaternion().setFromEuler(new T.Euler(...rotation));
    geo.applyMatrix4(new T.Matrix4().compose(v(at),quat,v(size)));
    const tint = new T.Color(color);
    if (finish === "wet") tint.multiplyScalar(1-.15*this.climate.wet);
    const attr = new T.Float32BufferAttribute(new Float32Array(geo.attributes.position.count*3),3);
    for(let i=0;i<attr.count;i++) attr.setXYZ(i,tint.r,tint.g,tint.b);
    geo.setAttribute("color",attr);
    if(!this.batches.has(parent)) this.batches.set(parent,new Map());
    const batches = this.batches.get(parent);
    if(!batches.has(finish)) batches.set(finish,[]);
    batches.get(finish).push(geo);
  }
  box(at,size,color,finish,parent,rot) { this.part("box",at,size,color,finish,parent,rot); }
  beam(a,b,r,color,finish="metal",parent=this.root) {
    const dir=v(b).sub(v(a));
    const length=dir.length(), mid=v(a).lerp(v(b),.5);
    this.part("tube",mid.toArray(),[r*2,length,r*2],color,finish,parent,new T.Quaternion().setFromUnitVectors(up,dir.normalize()));
  }
  slab(at,size,color,parent=this.root,exposed=true) {
    this.box(at,size,color,"wet",parent);
    if(exposed && this.climate.snow) this.box([at[0],at[1]+size[1]/2+.018,at[2]],
      [size[0]*.997,.035+.045*this.climate.snow,size[2]*.997],"#dde6e7","dry",parent);
  }
  point(at,power=14) {
    const light=new T.PointLight(lamp,power*this.climate.lamps,6,1.6);
    light.position.fromArray(at); this.root.add(light); this.lights.push(light);
  }
  finish(target) {
    if (this.compact && this.low) {
      const moving=new Set(this.motions.map(m=>m.node));
      this.root.updateMatrixWorld(true);
      const fixed=this.batches.get(this.root) || new Map();
      this.batches.set(this.root,fixed);
      // Bake the static frames of nested glazing into the house. Their child
      // rain streaks, and every assembly with a moving ancestor, keep local space.
      for(const [parent,batches] of this.batches) {
        if(parent===this.root) continue;
        let ancestor=parent;
        while(ancestor && !moving.has(ancestor)) ancestor=ancestor.parent;
        if(ancestor) continue;
        for(const [finish,parts] of batches) {
          if(!fixed.has(finish)) fixed.set(finish,[]);
          for(const g of parts) fixed.get(finish).push(g.applyMatrix4(parent.matrixWorld));
        }
        this.batches.delete(parent);
      }
    }
    for(const [parent,batches] of this.batches) for(const [kind,parts] of batches) {
      const geo=mergeGeometries(parts);
      const mesh=new T.Mesh(geo,this.material(kind));
      mesh.name=kind; mesh.castShadow=kind!=="glass" && kind!=="drop"; mesh.receiveShadow=true;
      parent.add(mesh); parts.forEach(p=>p.dispose());
    }
    this.batches.clear();
    this.root.updateMatrixWorld(true);
    for(const m of this.motions) m.radius=m.node.getWorldPosition(new T.Vector3()).distanceTo(target);
  }
  tick(clock) {
    for(const m of this.motions) m.update(localClock(this.low && m.far ? 0 : clock,m.radius),this.climate);
  }
}

export function table(k,x,y,z,w=1.4,d=.75,h=.73,parent=k.root) {
  k.box([x,y+h,z],[w,.09,d],wood,"dry",parent);
  for(const dx of [-.4,.4]) for(const dz of [-.35,.35])
    k.box([x+dx*w,y+h/2,z+dz*d],[.06,h,.06],dark,"metal",parent);
  return [x,y+h+.055,z];
}
export function seat(k,x,y,z,width=1.45,parent=k.root) {
  k.box([x,y+.24,z],[width*.86,.33,.51],wood,"dry",parent);
  k.box([x,y+.46,z],[width,.2,.69],blue,"dry",parent);
  k.box([x,y+.7,z-.29],[width,.42,.14],blue,"dry",parent,[-.09,0,0]);
}
export function cup(k,x,y,z,parent=k.root) {
  k.part("tube",[x,y+.10,z],[.17,.20,.17],cream,"dry",parent);
  k.part("tube",[x,y+.201,z],[.143,.008,.143],"#71513a","wet",parent);
  k.part("ring",[x+.101,y+.116,z],[.10,.13,.09],cream,"dry",parent);
}
export function panes(k,at,w,h,angle=0,parent=k.root,glassColor="#9acdd2", runnels=true) {
  const g=k.group("glazing",at,parent); g.rotation.y=angle;
  k.box([0,h/2,0],[w,h,.025],glassColor,"glass",g);
  const count=Math.ceil(w/1.35);
  for(let i=0;i<=count;i++) k.box([-w/2+w*i/count,h/2,0],[.045,h+.04,.07],dark,"metal",g);
  for(const y of [0,h]) k.box([0,y,0],[w,.055,.07],dark,"metal",g);
  if(runnels && (k.climate.wet>.3 || k.climate.snow)) {
    const streaks=k.group("pane-runnels",[0,0,.026],g);
    const n=Math.ceil(w*(k.low?3:8)*(.4+k.climate.wet));
    for(let i=0;i<n;i++) {
      const x=(fract(i*.618+.17)-.5)*w*.97, y=(.13+.76*fract(i*.754+.23))*h;
      k.part("oval",[x,y,0],[.013,.045+.21*fract(i*.38),.013],"#a7ced1","drop",streaks);
    }
    k.motion(streaks,t=>{streaks.position.y=-.05+.05*Math.cos(t*1.4);});
  }
  return g;
}
export function tree(k,at,h,seed=0) {
  const trunk=k.group("trunk",at);
  k.beam([0,0,0],[.07*h,h*.60,0],h*.034,"#675544","dry",trunk);
  const bough=k.group("wind-bent-crown",[.06*h,h*.45,0],trunk);
  for(let i=0;i<8;i++) {
    const a=i*2.4+seed, f=1-i/10, dx=Math.cos(a)*h*.27*f,dz=Math.sin(a)*h*.27*f,dy=h*(.06+i*.061);
    k.beam([0,dy*.7,0],[dx,dy,dz],h*.014,"#75634e","dry",bough);
    k.part("rock",[dx,dy+.08*h,dz],[h*.38*f,h*.32*f,h*.39*f],["#4c684b","#799060","#567654","#92a36d"][i%4],"dry",bough,[0,a,.2]);
    if(k.climate.snow) k.part("rock",[dx,dy+.18*h*f,dz],[h*.33*f,.09*h*f,h*.34*f],"#dfe9e7","dry",bough);
  }
  k.motion(bough,(t,c)=>{bough.rotation.z=-c.wind*(.11+.07*Math.sin(t*2.7+seed)); bough.rotation.x=.04*Math.sin(t*1.9+seed);});
}
export function cloth(k,name,at,w,h,color,parent=k.root,exposure=1) {
  const geo=new T.PlaneGeometry(w,h,k.low?6:12,8);
  geo.translate(0,-h/2,0);
  const p=geo.attributes.position, rest=p.array.slice();
  const mesh=new T.Mesh(geo,new T.MeshStandardMaterial({color,roughness:.91,side:T.DoubleSide}));
  mesh.name=name;mesh.position.fromArray(at);parent.add(mesh);
  k.motion(mesh,(t,c)=>{
    const wind=c.wind*exposure;
    for(let i=0;i<p.count;i++){
      const x=rest[i*3],y=rest[i*3+1],v=-y/h;
      p.setXYZ(i,x+.09*wind*v*v,y+.08*v*wind,
        .055*Math.cos(x*27)+wind*v*(.24+.15*Math.sin(t*2.8+x*4-v*2))+.12*wind*Math.sin(Math.PI*v));
    }
    p.needsUpdate=true; geo.computeVertexNormals();
  });
  return mesh;
}
export function eaves(k,at,w,h,angle=0) {
  if(k.climate.rain===0) return;
  const rail=k.group("runoff",at); rail.rotation.y=angle;
  const n=Math.max(4,Math.round(w*(k.low?4:9)*k.climate.rain));
  const bands=k.compact && k.low ? 1 : 3;
  for(let band=0;band<bands;band++){
    const flow=k.group("falling-water",[0,0,0],rail);
    for(let i=band;i<n;i+=bands) {
      const x=w*((i+.5)/n-.5),length=(.2+.65*fract(i*.683+.24))*h*k.climate.rain;
      k.part("oval",[x,-length*.5,0],[.022+.013*fract(i*.44),length,.021],"#afd3db","drop",flow);
      k.part("oval",[x,-length-.13,0],[.031,.075,.031],"#d1e2df","drop",flow);
    }
    k.motion(flow,t=>{flow.scale.y=.82+.16*Math.sin(t*7+band*2);});
  }
}
export function ripples(k,x,y,z,span,n=8) {
  for(let g=0;g<3;g++){
    const rings=k.group("splash-crowns",[x,y,z]);
    for(let i=g;i<n;i+=3){
      const dx=(fract(i*.618+.15)-.5)*span,dz=(fract(i*.753+.13)-.5)*span*.58;
      k.part("ring",[dx,0,dz],[.24,.24,.12],"#a3ced1","drop",rings,[Math.PI/2,0,0]);
      if(k.climate.rain>.2) for(let j=0;j<5;j++){
        const a=j*1.257; k.part("oval",[dx+.1*Math.cos(a),.08+.045*fract(i+j*.62),dz+.1*Math.sin(a)],[.025,.10,.025],"#bedce3","drop",rings,[.3*Math.sin(a),0,-.3*Math.cos(a)]);
      }
    }
    k.motion(rings,t=>{rings.scale.y=.48+.85*(.5+.5*Math.sin(t*(2+3*k.climate.rain)+g*2));rings.position.y=y+.014*Math.sin(t*3+g);});
  }
}
export function lampStand(k,x,y,z,h=1.4) {
  k.part("tube",[x,y+.035,z],[.32,.07,.32],dark,"metal");
  k.beam([x,y,z],[x,y+h,z],.033,brass);
  k.part("cone",[x,y+h,z],[.49,.36,.49],lamp,"glow");
}

