import * as T from "three";
import {brass, cream, dark, wood, lamp, fract, eaves, cloth, cup} from "./workshop.js";

import {flightDeck, exoframe, blueGlass, slidingFront, porcelain, cobalt, ink, ice} from "./villa-shell.js";

import {libraryDrain} from "./villa-weather.js";
import {studyTeaTable} from "./villa-rooms.js";
import {poolLoungers, gardenWalk, pergola} from "./villa-terrace.js";
import {boxBesideCellar} from "./villa-cellar.js";
import {pool, ladder, pavingY, livingY, libraryY, libraryRoofY, libraryPorch, gardenTreads, stairFootZ, bench, bedroomY, courtWind} from "./villa-plan.js";

const slate = ["#697f9c", "#879cb6", "#a1b8cc", "#748eaa"];
const amber = "#ffb259";
const tau = Math.PI*2;
const gust = t => .56+.24*Math.sin(1.88*t-.4)+.15*Math.sin(3.71*t+.6);

function flagstones(k,x,z,w,d,y,cols,rows,cellar=false) {
  const pitch=w/cols, depth=d/rows;
  const bottom=-.063,top=y+.0275;
  const stone=cellar ? (at,size,tint)=>boxBesideCellar(k,at,size,tint,"wet")
    : (at,size,tint)=>k.box(at,size,tint,"wet");
  stone([x,(top+bottom)/2,z],[w,top-bottom,d],"#303f42");
  for(let row=0;row<rows;row++) {
    const offset=row%2 ? -.5 : 0;
    for(let col=0;col<cols+(row%2);col++) {
      const left=Math.max(0,col+offset), right=Math.min(cols,col+offset+1);
      stone([x-w/2+(left+right)*pitch/2,y,z-d/2+(row+.5)*depth],
        [(right-left)*pitch-.026,.065,depth-.028],slate[(col*7+row*3)%4]);
    }
  }
}
function plinth(k,x,z,w,d,cellar=false) {
  if(cellar) boxBesideCellar(k,[x,-.59,z],[w,1.06,d],"#415156","wet");
  else k.box([x,-.59,z],[w,1.06,d],"#415156","wet");
  k.box([x,-1.14,z],[w,.12,d],"#273c44","metal");
}
function bollard(k,x,y,z,height=.86) {
  k.part("tube",[x,y+.045,z],[.32,.09,.32],dark,"metal");
  k.part("tube",[x,y+height*.44,z],[.11,height*.87,.11],dark,"metal");
  k.part("tube",[x,y+height*.85,z],[.25,height*.25,.25],ice,"signal");
  k.part("cone",[x,y+height*1.04,z],[.42,.18,.42],porcelain,"enamel");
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
      triangle(left,tip,ridge,"#486f5b");triangle(ridge,tip,right,"#719076");
      if(k.climate.snow && (j+ring)%3!==0) {
        // Powder follows the raised spine of each spray; its outer needles
        // remain visible under the load and move with the branch.
        const snow=.047*k.climate.snow;
        const cap=[ridge[0],ridge[1]+snow,ridge[2]];
        const base=[inner[0]*.65+ridge[0]*.35,inner[1]*.65+ridge[1]*.35+.012,inner[2]*.65+ridge[2]*.35];
        triangle(base, left, cap,"#e0ebee");triangle(base,cap,right,"#c3d8e0");
        triangle(left,tip,cap,"#cddfe4");triangle(cap,tip,right,"#b2cbd5");
      }
    }
  }
  const g=new T.BufferGeometry();g.setAttribute("position",new T.Float32BufferAttribute(pos,3));g.setAttribute("color",new T.Float32BufferAttribute(col,3));g.computeVertexNormals();
  const needles=new T.Mesh(g,new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}));
  needles.castShadow=true;crown.add(needles);
  k.motion(crown,(t,c)=>{
    const bend=.12*c.wind*(gust(t)+.17*Math.sin(t*3+seed));
    crown.rotation.z=-courtWind.x*bend;crown.rotation.x=courtWind.z*bend;
  });
}

function umbrella(k) {
  const startX=bench.x+.82,startZ=bench.z+.04;
  const ribs=9, pivot=k.group("overturned-umbrella",[startX,pavingY,startZ]);
  const umbrella=k.group("umbrella-canopy",[0,0,0],pivot);
  pivot.rotation.order="YXZ";
  const petals=[], canopy=new T.Color("#277de1");
  for(let i=0;i<ribs;i++){
    const a=i*tau/ribs, b=(i+1)*tau/ribs;
    const point=(a,r,h)=>[Math.cos(a)*r,h,Math.sin(a)*r];
    const hub=[0,0,0],tip=point(a,.52,.25), fold=point((a+b)*.5,.48,.31);
    const next=point(b,.52,.25);
    const shoulder=point((a+b)*.5,.29,.075);
    petals.push(...hub,...tip,...shoulder,...tip,...fold,...shoulder,...fold,...next,...shoulder,...next,...hub,...shoulder);
    k.beam(hub,tip,.013,brass,"metal",umbrella);
  }
  const g=new T.BufferGeometry();g.setAttribute("position",new T.Float32BufferAttribute(petals,3));g.computeVertexNormals();
  umbrella.add(new T.Mesh(g,new T.MeshStandardMaterial({color:canopy,roughness:.32,side:T.DoubleSide})));
  k.beam([0,0,0],[0,.76,0],.026,dark,"metal",umbrella);
  k.part("ring",[.047,.77,0],[.13,.17,.10],wood,"dry",umbrella);
  // The canopy rolls off the downwind end of the bench. Its ribs rock
  // on the stone between gusts, short of the first pergola post.
  const bearing=Math.atan2(courtWind.x,courtWind.z);
  k.motion(pivot,(t,c)=>{
    const u=T.MathUtils.smoothstep(t,.64,7.1),distance=2.40*u;
    const angle=.91+.28*gust(t),lift=Math.max(0,Math.sin(t*2.37-.34));
    pivot.rotation.set(-angle,bearing,0,"YXZ");
    umbrella.rotation.y=distance*2.1+.16*Math.sin(2.9*t);
    // Lowest rib of the rotating nine-sided canopy, not its bounding box.
    let contact=0;
    for(let i=0;i<ribs;i++) {
      const theta=i*tau/ribs-umbrella.rotation.y;
      contact=Math.max(contact,-.52*Math.sin(theta)*Math.sin(angle)-.25*Math.cos(angle));
    }
    pivot.position.set(startX+courtWind.x*distance,pavingY+contact+.018+.27*c.wind*lift**2,
      startZ+courtWind.z*distance);
  });
}
function plants(k,x,z,start,count) {
  const clump=k.group("sedges-at-waterline",[x,start,z]);
  for(let i=0;i<count;i++) {
    const a=i*2.39996, f=fract(i*.713+.18), r=.56*Math.sqrt(f);
    const dx=r*Math.cos(a),dz=r*Math.sin(a);
    k.part("cone",[dx,.22+.19*f,dz],[.055,.48+.40*f,.046],i%3?"#617f5d":"#8a9b69","dry",clump,[.34*Math.sin(a),0,-.26-.39*Math.cos(a)]);
    if(i%6===0) {
      k.part("oval",[dx+.08,.62+.19*f,dz],[.053,.17,.055],"#a27b51","dry",clump);
      if(k.climate.weather==="after_rain") k.part("oval",[dx+.092,.548+.19*f,dz+.012],
        [.039,.057,.036],"#c8e9ed","drop",clump);
    }
  }
  k.motion(clump,(t,c)=>{clump.rotation.z=-.22*c.wind*gust(t);});
  return clump;
}

function rainChain(k,x,top,z,ground) {
  const chain=k.group("rain-chain",[x,top,z]);
  const count=Math.ceil((top-ground)/.16);
  for(let i=0;i<count;i++) k.part("ring",[0,-i*.16,0],[.13,.22,.13],brass,"metal",chain,[0,i%2*Math.PI/2,0]);
  k.motion(chain,(t,c)=>{chain.rotation.z=.026*c.wind*Math.sin(t*2.1);});
  if(k.climate.weather==="after_rain") {
    const last=k.group("last-eave-drop",[x,top,z]);
    k.part("oval",[0,0,0],[.043,.077,.043],"#c6e4ee","drop",last);
    k.motion(last,t=>{
      const cycle=fract(t*.24+x*.27);
      last.visible=cycle<.48;
      const fall=Math.max(0,(cycle-.23)/.25);
      last.position.y=top-(top-ground)*fall*fall;
      last.scale.setScalar(.45+.55*Math.min(1,cycle/.23));
    });
  }
  if(k.climate.rain<=0) return;
  const beads=k.group("chain-beads",[x,ground,z]);
  for(let i=0;i<15;i++) k.part("oval",[.035*Math.cos(i),i*(top-ground)/16,.025*Math.sin(i)],
    [.045,.12+.05*fract(i*.61),.045],"#bedbdf","drop",beads);
  k.motion(beads,t=>{beads.position.y=ground+.17*(1-fract(t*4));});
}
function poolInlet(k,x) {
  const y=pool.water-.25,z=pool.back+.014;
  k.part("tube",[x,y,z],[.21,.028,.21],"#8297a0","metal",k.root,[Math.PI/2,0,0]);
  k.part("ring",[x,y,z+.018],[.19,.19,.085],"#b7c8cb","enamel");
  for(const dy of [-.045,0,.045])
    k.box([x,y+dy,z+.021],[.108,.011,.005],"#415a64","dry");
}

function poolLiner(k) {
  const {west,east,back,front,bed}=pool,width=east-west,depth=front-back,cx=(east+west)/2;
  const rows=20,cols=14,verts=[],colors=[],indices=[],tint=new T.Color();
  k.box([cx,bed-.121,(front+back)/2],[width+.15,.24,depth+.16],"#385b67","wet");
  for(let j=0;j<rows;j++) for(let i=0;i<cols;i++) {
    const x0=west+i*width/cols+.009,x1=west+(i+1)*width/cols-.009;
    const z0=back+j*depth/rows+.009,z1=back+(j+1)*depth/rows-.009;
    const l=verts.length/3;
    tint.set(i===0 || i===cols-1?"#608996":["#719ca5","#6f98a1","#799ea7"][(i+2*j)%3]);
    for(const [x,z] of [[x0,z0],[x0,z1],[x1,z0],[x1,z1]]) {
      verts.push(x,bed+.007,z);colors.push(tint.r,tint.g,tint.b);
    }
    indices.push(l,l+1,l+2,l+2,l+1,l+3);
  }
  const g=new T.BufferGeometry();g.setAttribute("position",new T.Float32BufferAttribute(verts,3));
  g.setAttribute("color",new T.Float32BufferAttribute(colors,3));g.setIndex(indices);g.computeVertexNormals();
  const liner=new T.Mesh(g,k.material("wet"));liner.name="slate-pool-bed";liner.receiveShadow=true;k.root.add(liner);
  for(const x of [-4.48,.28]) {
    k.part("tube",[x,bed+.013,13.40],[.32,.015,.32],"#acbbc0","metal");
    for(let i=-2;i<=2;i++) k.box([x,bed+.022,13.40+i*.047],[.242-.028*Math.abs(i),.005,.018],ink,"dry");
  }
  const sill=bed-.012,cap=.157,span=width/3,glassZ=front+.035;
  for(let i=0;i<3;i++)
    k.box([west+(i+.5)*span,(sill+cap)/2,glassZ],[span-.029,cap-sill,.052],"#9bc8ce","glass");
  for(let i=0;i<=3;i++)
    k.box([west+i*span,(sill+cap)/2,glassZ+.012],[i%3?.033:.068,cap-sill,.074],"#76959b","metal");
  k.box([cx,cap+.014,glassZ],[width+.13,.032,.087],"#a9bfc1","enamel");
  k.box([cx,bed-.046,glassZ],[width+.14,.107,.11],"#7a8e91","wet");
  // Short recessed depth ticks on the eastern jamb stay legible from the bank.
  for(let i=0;i<4;i++)
    k.box([east-.102,-i*.25,glassZ+.032],[i%2?.089:.149,.018,.006],"#d4dbce","enamel");
}
function rainImpacts(k) {
  if(k.climate.rain<=0) return;
  // Ballistic droplets, crown teeth and a growing ring share each impact phase.
  const rain=k.climate.rain, groups=Math.max(1,Math.ceil((k.low?4:8)*rain));
  for(let band=0;band<groups;band++) {
    const x=-5.62+8.03*fract(band*.618+.1),z=2.3+9.63*fract(band*.754+.22);
    const crown=k.group("raindrop-crown",[x,pool.water+.035,z]);
    for(let j=0;j<9;j++){
      const a=j*tau/9,dx=.14*Math.cos(a),dz=.14*Math.sin(a);
      k.part("cone",[dx,.065,dz],[.054,.16,.052],"#b6e5e5","drop",crown,[.3*Math.sin(a),0,-.3*Math.cos(a)]);
      k.part("oval",[dx*1.65,.18+.05*Math.sin(j),dz*1.65],[.043,.061,.043],"#d4eeee","drop",crown);
    }
    const rim=k.group("impact-ring",[x,pool.water+.029,z]);
    k.part("ring",[0,0,0],[.52,.52,.13],"#a7d6d6","drop",rim,[Math.PI/2,0,0]);
    k.motion(crown,t=>{const u=fract(t*(.88+k.climate.rain*.57)+band*.37);
      const spread=.25+(.5+.96*rain)*u;
      crown.scale.set(spread,.035+(.75+4.15*rain)*u*(1-u),spread);});
    k.motion(rim,t=>{const u=fract(t*(.88+k.climate.rain*.57)+band*.37);rim.scale.setScalar(.23+2.10*u);});
  }
}
function poolAccess(k) {
  const {socketX,waterX,width,z}=ladder;
  const radius=(socketX-waterX)/2, midX=waterX+radius, shoulder=pavingY+.48;
  const endY=pool.bed+.13, plateY=pavingY+.006;
  // A slip-resistant stone at the pool lip puts both sockets visibly ashore.
  // The return legs run down the inside of the tiled wall.
  const lip=pool.east+.012, outer=socketX+.26;
  k.box([(lip+outer)/2,pavingY+.003,z],[outer-lip,.006,width+.60],"#c6d7db","enamel");
  for(const dz of [-.46,-.38,.38,.46])
    k.box([(lip+outer)/2,plateY+.0008,z+dz],[outer-lip-.048,.0016,.012],"#78949f","dry");
  // The two rails bend perpendicular to the coping, with equal x on the
  // submerged side. Every tread spans those rails in z.
  for(const railZ of [z-width/2,z+width/2]) {
    k.part("tube",[socketX,plateY+.014,railZ],[.16,.028,.16],"#8199a5","metal");
    for(const dx of [-.058,.058])
      k.part("tube",[socketX+dx,plateY+.031,railZ],[.017,.006,.017],porcelain,"enamel");
    k.beam([socketX,plateY,railZ],[socketX,shoulder,railZ],.033,"#c7dcdf","enamel");
    let prev=[socketX,shoulder,railZ];
    for(let i=1;i<=12;i++) {
      const a=i*Math.PI/12, next=[midX+radius*Math.cos(a),shoulder+radius*Math.sin(a),railZ];
      k.beam(prev,next,.033,"#c1d8dc","metal");prev=next;
    }
    k.beam(prev,[waterX,endY,railZ],.033,"#cce1df","enamel");
    k.beam([waterX,endY+.04,railZ],[pool.east+.03,endY+.04,railZ],.023,"#92adb6","metal");
  }
  for(let i=0;i<4;i++) {
    const y=pool.water-.105-.225*i;
    k.box([waterX,y,z],[.145,.042,width+.04],"#d5e5da","enamel");
    for(const dx of [-.033,0,.033])
      k.box([waterX+dx,y+.023,z],[.009,.005,width-.035],"#496d79","dry");
  }
}

function gardenStair(k) {
  const {x,width,lipZ,doorZ}=libraryPorch;
  const bottom=pavingY-.045;
  function platform(back,front,top) {
    k.box([x,(bottom+top)/2,(back+front)/2],[width,top-bottom,front-back],"#91a6b5","dry");
    k.box([x,top-.020,(back+front)/2],[width+.02,.04,front-back],"#d4dcd6","dry");
    k.box([x,top-.030,front+.004],[width-.10,.026,.014],"#8ba0a8","enamel");
  }
  platform(doorZ,lipZ,libraryY);
  for(const step of gardenTreads) platform(step.back,step.front,step.y);
  const railX=x+width/2-.09;
  for(const [z,y] of [[doorZ+.35,libraryY],[lipZ-.06,libraryY],[stairFootZ+.21,pavingY]]) {
    k.part("tube",[railX,y+.013,z],[.11,.026,.11],porcelain,"enamel");
    k.beam([railX,y,z],[railX,y+.85,z],.021,ink,"metal");
  }
  k.beam([railX,libraryY+.85,doorZ+.35],[railX,libraryY+.85,lipZ-.06],.029,porcelain,"enamel");
  k.beam([railX,libraryY+.85,lipZ-.06],[railX,pavingY+.85,stairFootZ+.21],.029,porcelain,"enamel");
  // One raised bed beside the walking line; gravel is confined by its curb.
  k.box([8.68,pavingY+.09,5.12],[.93,.18,2.00],porcelain,"enamel");
  k.box([8.68,pavingY+.19,5.12],[.80,.05,1.86],"#51665c","dry");
  plants(k,8.68,4.72,pavingY+.21,k.low?12:22);
  for(let i=0;i<5;i++)
    k.part("oval",[8.48+.37*fract(i*.618),pavingY+.24,5.40+.46*fract(i*.715)],[.17,.078,.23],"#9ca99d","dry");
}

function courtBench(k) {
  const seat=k.group("poolside-bench",[bench.x,pavingY,bench.z]);
  seat.rotation.y=-Math.PI/2;
  const edge=.32, rail=.25;
  for(const dx of [-.64,.64]) {
    k.box([dx,.19,0],[.13,.38,.60],ink,"enamel",seat);
    k.box([dx,.02,0],[.22,.04,.66],porcelain,"enamel",seat);
    k.beam([dx,.38,-.23],[dx,.89,-.35],.034,porcelain,"enamel",seat);
    k.beam([dx,.61,-.29],[dx,.61,.20],.025,porcelain,"enamel",seat);
    k.beam([dx,.61,.20],[dx,.43,.20],.023,porcelain,"enamel",seat);
  }
  k.beam([-.70,rail,edge],[.70,rail,edge],.024,brass,"metal",seat);
  for(let i=0;i<4;i++) {
    const z=-.224+i*.155;
    k.box([0,.42,z],[1.61,.078,.138],wood,"dry",seat);
    if(k.climate.snow)
      k.box([-.043,.459+.018*k.climate.snow,z],[1.50,.036*k.climate.snow,.126],"#dce8ed","dry",seat);
  }
  for(const [y,z] of [[.67,-.295],[.81,-.328]])
    k.box([0,y,z],[1.60,.102,.067],wood,"dry",seat,[-.20,0,0]);
  if(k.climate.wind>.75 || k.climate.rain>.22) {
    umbrella(k);
  } else {
    k.part("tube",[.68,.17,.36],[.19,.34,.19],ink,"enamel",seat);
    k.part("cone",[.68,.45,.36],[.19,.65,.19],cobalt,"enamel",seat,[Math.PI,0,0]);
    k.beam([.68,.67,.36],[.68,.90,.36],.017,brass,"metal",seat);
    k.part("ring",[.725,.91,.36],[.11,.13,.05],wood,"dry",seat);
  }
}

export function rainCourt(k) {
  // The outer four banks and the exposed pool window all share one square
  // footprint. No opaque plinth crosses the water section at the front edge.
  plinth(k,.35,-1.46,17.8,6.38,true);
  // Planting and paths extend past the three inhabited wings. Their footprint
  // also sets the height of the cubic cut, including real air above the roofs.
  plinth(k,.35,-6.025,23.30,2.75);
  for(const x of [-9.925,10.625]) plinth(k,x,5.625,2.75,20.55);
  plinth(k,-7.57,14.525,1.96,2.75);
  plinth(k,6.17,14.525,6.16,2.75);
  flagstones(k,-7.57,14.52,1.89,2.69,pavingY-.0325,2,3);
  // Alpine groundcover grows in two continuous soil borders beside the
  // paths. Low creeping plants leave the view from the side door open.
  for(const [x,width] of [[-9.26,.86],[11.72,.49]])
    k.box([x,-.024,5.47],[width,.073,19.65],"#677b66","dry");
  for(let i=0;i<14;i++){
    const z=-3.83+i*1.41;
    k.slab([-10.58,.09,z],[.95,.16,1.32],"#718398");
    for(const [x,width] of [[-9.26,.63],[11.72,.39]]) {
      const foliage=["#728d6c","#869876","#769181"][i%3];
      k.part("oval",[x,.041,z+.19],[width,.116,.94],foliage,"dry");
      k.part("oval",[x+.046,.048,z+.58],[width*.76,.108,.52],foliage,"dry");
      if(k.climate.snow)
        k.part("oval",[x,.090,z+.19],[width*.86,.055*k.climate.snow,.78],"#d5e4e7","dry");
    }
    if(i%4===0) { plants(k,-9.62,z,.13,k.low?9:18);bollard(k,11.27,.20,i?z:-1.88,.58); }
  }
  for(let i=0;i<6;i++){
    const x=-10.06+i*3.74;
    // Leave a gap in the planting opposite the rear stair window.
    const z=i<4?-6.20+.26*Math.sin(i):-8.01;
    cedar(k,x-(i===3?1.95:0),i<4?.05:-.30,z,3.46+.86*fract(i*.61+.2),i+.37);
    if(i<4) k.slab([x,.07,-5.19],[3.5,.13,.82],"#677d87");
  }
  gardenWalk(k);
  poolLoungers(k);
  for(let i=0;i<9;i++) k.box([3.22+i*.72,.63,15.73],[.045,.99,.055],porcelain,"enamel");
  k.beam([3.20,1.09,15.73],[9.01,1.09,15.73],.027,ice,"signal");

  plinth(k,-7.57,7.44,1.96,11.42);
  plinth(k,6.17,7.44,6.16,11.42);
  poolLiner(k);
  for(const x of [-6.59,3.07]) k.box([x,-.40,8.79],[.15,1.13,14.20],"#526964","wet");
  for(let i=0;i<17;i++){
    const x=-6.20+i*.55;
    k.slab([x,.19,1.72],[.53,.26,.24],"#8b9892");
    if(i<12) k.slab([-6.69,.23,2.21+i*.90],[.31,.22,.87],slate[i%4]);
  }
  // One finished pavement meets the garden stair, ladder sockets and pergola.
  flagstones(k,6.17,8.81,6.16,14.15,pavingY-.0325,7,16);
  flagstones(k,-7.60,7.42,1.81,11.37,pavingY-.0325,2,14);
  flagstones(k,.35,-1.44,17.68,6.24,.025,15,6,true);
  for(const [x,z] of [[-7.68,2.53],[-7.68,7.77],[-7.68,12.43],[5.15,2.48],[3.35,10.62],[3.40,15.39]]) bollard(k,x,pavingY,z);
  gardenStair(k);
  poolAccess(k);
  courtBench(k);
  k.box([(pool.west+pool.east)/2,-.47,pool.back-.040],[pool.east-pool.west,1.06,.080],"#607982","wet");
  poolInlet(k,-4.85);poolInlet(k,1.65);
  // A narrow planted border is rooted in the west bank, above the liner.
  k.box([-7.015,pavingY+.057,6.86],[.57,.114,9.90],"#94a4a5","wet");
  k.box([-7.015,pavingY+.112,6.86],[.48,.042,9.78],"#536259","dry");
  for(let i=0;i<5;i++) plants(k,-7.015,2.46+i*2.0,pavingY+.133,k.low?11:23).scale.x=.45;
  rainImpacts(k);
}

export function hillsideStudio(k) {
  // A lower reading pavilion flanks the court, joined to the main house by a
  // covered walk. Its eaves sit below the observatory's open air volume.
  const x=6.62,z=-.67, floor=libraryY, top=libraryRoofY-.24, front=libraryPorch.doorZ;
  k.box([x,floor-.29,z],[4.37,.58,3.76],porcelain,"enamel");
  k.box([x,(top+floor)/2,z-1.77],[4.07,top-floor,.16],"#9caebe");
  const door=libraryPorch.x,doorWidth=1.14;
  slidingFront(k,x-2.04,x+2.04,door,doorWidth,floor,front,top-floor);
  // From the bottom step the oak jamb and lit lintel identify the entrance.
  for(const side of [-1,1])
    k.box([door+side*(doorWidth/2+.047),(floor+top)/2,front+.037],
      [.081,top-floor,.16],"#bd9165","dry");
  k.box([door,top-.066,front+.04],[doorWidth+.18,.13,.17],"#bd9165","dry");
  k.box([door,top-.136,front+.093],[doorWidth-.08,.013,.042],amber,"glow");
  k.box([door,floor+.007,front-.35],[.86,.014,.45],"#7a6957","dry");
  blueGlass(k,[x-2.04,floor,z],3.36,top-floor,-Math.PI/2);
  blueGlass(k,[x+2.04,floor,z],3.36,top-floor,Math.PI/2);
  flightDeck(k,x,libraryRoofY,z,4.69,3.96);
  exoframe(k,x,floor,z,4.29,top-floor,3.60);
  k.box([x,top-.08,z-1.56],[3.51,.075,.12],amber,"glow");
  const shelf=x+1.17;
  for(const side of [-1,1])
    k.box([shelf+side*.746,floor+.722,z-1.46],[.049,1.444,.46],wood,"dry");
  for(let j=0;j<3;j++) {
    k.box([shelf,1.0+j*.45,z-1.42],[1.44,.057,.34],wood);
    for(let i=0;i<8;i++) k.box([shelf-.58+i*.16,1.18+j*.45,z-1.39],[.13,.29+.08*fract(i*.67),.24],
      ["#4d777a","#af6956","#a79e77","#697c67"][i%4],"dry");
  }
  const tea=studyTeaTable(k,x,floor,z);
  const mug=k.group("reading-room-cup",[x-.85,tea[1]-.010,z+.14]);
  mug.scale.setScalar(.51);cup(k,0,0,0,mug);
  const base=tea[1]-.010;
  k.part("oval",[x-1.03,base+.129,z+.06],[.27,.27,.24],"#688b99","metal");
  k.beam([x-.95,base+.112,z+.06],[x-.79,base+.212,z+.10],.029,brass);
  k.part("ring",[x-1.15,base+.154,z+.05],[.15,.18,.06],ink,"metal");
  if(!k.low){
    const steam=k.group("kettle-steam",[x-1.03,base+.267,z+.06]);
    for(let i=0;i<10;i++) k.part("oval",[.055*Math.sin(i),i*.045,0],[.06+i*.011,.062,.062],"#ccd2c6","glass",steam);
    k.motion(steam,t=>{steam.rotation.z=.18*Math.sin(t*2.15);steam.scale.y=.81+.22*Math.sin(t*2.45);});
  }
  k.beam([x-2.00,1.58,z-.12],[x-1.91,1.58,z-.12],.019,brass);
  k.beam([x-1.91,1.58,z-.12],[x-1.91,1.58,z+.49],.021,brass);
  const towel=cloth(k,"towel-on-reading-rail",[x-1.91,1.58,z+.18],.39,.37,"#779699",k.root,.20);
  towel.rotation.y=Math.PI/2;
  k.point([x,top-.18,z-1.48],15);eaves(k,[x,libraryRoofY-.16,z+1.98],4.40,1.74);
  // A two-rise covered walk joins the main veranda to the library landing.
  for(const [i,h] of [livingY, (livingY+libraryY)/2, libraryY].entries())
    k.box([3.675+(i+.5)*.605,h-.10,1.49],[.605,.20,.93],porcelain,"enamel");
  k.box([4.58,2.82,1.46],[2.64,.14,1.15],porcelain,"enamel");
  rainChain(k,8.53,libraryRoofY-.09,1.26,.68);
  libraryDrain(k);
  pergola(k);
  for(const [tx,tz,h] of [[-7.55,-2.16,3.53],[9.17,3.20,3.12],[-7.83,11.75,1.95]]) cedar(k,tx,.19,tz,h,tx);
}

export function serviceWall(k) {
  const z=-4.56;
  k.box([.44,1.58,z],[1.0,1.96,.058],ink,"enamel");
  for(let i=0;i<8;i++) k.box([.44,.82+i*.193,z-.035],[.82,.135,.024],porcelain,"enamel");
  k.box([.78,1.50,z-.079],[.04,.22,.05],brass,"metal");
  k.box([-1.02,1.62,z-.023],[.57,.65,.13],dark,"metal");
  for(let j=0;j<2;j++) k.part("tube",[-1.16+j*.27,1.72,z-.105],[.19,.055,.19],cream,"enamel",k.root,[Math.PI/2,0,0]);
  for(let i=0;i<4;i++) k.part("ring",[-2.04,1.23,z-.03-i*.041],[.70,.69,.34],"#516f65","dry");
  k.beam([-2.30,.95,z-.17],[-2.42,.56,z-.39],.024,"#516f65","dry");
  k.box([-4.42,livingY+.009,1.36],[.25,.018,.29],ink,"metal");
  for(let j=-2;j<=2;j++) k.box([-4.42+j*.042,livingY+.023,1.36],[.015,.013,.24],porcelain,"enamel");
  rainChain(k,-4.42,bedroomY-.32,1.36,livingY+.027);
}
