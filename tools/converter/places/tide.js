import {wood,dark,cream,stone,brass,lamp,blue,fract,table,seat,cup,panes,eaves,ripples} from "./workshop.js";

export function tide(k) {
  k.box([-3.98,.10,-.9],[2.35,1.0,6.6],"#666d68","wet");
  for(let i=0;i<24;i++) k.part("rock",[-4.9+fract(i*.71)*2.7,.09+fract(i*.38)*.38,-3.7+fract(i*.618)*7.25],
    [.67,.63,.78],"#777b70","wet",k.root,[0,i,.36]);
  for(const x of [-2.6,-.16,1.74]) for(const z of [-2.1,1.57]) k.beam([x,-.53,z],[x,1.03,z],.155,dark);
  k.slab([-.48,.97,-.23],[5.95,.23,3.99],wood);
  for(let i=0;i<28;i++) k.box([-3.31+i*.209,1.09,-.23],[.015,.008,3.94],dark,"wet");
  k.slab([2.93,.71,1.03],[2.24,.16,1.06],wood);
  panes(k,[-1.02,1.09,.29],3.45,1.69);
  panes(k,[-1.02,1.09,-1.92],3.45,1.69);
  panes(k,[-2.73,1.09,-.82],2.22,1.69,Math.PI/2);
  k.box([.72,1.91,-.82],[.10,1.65,2.21],"#708887","metal");
  k.slab([-1.0,2.88,-.80],[3.96,.18,2.69],"#53656c");
  seat(k,-1.50,1.12,-1.51,1.80);
  const trace=table(k,-1.64,1.10,-.37,1.55,.66,.65);
  cup(k,-2.18,1.82,-.35);
  k.box([-.13,1.95,-1.79],[.65,.48,.15],wood);
  for(let i=0;i<5;i++) k.box([-.31+i*.09,1.96,-1.70],[.035,.27,.01],dark);
  k.part("oval",[-.55,1.38,-.49],[.37,.46,.37],cream,"metal");
  k.beam([-.52,1.43,-.5],[-.28,1.58,-.46],.054,cream);
  k.point([-1.11,2.43,-.62],13); eaves(k,[-1,2.79,.54],3.92,1.63);
  k.beam([1.22,.23,-1.45],[1.22,3.94,-1.45],.064,cream);
  const sock=k.group("windsock-hoop",[1.22,3.83,-1.45]);
  for(let i=0;i<6;i++) k.part("tube",[.07+i*.16,0,0],[.40-i*.047,.18,.40-i*.047],i%2?cream:"#b75a46","dry",sock,[0,0,Math.PI/2]);
  k.motion(sock,(t,c)=>{sock.rotation.z=-.34+.18*c.wind+.09*Math.sin(t*3);sock.rotation.y=.21*Math.sin(t*2.7);});
  k.box([2.03,1.24,1.47],[.17,2.51,.15],cream);
  for(let i=0;i<15;i++) k.box([2.03,.08+i*.163,1.55],[i%5?.08:.15,.028,.011],dark);
  const buoy=k.group("tethered-buoy",[3.36,.22,-.49]);
  k.part("oval",[0,.07,0],[.54,.61,.54],"#b95740","wet",buoy);
  k.part("tube",[0,.36,0],[.13,.42,.13],cream,"metal",buoy);
  k.motion(buoy,(t,c)=>{buoy.position.y=.23+.18*Math.sin(t*2.3);buoy.rotation.z=.14*c.wind*Math.cos(t*2.3);});
  k.beam([-2.73,1.09,-1.65],[-2.73,3.87,-1.65],.12,dark);
  k.part("tube",[-2.73,3.95,-1.65],[.44,.34,.44],lamp,"glow");
  const beacon=k.group("sweeping-beacon",[-2.73,3.97,-1.65]);
  k.part("cone",[.58,0,0],[.27,1.18,.27],cream,"glass",beacon,[0,0,Math.PI/2]);
  k.motion(beacon,t=>{beacon.rotation.y=t*1.64;});
  k.part("ring",[-2.12,1.62,1.69],[.65,.65,.48],"#cd7350","dry");
  for(const x of [3.56,3.96]) k.beam([x,-.11,1.60],[x,.94,1.60],.035,brass);
  for(let i=0;i<5;i++) k.beam([3.56,.04+i*.18,1.60],[3.96,.04+i*.18,1.60],.023,brass);
  ripples(k,2.21,.06,-.95,3.04);
  return {target:[.46,2.10,1.06],trace,water:[0,.035,0,10.9,8.6],
    glint:[1.77,.049,2.27],frame:[0,2.28,0,5.56],eye:[5.26,5.70,11.0]};
}

