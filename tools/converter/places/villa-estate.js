import * as T from "three";
import {brass, cream, dark, wood, lamp, fract, eaves, cloth, table, cup} from "./workshop.js";

import {flightDeck, exoframe, blueGlass, porcelain, cobalt, ink, ice} from "./villa-shell.js";

const slate = ["#697f9c", "#879cb6", "#a1b8cc", "#748eaa"];
const basalt = ["#364950", "#536360", "#626c65", "#455959"];
const amber = "#ffb259";
const tau = Math.PI*2;
const gust = t => .56+.24*Math.sin(1.88*t-.4)+.15*Math.sin(3.71*t+.6);

function flagstones(k,x,z,w,d,y,cols,rows) {
  const pitch=w/cols, depth=d/rows;
  k.box([x,y-.08,z],[w,.14,d],"#303f42","wet");
  for(let row=0;row<rows;row++) {
    const offset=row%2 ? -.5 : 0;
    for(let col=0;col<cols+(row%2);col++) {
      const left=Math.max(0,col+offset), right=Math.min(cols,col+offset+1);
      k.slab([x-w/2+(left+right)*pitch/2,y,z-d/2+(row+.5)*depth],
        [(right-left)*pitch-.026,.065,depth-.028],slate[(col*7+row*3)%4]);
    }
  }
}
function plinth(k,x,z,w,d) {
  k.box([x,-.59,z],[w,1.06,d],"#415156","wet");
  k.box([x,-1.14,z],[w,.12,d],"#273c44","metal");
}
function bollard(k,x,y,z,height=.86) {
  k.part("tube",[x,y+.045,z],[.32,.09,.32],dark,"metal");
  k.part("tube",[x,y+height*.44,z],[.11,height*.87,.11],dark,"metal");
  k.part("tube",[x,y+height*.85,z],[.25,height*.25,.25],ice,"signal");
  k.part("cone",[x,y+height*1.04,z],[.42,.18,.42],porcelain,"enamel");
}
function edition(k,at,width,height,lines) {
  // A little backlit drawing on the actual wall or screen. Printed linework
  // is kept on one canvas rather than using a mesh per character or tick.
  const canvas=document.createElement("canvas"); canvas.width=256; canvas.height=160;
  const c=canvas.getContext("2d");
  c.fillStyle="#123543"; c.fillRect(0,0,256,160);
  c.strokeStyle="#426c6d"; c.lineWidth=1;
  for(let i=0;i<256;i+=16){c.beginPath();c.moveTo(i,0);c.lineTo(i,160);c.stroke();}
  for(let i=0;i<160;i+=16){c.beginPath();c.moveTo(0,i);c.lineTo(256,i);c.stroke();}
  c.fillStyle="#d8e6cf"; c.font="bold 20px sans-serif"; c.fillText(lines[0],14,30);
  c.font="13px monospace"; c.fillText(lines[1],14,145);
  c.strokeStyle="#e7b976"; c.lineWidth=3; c.beginPath();
  for (let x=0;x<224;x+=3) {
    const y=94-14*Math.sin(x*.076)-7*Math.cos(x*.21)-.09*x;
    if(x) c.lineTo(16+x,y); else c.moveTo(16+x,y);
  } c.stroke();
  const map=new T.CanvasTexture(canvas); map.colorSpace=T.SRGBColorSpace;
  const panel=new T.Mesh(new T.PlaneGeometry(width,height),new T.MeshBasicMaterial({map,toneMapped:false}));
  panel.position.fromArray(at); panel.name="rain-observatory-readout"; k.root.add(panel);
}

export function cedar(k,x,y,z,height,seed) {
  const crown=k.group("cedar-in-gust",[x,y,z]);
  k.beam([0,0,0],[0,height*.88,0],height*.024,"#635041","dry",crown);
  // Irregular whorls, with lighter needle tips at the outer edge of each spray.
  const pos=[],col=[];
  function triangle(a,b,c,color) {
    pos.push(...a,...b,...c); const tint=new T.Color(color);
    for(let i=0;i<3;i++) col.push(tint.r,tint.g,tint.b);
  }
  for(let ring=0;ring<7;ring++) {
    const level=.24+.095*ring, branches=k.low?7:12;
    for(let j=0;j<branches;j++) {
      const a=j*tau/branches+ring*1.71+seed, c=Math.cos(a),s=Math.sin(a);
      const reach=(1-level)*height*(.32+.12*fract(j*.73+ring*.53+seed));
      const inner=[0,(level+.12)*height,0];
      const left=[reach*c*.65-reach*s*.34,level*height,reach*s*.65+reach*c*.34];
      const right=[reach*c*.65+reach*s*.34,level*height,reach*s*.65-reach*c*.34];
      const ridge=[reach*c*.67,(level+.055)*height,reach*s*.67];
      const tip=[reach*c,(level-.02)*height,reach*s];
      triangle(inner,left,ridge,"#30574f"); triangle(inner,ridge,right,"#3d685b");
      triangle(left,tip,ridge,k.climate.snow?"#d0dad9":"#486f5b");
      triangle(ridge,tip,right,k.climate.snow?"#afc6ca":"#719076");
    }
  }
  const g=new T.BufferGeometry();g.setAttribute("position",new T.Float32BufferAttribute(pos,3));g.setAttribute("color",new T.Float32BufferAttribute(col,3));g.computeVertexNormals();
  const needles=new T.Mesh(g,new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}));
  needles.castShadow=true;crown.add(needles);
  k.motion(crown,(t,c)=>{crown.rotation.z=-.12*c.wind*(gust(t)+.17*Math.sin(t*3+seed));});
}

function rope(k,a,b,sag,parent) {
  const from=new T.Vector3(...a),to=new T.Vector3(...b),last=from.clone();
  for(let i=1;i<=9;i++){
    const u=i/9,current=from.clone().lerp(to,u);current.y-=sag*4*u*(1-u);
    k.beam(last.toArray(),current.toArray(),.017,dark,"dry",parent);
    last.copy(current);
  }
}
function umbrella(k,at) {
  const ribs=9, umbrella=k.group("overturned-umbrella",at);
  umbrella.rotation.x=.74;
  const petals=[], canopy=new T.Color("#277de1");
  for(let i=0;i<ribs;i++){
    const a=i*tau/ribs, b=(i+1)*tau/ribs;
    const point=(a,r,h)=>[Math.cos(a)*r,h,Math.sin(a)*r];
    const hub=[0,0,0],tip=point(a,.52,.25), fold=point((a+b)*.5,.48,.31);
    petals.push(...hub,...tip,...fold,...hub,...fold,...point(b,.52,.25));
    k.beam(hub,tip,.013,brass,"metal",umbrella);
  }
  const g=new T.BufferGeometry();g.setAttribute("position",new T.Float32BufferAttribute(petals,3));g.computeVertexNormals();
  umbrella.add(new T.Mesh(g,new T.MeshStandardMaterial({color:canopy,roughness:.32,side:T.DoubleSide})));
  k.beam([0,0,0],[0,.76,0],.026,dark,"metal",umbrella);
  k.part("ring",[.047,.77,0],[.13,.17,.10],wood,"dry",umbrella);
  k.motion(umbrella,(t,c)=>{umbrella.rotation.z=-.56+.13*c.wind*gust(t);umbrella.rotation.y=-.83+.16*Math.sin(t*2.18);});
}
function plants(k,x,z,start,count) {
  const clump=k.group("sedges-at-waterline",[x,start,z]);
  for(let i=0;i<count;i++) {
    const a=i*2.39996, f=fract(i*.713+.18), r=.56*Math.sqrt(f);
    const dx=r*Math.cos(a),dz=r*Math.sin(a);
    k.part("cone",[dx,.22+.19*f,dz],[.055,.48+.40*f,.046],i%3?"#617f5d":"#8a9b69","dry",clump,[.34*Math.sin(a),0,-.26-.39*Math.cos(a)]);
    if(i%6===0) k.part("oval",[dx+.08,.62+.19*f,dz],[.053,.17,.055],"#a27b51","dry",clump);
  }
  k.motion(clump,(t,c)=>{clump.rotation.z=-.22*c.wind*gust(t);});
}

function rainChain(k,x,top,z,ground) {
  const chain=k.group("rain-chain",[x,top,z]);
  const count=Math.ceil((top-ground)/.16);
  for(let i=0;i<count;i++) k.part("ring",[0,-i*.16,0],[.13,.22,.13],brass,"metal",chain,[0,i%2*Math.PI/2,0]);
  k.motion(chain,(t,c)=>{chain.rotation.z=.026*c.wind*Math.sin(t*2.1);});
  if(k.climate.rain<=0) return;
  const beads=k.group("chain-beads",[x,ground,z]);
  for(let i=0;i<15;i++) k.part("oval",[.035*Math.cos(i),i*(top-ground)/16,.025*Math.sin(i)],
    [.045,.12+.05*fract(i*.61),.045],"#bedbdf","drop",beads);
  k.motion(beads,t=>{beads.position.y=ground+.17*(1-fract(t*4));});
}
function scupper(k,x,z) {
  k.box([x,.61,z-.16],[.81,.13,.62],"#4a6670","metal");
  for(const dx of [-.37,.37]) k.box([x+dx,.72,z-.16],[.07,.19,.64],"#546971","wet");
  if(k.climate.rain<=0) return;
  const water=k.group("scupper-sheet",[x,.67,z+.13]);
  for(let i=0;i<12;i++){
    const dx=(i-5.5)*.057;
    k.beam([dx,0,0],[dx,-.14,.22],.018,"#99c6ce","drop",water);
    k.beam([dx,-.14,.22],[dx,-.44,.33],.019,"#a7d5d9","drop",water);
  }
  k.motion(water,t=>{water.scale.z=.90+.15*Math.sin(t*5);});
}
function rainImpacts(k) {
  if(k.climate.rain<=0) return;
  // Ballistic droplets, crown teeth and a growing ring share each impact phase.
  const groups=k.low?4:8;
  for(let band=0;band<groups;band++) {
    const x=-5.62+8.03*fract(band*.618+.1),z=2.3+9.63*fract(band*.754+.22);
    const crown=k.group("raindrop-crown",[x,.25,z]);
    for(let j=0;j<9;j++){
      const a=j*tau/9,dx=.14*Math.cos(a),dz=.14*Math.sin(a);
      k.part("cone",[dx,.065,dz],[.054,.16,.052],"#b6e5e5","drop",crown,[.3*Math.sin(a),0,-.3*Math.cos(a)]);
      k.part("oval",[dx*1.65,.18+.05*Math.sin(j),dz*1.65],[.043,.061,.043],"#d4eeee","drop",crown);
    }
    const rim=k.group("impact-ring",[x,.258,z]);
    k.part("ring",[0,0,0],[.52,.52,.13],"#a7d6d6","drop",rim,[Math.PI/2,0,0]);
    k.motion(crown,t=>{const u=fract(t*(.88+k.climate.rain*.57)+band*.37);
      crown.scale.set(.35+1.46*u,.04+4.9*u*(1-u),.35+1.46*u);});
    k.motion(rim,t=>{const u=fract(t*(.88+k.climate.rain*.57)+band*.37);rim.scale.setScalar(.23+2.10*u);});
  }
}
export function rainCourt(k) {
  // The outer four banks and the exposed pool window all share one square
  // footprint. No opaque plinth crosses the water section at the front edge.
  plinth(k,.35,-1.46,17.8,6.38);
  // Planting and paths extend past the three inhabited wings. Their footprint
  // also sets the height of the cubic cut, including real air above the roofs.
  plinth(k,.35,-6.025,23.30,2.75);
  for(const x of [-9.925,10.625]) plinth(k,x,5.625,2.75,20.55);
  plinth(k,-7.57,14.525,1.96,2.75);
  plinth(k,6.17,14.525,6.16,2.75);
  flagstones(k,6.17,14.52,6.12,2.69,.095,7,3);
  flagstones(k,-7.57,14.52,1.89,2.69,.095,2,3);
  for(let i=0;i<14;i++){
    const z=-3.83+i*1.41;
    k.slab([-10.58,.09,z],[.95,.16,1.32],"#718398");
    k.slab([10.63,.10,z],[1.62,.19,1.34],slate[i%4]);
    for(const x of [-9.26,11.82]) {
      k.part("rock",[x,.17,z+.28],[.76,.61+.30*fract(i*.68),1.1],basalt[i%4],"wet",k.root,[.14,i,.17]);
    }
    if(i%4===0) { plants(k,-9.62,z,.13,k.low?9:18);bollard(k,10.11,.17,z,.58); }
  }
  for(let i=0;i<6;i++){
    const x=-10.06+i*3.74;
    cedar(k,x,.05,-6.20+.26*Math.sin(i),3.46+.86*fract(i*.61+.2),i+.37);
    k.slab([x,.07,-5.19],[3.5,.13,.82],"#677d87");
  }
  // Two recliners under the side gallery, over the exposed front water section.
  for(const x of [5.70,7.05]){
    k.box([x,.35,14.45],[.88,.16,1.64],porcelain,"enamel");
    k.box([x,.56,14.05],[.83,.10,.85],cobalt,"enamel",k.root,[.45,0,0]);
    for(const dx of [-.32,.32]) k.box([x+dx,.22,14.46],[.07,.24,1.39],ink,"metal");
  }
  for(let i=0;i<9;i++) k.box([3.22+i*.72,.63,15.73],[.045,.99,.055],porcelain,"enamel");
  k.beam([3.20,1.09,15.73],[9.01,1.09,15.73],.027,ice,"signal");

  plinth(k,-7.57,7.44,1.96,11.42);
  plinth(k,6.17,7.44,6.16,11.42);
  k.box([-1.76,-1.06,8.805],[9.72,.25,14.17],"#28474e","wet");
  const bed=k.group("slate-pool-bed",[0,0,0]);
  for(let i=0;i<(k.low?48:110);i++) {
    const x=-6.39+9.21*fract(.31+i*.618), z=1.88+13.78*fract(.19+i*.763);
    k.part("rock",[x,-.86+.12*fract(i*.48),z],[.20+.34*fract(i*.97),.21,.34],basalt[i%4],"wet",bed,[0,i,.18]);
  }
  for(let i=0;i<5;i++) k.box([-1.76,-.91+i*.19,15.85],[9.64,.018,.04],i%2?"#416566":"#547276","wet");
  k.box([-1.76,-.36,15.79],[9.63,1.13,.06],"#265d9d","glass");
  k.box([-1.76,-1.11,15.83],[9.75,.12,.15],dark,"metal");
  for(const x of [-6.59,3.07]) k.box([x,-.40,8.79],[.15,1.13,14.20],"#526964","wet");
  for(let i=0;i<17;i++){
    const x=-6.20+i*.55;
    k.slab([x,.19,1.72],[.53,.26,.24],"#8b9892");
    if(i<12) k.slab([-6.69,.23,2.21+i*.90],[.31,.22,.87],slate[i%4]);
  }
  // A long stone promenade follows the right bank down to the pump gallery.
  flagstones(k,4.20,6.78,2.21,10.32,.13,2,12);
  flagstones(k,-7.60,7.42,1.81,11.37,.12,2,14);
  flagstones(k,.35,-1.44,17.68,6.24,.025,15,6);
  flagstones(k,7.25,10.09,3.72,5.98,.12,4,7);
  for(let i=0;i<9;i++) {
    const z=2.09+i*.57;
    k.slab([7.08,.15+(8-i)*.075,z],[2.91,.20+(8-i)*.15,.55],"#838e88");
    if(i%2===0) k.box([8.31,.24+(8-i)*.15,z+.27],[.22,.045,.025],lamp,"glow");
  }
  for(const [x,z] of [[-7.68,2.53],[-7.68,7.77],[-7.68,12.43],[4.91,4.83],[4.91,9.70],[8.43,12.28]]) bollard(k,x,.18,z);
  for(const x of [3.04,3.31]) {
    k.beam([x,.28,9.73],[x,.80,9.73],.032,brass);
    k.beam([x,.80,9.73],[x-.39,.79,9.73],.032,brass);
    k.beam([x-.39,.79,9.73],[x-.39,-.63,9.73],.032,brass);
  }
  for(let i=0;i<5;i++) k.beam([2.65,-.60+i*.24,9.73],[2.92,-.60+i*.24,9.73],.023,brass);
  // Rear drainage race feeds two open spillways.
  for(let i=0;i<21;i++) k.box([-6.0+i*.41,.33,1.40],[.31,.045,.17],dark,"metal");
  scupper(k,-4.85,1.66);scupper(k,1.65,1.66);
  for(let i=0;i<5;i++) plants(k,-6.24,.0+2.46+i*2.0,.19,k.low?11:23);
  for(let i=0;i<12;i++){
    const x=5.78+2.61*fract(i*.68), z=6.61+.66*fract(i*.743);
    k.part("rock",[x,.24,z],[.70,.47+.22*fract(i*.65),.57],basalt[i%4],"wet",k.root,[.12,i,.30]);
  }
  for(let i=0;i<10;i++)
    k.part("oval",[4.72-.095*i+(i%2)*.19,.172,8.04-i*.39],[.132,.016,.29],"#273b41","wet",k.root,[0,.16+(i%2)*.31,0]);
  umbrella(k,[5.83,.48,8.08]);
  rainImpacts(k);
}

export function hillsideStudio(k) {
  // A lower reading pavilion flanks the court, joined to the main house by a
  // covered walk. Its eaves sit below the observatory's open air volume.
  const x=6.41,z=-.66;
  k.slab([x,.42,z],[4.33,.57,3.69],porcelain);
  k.box([x,1.58,z-1.68],[4.03,1.85,.18],"#a5b4c4");
  blueGlass(k,[x,.71,z+1.53],3.99,1.71);
  blueGlass(k,[x-2.0,.71,z],3.07,1.71,Math.PI/2);
  for(const dx of [-2.02,2.02]) for(const dz of [-1.54,1.54]) k.box([x+dx,1.60,z+dz],[.14,1.82,.15],ink);
  flightDeck(k,x,2.72,z,4.65,3.78);
  exoframe(k,x,.70,z,4.17,1.86,3.30);
  k.box([x,2.35,z-1.52],[3.54,.09,.15],amber,"glow");
  const shelf=x+1.17;
  for(let j=0;j<3;j++) {
    k.box([shelf,1.0+j*.45,z-1.42],[1.44,.057,.34],wood);
    for(let i=0;i<8;i++) k.box([shelf-.58+i*.16,1.18+j*.45,z-1.39],[.13,.29+.08*fract(i*.67),.24],
      ["#4d777a","#af6956","#a79e77","#697c67"][i%4],"dry");
  }
  table(k,x-.67,.73,z+.27,1.40,.71,.68);cup(k,x-.22,1.47,z+.33);
  k.part("oval",[x-.91,1.61,z+.31],[.36,.33,.32],"#5b7575","metal");
  k.beam([x-.81,1.59,z+.33],[x-.61,1.71,z+.34],.041,brass);
  k.part("ring",[x-1.09,1.65,z+.3],[.24,.24,.13],dark,"metal");
  if(!k.low){
    const steam=k.group("kettle-steam",[x-.86,1.80,z+.30]);
    for(let i=0;i<10;i++) k.part("oval",[.055*Math.sin(i),i*.045,0],[.06+i*.011,.062,.062],"#ccd2c6","glass",steam);
    k.motion(steam,t=>{steam.rotation.z=.18*Math.sin(t*2.15);steam.scale.y=.81+.22*Math.sin(t*2.45);});
  }
  cloth(k,"towel-on-reading-rail",[x-1.61,1.39,z+1.09],.41,.42,"#779699");
  k.point([x,2.07,z+.14],18); eaves(k,[x,2.65,z+1.86],4.44,1.76);
  k.slab([3.79,.48,-.68],[1.17,.18,1.51],cobalt);
  k.slab([3.79,2.38,-.68],[1.40,.14,1.72],porcelain);
  rainChain(k,8.46,2.64,1.18,.22);
  // The path bends under a louvered pergola at the far end of the court.
  for(const dx of [-1.06,1.06]) for(const dz of [-.92,.92]) k.box([7.19+dx,1.22,10.76+dz],[.15,2.19,.16],porcelain,"enamel");
  for(const dz of [-1.04,1.04]) k.box([7.19,2.39,10.76+dz],[2.52,.16,.16],porcelain,"enamel");
  const louvers=k.group("terrace-storm-louvers",[7.19,2.42,10.76]);
  for(let i=0;i<6;i++) {
    const panel=k.group("louver",[(i-2.5)*.42,0,0],louvers);
    k.box([0,0,0],[.44,.075,2.16],i%2?cobalt:porcelain,"enamel",panel);
    k.motion(panel,(t,c)=>{panel.rotation.z=-.34-.24*c.rain-.09*c.wind*Math.sin(1.2*t);});
  }
  k.box([7.15,.62,11.13],[1.79,.13,.64],wood);
  for(const dx of [-.69,.69]) k.box([7.15+dx,.34,11.13],[.18,.49,.48],dark);
  const cord=k.group("pergola-lanterns",[6.15,2.28,9.83]);
  rope(k,[0,0,0],[2.08,0,0],.18,cord);
  for(let i=1;i<5;i++){
    const u=i/5;k.part("oval",[2.08*u,-.105-.72*u*(1-u),0],[.13,.19,.13],amber,"glow",cord);
  }
  k.motion(cord,(t,c)=>{cord.rotation.x=.21*c.wind*gust(t);});
  for(const [tx,tz,h] of [[-7.55,-2.16,3.53],[8.59,3.29,3.23],[-7.83,11.75,1.95]]) cedar(k,tx,.19,tz,h,tx);
}

export function houseDetails(k) {
  // Alternating fascia bands, vent slots and a recessed soffit give the
  // flat roofs thickness and scale when viewed from the reverse side.
  for(let i=0;i<12;i++) k.box([-2.96+i*.24,4.67,-2.52],[.12,.03,.10],ink,"enamel");
  for(let i=0;i<32;i++) k.box([-4.44+i*.251,2.45,.98],[.065,.09,.57],cobalt);
  k.box([-.50,2.64,1.30],[8.30,.081,.055],ice,"signal");
  for(let i=0;i<17;i++) k.box([-4.17+i*.207,3.57,-2.60],[.032,1.46,.055],ink);
  k.box([-1.08,3.69,-2.61],[.76,.61,.04],brass);
  k.box([-1.08,3.70,-2.64],[.62,.48,.021],"#536d73");
  for(const x of [-3.65,-2.98]) {
    k.box([x,3.30,-1.91],[.63,.17,.36],cream,"dry",k.root,[-.19,0,0]);
  }
  k.box([-3.61,.71,-.1],[.51,.05,.71],"#b87d57","dry",k.root,[0,-.11,0]);
  for(let i=0;i<7;i++) k.box([-3.81+i*.063,.744,-.10],[.026,.008,.69],"#d0ab7c");
  // On the rear elevation: a shuttered service door, utility meters, rain
  // gauge and the hose someone was still using before the downpour.
  k.box([1.52,1.41,-2.86],[.97,1.62,.07],ink,"metal");
  for(let i=0;i<7;i++) k.box([1.52,1.00+i*.14,-2.91],[.71,.05,.05],porcelain);
  k.box([.20,1.50,-2.92],[.64,.71,.17],dark,"metal");
  for(let j=0;j<2;j++) k.part("tube",[-.02+j*.35,1.63,-3.02],[.23,.06,.23],cream,"metal",k.root,[Math.PI/2,0,0]);
  for(let i=0;i<4;i++) k.part("ring",[-1.41,1.19,-2.91-i*.047],[.76,.77,.42],"#486861","dry");
  k.beam([-1.67,.92,-3.09],[-1.81,.45,-3.44],.026,"#486861","dry");
  edition(k,[-.25,1.66,-.021],.64,.32,["RAINFALL","05:42  /  38.2 mm"]);
  for(let i=0;i<3;i++) k.box([-.68+i*.09,1.41,.33],[.024,.024,.29],i===1?brass:wood,"dry",k.root,[0,-.19,0]);
  k.box([-3.06,1.66,-2.55],[.81,.59,.05],brass);
  k.box([-3.06,1.66,-2.511],[.72,.49,.021],"#687e75");
  rainChain(k,-4.48,2.53,1.19,.21);
}
