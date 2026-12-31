import * as T from "three";
import {fract} from "./workshop.js";
import {pavingY, libraryY, bedroomY, bedroomRoofY, libraryRoofY, pool, ladder, libraryPorch, gardenTreads, stairFootZ, bench, loungers, eastWalk, courtBridge, arrival, drive, arrivalSnow, driveExposure, shelteredDriveStart} from "./villa-plan.js";

const smooth=T.MathUtils.smoothstep;
const mix=T.MathUtils.lerp;
const fresh=new T.Color("#f2f7fb"), packed=new T.Color("#86abc0");
const crust=[new T.Color("#99baca"),new T.Color("#c0d6de"),new T.Color("#e3eef3")];

// One stride in each stair tread, then an alternating walk to the pool ladder.
function bootTrail() {
  const steps=[{x:libraryPorch.x,z:1.58}];
  for(const step of gardenTreads) steps.push({x:libraryPorch.x,z:(step.back+step.front)/2});
  const route=[[libraryPorch.x,stairFootZ+.22],[6.66,4.16],[5.88,5.26],[5.12,6.53],
    [5.29,7.80],[4.96,8.60],[4.15,8.98],[ladder.socketX+.11,ladder.z]];
  let distance=0, stride=0;
  for(let i=1;i<route.length;i++) {
    const [x,z]=route[i-1],dx=route[i][0]-x,dz=route[i][1]-z,len=Math.hypot(dx,dz);
    while(stride<distance+len) {
      const u=(stride-distance)/len;steps.push({x:x+dx*u,z:z+dz*u});stride+=.46;
    }
    distance+=len;
  }
  return steps.map((p,i)=>{
    const a=steps[Math.max(0,i-1)],b=steps[Math.min(steps.length-1,i+1)];
    const heading=Math.atan2(b.x-a.x,b.z-a.z), side=i%2?1:-1;
    return {x:p.x+side*.104*Math.cos(heading),z:p.z-side*.104*Math.sin(heading),
      sin:Math.sin(heading+side*.095),cos:Math.cos(heading+side*.095)};
  });
}

function printDepth(x,z,prints) {
  for(const p of prints) {
    const dx=x-p.x,dz=z-p.z;
    if(Math.abs(dx)>.21 || Math.abs(dz)>.21) continue;
    const along=dx*p.sin+dz*p.cos,across=dx*p.cos-dz*p.sin;
    const toe=Math.hypot(across/.066,(along-.044)/.105);
    const heel=Math.hypot(across/.054,(along+.084)/.056);
    const r=Math.min(toe,heel);
    if(r<1) return 1-smooth(r,.56,1);
  }
  return 0;
}
function samples(start,end,spacing,extra) {
  const n=Math.ceil((end-start)/spacing);
  const coords=Array.from({length:n+1},(_,i)=>mix(start,end,i/n));
  coords.push(...extra.filter(a=>a>start+.002 && a<end-.002));
  return coords.sort((a,b)=>a-b).filter((v,i,a)=>!i || v-a[i-1]>.001);
}
function shelter(x,z,left,right,back,front) {
  // Deposition feathers out underneath the eaves and seats.
  const d=Math.max(left-x,x-right,back-z,z-front);
  return smooth(d,-.18,.13);
}

const eastBank=(x,z)=>.101+.079*(x-9.30)/2.51+.031*Math.sin(z*.9);
function snowpack(k) {
  const snow=k.climate.snow, prints=bootTrail();
  const positions=[],colors=[],indices=[],tint=new T.Color();
  function vertex(x,y,z,c) {
    positions.push(x,y,z);colors.push(c.r,c.g,c.b);
    return positions.length/3-1;
  }
  function patch(left,right,back,front,y,depth,track=false,step=.30) {
    const nearby=track?prints.filter(p=>p.x>left-.2 && p.x<right+.2 && p.z>back-.2 && p.z<front+.2):[];
    // A footprint refines its own rows only. Stitch adjacent rows at their
    // actual x coordinates so the untouched half of the yard stays coarse.
    const spacing=k.low?step*1.38:step, base=samples(left,right,spacing,[]);
    const zs=samples(back,front,spacing,nearby.flatMap(p=>[-.135,-.08,-.026,.034,.083,.14].map(d=>p.z+d)));
    const start=positions.length/3, heights=[], rows=[];
    for(const z of zs) {
      const close=nearby.filter(p=>Math.abs(z-p.z)<.25);
      const xs=close.length?samples(left,right,spacing,close.flatMap(p=>[-.09,-.045,0,.045,.09].map(d=>p.x+d))):base;
      rows.push({xs,offset:heights.length});
      for(const x of xs) {
        const u=(x-left)/(right-left),v=(z-back)/(front-back);
        const imprint=printDepth(x,z,close);
        const h=snow*Math.max(0,depth(x,z,u,v))*(1-(.62+.23*snow)*imprint);
        const texture=.5+.5*Math.sin(1.94*x+3.70*z+.68*Math.sin(z*3.1));
        tint.copy(fresh).lerp(packed,.09*texture+.66*imprint);
        heights.push(h);vertex(x,y+.002+h,z,tint);
      }
    }
    function triangle(a,b,c) {
      if(Math.max(heights[a],heights[b],heights[c])>=.006) indices.push(start+a,start+b,start+c);
    }
    for(let j=1;j<rows.length;j++) {
      const a=rows[j-1],b=rows[j];
      let i=0,h=0;
      while(i+1<a.xs.length || h+1<b.xs.length) {
        const upper=a.offset+i, lower=b.offset+h;
        if(h+1===b.xs.length || (i+1<a.xs.length && a.xs[i+1]<=b.xs[h+1])) {
          triangle(upper,lower,upper+1);i++;
        } else {
          triangle(upper,lower,lower+1);h++;
        }
      }
    }
    // Fresh powder, a compacted middle layer and the old blue crust are
    // exposed on each tread nose and on the cut edge of a deep drift.
    function edge(a,b) {
      if(Math.max(heights[a],heights[b])<.008) return;
      const ia=(start+a)*3,ib=(start+b)*3;
      for(let layer=0;layer<3;layer++) {
        const levels=[.00,.32,.72,1],color=crust[layer];
        const p=vertex(positions[ia],y+.002+heights[a]*levels[layer],positions[ia+2],color);
        vertex(positions[ib],y+.002+heights[b]*levels[layer],positions[ib+2],color);
        vertex(positions[ib],y+.002+heights[b]*levels[layer+1],positions[ib+2],color);
        vertex(positions[ia],y+.002+heights[a]*levels[layer+1],positions[ia+2],color);
        indices.push(p,p+1,p+2,p,p+2,p+3);
      }
    }
    const first=rows[0],last=rows[rows.length-1];
    for(let i=1;i<first.xs.length;i++) edge(i-1,i);
    for(let i=1;i<last.xs.length;i++) edge(last.offset+i,last.offset+i-1);
    for(let j=1;j<rows.length;j++) {
      const a=rows[j-1],b=rows[j];edge(b.offset,a.offset);
      edge(a.offset+a.xs.length-1,b.offset+b.xs.length-1);
    }
  }

  const lee=(x,z)=>Math.exp(-Math.pow((x-8.91)/.68,2))*(.6+.4*Math.cos(z*.82));
  function courtCover(x,z) {
    let depth=.075+.020*Math.sin(z*2.1+x*.77)+.21*lee(x,z);
    depth*=shelter(x,z,6.01,8.38,9.60,11.92);
    depth*=shelter(x,z,bench.x-.31,bench.x+.35,bench.z-.82,bench.z+.82);
    depth*=shelter(x,z,8.19,9.17,4.10,6.15);
    for(const seatZ of loungers.z)
      depth*=shelter(x,z,loungers.x-.96,loungers.x+.99,seatZ-.40,seatZ+.40);
    // Thin windward coping, a cleared rim around the ladder's two sockets.
    if(x<3.80) depth*=.28+.72*smooth(x,3.10,3.80);
    if(Math.abs(z-ladder.z)<.58 && x<3.75) depth*=.52;
    return depth;
  }
  patch(3.095,9.23,stairFootZ,15.87,pavingY,courtCover,true,.25);
  const left=libraryPorch.x-libraryPorch.width/2,right=left+libraryPorch.width;
  patch(3.095,left,1.75,stairFootZ,pavingY,courtCover);
  patch(right,9.23,1.75,stairFootZ,pavingY,courtCover);
  patch(-8.48,-6.73,1.84,15.84,pavingY,(x,z,u)=>
    (.041+.109*(1-u)**2+.02*Math.cos(z*2+u))*shelter(x,z,-7.30,-6.73,1.91,11.81));
  patch(-7.25,-6.78,1.98,11.73,pavingY+.133,(x,z,u)=>.035+.046*u+.015*Math.cos(z*2.3));
  function treadCover(x,z,u,v) {
    return .035+.046*v+.19*Math.exp(-Math.pow((1-u)/.17,2))+.009*Math.cos(x*6.+z);
  }
  for(const t of gardenTreads) patch(left,right,t.back,t.front,t.y,treadCover,true,.15);
  patch(left,right,libraryPorch.doorZ+.085,libraryPorch.lipZ,libraryY,
    (x,z,u,v)=>treadCover(x,z,u,v)*smooth(v,.04,.94),true,.15);
  // The lower veranda and heated indoor floors sit under the eaves.
  // The exposed upper ledge catches snow beyond the bedroom glazing.
  patch(-4.32,.66,.39,1.37,bedroomY,(x,z,u,v)=>.022+.081*v+.016*Math.sin(x*4)*v);
  function roof(x,z,w,d,y) {
    const roofTop=y+.1418,east=x+w/2,front=z+d/2;
    patch(east-.88,east-.11,z-d/2+.62,front-.60,roofTop,
      (a,b,u,v)=>(.035+.21*Math.sin(Math.PI*u*.9)**1.5)*(.62+.38*Math.sin(Math.PI*v)));
    patch(x-w/2+.67,east-.89,front-.32,front-.085,roofTop,
      (a,b,u,v)=>.014+.071*v*(.72+.28*Math.cos(a*2.2)));
    // A ribbon catches on the raised PV cassette. The wind-scoured cells
    // beside it keep their blue glass and sit above the lower roof covering.
    const px=x-.18,pw=w*.65,pd=d*.60;
    patch(px-pw*.42,px+pw*.39,z-pd*.43,z-pd*.24,y+.252,
      (a,b,u,v)=>.084*(1-v)**1.2*(.55+.45*Math.sin(Math.PI*u))+.008);
  }
  roof(-1.59,-2.12,5.47,4.90,bedroomRoofY);
  roof(6.62,-.67,4.69,3.96,libraryRoofY);
  patch(8.3,9.08,4.27,5.99,pavingY+.215,(x,z,u,v)=>.038+.08*u+.02*Math.sin(4*z));
  patch(-8.47,-5.00,-3.88,1.50,.0575,(x,z,u)=>.072+.12*(1-u)**2+.02*Math.sin(z*2));
  // The sheltered channel stays open beneath the footbridge. On the
  // adjoining paved walk a used centre line separates the two snow banks.
  patch(9.27,9.81,-4.35,15.69,-.06,(x,z)=>eastBank(x,z)*smooth(z,-3.80,-3.52)
    *smooth(Math.abs(z-courtBridge.z),courtBridge.width/2,courtBridge.width/2+.18));
  patch(11.45,11.81,-4.35,15.69,-.06,(x,z)=>eastBank(x,z)*smooth(z,-3.80,-3.52));
  patch(arrival.left,arrival.right,arrival.back,arrival.front,eastWalk.y,arrivalSnow,false,.18);
  // The strip outside the tyre mesh and the sheltered corner beside it
  // share its deposition profile all the way to the paved turn.
  const trackEdge=drive.z-.04+1.36;
  const sideSnow=(x,z)=>arrivalSnow(x,z)*driveExposure(x,z);
  patch(arrival.left,drive.crest,trackEdge,arrival.back,drive.y,sideSnow,false,.17);
  patch(arrival.left,shelteredDriveStart,-4.30,trackEdge,drive.y,sideSnow,false,.17);
  patch(eastWalk.x-eastWalk.width/2,eastWalk.x+eastWalk.width/2,eastWalk.back,eastWalk.front,eastWalk.y,
    (x,z)=>.012+.095*smooth(Math.abs(x-eastWalk.x+.04*Math.sin(z)*smooth(z,eastWalk.back,eastWalk.back+.65)),.28,.81)
      *smooth(Math.abs(z-courtBridge.z),.43,.91),false,.22);
  patch(-11.18,-8.66,-4.35,15.69,-.06,(x,z,u)=>.102+.075*(1-u)+.027*Math.cos(z*.8));
  const geometry=new T.BufferGeometry();
  geometry.setAttribute("position",new T.Float32BufferAttribute(positions,3));
  geometry.setAttribute("color",new T.Float32BufferAttribute(colors,3));
  geometry.setIndex(indices);geometry.computeVertexNormals();
  const mesh=new T.Mesh(geometry,new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}));
  mesh.name="settled-snow";mesh.receiveShadow=true;k.root.add(mesh);
}

function blownPowder(k) {
  // Wind carries loose roof powder to a narrow ridge of fresh snow below
  // the pavilion. Each grain's fall ends on that bank at its own x/z.
  const roofX=6.62+4.69/2-.08,roofY=libraryRoofY+.22,roofZ=-.67;
  const n=k.low?12:38,width=1.72, climate=k.climate;
  const centerX=roofX+.11+.48+.48*climate.wind;
  const baseY=(x,z)=>-.06+.002+climate.snow*eastBank(x,z);
  const profile=(x,z)=>Math.max(0,1-((x-centerX)/.27)**2-((z-roofZ)/1.10)**2);
  const growth=t=>Math.min(1,t/6.6);
  const drift=k.group("powder-deposit",[centerX,0,roofZ]);
  const rings=3,sides=k.low?10:18,pos=[],buildup=[],indices=[];
  function depositVertex(dx,dz) {
    const x=centerX+dx,z=roofZ+dz,s=profile(x,z);
    pos.push(dx,baseY(x,z)+.001+.041*s,dz);buildup.push(.021*s);
  }
  depositVertex(0,0);
  for(let ring=1;ring<=rings;ring++) {
    for(let i=0;i<sides;i++) {
      const a=i*2*Math.PI/sides,r=ring/rings;
      depositVertex(.27*r*Math.cos(a),1.10*r*Math.sin(a));
      const current=1+(ring-1)*sides+i,next=1+(ring-1)*sides+(i+1)%sides;
      if(ring===1) indices.push(0,next,current);
      else indices.push(current-sides,next,current,current-sides,next-sides,next);
    }
  }
  const cap=new T.BufferGeometry(),points=new T.Float32BufferAttribute(pos,3).setUsage(T.DynamicDrawUsage);
  cap.setAttribute("position",points);cap.setIndex(indices);cap.computeVertexNormals();
  cap.computeBoundingSphere();cap.boundingSphere.radius+=.021;
  const mound=new T.Mesh(cap,new T.MeshLambertMaterial({color:"#e5f0f6"}));
  mound.receiveShadow=true;drift.add(mound);
  // Only the 31–55 vertices on this ridge grow. Updating their heights avoids
  // retaining a morph texture and shadow shader variants across weather changes.
  let lastFill=-1;
  k.motion(drift,t=>{
    const fill=growth(t);
    if(fill===lastFill) return;
    lastFill=fill;
    for(let i=0;i<points.count;i++) points.setY(i,pos[i*3+1]+buildup[i]*fill);
    points.needsUpdate=true;cap.computeVertexNormals();
  });

  const roof=k.group("spindrift-at-eave",[roofX,roofY,roofZ]),tracks=[];
  const data=new T.Float32BufferAttribute(new Float32Array(n*3),3).setUsage(T.DynamicDrawUsage);
  for(let i=0;i<n;i++) {
    const z=(fract(i*.723)-.5)*width, endZ=z+.065*Math.sin(i*2.3);
    const dx=centerX-roofX+(fract(i*.71+.2)-.5)*.21;
    tracks.push({z,endZ,dx,rate:.49+.19*fract(i*.53),phase:fract(i*.618),
      floor:baseY(roofX+dx,roofZ+endZ)+.001,load:profile(roofX+dx,roofZ+endZ)});
  }
  const g=new T.BufferGeometry();g.setAttribute("position",data);
  const mat=new T.PointsMaterial({color:"#e2f1fc",size:.036,transparent:true,opacity:.75,depthWrite:false});
  const specks=new T.Points(g,mat);specks.frustumCulled=false;roof.add(specks);
  k.motion(roof,t=>{
    const depth=.041+.021*growth(t);
    tracks.forEach((p,i)=>{
      const u=fract(t*p.rate+p.phase), touchdown=p.floor+depth*p.load-roofY;
      data.setXYZ(i,mix(.11,p.dx,u),.10*Math.sin(Math.PI*u)+touchdown*u*u,
        mix(p.z,p.endZ,u)+.064*Math.sin(Math.PI*u)*Math.sin(i+t));
    });
    data.needsUpdate=true;
  });
}

function wetStone(k) {
  const rain=k.climate.weather==="after_rain" ? .56 : k.climate.rain;
  if(rain<=0) return;
  k.materials.film=new T.MeshStandardMaterial({vertexColors:true,roughness:.15,metalness:.14,transparent:true,opacity:.40,depthWrite:false});
  for(const t of gardenTreads) {
    const z=(t.front+t.back)/2;
    k.part("oval",[libraryPorch.x+.86,t.y+.004,z],[.31+.22*rain,.006,.11],"#9bc5d0","film");
  }
  for(let i=0;i<5;i++) {
    const x=4.08+fract(i*.632)*.78,z=3.73+1.68*i;
    k.part("oval",[x,pavingY+.005,z],[.40+rain*.53,.008,.14+.19*rain],"#85b2be","film",k.root,[0,.38*Math.sin(i),0]);
  }
}

export function weatherOnVilla(k) {
  if(k.climate.snow) {
    snowpack(k);
    blownPowder(k);
  } else wetStone(k);
}

// An open rain channel carries roof runoff down the side of the stairs into
// the raised sedge bed. Its sloping stone support stays above the pavement.
export function libraryDrain(k) {
  const x=8.53, back=1.26, front=4.23, high=.65, low=.42, width=.25;
  const len=Math.hypot(front-back,high-low), angle=Math.atan2(high-low,front-back);
  const yAt=z=>mix(high,low,(z-back)/(front-back));
  for(let i=0;i<8;i++) {
    const z=back+(i+.5)*(front-back)/8,h=yAt(z)-pavingY;
    k.box([x,pavingY+h/2,z],[width-.03,h,(front-back)/8+.001],"#90a1a8","dry");
  }
  k.box([x,(high+low)/2,(back+front)/2],[width,.041,len],"#6d8894","metal",k.root,[angle,0,0]);
  for(const side of [-1,1]) k.box([x+side*width/2,(high+low)/2+.052,(back+front)/2],
    [.032,.12,len],"#90a6ad","enamel",k.root,[angle,0,0]);
  if(k.climate.snow) {
    for(let i=0;i<9;i++) {
      const z=back+.18+i*.31;
      k.part("oval",[x+.05,yAt(z)+.073,z],[.16,.084+.05*k.climate.snow,.43],"#d9ebf1","dry");
    }
    for(let i=0;i<5;i++) k.part("cone",[x-.09+i*.045,low-.065,front],[.032,.12+.06*fract(i*.61),.032],"#b2d9e4","drop",k.root,[Math.PI,0,0]);
    return;
  }
  const rain=k.climate.rain;
  if(!rain) return;
  k.box([x,(high+low)/2+.028,(front+back)/2],[width-.04,.01,len],"#80b9c7","drop",k.root,[angle,0,0]);
  const run=k.group("rain-through-stair-channel",[x,0,0]);
  const count=k.low?3:5;
  for(let i=0;i<count;i++) {
    const glint=k.group("gutter-wavelet",[0,0,0],run);
    k.part("oval",[(fract(i*.61)-.5)*.12,0,0],[.078,.010,.12],"#d4e9ed","drop",glint);
    k.motion(glint,t=>{
      const z=back+.07+(front-back-.14)*fract(t*(.20+.43*rain)+i/count);
      glint.position.set(0,yAt(z)+.036,z);
    });
  }
}
