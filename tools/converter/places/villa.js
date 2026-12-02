import * as T from "three";
import {shellFinishes, flightDeck, exoframe, blueGlass, weatherMast, porcelain, cobalt, ink} from "./villa-shell.js";
import { rainCourt, hillsideStudio, houseDetails, cedar } from "./villa-estate.js";
import {wood,dark,stone,cream,brass,blue,lamp,fract,table,seat,cup,cloth,eaves,lampStand} from "./workshop.js";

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
    const distance=11.65/Math.max(Math.abs(dx),Math.abs(dz))+band*8;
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
  for(let i=0;i<4;i++) k.slab([0,.05+i*.19,-3.15-i*.32],[10.7,.29+i*.22,.74],"#6b775d");
  for(let i=0;i<9;i++){
    const x=-4.87+.18*Math.sin(i*1.6),z=-2.5+i*.68;
    k.part("rock",[x,.16,z],[.72,.53,.80],"#4f6157","wet",k.root,[0,i,.14]);
    k.part("rock",[x+.10,.45,z+.12],[.57,.39,.66],"#687b50","dry");
  }
  k.box([0,.38,-3.05],[9.3,.86,.2],stone,"wet");
  for (let i=0;i<9;i++) {
    const x=-7.65+i*1.71, z=-3.79+.26*Math.sin(i*2.4);
    cedar(k,x,.71,z,2.5+1.95*fract(i*.61+.32),i);
  }
  for(let i=0;i<20;i++) k.part("rock",[-5.1+fract(i*.614)*10,.15,-2.81+fract(i*.71)*.55],
    [.23+fract(i*.31)*.32,.26,.42],"#747962","wet");
  k.slab([-.5,.34,-.88],[7.8,.49,3.95],porcelain);
  k.slab([-.55,.55,1.15],[7.8,.17,1.26],ink);
  for(let i=0;i<25;i++) k.box([-4.27+i*.31,.642,1.16],[.015,.008,1.25],"#6486a1","wet");
  k.box([-.62,1.50,-2.73],[7.65,1.91,.15],"#b6c4d0");
  for(const x of [-4.28,-1.72,1.52,3.15]) k.box([x,1.53,-.79],[.16,1.96,3.65],x===-1.72?ink:porcelain);
  // Room dividers terminate above a waist-high opening towards the front.
  blueGlass(k,[-.55,.59,.94],7.6,1.93);
  blueGlass(k,[3.23,.59,-.87],3.55,1.92,Math.PI/2);
  flightDeck(k,-.50,2.62,-.80,8.85,4.37,false);
  exoframe(k,-.50,.56,-.80,8.20,1.98,3.89);
  k.box([-1.55,2.452,1.13],[5.68,.043,.07],lamp,"glow");
  k.box([-2.58,.60,-.32],[2.15,.045,1.55],"#375c93");
  seat(k,-2.69,.61,-1.32,2.12); table(k,-2.59,.62,-.16,1.15,.60,.38);
  cup(k,-2.27,1.07,-.19);
  for(const s of [-1,1]) k.box([-2.77+s*.102,1.092,-.10],[.21,.027,.26],cream,"dry",k.root,[0,.15,s*.14]);
  lampStand(k,-3.91,.61,-.54,1.38);
  const trace=table(k,-.10,.59,.16,1.8,.72,.75);
  k.box([-.25,1.66,-.07],[.79,.46,.055],dark);
  k.box([-.25,1.66,-.035],[.69,.36,.01],"#476578","metal");
  k.beam([-.87,1.39,.20],[-.86,1.89,.08],.025,brass);
  k.beam([-.86,1.89,.08],[-.58,1.81,.14],.026,brass);
  k.part("cone",[-.56,1.77,.14],[.21,.15,.21],lamp,"glow");
  for(const x of [-3.25,-.18]){
    k.box([x,2.41,-1.38],[1.54,.05,.18],lamp,"glow");
    k.box([x,1.68,-2.62],[1.49,.80,.035],"#c2ad94");
  }
  // A shaded reading light and two recessed amber niches stay visible
  // behind the blue frit, even from the far side of the reflecting court.
  for(const x of [-3.35,-2.54]) {
    k.box([x,1.74,-2.61],[.61,.58,.11],ink,"enamel");
    k.box([x,1.74,-2.54],[.47,.45,.028],"#e2a064","glow");
    k.box([x,1.74,-2.51],[.034,.46,.04],ink,"enamel");
  }
  k.box([-3.97,1.77,-.05],[.28,.38,.28],"#ffbb78","glow");
  k.point([-.36,1.94,-.07],19); k.point([-3.05,1.66,-.35],22);
  const top=-1.55;
  k.slab([top,2.82,-1.22],[4.8,.21,2.7],cobalt,k.root,false);
  k.box([top,3.55,-2.51],[4.66,1.53,.13],porcelain);
  blueGlass(k,[top,2.91,.03],4.62,1.46);
  blueGlass(k,[.72,2.91,-1.23],2.5,1.46,Math.PI/2);
  k.box([-2.64,3.08,-1.35],[1.62,.31,1.55],cream);
  k.box([-2.63,3.26,-1.08],[1.68,.085,.98],"#557bab");
  for(let j=0;j<10;j++) k.box([-.55+j*.10,3.24,-2.28],[.08,.48+.1*fract(j*.618),.22],
    [cream,blue,wood][j%3]);
  flightDeck(k,top,4.54,-1.24,5.56,3.27);
  exoframe(k,top,2.90,-1.24,4.93,1.54,2.76);
  weatherMast(k,-3.51,4.67,-1.88);
  cloth(k,"living-room-sheers",[.98,2.46,.82],.87,1.72,"#e0efff");
  cloth(k,"upstairs-drape",[-3.37,4.31,-.03],.67,1.38,"#adc9e5");
  for(let i=0;i<13;i++) {
    k.box([1.98,.68+i*.167,.64-i*.236],[.86,.14,.32],porcelain);
    if(i%3===0) k.box([2.40,.77+i*.167,.69-i*.236],[.037,.06,.16],lamp,"glow");
  }
  k.beam([2.48,1.50,.77],[2.48,3.52,-2.24],.034,brass);
  houseDetails(k);
  const chair=k.group("gust-at-terrace-chair",[2.68,.64,1.25]);
  seat(k,0,0,0,.68,chair);
  k.motion(chair,(t,c)=>{chair.rotation.y=-.29+.035*c.wind*Math.sin(t*2.1);});
  eaves(k,[-.55,2.48,1.28],8.08,1.9);
  eaves(k,[top,4.37,.32],4.98,1.50);
  k.beam([3.52,2.57,.80],[3.52,.55,.80],.09,dark);
  k.beam([3.52,.55,.80],[3.42,.47,1.11],.08,dark);
  eaves(k,[3.42,.47,1.13],.18,.41);
  // The cube rests on the section cut. The full observation envelope is fixed
  // over the reflecting court, clear of both roof overhangs even on rotation.
  const center=[.35,10.45,4.25], half=11.65;
  return {
    target:center, frame:[...center,half], clearRadius:5.15, displayPitch:.25, displayAzimuth:-.34,
    framingFocus:[.12,2.65,3.25], eye:[6.5,12.4,26.6],
    water:[-1.78,.22,8.70,9.60,13.87], glint:[.35,.273,4.63],
    builtFoundation:true, trace,
  };
}
