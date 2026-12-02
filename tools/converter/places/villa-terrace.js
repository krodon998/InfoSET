import * as T from "three";
import {wood, brass, cream} from "./workshop.js";
import {porcelain, cobalt, ink} from "./villa-shell.js";
import {padded} from "./villa-rooms.js";
import {pavingY, loungers, eastWalk, courtBridge, arrival, pergolaCenter} from "./villa-plan.js";

export function poolLoungers(k) {
  for(const [i,z] of loungers.z.entries()) {
    const chair=k.group("pool-facing-lounger",[loungers.x,pavingY,z]);
    chair.rotation.y=-Math.PI/2;
    for(const x of [-.323,.323]) {
      for(const foot of [-.72,.72]) {
        k.box([x,.125,foot],[.070,.25,.115],ink,"enamel",chair);
        k.box([x,.016,foot],[.105,.032,.148],"#53646d","dry",chair);
      }
      k.beam([x,.26,-.87],[x,.26,.93],.033,porcelain,"enamel",chair);
    }
    for(let j=0;j<7;j++) k.box([0,.292,-.10+j*.159],[.79,.038,.132],wood,"dry",chair);
    k.part(padded,[0,.351,.388],[.765,.102,1.094],i?"#5078ac":"#5a86ad","dry",chair);
    const angle=i?.61:.48,back=k.group("adjustable-backrest",[0,.29,-.18],chair);
    back.rotation.x=angle;
    for(const x of [-.324,.324]) {
      k.beam([x,0,.021],[x,0,-.91],.033,porcelain,"enamel",back);
      k.beam([x,.259,-.85],[x,.29+.57*Math.sin(angle),-.18-.57*Math.cos(angle)],.024,ink,"metal",chair);
      k.part("tube",[x,.292,-.18],[.101,.065,.101],brass,"metal",chair,[0,0,Math.PI/2]);
    }
    for(let j=0;j<5;j++) k.box([0,.016,-.12-j*.165],[.76,.037,.13],wood,"dry",back);
    k.part(padded,[0,.083,-.46],[.756,.093,.90],cobalt,"dry",back);
    k.part(padded,[0,.154,-.736],[.51,.083,.199],"#b5cdda","dry",back);
    if(k.climate.snow) {
      const d=.045*k.climate.snow;
      k.part(padded,[0,.402+d/2,.40],[.72,d,1.03],"#e0eaf0","dry",chair);
      k.part(padded,[0,.130+d/3,-.38],[.68,d*.66,.53],"#d3e0e7","dry",back);
    }
  }
}

// A continuous stone walk meets the pedestrian side of the carport. A
// short flush bridge crosses the drainage channel onto the pool terrace.
export function gardenWalk(k) {
  const p=eastWalk,mid=(p.front+p.back)/2,len=p.front-p.back;
  const slabs=["#8a9ead","#98a9b2","#8c9fae","#a1acb1"];
  k.box([p.x,.062,mid],[p.width,.25,len],"#63767c","wet");
  for(let i=0;i<16;i++) {
    const d=len/16,z=p.back+(i+.5)*d;
    k.box([p.x,p.y-.022,z],[p.width,.044,d-.018],slabs[i%slabs.length],"wet");
  }
  const a=arrival,w=a.right-a.left,d=a.front-a.back;
  k.box([(a.left+a.right)/2,p.y-.115,(a.back+a.front)/2],[w,.208,d],"#829398","wet");
  // Cross-laid stone marks the pedestrian turn; the grout is recessed
  // by eleven millimetres and supported across the full landing.
  for(let row=0;row<3;row++) for(let col=0;col<4;col++) {
    const x=a.left+(col+.5)*w/4,z=a.back+(row+.5)*d/3;
    k.box([x,p.y-.006,z],[w/4-.012,.012,d/3-.010],slabs[(col+row)%4],"wet");
  }
  const b=courtBridge,run=b.right-b.left,lift=p.y-pavingY,slope=Math.atan2(lift,run);
  const y=x=>pavingY+lift*(x-b.left)/run;
  const middle=(b.left+b.right)/2;
  k.box([middle,y(middle)-.042/Math.cos(slope),b.z],[Math.hypot(run,lift),.084,b.width],
    "#75858a","wet",k.root,[0,0,slope]);
  for(let i=0;i<6;i++) {
    const x=b.left+(i+.5)*run/6;
    k.box([x,y(x)-.012/Math.cos(slope)+.001,b.z],[run/(6*Math.cos(slope))-.008,.024,b.width],
      i%2?"#a5b4b4":"#99a9aa","wet",k.root,[0,0,slope]);
  }
  for(const z of [b.z-b.width/2+.045,b.z+b.width/2-.045]) {
    k.beam([b.left,pavingY+.004,z],[b.right,p.y+.004,z],.008,"#aab9ab","metal");
    if(k.climate.snow) k.box([middle,y(middle)+.015*k.climate.snow,z],
      [run,.032*k.climate.snow,.052],"#d6e4eb","dry",k.root,[0,0,slope]);
  }
}

function stringLights(k,z,phase,roof) {
  const span=2.12,sag=.15,cord=k.group("pergola-lanterns",[6.13,2.28,z],roof);
  const wire=u=>[span*u,-4*sag*u*(1-u),0];
  for(let j=0;j<10;j++) k.beam(wire(j/10),wire((j+1)/10),.013,ink,"dry",cord);
  for(let i=1;i<=4;i++) {
    const [x,y]=wire(i/5);
    k.beam([x,y,0],[x,y-.075,0],.013,ink,"dry",cord);
    k.part("tube",[x,y-.075,0],[.071,.066,.071],brass,"metal",cord);
    k.part("oval",[x,y-.169,0],[.131,.155,.131],i%2?"#ffd295":"#ffbc73","glow",cord);
  }
  k.motion(cord,(t,c)=>{cord.rotation.x=c.wind*(.13*Math.sin(1.9*t+phase)+.044*Math.sin(3.4*t+phase));});
}

function refreshmentTables(k) {
  const high=.84,low=.49;
  const top=k.group("terrace-serving-table",[7.46,pavingY,11.08]);
  const side=k.group("terrace-snack-table",[6.93,pavingY,10.57]);
  for(const [parent,w,d,h] of [[top,1.39,.57,high],[side,1.18,.53,low]]) {
    for(const x of [-w/2+.085,w/2-.085]) {
      for(const z of [-d/2+.061,d/2-.061])
        k.box([x,(h-.070)/2,z],[.049,h-.070,.049],ink,"enamel",parent);
      k.box([x,.05,0],[.049,.045,d-.081],ink,"enamel",parent);
    }
    k.box([0,h-.060,0],[w-.055,.036,d-.043],porcelain,"enamel",parent);
    k.part(padded,[0,h-.024,0],[w,.048,d],wood,"dry",parent);
  }
  k.part(padded,[-.20,high+.014,.012],[.62,.028,.32],"#567783","enamel",top);
  const tray=high+.028;
  k.part("tube",[-.366,tray+.112,-.016],[.128,.224,.128],"#638e91","enamel",top);
  k.part("cone",[-.366,tray+.252,-.016],[.132,.078,.132],"#90b4b4","enamel",top);
  k.part("tube",[-.366,tray+.296,-.016],[.066,.086,.066],"#a8c9c3","glass",top);
  k.part("tube",[-.366,tray+.349,-.016],[.070,.035,.070],cobalt,"enamel",top);
  for(const x of [-.184,-.020]) {
    k.part("tube",[x,tray+.085,.014],[.113,.17,.113],"#bcdadc","glass",top);
    k.part("tube",[x,tray+.046,.014],[.092,.09,.092],"#cd985d","wet",top);
    k.part("ring",[x,tray+.168,.014],[.118,.118,.067],cream,"enamel",top,[Math.PI/2,0,0]);
  }
  const lx=.48;
  k.part("tube",[lx,high+.021,.018],[.211,.042,.211],ink,"enamel",top);
  k.beam([lx,high+.032,.018],[lx,high+.246,.018],.019,brass,"metal",top);
  k.part("oval",[lx,high+.249,.018],[.156,.117,.156],"#ffe2a5","glow",top);
  k.part("cone",[lx,high+.319,.018],[.265,.126,.265],porcelain,"enamel",top);
  if(!k.low) k.point([7.46+lx,pavingY+high+.225,11.098],3.0);
  k.part(padded,[-.24,low+.012,0],[.34,.024,.27],cream,"dry",side,[0,-.12,0]);
  k.part("tube",[.12,low+.020,.014],[.39,.039,.29],"#dce5df","enamel",side);
  for(const [x,z,a] of [[.012,.01,.28],[.116,-.019,-.11],[.200,.027,.19],[.128,.068,-.34]])
    k.part(padded,[x,low+.058,z],[.110,.037,.087],"#d9aa6b","dry",side,[0,a,0]);
}

export function pergola(k) {
  const {x,z}=pergolaCenter,lift=.24;
  const roof=k.group("pergola-roof",[0,lift,0]);
  for(const dx of [-1.06,1.06]) for(const dz of [-.92,.92])
    k.box([x+dx,(pavingY+2.48+lift)/2,z+dz],[.15,2.48+lift-pavingY,.16],porcelain,"enamel");
  for(const dz of [-1.04,1.04]) k.box([x,2.39,z+dz],[2.52,.16,.16],porcelain,"enamel",roof);
  const louvers=k.group("terrace-storm-louvers",[x,2.42,z],roof);
  for(let i=0;i<6;i++) {
    const panel=k.group("louver",[(i-2.5)*.42,0,0],louvers);
    k.box([0,0,0],[.44,.075,2.16],i%2?cobalt:porcelain,"enamel",panel);
    k.motion(panel,(t,c)=>{panel.rotation.z=-.34-.24*c.rain-.09*c.wind*Math.sin(1.2*t);});
  }
  // The clear pitched cover sheds rain even with the louvres open.
  const pitch=.04;
  k.box([x,2.65,z],[2.52,.030,2.25],"#98becd","glass",roof,[pitch,0,0]);
  for(const dx of [-1.24,1.24]) {
    k.box([x+dx,2.65,z],[.047,.041,2.25],porcelain,"enamel",roof,[pitch,0,0]);
    for(const dz of [-.92,.92]) k.beam([x+Math.sign(dx)*1.06,2.43,z+dz],[x+dx,2.65-pitch*dz,z+dz],.032,ink,"metal",roof);
  }
  k.box([x,2.583,z+1.12],[2.56,.094,.099],"#91a8b5","metal",roof);
  k.beam([8.31,2.58,z+1.12],[8.35,2.29,z+.985],.033,ink,"metal",roof);
  k.beam([8.35,2.29+lift,z+.985],[8.35,pavingY+.04,z+.985],.033,ink,"metal");
  k.part("tube",[8.35,pavingY+.011,z+.985],[.16,.022,.16],"#75898e","metal");
  if(k.climate.snow) k.box([x,2.65-.04*.87+.033*k.climate.snow,z+.87],
    [2.44,.062*k.climate.snow,.38],"#dce8ed","dry",roof,[pitch,0,0]);
  for(const side of [-1,1]) stringLights(k,z+side*.92,side*.34,roof);
  refreshmentTables(k);
}
