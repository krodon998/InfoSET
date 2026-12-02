import * as T from "three";
import {panes} from "./workshop.js";

// A folded ceramic shell wraps a recessed cobalt core. The glazing between
// decks stays transparent so kitchen light and the upstairs curtains read at night.
export const porcelain="#f1f7fe", cobalt="#2556ab", ink="#183c67", ice="#89e8ff";

export function shellFinishes(k) {
  k.compact=true;
  k.material("glass").opacity=.18+.11*k.climate.snow;
  k.materials.enamel=new T.MeshStandardMaterial({vertexColors:true,roughness:.43,metalness:.07});
  k.materials.signal=new T.MeshBasicMaterial({vertexColors:true,toneMapped:false});
}
export function blueGlass(k,at,w,h,angle=0) {
  const frame=panes(k,at,w,h,angle,k.root,"#427bb7");
  // Fritted header and graduated blue strips across the tops of the windows.
  k.box([0,h-.09,.006],[w,.18,.037],ink,"enamel",frame);
  for(let i=0;i<3;i++)
    k.box([0,h-.23-i*.045,.023],[w,.015-.003*i,.01],cobalt,"metal",frame);
  k.box([0,.07,0],[w,.12,.09],porcelain,"enamel",frame);
  return frame;
}
function deck(k,x,y,z,w,d,h,corner,color,finish) {
  // Chamfer all four corners; the bevel catches daylight as the camera orbits.
  const X=w/2,Z=d/2,c=corner,shape=new T.Shape();
  const path=[[-X+c,-Z],[X-c,-Z],[X,-Z+c],[X,Z-c],[X-c,Z],[-X+c,Z],[-X,Z-c],[-X,-Z+c]];
  path.forEach(([a,b],i)=>i?shape.lineTo(a,b):shape.moveTo(a,b));shape.closePath();
  const bevel=Math.min(.055,h*.16);
  const g=new T.ExtrudeGeometry(shape,{depth:h,bevelEnabled:true,bevelSize:bevel,bevelThickness:bevel,bevelSegments:2,curveSegments:1});
  g.rotateX(-Math.PI/2);g.translate(x,y,z);
  const colors=new Float32Array(g.attributes.position.count*3),tint=new T.Color(color);
  for(let i=0;i<colors.length;i+=3)tint.toArray(colors,i);
  g.setAttribute("color",new T.BufferAttribute(colors,3));
  const mesh=new T.Mesh(g,k.material(finish));mesh.name="folded-shell";mesh.castShadow=mesh.receiveShadow=true;
  k.root.add(mesh);
}
export function flightDeck(k,x,y,z,w,d,panel=true) {
  deck(k,x,y-.23,z,w-.12,d-.10,.12,.58,ink,"enamel");
  deck(k,x,y-.12,z,w-.05,d-.04,.035,.58,ice,"signal");
  deck(k,x,y-.067,z,w,d,.18,.60,porcelain,"enamel");
  if(!panel) return;
  const width=w*.65, depth=d*.60, cx=x-.18;
  deck(k,cx,y+.15,z,width+.15,depth+.14,.065,.28,ink,"enamel");
  // Individual cobalt photovoltaic cells remain visible from behind and above.
  for(let row=0;row<3;row++) for(let col=0;col<7;col++) {
    if((row===0||row===2)&&(col===0||col===6)) continue;
    const dx=(col-3)*width/7,dz=(row-1)*depth/3;
    k.box([cx+dx,y+.238,z+dz],[width/7-.04,.025,depth/3-.047],
      ["#2c5ea2","#366bb9","#264f94"][(row*2+col)%3],"enamel");
  }
}
export function exoframe(k,x,baseY,z,w,h,d) {
  for(const side of [-1,1]) {
    const outer=x+side*w/2;
    for(const ez of [-1,1]) {
      const face=z+ez*d/2;
      const offset=Math.min(.58,h*.24);
      const elbow=[outer-side*.08,baseY+h*.62,face];
      const foot=[outer-side*offset,baseY,face];
      const shoulder=[outer-side*.02,baseY+h-.05,face];
      k.beam(foot,elbow,.108,porcelain,"enamel");
      k.beam(elbow,shoulder,.108,porcelain,"enamel");
      k.beam([foot[0],foot[1]+.08,face+ez*.088],[elbow[0],elbow[1]-.04,face+ez*.088],.028,ice,"signal");
    }
  }
}

export function weatherMast(k,x,y,z) {
  const hub=k.group("roof-anemometer",[x,y,z]);
  k.beam([0,0,0],[0,.74,0],.039,ink,"metal",hub);
  k.part("tube",[0,.10,0],[.34,.20,.34],porcelain,"enamel",hub);
  const spinner=k.group("wind-cups",[0,.74,0],hub);
  for(let j=0;j<3;j++) {
    const a=j*Math.PI*2/3,dx=.27*Math.cos(a),dz=.27*Math.sin(a);
    k.beam([0,0,0],[dx,0,dz],.022,porcelain,"enamel",spinner);
    k.part("oval",[dx,0,dz],[.16,.11,.18],ice,"enamel",spinner);
  }
  k.motion(spinner,(t,c)=>{spinner.rotation.y=t*(1+5*c.wind);});
}
