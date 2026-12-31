import {wood,dark,cream,blue,brass,lamp,fract,table,seat,cup,panes,cloth} from "./workshop.js";

export function train(k) {
  k.slab([0,-.36,0],[10.85,.65,6.30],"#687262");
  for(const z of [-.91,.91]) k.beam([-5.32,.13,z],[5.32,.13,z],.075,"#8e9a9b");
  for(let i=0;i<28;i++) k.box([-5.25+i*.39,.03,0],[.16,.12,2.36],wood,"wet");
  const car=k.group("suspended-carbody",[0,0,0]);
  for(const x of [-3.03,3.03]) for(const z of [-.92,.92]) {
    k.part("tube",[x,.42,z],[.77,.25,.77],dark,"metal",car,[Math.PI/2,0,0]);
    k.part("tube",[x,.42,z*1.13],[.38,.055,.38],"#758083","metal",car,[Math.PI/2,0,0]);
  }
  k.slab([0,.84,0],[8.95,.35,2.82],"#496270",car,false);
  for(const z of [-1.36,1.36]){
    k.box([0,1.34,z],[8.82,.68,.09],"#548995","metal",car);
    k.box([0,1.21,z*1.039],[8.80,.09,.016],cream,"dry",car);
    panes(k,[0,1.70,z],8.7,1.17,0,car);
    k.box([0,2.96,z],[8.89,.18,.13],cream,"dry",car);
    k.box([0,2.72,z*.78],[6.9,.07,.40],brass,"metal",car);
  }
  for(const x of [-4.32,4.32]){
    k.box([x,1.92,0],[.15,1.99,2.63],"#60757d","metal",car);
    k.box([x*1.022,1.91,0],[.04,1.80,1.02],dark,"metal",car);
    k.box([x*1.029,2.20,0],[.025,.73,.79],blue,"glass",car);
  }
  // A cut along the aisle reveals the tray tables from overhead and both sides.
  for(const z of [-.94,.94]) k.slab([0,3.11,z],[9.09,.19,.87],"#9eaeb0",car);
  for(const x of [-2.65,-.91,1.20,2.87]){
    for(const z of [-.77,.77]){
      const bench=k.group("paired-seat",[x,1.015,z],car);bench.rotation.y=x<0?Math.PI/2:-Math.PI/2;
      seat(k,0,0,0,.93,bench);
      k.box([0,.83,-.20],[.59,.22,.045],cream,"dry",bench);
      k.box([x,2.85,z],[.24,.035,.16],lamp,"glow",car);
    }
  }
  const trace=table(k,-.05,1.01,.56,.99,.80,.67,car);
  cup(k,.20,1.73,.79,car);
  const liquid=k.group("tea-meniscus",[.20,1.936,.79],car);
  k.part("tube",[0,0,0],[.14,.008,.14],"#bc8845","wet",liquid);
  k.motion(liquid,t=>{liquid.rotation.z=.12+.08*Math.sin(t*6.7);});
  cloth(k,"traveller-coat",[1.28,1.99,-.74],.50,.68,"#b08362",car);
  k.part("ring",[-.73,1.59,.68],[.26,.29,.14],dark,"dry",car,[Math.PI/2,0,0]);
  for(const x of [-2.1,.11,2.41]){
    const strap=k.group("strap",[x,2.95,.46],car);
    k.beam([0,0,0],[0,-.29,0],.016,wood,"dry",strap);
    k.part("ring",[0,-.39,0],[.17,.22,.15],brass,"metal",strap);
    k.motion(strap,t=>{strap.rotation.z=.13+.085*Math.sin(t*5+x);});
  }
  const joint=k.group("bellows",[4.44,.94,0],car);
  for(let i=0;i<6;i++) k.box([i*.066,.85,0],[.04,1.70-i*.025,1.52],i%2?dark:"#728086","dry",joint);
  k.motion(joint,t=>{joint.scale.x=.91+.09*Math.sin(t*4.2);});
  k.motion(car,t=>{car.rotation.x=.006*Math.sin(t*6.1);car.position.y=.013*Math.sin(t*7.8);});
  for(let i=0;i<(k.low?6:12);i++){
    const scenery=k.group("passing-pines",[0,.02,-2.12-(i%2)*.82]);
    k.part("cone",[0,.8,0],[.92,1.5,.84],"#59766d","dry",scenery);
    k.part("cone",[0,1.46,0],[.66,1.03,.63],k.climate.snow?"#d7e0df":"#759183","dry",scenery);
    k.motion(scenery,t=>{scenery.position.x=5.3-10.6*fract(i*.618+t*.29);});
  }
  k.point([-.25,2.70,.03],15);
  return {target:[.08,2.07,.98],glint:[.1,1.027,.56],trace,frame:[0,2.03,0,5.52],eye:[4.3,4.48,10.8]};
}

