import {wood,brass,cream,tree,panes,fract,ripples,lampStand} from "./workshop.js";

export function lodge(k) {
  // Keep the Blender valley, its bolted bridge and the original writing desk.
  // The stream flows towards the viewer between the two banks.
  tree(k,[-3.4,.38,-.82],3.25,.81);
  panes(k,[-1.92,1.44,5.95],.87,1.02,-.42);
  const mobile=k.group("brass-wind-chime",[-2.2,3.19,4.86]);
  k.beam([0,0,0],[0,-.25,0],.012,brass,"metal",mobile);
  for(let i=0;i<4;i++) k.beam([-.11+i*.075,-.23,0],[-.11+i*.075,-.58-i*.04,0],.021,brass,"metal",mobile);
  k.motion(mobile,(t,c)=>{mobile.rotation.z=.12*c.wind*Math.sin(t*2.6);});
  for(let band=0;band<4;band++){
    const stream=k.group("surface-current",[-1.3+.72*band,.052,-1.7+band*.34]);
    for(let i=0;i<7;i++) k.part("oval",[.18*Math.sin(i),0,i*.49],[.055,.011,.23],i%3? "#abbfba":wood,"wet",stream);
    k.motion(stream,t=>{stream.position.z=-1.7+band*.34+.48*fract(t*.94+band*.23);});
  }
  ripples(k,.02,.041,.75,2.3);
  for(let i=0;i<6;i++) k.part("oval",[-2.9+i*.135,.857,7.4-i*.27],[.10,.016,.24],"#584b40","wet");
  lampStand(k,-2.78,.85,7.48,1.12);
  k.point([-1.74,2.12,5.85],8);
  return {legacy:true,glint:[.23,.065,-.45], frame:[0,3.29,-1.62,6.85]};
}

