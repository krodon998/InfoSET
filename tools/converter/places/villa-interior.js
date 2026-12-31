import * as T from "three";
import {brass, cream, wood, lamp, table, cup, cloth, eaves, lampStand, panes} from "./workshop.js";
import {porcelain, cobalt, ink, ice, blueGlass, slidingFront, flightDeck, exoframe, weatherMast} from "./villa-shell.js";
import {livingY, bedroomY, bedroomRoofY, houseStair, stairwell} from "./villa-plan.js";
import {padded, livingSofa, wardrobe, windowReadingCorner, bedsideRugs, kitchen, landingFerns, stairGarden} from "./villa-rooms.js";
import {boxBesideCellar, basementEntry} from "./villa-cellar.js";

const linen = "#d6e2ec";

// A pillowcase pinches together at its seam. The lower face is flattened
// against the mattress; the top rises gently towards the centre.
function pillowcase() {
  const columns=12,rows=8,positions=[],faces=[];
  for(const top of [true,false]) {
    const offset=positions.length/3;
    for(let j=0;j<=rows;j++) for(let i=0;i<=columns;i++) {
      const u=2*i/columns-1,v=2*j/rows-1;
      const crown=Math.sqrt(Math.max(0,(1-u*u)*(1-v*v)));
      const x=.5*u*(1-.075*v**6),z=.5*v*(1-.10*u**6);
      const hollow=.07*Math.cos(u*5)*Math.sin(v*3)*crown;
      positions.push(x,top?-.18+.68*crown+hollow:-.24-.26*Math.min(1,crown*1.9),z);
      if(i===columns || j===rows) continue;
      const a=offset+j*(columns+1)+i,b=a+1,c=a+columns+1,d=c+1;
      if(top) faces.push(a,c,b,b,c,d);else faces.push(a,b,c,b,d,c);
    }
  }
  const layer=(columns+1)*(rows+1),rim=[];
  for(let i=0;i<columns;i++) rim.push(i);
  for(let j=0;j<rows;j++) rim.push(j*(columns+1)+columns);
  for(let i=columns;i>0;i--) rim.push(rows*(columns+1)+i);
  for(let j=rows;j>0;j--) rim.push(j*(columns+1));
  for(let i=0;i<rim.length;i++) {
    const a=rim[i],b=rim[(i+1)%rim.length];
    faces.push(a,b,b+layer,a,b+layer,a+layer);
  }
  const g=new T.BufferGeometry();
  g.setAttribute("position",new T.Float32BufferAttribute(positions,3));
  g.setIndex(faces);g.computeVertexNormals();
  return g;
}
const pillow = pillowcase();

function bed(k) {
  const width=1.62, length=2.05, mattress=.22, plinth=.23;
  const top=plinth+mattress, bed=k.group("double-bed",[-2.52,bedroomY,-2.99]);
  k.box([0,.09,0],[width-.22,.18,length-.20],ink,"enamel",bed);
  k.part(padded,[0,plinth-.043,0],[width+.07,.086,length+.07],wood,"dry",bed);
  k.part(padded,[0,plinth+mattress/2,0],[width,mattress,length],linen,"dry",bed);
  k.part(padded,[0,.56,-length/2-.054],[width+.10,.71,.13],"#64829d","dry",bed);
  // Both pillows compress slightly into the mattress at the head end.
  for (const side of [-1,1]) {
    const x=side*width*.235;
    k.part(pillow,[x,top+.055,-.68],[.68,.15,.44],"#fff7e9","dry",bed,[0,side*.055,0]);
  }
  k.part(padded,[0,top+.045,.32],[width+.065,.15,1.43],"#6990b4","dry",bed);
  k.part(padded,[0,top+.103,-.27],[width+.038,.09,.24],"#abc8d9","dry",bed);
  const sideX=-1.14;
  k.box([sideX,.21,-.72],[.42,.42,.47],wood,"dry",bed);
  k.box([sideX,.43,-.72],[.46,.035,.50],porcelain,"enamel",bed);
  k.part("tube",[sideX,.46,-.81],[.17,.025,.17],ink,"metal",bed);
  k.beam([sideX,.466,-.81],[sideX,.70,-.81],.016,brass,"metal",bed);
  k.part("oval",[sideX,.77,-.81],[.25,.20,.25],"#ffd69e","glow",bed);
  k.point([bed.position.x+sideX,bedroomY+.77,bed.position.z-.81],9);
  k.box([sideX-.04,.464,-.58],[.20,.03,.15],cobalt,"dry",bed,[0,.12,0]);
  const bedside=k.group("right-nightstand",[1.058,0,-.794],bed);
  k.box([0,.042,0],[.294,.084,.308],ink,"enamel",bedside);
  k.part(padded,[0,.240,0],[.372,.319,.38],"#d8d7c9","enamel",bedside);
  k.box([0,.277,.190],[.329,.182,.014],"#e6e0ce","dry",bedside);
  k.box([0,.342,.198],[.101,.012,.011],brass,"metal",bedside);
  k.part(padded,[0,.416,0],[.386,.034,.396],wood,"dry",bedside);
  k.box([-.048,.443,.003],[.112,.019,.17],cobalt,"dry",bedside,[0,.16,0]);
}

function monitorFace(k,desk,at,w,h) {
  const canvas=document.createElement("canvas");
  canvas.width=256; canvas.height=144;
  const ctx=canvas.getContext("2d");
  ctx.fillStyle="#102942"; ctx.fillRect(0,0,256,144);
  ctx.fillStyle="#8cabb8"; ctx.font="12px monospace";
  ctx.fillText(k.climate.snow?"SNOW DEPTH":k.climate.rain>.1?"RAINFALL":"WIND",14,22);
  ctx.strokeStyle="#28485c";ctx.lineWidth=1;
  for(let y=42;y<133;y+=22){ctx.beginPath();ctx.moveTo(14,y);ctx.lineTo(242,y);ctx.stroke();}
  ctx.strokeStyle=k.climate.snow?"#a8cbe3":"#7ca6af";ctx.lineWidth=2;ctx.beginPath();
  for(let x=14;x<=242;x+=3) {
    const y=k.climate.snow?104-.22*x+3*Math.sin(x*.14):98-12*Math.sin(x*.075)-6*Math.cos(x*.24)-.09*x;
    if(x===14) ctx.moveTo(x,y); else ctx.lineTo(x,y);
  }
  ctx.stroke();
  const map=new T.CanvasTexture(canvas);map.colorSpace=T.SRGBColorSpace;
  const screen=new T.Mesh(new T.PlaneGeometry(w,h),new T.MeshBasicMaterial({map,toneMapped:false}));
  screen.name="weather-monitor";screen.position.fromArray(at);desk.add(screen);
}
function workstation(k) {
  // All heights are relative to the same floor and finished tabletop.
  const desk=k.group("writing-desk",[-.18,livingY,-1.55]);
  // The occupant sits inland and looks out over the pool, past the monitor.
  desk.rotation.y=Math.PI;
  const top=.74, w=1.46, d=.76, thick=.045;
  for(const x of [-.65,.65]) for(const z of [-.30,.30])
    k.box([x,(top-thick)/2,z],[.044,top-thick,.044],ink,"metal",desk);
  k.part(padded,[0,top-thick/2,0],[w,thick,d],wood,"dry",desk);
  k.box([0,top-.098,-.27],[1.35,.11,.068],ink,"enamel",desk);
  const cx=.11, cz=-.18, bezelY=top+.331;
  k.part(padded,[cx,top+.012,cz],[.25,.024,.15],"#788992","metal",desk);
  k.box([cx,top+.112,cz],[.058,.19,.035],"#859aa5","metal",desk);
  k.part(padded,[cx,bezelY,cz],[.55,.323,.033],"#243440","dry",desk);
  monitorFace(k,desk,[cx,bezelY,cz+.0175],.522,.294);
  for(let vent=0;vent<6;vent++)
    k.box([cx+.106+vent*.020,bezelY+.081,cz-.017],[.009,.037,.003],"#617584","dry",desk);
  k.part(padded,[.08,top+.009,.119],[.34,.018,.128],"#374b5d","dry",desk);
  for(let row=0;row<4;row++) for(let key=0;key<12;key++)
    k.box([-.061+key*.026,top+.019,.077+row*.024],[.020,.006,.016],row%2?"#8496a4":"#718891","dry",desk);
  k.part("oval",[.36,top+.015,.11],[.061,.037,.104],ink,"enamel",desk);
  k.part("tube",[-.56,top+.015,-.22],[.15,.030,.15],ink,"enamel",desk);
  k.beam([-.56,top+.027,-.22],[-.60,top+.39,-.23],.013,brass,"metal",desk);
  k.beam([-.60,top+.39,-.23],[-.43,top+.34,-.15],.012,brass,"metal",desk);
  k.part("cone",[-.43,top+.31,-.15],[.116,.079,.116],lamp,"glow",desk);
  if(!k.low) k.point(desk.localToWorld(new T.Vector3(-.43,top+.26,-.15)).toArray(),3.9);
  const chair=k.group("desk-chair",[.27,0,.81],desk);
  chair.rotation.y=-.24;
  k.part(padded,[0,.45,0],[.46,.066,.44],cobalt,"dry",chair);
  k.part("tube",[0,.245,0],[.076,.35,.076],"#788f9b","metal",chair);
  k.part("tube",[0,.094,0],[.12,.084,.12],ink,"enamel",chair);
  for(let i=0;i<5;i++) {
    const a=i*2*Math.PI/5,dx=.265*Math.sin(a),dz=.265*Math.cos(a);
    k.beam([0,.096,0],[dx,.073,dz],.022,ink,"enamel",chair);
    k.part("oval",[dx,.037,dz],[.066,.074,.078],"#475661","dry",chair);
  }
  for(const x of [-.16,.16]) k.beam([x,.43,.15],[x,.79,.22],.017,ink,"metal",chair);
  k.part(padded,[0,.75,.195],[.43,.36,.067],"#7399b2","dry",chair,[-.14,0,0]);
  return desk.localToWorld(new T.Vector3(-.42,top+.004,.12)).toArray();
}

const lantern={front:.65,rear:-4.47,frontY:3.94,rearY:5.75};
function lanternHeight(z) {
  return lantern.frontY+(lantern.front-z)*(lantern.rearY-lantern.frontY)/(lantern.front-lantern.rear);
}
function stairLantern(k) {
  const {front,rear,frontY,rearY}=lantern;
  const x1=.84, x2=3.38, width=x2-x1, pitch=Math.atan2(rearY-frontY,front-rear);
  const span=Math.hypot(front-rear,rearY-frontY);
  k.box([(x1+x2)/2,(frontY+rearY)/2,(front+rear)/2],[width,.048,span],"#749bb8","glass",k.root,[pitch,0,0]);
  for(const x of [x1,x2]) k.beam([x,frontY,front],[x,rearY,rear],.039,porcelain,"enamel");
  for(let i=0;i<5;i++){
    const u=i/4,z=front+(rear-front)*u, height=frontY+(rearY-frontY)*u;
    k.box([(x1+x2)/2,height,z],[width+.065,.067,.052],ink,"enamel");
    k.box([x2,(height+bedroomY)/2,z],[.055,height-bedroomY,.055],porcelain,"enamel");
  }
  // One clear side wall follows the rake; no pane closes the bedroom door.
  const corners=[x2,bedroomY,front,x2,frontY,front,x2,rearY,rear,x2,bedroomY,rear];
  const panel=new T.BufferGeometry();
  panel.setAttribute("position",new T.Float32BufferAttribute(corners,3));
  panel.setIndex([0,1,2,0,2,3]);panel.computeVertexNormals();
  const glass=new T.Mesh(panel,new T.MeshStandardMaterial({color:"#83b6cb",roughness:.23,transparent:true,opacity:.18,side:T.DoubleSide,depthWrite:false}));
  glass.material.name="Villa glass";glass.name="stair-lantern-glass";k.root.add(glass);
  blueGlass(k,[(x1+x2)/2,bedroomY,rear],width,rearY-bedroomY);
  blueGlass(k,[(x1+x2)/2,bedroomY,front],width,frontY-bedroomY);
}
function insideStair(k) {
  const {x,width,footZ,tread,rises,landingZ}=houseStair;
  const rise=(bedroomY-livingY)/rises;
  const zAt=i=>footZ-(i+.5)*tread;
  const yAt=i=>livingY+(i+1)*rise;
  const oak="#ab815a", handrail="#809bad", landingBack=-4.13, landingLeft=.74;
  const right=x+width/2+.055;
  // A full-width timber landing turns left across the top of the stairs
  // to the actual bedroom jamb. Its front edge meets the cut in the slab.
  k.box([(landingLeft+right)/2,bedroomY+.004,(landingZ+landingBack)/2],
    [right-landingLeft,.008,landingZ-landingBack],oak,"dry");
  for(let z=landingBack+.20;z<landingZ;z+=.20)
    k.box([(landingLeft+right)/2,bedroomY+.0085,z],[right-landingLeft,.001,.007],"#8f694b","dry");
  for(const side of [-1,1]) {
    const sx=x+side*(width*.5-.075);
    k.beam([sx,livingY,footZ-.04],[sx,bedroomY-.085,landingZ],.064,ink,"enamel");
    for(const i of [0,3,6,9,12,rises-2])
      k.beam([sx,yAt(i),zAt(i)],[sx,yAt(i)+.87,zAt(i)],.022,porcelain,"enamel");
    const first=zAt(0),last=zAt(rises-2),newelZ=landingZ-.14;
    k.beam([sx,yAt(0)+.87,first],[sx,yAt(rises-2)+.87,last],.025,handrail,"metal");
    k.beam([sx,yAt(rises-2)+.87,last],[sx,bedroomY+.87,newelZ],.025,handrail,"metal");
    k.part("tube",[sx,bedroomY+.022,newelZ],[.106,.028,.106],ink,"enamel");
    k.beam([sx,bedroomY+.008,newelZ],[sx,bedroomY+.87,newelZ],.025,handrail,"metal");
  }
  for(let i=0;i<rises-1;i++) {
    k.box([x,yAt(i)-.046,zAt(i)],[width,.092,tread+.016],wood,"dry");
    if(i%3===0) k.box([x+.40,yAt(i)-.039,zAt(i)+tread/2+.011],[.158,.018,.012],ice,"signal");
  }
  // A landing crosses to the bedroom behind the well. Keep it flush with the cut lip.
  // The glazed nose is too low to stand in. Follow its rake until a
  // full-height guard fits, and stop short of the front window mullion.
  const guardFront=stairwell.front-.18, guardTop=bedroomY+.90, reveal=.145;
  const slope=(lantern.rearY-lantern.frontY)/(lantern.front-lantern.rear);
  const bend=lantern.front-(guardTop+reveal-lantern.frontY)/slope;
  const stations=[guardFront,bend,(bend+landingZ)/2,landingZ+.10];
  const guard=k.group("upper-well-guard",[0,0,0]);
  for(const sx of [stairwell.left-.055,stairwell.right+.055]) {
    let previous;
    for(const z of stations) {
      const p=[sx,Math.min(guardTop,lanternHeight(z)-reveal),z];
      k.beam([sx,bedroomY,z],p,.018,ink,"metal",guard);
      if(previous) k.beam(previous,p,.022,ink,"metal",guard);
      previous=p;
    }
  }
  stairLantern(k);
  landingFerns(k);
}

export function residence(k) {
  const front=1.04, back=-4.46, left=-4.35, right=3.54;
  boxBesideCellar(k,[-.41,livingY-.20,-1.61],[8.04,.40,5.65],porcelain,"enamel");
  k.box([-.42,livingY-.08,1.46],[8.19,.16,1.00],"#6b8193","wet");
  for(let i=0;i<27;i++) k.box([-4.39+i*.31,livingY+.002,1.48],[.008,.005,.9],"#495f6b","dry");
  for(const [a,b] of [[left,-.06],[.94,1.37],[3.27,right]])
    k.box([(a+b)/2,1.78,back],[b-a,2.36,.16],"#b6c4d0");
  k.box([.44,2.76,back],[1,.40,.16],"#b6c4d0");
  // Daylight reaches the half-landing through the rear stair-hall window.
  k.box([2.32,livingY+.21,back],[1.90,.42,.16],"#b6c4d0");
  panes(k,[2.32,livingY+.42,back],1.90,1.94,Math.PI,k.root,"#94b9c8",!k.climate.snow);
  // A west-facing window above the breakfast bar lights the cooking aisle.
  for(const [a,b] of [[-4.465,-3.99],[-2.16,-1.115]])
    k.box([left,1.78,(a+b)/2],[.14,2.36,b-a],porcelain);
  k.box([left,livingY+.50,-3.075],[.14,1,1.83],porcelain);
  k.box([left,2.86,-3.075],[.14,.20,1.83],porcelain);
  panes(k,[left,livingY+1,-3.075],1.83,1.16,-Math.PI/2,k.root,"#94b9c8",!k.climate.snow);
  blueGlass(k,[left,livingY,-.03],2.03,2.34,-Math.PI/2);
  blueGlass(k,[right,livingY,(front+back)/2],front-back,2.34,Math.PI/2);
  slidingFront(k,left,right,1.04,1.36,livingY,front,2.34);
  flightDeck(k,-.40,bedroomY-.1418,-1.63,8.79,6.23,false,stairwell);
  exoframe(k,-.40,livingY,-1.72,8.21,2.32,5.68);
  const upperLeft=-3.99,upperRight=.82,upperBack=-4.24,upperFront=.08;
  const upperHeight=bedroomRoofY-.25-bedroomY;
  k.box([(upperLeft+upperRight)/2,bedroomY+upperHeight/2,upperBack],[upperRight-upperLeft,upperHeight,.14],porcelain);
  k.box([upperLeft,bedroomY+upperHeight/2,-2.91],[.13,upperHeight,2.69],porcelain);
  blueGlass(k,[upperLeft,bedroomY,-.74],1.64,upperHeight,-Math.PI/2);
  blueGlass(k,[(upperLeft+upperRight)/2,bedroomY,upperFront],upperRight-upperLeft,upperHeight);
  // The east doorway opens directly onto the top landing.
  blueGlass(k,[upperRight,bedroomY,-1.48],3.08,upperHeight,Math.PI/2);
  k.box([upperRight,bedroomY+upperHeight-.085,-3.615],[.15,.17,1.23],wood,"dry");
  for(const z of [-4.18,-3.05])
    k.box([upperRight,bedroomY+upperHeight/2,z],[.15,upperHeight,.084],wood,"dry");
  // The sliding leaf hangs beside the opening, clear of the walking line.
  k.part(padded,[upperRight-.11,bedroomY+1.01,-2.50],[.044,1.98,1.00],"#7f9caa","enamel");
  k.box([upperRight-.10,bedroomY+2.055,-3.04],[.084,.056,2.21],ink,"metal");
  for(const z of [-2.88,-2.12])
    k.box([upperRight-.11,bedroomY+2.013,z],[.032,.065,.071],"#8398a4","metal");
  k.box([upperRight-.078,bedroomY+1.00,-2.90],[.027,.21,.048],ink,"metal");
  k.box([upperRight+.064,bedroomY+upperHeight-.161,-3.615],[.032,.025,.88],lamp,"glow");
  flightDeck(k,-1.59,bedroomRoofY,-2.12,5.47,4.90);
  exoframe(k,-1.59,bedroomY,-2.10,4.95,upperHeight,4.30);
  weatherMast(k,-3.53,bedroomRoofY+.145,-2.62);
  insideStair(k);
  basementEntry(k);
  stairGarden(k);
  bed(k);
  wardrobe(k);
  bedsideRugs(k);
  windowReadingCorner(k);
  kitchen(k);
  const trace=workstation(k);

  k.box([-2.69,livingY+.014,-1.22],[2.44,.028,2.15],"#4d7099");
  const rugY=livingY+.028;
  livingSofa(k,-2.84,rugY,-1.93);
  const coffee=table(k,-2.78,rugY,-.91,1.04,.53,.30);
  const mug=k.group("tea-on-coffee-table",[-2.47,coffee[1]-.010,-.92]);
  mug.scale.setScalar(.55);cup(k,0,0,0,mug);
  for(const side of [-1,1])
    k.box([-2.91+side*.089,coffee[1]+.006,-.92],[.185,.018,.23],cream,"dry",k.root,[0,.08,side*.08]);
  lampStand(k,-3.88,livingY,-.59,1.42);
  for(const x of [-2.97,-.15]) {
    k.box([x,2.92,-2.54],[1.40,.044,.18],lamp,"glow");
  }
  k.point([-3.88,livingY+1.29,-.59],17);
  k.beam([.49,2.91,.78],[1.55,2.91,.78],.022,brass,"metal");
  cloth(k,"living-room-sheers",[.99,2.90,.78],.68,2.06,"#e0efff",k.root,k.climate.snow?.13:1);
  // Each return tracks its own pane. Local +z points inside the room so
  // even the fullest gust pulls the hem away from the glass.
  const railY=bedroomY+upperHeight-.044;
  for(const [name,at,angle,span,fold,width,gatheredWidth] of [
    ["upstairs-drape",[-1.59,railY,upperFront-.103],Math.PI,4.55,2.04,.64,.28],
    ["bedroom-side-drape",[upperLeft+.105,railY,-.74],Math.PI/2,1.43,.48,.34,.34],
  ]) {
    const rail=k.group(name+"-track",at);rail.rotation.y=angle;
    k.beam([-span/2,0,0],[span/2,0,0],.014,"#849ba9","metal",rail);
    for(const x of [-span*.42,span*.42]) k.beam([x,.044,-.07],[x,0,0],.012,porcelain,"enamel",rail);
    for(let i=0;i<5;i++) {
      const x=fold+gatheredWidth*(i/4-.5);
      k.beam([x,.005,0],[x,-.046,0],.009,porcelain,"enamel",rail);
    }
    const panel=cloth(k,name,[fold,-.042,0],width,upperHeight-.171,"#bccfdd",rail,k.climate.snow?.11:.38);
    panel.scale.x=gatheredWidth/width;
  }
  eaves(k,[-.42,bedroomY-.36,1.49],8.11,2.14);
  eaves(k,[-1.59,bedroomRoofY-.16,.34],4.86,1.66);
  return trace;
}
