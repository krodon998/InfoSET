import {RoundedBoxGeometry} from "three/examples/jsm/geometries/RoundedBoxGeometry.js";
import {OctahedronGeometry} from "three";
import {brass, cream, wood, cup, table} from "./workshop.js";
import {porcelain, ink, cobalt} from "./villa-shell.js";
import {livingY, bedroomY} from "./villa-plan.js";

export const padded = new RoundedBoxGeometry(1,1,1,2,.19);
const leaflet = new OctahedronGeometry(.5);

export function livingSofa(k, x, floor, z) {
  const sofa=k.group("pool-facing-sofa",[x,floor,z]);
  for(const dx of [-.79,.79]) for(const dz of [-.25,.25])
    k.box([dx,.053,dz],[.10,.106,.10],ink,"dry",sofa);
  k.part(padded,[0,.17,0],[1.99,.15,.73],wood,"dry",sofa);
  for(const side of [-1,1]) {
    k.part(padded,[side*.438,.314,.046],[.86,.17,.64],"#739199","dry",sofa);
    k.part(padded,[side*.438,.495,-.265],[.87,.34,.17],"#739199","dry",sofa,[-.13,0,0]);
    k.part(padded,[side*.947,.346,.004],[.143,.31,.74],"#587d87","dry",sofa);
  }
}

export function wardrobe(k) {
  // The front faces the foot of the bed. The bedroom slider travels behind
  // the cabinet, and its entire doorway stays clear at the stair landing.
  const cabinet=k.group("bedroom-wardrobe",[.27,bedroomY,-1.48]);
  cabinet.rotation.y=-Math.PI/2;
  k.box([0,.042,0],[1.51,.084,.50],ink,"dry",cabinet);
  k.box([0,1.046,0],[1.62,1.93,.56],"#a07958","dry",cabinet);
  for(const side of [-1,1]) {
    k.box([side*.399,1.052,.284],[.789,1.87,.027],side===1?"#c7a888":"#c0a180","dry",cabinet);
    k.box([side*.079,1.00,.305],[.018,.33,.025],ink,"metal",cabinet);
  }
  k.box([0,2.033,0],[1.64,.043,.575],wood,"dry",cabinet);
}

export function landingFerns(k) {
  // The narrow strip between the bedroom glazing and stair opening gets
  // a self-watering trough. Keep the turn at the upstairs door clear.
  const x=1.12,z=-1.46,garden=k.group("landing-ferns",[x,bedroomY,z]);
  k.box([0,.105,0],[.34,.21,1.86],"#75959d","enamel",garden);
  k.box([0,.213,0],[.29,.016,1.79],"#534e3f","dry",garden);
  for(let n=0;n<5;n++) {
    const rootZ=(n-2)*.347;
    for(let f=0;f<(k.low?4:7);f++) {
      const angle=n*2.4+f*2.39;
      const dx=.132*Math.cos(angle),dz=.155*Math.sin(angle);
      const h=.14+.06*Math.cos(n*3+f);
      k.beam([0,.22,rootZ],[dx,.22+h,rootZ+dz],.005,"#687858","dry",garden);
      for(let j=1;j<=3;j++) {
        const u=j/4;
        for(const side of [-1,1])
          k.part(leaflet,[dx*u+side*.035*Math.cos(angle+.8),.23+h*u,rootZ+dz*u],
            [.056,.015,.092-j*.012],(j+n)%2?"#719572":"#4c806a","dry",garden,[.22,angle+side*.56,.18]);
      }
    }
  }
}

export function kitchen(k) {
  const room=k.group("open-kitchen",[0,livingY,-4.05]);
  const top=.90, sink=-2.81;
  // A separate rim and a recessed bowl leave an actual hole in the worktop.
  k.box([-2.69,.057,0],[2.82,.114,.53],ink,"dry",room);
  for(const x of [-3.63,-2.69,-1.75]) {
    k.box([x,.129,-.035],[.923,.038,.51],"#81949d","enamel",room);
    for(const side of [-1,1])
      k.box([x+side*.449,.49,-.035],[.025,.75,.51],"#81949d","enamel",room);
    for(const y of [.34,.67]) {
      k.box([x,y,.239],[.903,.305,.047],"#adc2c7","enamel",room);
      k.box([x,y+.10,.270],[.34,.022,.026],ink,"metal",room);
    }
  }
  const left=-4.13,right=-1.24,cut=.28;
  for(const [a,b] of [[left,sink-cut],[sink+cut,right]])
    k.box([(a+b)/2,top-.035,0],[b-a,.07,.65],porcelain,"enamel",room);
  for(const z of [-.2525,.2525])
    k.box([sink,top-.035,z],[2*cut,.07,.145],porcelain,"enamel",room);
  k.box([sink,top-.132,0],[.56,.030,.36],"#708b99","metal",room);
  for(const x of [sink-cut,sink+cut])
    k.box([x,top-.066,0],[.021,.117,.36],"#9bb4c0","metal",room);
  for(const z of [-.18,.18])
    k.box([sink,top-.066,z],[.56,.117,.018],"#9bb4c0","metal",room);
  k.beam([sink+.16,top,-.239],[sink+.16,top+.26,-.239],.018,brass,"metal",room);
  k.beam([sink+.16,top+.26,-.239],[sink+.16,top+.26,-.028],.018,brass,"metal",room);
  k.beam([sink+.16,top+.26,-.028],[sink+.16,top+.21,-.028],.016,brass,"metal",room);
  const hob=-1.72;
  k.box([hob,top+.008,.008],[.69,.016,.48],ink,"enamel",room);
  for(const x of [hob-.157,hob+.157])
    k.part("ring",[x,top+.018,.013],[.228,.228,.055],"#849aa4","metal",room,[Math.PI/2,0,0]);
  k.box([-2.67,1.18,-.307],[2.91,.51,.026],"#bdcecd","enamel",room);
  k.box([-2.85,1.74,-.17],[2.38,.41,.33],"#b19479","dry",room);
  for(const x of [-3.62,-2.84,-2.06])
    k.box([x,1.74,.009],[.755,.384,.024],"#c8b199","dry",room);
  k.box([-2.85,1.525,-.015],[2.28,.016,.034],"#ffe1a1","glow",room);
  k.box([-.795,1.016,-.012],[.74,2.032,.64],"#8197a3","enamel",room);
  for(const [y,height] of [[.341,.625],[1.312,1.263]])
    k.box([-.795,y,.320],[.715,height,.030],"#c5d5d9","enamel",room);
  k.box([-1.055,1.20,.347],[.025,.34,.035],ink,"metal",room);
  // The short return makes a breakfast perch with knee room on its east side.
  k.box([-3.84,.471,.970],[.53,.942,.095],wood,"dry",room);
  k.box([-3.88,.459,.55],[.25,.918,.62],"#859da4","enamel",room);
  k.box([-3.74,.959,.684],[.81,.058,.72],wood,"dry",room);
  for(const x of [-3.27,-2.99]) for(const z of [.55,.79])
    k.box([x,.283,z],[.041,.566,.041],ink,"metal",room);
  k.part(padded,[-3.13,.590,.67],[.40,.058,.35],"#b58e69","dry",room);
  k.box([-3.13,.21,.79],[.29,.027,.035],ink,"metal",room);
}

function readingChair(k, x, floor, z, angle) {
  const chair=k.group("reading-chair",[x,floor,z]);
  chair.rotation.y=angle;
  for(const dx of [-.22,.22]) for(const dz of [-.21,.21])
    k.box([dx,.199,dz],[.053,.398,.056],wood,"dry",chair);
  k.part(padded,[0,.425,0],[.55,.087,.55],"#819e9d","dry",chair);
  for(const dx of [-.231,.231]) {
    k.beam([dx,.39,-.191],[dx,.83,-.245],.025,wood,"dry",chair);
    k.box([dx,.511,.13],[.036,.19,.039],wood,"dry",chair);
    k.part(padded,[dx,.621,0],[.056,.052,.448],wood,"dry",chair);
  }
  k.part(padded,[0,.715,-.233],[.52,.282,.075],"#769598","dry",chair,[-.12,0,0]);
}

export function studyTeaTable(k,x,floor,z) {
  const tea=table(k,x-.76,floor,z+.03,1.24,.70,.69);
  readingChair(k,x-.89,floor,z+.76,Math.PI-.11);
  readingChair(k,x-.74,floor,z-.74,.12);
  const mug=k.group("tea-for-two",[x-.59,tea[1]-.010,z-.16]);
  mug.scale.setScalar(.51);cup(k,0,0,0,mug);
  // A partly open book sits within reach of the chair nearest the glass.
  const book=k.group("study-book",[x-.45,tea[1]-.010,z+.19]);
  book.rotation.y=-.19;
  for(const side of [-1,1]) {
    k.box([side*.086,.012,0],[.178,.018,.226],cobalt,"dry",book,[0,0,-side*.13]);
    k.box([side*.082,.024,0],[.164,.018,.216],cream,"dry",book,[0,0,-side*.13]);
  }
  return tea;
}
