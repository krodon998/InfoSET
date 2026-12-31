import * as T from "three";
import {ink, porcelain, ice} from "./villa-shell.js";

import {drive, driveHeight, arrival, arrivalSnow, driveExposure, shelteredDriveStart} from "./villa-plan.js";

const floor=drive.y,cx=7.54,cz=drive.z,back=cz-1.64,front=cz+1.64;
const roofY=z=>2.40+.105*(z-back);
const bodyColor="#d5e5e9", trim="#3e5360";

// The roof shelters the parked car. Beyond its drip line, the two wheel
// paths compress the powder down to the sloping drive.
function trackedSnow(k) {
  const offsets=[-1.36,-1.12,-.90,-.81,-.72,-.62,-.51,0,.51,.62,.72,.81,.90,1.12,1.36];
  const pos=[],colors=[],index=[],light=new T.Color("#e4eef1"),packed=new T.Color("#8caebf");
  const stone=new T.Color("#899a9e");
  const xs=[shelteredDriveStart,drive.bayEnd-.39,drive.bayEnd,drive.bayEnd+.25,drive.crest,...Array.from({length:8},(_,i)=>
    drive.crest+(i+1)*(drive.end-drive.crest)/8)];
  for(let i=0;i<xs.length;i++) {
    const x=xs[i];
    for(let j=0;j<offsets.length;j++) {
      const dz=offsets[j],clear=T.MathUtils.smoothstep(Math.abs(Math.abs(dz)-.73),.055,.19);
      const z=cz-.04+dz,track=.009+.069*clear+.006*clear*Math.sin(i*1.17+dz*3.51);
      const cross=T.MathUtils.smoothstep(dz,.96,1.36)*(1-T.MathUtils.smoothstep(x,drive.crest,drive.crest+1.0));
      const cover=T.MathUtils.lerp(track,arrivalSnow(x,z),cross)*driveExposure(x,z);
      pos.push(x,driveHeight(x)+.002+cover*k.climate.snow,z);
      const tint=packed.clone().lerp(light,clear);
      stone.clone().lerp(tint,Math.min(1,cover*120)).toArray(colors,colors.length);
      if(i<xs.length-1 && j<offsets.length-1) {
        const a=i*offsets.length+j,b=a+offsets.length;
        index.push(a,a+1,b,b,a+1,b+1);
      }
    }
  }
  const g=new T.BufferGeometry();
  g.setAttribute("position",new T.Float32BufferAttribute(pos,3));
  g.setAttribute("color",new T.Float32BufferAttribute(colors,3));
  g.setIndex(index);g.computeVertexNormals();
  const mesh=new T.Mesh(g,k.material("dry"));mesh.name="snow-on-drive";
  mesh.receiveShadow=true;k.root.add(mesh);
}

// The side profile is cut around each tyre before the body is extruded.
function bodywork() {
  const s=new T.Shape();
  s.moveTo(-1.97,.49);s.lineTo(-1.90,.37);
  for(const axle of [-1.18,1.18]) {
    for(let i=0;i<=12;i++) {
      const a=Math.PI*(1-i/12);
      s.lineTo(axle+.355*Math.cos(a),.37+.312*Math.sin(a));
    }
  }
  for(const [x,y] of [[1.82,.37],[1.96,.46],[1.94,.77],[1.69,.86],
    [-1.12,.86],[-1.78,.73],[-1.98,.61]]) s.lineTo(x,y);
  s.closePath();
  const geometry=new T.ExtrudeGeometry(s,{depth:1.49,bevelEnabled:true,bevelSize:.028,bevelThickness:.035,bevelSegments:1});
  geometry.translate(0,0,-.745);
  return geometry;
}
const body=bodywork();
function windowPanel(k,car,a,b,c,d) {
  const g=new T.BufferGeometry();
  g.setAttribute("position",new T.Float32BufferAttribute([...a,...b,...c,...a,...c,...d],3));
  g.computeVertexNormals();k.part(g,[0,0,0],[1,1,1],"#7499a6","carGlass",car);g.dispose();
}
function hatchback(k) {
  const car=k.group("parked-hatchback",[cx,floor,cz-.04]);
  k.materials.carGlass=new T.MeshStandardMaterial({vertexColors:true,roughness:.20,metalness:.12,
    transparent:true,opacity:.46,depthWrite:false,side:T.DoubleSide});
  k.part(body,[0,0,0],[1,1,1],bodyColor,"enamel",car);
  for(const side of [-1,1]) {
    const lowZ=side*.726, highZ=side*.612;
    const a=[-1.03,.87,lowZ],b=[-.54,1.416,highZ],c=[.83,1.416,highZ],d=[1.49,.87,lowZ];
    windowPanel(k,car,a,b,c,d);
    for(const [p,q] of [[a,b],[b,c],[c,d],[a,d],[[.16,.87,lowZ],[.16,1.42,highZ]]])
      k.beam(p,q,.027,trim,"enamel",car);
    for(const xx of [-.12,1.04])
      k.box([xx,.749,side*.782],[.154,.027,.020],trim,"metal",car);
    k.box([.16,.62,side*.783],[.015,.39,.008],"#799097","dry",car);
    k.box([0,.397,side*.776],[1.53,.047,.026],trim,"dry",car);
    k.beam([-.78,.93,side*.73],[-.77,.96,side*.855],.028,trim,"metal",car);
    k.part("oval",[-.79,.98,side*.898],[.185,.10,.15],bodyColor,"enamel",car);
    for(const axle of [-1.18,1.18]) {
      k.part("tube",[axle,.302,side*.729],[.604,.174,.604],"#26323a","dry",car,[Math.PI/2,0,0]);
      k.part("tube",[axle,.302,side*.819],[.402,.017,.402],"#899ba0","metal",car,[Math.PI/2,0,0]);
      for(let i=0;i<5;i++) {
        const a=i*2*Math.PI/5;
        k.beam([axle,.302,side*.830],[axle+.163*Math.cos(a),.302+.163*Math.sin(a),side*.830],.019,trim,"enamel",car);
      }
    }
    k.box([-1.973,.623,side*.554],[.085,.098,.332],trim,"enamel",car);
    k.box([-2.018,.630,side*.554],[.010,.071,.303],"#d8e9ed","enamel",car);
    k.box([-2.025,.623,side*.683],[.008,.049,.043],"#dca16a","enamel",car);
    k.box([1.958,.709,side*.548],[.091,.111,.354],trim,"enamel",car);
    k.box([2.008,.715,side*.548],[.015,.080,.336],"#b6574b","enamel",car);
    k.beam([-1.801,.754,side*.542],[-1.13,.882,side*.525],.009,"#879ba4","enamel",car);
    k.part("oval",[.03,.962,side*.338],[.152,.346,.40],"#5d7278","dry",car,[0,0,-.13]);
    k.part("oval",[.083,1.154,side*.338],[.153,.188,.226],"#6f8285","dry",car);
  }
  windowPanel(k,car,[-1.03,.87,-.726],[-1.03,.87,.726],[-.54,1.416,.612],[-.54,1.416,-.612]);
  windowPanel(k,car,[.83,1.416,-.612],[.83,1.416,.612],[1.49,.87,.726],[1.49,.87,-.726]);
  k.box([.145,1.429,0],[1.43,.057,1.24],bodyColor,"enamel",car);
  k.box([-.77,.88,0],[.22,.067,1.25],trim,"dry",car);
  k.part("ring",[-.60,.976,.335],[.238,.238,.13],ink,"dry",car,[0,Math.PI/2,-.27]);
  k.box([.88,1.00,0],[.12,.28,1.03],"#667b81","dry",car);
  for(const z of [-.31,.28])
    k.beam([-1.019,.908,z-.19],[-.953,.978,z+.18],.012,trim,"dry",car);
  k.box([-1.990,.525,0],[.056,.110,.78],trim,"dry",car);
  for(let i=0;i<3;i++)
    k.box([-2.020,.49+i*.033,0],[.010,.009,.73],"#7f969d","metal",car);
  k.box([-1.970,.426,0],[.083,.075,1.36],trim,"enamel",car);
  k.box([1.978,.527,0],[.066,.110,.394],"#c1d0cf","dry",car);
  k.box([1.953,.431,0],[.092,.072,1.34],trim,"enamel",car);
}

export function carport(k) {
  const length=5.72,left=cx-length/2,right=cx+length/2;
  // Enter and leave nose-to-tail along the same drive. Its outer end
  // continues past the edge of the glass cube into the hillside.
  k.box([cx,floor-.104,cz],[length,.208,3.24],"#8b9c9f","wet");
  const {crest,end,drop,width}=drive,slope=Math.atan2(drop,end-crest);
  const roadLength=Math.hypot(end-crest,drop);
  const north=cz-width/2;
  // This apron meets both the covered parking slab and the side path at
  // their finished level, including the short corner outside the canopy.
  k.box([(right+crest)/2,floor-.106,(north+arrival.back)/2],
    [crest-right,.212,arrival.back-north],"#899da4","wet");
  k.box([(crest+end)/2-.045*Math.sin(slope),floor-drop/2-.045*Math.cos(slope),cz],
    [roadLength,.09,width],"#778a91","wet",k.root,[0,0,-slope]);
  if(k.climate.snow) trackedSnow(k);
  for(const side of [-1,1])
    k.beam([crest,floor+.008,cz+side*1.36],[end,floor-drop+.008,cz+side*1.36],.018,"#afb8b7","wet");
  // Three braced cantilevers on the uphill side leave both passenger doors free.
  const roofSlope=-Math.atan(.105), roofDepth=Math.hypot(front-back,.105*(front-back));
  for(const x of [left+.22,cx,right-.22]) {
    const z=back+.09;
    k.box([x,(floor+roofY(z))/2,z],[.102,roofY(z)-floor,.119],porcelain,"enamel");
    k.box([x,floor+.024,z],[.206,.048,.205],trim,"metal");
    k.beam([x,roofY(z)-.58,z],[x,roofY(z+.80)-.045,z+.80],.044,trim,"metal");
    k.beam([x,roofY(back)-.045,back],[x,roofY(front)-.045,front],.051,ink,"enamel");
  }
  for(let i=0;i<6;i++) {
    const xx=left+(i+.5)*length/6;
    k.box([xx,roofY(cz),cz],[length/6-.018,.044,roofDepth],"#86b6c0","glass",k.root,[roofSlope,0,0]);
    k.box([xx,roofY(cz)+.029,cz],[.035,.021,roofDepth],"#abc2c5","metal",k.root,[roofSlope,0,0]);
    if(k.climate.snow) {
      const snow=k.climate.snow;
      k.box([xx,roofY(back+.54)+.034+.023*snow,back+.54],[length/6-.025,.046*snow,.98],
        "#d6e4e9","dry",k.root,[roofSlope,0,0]);
    }
  }
  for(const z of [back,front]) k.box([cx,roofY(z),z],[length+.11,.096,.085],porcelain,"enamel");
  k.box([cx,roofY(front)-.057,front-.031],[length-.14,.014,.031],ice,"signal");
  k.beam([left+.16,roofY(back),back],[left+.16,floor+.03,back],.046,"#859ca6","metal");
  for(let i=0;i<6;i++) k.box([left+.16,floor+.006,back+.13+i*.049],[.167,.012,.021],trim,"metal");
  // The paved apron leads from the car door to the rear service entrance.
  k.box([(left+.90)/2,.150,-5.01],[left-.90,.10,.91],"#95a29f","wet");
  k.box([left+.16,.41,back+.12],[.17,.42,.11],ink,"enamel");
  k.beam([left+.16,.48,back+.18],[left+.16,.27,back+.25],.014,trim,"dry");
  k.part("ring",[left+.16,.32,back+.195],[.145,.156,.081],trim,"dry");
  k.box([left+.145,.55,back+.183],[.044,.018,.015],ice,"signal");
  hatchback(k);
}
