// All phases use the same distance from the physical converter, in scene metres.
import * as T from "three";
import { rainFloor, slantedRainFloor } from "./orbit-camera.js";

export const lockTime = 4.35,
  settledTime = 6.85;
const begin = lockTime,
  speed = 8.0;
export function localClock(time, radius) {
  if (time < 0) return localClock(settledTime, radius) - time;
  const stop = begin + Math.min(19, radius) / speed - 0.26;
  const u = Math.min(1, Math.max(0, (time - stop) / 0.26));
  return Math.min(time, stop) + 0.26 * (u - u * u * 0.5);
}
export const waveGLSL = `
float stopClock(float t,float d){float stop=${lockTime}+min(19.,d)/8.-.26;float u=clamp((t-stop)/.26,0.,1.);if(t<0.)return stop+.13-t;return min(t,stop)+.26*(u-u*u*.5);}
float waveEdge(float t,float d){float front=(t-${lockTime})*8.;return smoothstep(.0,.4,front)*(1.-smoothstep(.06,.59,abs(d-front)))*(1.-smoothstep(${settledTime - 0.45},${settledTime},t));}
`;
const rand = (i, k) => {
  const v = Math.sin(i * 12.43 + k * 37.61) * 43758.5453;
  return v - Math.floor(v);
};
const clamp = (v, a, b) => Math.max(a, Math.min(b, v));

export function makeAtmosphere(stage) {
  const count = stage.low ? 144 : 720,
    meta = [],
    drops = new Float32Array(count * 6),
    flecks = new Float32Array(count * 3);
  const courtRain=stage.spec?.builtFoundation && ["downpour","thunder","sunshower"].includes(stage.weather);
  for (let i = 0; i < count; i++) {
    const spread = stage.spec?.builtFoundation ? 1.38 : 1;
    let x = stage.target.x + (rand(i, 1) - 0.5) * 17 * spread,
      z = stage.target.z + (rand(i, 2) - 0.48) * 19 * spread;
    const seed=rand(i,3);
    const tilt=courtRain ? (stage.weather==="sunshower" ? .085 : .19+.19*seed) : 0;
    const floor=courtRain ? slantedRainFloor(stage.collision,x,z,stage.target.y+stage.spec.frame[3],tilt)
      : rainFloor(stage.collision,x,z);
    meta.push({
      x,
      z,
      floor,
      seed, tilt,
      rate: 0.74 + rand(i, 4) * 0.48,
      radius: Math.hypot(
        x - stage.target.x,
        z - stage.target.z,
        floor + 2 - stage.target.y,
      ),
    });
  }
  function geo(buf) {
    const g = new T.BufferGeometry();
    g.setAttribute(
      "position",
      new T.BufferAttribute(buf, 3).setUsage(T.DynamicDrawUsage),
    );
    return g;
  }
  const rain = new T.LineSegments(
    geo(drops),
    new T.LineBasicMaterial({
      color: 0xbfd9ee,
      opacity: 0.53,
      transparent: true,
      depthWrite: false,
    }),
  );
  const specks = new T.Points(
    geo(flecks),
    new T.ShaderMaterial({
      uniforms: {
        ink: { value: new T.Color("#f5e5b7") },
        kind: { value: 0 },
        scale: { value: 1 },
      },
      depthWrite: false,
      transparent: true,
      vertexShader: `uniform float kind,scale;varying float k;void main(){k=fract(position.x*.71+position.z*.38);
    vec4 v=modelViewMatrix*vec4(position,1.);gl_PointSize=clamp((kind<.5?13.:kind<1.5?25.:36.)/max(.3,-v.z),1.35,kind<.5?3.8:7.)*scale;gl_Position=projectionMatrix*v;}`,
      fragmentShader: `uniform vec3 ink;uniform float kind;varying float k;void main(){vec2 p=gl_PointCoord-.5;
    float r=length(p);if(kind>1.5)r=length(vec2(p.x+p.y*.55,p.y*2.1));if(r>.48)discard;
    float a=(1.-smoothstep(.13,.48,r))*(kind<.5?.53:.85);
    gl_FragColor=vec4(ink*(.81+k*.22),a);
    #include <colorspace_fragment>
    }`,
    }),
  );
  rain.frustumCulled = false;
  specks.frustumCulled = false;
  stage.scene.add(rain, specks);
  const eaves = [];
  if (stage.place === "lodge") {
    for (let k = 0; k < 15; k++) {
      const xx = -4.9 + k * 0.68,
        yy = -1.43;
      const x = xx * Math.cos(-0.54) - yy * Math.sin(-0.54),
        z = -4.4 - xx * Math.sin(-0.54) - yy * Math.cos(-0.54);
      const floor = rainFloor(stage.collision, x, z);
      if (floor < 3.6)
        eaves.push({
          x,
          z,
          floor,
          seed: rand(k, 8),
          rate: 0.86 + 0.2 * rand(k, 9),
          radius: Math.hypot(
            x - stage.target.x,
            z - stage.target.z,
            2 - stage.target.y,
          ),
        });
    }
  }
  const wet =
    Boolean(stage.spec?.water) || stage.place === "lodge" ||
    stage.place === "glass" ||
    stage.place === "garden" ||
    stage.place === "coast" ||
    stage.place === "tide";
  const mist = wet && !stage.low ? makeMist(stage) : null;
  const boundary = new T.Mesh(
    new T.SphereGeometry(1, 64, 32),
    new T.ShaderMaterial({
      transparent: true,
      depthWrite: false,
      side: T.FrontSide,
      uniforms: { intensity: { value: 0 } },
      vertexShader: `varying vec3 n,eye;void main(){vec4 w=modelMatrix*vec4(position,1.);n=normalize(mat3(modelMatrix)*normal);eye=cameraPosition-w.xyz;gl_Position=projectionMatrix*viewMatrix*w;}`,
      fragmentShader: `varying vec3 n,eye;uniform float intensity;
      void main(){float f=abs(dot(normalize(n),normalize(eye)));
      float rim=exp(-38.*f*f),echo=exp(-1250.*(f-.24)*(f-.24));
      float opacity=intensity*(rim*.26+echo*.07);
      if(opacity<.005)discard;
      gl_FragColor=vec4(mix(vec3(.50,.76,.82),vec3(.97,.97,.84),rim),opacity);
      #include <colorspace_fragment>
      }`,
    }),
  );
  boundary.position.copy(stage.target);
  boundary.visible = false;
  boundary.renderOrder = 2;
  stage.scene.add(boundary);
  return { rain, specks, meta, drops, flecks, mist, eaves, boundary };
}
function makeMist(st) {
  const geometry = new T.PlaneGeometry(13, 1.35),
    uniforms = {
      time: { value: 0 },
      source: { value: st.target },
      alpha: { value: 0.18 },
      tint: { value: new T.Color("#e3d8b9") },
    };
  const material = new T.ShaderMaterial({
    uniforms,
    side: T.DoubleSide,
    transparent: true,
    depthWrite: false,
    vertexShader: `varying vec2 vuv;varying vec3 wp;void main(){vuv=uv;wp=(modelMatrix*vec4(position,1.)).xyz;gl_Position=projectionMatrix*viewMatrix*vec4(wp,1.);}`,
    fragmentShader: `varying vec2 vuv;varying vec3 wp;uniform vec3 source,tint;uniform float time,alpha;
    ${waveGLSL}
    float h(vec2 p){vec3 q=fract(p.xyx*.1031);q+=dot(q,q.yzx+33.33);return fract((q.x+q.y)*q.z);}
    float n(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(h(i),h(i+vec2(1,0)),f.x),mix(h(i+vec2(0,1)),h(i+1.),f.x),f.y);}
    void main(){float d=distance(wp,source),t=stopClock(time,d);vec2 p=wp.xy*vec2(.63,2.8)+wp.z*.24;
    float vapor=n(p+vec2(t*.18,0.))*.66+n(p*2.3+vec2(t*.27,0.))*.34;
    float rim=smoothstep(0.,.2,vuv.x)*smoothstep(0.,.2,1.-vuv.x)*sin(vuv.y*3.14159);
    gl_FragColor=vec4(tint,rim*rim*smoothstep(.25,.76,vapor)*alpha);
    #include <colorspace_fragment>
    }`,
  });
  const layers = [];
  for (let i = 0; i < 3; i++) {
    const m = new T.Mesh(geometry, material);
    m.position.set(i * 0.38, 0.69 + i * 0.13, -3 - i * 3.7);
    m.rotation.y = (i - 1) * 0.25;
    m.renderOrder = 1;
    st.scene.add(m);
    layers.push(m);
  }
  return { uniforms, layers };
}
export function animateAir(st, time) {
  const waveRadius = (time - begin) * speed,
    boundary = st.weatherFx.boundary;
  boundary.visible = waveRadius > 0.05 && waveRadius < 16;
  if (boundary.visible) {
    boundary.scale.setScalar(waveRadius);
    boundary.material.uniforms.intensity.value =
      clamp(waveRadius / 0.55, 0, 1) * clamp((16 - waveRadius) / 5, 0, 1);
  }
  const { rain, specks, meta, drops, flecks, mist } = st.weatherFx,
    w = st.weather;
  const snow = w === "snowdawn" || w === "snownight",
    wind = w === "gale",
    storm = w === "thunder" || w === "downpour",
    shower = w === "sunshower";
  const after = w === "sunbreak",
    rainy = storm || shower;
  rain.visible = rainy || after;
  specks.visible = snow || wind || after || w === "dawn" || w === "dusk";
  const count = meta.length,
    nRain =
      after && st.weatherFx.eaves.length
        ? st.weatherFx.eaves.length
        : after
          ? 15
          : shower
            ? Math.min(110,count)
            : count,
    nSpecks = Math.min(count,snow ? 170 : wind ? 64 : 44);
  if (rain.visible) {
    rain.geometry.setDrawRange(0, nRain * 2);
    rain.material.opacity = after ? 0.56 : storm ? 0.58 : 0.43;
  }
  if (specks.visible) {
    specks.geometry.setDrawRange(0, nSpecks);
    const us = specks.material.uniforms;
    us.kind.value = snow ? 1 : wind ? 2 : 0;
    us.scale.value = Math.min(st.dpr || 1, 1.45);
    us.ink.value.set(snow ? "#eff5ff" : wind ? "#bdac7d" : "#fff1c7");
  }
  for (
    let i = 0;
    i < Math.max(rain.visible ? nRain : 0, specks.visible ? nSpecks : 0);
    i++
  ) {
    const { x, z, floor, seed, rate, radius } = meta[i],
      t = localClock(time, radius);
    if (rain.visible && i < nRain) {
      const source =
        after && st.weatherFx.eaves.length ? st.weatherFx.eaves[i] : meta[i];
      const { x, z, floor, seed, rate, radius } = source,
        t = localClock(time, radius);
      const height =
          after && st.weatherFx.eaves.length
            ? 3.75 - floor
            : after
              ? 2.25
              : st.spec?.builtFoundation ? Math.max(1,st.target.y + st.spec.frame[3] - floor) : 6.9,
        fall = after ? 1.65 : storm ? 5.2 : 3.6;
      const v = (seed + 10 - (((t * fall * rate) / height) % 1)) % 1,
        y = floor + 0.09 + v * height;
      const gust = st.spec?.builtFoundation ? 1.13+.29*Math.sin(1.88*t-.4)+.17*Math.sin(3.71*t+.6) : 1;
      const slant = after ? 0 : storm ? (.08+.14*seed)*gust : 0.027,
        len = after ? 0.052 : storm ? (.15+.38*seed)*(source.tilt ? gust : 1) : 0.17;
      const endY=Math.max(floor+.045,y-len);
      const x0=source.tilt ? x-y*source.tilt : x+(1-v)*slant*4;
      const x1=source.tilt ? x-endY*source.tilt : x0+slant;
      drops.set(
        [
          x0,
          y,
          z,
          x1,
          endY,
          z,
        ],
        i * 6,
      );
    }
    if (specks.visible && i < nSpecks) {
      const v =
        (seed + 10 - ((t * (snow ? 0.13 : wind ? 0.06 : 0.018) * rate) % 1)) %
        1;
      const drift = wind ? 0.85 : snow ? 0.28 : 0.1;
      flecks.set(
        [
          x +
            Math.sin(t * (wind ? 1.8 : 0.75) + i) * drift +
            (wind ? Math.sin(t * 0.6 + i) * 1.15 : 0),
          floor + 0.16 + v * (snow && st.spec?.builtFoundation ? st.target.y + st.spec.frame[3] - floor : snow ? 4.5 : wind ? 2.4 : 2.1),
          z + Math.cos(t * 0.61 + i) * drift,
        ],
        i * 3,
      );
    }
  }
  if (rain.visible) rain.geometry.attributes.position.needsUpdate = true;
  if (specks.visible) specks.geometry.attributes.position.needsUpdate = true;
  if (mist) {
    mist.uniforms.time.value = time;
    mist.uniforms.alpha.value = storm
      ? 0.42
      : after
        ? 0.25
        : snow
          ? 0.18
          : 0.12;
    mist.uniforms.tint.value.set(
      w === "snownight" || w === "thunder"
        ? "#7285a4"
        : w === "dusk"
          ? "#e4bea3"
          : "#ded8be",
    );
  }
  if (w === "thunder") {
    const swell = clamp(1 - Math.abs(time - 1.3) / 0.54, 0, 1);
    st.sun.intensity = 0.32 + 0.57 * swell * swell;
  }
}
