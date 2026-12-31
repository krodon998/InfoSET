import * as T from "three";
import {lockTime, waveGLSL} from "../atmosphere.js";

// Only the reflected image starts close to the water. It reaches the real
// converter's pose as the object solidifies. No surface decal outlives it.
export function poolReflectionPose(stage,clock,ghost) {
  const water=stage.water, echo=water?.userData.echo;
  if(!echo) return;
  const blend=T.MathUtils.smoothstep(clock,2.70,lockTime);
  echo.position.lerpVectors(echo.start,stage.prism.position,blend);
  echo.scale.setScalar(T.MathUtils.lerp(.76,stage.prism.scale.x,blend));
  echo.matrix.compose(echo.position,stage.prism.quaternion,echo.scale);
  if(stage.low){
    water.material.uniforms.echoInverse.value.copy(echo.matrix).invert();
    water.material.uniforms.echoGain.value=ghost;
  }
  return echo.matrix;
}

// Clip a reflected ray against the actual five planes of the inverted
// square pyramid. The low tier needs no reflection pass or extra draw call.
const cheapEchoGLSL=`
  uniform mat4 echoInverse;
  uniform float echoGain;
  void clipFace(vec3 n,float bound,vec3 o,vec3 d,inout vec2 span){
    float speed=dot(n,d),gap=bound-dot(n,o);
    if(abs(speed)<.00001){if(gap<0.)span.y=-1.;return;}
    float hit=gap/speed;
    if(speed<0.)span.x=max(span.x,hit);else span.y=min(span.y,hit);
  }
  float poolImage(vec3 at,vec3 eyeRay,vec3 normal){
    vec3 o=(echoInverse*vec4(at,1.)).xyz;
    vec3 d=mat3(echoInverse)*reflect(eyeRay,normal);
    float slope=.99/1.56;
    vec2 span=vec2(0.,10000.);
    clipFace(vec3(0.,1.,0.),.52,o,d,span);
    clipFace(vec3(1.,-slope,0.),1.04*slope,o,d,span);
    clipFace(vec3(-1.,-slope,0.),1.04*slope,o,d,span);
    clipFace(vec3(0.,-slope,1.),1.04*slope,o,d,span);
    clipFace(vec3(0.,-slope,-1.),1.04*slope,o,d,span);
    vec3 p=o+d*span.x;
    float facet=abs(p.x)>abs(p.z)?.72:1.;
    return facet*smoothstep(0.,.18,span.y-span.x);
  }`;

// Both edges sample the same world point on the undisturbed water plane,
// including the local pause as the freeze wave reaches the end of the pool.
const basinWaveGLSL=`
  float poolSwell(vec3 p){
    float t=stopClock(time,distance(p,source));
    float swell=sin(p.x*.99+p.z*2.05-t*2.3)+.45*sin(p.z*4.6-p.x*.63-t*3.1);
    return mix(.003+.015*wind+.034*rainWet,.0025,snow)*swell;
  }`;

function waterSection(width,depth,length,segments,uniforms,level) {
  const material=new T.ShaderMaterial({
    uniforms:{...uniforms,waterLevel:{value:level}},transparent:true,depthWrite:false,
    vertexShader:`varying vec3 wp;varying float height;uniform vec3 source;
    uniform float time,rainWet,wind,snow,waterLevel;
    ${waveGLSL} ${basinWaveGLSL}
    void main(){vec4 w=modelMatrix*vec4(position,1.);
      height=uv.y;w.y+=uv.y*poolSwell(vec3(w.x,waterLevel,w.z));
      wp=w.xyz;gl_Position=projectionMatrix*viewMatrix*w;}`,
    fragmentShader:`varying vec3 wp;varying float height;uniform vec3 source;
    uniform float time,rainWet,snow,lampLevel;
    ${waveGLSL}
    void main(){float t=stopClock(time,distance(wp,source)),x=wp.x,h=height;
      vec3 c=mix(vec3(.018,.102,.140),vec3(.082,.355,.378),smoothstep(0.,1.,h));
      float f=sin(x*4.1+h*7.3-t*1.7+.88*sin(x*2.54-h*10.+t));
      float g=sin(x*3.15-h*10.8+t*1.23+.70*sin(x*4.3+h*5.));
      float caustic=pow(clamp(1.-abs(f-g)*.67,0.,1.),12.);
      c+=vec3(.071,.16,.15)*caustic*(.37+.50*h)*(1.-.52*snow);
      float meniscus=smoothstep(.95,.982,h)*(1.-smoothstep(.982,1.,h));
      c+=meniscus*vec3(.21,.41,.40)*(.66+.34*f);
      c=mix(c,vec3(.065,.171,.235),snow*.30);
      c*=1.-.18*lampLevel; c+=vec3(.039,.022,.006)*lampLevel*caustic;
      gl_FragColor=vec4(c,.70+.09*(1.-h)+.07*rainWet);
      #include <colorspace_fragment>
    }`});
  const edge=new T.Mesh(new T.PlaneGeometry(width,depth,segments,4),material);
  // The parent plane is rotated onto XZ. Here local -Y is the front and
  // local Z is height. Hiding the parent also hides this face in the mirror pass.
  edge.rotation.x=Math.PI/2;edge.position.set(0,-length/2,-depth/2);
  edge.name="pool-water-section";edge.renderOrder=-1;
  return edge;
}

// The basin/station/shore selects an actual water footprint and elevation.
// Disturbance follows the wave's local clock even when the camera moves.
export function surface(stage, [x,y,z,w,d]) {
  const court = Boolean(stage.spec.builtFoundation);
  const cheapEcho=stage.low && stage.spec.waterEcho;
  const uniforms={
    mirror:{value:stage.reflection.texture}, mirrorP:{value:new T.Matrix4()},
    basin:{value:new T.Vector2(x+w/2,z-d/2)}, westBank:{value:x-w/2},
    wind:{value:stage.kit.climate.wind}, snow:{value:stage.kit.climate.snow},
    time:{value:0}, rainWet:{value:stage.kit.climate.rain}, source:{value:stage.target},
    lampLevel:{value:stage.kit.climate.lamps}, cheap:{value:stage.low?1:0}, tint:{value:new T.Color(stage.kit.climate.snow?"#688794":"#477e80")},
  };
  if(cheapEcho) Object.assign(uniforms,{echoInverse:{value:new T.Matrix4()},echoGain:{value:0}});
  const material = new T.ShaderMaterial({uniforms,side:T.DoubleSide,transparent:court,depthWrite:!court,defines:court?{RAIN_COURT:1}:{},
    vertexShader:`varying vec3 wp;varying vec4 mv;uniform mat4 mirrorP;
    uniform float time,rainWet,wind,snow;uniform vec3 source;
    ${waveGLSL}
    #ifdef RAIN_COURT
    ${basinWaveGLSL}
    #endif
    void main(){vec4 w=modelMatrix*vec4(position,1.);
    #ifdef RAIN_COURT
    w.y+=poolSwell(w.xyz);
    #endif
    wp=w.xyz;mv=mirrorP*w;gl_Position=projectionMatrix*viewMatrix*w;}`,
    fragmentShader:`varying vec3 wp;varying vec4 mv;uniform vec2 basin;uniform float time,rainWet,cheap,lampLevel,westBank,wind,snow;uniform vec3 source,tint;uniform sampler2D mirror;
    ${waveGLSL}
    ${cheapEcho?cheapEchoGLSL:""}
    void main(){float t=stopClock(time,distance(wp,source));vec2 q=wp.xz;
      float a=sin(q.x*4.+q.y*6.+t*2.6+sin(q.y*2.2)),b=sin(q.y*10.-t*2.+q.x);
      float chop=1.;
      #ifdef RAIN_COURT
      chop=mix(.34+.66*clamp(wind*.55+rainWet*.55,0.,1.),.12,snow);
      #endif
      vec2 cell=floor(q*2.8);float seed=fract(sin(dot(cell,vec2(17.3,52.1)))*1452.);
      float phase=fract(t*(.9+seed)+seed),ring=(1.-smoothstep(.025,.065,abs(length(fract(q*2.8)-.5)-phase*.59)))*(1.-phase)*rainWet;
      vec3 c=tint*(.73+chop*(.10*a+.07*b))+vec3(.15,.19,.20)*ring;
      if(cheap<.5){vec2 uv=mv.xy/mv.w*.5+.5+vec2(a,b)*(.004*chop);
        vec3 reflection=texture2D(mirror,clamp(uv,.003,.997)).rgb;
        float fres=1.-abs(normalize(cameraPosition-wp).y);
        c=mix(c,reflection,.31+.36*fres);}
      c+=chop*vec3(.18,.25,.25)*pow(max(0.,.52*a+.48*b),8.);
      #ifdef RAIN_COURT
      // Gold breaks across the windward facets beneath the lit gallery.
      float crest=sin(q.y*9.+q.x*1.7-t*2.4+2.7*sin(q.x*2.-q.y)+.7*sin(q.x*9.+q.y*3.5+t*.8));
      float broken=smoothstep(.22,.97,crest)*(.35+.65*max(a,0.));
      vec2 axis=normalize(cameraPosition.xz-vec2(-2.0,1.));
      vec2 rel=q-vec2(-2.0,1.);float along=dot(rel,axis);
      float gold=exp(-pow((rel.x*axis.y-rel.y*axis.x)/(.61+.14*max(0.,along)),2.))*exp(-.18*max(0.,along));
      float rim=pow(max(0.,sin(q.y*2.05+q.x*.99-t*2.3)*.62+a*.38),5.);
      c=mix(c,vec3(.008,.062,.15)+rim*vec3(.03,.13,.25),.46);
      c+=lampLevel*vec3(.65,.28,.075)*gold*mix(.12,broken,chop)+chop*vec3(.07,.19,.27)*broken*rim;
      vec2 strip=q-vec2(3.04,1.3);
      float blue=exp(-pow((strip.x*axis.y-strip.y*axis.x)/(.30+.08*max(0.,along)),2.));
      c+=vec3(.055,.33,.62)*blue*mix(.11,broken,chop)*exp(-.16*max(0.,along));
      ${cheapEcho?`float image=poolImage(wp,normalize(wp-cameraPosition),normalize(vec3(a*.024*chop,1.,b*.019*chop)));
      c=mix(c,vec3(.61,.75,.81),image*echoGain*.34);`:""}
      // A shelf of marginal ice grows up the sheltered west and rear walls.
      // The pool stays clear at the return jets and on the ladder side.
      float margin=min(q.x-westBank,q.y-basin.y);
      float shelf=.13+.14*snow+.07*sin(q.y*3.1+q.x)+.04*sin(q.x*11.2-q.y*7.);
      float jets=min(length(q-vec2(-4.85,basin.y)),length(q-vec2(1.65,basin.y)));
      float ice=snow*(1.-smoothstep(shelf-.06,shelf+.025,margin))*smoothstep(.24,.64,jets);
      float veins=smoothstep(.93,1.,cos(q.x*25.+q.y*10.+2.*sin(q.y*8.)));
      c=mix(c,vec3(.29,.50,.62)+.09*veins,ice*.85);
      #endif
      c+=waveEdge(time,distance(wp,source))*.23;
      float opacity=1.;
      #ifdef RAIN_COURT
      float facing=abs(normalize(cameraPosition-wp).y);
      float bank=smoothstep(0.,1.45,basin.x-wp.x);
      // At the entry the liner, underwater rungs and their wall spacers are
      // visible. Grazing angles retain more of the reflected sky.
      opacity=mix(mix(.39,.72,bank)+.16*(1.-facing),.92,ice);
      #endif
      gl_FragColor=vec4(c,opacity);
      #include <colorspace_fragment>
    }`});
  const cols=court?(stage.low?22:52):1;
  const mesh=new T.Mesh(new T.PlaneGeometry(w,d,cols,court?(stage.low?26:60):1),material);
  if(Number.isFinite(stage.spec.sectionBed)) mesh.add(waterSection(w,y-stage.spec.sectionBed,d,cols,uniforms,y));
  if(stage.spec.waterEcho) mesh.userData.echo={start:new T.Vector3(...stage.spec.waterEcho),
    position:new T.Vector3(),scale:new T.Vector3(),matrix:new T.Matrix4()};
  mesh.rotation.x=-Math.PI/2; mesh.position.set(x,y,z); return mesh;
}

export function apparition(stage, at, rotation=[-Math.PI/2,0,0]) {
  const points=[-.51,0,0, 0,-.47,0, .51,0,0, -.51,0,0,.51,0,0,.28,.13,0, -.51,0,0,.28,.13,0,-.29,.13,0];
  const g=new T.BufferGeometry();
  g.setAttribute("position",new T.Float32BufferAttribute(points,3));
  const mesh=new T.Mesh(g,new T.MeshBasicMaterial({color:"#edf4ef",side:T.DoubleSide,
    transparent:true,depthWrite:false,opacity:0,polygonOffset:true,polygonOffsetFactor:-1}));
  mesh.position.fromArray(at); mesh.rotation.set(...rotation); mesh.renderOrder=2;
  stage.scene.add(mesh); return mesh;
}

