import * as T from "three";
import {caseHalf,siteHalf,pool} from "./villa-plan.js";
import {fract} from "./workshop.js";

const smooth=T.MathUtils.smoothstep,mix=T.MathUtils.lerp;
const swaleZ=x=>16.78+.24*Math.sin(.68*x+.3);
function bankPoint(side,t,u) {
  const r=mix(siteHalf,caseHalf,u),x=.35+[t,1,-t,-1][side]*r,z=4.25+[-1,t,1,-t][side]*r;
  const grade=-.13-u*(.64+.12*Math.sin(x*.86+z*.69))+.047*Math.sin(Math.PI*u)*Math.sin(x*.67-z*.47);
  const basin=smooth(z,14.5,15.85)*smooth(x,pool.west-1.18,pool.west+.09)
    *(1-smooth(x,pool.east-.06,pool.east+1.22));
  const bed=-1.025-.11*Math.exp(-(((z-swaleZ(x))/.40)**2));
  return [x,mix(grade,bed,basin),z];
}

// Turf gives way to gravel below the exposed pool window. Loose stones
// and sedges sit on the triangles of the graded bank, including its rear.
export function gardenBank(k) {
  const positions=[],colors=[],n=42,bands=5,snow=k.climate.snow;
  const turf=new T.Color("#71917a"),gravel=new T.Color("#a1a9a3"),powder=new T.Color("#dce9eb");
  const tint=new T.Color(),soil=["#4b5661","#726b63","#8c8170","#596b57"].map(c=>new T.Color(c));
  const vertex=(p,c)=>{positions.push(...p);colors.push(c.r,c.g,c.b);};
  function gravelAmount(x,z){
    return (1-smooth(Math.abs(z-swaleZ(x)),.28,.84))*smooth(x,pool.west-1,pool.west+.26)
      *(1-smooth(x,pool.east-.16,pool.east+1));
  }
  function ground(p) {
    const [x,,z]=p,g=gravelAmount(x,z),grain=.5+.5*Math.sin(x*3.7+z*2.6);
    tint.copy(turf).lerp(gravel,g).multiplyScalar((.82+.24*grain)*(1-.19*k.climate.wet));
    tint.lerp(powder,snow*(.75+.20*grain)*(1-.59*g));vertex(p,tint);
  }
  for(let side=0;side<4;side++) for(let i=0;i<n;i++) {
    const t=2*i/n-1,next=2*(i+1)/n-1;
    for(let j=0;j<bands;j++) {
      const a=bankPoint(side,t,j/bands),b=bankPoint(side,next,j/bands);
      const c=bankPoint(side,t,(j+1)/bands),d=bankPoint(side,next,(j+1)/bands);
      for(const p of [a,b,c,b,d,c]) ground(p);
      const seed=fract((side+1)*.719+(i+3)*.618+(j+1)*.378);
      const p=a.map((v,axis)=>v*.22+b[axis]*.36+c[axis]*.42),[x,y,z]=p,g=gravelAmount(x,z);
      if(x>4 && z>-7.16 && z< -3.48) continue;
      if(seed<(k.low ? .08 : .14)+.60*g) {
        const r=(.075+.16*fract(i*.617+j*.39))*(1-.12*g);
        k.part("rock",[x,y+.047,z],[r*1.58,.103,r],g?"#8b9d9e":"#667976","wet",k.root,[.15,seed*14,.16]);
        if(snow) k.part("oval",[x,y+.084,z],[r*1.41,.044*snow,r*.84],"#e0e9e9","dry");
      }
      if(g>.54 || j!==2 || i%(k.low?11:6)!==2) continue;
      const tuft=k.group("bank-sedges",[x,y-.018,z]);
      for(let blade=0;blade<(k.low?6:10);blade++) {
        const a=blade*2.4+seed*5,h=.14+.20*fract(blade*.618+i*.373);
        k.part("cone",[.065*Math.cos(a),h*.47,.078*Math.sin(a)],[.030,h,.038],
          blade%3?"#829e6c":"#acaa77","dry",tuft,[.42*Math.sin(a),0,-.34*Math.cos(a)]);
      }
      k.motion(tuft,(time,c)=>{tuft.rotation.z=-c.wind*(.09+.07*Math.sin(time*1.9+seed*7));});
    }
    const a=bankPoint(side,t,1),b=bankPoint(side,next,1);
    const levels=[0,.31,.63,.86,1],bottom=-1.20;
    for(let l=0;l<4;l++) {
      const at=(p,u)=>[p[0],mix(bottom,p[1],u),p[2]];
      const v0=at(a,levels[l]),v1=at(b,levels[l]),v2=at(a,levels[l+1]),v3=at(b,levels[l+1]);
      tint.copy(soil[l]).multiplyScalar(.86+.13*Math.sin(i*.74+l));
      for(const v of [v2,v3,v0,v3,v1,v0]) vertex(v,tint);
    }
  }
  const g=new T.BufferGeometry();
  g.setAttribute("position",new T.Float32BufferAttribute(positions,3));g.setAttribute("color",new T.Float32BufferAttribute(colors,3));g.computeVertexNormals();
  const cut=new T.Mesh(g,new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}));
  cut.name="garden-cut-bank";cut.receiveShadow=true;k.root.add(cut);
}
