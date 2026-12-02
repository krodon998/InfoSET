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
// Tapered volumes viewed from any side. Dusk enters low across the
// hillside; daylight after rain spills from separated holes in the clouds.
function sunShafts(st,center,half) {
  const dusk=st.timeOfDay==="dusk",after=st.weather==="after_rain";
  // Mouth, footprint, two radii and intensity in units of the case half-side.
  const lights=dusk ? [
    [[.92,.65,-.64],[-.83,.16,.15],.045,.21,.76],
    [[.83,.61,-.72],[-.39,.06,.54],.018,.083,.92],
    [[.86,.52,-.51],[-.25,.12,.78],.027,.14,.48],
  ] : [
    [[-.80,1.46,-.57],[.23,.08,.67],.036,.21,1.0],
    [[-.66,1.52,-.68],[-.09,.24,.19],.021,.089,.78],
    [[-.53,1.31,-.67],[.73,.05,.25],.023,.141,.62],
  ];
  const xyz=[],normals=[],uv=[],index=[],sections=10;
  const world=([x,y,z])=>new T.Vector3(center.x+x*half,center.y-half+y*half,center.z+z*half);
  for(const [mouth,foot,r0,r1,gain] of lights) {
    const a=world(mouth),b=world(foot),axis=b.clone().sub(a).normalize();
    const side=new T.Vector3().crossVectors(axis,new T.Vector3(0,1,0)).normalize();
    const up=new T.Vector3().crossVectors(axis,side);
    const base=xyz.length/3,aspect=dusk?.48:.65;
    for(const t of [0,.46,1]) {
      const radius=half*T.MathUtils.lerp(r0,r1,t),mid=a.clone().lerp(b,t);
      for(let j=0;j<sections;j++) {
        const angle=2*Math.PI*j/sections,cos=Math.cos(angle),sin=Math.sin(angle);
        const pt=mid.clone().addScaledVector(side,radius*cos).addScaledVector(up,radius*aspect*sin);
        const n=side.clone().multiplyScalar(cos).addScaledVector(up,sin/aspect).normalize();
        xyz.push(...pt.toArray());normals.push(...n.toArray());uv.push(t,gain);
      }
    }
    for(let ring=0;ring<2;ring++) for(let j=0;j<sections;j++) {
      const n=base+ring*sections+j,m=base+ring*sections+(j+1)%sections;
      index.push(n,m,n+sections,m,m+sections,n+sections);
    }
  }
  const g=new T.BufferGeometry();
  g.setAttribute("position",new T.Float32BufferAttribute(xyz,3));
  g.setAttribute("normal",new T.Float32BufferAttribute(normals,3));
  g.setAttribute("uv",new T.Float32BufferAttribute(uv,2));g.setIndex(index);
  const material=new T.ShaderMaterial({
    side:T.BackSide,transparent:true,depthWrite:false,
    uniforms:{gain:{value:0},skyTime:st.sky.material.uniforms.skyTime,
      tint:{value:new T.Color(dusk?"#ffcf98":after?"#fff4cd":"#fff6e4")}},
    vertexShader:`varying vec2 q;varying vec3 normalW,wp;
      void main(){q=uv;normalW=mat3(modelMatrix)*normal;wp=(modelMatrix*vec4(position,1.)).xyz;
      gl_Position=projectionMatrix*viewMatrix*vec4(wp,1.);}`,
    fragmentShader:`varying vec2 q;varying vec3 normalW,wp;uniform float gain,skyTime;uniform vec3 tint;
      void main(){
        float chord=abs(dot(normalize(normalW),normalize(cameraPosition-wp)));
        float haze=.68+.19*sin(dot(wp,vec3(.39,.24,-.16))+.15*skyTime)
                       +.13*cos(dot(wp,vec3(-.22,.63,.33))-.09*skyTime);
        float fall=smoothstep(.015,.27,q.x)*(1.-smoothstep(.57,1.,q.x));
        gl_FragColor=vec4(tint,gain*q.y*chord*chord*fall*haze);
        #include <colorspace_fragment>
      }`,
  });
  const shafts=new T.Mesh(g,material);
  shafts.name="sun-through-clouds";return shafts;
}

export function makeDiorama(st) {
  const [x, y, z, half] = st.spec?.frame || framing[st.place];
  const center = new T.Vector3(x, y, z);
  // The authored pullback changes the camera's heading and pitch. Keep
  // the opening horizon in the same part of the frame during that move;
  // a later finger orbit still turns naturally through the environment.
  const az=st.spec?.displayAzimuth??.48,el=st.spec?.displayPitch??.47;
  const back=new T.Vector3(Math.sin(az)*Math.cos(el),Math.sin(el),Math.cos(az)*Math.cos(el));
  const up=new T.Vector3(0,1,0),matrix=new T.Matrix4();
  const opening=new T.Quaternion().setFromRotationMatrix(matrix.lookAt(st.reference.position,st.focus,up));
  const display=new T.Quaternion().setFromRotationMatrix(matrix.lookAt(back,new T.Vector3(),up));
  const skyTurn=opening.multiply(display.invert());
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
      color: st.timeOfDay==="night" ? 0xd7eee7 : 0x5e7882,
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
  const rays=sunShafts(st,center,half);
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
    skyTurn, skyRotation:new T.Quaternion(), skyMatrix:matrix,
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
  box.skyRotation.identity().slerp(box.skyTurn,t);
  st.sky.material.uniforms.skyOrientation.value.setFromMatrix4(box.skyMatrix.makeRotationFromQuaternion(box.skyRotation));
  const limit = half + 220 * Math.pow(1 - t, 5);
  box.planes.forEach((p) => (p.constant = limit - p.normal.dot(center)));
  box.mount.visible = t > 0.005;
  box.base.material.uniforms.alpha.value = t;
  box.veil.material.uniforms.fade.value = t;
  const after=st.weather==="after_rain", sunlit=after || st.weather==="clear";
  box.rays.material.uniforms.gain.value = sunlit ? (after ? .235 : st.timeOfDay==="dusk" ? .195 : .095)*(.34+.66*t) : 0;
  box.rays.visible = sunlit && world<.99;
  st.scene.fog.density = st.airDensity * (1 - 0.82 * t);
  box.cage.material.opacity = 0.37 * t;
  box.corners.material.opacity = 0.88 * t;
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
