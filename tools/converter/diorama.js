// The miniature has its own physical limits. The same meshes, water and paper
// are used in the close-up, the cutaway, and the world beyond a chosen face.
import * as T from "three";

const smooth = (value) => {
  const t = T.MathUtils.clamp(value, 0, 1);
  return t * t * (3 - 2 * t);
};
const axes = [
  [1, 0, 0],
  [-1, 0, 0],
  [0, 1, 0],
  [0, -1, 0],
  [0, 0, 1],
  [0, 0, -1],
];
// Authored framing in world metres (pivot x, y, z, half side).
// Each clearance was checked against the actual structure and the turning prism.
const framing = {
  lodge: [0.2338, 4.914, 1.7977, 6.3],
  tide: [0.1293, 4.056, 2.8264, 5.2],
  coast: [0.1293, 4.056, 2.8264, 5.2],
  duplex: [0.1293, 4.056, 2.8264, 5.2],
  villa: [1.3773, 3.796, 2.8264, 5.2],
  garden: [0.1293, 4.056, 2.8264, 5.2],
  studio: [0.1293, 3.224, 2.8264, 4.466],
  glass: [0.1293, 2.6, 2.8264, 2.3011],
  train: [0.1293, 2.666, 2.8264, 1.4293],
  roof: [0.1293, 4.056, 2.8264, 5.2],
};
export function makeDiorama(st) {
  const [x, y, z, half] = st.spec?.frame || framing[st.place];
  const center = new T.Vector3(x, y, z);
  const planes = axes.map((a) => new T.Plane(new T.Vector3(...a), 300));
  const seen = new Set();
  st.scene.traverse((o) => {
    if (o === st.sky || !o.material) return;
    for (const m of [].concat(o.material)) {
      if (seen.has(m)) continue;
      seen.add(m);
      m.clippingPlanes = planes;
      if (!m.isShaderMaterial) continue;
      m.clipping = true;
      m.vertexShader =
        "#include <clipping_planes_pars_vertex>\n" +
        m.vertexShader.replace(
          /void main\(\)\s*\{/,
          "void main(){\nvec4 mvPosition=modelViewMatrix*vec4(position,1.);\n#include <clipping_planes_vertex>\n",
        );
      m.fragmentShader =
        "#include <clipping_planes_pars_fragment>\n" +
        m.fragmentShader.replace(
          /void main\(\)\s*\{/,
          "void main(){\n#include <clipping_planes_fragment>\n",
        );
    }
  });
  const mount = new T.Group();
  st.scene.add(mount);
  // The exposed section follows local geology instead of closing the case with a flat box.
  const bottom = st.spec?.builtFoundation ? center.y - half : st.spec && !st.legacy ? -.66 : center.y - half,
    top = Math.max(bottom + 0.17, -0.16),
    h = top - bottom;
  const base = new T.Mesh(
    new T.BoxGeometry(half * 2, h, half * 2),
    new T.ShaderMaterial({
      uniforms: { depth: { value: h }, alpha: { value: 0 } },
      vertexShader:
        "varying vec3 p,n;void main(){p=position;n=normal;gl_Position=projectionMatrix*modelViewMatrix*vec4(p,1.);}",
      fragmentShader: `varying vec3 p,n;uniform float depth,alpha;
    float hash(vec2 x){return fract(sin(dot(x,vec2(41.31,19.73)))*18172.79);}
    float noise(vec2 x){vec2 a=floor(x),u=fract(x);u=u*u*(3.-2.*u);return mix(mix(hash(a),hash(a+vec2(1,0)),u.x),mix(hash(a+vec2(0,1)),hash(a+1.),u.x),u.y);}
    void main(){float v=p.y/depth+.5,x=p.x+p.z;float l=v+.035*sin(x*1.5)+.074*noise(vec2(x*.39,v*2.));
    vec3 col=mix(vec3(.031,.047,.056),vec3(.13,.17,.165),smoothstep(.24,.86,l));
    col+=.024*noise(vec2(x*7.,v*45.))+.038*pow(.5+.5*sin(l*64.+noise(vec2(x*.6,l*8.))*3.),5.);
    col=mix(col,vec3(.24,.24,.15),smoothstep(.965,1.,l)*.66);
    col*=.78+.22*max(0.,dot(n,normalize(vec3(-.5,1.,.45))));
    gl_FragColor=vec4(col,alpha);
    #include <colorspace_fragment>
    }`,
      transparent: true,
    }),
  );
  base.position.set(center.x, bottom + h / 2 - 0.012, center.z);
  base.visible = !st.spec?.builtFoundation;
  mount.add(base);
  const edges = new T.EdgesGeometry(
    new T.BoxGeometry(half * 2, half * 2, half * 2),
  );
  const cage = new T.LineSegments(
    edges,
    new T.LineBasicMaterial({
      color: 0xd7eee7,
      transparent: true,
      opacity: 0,
      depthWrite: false,
    }),
  );
  cage.position.copy(center);
  mount.add(cage);
  const pins = [];
  for (const a of [-1, 1])
    for (const b of [-1, 1])
      for (const c of [-1, 1]) {
        const corner = [a * half, b * half, c * half];
        for (let k = 0; k < 3; k++) {
          const end = [...corner];
          end[k] *= 0.91;
          pins.push(...corner, ...end);
        }
      }
  const g = new T.BufferGeometry();
  g.setAttribute("position", new T.Float32BufferAttribute(pins, 3));
  const corners = new T.LineSegments(
    g,
    new T.LineBasicMaterial({
      color: 0xffe0a9,
      transparent: true,
      opacity: 0,
      depthWrite: false,
    }),
  );
  corners.position.copy(center);
  mount.add(corners);
  // A soft contact shadow and its water-bounced edge anchor the floating cutaway.
  const veil = new T.Mesh(
    new T.PlaneGeometry(half * 4.7, half * 4.7),
    new T.ShaderMaterial({
      uniforms: { fade: { value: 0 } },
      transparent: true,
      depthWrite: false,
      vertexShader:
        "varying vec2 p;void main(){p=uv*2.-1.;gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.);}",
      fragmentShader: `varying vec2 p;uniform float fade;
    void main(){float d=length(p*vec2(1.,1.16));float shade=exp(-d*d*7.4);
    float w=exp(-85.*pow(d-.48,2.))*.15*(.5+.5*sin(p.x*42.+sin(p.y*37.)));
    gl_FragColor=vec4(mix(vec3(.008,.017,.028),vec3(.18,.33,.37),w*3.),fade*(shade*.65+w)*(1.-smoothstep(.74,1.,d)));
    #include <colorspace_fragment>
    }`,
    }),
  );
  veil.position.set(center.x, bottom - 0.58, center.z);
  veil.rotation.x = -Math.PI / 2;
  mount.add(veil);
  const lightPosition = [],
    lightUV = [];
  for (let k = 0; k < 6; k++) {
    const x = center.x - half * 0.71 + k * 0.72,
      z = center.z - half * 0.52 + (k % 3) * 1.44;
    const a = [x, center.y + half * 0.76, z],
      b = [x + half * 0.83, 0.24, z + half * 0.62],
      width = 0.16 + (k % 3) * 0.12;
    for (const [point, side, v] of [
      [a, -1, 0],
      [b, -1, 1],
      [a, 1, 0],
      [a, 1, 0],
      [b, -1, 1],
      [b, 1, 1],
    ]) {
      lightPosition.push(
        point[0] + side * width,
        point[1],
        point[2] - side * width * 0.76,
      );
      lightUV.push(side, v);
    }
  }
  const beams = new T.BufferGeometry();
  beams.setAttribute(
    "position",
    new T.Float32BufferAttribute(lightPosition, 3),
  );
  beams.setAttribute("uv", new T.Float32BufferAttribute(lightUV, 2));
  const rays = new T.Mesh(
    beams,
    new T.ShaderMaterial({
      uniforms: { gain: { value: 0 } },
      side: T.DoubleSide,
      transparent: true,
      depthWrite: false,
      blending: T.AdditiveBlending,
      vertexShader:
        "varying vec2 q;void main(){q=uv;gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.);}",
      fragmentShader: `varying vec2 q;uniform float gain;void main(){float plume=pow(max(0.,1.-q.x*q.x),2.)*sin(3.14159*q.y)*(.58+.42*q.y);gl_FragColor=vec4(.96,.71,.39,gain*plume);}`,
    }),
  );
  st.scene.add(rays);
  return {
    half,
    center,
    planes,
    mount,
    base,
    cage,
    corners,
    veil,
    rays,
    exterior: 0,
    eye: new T.Vector3(),
    pivot: new T.Vector3(),
  };
}
export function frameDiorama(st, clock, world, azimuth, elevation) {
  const box = st.diorama,
    { center, half } = box;
  const t = smooth((clock - 4.42) / 2.24) * (1 - world);
  box.exterior = t;
  const limit = half + 220 * Math.pow(1 - t, 5);
  box.planes.forEach((p) => (p.constant = limit - p.normal.dot(center)));
  box.mount.visible = t > 0.005;
  box.base.material.uniforms.alpha.value = t;
  box.veil.material.uniforms.fade.value = t;
  const sunbreak = ["sunbreak", "sunshower", "dawn", "dusk"].includes(
    st.weather,
  );
  box.rays.material.uniforms.gain.value = sunbreak
    ? (st.weather === "dawn" ? 0.13 : 0.093) * (0.34 + 0.66 * t)
    : 0;
  box.rays.visible = sunbreak && world < 0.99;
  st.scene.fog.density = st.airDensity * (1 - 0.82 * t);
  box.cage.material.opacity = 0.37 * t;
  box.corners.material.opacity = 0.88 * t;
  st.sky.material.uniforms.caseLight.value = t;
  if (st.scene.userData.treeCut)
    st.scene.userData.treeCut.value = Math.max(
      st.scene.userData.treeCut.value,
      t,
    );
  box.pivot.lerpVectors(st.target, center, t);
  st.prism.position.copy(box.pivot);
  if (t > 0) {
    const theta = (st.spec?.displayAzimuth ?? 0.48) - azimuth,
      pitch = Math.max(0.07, Math.min(1.22, (st.spec?.displayPitch ?? 0.47) + elevation));
    const aspect = st.camera.aspect,
      tang = Math.tan((st.camera.fov * Math.PI) / 360);
    const dist = half * (1.6 + 1.33 / Math.min(tang, tang * aspect));
    box.eye
      .set(
        Math.sin(theta) * Math.cos(pitch),
        Math.sin(pitch),
        Math.cos(theta) * Math.cos(pitch),
      )
      .multiplyScalar(dist)
      .add(center);
    st.camera.position.lerp(box.eye, t);
    st.camera.lookAt(box.eye.lerpVectors(st.focus, center, t));
    st.camera.updateMatrixWorld(true);
    // The display angle changes, but the selectable object keeps its product size.
    const v = box.eye
      .copy(box.pivot)
      .applyMatrix4(st.camera.matrixWorldInverse);
    const width = 2 * Math.abs(v.z) * tang * aspect;
    const extent = 2 * 0.99 * (Math.cos(0.05) + Math.sin(0.05));
    const desired = Math.min((width * 0.223) / extent, half * 0.52, st.maxScale);
    st.prism.scale.setScalar(T.MathUtils.lerp(st.scale, desired, t));
  } else st.prism.scale.setScalar(st.scale);
  st.prism.updateMatrixWorld(true);
}
