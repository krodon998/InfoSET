import * as T from "three";
import {shellFinishes} from "./villa-shell.js";
import {rainCourt, hillsideStudio, serviceWall, cedar} from "./villa-estate.js";
import {residence} from "./villa-interior.js";
import {carport} from "./villa-carport.js";
import {weatherOnVilla} from "./villa-weather.js";
import {pool, caseHalf, siteHalf} from "./villa-plan.js";
import {fract} from "./workshop.js";

// Continuous ridgelines surround the house, including the reverse view.
// The nearest shoulder is terraced down to the original pool elevation.
function highlands(k) {
  for (let layer=0; layer<3; layer++) {
    const vertices=[], colors=[];
    const segments=80, radius=26+layer*12;
    const color=new T.Color(["#314e54","#425f6a","#617984"][layer]);
    const ridge=(i,high)=>{
      const a=i/segments*Math.PI*2;
      const profile=3.9+2.1*Math.sin(a*3+.8*layer)+1.24*Math.sin(a*7+layer)+.65*Math.cos(a*13);
      const r=radius+(high?1: -4.5)+.9*Math.sin(a*5+layer);
      return [Math.sin(a)*r,high?profile*(1+.28*layer):-1.12,Math.cos(a)*r];
    };
    for(let i=0;i<segments;i++){
      for(const [j,high] of [[i,0],[i,1],[i+1,1],[i,0],[i+1,1],[i+1,0]]) {
        vertices.push(...ridge(j,high));
        const shade=.67+.19*high+.12*Math.sin(i*.85);
        colors.push(color.r*shade,color.g*shade,color.b*shade);
      }
    }
    const g=new T.BufferGeometry();
    g.setAttribute("position",new T.Float32BufferAttribute(vertices,3));
    g.setAttribute("color",new T.Float32BufferAttribute(colors,3));
    g.computeVertexNormals();
    const ridgeMesh=new T.Mesh(g,new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}));
    ridgeMesh.name="mountain-ridge";k.root.add(ridgeMesh);
  }
  const ground=[], shades=[];
  function bank(i,band) {
    const a=i*Math.PI/32, dx=Math.cos(a),dz=Math.sin(a);
    const distance=caseHalf/Math.max(Math.abs(dx),Math.abs(dz))+band*8;
    const y=-1.23+(band?(.6+Math.sin(a*5+band)*.72)*Math.min(1,band):0);
    return [.35+dx*distance,y,4.25+dz*distance];
  }
  for(let band=0;band<7;band++) for(let i=0;i<64;i++){
    const color=new T.Color().setHSL(.51+.018*Math.cos(i),.21,.18+.035*Math.sin(i*.81+band));
    for(const [di,db] of [[0,0],[1,0],[0,1],[1,0],[1,1],[0,1]]) {
      ground.push(...bank(i+di,band+db));shades.push(color.r,color.g,color.b);
    }
  }
  const soil=new T.BufferGeometry();soil.setAttribute("position",new T.Float32BufferAttribute(ground,3));
  soil.setAttribute("color",new T.Float32BufferAttribute(shades,3));soil.computeVertexNormals();
  const shoulder=new T.Mesh(soil,new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}));
  shoulder.name="mountain-shoulder";k.root.add(shoulder);
  // Grade the outer mountainside down from the developed square to the cut.
  // The bank below the front pool window stays low enough to reveal its liner.
  const pos=[],rgb=[];
  for(let side=0;side<4;side++) for(let j=0;j<24;j++) {
    const corner=(index,strip)=>{
      const t=index/12-1, r=siteHalf+(caseHalf-siteHalf)*strip;
      const dx=[t,1,-t,-1][side]*r,dz=[-1,t,1,-t][side]*r;
      const x=.35+dx,z=4.25+dz;
      const front=side===2, pocket=front && x>pool.west-.55 && x<pool.east+.45;
      let y=strip===0?(pocket?-1.09:-.13):-.79+.12*Math.sin(x*.91+z*.73);
      if(front) y=Math.min(y,pocket?-1.09:-.51);
      return [x,y,z];
    };
    const add=(a,b,c,color)=>{
      const tint=new T.Color(color);
      for(const pt of [a,b,c]) {pos.push(...pt);rgb.push(tint.r,tint.g,tint.b);}
    };
    const a=corner(j,0),b=corner(j+1,0),c=corner(j,1),d=corner(j+1,1);
    const top=k.climate.snow?(j%3?"#ccdce4":"#bdd0d9"):(j%3?"#576e62":"#63786a");
    add(a,b,c,top);add(b,d,c,top);
    const bottomA=[c[0],-1.20,c[2]],bottomB=[d[0],-1.20,d[2]];
    add(c,d,bottomA,"#485653");add(d,bottomB,bottomA,"#4d5d5b");
  }
  const cut=new T.BufferGeometry();cut.setAttribute("position",new T.Float32BufferAttribute(pos,3));
  cut.setAttribute("color",new T.Float32BufferAttribute(rgb,3));cut.computeVertexNormals();
  const slope=new T.Mesh(cut,new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}));
  slope.name="garden-cut-bank";k.root.add(slope);
  for(let i=0;i<(k.low?32:88);i++){
    const a=i*2.39996, r=19+7*fract(i*.733);
    const x=Math.sin(a)*r,z=Math.cos(a)*r,h=1.4+2.7*fract(i*.592+.1);
    k.part("cone",[x,.33*h-.45,z],[h*.57,h*.91,h*.57],"#3b5853","dry");
    k.part("cone",[x,.67*h-.45,z],[h*.42,h*.77,h*.42],"#536e64","dry");
  }
}

export function villa(k) {
  // The rear retaining wall supports the bedroom. The living room opens onto
  // a lower terrace, with the reflecting pool set into the ground in front.
  shellFinishes(k);
  highlands(k);
  rainCourt(k);
  hillsideStudio(k);
  // A clear service apron runs behind the house. Retaining walls and trees
  // start uphill of its back door, rather than inside the bedroom or landing.
  for(let i=0;i<3;i++) {
    k.slab([-1.06,.01+i*.17,-5.57-i*.58],[8.52,.27+i*.28,.57],"#738078");
  }
  k.box([.44,.39,-4.90],[1.26,.42,.57],"#91a0a7","dry");
  k.box([.44,.25,-5.31],[1.26,.25,.28],"#95a8ac","dry");
  for(let i=0;i<4;i++) {
    const x=-7.72+i*1.78,z=-5.49+.16*Math.sin(i*2.4);
    cedar(k,x,.37,z,2.65+1.50*fract(i*.61+.32),i);
  }
  cedar(k,6.65,-.31,-8.82,3.28,7);
  cedar(k,10.80,-.32,-8.47,3.74,8);
  cedar(k,-6.73,.19,-3.77,3.44,6);
  const trace=residence(k);
  serviceWall(k);
  carport(k);
  weatherOnVilla(k);
  // The cube rests on the section cut. The full observation envelope is fixed
  // over the reflecting court, clear of both roof overhangs even on rotation.
  const half=caseHalf, center=[.35,half-1.20,4.25];
  return {
    target:center, frame:[...center,half], clearRadius:5.15, displayPitch:.18, displayAzimuth:-.55,
    framingFocus:[.12,2.65,3.25], eye:[6.5,12.4,26.6],
    water:[(pool.west+pool.east)/2,pool.water,(pool.back+pool.front)/2,pool.east-pool.west,pool.front-pool.back],
    waterEcho:[.35,pool.water+1.18,4.63],
    builtFoundation:true, trace,
  };
}
