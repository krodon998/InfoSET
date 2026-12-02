import * as T from "three";
import {wood,dark,stone,cream,brass,blue,lamp,fract,table,seat,cup,panes,tree,cloth,eaves,ripples,lampStand} from "./workshop.js";

// Continuous ridgelines surround the house, including the reverse view.
// The nearest shoulder is terraced down to the original pool elevation.
function highlands(k) {
  const earth=new T.PlaneGeometry(37,37,34,34);
  earth.rotateX(-Math.PI/2);
  const p=earth.attributes.position, colours=[];
  const fern=new T.Color("#52694f"), shale=new T.Color("#74796b");
  for(let i=0;i<p.count;i++){
    const x=p.getX(i),z=p.getZ(i);
    const outside=Math.min(1,Math.max(0,Math.abs(x)-4.85,Math.abs(z)-3.75)*.37);
    const y=-.31+outside*(-.54+.64*Math.sin(x*.53)*Math.cos(z*.42)-z*.115);
    p.setY(i,y);
    const c=fern.clone().lerp(shale,.4+.25*Math.sin(x*1.14+z*.53)+.16*Math.cos(z*1.72));
    colours.push(c.r,c.g,c.b);
  }
  earth.setAttribute("color",new T.Float32BufferAttribute(colours,3));
  earth.computeVertexNormals();
  const land=new T.Mesh(earth,new T.MeshStandardMaterial({vertexColors:true,roughness:.82}));
  land.name="forested-hillside";land.receiveShadow=true;k.root.add(land);
  for (let layer=0; layer<3; layer++) {
    const vertices=[], colors=[];
    const segments=72, radius=13+layer*12;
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
  for(let i=0;i<(k.low?32:88);i++){
    const a=i*2.39996, r=9+6*fract(i*.733);
    const x=Math.sin(a)*r,z=Math.cos(a)*r,h=1.4+2.7*fract(i*.592+.1);
    k.part("cone",[x,.33*h-.45,z],[h*.57,h*.91,h*.57],"#3b5853","dry");
    k.part("cone",[x,.67*h-.45,z],[h*.42,h*.77,h*.42],"#536e64","dry");
  }
}

export function villa(k) {
  // The rear retaining wall supports the bedroom. The living room opens onto
  // a lower terrace, with the reflecting pool set into the ground in front.
  highlands(k);
  k.slab([0,-.32,0],[10.9,.61,8.6],"#60665c");
  for(let i=0;i<4;i++) k.slab([0,.05+i*.19,-3.15-i*.32],[10.7,.29+i*.22,.74],"#6b775d");
  for(let i=0;i<9;i++){
    const x=-4.87+.18*Math.sin(i*1.6),z=-2.5+i*.68;
    k.part("rock",[x,.16,z],[.72,.53,.80],"#4f6157","wet",k.root,[0,i,.14]);
    k.part("rock",[x+.10,.45,z+.12],[.57,.39,.66],"#687b50","dry");
  }
  k.box([0,.38,-3.05],[9.3,.86,.2],stone,"wet");
  for(let i=0;i<11;i++){
    const x=-5+i*.95,z=-3.4+.32*Math.sin(i*2);
    tree(k,[x,.75,z],2.5+2.7*fract(i*.617+.21),i);
  }
  for(let i=0;i<20;i++) k.part("rock",[-5.1+fract(i*.614)*10,.15,-2.81+fract(i*.71)*.55],
    [.23+fract(i*.31)*.32,.26,.42],"#747962","wet");
  k.slab([-.5,.34,-.88],[7.8,.49,3.95],"#ada89a");
  k.slab([-.55,.55,1.15],[7.8,.17,1.26],wood);
  for(let i=0;i<25;i++) k.box([-4.27+i*.31,.642,1.16],[.015,.008,1.25],"#645342","wet");
  k.box([-.62,1.50,-2.73],[7.65,1.91,.15],"#9a826d");
  for(const x of [-4.28,-1.72,1.52,3.15]) k.box([x,1.53,-.79],[.16,1.96,3.65],x===-1.72?wood:stone);
  // Room dividers terminate above a waist-high opening towards the front.
  panes(k,[-.55,.59,.94],7.6,1.93);
  panes(k,[3.23,.59,-.87],3.55,1.92,Math.PI/2);
  k.slab([-.50,2.61,-.80],[8.25,.25,4.15],"#c2c0ae");
  k.box([-1.55,2.452,1.13],[5.68,.043,.07],lamp,"glow");
  k.box([-2.58,.60,-.32],[2.15,.045,1.55],"#a35e48");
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
    k.box([x,1.68,-2.62],[1.49,.80,.035],"#b78960");
  }
  k.point([-.36,1.94,-.07],19); k.point([-3.05,1.66,-.35],22);
  const top=-1.55;
  k.slab([top,2.82,-1.22],[4.8,.21,2.7],wood,k.root,false);
  k.box([top,3.55,-2.51],[4.66,1.53,.13],wood);
  panes(k,[top,2.91,.03],4.62,1.46);
  panes(k,[.72,2.91,-1.23],2.5,1.46,Math.PI/2);
  k.box([-2.64,3.08,-1.35],[1.62,.31,1.55],cream);
  k.box([-2.63,3.26,-1.08],[1.68,.085,.98],"#6f8989");
  for(let j=0;j<10;j++) k.box([-.55+j*.10,3.24,-2.28],[.08,.48+.1*fract(j*.618),.22],
    [cream,blue,wood][j%3]);
  k.slab([top,4.51,-1.24],[5.14,.24,3.09],"#7b8380");
  cloth(k,"living-room-sheers",[.98,2.46,.82],.87,1.72,"#ede1c8");
  cloth(k,"upstairs-drape",[-3.37,4.31,-.03],.67,1.38,"#d5c8b0");
  for(let i=0;i<13;i++) {
    k.box([1.98,.68+i*.167,.64-i*.236],[.86,.14,.32],wood);
    if(i%3===0) k.box([2.40,.77+i*.167,.69-i*.236],[.037,.06,.16],lamp,"glow");
  }
  k.beam([2.48,1.50,.77],[2.48,3.52,-2.24],.034,brass);
  // Low pool lip, overflow slot, open scupper and grate at the end of the run.
  for(const x of [-2.90,2.90]) k.slab([x,.15,2.76],[.19,.29,2.43],stone);
  for(const z of [1.57,3.96]) k.slab([0,.15,z],[5.95,.29,.16],stone);
  k.slab([0,.044,2.75],[5.7,.045,2.28],"#416568",k.root,false);
  k.box([3.42,.065,2.54],[.32,.1,3.12],dark,"wet");
  if(k.climate.wet>.28) {
    const current=k.group("water-through-storm-drain",[3.42,.126,1.21]);
    for(let i=0;i<13;i++) k.part("oval",[(i%3-1)*.06,0,i*.17],[.022,.012,.16],"#a2c1c6","drop",current);
    k.motion(current,(t,c)=>{current.position.z=1.21+.16*fract(t*(2+3*c.rain));});
  }
  for(let i=0;i<16;i++) k.box([3.42,.132,1.11+i*.192],[.36,.035,.035],stone,"metal");
  for(let i=0;i<8;i++) k.slab([4.37,.1+i*.084,3.65-i*.57],[1.3,.17+i*.15,.54],stone);
  const chair=k.group("gust-at-terrace-chair",[2.68,.64,1.25]);
  seat(k,0,0,0,.68,chair);
  k.motion(chair,(t,c)=>{chair.rotation.y=-.29+.035*c.wind*Math.sin(t*2.1);});
  eaves(k,[-.55,2.48,1.28],8.08,1.9);
  eaves(k,[top,4.37,.32],4.98,1.50);
  k.beam([3.52,2.57,.80],[3.52,.55,.80],.09,dark);
  k.beam([3.52,.55,.80],[3.42,.47,1.11],.08,dark);
  eaves(k,[3.42,.47,1.13],.18,.41);
  ripples(k,0,.17,2.74,4.75,k.low?10:30);
  return {target:[.10,2.07,2.04],trace,water:[0,.125,2.76,5.62,2.19],
    frame:[0,2.65,0,5.9],eye:[5.9,7.0,13.6],glint:[.1,.14,2.35]};
}

