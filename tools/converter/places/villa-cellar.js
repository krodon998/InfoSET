import * as T from "three";
import {wood} from "./workshop.js";
import {ink, porcelain} from "./villa-shell.js";
import {livingY, houseStair} from "./villa-plan.js";

// Seen from the back hall, the lower flight runs forwards under the upper
// one. Its half-landing and plant-room door fit above the miniature's cut.
const {x}=houseStair;
// The lower flight has its own pitch. Its door sits under the fourth
// upstairs tread, leaving standing room all the way to the handwheel.
const entryZ=-3.48,tread=.25,rises=8,rise=.18,landingZ=entryZ+(rises-1)*tread;
const halfWidth=.59, endZ=landingZ+.90, lowerY=livingY-rises*rise;
const windowBack=-2.16, windowFront=-.86, wellRight=4.40, outerSill=3.64;
const stairsCut=[x-halfWidth,x+halfWidth,entryZ,endZ];
const groundCuts=[stairsCut,[x+halfWidth,wellRight,windowBack,windowFront],[outerSill,wellRight,-4.48,windowBack]];

function subtract(rect, aperture) {
  const [left,right,back,front]=rect;
  const x0=Math.max(left,aperture[0]),x1=Math.min(right,aperture[1]);
  const z0=Math.max(back,aperture[2]),z1=Math.min(front,aperture[3]);
  if(x1<=x0 || z1<=z0) return [rect];
  return [[left,right,back,z0],[left,right,z1,front],[left,x0,z0,z1],[x1,right,z0,z1]]
    .filter(([a,b,c,d])=>b-a>.00001 && d-c>.00001);
}

// Keep the same opening through the finished floor, paving and soil.
export function boxBesideCellar(k, at, size, color, finish) {
  const [cx,cy,cz]=at, [w,h,d]=size;
  const left=cx-w/2, right=cx+w/2, back=cz-d/2, front=cz+d/2;
  const cuts=cy+h/2<=.20?groundCuts:[stairsCut];
  let pieces=[[left,right,back,front]];
  for(const cut of cuts) pieces=pieces.flatMap(rect=>subtract(rect,cut));
  for(const [a,b,c,e] of pieces)
    k.box([(a+b)/2,cy,(c+e)/2],[b-a,h,e-c],color,finish);
}

function lightwell(k) {
  // A local cut in the east/rear garden admits daylight below the intact
  // living-room floor. The window at the bottom opens onto the lower treads.
  const inner=x+halfWidth-.012, y0=-.60, y1=.15, yFloor=-.69;
  const span=windowFront-windowBack, middle=(windowBack+windowFront)/2;
  for(const [a,b] of [[entryZ,windowBack],[windowFront,endZ]])
    k.box([inner,(lowerY+livingY)/2,(a+b)/2],[.024,livingY-lowerY,b-a],"#71858f","dry");
  for(const [a,b] of [[lowerY,y0],[y1,livingY]])
    k.box([inner,(a+b)/2,middle],[.024,b-a,span],"#71858f","dry");
  k.box([inner,(y0+y1)/2,middle],[.012,y1-y0,span],"#a3c9d7","glass");
  for(const z of [windowBack,middle,windowFront])
    k.box([inner,(y0+y1)/2,z],[.038,y1-y0,.035],ink,"metal");
  k.box([inner+.06,y1-.038,middle],[.045,.030,span-.10],"#ffd397","glow");
  const back=-4.48, front=windowFront;
  const wall=(xa,xb,za,zb)=>k.box([(xa+xb)/2,(.062+yFloor)/2,(za+zb)/2],
    [xb-xa,.062-yFloor,zb-za],"#9eafb0","dry");
  wall(wellRight-.027,wellRight,back,front);
  wall(outerSill,outerSill+.027,back,windowBack);
  wall(outerSill,wellRight,back,back+.032);
  for(const z of [windowBack,windowFront-.032]) wall(inner+.025,wellRight,z,z+.032);
  for(const [left,start,end] of [[inner+.025,windowBack,windowFront],[outerSill,back,windowBack]])
    k.box([(left+wellRight)/2,yFloor-.025,(start+end)/2],[wellRight-left,.05,end-start],"#798e92","wet");
  // A raised glazed pavement light keeps the service path usable in a storm.
  // A slotted channel at its low side drains the cap and its kerb.
  for(const xx of [outerSill,wellRight])
    k.box([xx,.113,(back+front)/2],[.053,.107,front-back+.05],porcelain,"enamel");
  for(let i=0;i<4;i++) {
    const z=back+(front-back)*(i+.5)/4;
    k.box([(outerSill+wellRight)/2,.142,z],[wellRight-outerSill-.031,.029,(front-back)/4-.031],"#9abeca","glass");
  }
  for(let i=0;i<=4;i++)
    k.box([(outerSill+wellRight)/2,.144,back+(front-back)*i/4],[wellRight-outerSill,.05,.043],ink,"metal");
  k.box([wellRight+.071,.061,(back+front)/2],[.078,.008,front-back],"#627985","metal");
  for(let i=0;i<17;i++)
    k.box([wellRight+.071,.067,back+.14+i*.21],[.055,.003,.042],ink,"dry");
}

function marker(k) {
  const c=document.createElement("canvas");c.width=144;c.height=64;
  const g=c.getContext("2d");
  g.fillStyle="#cedbd8";g.fillRect(0,0,144,64);g.fillStyle="#19374b";
  g.font="bold 49px sans-serif";g.fillText("B1",8,50);
  g.lineWidth=5;g.strokeStyle="#326b7c";g.beginPath();
  g.moveTo(113,11);g.lineTo(113,49);g.moveTo(100,36);g.lineTo(113,49);g.lineTo(126,36);g.stroke();
  const map=new T.CanvasTexture(c);map.colorSpace=T.SRGBColorSpace;
  const plate=new T.Mesh(new T.PlaneGeometry(.40,.178),new T.MeshBasicMaterial({map,toneMapped:false}));
  plate.name="cellar-level-marker";plate.rotation.y=Math.PI;
  const pier=x+halfWidth+.206;
  k.box([pier,livingY+1.00,entryZ-.01],[.423,2.0,.105],wood,"dry");
  plate.position.set(pier,livingY+1.24,entryZ-.065);k.root.add(plate);
}

export function basementEntry(k) {
  const width=2*halfWidth-.068, depth=endZ-entryZ;
  const lining="#71858f", treadColor="#acbbc0", light="#ffcf89";
  // Lined walls stop at the floor. Open guardrails let a person standing
  // in the living room see down into the well.
  for(const side of [-1,1]) {
    const wallX=x+side*(halfWidth-.012), railX=x+side*(halfWidth+.046);
    if(side<0) k.box([wallX,(lowerY+livingY)/2,(entryZ+endZ)/2],[.024,livingY-lowerY,depth],lining,"dry");
    for(const z of [entryZ+.08,(entryZ+endZ)/2,endZ-.08])
      k.beam([railX,livingY,z],[railX,livingY+.85,z],.018,ink,"metal");
    for(const h of [.43,.85])
      k.beam([railX,livingY+h,entryZ+.025],[railX,livingY+h,endZ-.025],.025,ink,"metal");
  }
  lightwell(k);
  k.box([x,(lowerY+livingY)/2,entryZ-.021],[2*halfWidth,livingY-lowerY,.043],lining,"dry");
  k.box([x,livingY+.005,entryZ-.078],[width,.010,.12],wood,"dry");
  for(const side of [-1,1])
    k.box([x+side*(halfWidth+.007),livingY+1.05,entryZ-.011],[.091,2.10,.105],wood,"dry");
  k.box([x,livingY+2.065,entryZ-.012],[width+.18,.18,.111],wood,"dry");
  marker(k);

  for(let i=0;i<rises-1;i++) {
    const z=entryZ+(i+.5)*tread, top=livingY-(i+1)*rise;
    k.box([x,top-.048,z],[width,.096,tread],treadColor,"dry");
    k.box([x,top-(rise+.028)/2,z+tread/2-.024],[width,rise+.028,.048],lining,"dry");
    if(i%2===0)
      k.box([x+.354,top+.002,z+.095],[.22,.004,.027],light,"glow");
  }
  k.box([x,lowerY-.054,(landingZ+endZ)/2],[width,.108,endZ-landingZ],treadColor,"dry");
  const rail=x+halfWidth-.072, upperZ=entryZ+tread/2, lastZ=landingZ-tread/2;
  const top=livingY-rise+.84, last=lowerY+rise+.84;
  k.beam([rail,top,upperZ],[rail,last,lastZ],.026,wood,"dry");
  k.beam([rail,last,lastZ],[rail,lowerY+.84,landingZ+.14],.026,wood,"dry");
  k.beam([rail,lowerY+.84,landingZ+.14],[rail,lowerY+.84,endZ-.17],.026,wood,"dry");
  for(let i=0;i<rises-1;i+=3) {
    const z=upperZ+i*tread, h=livingY-(i+1)*rise;
    k.beam([rail,h,z],[rail,h+.84,z],.018,ink,"metal");
  }
  // The review miniature ends at a closed door on the lower landing.
  // The flight above still leaves a full standing height at this threshold.
  const doorZ=endZ-.075;
  for(const side of [-1,1])
    k.box([x+side*.504,lowerY+1.01,doorZ],[.079,2.02,.11],ink,"enamel");
  k.box([x,lowerY+2.00,doorZ],[1.085,.093,.11],ink,"enamel");
  k.box([x,lowerY+.979,doorZ+.006],[.932,1.948,.065],"#42687c","enamel");
  const wheel=[x+.18,lowerY+1.01,doorZ-.095], gold="#c59a58";
  k.part("tube",[wheel[0],wheel[1],wheel[2]+.035],[.094,.088,.094],gold,"metal",k.root,[Math.PI/2,0,0]);
  k.part("ring",wheel,[.336,.336,.22],gold,"metal");
  for(let i=0;i<3;i++) {
    const a=i*2*Math.PI/3;
    k.beam(wheel,[wheel[0]+.15*Math.cos(a),wheel[1]+.15*Math.sin(a),wheel[2]],.013,gold,"metal");
  }
  k.box([x,lowerY+1.82,doorZ-.032],[.59,.042,.012],"#a2e5e5","signal");
  k.box([x-.406,lowerY+.019,doorZ-.15],[.127,.012,.042],light,"glow");
}
