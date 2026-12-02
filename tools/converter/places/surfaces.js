import * as T from "three";
import {waveGLSL} from "../atmosphere.js";

// The basin/station/shore selects an actual water footprint and elevation.
// Disturbance follows the wave's local clock even when the camera moves.
export function surface(stage, [x,y,z,w,d]) {
  const court = Boolean(stage.spec.builtFoundation);
  const uniforms={
    mirror:{value:stage.reflection.texture}, mirrorP:{value:new T.Matrix4()},
    basin:{value:new T.Vector2(x+w/2,z-d/2)}, westBank:{value:x-w/2},
    wind:{value:stage.kit.climate.wind}, snow:{value:stage.kit.climate.snow},
    time:{value:0}, rainWet:{value:stage.kit.climate.rain}, source:{value:stage.target},
    lampLevel:{value:stage.kit.climate.lamps}, cheap:{value:stage.low?1:0}, tint:{value:new T.Color(stage.kit.climate.snow?"#688794":"#477e80")},
  };
  const material = new T.ShaderMaterial({uniforms,side:T.DoubleSide,transparent:court,depthWrite:!court,defines:court?{RAIN_COURT:1}:{},
    vertexShader:`varying vec3 wp;varying vec4 mv;uniform mat4 mirrorP;
    uniform float time,rainWet,wind,snow;uniform vec3 source;
    ${waveGLSL}
    void main(){vec4 w=modelMatrix*vec4(position,1.);
    #ifdef RAIN_COURT
    float t=stopClock(time,distance(w.xyz,source));
    float swell=sin(w.x*.99+w.z*2.05-t*2.3)+.45*sin(w.z*4.6-w.x*.63-t*3.1);
    w.y+=mix(.003+.015*wind+.034*rainWet,.0025,snow)*swell;
    #endif
    wp=w.xyz;mv=mirrorP*w;gl_Position=projectionMatrix*viewMatrix*w;}`,
    fragmentShader:`varying vec3 wp;varying vec4 mv;uniform vec2 basin;uniform float time,rainWet,cheap,lampLevel,westBank,wind,snow;uniform vec3 source,tint;uniform sampler2D mirror;
    ${waveGLSL}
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
  const mesh=new T.Mesh(new T.PlaneGeometry(w,d,court?(stage.low?22:52):1,court?(stage.low?26:60):1),material);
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

