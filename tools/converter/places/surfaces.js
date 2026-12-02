import * as T from "three";
import {waveGLSL} from "../atmosphere.js";

// The basin/station/shore selects an actual water footprint and elevation.
// Disturbance follows the wave's local clock even when the camera moves.
export function surface(stage, [x,y,z,w,d]) {
  const uniforms={
    mirror:{value:stage.reflection.texture}, mirrorP:{value:new T.Matrix4()},
    time:{value:0}, rainWet:{value:stage.kit.climate.rain}, source:{value:stage.target},
    cheap:{value:stage.low?1:0}, tint:{value:new T.Color(stage.kit.climate.snow?"#688794":"#477e80")},
  };
  const material = new T.ShaderMaterial({uniforms,side:T.DoubleSide,
    vertexShader:`varying vec3 wp;varying vec4 mv;uniform mat4 mirrorP;
    void main(){vec4 w=modelMatrix*vec4(position,1.);wp=w.xyz;mv=mirrorP*w;gl_Position=projectionMatrix*viewMatrix*w;}`,
    fragmentShader:`varying vec3 wp;varying vec4 mv;uniform float time,rainWet,cheap;uniform vec3 source,tint;uniform sampler2D mirror;
    ${waveGLSL}
    void main(){float t=stopClock(time,distance(wp,source));vec2 q=wp.xz;
      float a=sin(q.x*4.+q.y*6.+t*2.6+sin(q.y*2.2)),b=sin(q.y*10.-t*2.+q.x);
      vec2 cell=floor(q*2.8);float seed=fract(sin(dot(cell,vec2(17.3,52.1)))*1452.);
      float phase=fract(t*(.9+seed)+seed),ring=(1.-smoothstep(.025,.065,abs(length(fract(q*2.8)-.5)-phase*.59)))*(1.-phase)*rainWet;
      vec3 c=tint*(.73+.10*a+.07*b)+vec3(.15,.19,.20)*ring;
      if(cheap<.5){vec2 uv=mv.xy/mv.w*.5+.5+vec2(a,b)*.004;
        vec3 reflection=texture2D(mirror,clamp(uv,.003,.997)).rgb;
        float fres=1.-abs(normalize(cameraPosition-wp).y);
        c=mix(c,reflection,.31+.36*fres);}
      c+=vec3(.18,.25,.25)*pow(max(0.,.52*a+.48*b),8.);
      c+=waveEdge(time,distance(wp,source))*.23;
      gl_FragColor=vec4(c,1.);
      #include <colorspace_fragment>
    }`});
  const mesh=new T.Mesh(new T.PlaneGeometry(w,d),material);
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

