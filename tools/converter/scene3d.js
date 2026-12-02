import { makeDiorama, frameDiorama } from "./diorama.js";
// Runtime scene: Z-up Blender meshes are exported as batched, Y-up glTF.
// The original camera's lighting plate is depth-projected onto visible surfaces.
// All other views use the same meshes, their reverse faces, materials and lights.
import * as T from "three";
import { sceneRegistry } from "./places/index.js";
import { Workshop } from "./places/workshop.js";
import { surface, apparition, poolReflectionPose } from "./places/surfaces.js";
import { lowQuality, environments, environmentFor } from "./weather.js";
import { cameraObstacles, orbitPosition } from "./orbit-camera.js";
import { creekDetails } from "./creek-detail.js";
import {
  makeAtmosphere,
  animateAir,
  waveGLSL,
  lockTime,
  settledTime,
  localClock,
} from "./atmosphere.js";
import { GLTFLoader } from "three/examples/jsm/loaders/GLTFLoader.js";
import { gunzipSync } from "three/examples/jsm/libs/fflate.module.js";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";

const V3 = (x, y, z) => new T.Vector3(x, y, z);
const sat = (x) => Math.max(0, Math.min(1, x));
const smooth = (x) => {
  x = sat(x);
  return x * x * (3 - 2 * x);
};
const baseCamera = V3(0, 2.55, 8),
  forward = V3(0.025, -0.098, -1).normalize();
const fov = (2 * Math.atan(16 / 24) * 180) / Math.PI;
const vertices = [
  [-0.99, 0.52, 0.99],
  [0.99, 0.52, 0.99],
  [0.99, 0.52, -0.99],
  [-0.99, 0.52, -0.99],
  [0, -1.04, 0],
];
const faceIds = [
  [0, 1, 4],
  [1, 2, 4],
  [2, 3, 4],
  [3, 0, 4],
  [3, 2, 1, 0],
];
const loader = new GLTFLoader();
let renderer = null,
  active = null,
  serial = 0;
function makeRenderer() {
  if (renderer) return renderer;
  renderer = new T.WebGLRenderer({
    antialias: true,
    alpha: false,
    powerPreference: "high-performance",
  });
  renderer.localClippingEnabled = true;
  renderer.outputColorSpace = T.SRGBColorSpace;
  renderer.toneMapping = T.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.02;
  renderer.shadowMap.enabled = true;
  renderer.shadowMap.type = T.PCFSoftShadowMap;
  renderer.shadowMap.autoUpdate = false;
  return renderer;
}
function releaseGraph(root) {
  const gs = new Set(),
    ms = new Set(),
    ts = new Set();
  root.traverse((o) => {
    if (o.isInstancedMesh) o.dispose();
    if (o.geometry) gs.add(o.geometry);
    for (const m of [].concat(o.material || [])) {
      ms.add(m);
      if (m.map) ts.add(m.map);
    }
  });
  gs.forEach((g) => g.dispose());
  ms.forEach((m) => m.dispose());
  ts.forEach((t) => t.dispose());
}
function disposeScene(stage) {
  if (!stage) return;
  releaseGraph(stage.scene);
  stage.depth.dispose();
  stage.reflection.dispose();
  stage.photo.dispose();
  stage.sun.shadow.map?.dispose();
  stage.collision.length=0;
  stage.kit.motions.length=0;
  stage.model.clear();
  stage.scene.clear();
  renderer?.renderLists.dispose();
}
function makeSky(climate) {
  const night=climate.timeOfDay==="night", dusk=climate.timeOfDay==="dusk";
  const snow=climate.snow>0, rain=climate.rain>0, after=climate.weather==="after_rain";
  const sky=new T.Mesh(
    new T.SphereGeometry(125, 32, 16),
    new T.ShaderMaterial({
      side: T.BackSide,
      depthWrite: false,
      fog: false,
      defines: dusk ? { DUSK_GRADIENT: 1 } : {},
      uniforms: {
        high: {
          value: new T.Color(
            night ? "#142743" : dusk ? "#586686" : snow ? "#adc6da" : after ? "#6394b7" : "#6da2c5",
          ),
        },
        low: {
          value: new T.Color(
            night ? (snow ? "#65748d" : "#46576e") : dusk ? (snow ? "#e0ada4" : "#ffbf94") : snow ? "#e4e9e9" : after ? "#f7dfb4" : "#dfedf2",
          ),
        },
        sun: { value: V3(dusk ? 13 : -8, dusk ? 3.2 : after ? 8 : 15, -9).normalize() },
        skyOrientation: {value:new T.Matrix3()},
        miniatureHaze: { value: 0 },
        miniatureTint: { value: new T.Color(after ? "#f1e8da" : snow ? "#f1dbd8" : "#f3e3da") },
        miniatureTop: { value: new T.Color(snow ? "#d9b9b1" : "#e9beaa") },
        frameHeight: { value: 1 },
        storm: { value: rain ? 1 : 0 },
        lightning: { value: 0 },
        skyTime: { value: 0 },
        sunDisc: { value: night || rain ? .025 : snow ? (dusk ? .46 : .18) : after ? .79 : 1 },
        sunColor: { value: new T.Color(night ? "#a8c6f3" : dusk ? "#ffa777" : snow ? "#dcecff" : "#ffe4b2") },
      },
      vertexShader:
        `varying vec3 direction;void main(){
          direction=position;
          vec4 clip=projectionMatrix*vec4(mat3(viewMatrix)*position,1.);
          gl_Position=clip.xyww;
        }`,
      fragmentShader: `varying vec3 direction;uniform vec3 high,low,sun,sunColor,miniatureTint;uniform mat3 skyOrientation;uniform float sunDisc,storm,skyTime,lightning,miniatureHaze;
  #ifdef DUSK_GRADIENT
  uniform vec3 miniatureTop;
  uniform float frameHeight;
  #endif
  float hash(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5453);}
  float noise(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(hash(i),hash(i+vec2(1,0)),f.x),mix(hash(i+vec2(0,1)),hash(i+1.),f.x),f.y);}
  void main(){vec3 sight=normalize(direction),d=skyOrientation*sight;float h=max(.02,d.y);vec2 p=d.xz/(.18+h)*2.;
   float clouds=noise(p)*.56+noise(p*2.2)*.25+noise(p*5.)*.12+noise(p*11.)*.07;
   vec3 c=mix(low,high,smoothstep(-.05,.76,d.y));c=mix(c,low*1.13,.38*smoothstep(.45,.75,clouds));
   if(storm>0.) {
     vec2 drift=vec2(skyTime*.019,skyTime*.007);
     vec2 layer=d.xz/(.28+max(-.08,d.y))*1.6+drift;
     float warp=noise(layer*.73);
     float mantle=.55*noise(layer+warp)+.29*noise(2.13*layer+warp)+.16*noise(4.67*layer);
     mantle=mix(.46,mantle,smoothstep(-.24,.04,d.y));
     vec3 cloud=mix(vec3(.025,.051,.105),vec3(.19,.34,.49),smoothstep(.24,.76,mantle));
     c=mix(c,cloud,storm*(.60+.40*smoothstep(-.23,.18,d.y)));
   }
   c+=lightning*vec3(.30,.37,.54)*smoothstep(.28,.90,dot(d,normalize(vec3(-.65,.23,-1.))));
   float s=dot(sight,sun);c+=sunDisc*sunColor*(.28*pow(max(0.,s),55.)+2.2*smoothstep(.99971,.99994,s));
   #ifdef DUSK_GRADIENT
   // A screen-space ramp stays level across the frame as the camera orbits.
   vec3 backdrop=mix(miniatureTint,miniatureTop,gl_FragCoord.y/frameHeight);
   #else
   float altitude=smoothstep(-.72,.62,d.y);
   vec3 backdrop=miniatureTint+.10*(mix(c,high,.18*altitude)-low);
   #endif
   c=mix(c,backdrop,miniatureHaze);
   gl_FragColor=vec4(c,1.);
   #include <colorspace_fragment>
   #ifdef DUSK_GRADIENT
   // A stationary half-code dither keeps the 8-bit pastel ramp smooth.
   gl_FragColor.rgb+=(hash(gl_FragCoord.xy)-.5)*(miniatureHaze/255.);
   #endif
  }`,
    }),
  );
  // A sky at optical infinity keeps the same horizon palette throughout
  // the pullback, even when a narrow portrait frustum puts the eye far away.
  sky.frustumCulled=false;sky.renderOrder=-1000;
  return sky;
}
function trees(scene, instances, target) {
  if (!instances.length) return;
  const coords = [],
    colors = [],
    palette = [
      new T.Color("#284637"),
      new T.Color("#516e50"),
      new T.Color("#3e5948"),
      new T.Color("#64795a"),
    ];
  function tri(a, b, c, k) {
    coords.push(...a, ...b, ...c);
    for (let i = 0; i < 3; i++)
      colors.push(palette[k].r, palette[k].g, palette[k].b);
  }
  for (let tier = 0; tier < 10; tier++) {
    const y = 0.11 + tier * 0.085,
      branches = tier < 7 ? 12 : 8,
      rr = 0.25 * (1 - y) ** 0.68;
    for (let k = 0; k < branches; k++) {
      const a = (k * Math.PI * 2) / branches + tier * 1.24;
      const dx = Math.cos(a),
        dz = Math.sin(a),
        r = rr * (0.8 + 0.2 * Math.sin(k * 5 + tier * 2)),
        w = r * 0.39;
      const mid = [dx * r * 0.64, y + 0.022, dz * r * 0.64],
        tip = [dx * r, y - r * 0.18, dz * r];
      for (const side of [-1, 1]) {
        const edge = [
          dx * r * 0.68 - side * dz * w,
          y - 0.033,
          dz * r * 0.68 + side * dx * w,
        ];
        tri([0, y + 0.11, 0], mid, edge, (tier + k) % 4);
        tri(mid, tip, edge, (tier + k + (side > 0 ? 1 : 0)) % 4);
      }
    }
  }
  const g = new T.BufferGeometry();
  g.setAttribute("position", new T.Float32BufferAttribute(coords, 3));
  g.setAttribute("color", new T.Float32BufferAttribute(colors, 3));
  g.computeVertexNormals();
  const o = new T.InstancedMesh(
    g,
    new T.MeshLambertMaterial({ vertexColors: true, side: T.DoubleSide }),
    instances.length,
  );
  const wood = new T.InstancedMesh(
    new T.CylinderGeometry(0.014, 0.032, 0.8, 5),
    new T.MeshLambertMaterial({ color: "#635341" }),
    instances.length,
  );
  const m = new T.Object3D();
  instances.forEach(([x, y, z, sx, sy, sz, rot], i) => {
    m.position.set(x, z, -y);
    m.rotation.set(0, rot, 0);
    m.scale.set(sx, sz, sy);
    m.updateMatrix();
    o.setMatrixAt(i, m.matrix);
    m.position.y += sz * 0.4;
    m.updateMatrix();
    wood.setMatrixAt(i, m.matrix);
  });
  const center = { value: target },
    cut = { value: 0 };
  for (const mesh of [o, wood]) {
    mesh.material.onBeforeCompile = (sh) => {
      sh.uniforms.sceneCenter = center;
      sh.uniforms.openView = cut;
      sh.vertexShader =
        "varying vec3 treeBase;\n" +
        sh.vertexShader.replace(
          "#include <project_vertex>",
          "#include <project_vertex>\ntreeBase=(modelMatrix*instanceMatrix*vec4(0.,0.,0.,1.)).xyz;",
        );
      sh.fragmentShader =
        "varying vec3 treeBase;uniform vec3 sceneCenter;uniform float openView;\n" +
        sh.fragmentShader.replace(
          "#include <clipping_planes_fragment>",
          `#include <clipping_planes_fragment>
    vec2 direction=sceneCenter.xz-cameraPosition.xz;
    float along=dot(treeBase.xz-cameraPosition.xz,direction)/max(.1,dot(direction,direction));
    float distToRay=length(treeBase.xz-cameraPosition.xz-clamp(along,0.,1.)*direction);
    if(along>-.17 && along<.94 && distToRay<openView*(1.50+1.8*(1.-along)))discard;`,
        );
    };
  }
  scene.userData.treeCut = cut;
  o.castShadow = true;
  o.receiveShadow = true;
  wood.castShadow = true;
  scene.add(o, wood);
}
function alder(scene) {
  const timber = [],
    leaves = [],
    colors = [],
    palette = ["#506846", "#76855a", "#405b40", "#879360"].map(
      (x) => new T.Color(x),
    );
  let seed = 992;
  const rand = () => (seed = (1664525 * seed + 1013904223) >>> 0) / 4294967296;
  function limb(a, b, ra, rb) {
    const d = b.clone().sub(a),
      g = new T.CylinderGeometry(rb, ra, d.length(), 8);
    g.applyQuaternion(
      new T.Quaternion().setFromUnitVectors(V3(0, 1, 0), d.normalize()),
    );
    const mid = a.clone().lerp(b, 0.5);
    g.translate(mid.x, mid.y, mid.z);
    timber.push(g);
  }
  function spray(o, az, rise, len, rad, level) {
    const tangent = V3(Math.cos(az), rise, Math.sin(az)).normalize();
    const m = o.clone().addScaledVector(tangent, len * 0.54),
      end = m.clone().addScaledVector(tangent, len * 0.46);
    m.y += 0.046;
    end.y += len * 0.09;
    limb(o, m, rad, rad * 0.72);
    limb(m, end, rad * 0.72, rad * 0.38);
    if (level < 3) {
      spray(
        end,
        az - 0.38 - rand() * 0.23,
        rise * 0.46 + rand() * 0.13,
        len * (0.62 + rand() * 0.16),
        rad * 0.48,
        level + 1,
      );
      spray(
        m,
        az + 0.39 + rand() * 0.4,
        rise * 0.64 + 0.11,
        len * (0.58 + rand() * 0.2),
        rad * 0.46,
        level + 1,
      );
    } else {
      for (let i = 0; i < 13; i++) {
        const p = o.clone().lerp(end, i / 13),
          side = i % 2 ? 1 : -1;
        const dir = V3(
          Math.cos(az + side * 0.77),
          -0.34 - rand() * 0.39,
          Math.sin(az + side * 0.77),
        ).normalize();
        const tip = p.clone().addScaledVector(dir, 0.09 + rand() * 0.09);
        const mid = p.clone().lerp(tip, 0.51),
          w = dir
            .clone()
            .cross(V3(0, 1, 0))
            .normalize()
            .multiplyScalar(0.016 + rand() * 0.021);
        const a = mid.clone().add(w),
          b = mid.clone().sub(w),
          spine = mid.clone();
        spine.y += 0.012;
        for (const q of [
          p,
          a,
          spine,
          p,
          spine,
          b,
          a,
          tip,
          spine,
          spine,
          tip,
          b,
        ]) {
          leaves.push(q.x, q.y, q.z);
          const c = palette[(i + level) % 4];
          colors.push(c.r, c.g, c.b);
        }
      }
    }
  }
  for (const side of [-1, 1]) {
    const base = V3(side * 3.6, 0.12, 3.4 + side * 0.4),
      c = base.clone().add(V3(side * 0.12, 3.3, -0.23)),
      top = c.clone().add(V3(-side * 0.42, 2.93, 0.12));
    limb(base, c, 0.18, 0.097);
    limb(c, top, 0.097, 0.034);
    for (let j = 0; j < 15; j++) {
      const root = c.clone().lerp(top, j / 15),
        az = (side > 0 ? Math.PI : 0) + (rand() - 0.5) * 3.35;
      spray(
        root,
        az,
        0.15 + rand() * 0.65,
        1.15 + rand() * 1.25,
        0.045 - rand() * 0.014,
        0,
      );
    }
  }
  const g = new T.BufferGeometry();
  g.setAttribute("position", new T.Float32BufferAttribute(leaves, 3));
  g.setAttribute("color", new T.Float32BufferAttribute(colors, 3));
  g.computeVertexNormals();
  const crown = new T.Mesh(
    g,
    new T.MeshLambertMaterial({ vertexColors: true, side: T.DoubleSide }),
  );
  const trunk = new T.Mesh(
    mergeGeometries(timber),
    new T.MeshStandardMaterial({ color: "#695747", roughness: 0.77 }),
  );
  crown.castShadow = true;
  trunk.castShadow = true;
  scene.add(crown, trunk);
  timber.forEach((g) => g.dispose());
}

function surroundings(scene, place) {
  const geos = [],
    dark = new T.Color("#48392c"),
    wood = new T.MeshStandardMaterial({ color: dark, roughness: 0.58 });
  function timber(x, y, z, w, h, d) {
    const g = new T.BoxGeometry(w, h, d);
    g.translate(x, y, z);
    geos.push(g);
  }
  // The near shelter continues behind the initial camera, giving the opposite bank a finished view.
  if (["lodge", "coast", "tide", "garden", "glass"].includes(place)) {
    for (let i = 0; i < 33; i++)
      timber(-4.44 + i * 0.205, 0.76, 7.7, 0.2, 0.15, 3.85);
    for (const x of [-4.35, 2.26]) {
      timber(x, 2.25, 9.35, 0.13, 2.92, 0.14);
      timber(x, 2.25, 6.82, 0.13, 2.92, 0.14);
    }
    for (let k = 0; k < 14; k++) {
      const x = -4.58 + k * 0.53;
      timber(x, 3.68, 8.18, 0.075, 0.14, 3.12);
    }
    timber(-1.1, 3.63, 9.32, 6.97, 0.15, 0.11);
    timber(-1.1, 3.63, 6.98, 6.97, 0.15, 0.11);
    for (let k = 0; k < 17; k++)
      timber(-1.1, 3.77 + k * 0.006, 6.83 + k * 0.16, 6.97, 0.055, 0.12);
    timber(-1.12, 1.52, 9.36, 6.9, 0.083, 0.07);
    for (let i = 0; i < 32; i++)
      timber(-4.45 + i * 0.209, 1.14, 9.36, 0.036, 0.65, 0.04);
  } else if (["villa", "duplex", "studio", "roof"].includes(place)) {
    timber(0, 0.63, 7.8, 10, 0.22, 4.1);
    for (const x of [-4, 3]) timber(x, 2.04, 9, 0.13, 2.85, 0.13);
    timber(-0.5, 3.4, 8.9, 7.8, 0.15, 0.13);
    for (let k = 0; k < 24; k++)
      timber(-4.3 + k * 0.33, 3.54, 8.73, 0.085, 0.14, 2.13);
  }
  if (place !== "lodge") {
    const right = new T.Vector3()
        .crossVectors(forward, V3(0, 1, 0))
        .normalize(),
      up = new T.Vector3().crossVectors(right, forward);
    const ray = forward
      .clone()
      .addScaledVector(right, (0.18 * 0.6 * 16) / 24)
      .addScaledVector(up, (-0.82 * 16) / 24);
    const desk = baseCamera
      .clone()
      .addScaledVector(ray, (1.42 - baseCamera.y) / ray.y);
    for (const x of [-2.15, -0.16])
      for (const y of [-0.38, 0.38]) {
        const a = -0.41;
        timber(
          desk.x + x * Math.cos(a) - y * Math.sin(a),
          0.72,
          desk.z - x * Math.sin(a) - y * Math.cos(a),
          0.092,
          1.37,
          0.092,
        );
      }
  }
  if (geos.length) {
    const mesh = new T.Mesh(mergeGeometries(geos), wood);
    mesh.castShadow = true;
    mesh.receiveShadow = true;
    scene.add(mesh);
    geos.forEach((g) => g.dispose());
    return mesh;
  }
}
function paperMesh(anchor, trace) {
  const c = document.createElement("canvas");
  c.width = 512;
  c.height = 360;
  const g = c.getContext("2d");
  g.fillStyle = "#f2e8cf";
  g.fillRect(0, 0, 512, 360);
  g.strokeStyle = "#787d75";
  g.lineWidth = 2;
  if (trace === "draft") {
    for (const [x, y, w, h] of [
      [45, 51, 361, 238],
      [53, 59, 344, 222],
      [66, 73, 126, 99],
      [199, 73, 184, 98],
      [66, 182, 213, 84],
      [286, 182, 94, 84],
    ])
      g.strokeRect(x, y, w, h);
    for (let i = 0; i < 8; i++) g.strokeRect(229 + i * 12, 110, 11, 39);
    g.lineWidth = 1;
    for (let i = 0; i < 7; i++) {
      g.beginPath();
      g.moveTo(43 + i * 60, 36);
      g.lineTo(43 + i * 60, 51);
      g.stroke();
    }
  } else {
    for (let j = 0; j < (trace === "notes" ? 10 : 4); j++) {
      g.beginPath();
      for (let x = 0; x < 275 + 36 * Math.sin(j); x += 2) {
        const y =
          57 + j * 20 + 3 * Math.sin(x * 0.33 + j) * Math.cos(x * 0.082);
        x ? g.lineTo(50 + x, y) : g.moveTo(50, y);
      }
      g.stroke();
    }
  }
  const tex = new T.CanvasTexture(c);
  tex.colorSpace = T.SRGBColorSpace;
  const mesh = new T.Mesh(
    new T.PlaneGeometry(0.4, 0.26, 14, 12),
    new T.MeshStandardMaterial({
      map: tex,
      side: T.DoubleSide,
      roughness: 0.8,
    }),
  );
  mesh.rotation.order = "YXZ";
  mesh.rotation.y = -0.33;
  mesh.rotation.x = -Math.PI / 2;
  mesh.position.fromArray(anchor);
  mesh.castShadow = true;
  mesh.receiveShadow = true;
  return mesh;
}
function prismMesh(brightSky) {
  const group = new T.Group(),
    colors = ["#eceeea", "#a6bdcc", "#889baa", "#c1ced1", "#fff9e8"];
  faceIds.forEach((f, i) => {
    const g = new T.BufferGeometry(),
      a = [],
      uv = [];
    const isCap = f.length === 4;
    const faceUV = isCap
      ? [
          [0, 0],
          [1, 0],
          [1, 1],
          [0, 1],
        ]
      : [
          [0, 0],
          [1, 0],
          [0.5, 1],
        ];
    for (let k = 1; k < f.length - 1; k++) {
      for (const j of [0, k + 1, k]) {
        a.push(...vertices[f[j]]);
        uv.push(...faceUV[j]);
      }
    }
    g.setAttribute("uv", new T.Float32BufferAttribute(uv, 2));
    g.setAttribute("position", new T.Float32BufferAttribute(a, 3));
    g.computeVertexNormals();
    const m = new T.MeshBasicMaterial({
      color: colors[i],
      side: T.FrontSide,
      transparent: true,
      toneMapped: false,
    });
    // A cut glass edge catches more light than the broad, 80% transparent face.
    // Use face coordinates so the square cap never exposes its triangulation.
    m.customProgramCacheKey = () => (isCap ? "cut-square" : "cut-triangle");
    m.onBeforeCompile = (shader) => {
      shader.vertexShader =
        "varying vec2 facetUV;\n" +
        shader.vertexShader.replace(
          "#include <begin_vertex>",
          "#include <begin_vertex>\n facetUV=uv;",
        );
      const distance = isCap
        ? "min(min(q.x,1.-q.x),min(q.y,1.-q.y))"
        : "min(q.y,min(q.x-.5*q.y,1.-q.x-.5*q.y))";
      shader.uniforms.skyContrast={value:brightSky?1:0};
      shader.fragmentShader =
        "varying vec2 facetUV;uniform float skyContrast;\n" +
        shader.fragmentShader.replace(
          "#include <color_fragment>",
          `#include <color_fragment>
        vec2 q=facetUV;float d=${distance};
        float rim=1.-smoothstep(.001,.022,d);
        float glint=.55+.45*pow(.5+.5*cos(6.1*q.x+3.4*q.y),3.);
        float inside=(1.-smoothstep(.021,.025+min(.035,fwidth(d)),d))*(1.-rim)*skyContrast;
        diffuseColor.rgb=mix(diffuseColor.rgb,vec3(.13,.24,.32),inside*.86);
        diffuseColor.a+=min(1.,diffuseColor.a*5.)*(1.-diffuseColor.a)*inside*.53;
        diffuseColor.rgb=mix(diffuseColor.rgb,vec3(.89,.96,1.),rim);
        diffuseColor.a+=min(1.,diffuseColor.a*5.)*(1.-diffuseColor.a)*rim*glint*.78;`,
        );
    };
    group.add(new T.Mesh(g, m));
  });
  group.rotation.order = "YXZ";
  group.rotation.y = 0.53;
  return group;
}
const globes = new T.Vector3();
function setupMaterial(m) {
  if (/Glass|Glass roof|Meniscus|Water in tumbler/i.test(m.name)) {
    m.transparent = true;
    m.opacity = m.name.includes("Water") ? 0.43 : 0.23;
    m.depthWrite = false;
    m.color.set("#a6c5c6");
    m.metalness = 0.24;
    m.roughness = 0.12;
  }
  if (m.name.includes("filament")) {
    m.emissive.set("#ffc478");
    m.emissiveIntensity = 1.6;
  }
  m.side = T.DoubleSide;
}
function projectionMaterials(stage) {
  const { scene, reference, depth, photo } = stage;
  const matrix = new T.Matrix4().multiplyMatrices(
    reference.projectionMatrix,
    reference.matrixWorldInverse,
  );
  const mins = new T.Vector2(1 / depth.width, 1 / depth.height);
  stage.bakeWeight = { value: 1 };
  stage.waveTime = { value: settledTime };
  stage.model.traverse((obj) => {
    if (!obj.isMesh) return;
    obj.castShadow = !obj.material.transparent;
    obj.receiveShadow = true;
    const m = obj.material;
    if (m.transparent) return;
    m.onBeforeCompile = (shader) => {
      Object.assign(shader.uniforms, {
        bakeP: { value: matrix },
        bakeDepth: { value: depth.texture },
        bakeLight: { value: photo },
        bakeTexel: { value: mins },
        bakeWeight: stage.bakeWeight,
        waveTime: stage.waveTime,
        waveSource: { value: stage.target },
      });
      shader.vertexShader =
        "uniform mat4 bakeP; varying vec4 bakeCoord;varying vec3 setPos;\n" +
        shader.vertexShader.replace(
          "#include <project_vertex>",
          "#include <project_vertex>\nsetPos=(modelMatrix*vec4(transformed,1.)).xyz;bakeCoord=bakeP*vec4(setPos,1.);",
        );
      const wood = /cedar|timber/i.test(m.name),
        rock = /granite|moss|limestone/i.test(m.name);
      const grain = wood
        ? "gl_FragColor.rgb*=.91+.12*sin(setPos.x*52.+setPos.z*220.+sin(setPos.y*11.+setPos.x*3.)*3.);"
        : rock
          ? "vec2 mineral=setPos.xz+setPos.y*vec2(.53,.87);gl_FragColor.rgb*=.84+.18*setNoise(mineral*2.6)+.09*setNoise(mineral*17.);"
          : "";
      shader.fragmentShader =
        `uniform float waveTime;uniform vec3 waveSource;
        ${waveGLSL}
        float setHash(vec2 p){vec3 q=fract(p.xyx*vec3(.1031,.1030,.0973));q+=dot(q,q.yzx+33.33);return fract((q.x+q.y)*q.z);}
        float setNoise(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.-2.*f);return mix(mix(setHash(i),setHash(i+vec2(1.,0.)),f.x),mix(setHash(i+vec2(0.,1.)),setHash(i+1.),f.x),f.y);}
        ` +
        "uniform sampler2D bakeDepth,bakeLight;uniform float bakeWeight;uniform vec2 bakeTexel;varying vec4 bakeCoord;varying vec3 setPos;\n" +
        shader.fragmentShader.replace(
          "#include <colorspace_fragment>",
          `#include <colorspace_fragment>
    ${grain}
    vec3 uvz=bakeCoord.xyz/bakeCoord.w*.5+.5;vec2 uv=uvz.xy;
    if(bakeCoord.w>0. && all(greaterThan(uv,vec2(.002))) && all(lessThan(uv,vec2(.998)))){
      float z=unpackRGBAToDepth(texture2D(bakeDepth,uv));
      float visible=1.-smoothstep(.00015,.00065,abs(uvz.z-z));
      float edge=smoothstep(0.,.022,min(min(uv.x,1.-uv.x),min(uv.y,1.-uv.y)));
      gl_FragColor.rgb=mix(gl_FragColor.rgb,texture2D(bakeLight,uv).rgb,.90*visible*edge*bakeWeight);
    }
    float wave=waveEdge(waveTime,distance(setPos,waveSource));
    gl_FragColor.rgb+=wave*vec3(.13,.16,.17);`,
        );
    };
    m.customProgramCacheKey = () => m.name;
  });
}
function waterMesh(stage, wide) {
  const { reflection, reference, depth, photo } = stage;
  const g = new T.PlaneGeometry(wide ? 155 : 9, wide ? 161 : 72, 1, 1);
  g.rotateX(-Math.PI / 2);
  const uniforms = {
    mirror: { value: reflection.texture },
    mirrorP: { value: new T.Matrix4() },
    bakeP: {
      value: new T.Matrix4().multiplyMatrices(
        reference.projectionMatrix,
        reference.matrixWorldInverse,
      ),
    },
    photo: { value: photo },
    depthTex: { value: depth.texture },
    mirrorBox: { value: new T.Vector4() },
    ghost: { value: 0 },
    waveSource: { value: stage.target },
    rainWet: { value: 0 },
    time: { value: 0 },
    tint: { value: new T.Color("#365b58") },
    sun: { value: V3(-0.19, 0.26, -1).normalize() },
  };
  const m = new T.ShaderMaterial({
    uniforms,
    side: T.DoubleSide,
    vertexShader: `varying vec3 wp;varying vec4 mv,buv;uniform mat4 mirrorP,bakeP;
 void main(){vec4 w=modelMatrix*vec4(position,1.);wp=w.xyz;mv=mirrorP*w;buv=bakeP*w;gl_Position=projectionMatrix*viewMatrix*w;}`,
    fragmentShader: `
#include <packing>
varying vec3 wp;varying vec4 mv,buv;uniform sampler2D mirror,photo,depthTex;uniform vec4 mirrorBox;uniform float ghost;uniform float time,rainWet;uniform vec3 tint,sun,waveSource;
${waveGLSL}
 void main(){float d=distance(wp,waveSource),local=stopClock(time,d),front=waveEdge(time,d);vec2 p=wp.xz;float a=sin(p.x*6.3+p.y*9.1+local*2.6+sin(p.x*3.1-p.y*1.1));
 float b=sin(p.y*17.+p.x*3.7-local*2.+1.4*sin(p.y*3.+p.x));vec2 offset=vec2(a*.004+b*.0015,b*.0019);
 vec2 cell=floor(p*1.85),uvCell=fract(p*1.85)-.5;
 float seed=fract(sin(dot(cell,vec2(17.7,84.3)))*1357.),rad=fract(local*(.7+seed*.9)+seed);
 float rings=(1.-smoothstep(.018,.063,abs(length(uvCell)-rad*.65)))*(1.-rad)*rainWet;
 offset+=normalize(uvCell+.0001)*rings*.005+normalize(p-waveSource.xz+.0001)*front*.012;
 vec2 uv=mv.xy/mv.w*.5+.5;vec3 refl=texture2D(mirror,clamp(uv+offset,.002,.998)).rgb;
 vec3 eye=normalize(cameraPosition-wp);float far=clamp((length(cameraPosition-wp)-12.)/61.,0.,1.);
 float fres=.30+.58*pow(1.-abs(eye.y),1.8);
 vec3 n=normalize(vec3(a*.15,1.,b*.13));float glint=pow(max(dot(reflect(-sun,n),eye),0.),65.);
 vec3 c=mix(tint*.61,refl,fres)+vec3(1.,.81,.54)*glint*.42;
 float path=exp(-pow((wp.x+wp.z*.26+.7)*.68,2.));
 float flicker=pow(max(0.,sin(wp.z*14.+a*2.+b*.8)),12.)*path*(.42+.58*max(0.,n.x*3.));
 vec3 ref=buv.xyz/buv.w*.5+.5;
 if(buv.w>0. && all(greaterThan(ref.xy,vec2(.001))) && all(lessThan(ref.xy,vec2(.999)))){
  float z=unpackRGBAToDepth(texture2D(depthTex,ref.xy));float visible=step(ref.z,z+.00045);
  vec3 baked=pow(texture2D(photo,ref.xy+offset*.23).rgb,vec3(2.2));
  float outside=max(abs((uv.x-mirrorBox.x)/max(.001,mirrorBox.z)),abs((uv.y-mirrorBox.y)/max(.001,mirrorBox.w)));
  float ghostRegion=(1.-smoothstep(.85,1.22,outside))*ghost;
  c=mix(c,baked,.81*visible*(1.-ghostRegion));c=mix(c,refl,.78*ghostRegion);
 }
 gl_FragColor=vec4(mix(c,vec3(.59,.64,.63),far*.59)+vec3(.48,.65,.7)*front*.48+vec3(.13)*rings+vec3(.52,.32,.13)*flicker*.36,1.);
 #include <colorspace_fragment>
 }`,
  });
  const mesh = new T.Mesh(g, m);
  mesh.position.set(0, 0.012, wide ? -30 : -11);
  return mesh;
}
function wetPaneDrops(stage) {
  if (!["lodge", "glass", "train"].includes(stage.place)) return;
  const glass = stage.model.getObjectByProperty("isMesh", true);
  if (!glass) return;
  const g = new T.SphereGeometry(1, 6, 4),
    material = new T.MeshPhongMaterial({
      color: "#bcced0",
      transparent: true,
      opacity: 0.67,
      shininess: 95,
    });
  const drops = new T.InstancedMesh(g, material, 115),
    tmp = new T.Object3D();
  const projectAt = (u, v, h) => {
    const dir = V3(u * 2 - 1, 1 - v * 2, 0.2)
      .unproject(stage.reference)
      .sub(baseCamera)
      .normalize();
    return baseCamera.clone().addScaledVector(dir, (h - baseCamera.y) / dir.y);
  };
  const a = projectAt(0.13, 0.87, 1.42),
    b = projectAt(0.22, 0.77, 1.42);
  const beads = [];
  for (let i = 0; i < 115; i++) {
    const u = (i * 0.6180339) % 1,
      v = (i * 0.7548776) % 1,
      r = 0.0009 + 0.0026 * ((i * 0.5698) % 1) ** 2;
    tmp.position.lerpVectors(a, b, u);
    tmp.position.x += 0.003;
    tmp.position.y = 1.45 + v * 2.07;
    tmp.scale.set(r, r * (1.4 + u), r);
    tmp.updateMatrix();
    drops.setMatrixAt(i, tmp.matrix);
    if (i % 6 === 0)
      beads.push({
        i,
        rest: tmp.position.clone(),
        scale: tmp.scale.clone(),
        distance: tmp.position.distanceTo(stage.target),
      });
  }
  stage.scene.add(drops);
  stage.windowBeads = { beads, drops, tmp };
}
function updateTheme(st) {
  const c=st.kit.climate, night=c.timeOfDay==="night", dusk=c.timeOfDay==="dusk";
  const snow=c.snow>0,storm=c.rain>0,after=c.weather==="after_rain";
  const light=st.sky.material.uniforms;
  st.sun.position.copy(light.sun.value).multiplyScalar(18);
  st.sun.color.set(night ? (storm ? "#bbd1fc" : "#a1bffa") : dusk ? "#ffa573" : snow ? "#e2efff" : "#fff1d3");
  st.sun.intensity=night ? (storm ? .83 : .68) : dusk ? (snow ? 2.12 : 2.48) : snow ? 1.90 : 2.70;
  st.weatherFx.baseSun=st.sun.intensity;
  st.hemi.color.set(night ? "#adcdf9" : dusk ? "#a5b3d6" : snow ? "#d4e7ff" : "#d8ebff");
  st.hemi.groundColor.set(night ? "#324055" : dusk ? "#897261" : snow ? "#b9cbdc" : "#8b8973");
  st.hemi.intensity=night ? (storm ? 1.06 : .86) : dusk ? 1.08 : snow ? 1.68 : 1.84;
  st.scene.fog.color.set(night ? (snow ? "#354465" : "#3b506c") : dusk ? (snow ? "#b596a2" : "#d9b29f") : snow ? "#c1d2e1" : after ? "#c0d4db" : "#c6d9e3");
  st.airDensity=c.fog*(st.spec?.framingFocus ? .51 : 1);
  st.scene.fog.density=st.airDensity;
  st.bakeWeight.value=night ? .27 : dusk ? .56 : snow ? .64 : .95;
  if(st.water) st.water.material.uniforms.rainWet.value=c.rain;
}
async function load({scene:place, weather, timeOfDay, trace},image) {
  const climate=environmentFor(weather,timeOfDay);
  if(!climate) throw new RangeError("Unknown scene environment: "+weather+" / "+timeOfDay);
  const id=++serial,r=makeRenderer(),low=lowQuality();
  if(active?.place===place && active.weather===weather && active.timeOfDay===timeOfDay && active.trace===trace && active.low===low)
    return active;
  const kit=new Workshop(climate,low);
  const spec = sceneRegistry[place]?.(kit);
  const legacy = !spec || spec.legacy;
  let model = kit.root;
  if (legacy) {
    const packed = window.INFOSET_PREVIEW_MODELS?.[place];
    let compressed;
    if (packed) compressed = Uint8Array.from(atob(packed), ch => ch.charCodeAt(0));
    else {
      const res = await fetch("models/" + place + ".bin");
      if (!res.ok) throw Error("场景模型载入失败 " + place);
      compressed = new Uint8Array(await res.arrayBuffer());
    }
    const binary = compressed[0] === 31 ? gunzipSync(compressed) : compressed;
    model = (await loader.parseAsync(binary.buffer.slice(binary.byteOffset, binary.byteOffset+binary.byteLength), "")).scene;
  }
  if (id !== serial) {releaseGraph(model); if (legacy) releaseGraph(kit.root); return null;}
  disposeScene(active);
  active = null;
  const scene = new T.Scene(),
    reference = new T.PerspectiveCamera(fov, 0.6, 0.08, 150);
  reference.position.copy(spec?.eye ? V3(...spec.eye) : baseCamera);
  reference.lookAt(spec?.eye ? V3(...spec.target) : baseCamera.clone().add(forward));
  reference.updateMatrixWorld(true);
  const camera = reference.clone(),
    mirrorCamera = reference.clone();
  camera.far = mirrorCamera.far = 380;
  camera.updateProjectionMatrix();
  mirrorCamera.updateProjectionMatrix();
  const depth = new T.WebGLRenderTarget(480, 800, {
    minFilter: T.NearestFilter,
    magFilter: T.NearestFilter,
  });
  const reflection = new T.WebGLRenderTarget(256, 384);
  const photo = new T.Texture(image);
  photo.needsUpdate = Boolean(image);
  photo.minFilter = T.LinearFilter;
  photo.generateMipmaps = false;
  const sky = makeSky(climate);
  scene.add(model, sky);
  scene.fog = new T.FogExp2(0xb6c4c2, 0.017);
  const hemi = new T.HemisphereLight(0xc8e3f7, 0x7a634d, 1.9),
    sun = new T.DirectionalLight(0xffdead, 2.7);
  sun.position.set(-8, 9, -10);
  sun.target.position.set(0, 0, 2);
  sun.castShadow = !low;
  Object.assign(sun.shadow.camera, {
    left: -11,
    right: 11,
    top: 11,
    bottom: -11,
    near: 0.1,
    far: 38,
  });
  sun.shadow.mapSize.set(512, 512);
  sun.shadow.normalBias = 0.025;
  sun.shadow.bias = -0.0003;
  scene.add(hemi, sun, sun.target);
  model.traverse((o) => {
    if (o.isMesh) {
      setupMaterial(o.material);
      o.castShadow = !o.material.transparent;
      o.receiveShadow = true;
    }
  });
  const extras = model.userData,
    instances = extras.trees || [];
  if (legacy && ["lodge", "garden", "glass", "train"].includes(place)) {
    for (let i = 0; i < 82; i++) {
      const x = (i % 2 ? 1 : -1) * (3.7 + ((i * 1.735) % 14)),
        y = -4 - ((i * 1.37) % 25),
        h = 3.1 + ((i * 0.611) % 3.9);
      instances.push([x, y, -0.08, h, h, h, i * 1.71]);
    }
  }
  // Position the object upstream so its mirror image clears the near table from the first camera.
  const target = baseCamera
    .clone()
    .addScaledVector(forward, place === "lodge" ? 9.4 : 5.2);
  target.y -= 0.067;
  if(spec?.target) target.fromArray(spec.target);
  kit.finish(target);
  if(legacy) scene.add(kit.root);
  trees(scene, low ? instances.filter((_,i)=>i%3===0) : instances, target);
  const shelter = legacy ? surroundings(scene, place) : null;
  if (place === "lodge" && !low) alder(scene);
  const porcelain = prismMesh(climate.timeOfDay!=="night"),
    anchor = spec?.trace || extras.paper || [0, 1.44, 6.0],
    paper = paperMesh(anchor, trace);
  const st = {
    scene,
    model,
    place,
    weather,
    timeOfDay,
    trace,
    camera,
    reference,
    mirrorCamera,
    depth,
    reflection,
    photo,
    sky,
    hemi,
    sun,
    prism: porcelain,
    anchor,
    paper,
    target,
    scale: 1,
    screenW: 0,
    screenH: 0,
    spec, legacy, low, kit,
    focus: spec?.framingFocus ? V3(...spec.framingFocus) : target,
    // Bound the physical prism at every aspect ratio, including the close view.
    maxScale: spec?.clearRadius ? spec.clearRadius / Math.hypot(.99,.52,.99) : Infinity,
    collision: cameraObstacles(model, shelter, target),
  };
  if (place === "lodge" && !low) creekDetails(st);
  st.bakeWeight = {value:0};
  st.waveTime = {value:0};
  if (legacy) {
  projectionMaterials(st);
  const hidden = [];
  scene.traverse((o) => {
    if (o.isMesh && (o.material.transparent || o === sky)) {
      o.visible = false;
      hidden.push(o);
    }
  });
  const depthMat = new T.MeshDepthMaterial({
    depthPacking: T.RGBADepthPacking,
    side: T.DoubleSide,
  });
  scene.overrideMaterial = depthMat;
  r.setRenderTarget(depth);
  r.setClearColor(0xffffff);
  r.clear();
  r.render(scene, reference);
  r.setRenderTarget(null);
  scene.overrideMaterial = null;
  depthMat.dispose();
  hidden.forEach((o) => (o.visible = true));
  }
  scene.add(paper, porcelain);
  porcelain.position.copy(target);
  st.weatherFx = makeAtmosphere(st);
  if(legacy && !low) wetPaneDrops(st);
  st.wet = ["lodge", "coast", "tide", "villa", "garden", "glass"].includes(
    place,
  );
  if (!legacy) {
    if(spec.water) { st.water=surface(st,spec.water); scene.add(st.water); }
  } else if (st.wet) {
    st.water = waterMesh(st, ["coast", "tide", "villa"].includes(place));
    scene.add(st.water);
  } else {
    // A glossy floor catches the apparition in interior sets; its visibility is depth-tested like any other prop.
    st.floorGlint = new T.Mesh(
      new T.PlaneGeometry(0.68, 0.34),
      new T.MeshBasicMaterial({
        color: "#e6eeec",
        transparent: true,
        opacity: 0,
        depthWrite: false,
        side: T.DoubleSide,
      }),
    );
    st.floorGlint.rotation.x = -Math.PI / 2;
    st.floorGlint.position.set(
      target.x,
      place === "train" ? 0.49 : 0.46,
      target.z,
    );
    const cv = document.createElement("canvas");
    cv.width = 128;
    cv.height = 64;
    const c = cv.getContext("2d");
    c.beginPath();
    c.moveTo(17, 49);
    c.lineTo(64, 8);
    c.lineTo(112, 47);
    c.lineTo(81, 56);
    c.closePath();
    c.fillStyle = "#eff5f1";
    c.fill();
    st.floorGlint.material.map = new T.CanvasTexture(cv);
    scene.add(st.floorGlint);
  }
  st.images = (spec?.reflections || []).map(([pos,rot])=>apparition(st,pos,rot));
  if (spec?.glint) st.images.push(apparition(st,spec.glint));
  st.diorama = makeDiorama(st);
  updateTheme(st);
  r.shadowMap.needsUpdate = true;
  active = st;
  return st;
}
function resize(st, w, h, d) {
  const r = renderer;
  if (!st || (st.screenW === w && st.screenH === h && st.dpr === d)) return;
  if (st.camera.view?.enabled) st.camera.clearViewOffset();
  st.screenW = w;
  st.screenH = h;
  st.dpr = d;
  r.setPixelRatio(Math.min(d, st.low ? 0.85 : 1.35));
  r.setSize(w, h, false);
  st.sky.material.uniforms.frameHeight.value = Math.max(1, r.domElement.height);
  st.camera.aspect = w / h;
  st.camera.updateProjectionMatrix();
  st.camera.position.copy(st.reference.position);
  st.camera.lookAt(st.target);
  st.camera.updateMatrixWorld(true);
  st.prism.position.copy(st.target);
  st.prism.scale.setScalar(1);
  st.prism.updateMatrixWorld(true);
  const xs = vertices.map(
    (v) =>
      V3(...v)
        .applyMatrix4(st.prism.matrixWorld)
        .project(st.camera).x,
  );
  let scale = 0.46 / (Math.max(...xs) - Math.min(...xs));
  st.prism.scale.setScalar(scale);
  st.prism.updateMatrixWorld(true);
  const scaled = vertices.map(
    (v) =>
      V3(...v)
        .applyMatrix4(st.prism.matrixWorld)
        .project(st.camera).x,
  );
  scale *= 0.46 / (Math.max(...scaled) - Math.min(...scaled));
  st.scale = Math.min(scale,st.maxScale);
  st.prism.scale.setScalar(st.scale);
  st.prism.updateMatrixWorld(true);
  if (!st.low && st.water) st.reflection.setSize(
    Math.min(384, Math.round(w * 0.72)),
    Math.min(640, Math.round(h * 0.72)),
  );
}
function draw(
  st,
  { w, h, d, azimuth, elevation, inspectView, clock, environment = clock, world, solid, ghost, point },
) {
  resize(st, w, h, d);
  const r = renderer,
    target = st.target,
    camera = st.camera;
  const base = st.reference.position.clone().sub(target),
    a0 = Math.atan2(base.x, base.z),
    e0 = Math.asin(base.y / base.length());
  const bend = Math.abs(Math.sin(azimuth * 0.5)),
    theta = a0 - azimuth;
  const crane =
    st.place === "lodge"
      ? bend * 0.43 +
        0.73 * smooth((bend - 0.56) / 0.41) +
        0.18 * Math.max(0, -Math.sin(azimuth)) * bend
      : bend * 0.44;
  const pitch = Math.max(0.028, Math.min(1.4, e0 + elevation + crane));
  const radius = st.place === "lodge" ? 1 - 0.23 * bend : 1 + 0.78 * bend;
  const distance = base.length() * radius * (1 - world * 0.33);
  if (st.scene.userData.treeCut)
    st.scene.userData.treeCut.value = smooth(bend * 3.4);
  orbitPosition(
    st,
    theta,
    pitch,
    distance,
    Math.abs(azimuth) < 1e-5 && Math.abs(elevation) < 1e-5 && world === 0,
  );
  camera.lookAt(
    st.focus.x,
    st.focus.y - world * 0.1,
    st.focus.z - world * 0.75 - bend * 0.5,
  );
  camera.updateMatrixWorld(true);
  frameDiorama(st, clock, world, azimuth, elevation);
  // Crop the perspective frustum, keeping the physical prism and the safe
  // orbit fixed. Hit testing projects through this same camera after drawing.
  if (inspectView?.zoom > 1 && world < 1) {
    const blend=1-world, span=1-blend*(1-1/inspectView.zoom);
    camera.setViewOffset(w,h,w*inspectView.left*blend,h*inspectView.top*blend,w*span,h*span);
  } else if (camera.view?.enabled) camera.clearViewOffset();
  const pos = st.paper.geometry.attributes.position;
  const lift = 0.13 * smooth((clock - 0.62) / 0.86);
  for (let i = 0; i < pos.count; i++) {
    const u = (pos.getX(i) + 0.2) / 0.4,
      v = (pos.getY(i) + 0.13) / 0.26;
    pos.setZ(i, 0.002 + lift * (sat(u) * sat(v)) ** 3.1);
  }
  pos.needsUpdate = true;
  st.paper.geometry.computeVertexNormals();
  st.waveTime.value = clock;
  st.sky.material.uniforms.skyTime.value=localClock(environment,24);
  animateAir(st, environment);
  st.kit.tick(environment);
  for(const image of st.images) image.material.opacity = ghost * .52;
  if (st.windowBeads) {
    const { beads, drops, tmp } = st.windowBeads;
    for (const b of beads) {
      const t = localClock(environment, b.distance);
      tmp.position.copy(b.rest);
      tmp.position.y -= Math.min(
        0.115,
        t * t * 0.006 * (0.7 + (b.i % 7) * 0.16),
      );
      tmp.scale.copy(b.scale);
      tmp.scale.y *= 1 + 0.18 * Math.sin(t + b.i);
      tmp.updateMatrix();
      drops.setMatrixAt(b.i, tmp.matrix);
    }
    drops.instanceMatrix.needsUpdate = true;
  }
  const opacity = (a) => {
    st.prism.visible = a > 0.001;
    st.prism.children.forEach((o) => (o.material.opacity = a));
  };
  if (st.water) st.water.material.uniforms.time.value = environment;
  const echoPose=poolReflectionPose(st,clock,ghost);
  if (st.water && !st.low) {
    const level = st.water.position.y;
    const mc = st.mirrorCamera;
    mc.aspect = camera.aspect;
    mc.fov = camera.fov;
    mc.updateProjectionMatrix();
    mc.position.copy(camera.position);
    mc.position.y = 2*level - camera.position.y;
    const direction = camera.getWorldDirection(V3(0, 0, 0));
    direction.y *= -1;
    mc.up.set(0, -1, 0);
    mc.lookAt(mc.position.clone().add(direction));
    mc.updateMatrixWorld(true);
    st.water.material.uniforms.mirrorP.value.multiplyMatrices(
      mc.projectionMatrix,
      mc.matrixWorldInverse,
    );
    const reflected = vertices.map((v) =>
      V3(...v)
        .applyMatrix4(st.prism.matrixWorld)
        .project(mc),
    );
    const xs = reflected.map((v) => v.x * 0.5 + 0.5),
      ys = reflected.map((v) => v.y * 0.5 + 0.5);
    const xmin = Math.min(...xs),
      xmax = Math.max(...xs),
      ymin = Math.min(...ys),
      ymax = Math.max(...ys);
    st.water.material.uniforms.mirrorBox?.value.set(
      (xmin + xmax) * 0.5,
      (ymin + ymax) * 0.5,
      (xmax - xmin) * 0.5,
      (ymax - ymin) * 0.5,
    );
    if(st.water.material.uniforms.ghost) st.water.material.uniforms.ghost.value = ghost;
    st.water.visible = false;
    opacity(ghost);
    if(echoPose) {
      st.prism.matrixAutoUpdate=false;
      st.prism.matrix.copy(echoPose);
      st.prism.updateMatrixWorld(true);
    }
    r.clippingPlanes = [new T.Plane(V3(0, 1, 0), -level+.002)];
    st.sky.material.uniforms.miniatureHaze.value = 0;
    r.setRenderTarget(st.reflection);
    r.render(st.scene, mc);
    r.setRenderTarget(null);
    r.clippingPlanes = [];
    st.water.visible = true;
    if(echoPose) {
      st.prism.matrixAutoUpdate=true;
      st.prism.updateMatrixWorld(true);
    }
  } else if (st.floorGlint) st.floorGlint.material.opacity = ghost * 0.5;
  opacity(solid);
  const warmVillaSky = st.place === "villa" && (st.timeOfDay === "dusk" || st.weather === "after_rain");
  st.sky.material.uniforms.miniatureHaze.value = warmVillaSky ? st.diorama.exterior : 0;
  r.render(st.scene, camera);
  return r.domElement;
}
function project(st, p) {
  globes
    .set(p[0], p[1], p[2])
    .applyMatrix4(st.prism.matrixWorld)
    .project(st.camera);
  return [
    (globes.x + 1) * st.screenW * 0.5,
    (1 - globes.y) * st.screenH * 0.5,
    -globes.z,
  ];
}
window.ConverterWorld = {
  load, environments, environmentFor,
  needsPlate(place) { return place === "lodge" || !Object.hasOwn(sceneRegistry,place); },
  invalidate() { ++serial; },
  release() { ++serial; disposeScene(active); active=null; renderer?.dispose(); renderer?.forceContextLoss(); renderer=null; },
  resources() { return {...renderer?.info.memory, programs: renderer?.info.programs.length, calls:renderer?.info.render.calls}; },
  draw,
  project,
  resize,
  lockTime,
  settledTime,
  opacity: 0.2,
};
