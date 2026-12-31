"use strict";
const fx = document.querySelector("#opening");
// `pen` is swapped to an offscreen layer while the front of the ribbon is drawn (for its shadow).
let pen = fx.getContext("2d", { alpha: false });
const announce = document.querySelector("#status");
const params = new URLSearchParams(location.search);
const reduce =
  params.get("reduce") === "1" ||
  matchMedia("(prefers-reduced-motion:reduce)").matches;
const nativeHost = params.get("native") === "1";
const allowPoint = params.get("allowPoint") !== "0";
const allowLine = params.get("allowLine") !== "0";
const allowFace = params.get("allowFace") !== "0";
const darkHome = params.get("palette") === "night";
// Mirrors 软件/.../visual/Tokens.kt (DayPalette / NightPalette). The final landing frame must be
// pixel-compatible with the native 此间 hero so the WebView can be removed without a jump.
const homeColors = darkHome
  ? {
      base: "#04060c",
      paper: "#070b16",
      ink: "#e4e9f6",
      ink2: "rgba(228,233,246,.66)",
      accent: "#6f93ff",
      card: "#0a0f1e",
      line: "rgba(111,147,255,.24)",
      line2: "rgba(143,170,255,.60)",
      faint: "rgba(111,147,255,.09)",
      abyss: "#0a1a44",
      gold: "#c9ab6c",
      glow: "rgba(111,147,255,",
      ground: "rgba(111,147,255,.30)",
      lineRgb: "111,147,255",
      line2Rgb: "143,170,255",
      glowRgb: "111,147,255",
    }
  : {
      base: "#f3f6fb",
      paper: "#f8fafd",
      ink: "#0c1430",
      ink2: "rgba(12,20,48,.64)",
      accent: "#2442d6",
      card: "#fbfcfe",
      line: "rgba(36,66,214,.26)",
      line2: "rgba(36,66,214,.55)",
      faint: "rgba(36,66,214,.10)",
      abyss: "#0a1a44",
      gold: "#b8995a",
      glow: "rgba(198,214,255,",
      ground: "rgba(36,66,214,.17)",
      lineRgb: "36,66,214",
      line2Rgb: "36,66,214",
      glowRgb: "198,214,255",
    };
const shortDate = new Date()
  .toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short" })
  .replace(/,/g, "")
  .toUpperCase();
const dateLabel = new Date().toLocaleDateString(undefined, {
  dateStyle: "full",
});
const clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x)),
  mix = (a, b, t) => a + (b - a) * t;
const smooth = (x) => {
    const t = clamp(x);
    return t * t * (3 - 2 * t);
  },
  pi = Math.PI,
  TAU = pi * 2;
const places = Object.fromEntries(Object.entries(window.openingMaps).map(([id, map]) => [id, map.name]));
const mapEnvironments = Object.fromEntries(Object.entries(window.openingMaps).map(([id, map]) =>
  [id, map.environments.map(([weather, timeOfDay]) => ({ weather, timeOfDay }))]));
const weatherNames = { clear: "晴", after_rain: "雨后晴", downpour: "大雨", snow: "大雪" };
const timeNames = { day: "白日", dusk: "黄昏", night: "夜晚" };
const pick = choices => choices[Math.floor(Math.random() * choices.length)];
const published = id => Object.hasOwn(places, id);

function matchingEnvironment(scene, weather, timeOfDay) {
  return mapEnvironments[scene].find(e => e.weather === weather && e.timeOfDay === timeOfDay);
}
function fitEnvironment(scene, weather, timeOfDay) {
  return matchingEnvironment(scene, weather, timeOfDay) || mapEnvironments[scene].find(e => e.weather === weather) ||
    mapEnvironments[scene][0];
}
function editEnvironment(scene, current, key, value) {
  const next = { ...current, [key]: value };
  return matchingEnvironment(scene, next.weather, next.timeOfDay) ||
    mapEnvironments[scene].find(e => e[key] === value) || current;
}
function chooseGift(input = {}) {
  const requested = params.get("scene") || input.scene;
  const scene = published(requested) ? requested : pick(Object.keys(places));
  const weather = params.get("weather") || input.weather || input.realWeather;
  const time = params.get("timeOfDay") || input.timeOfDay;
  const env = weather ? fitEnvironment(scene, weather, time) :
    mapEnvironments[scene].find(e => e.timeOfDay === time) || pick(mapEnvironments[scene]);
  return { scene, ...env };
}
const nativeScene = published(params.get("scene")) ? params.get("scene") : Object.keys(places)[0];
let gift = nativeHost
    ? { scene: nativeScene, ...fitEnvironment(nativeScene, params.get("weather"), params.get("timeOfDay")) }
    : chooseGift(window.INFOSET_GIFT),
  place = gift.scene;
let seed = 30611;
function random() {
  seed = (Math.imul(1664525, seed) + 1013904223) >>> 0;
  return seed / 4294967296;
}
const add = (a, b) => a.map((v, i) => v + b[i]),
  sub = (a, b) => a.map((v, i) => v - b[i]),
  mul = (a, k) => a.map((v) => v * k),
  lerp = (a, b, t) => a.map((v, i) => mix(v, b[i], t)),
  dot = (a, b) => a.reduce((s, v, i) => s + v * b[i], 0),
  cross = (a, b) => [
    a[1] * b[2] - a[2] * b[1],
    a[2] * b[0] - a[0] * b[2],
    a[0] * b[1] - a[1] * b[0],
  ],
  unit = (a) => mul(a, 1 / (Math.hypot(...a) || 1));
const origin = [0.1, 3.48, 0.72],
  rad = 0.99;
const V = [
    [-rad, 0.52, rad],
    [rad, 0.52, rad],
    [rad, 0.52, -rad],
    [-rad, 0.52, -rad],
    [0, -1.04, 0],
  ].map((v) => add(v, origin)),
  F = [
    [0, 1, 4],
    [1, 2, 4],
    [2, 3, 4],
    [3, 0, 4],
    [3, 2, 1, 0],
  ],
  E = [
    [0, 1],
    [1, 2],
    [2, 3],
    [3, 0],
    [0, 4],
    [1, 4],
    [2, 4],
    [3, 4],
  ];
const dust = Array.from({ length: 245 }, (_, i) => {
  let f = F[i % 5],
    a = random(),
    b = random();
  if (a + b > 1) {
    a = 1 - a;
    b = 1 - b;
  }
  let corners = f.length === 4 && i % 2 ? [f[0], f[2], f[3]] : f;
  const corner = Math.floor(i / F.length) % f.length;
  return {
    face: i % F.length,
    edge: [f[corner], f[(corner + 1) % f.length]],
    along: random(),
    p: add(
      V[corners[0]],
      add(
        mul(sub(V[corners[1]], V[corners[0]]), a),
        mul(sub(V[corners[2]], V[corners[0]]), b),
      ),
    ),
    k: random(),
    ang: random() * TAU,
    seed: random(),
  };
});
function polygon(p) {
  pen.beginPath();
  p.forEach(([x, y], i) => (i ? pen.lineTo(x, y) : pen.moveTo(x, y)));
  pen.closePath();
}
function line(p, c, width = 1) {
  if (!p.length) return;
  pen.beginPath();
  p.forEach(([x, y], i) => (i ? pen.lineTo(x, y) : pen.moveTo(x, y)));
  pen.strokeStyle = c;
  pen.lineWidth = width;
  pen.stroke();
}
function halo(x, y, r, c) {
  if (r <= 0) return;
  let g = pen.createRadialGradient(x, y, 0, x, y, r);
  g.addColorStop(0, c);
  g.addColorStop(1, "transparent");
  pen.fillStyle = g;
  pen.fillRect(x - r, y - r, r * 2, r * 2);
}
// Same-hue fade (no grey fringe on paper); `rgb` is "r,g,b".
function softHalo(x, y, r, rgb, a) {
  if (r <= 0 || a <= 0) return;
  const g = pen.createRadialGradient(x, y, 0, x, y, r);
  g.addColorStop(0, "rgba(" + rgb + "," + a + ")");
  g.addColorStop(1, "rgba(" + rgb + ",0)");
  pen.fillStyle = g;
  pen.fillRect(x - r, y - r, r * 2, r * 2);
}
// Compose `color.copy(alpha = a)` semantics: absolute alpha on the token's hue.
const tone = (rgb, a) => "rgba(" + rgb + "," + a + ")";
function setVisibleFaces() {
  const pts = V.map(project);
  drawn = F.map((f, i) => ({ i, p: f.map((j) => pts[j]) })).filter(
    ({ p }) =>
      (p[1][0] - p[0][0]) * (p[2][1] - p[0][1]) >
      (p[1][1] - p[0][1]) * (p[2][0] - p[0][0]),
  );
  return pts;
}
function pointOnFace(x, y) {
  return drawn.find(({ p }) => {
    polygon(p);
    return pen.isPointInPath(x * D, y * D);
  })?.i;
}
function dist(p, q) {
  return Math.hypot(p[0] - q[0], p[1] - q[1]);
}
function nearGeometry(x, y) {
  const pts = V.map(project),
    visible = new Set(drawn.flatMap((f) => F[f.i])),
    p = [x, y];
  let nearest = [...visible].sort(
    (i, j) => dist(p, pts[i]) - dist(p, pts[j]),
  )[0];
  let candidates = E.map(([a, b], i) => {
    const A = pts[a],
      B = pts[b],
      dx = B[0] - A[0],
      dy = B[1] - A[1],
      len = Math.hypot(dx, dy) || 1,
      at = clamp(((x - A[0]) * dx + (y - A[1]) * dy) / (len * len));
    return {
      i,
      ax: dx / len,
      ay: dy / len,
      d: dist(p, [A[0] + dx * at, A[1] + dy * at]),
    };
  })
    .filter((e) => drawn.some((f) => E[e.i].every((j) => F[f.i].includes(j))))
    .sort((a, b) => a.d - b.d);
  return {
    vertex:
      nearest !== undefined && dist(p, pts[nearest]) <= clamp(S * 0.32, 11, 20)
        ? nearest
        : null,
    edge: candidates[0]?.d < clamp(S * 0.29, 9, 16) ? candidates[0] : null,
    face: pointOnFace(x, y),
  };
}
function bezier(path, a, b, c) {
  const source = path.at(-1);
  for (let i = 1; i <= 27; i++) {
    const t = i / 27,
      v = 1 - t;
    path.push(
      source.map(
        (n, j) =>
          v * v * v * n +
          3 * v * v * t * a[j] +
          3 * v * t * t * b[j] +
          t * t * t * c[j],
      ),
    );
  }
}
function flightPath() {
  const { R, cx, cy } = atlas(),
    pt = (x, y) => [cx + x * R, cy + y * R],
    edge = E[chosenEdge].map((i) => project(V[i]).slice(0, 2));
  if (!slideForward) edge.reverse();
  const firstEdgeSteps = 32;
  const path = Array.from({ length: firstEdgeSteps + 1 }, (_, i) =>
      lerp(edge[0], edge[1], i / firstEdgeSteps),
    ),
    B = (x1, y1, x2, y2, x3, y3) =>
      bezier(path, pt(x1, y1), pt(x2, y2), pt(x3, y3));
  // The hand-drawn route winds in, drops below the core, takes a wider orbit, then descends to the horizon.
  const delta = sub(edge[1], edge[0]),
    gate = pt(0.14, -1.02);
  const handle = Math.min(R * 0.51, dist(edge[1], gate) * 0.42);
  const outgoing = add(edge[1], mul(unit(delta), handle));
  const incoming = sub(gate, mul(unit(sub(pt(-0.7, -0.83), gate)), R * 0.28));
  bezier(path, outgoing, incoming, gate);
  const join = path.length - 1;
  B(-0.7, -0.83, -0.98, 0.38, -0.3, 0.54);
  B(0.21, 0.76, 0.65, 0.3, 0.55, -0.02);
  B(0.48, -0.41, -0.2, -0.3, -0.21, 0.04);
  B(-0.29, 0.36, 0.17, 0.38, 0.33, 0.41);
  B(0.88, 0.74, 1.19, 1.61, 0.47, 1.9);
  B(0.13, 2.07, -0.85, 1.64, -1.03, 1.35);
  B(-1.36, 0.86, -0.15, 0.7, 0.3, 0.4);
  B(0.91, 0.12, 1.26, -0.68, 0.82, -1.3);
  B(0.29, -2.02, -0.8, -1.67, -1.14, -0.91);
  B(-1.61, -0.05, -1.39, 0.61, -0.66, 0.56);
  B(-0.24, 0.55, 0.06, 0.47, 0.05, 0.74);
  const end = [cx, horizonY(cx)];
  bezier(path, pt(0.11, 1.09), [cx - 5, end[1] - R * 0.45], end);
  let length = 0;
  const lengths = [0];
  for (let j = 1; j < path.length; j++) {
    length += dist(path[j], path[j - 1]);
    lengths.push(length);
  }
  return { path, lengths, length, join, firstEdgeSteps };
}

let W = 1,
  H = 1,
  D = 1,
  S = 1,
  yaw = -0.53,
  pitch = 0.44,
  phase = "loading",
  route = "",
  age = 0,
  entry = 0,
  start = 0;
let drawn = [],
  chosen = 4,
  chosenEdge = 4,
  chosenFace = 0,
  slideForward = true,
  edgeScrub = 0,
  raf = 0;
let worldYaw = 0,
  worldPitch = 0,
  shot = null,
  stage = null,
  loadId = 0;
const inspectView = { zoom: 1, left: 0, top: 0 };

const seeds = Array.from({ length: 185 }, () => [
  random(),
  random(),
  random(),
  random(),
]);
const cm = () => Math.min(W, H * 0.68);
function project(p) {
  return stage
    ? ConverterWorld.project(stage, sub(p, origin))
    : [W * 0.5, H * 0.5, 0];
}
function resize() {
  W = innerWidth;
  H = innerHeight;
  D = Math.min(devicePixelRatio || 1, 1.65);
  S = cm() * 0.084;
  // Android WebView can resolve a percentage canvas height against a zero-height
  // body. Use the same CSS viewport dimensions for painting and hit testing.
  fx.style.width = W + "px";
  fx.style.height = H + "px";
  fx.width = Math.round(W * D);
  fx.height = Math.round(H * D);
  pen.setTransform(D, 0, 0, D, 0, 0);
  if (stage) ConverterWorld.resize(stage, W, H, D);
  wake();
}
function formation(a) {
  if (a < 1.48 || a >= ConverterWorld.lockTime + 0.15) return;
  const vertexPull = smooth((a - 1.49) / 0.79),
    edgeSpread = smooth((a - 2.12) / 0.88);
  const visible = new Set(drawn.map((face) => face.i)),
    faceFill = smooth((a - 2.98) / (ConverterWorld.lockTime - 2.98));
  const vanish = 1 - smooth((a - 3.62) / 0.8);
  for (const d of dust) {
    const v = V[d.edge[0]],
      along = lerp(v, V[d.edge[1]], d.along);
    const pull = smooth((vertexPull - d.seed * 0.09) / 0.91),
      spread = smooth((edgeSpread - d.seed * 0.12) / 0.88);
    const cloud = add(v, [
      Math.cos(d.ang) * (0.55 + d.k * 1.3),
      (d.seed - 0.48) * 1.8,
      Math.sin(d.ang) * 1.36,
    ]);
    const vertex = lerp(cloud, v, pull),
      wire = lerp(vertex, along, spread);
    const p = project(lerp(wire, d.p, faceFill));
    const light =
      smooth((a - 1.48) / 0.28) * vanish * (visible.has(d.face) ? 0.82 : 0.28);
    pen.fillStyle = "rgba(246,249,241," + light * (0.48 + 0.49 * d.k) + ")";
    pen.fillRect(p[0], p[1], 0.8 + d.k, 0.75 + d.seed * 0.7);
  }
  const wireAlpha = smooth((a - 2.17) / 0.52) * (1 - 0.88 * faceFill);
  if (wireAlpha > 0.003) {
    for (const [i, j] of E) {
      const front = drawn.some(
        ({ i: k }) => F[k].includes(i) && F[k].includes(j),
      );
      const a0 = project(V[i]),
        b = project(V[j]),
        mid = lerp(a0, b, 0.5);
      const alpha = wireAlpha * (front ? 0.82 : 0.22);
      line(
        [a0, lerp(a0, mid, edgeSpread)],
        "rgba(246,252,255," + alpha + ")",
        1.1,
      );
      line(
        [b, lerp(b, mid, edgeSpread)],
        "rgba(246,252,255," + alpha + ")",
        1.1,
      );
    }
  }
  const knot = smooth((a - 1.7) / 0.55) * (1 - smooth((a - 2.45) / 0.58));
  if (knot > 0.005)
    for (const v of V) {
      const p = project(v);
      halo(p[0], p[1], 2.8 + knot * 2, "rgba(236,247,255," + knot * 0.67 + ")");
    }
}

function horizonY(x) {
  const r = W * 1.15,
    dx = x - W * 0.5;
  return H - 104 + r - Math.sqrt(Math.max(0, r * r - dx * dx));
}
function atlas() {
  return { R: Math.min(W * 0.345, H * 0.175), cx: W * 0.5, cy: H * 0.396 };
}
function star(x, y, r, a) {
  if (a <= 0) return;
  pen.save();
  pen.globalAlpha *= a;
  halo(x, y, r * 0.88, "#c3dbffdb");
  const p = [];
  for (let j = 0; j < 8; j++) {
    const th = (j * pi) / 4,
      k = j % 2 ? r * 0.054 : r * (j % 4 ? 1.22 : 0.86);
    p.push([x + Math.cos(th) * k, y + Math.sin(th) * k]);
  }
  polygon(p);
  pen.fillStyle = "#fcfeff";
  pen.fill();
  pen.restore();
}
// The 3D set is frozen (its clock stopped when the edge was chosen). The ribbon unrolls paper
// over it: everything the strip has swept turns into the instrument's ground, so the paper is
// visibly the ribbon's wake rather than a flash that replaces the world.
const wakeCanvas = document.createElement("canvas"),
  wk = wakeCanvas.getContext("2d");
function paperWake(t, curve, travel) {
  const cover = smooth((t - 0.05) / 0.275);
  if (cover <= 0) return;
  if (wakeCanvas.width !== fx.width || wakeCanvas.height !== fx.height) {
    wakeCanvas.width = fx.width;
    wakeCanvas.height = fx.height;
  }
  wk.setTransform(D, 0, 0, D, 0, 0);
  wk.globalCompositeOperation = "source-over";
  wk.filter = "none";
  wk.clearRect(0, 0, W, H);
  const ground = wk.createLinearGradient(0, 0, W, H);
  ground.addColorStop(0, "#ecedf5");
  ground.addColorStop(0.48, "#f4f4f8");
  ground.addColorStop(1, "#dce3f5");
  wk.fillStyle = ground;
  wk.fillRect(0, 0, W, H);
  wk.globalCompositeOperation = "destination-in";
  const flood = smooth((t - 0.19) / 0.14);
  wk.filter = "blur(" + Math.round(4 + 26 * flood) + "px)";
  wk.lineCap = wk.lineJoin = "round";
  wk.strokeStyle = "#fff";
  // first a band the width of a hand trails the strip, then the band floods the frame
  wk.lineWidth = mix(10, 150, smooth((t - 0.05) / 0.12)) + Math.hypot(W, H) * 2.4 * flood * flood;
  wk.beginPath();
  const { path, lengths } = curve;
  wk.moveTo(...path[0]);
  for (let j = 1; j < path.length && lengths[j - 1] < travel.head; j++)
    wk.lineTo(...pathPoint(curve, Math.min(lengths[j], travel.head)));
  wk.stroke();
  wk.filter = "none";
  pen.drawImage(wakeCanvas, 0, 0, W, H);
}
// Cold, desaturated grade over the paused set: the time-stop is felt before the paper arrives.
function freezeGrade(t) {
  const g = smooth((t - 0.015) / 0.19) * (1 - smooth((t - 0.31) / 0.03));
  if (g <= 0) return;
  pen.save();
  pen.globalCompositeOperation = "saturation";
  pen.globalAlpha = 0.78 * g;
  pen.fillStyle = "#808080";
  pen.fillRect(0, 0, W, H);
  pen.globalCompositeOperation = "multiply";
  pen.globalAlpha = 0.42 * g;
  pen.fillStyle = "#a9badf";
  pen.fillRect(0, 0, W, H);
  pen.globalCompositeOperation = "screen";
  pen.globalAlpha = 0.1 * g;
  pen.fillStyle = "#1a2a66";
  pen.fillRect(0, 0, W, H);
  pen.restore();
}
function celestialPaper(t, tip, curve, travel) {
  const { R, cx, cy } = atlas(),
    a = smooth((t - 0.06) / 0.26);
  pen.save();
  const paperA = t < 0.33 ? smooth((t - 0.2) / 0.13) : 1;
  if (t < 0.33) paperWake(t, curve, travel);
  pen.globalAlpha = paperA;
  const ground = pen.createLinearGradient(0, 0, W, H);
  ground.addColorStop(0, "#ecedf5");
  ground.addColorStop(0.48, "#f4f4f8");
  ground.addColorStop(1, "#dce3f5");
  pen.fillStyle = ground;
  pen.fillRect(0, 0, W, H);
  const sheet = smooth((t - 0.8) / 0.175);
  pen.save();
  pen.globalAlpha *= sheet;
  pen.fillStyle = homeColors.base;
  pen.fillRect(0, 0, W, H);
  pen.restore();
  const home = homeFrame();
  // transit stripe (instrument sketch) fades as the native abyss column takes its place
  pen.save();
  pen.globalAlpha *= 1 - sheet;
  const stripeWidth = R * 0.8,
    stripeEnd = cy + R * 1.16;
  const stripe = pen.createLinearGradient(0, 0, 0, stripeEnd);
  stripe.addColorStop(0, "#1f3052");
  stripe.addColorStop(0.48, "#526998df");
  stripe.addColorStop(1, "#aebbd400");
  pen.fillStyle = stripe;
  pen.fillRect(cx - stripeWidth / 2, 0, stripeWidth, stripeEnd);
  for (const [u, v, k] of seeds) {
    const x = cx + (u - 0.5) * stripeWidth,
      y = v * stripeEnd * 0.8;
    pen.fillStyle = "rgba(246,249,255," + (0.35 + k * 0.6) + ")";
    pen.fillRect(x, y, k > 0.93 ? 1.45 : 0.78, k > 0.93 ? 1.45 : 0.78);
  }
  pen.restore();
  if (sheet > 0) {
    pen.save();
    pen.globalAlpha *= sheet;
    abyssColumn(home, mix(cy, home.cy, sheet));
    homeMarks(home, sheet);
    pen.restore();
  }
  const grid = smooth((t - 0.3) / 0.32);
  pen.globalAlpha = a * grid * (1 - sheet);
  for (const k of [0.6, 1.13, 1.57]) {
    pen.beginPath();
    pen.arc(cx, cy, R * k, 0, TAU);
    pen.strokeStyle = "#586da050";
    pen.lineWidth = 0.65;
    pen.stroke();
  }
  for (let i = 0; i < 84; i++) {
    const th = (i * TAU) / 84,
      x = Math.cos(th),
      y = Math.sin(th);
    line(
      [
        [cx + x * R * 1.13, cy + y * R * 1.13],
        [
          cx + x * (R * 1.13 + (i % 7 ? 2 : 5)),
          cy + y * (R * 1.13 + (i % 7 ? 2 : 5)),
        ],
      ],
      "#5572ac7a",
      0.64,
    );
  }
  for (const [u, v, k, n] of seeds) {
    const x = (u - 0.5) * W,
      y = v * H,
      pt = [cx + x, y];
    if (Math.abs(x) > R * 0.9 && n > 0.54)
      line([pt, [pt[0] + 1.22, pt[1]]], "#6982b293", 0.65);
  }
  line(
    [
      [cx, 0],
      [cx, cy + R * 0.8],
    ],
    "#9baec17a",
    0.7,
  );
  pen.restore();
}

function globe(t, cx, cy, r) {
  if (r < 0.5) return;
  pen.save();
  pen.beginPath();
  pen.arc(cx, cy, r, 0, TAU);
  pen.clip();
  const g = pen.createRadialGradient(
    cx - r * 0.37,
    cy - r * 0.49,
    0,
    cx,
    cy,
    r * 1.09,
  );
  g.addColorStop(0, "#f5f9ff");
  g.addColorStop(0.36, "#b7ccf1");
  g.addColorStop(0.67, "#708ac5");
  g.addColorStop(0.88, "#4f65a6");
  g.addColorStop(1, "#dce7ff");
  pen.fillStyle = g;
  pen.fillRect(cx - r, cy - r, r * 2, r * 2);
  pen.translate(cx, cy);
  pen.rotate(-0.16);
  pen.globalAlpha = smooth((t - 0.38) / 0.17);
  for (let i = 0; i < 15; i++) {
    const ang = (i * pi) / 15 + t * 0.7 - 0.5;
    pen.beginPath();
    pen.ellipse(
      0,
      0,
      Math.max(0.25, r * Math.abs(Math.sin(ang))),
      r,
      0,
      -pi / 2,
      pi / 2,
    );
    pen.strokeStyle = "#f0f6ffb0";
    pen.lineWidth = 0.7;
    pen.stroke();
  }
  for (let j = -4; j <= 4; j++) {
    const dy = r * j * 0.19,
      rx = Math.sqrt(r * r - dy * dy);
    pen.beginPath();
    pen.ellipse(0, dy, rx, rx * 0.16, 0, 0, TAU);
    pen.strokeStyle = "#dfe9ffd1";
    pen.lineWidth = 0.72;
    pen.stroke();
  }
  pen.restore();
}
let pathCache = null,
  chosenAt = 0;
// The first two path stations are the actual two projected endpoints of the selected edge.
// The same moving piece of fabric enters the common flight path and leaves its loops around the core.
function ribbonDistance(t, curve) {
  const initial = curve.lengths[curve.firstEdgeSteps],
    join = curve.lengths[curve.join];
  const departure = smooth((t - 0.045) / 0.275);
  const material = mix(
    initial,
    Math.max(initial, atlas().R * 0.9),
    Math.sin((departure * pi) / 2),
  );
  if (t <= 0.32) {
    const head = mix(initial, join, departure);
    return { head, tail: Math.max(0, head - material) };
  }
  const head = mix(join, curve.length, smooth((t - 0.32) / 0.49));
  const tail = mix(
    Math.max(0, join - material),
    join,
    smooth((t - 0.32) / 0.18),
  );
  return { head, tail: mix(tail, head, smooth((t - 0.735) / 0.185)) };
}
function pathPoint(curve, distance) {
  let lo = 0,
    hi = curve.lengths.length - 1;
  while (hi - lo > 1) {
    const m = (lo + hi) >> 1;
    if (curve.lengths[m] < distance) lo = m;
    else hi = m;
  }
  const a = curve.lengths[lo],
    b = curve.lengths[hi];
  return lerp(
    curve.path[lo],
    curve.path[hi],
    clamp((distance - a) / (b - a || 1)),
  );
}
// Each value is the depth and material roll at a knot in the recorded orbit.
// Roll passes through zero at a fold; silver and cobalt are opposite faces of one strip.
const fabricKnots = [
  [-0.42, 0.4],
  [-0.68, -0.72],
  [0.56, 0.9],
  [0.84, 0.92],
  [-0.56, -0.66],
  [-0.34, -0.79],
  [0.64, -0.34],
  [0.79, 0.86],
  [0.6, 0.98],
  [-0.74, -0.8],
  [-0.64, -0.63],
  [0.28, 0.49],
  [0.66, 0.025],
];
function fabricPose(curve, i, t) {
  const j = curve.join,
    r = atlas().R;
  let z, roll, envelope;
  if (i <= j) {
    const travel = ribbonDistance(t, curve),
      u = clamp(
        (curve.lengths[i] - travel.tail) /
          Math.max(1, travel.head - travel.tail),
      );
    const unfold = smooth((t - 0.041) / 0.142),
      dock = smooth((t - 0.226) / 0.115);
    // A torsion wave travels a material length. Both selvedges cross at its node.
    const turn =
      pi * unfold * (0.33 + 1.39 * u + 0.52 * smooth((t - 0.11) / 0.16));
    roll = mix(Math.sin(turn), fabricKnots[0][1], dock);
    z = mix(0.62 + 0.25 * Math.cos(turn), fabricKnots[0][0], dock);
    envelope = mix(0.137 * (0.83 + 0.17 * Math.sin(pi * u)), 0.096, dock);
  } else {
    const f = (i - j) / 27,
      k = Math.min(fabricKnots.length - 2, Math.floor(f)),
      u = smooth(f - k);
    z = mix(fabricKnots[k][0], fabricKnots[k + 1][0], u);
    roll = mix(fabricKnots[k][1], fabricKnots[k + 1][1], u);
    // The inner circuit is broad; the descending end turns back onto its selvedge.
    const arch = Math.sin(pi * clamp(f / 11.5));
    const innerClearance = smooth((f - 3.7) / 1.2);
    envelope = 0.083 + 0.11 * arch * arch * innerClearance;
  }
  return { z, roll, width: 0.66 + Math.abs(roll) * r * envelope };
}
function paintFabric(t, front, curve, travel) {
  const { path, lengths } = curve,
    { head, tail } = travel,
    r = atlas().R;
  const selvedge = t < 0.04 ? "#f8fbff" : "#e8f3ff";
  const silver = ["#9dacca", "#becee4", "#dce8f6", "#ecf3ff", "#c3d0e9"];
  const cobalt = ["#314b9e", "#466bc2", "#537ace", "#82a7ed", "#9eb9ed"];
  let prev;
  for (let j = 1; j < path.length && lengths[j - 1] < head; j++) {
    if (lengths[j] <= tail) continue;
    const lo = Math.max(tail, lengths[j - 1]),
      hi = Math.min(head, lengths[j]),
      span = lengths[j] - lengths[j - 1];
    if (hi <= lo || span < 0.001) continue;
    const a = lerp(path[j - 1], path[j], (lo - lengths[j - 1]) / span),
      b = lerp(path[j - 1], path[j], (hi - lengths[j - 1]) / span);
    const sa = fabricPose(curve, j - 1, t),
      sb = fabricPose(curve, j, t);
    const dx = b[0] - a[0],
      dy = b[1] - a[1],
      mag = Math.hypot(dx, dy) || 1;
    let nx = -dy / mag,
      ny = dx / mag;
    const from = prev || { nx, ny };
    const at = (p, s, normal, k) => [
      p[0] + s.width * normal.nx * k,
      p[1] + s.width * normal.ny * k,
    ];
    const next = { nx, ny };
    if (sa.z + sb.z >= 0 === front) {
      const faceSide = sa.roll + sb.roll >= 0 ? 1 : -1;
      const strips = faceSide > 0 ? cobalt : silver;
      if (t <= 0.041 && j <= curve.firstEdgeSteps) {
        line([a, b], selvedge, 1.32);
      } else {
        for (let k = 0; k < 5; k++) {
          const v = -1 + k * 0.4,
            h = v + 0.405;
          polygon([
            at(a, sa, from, v),
            at(b, sb, next, v),
            at(b, sb, next, h),
            at(a, sa, from, h),
          ]);
          pen.fillStyle = strips[k];
          pen.fill();
          pen.lineWidth = 0.35;
          pen.strokeStyle = strips[k];
          pen.stroke();
        }
        line(
          [at(a, sa, from, faceSide), at(b, sb, next, faceSide)],
          selvedge,
          0.82,
        );
        if (j <= curve.join && t < 0.33) {
          line(
            [at(a, sa, from, -faceSide), at(b, sb, next, -faceSide)],
            faceSide > 0 ? "#9bb7ff" : "#718bb6",
            0.85,
          );
          if (Math.abs(sb.roll) > 0.26 && j % 2 === 0)
            line(
              [at(a, sa, from, -0.76), at(b, sb, next, 0.75)],
              faceSide > 0 ? "#baceff4a" : "#7287b34a",
              0.48,
            );
        }
        if (Math.abs(sb.roll) > 0.18 && j % 3 === 0) {
          const p = at(b, sb, next, -0.58);
          pen.fillStyle = sb.roll > 0 ? "#d0e4ffab" : "#5e78a693";
          pen.fillRect(p[0], p[1], Math.max(0.55, r * 0.005), 0.64);
        }
      }
    }
    prev = next;
  }
}
function gatherToFabric(t, curve, travel) {
  if (t > 0.18) return;
  const gather = smooth(t / 0.16),
    alpha = 1 - smooth((t - 0.11) / 0.07);
  for (const d of dust) {
    const p = project(d.p),
      q = pathPoint(curve, mix(travel.tail, travel.head, d.k));
    const f = smooth((gather - d.seed * 0.08) / 0.92);
    pen.fillStyle = "rgba(246,249,252," + alpha * (0.24 + 0.6 * f) + ")";
    pen.fillRect(mix(p[0], q[0], f), mix(p[1], q[1], f), 1.25, 1.0);
  }
}

const defocus = document.createElement("canvas"),
  soft = defocus.getContext("2d");
function focusPass(source, clock, transfer) {
  if (reduce) return;
  const wave = (clock - ConverterWorld.lockTime) / 0.95;
  const moving = transfer > 0 && transfer < 0.31,
    propagating = wave > 0 && wave < 1 && !route;
  if (!moving && !propagating) return;
  const w = Math.max(1, Math.round(W * 0.23)),
    h = Math.max(1, Math.round(H * 0.23));
  if (defocus.width !== w || defocus.height !== h) {
    defocus.width = w;
    defocus.height = h;
  }
  soft.globalCompositeOperation = "copy";
  soft.drawImage(source, 0, 0, w, h);
  const pivot = project(origin),
    x = (pivot[0] * w) / W,
    y = (pivot[1] * h) / H;
  let r, mask;
  if (propagating) {
    r = Math.max(2, Math.hypot(w, h) * wave);
    mask = soft.createRadialGradient(x, y, 0, x, y, r + 7);
    mask.addColorStop(0, "transparent");
    mask.addColorStop(Math.max(0, (r - 6) / (r + 7)), "transparent");
    mask.addColorStop(r / (r + 7), "#fff");
    mask.addColorStop(1, "transparent");
  } else {
    r = w * 0.26;
    mask = soft.createRadialGradient(x, y, 0, x, y, r);
    mask.addColorStop(0, "transparent");
    mask.addColorStop(0.42, "transparent");
    mask.addColorStop(1, "white");
  }
  soft.globalCompositeOperation = "destination-in";
  soft.fillStyle = mask;
  soft.fillRect(0, 0, w, h);
  pen.save();
  pen.globalAlpha = propagating
    ? 0.92 * Math.sin(pi * wave)
    : smooth(transfer / 0.1) * 0.84;
  pen.drawImage(defocus, 0, 0, W, H);
  pen.restore();
}
// ---------------------------------------------------------------------------------------------
// Native 此间 hero, mirrored from 软件/.../visual/HomeHero.kt (HomeHeroSpec) and Instruments.kt.
// Units are CSS px == dp. Keep both sides in sync: the last frame here is the first frame there.
const ORBIT_FRACTIONS = [-1, 0, 1, 2, 3, 4].map((n) => (0.4 + 0.3 * 2 ** n) / 5.2);
const HOME_NODES = [
  // ring, angle (deg), gold — same order and values as SoftwareHomePage.kt homeNodes()
  [4, -118, false],
  [5, -38, true],
  [3, 147, false],
  [1, 22, false],
  [2, -155, false],
];
const REST_SPIN = 0.44,
  REST_BINARY = 0.62;
function homeFrame() {
  const inset = params.has("statusInset")
    ? clamp(Number(params.get("statusInset")) || 0, 0, 96)
    : clamp(H * 0.036, 20, 32);
  const top = inset + 64,
    heroH = clamp(W, 300, 430),
    farR = Math.min(W * 0.41, heroH * 0.45),
    core = farR * 0.118;
  return {
    inset,
    top,
    heroH,
    height: heroH,
    cy: top + heroH * 0.5,
    farR,
    outer: farR,
    core,
    colW: core * 2.7,
    left: 22,
  };
}
const nativeGlints = Array.from({ length: 34 }, (_, i) => [
  ((i * 47 + 7) % 101) / 101,
  ((i * 73 + 9) % 97) / 97,
]);
function abyssColumn(home, bottom) {
  const cx = W / 2,
    w = home.colW;
  const g = pen.createLinearGradient(0, 0, 0, bottom);
  g.addColorStop(0, "rgba(10,26,68,.96)");
  g.addColorStop(0.45, "rgba(44,63,134,.72)");
  g.addColorStop(0.78, darkHome ? "rgba(111,147,255,.20)" : "rgba(36,66,214,.20)");
  g.addColorStop(1, "rgba(36,66,214,0)");
  pen.fillStyle = g;
  pen.fillRect(cx - w / 2, 0, w, bottom);
  nativeGlints.forEach(([u, v], i) => {
    const tw = 0.7 + 0.3 * Math.sin(i * 2.3);
    pen.beginPath();
    pen.arc(cx + (u - 0.5) * w * 0.92, v * bottom, i % 7 ? 0.55 : 0.9, 0, TAU);
    pen.fillStyle = "rgba(255,255,255," + 0.75 * (1 - v) * tw + ")";
    pen.fill();
  });
  line(
    [
      [cx, 0],
      [cx, bottom],
    ],
    tone(homeColors.line2Rgb, 0.5),
    0.7,
  );
}
// Faint structure lines, the halftone moon fragment and the margin chart fan.
function homeMarks(home, a) {
  const cy = home.cy;
  pen.save();
  pen.globalAlpha *= a;
  line(
    [
      [0, cy],
      [W, cy],
    ],
    homeColors.faint,
    0.7,
  );
  for (const x of [22, W - 22])
    line(
      [
        [x, home.top],
        [x, home.top + home.heroH],
      ],
      homeColors.faint,
      0.7,
    );
  // halftone moon (Instruments.kt halftoneMoon)
  const mx = W - 44,
    my = home.top + 18,
    mr = 34,
    step = 4.6;
  pen.fillStyle = darkHome ? "rgba(111,147,255,.38)" : "rgba(36,66,214,.38)";
  for (let row = 0, y = my - mr + step / 2; y < my + mr; y += step, row++)
    for (let x = mx - mr + step / 2 + (row % 2 ? step / 2 : 0); x < mx + mr; x += step) {
      const dx = (x - mx) / mr,
        dy = (y - my) / mr,
        d = Math.hypot(dx, dy);
      if (d > 1) continue;
      const lit = clamp(0.62 - (dx * 0.55 + dy * 0.35));
      const k = (0.25 + 0.75 * lit) * (1 - smooth((d - 0.82) / 0.18));
      if (k <= 0.04) continue;
      pen.beginPath();
      pen.arc(x, y, 0.95 * k, 0, TAU);
      pen.fill();
    }
  pen.setLineDash([1, 3]);
  pen.beginPath();
  pen.arc(mx, my, mr, 0, TAU);
  pen.strokeStyle = tone(homeColors.lineRgb, 0.72);
  pen.lineWidth = 0.7;
  pen.stroke();
  pen.setLineDash([]);
  // chart fan at the lower-left margin
  pen.save();
  pen.translate(18, home.top + home.heroH - 8);
  pen.rotate(-0.3);
  const fr = home.farR * 0.55;
  for (let j = 0; j < 18; j++) {
    const th = (j / 17) * pi * 0.5,
      amp = Math.sin(th),
      x = fr * Math.cos(th),
      y = fr * amp;
    pen.beginPath();
    pen.moveTo(x * 0.12, y * 0.12);
    pen.quadraticCurveTo(x * 0.92, -y * 0.44, x, y);
    pen.strokeStyle = darkHome
      ? "rgba(111,147,255," + (0.06 + amp * 0.14) * 0.8 + ")"
      : "rgba(36,66,214," + (0.06 + amp * 0.14) * 0.8 + ")";
    pen.lineWidth = 0.7;
    pen.stroke();
  }
  pen.restore();
  pen.restore();
}
function fourStar(x, y, r, a, glow = true) {
  if (a <= 0 || r <= 0) return;
  pen.save();
  pen.globalAlpha *= a;
  if (glow) softHalo(x, y, r * 1.15, "255,255,255", 0.9);
  const p = [];
  for (let j = 0; j < 8; j++) {
    const th = (j * pi) / 4 - pi / 2,
      k = j % 2 ? r * 0.075 : j % 4 ? r * 0.78 : r * 1.22;
    p.push([x + Math.cos(th) * k, y + Math.sin(th) * k]);
  }
  polygon(p);
  pen.fillStyle = "#fff";
  pen.fill();
  pen.restore();
}
function precession(x, y, r, front, a) {
  pen.save();
  pen.translate(x, y);
  pen.rotate(-0.32);
  pen.beginPath();
  pen.ellipse(0, 0, r * 1.62, r * 0.42, 0, front ? 0 : pi, front ? pi : TAU);
  pen.globalAlpha *= a;
  pen.strokeStyle = tone(homeColors.line2Rgb, front ? 0.85 : 0.35);
  pen.lineWidth = front ? 1.1 : 0.75;
  pen.stroke();
  pen.restore();
}
// Aire's core, a port of Instruments.kt aireCore() at its rest phase.
function homeCore(x, y, r, a, spin = REST_SPIN) {
  if (a <= 0 || r < 0.5) return;
  pen.save();
  pen.globalAlpha *= a;
  softHalo(x, y, r * 3.1, homeColors.glowRgb, darkHome ? 0.3 : 0.42);
  precession(x, y, r, false, 1);
  const body = pen.createRadialGradient(x - r * 0.34, y - r * 0.4, 0, x - r * 0.34, y - r * 0.4, r * 1.55);
  body.addColorStop(0, "#f7faff");
  body.addColorStop(0.3, "#c2d1fa");
  body.addColorStop(0.62, "#6e89da");
  body.addColorStop(0.86, "#2e3f86");
  body.addColorStop(1, "#1e2b63");
  pen.save();
  pen.beginPath();
  pen.arc(x, y, r, 0, TAU);
  pen.fillStyle = body;
  pen.fill();
  pen.clip();
  pen.lineWidth = 0.7;
  for (let j = 0; j < 6; j++) {
    const ph = spin + (j * pi) / 6,
      rx = Math.max(0.01, r * Math.abs(Math.cos(ph)));
    pen.beginPath();
    pen.ellipse(x, y, rx, r, 0, 0, TAU);
    pen.strokeStyle = "rgba(255,255,255," + (Math.sin(ph) > 0 ? 0.52 : 0.2) + ")";
    pen.stroke();
  }
  for (let j = -3; j <= 3; j++) {
    const dy = j * r * 0.27,
      rx = Math.sqrt(Math.max(0, r * r - dy * dy));
    pen.beginPath();
    pen.ellipse(x, y + dy, rx, rx * 0.14, 0, 0, TAU);
    pen.strokeStyle = "rgba(255,255,255,.34)";
    pen.stroke();
  }
  const term = pen.createRadialGradient(x - r * 0.55, y - r * 0.62, 0, x - r * 0.55, y - r * 0.62, r * 2.05);
  term.addColorStop(0, "rgba(10,20,64,0)");
  term.addColorStop(0.55, "rgba(10,20,64,0)");
  term.addColorStop(1, darkHome ? "rgba(10,20,64,.62)" : "rgba(10,20,64,.45)");
  pen.fillStyle = term;
  pen.fillRect(x - r, y - r, r * 2, r * 2);
  const spec = pen.createRadialGradient(x - r * 0.38, y - r * 0.46, 0, x - r * 0.38, y - r * 0.46, r * 0.42);
  spec.addColorStop(0, "rgba(255,255,255,.85)");
  spec.addColorStop(1, "rgba(255,255,255,0)");
  pen.fillStyle = spec;
  pen.beginPath();
  pen.ellipse(x - r * 0.38, y - r * 0.49, r * 0.4, r * 0.31, 0, 0, TAU);
  pen.fill();
  pen.restore();
  const rim = pen.createRadialGradient(x, y, 0, x, y, r * 1.03);
  rim.addColorStop(0.8, "rgba(255,255,255,0)");
  rim.addColorStop(0.94, "rgba(255,255,255,.55)");
  rim.addColorStop(1, "rgba(255,255,255,0)");
  pen.fillStyle = rim;
  pen.beginPath();
  pen.arc(x, y, r * 1.03, 0, TAU);
  pen.fill();
  pen.lineWidth = 0.8;
  pen.beginPath();
  pen.arc(x, y, r * 1.04, (200 * pi) / 180, (280 * pi) / 180);
  pen.strokeStyle = "rgba(255,159,134,.35)";
  pen.stroke();
  pen.beginPath();
  pen.arc(x, y, r * 1.04, (20 * pi) / 180, (100 * pi) / 180);
  pen.strokeStyle = "rgba(127,160,255,.55)";
  pen.stroke();
  precession(x, y, r, true, 1);
  fourStar(x, y, r * 0.74, 1);
  pen.restore();
}
function binaryStar(x, y, core, front, a) {
  const ax = core * 1.84,
    by = core * 0.71;
  for (const s of [1, -1]) {
    const px = x + Math.cos(REST_BINARY) * ax * s,
      py = y + Math.sin(REST_BINARY) * by * s;
    if (py - y >= 0 !== front) continue;
    const mine = s > 0,
      c = mine ? homeColors.accent : homeColors.gold;
    pen.save();
    pen.globalAlpha *= a;
    softHalo(px, py, mine ? 9 : 7, mine ? (darkHome ? "111,147,255" : "36,66,214") : darkHome ? "201,171,108" : "184,153,90", 0.35);
    pen.beginPath();
    pen.arc(px, py, mine ? 3.6 : 2.6, 0, TAU);
    pen.fillStyle = c;
    pen.fill();
    pen.beginPath();
    pen.arc(px - 0.8, py - 0.8, 0.9, 0, TAU);
    pen.fillStyle = "rgba(255,255,255,.8)";
    pen.fill();
    pen.restore();
  }
}
function orbitAssembly(t, home, settle, cy) {
  const { cx, R } = atlas(),
    growth = smooth((t - 0.6) / 0.24);
  if (!growth) return;
  pen.save();
  const far = mix(R * 1.08, home.farR, settle);
  ORBIT_FRACTIONS.forEach((f, i) => {
    if (!i) return;
    const u = smooth((growth - (5 - i) * 0.07) / (1 - (5 - i) * 0.07)),
      r = far * f,
      outer = i === 5;
    if (u <= 0) return;
    pen.beginPath();
    pen.arc(cx, cy, r, -pi * 0.5, -pi * 0.5 + TAU * u);
    pen.setLineDash(i === 2 && settle > 0.5 ? [2, 5] : []);
    pen.strokeStyle = outer
      ? tone(homeColors.line2Rgb, 0.62)
      : tone(homeColors.lineRgb, i === 2 ? 0.9 : 0.66);
    pen.globalAlpha = 1;
    pen.lineWidth = outer ? 1.15 : 0.75;
    pen.lineCap = "round";
    pen.stroke();
  });
  pen.setLineDash([]);
  if (settle) {
    pen.globalAlpha = settle;
    for (let i = 0; i < 60; i++) {
      const a = (TAU * i) / 60,
        x = Math.cos(a),
        y = Math.sin(a),
        r = far + 2,
        l = i % 5 ? 1.8 : 5;
      line(
        [
          [cx + x * r, cy + y * r],
          [cx + x * (r + l), cy + y * (r + l)],
        ],
        tone(homeColors.line2Rgb, i % 5 ? 0.55 : 0.9),
        0.7,
      );
    }
    pen.globalAlpha = settle;
    for (const [ring, deg, gold] of HOME_NODES) {
      const a = (deg * pi) / 180,
        r = far * ORBIT_FRACTIONS[ring],
        x = cx + Math.cos(a) * r,
        y = cy + Math.sin(a) * r;
      pen.beginPath();
      pen.arc(x, y, 4.6, 0, TAU);
      pen.fillStyle = homeColors.paper;
      pen.fill();
      pen.strokeStyle = gold ? homeColors.gold : homeColors.accent;
      pen.globalAlpha = settle * 0.75;
      pen.lineWidth = 0.8;
      pen.stroke();
      pen.globalAlpha = settle;
      pen.beginPath();
      pen.arc(x, y, 4.6 * 0.42, 0, TAU);
      pen.fillStyle = gold ? homeColors.gold : homeColors.accent;
      pen.fill();
    }
    binaryStar(cx, cy, home.core, false, settle);
    pen.globalAlpha = settle;
    pen.beginPath();
    pen.ellipse(cx, cy, home.core * 1.84, home.core * 0.71, 0, 0, TAU);
    pen.strokeStyle = tone(homeColors.line2Rgb, 0.5);
    pen.lineWidth = 0.75;
    pen.stroke();
  }
  pen.restore();
}
function homeFurniture(a, home) {
  pen.save();
  pen.globalAlpha = a;
  pen.translate(0, (1 - a) * 6);
  pen.fillStyle = homeColors.ink;
  pen.textBaseline = "alphabetic";
  pen.font = '500 34px "Noto Serif CJK SC","Noto Serif SC",serif';
  pen.textAlign = "left";
  pen.fillText("此间", 22, home.inset + 44);
  pen.textAlign = "right";
  pen.fillStyle = homeColors.accent;
  pen.font = "21.8px cursive";
  pen.fillText("Here & Now", W - 22, home.inset + 32);
  pen.fillStyle = darkHome ? "rgba(228,233,246,.42)" : "rgba(12,20,48,.40)";
  pen.font = '9px "JetBrains Mono",monospace';
  if ("letterSpacing" in pen) pen.letterSpacing = "0.9px";
  pen.fillText(shortDate, W - 22, home.inset + 48);
  if ("letterSpacing" in pen) pen.letterSpacing = "0px";
  // chat capsule standing on the horizon (Timeline.kt HorizonDock)
  const top = H - 12 - 52,
    left = 16,
    right = W - 16,
    mid = top + 26;
  pen.save();
  pen.shadowColor = "rgba(18,34,90,.28)";
  pen.shadowBlur = 18;
  pen.shadowOffsetY = 6;
  pen.beginPath();
  pen.roundRect(left, top, right - left, 52, 26);
  pen.fillStyle = darkHome ? "rgba(22,32,58,.63)" : "rgba(255,255,255,.94)";
  pen.fill();
  pen.restore();
  pen.strokeStyle = homeColors.line;
  pen.lineWidth = 0.75;
  pen.stroke();
  homeCore(left + 16 + 9, mid, 18 * 0.36, 0.9);
  pen.fillStyle = homeColors.ink2;
  pen.font = '15px "Noto Serif CJK SC","Noto Serif SC",serif';
  pen.textAlign = "left";
  pen.fillText("对 Aire 说…", left + 16 + 18 + 11, mid + 5);
  pen.strokeStyle = homeColors.accent;
  pen.lineWidth = 1.25;
  pen.lineCap = "round";
  const ax = right - 16 - 16;
  line(
    [
      [ax + 3.8, mid + 4.2],
      [ax + 12.2, mid - 4.2],
    ],
    homeColors.accent,
    1.25,
  );
  line(
    [
      [ax + 6.1, mid - 4.2],
      [ax + 12.2, mid - 4.2],
      [ax + 12.2, mid + 1.9],
    ],
    homeColors.accent,
    1.25,
  );
  pen.restore();
}

// The ground of 此间 (Instruments.kt horizon()). The ribbon's head becomes its apex star.
function horizon(t) {
  const a = smooth((t - 0.824) / 0.146);
  if (a <= 0) return;
  const cx = W / 2,
    apex = H - 104,
    cy = horizonY(cx),
    w = (W * 0.5 + 1) * a;
  const pts = Array.from({ length: 81 }, (_, i) => {
    const x = cx - w + (2 * w * i) / 80;
    return [x, horizonY(x)];
  });
  pen.save();
  polygon([...pts, [cx + w, H], [cx - w, H]]);
  pen.clip();
  pen.fillStyle = homeColors.base;
  pen.fillRect(0, apex, W, H - apex);
  const g = pen.createLinearGradient(0, apex, 0, apex + 144);
  g.addColorStop(0, homeColors.ground);
  g.addColorStop(1, "rgba(0,0,0,0)");
  pen.fillStyle = g;
  pen.fillRect(0, apex, W, H - apex);
  for (let j = -14; j <= 14; j++)
    line(
      [
        [cx, cy],
        [cx + j * W * 0.15, apex + 144 * 1.9],
      ],
      tone(homeColors.lineRgb, 0.55),
      0.65,
    );
  let spacing = 4;
  for (let k = 0; k < 7; k++) {
    line(
      pts.map(([x, y]) => [x, y + spacing]),
      tone(homeColors.lineRgb, 0.62 - k * 0.06),
      0.65,
    );
    spacing *= 1.62;
  }
  pen.restore();
  line(pts, tone(homeColors.line2Rgb, 0.95), 1.1);
  softHalo(cx, cy, 30, homeColors.glowRgb, 1);
  fourStar(cx, cy, 7, 1);
}

function chartMarks(t) {
  const { cx, cy, R } = atlas(),
    a = smooth((t - 0.37) / 0.31);
  if (!a) return;
  pen.save();
  pen.globalAlpha *= a;
  for (const [u, v, r, turn] of [
    [-0.85, -1.32, 0.48, 0.16],
    [0.95, -1.12, 0.55, 2.9],
    [-1.04, 1.06, 0.51, 2.6],
    [0.85, 2.36, 0.72, 4.7],
  ]) {
    pen.save();
    pen.translate(cx + u * R, cy + v * R);
    pen.rotate(turn);
    const radius = r * R;
    for (let j = 0; j < 23; j++) {
      const theta = (j / 22) * pi * 0.5,
        amp = Math.sin(theta),
        x = radius * Math.cos(theta),
        y = radius * amp;
      pen.beginPath();
      pen.moveTo(x * 0.12, y * 0.12);
      pen.quadraticCurveTo(x * 0.92, -y * 0.44, x, y);
      pen.strokeStyle = "rgba(72,101,182," + (0.12 + amp * 0.23) + ")";
      pen.lineWidth = 0.78;
      pen.stroke();
    }
    pen.restore();
  }
  for (const [u, v, rr] of [
    [-0.79, 0.76, 0.025],
    [1.02, -0.69, 0.047],
    [0.66, 1.25, 0.018],
    [-1.11, -0.43, 0.035],
  ]) {
    const x = cx + u * R,
      y = cy + v * R,
      r = R * rr,
      g = pen.createRadialGradient(x - r * 0.4, y - r * 0.4, 0, x, y, r);
    g.addColorStop(0, "#fbfdff");
    g.addColorStop(0.54, "#7c96c9");
    g.addColorStop(1, "#344b85");
    pen.fillStyle = g;
    pen.beginPath();
    pen.arc(x, y, r, 0, TAU);
    pen.fill();
  }
  pen.restore();
}

const ribbonLayer = document.createElement("canvas"),
  ribbonPen = ribbonLayer.getContext("2d");
function software(t) {
  const { cx, cy, R } = atlas(),
    curve = pathCache || (pathCache = flightPath()),
    travel = ribbonDistance(t, curve);
  const tip = pathPoint(curve, travel.head),
    settle = smooth((t - 0.8) / 0.175),
    home = homeFrame();
  const coreY = mix(cy, home.cy, settle),
    radius = mix(R * 0.39, home.core, settle) * smooth((t - 0.24) / 0.18);
  freezeGrade(t);
  celestialPaper(t, tip, curve, travel);
  gatherToFabric(t, curve, travel);
  pen.save();
  pen.globalAlpha = 1 - settle;
  if (settle < 1) chartMarks(t);
  pen.restore();
  orbitAssembly(t, home, settle, coreY);
  paintFabric(t, false, curve, travel);
  pen.save();
  pen.globalAlpha = 1 - settle;
  globe(t, cx, coreY, radius);
  star(cx, coreY, R * 0.43, smooth((t - 0.43) / 0.17));
  pen.restore();
  homeCore(cx, coreY, radius, settle);
  // Front of the strip: drawn to a layer so it can cast a soft shadow on the paper below.
  if (ribbonLayer.width !== fx.width || ribbonLayer.height !== fx.height) {
    ribbonLayer.width = fx.width;
    ribbonLayer.height = fx.height;
  }
  const main = pen;
  ribbonPen.setTransform(D, 0, 0, D, 0, 0);
  ribbonPen.clearRect(0, 0, W, H);
  pen = ribbonPen;
  paintFabric(t, true, curve, travel);
  pen = main;
  const lift = smooth((t - 0.12) / 0.2) * (1 - smooth((t - 0.86) / 0.08));
  if (lift > 0 && !reduce) {
    pen.save();
    pen.filter = "blur(7px) brightness(0)";
    pen.globalAlpha = 0.17 * lift;
    pen.drawImage(ribbonLayer, 5, 10, W, H);
    pen.restore();
  }
  pen.drawImage(ribbonLayer, 0, 0, W, H);
  binaryStar(cx, coreY, home.core, true, settle);
  const { path, lengths } = curve,
    head = travel.head;
  const finalStart = path.length - 28;
  if (head >= lengths[finalStart]) {
    const i = lengths.findIndex((s, j) => j > finalStart && s >= head);
    const at =
      i < 0
        ? path.at(-1)
        : lerp(
            path[i - 1],
            path[i],
            clamp((head - lengths[i - 1]) / (lengths[i] - lengths[i - 1] || 1)),
          );
    fourStar(at[0], at[1], 7, 1);
  }
  horizon(t);
  const landing = smooth((t - 0.886) / 0.114);
  if (landing) homeFurniture(landing, home);
}
function notifyHost(destination) {
  if (nativeHost) location.assign("/enter/" + destination);
}
function routeEnabled(which) {
  return (which === "point" && allowPoint) ||
    (which === "line" && allowLine) ||
    (which === "face" && allowFace);
}
function begin(which, id) {
  if (phase !== "inspect" || !routeEnabled(which)) return;
  chosen = id ?? 4;
  if (which === "line") chosenEdge = id ?? 4;
  if (which === "face") chosenFace = id ?? drawn[0]?.i ?? 0;
  route = which;
  phase = "enter";
  entry = performance.now();
  edgeScrub = 0;
  pathCache = which === "line" ? flightPath() : null;
  chosenAt = age;
  if (which === "face") {
    shot = document.createElement("canvas");
    shot.width = fx.width;
    shot.height = fx.height;
    shot.getContext("2d").drawImage(fx, 0, 0);
    notifyHost("face");
  }
  pointers.clear();
  drag = null;
  wake();
}
function returnToObject() {
  if (phase !== "enter" && phase !== "landing") return;
  const world = route === "face";
  phase = "inspect";
  route = "";
  shot = null;
  worldYaw = worldPitch = 0;
  drag = null;
  pointers.clear();
  edgeScrub = 0;
  announce.textContent = "转换器";
  if (world) {
    // The host can deliver the next gesture immediately. Restore the camera and
    // projected hit geometry together before exposing the returned object.
    cancelAnimationFrame(raf);
    frame(performance.now());
    notifyHost("back");
  } else wake();
}
function activateFace() {
  begin("face", drawn[0]?.i ?? 0);
}
function frame(ms) {
  raf = 0;
  if (phase === "loading") return;
  age = Math.max(0, (ms - start) / 1000);
  if (phase === "birth" && (reduce || age >= ConverterWorld.lockTime)) {
    phase = "inspect";
    announce.textContent = "转换器已凝实";
  }
  const t =
    phase === "enter"
      ? clamp(
          (ms - entry) /
            (reduce
              ? 170
              : route === "line"
                ? 5700
                : route === "face"
                  ? 1450
                  : 920),
        )
      : phase === "landing"
        ? 1
        : 0;
  const a = reduce
    ? ConverterWorld.settledTime
    : Math.min(route === "line" ? chosenAt : age, ConverterWorld.settledTime);
  const clock = a;
  const world = route === "face" ? smooth(t) : 0;
  if (!(route === "line" && t >= 0.33)) {
    const faceFill = smooth((a - 2.98) / (ConverterWorld.lockTime - 2.98));
    const solid =
      ConverterWorld.opacity *
      faceFill *
      (1 - world) *
      (route === "line" ? 1 - smooth(t / 0.175) : 1) *
      (1 - edgeScrub * 0.32);
    const ghost =
      smooth((a - 0.2) / 0.73) *
      (1 - 0.2 * faceFill) *
      (1 - world) *
      (route === "line" ? 1 - smooth(t / 0.22) : 1);
    const frame3d = ConverterWorld.draw(stage, {
      w: W,
      h: H,
      d: D,
      inspectView,
      azimuth: yaw + 0.53 + worldYaw * world,
      elevation: pitch - 0.44 + worldPitch * world,
      clock,
      environment: route === "face" && !reduce && t >= 1
        ? -Math.max(.00001, (ms-entry)/1000 - 1.45) : clock,
      world,
      solid,
      ghost,
      point: route === "point",
    });
    pen.drawImage(frame3d, 0, 0, W, H);
    if (fx.style.visibility) fx.style.removeProperty("visibility");
    focusPass(frame3d, a, route === "line" ? t : 0);
    setVisibleFaces();
    if (!reduce && !route) formation(a);
    hintPass();
  }
  if (edgeScrub)
    line(
      E[chosenEdge].map((i) => project(V[i])),
      "#fcfdff",
      1.5 + edgeScrub * 1.7,
    );
  if (route === "line") software(t);
  if (route === "point") {
    const [x, y] = project(V[chosen]);
    halo(x, y, 1 + cm() * 0.45 * Math.sin(pi * t), "#fff1d2ba");
    pen.fillStyle = "rgba(220,235,242," + smooth((t - 0.46) / 0.54) + ")";
    pen.fillRect(0, 0, W, H);
  }
  if (route === "face" && shot && t < 1) {
    const face = F[chosenFace].map((i) => project(V[i])),
      c = face.reduce(
        (a, b) => [a[0] + b[0] / face.length, a[1] + b[1] / face.length],
        [0, 0],
      );
    const fac = 1 + ((smooth(t) * Math.max(W, H)) / S) * 2.4,
      outline = face.map(([x, y]) => [
        mix(c[0], W / 2, world) + (x - c[0]) * fac,
        mix(c[1], H * 0.48, world) + (y - c[1]) * fac,
      ]);
    pen.save();
    pen.beginPath();
    pen.rect(0, 0, W, H);
    pen.moveTo(...outline[0]);
    outline.slice(1).forEach((q) => pen.lineTo(...q));
    pen.closePath();
    pen.clip("evenodd");
    pen.drawImage(shot, 0, 0, W, H);
    pen.restore();
  }
  if (phase === "enter" && t >= 1) {
    phase = "landing";
    announce.textContent =
      route === "face"
        ? "设定世界，长按返回"
        : route === "line"
          ? "此间"
          : "InfoOS 锁屏";
    if (route !== "face") notifyHost(route);
  }
  if (
    phase === "birth" ||
    (phase === "inspect" && !reduce && age < ConverterWorld.settledTime) ||
    hintActive() ||
    (phase === "inspect" && !touched && !reduce && age < ConverterWorld.settledTime + HINT_START + 0.1) ||
    phase === "enter" ||
    (phase === "landing" && route === "face" && !reduce)
  )
    wake();
}
// Affordance hints. The opening has no buttons, so the object itself teaches its three verbs once
// the scene is still: the tip lights like a small point lamp (InfoOS), light runs along one
// visible edge (Infoset), a face catches a sheen (设定). Two cycles at most, never after the
// user has touched anything, never with reduced motion.
const HINT_START = 0.9,
  HINT_CYCLE = 4.6,
  HINT_CYCLES = 2;
let touched = false;
function hintActive() {
  if (touched || reduce || route || phase !== "inspect") return false;
  const h = age - ConverterWorld.settledTime - HINT_START;
  return h >= 0 && h < HINT_CYCLE * HINT_CYCLES;
}
function hintPass() {
  if (!hintActive()) return;
  const h = (age - ConverterWorld.settledTime - HINT_START) % HINT_CYCLE;
  const fade = 1 - 0.35 * Math.floor((age - ConverterWorld.settledTime - HINT_START) / HINT_CYCLE);
  const pts = V.map(project);
  // 1 · point: warm pulse at the tip
  const tipA = Math.sin(pi * clamp(h / 1.1)) * fade;
  if (allowPoint && tipA > 0.01) {
    const [x, y] = pts[4];
    softHalo(x, y, 10 + 16 * tipA, "255,241,210", 0.55 * tipA);
    softHalo(x, y, 3 + 3 * tipA, "255,255,255", 0.9 * tipA);
  }
  // 2 · line: a bead of light runs along the most visible edge from the tip
  const u = clamp((h - 1.25) / 1.25);
  if (allowLine && u > 0 && u < 1) {
    const visible = new Set(drawn.flatMap((f) => F[f.i]));
    const edge =
      [4, 5, 6, 7].map((i) => E[i]).find(([a, b]) => visible.has(a) && visible.has(b)) || E[4];
    const A = pts[edge[1]],
      B = pts[edge[0]];
    const head = smooth(u),
      tail = smooth(u - 0.22);
    const env = Math.sin(pi * u) * fade;
    line([lerp(A, B, tail), lerp(A, B, head)], "rgba(236,244,255," + 0.9 * env + ")", 1.6);
    const at = lerp(A, B, head);
    softHalo(at[0], at[1], 7, "200,218,255", 0.8 * env);
  }
  // 3 · face: a sheen sweeps across one visible face
  const v = clamp((h - 2.75) / 1.3);
  if (allowFace && v > 0 && v < 1 && drawn.length) {
    const face = drawn.reduce((m, f) => (polyArea(f.p) > polyArea(m.p) ? f : m), drawn[0]);
    pen.save();
    polygon(face.p);
    pen.clip();
    const xs = face.p.map((q) => q[0]),
      x0 = Math.min(...xs),
      x1 = Math.max(...xs),
      sx = mix(x0 - 20, x1 + 20, smooth(v));
    const g = pen.createLinearGradient(sx - 18, 0, sx + 18, 0);
    const env = Math.sin(pi * v) * fade;
    g.addColorStop(0, "rgba(255,255,255,0)");
    g.addColorStop(0.5, "rgba(255,255,255," + 0.42 * env + ")");
    g.addColorStop(1, "rgba(255,255,255,0)");
    pen.fillStyle = g;
    pen.fillRect(x0 - 40, 0, x1 - x0 + 80, H);
    pen.restore();
  }
}
function polyArea(p) {
  let a = 0;
  for (let i = 0; i < p.length; i++) {
    const [x1, y1] = p[i],
      [x2, y2] = p[(i + 1) % p.length];
    a += x1 * y2 - x2 * y1;
  }
  return Math.abs(a / 2);
}
function wake() {
  if (!raf && !document.hidden) raf = requestAnimationFrame(frame);
}
const pointers = new Map();
let drag = null,
  lastTap = null,
  hold = 0;
// The image coordinate beneath the starting midpoint follows the fingers.
function pinchStart() {
  const [a, b] = [...pointers.values()];
  const view = inspectView;
  drag = {
    pinch: true, length: Math.max(1, dist(a,b)), zoom: view.zoom,
    anchorX: view.left + (a[0]+b[0]) / (2*W*view.zoom),
    anchorY: view.top + (a[1]+b[1]) / (2*H*view.zoom),
  };
  lastTap = null;
  edgeScrub = 0;
  wake();
}
function contactDown(e) {
  touched = true;
  if (phase === "landing") {
    hold = setTimeout(returnToObject, 650);
    drag = { world: true, x: e.clientX, y: e.clientY };
    return;
  }
  if (phase !== "inspect" && phase !== "birth") return;
  const p = [e.clientX, e.clientY];
  pointers.set(e.pointerId, p);
  if (pointers.size >= 2) {
    if (pointers.size === 2) pinchStart();
    return;
  }
  if (phase === "birth") return;
  drag = { start: p, prev: p, geo: nearGeometry(...p), type: "" };
}
function contactMove(e) {
  if (!drag) return;
  const p = [e.clientX, e.clientY];
  if (drag.world) {
    if (Math.hypot(p[0] - drag.x, p[1] - drag.y) > 4) {
      clearTimeout(hold);
      worldYaw += (p[0] - drag.x) * 0.009;
      worldPitch = clamp(worldPitch + (p[1] - drag.y) * 0.005, -0.15, 1.16);
      drag.x = p[0];
      drag.y = p[1];
      wake();
    }
    return;
  }
  if (!pointers.has(e.pointerId)) return;
  pointers.set(e.pointerId, p);
  if (drag.pinch) {
    const [a, b] = [...pointers.values()];
    if (a && b) {
      const zoom = clamp(drag.zoom * dist(a,b) / drag.length, 1, 5);
      const limit = 1 - 1/zoom;
      inspectView.zoom = zoom;
      inspectView.left = clamp(drag.anchorX - (a[0]+b[0])/(2*W*zoom), 0, limit);
      inspectView.top = clamp(drag.anchorY - (a[1]+b[1])/(2*H*zoom), 0, limit);
      wake();
    }
    return;
  }
  const dx = p[0] - drag.start[0],
    dy = p[1] - drag.start[1],
    len = Math.hypot(dx, dy),
    edge = drag.geo.edge;
  if (!drag.type && len > 5) {
    lastTap = null;
    drag.type =
      allowLine && edge && Math.abs(dx * edge.ax + dy * edge.ay) > len * 0.83
        ? "edge"
        : "orbit";
  }
  if (drag.type === "edge") {
    const v = dx * edge.ax + dy * edge.ay;
    slideForward = v >= 0;
    chosenEdge = edge.i;
    edgeScrub = clamp(Math.abs(v) / clamp(S * 0.7, 18, 43));
    if (edgeScrub === 1) begin("line", edge.i);
  } else if (drag.type === "orbit") {
    yaw += (p[0] - drag.prev[0]) * 0.008;
    pitch = clamp(pitch + (p[1] - drag.prev[1]) * 0.008, -0.2, 1.47);
    drag.prev = p;
  }
  wake();
}
function contactUp(e) {
  clearTimeout(hold);
  if (drag?.pinch) {
    if (!pointers.delete(e.pointerId)) return;
    if (pointers.size >= 2) pinchStart();
    else {
      const next = pointers.values().next().value;
      // A remaining finger can orbit immediately. Its lift is never a tap.
      drag = next && phase === "inspect"
        ? { start:next, prev:next, geo:{}, type:"orbit" } : null;
    }
    return;
  }
  // Android can coalesce the last moves. The release carries the actual end
  // position, including the final distance along the edge selected on down.
  if (phase === "inspect" && pointers.has(e.pointerId) && drag?.geo?.edge &&
      !drag.pinch && (!drag.type || drag.type === "edge")) {
    contactMove(e);
  }
  pointers.delete(e.pointerId);
  if (phase === "inspect" && drag && !drag.type && !drag.pinch && !drag.world) {
    const { vertex, face } = drag.geo,
      ms = e.timeStamp,
      p = [e.clientX, e.clientY];
    if (vertex !== null && allowPoint) begin("point", vertex);
    else if (face !== undefined && allowFace) {
      if (
        lastTap &&
        ms - lastTap.ms < 420 &&
        lastTap.face === face &&
        dist(lastTap.p, p) < 24
      ) {
        begin("face", face);
        lastTap = null;
      } else lastTap = { face, p, ms };
    }
  }
  drag = null;
  if (edgeScrub) {
    edgeScrub = 0;
    wake();
  }
}
function cancelContacts() {
  clearTimeout(hold);
  drag = null;
  pointers.clear();
  lastTap = null;
  edgeScrub = 0;
  wake();
}
// Listen to a single event family. Android can dispatch both pointer and
// touch events for one contact; counting both makes an edge drag a pinch.
const sceneInput = nativeHost ? document : fx;
const isSceneTarget = (target) =>
  [fx, document.body, document.documentElement].includes(target) &&
  !document.querySelector("dialog[open]");
if (window.PointerEvent) {
  sceneInput.addEventListener("pointerdown", (event) => {
    if (!isSceneTarget(event.target)) return;
    if (event.target.hasPointerCapture && !event.target.hasPointerCapture(event.pointerId))
      event.target.setPointerCapture(event.pointerId);
    contactDown(event);
  });
  sceneInput.addEventListener("pointermove", contactMove);
  sceneInput.addEventListener("pointerup", contactUp);
  sceneInput.addEventListener("pointercancel", cancelContacts);
} else {
  for (const [type, handle] of [["touchstart", contactDown], ["touchmove", contactMove], ["touchend", contactUp]]) {
    sceneInput.addEventListener(type, (event) => {
      if (!isSceneTarget(event.target)) return;
      event.preventDefault();
      for (const touch of event.changedTouches) {
        handle({ pointerId: touch.identifier, clientX: touch.clientX, clientY: touch.clientY, timeStamp: event.timeStamp });
      }
    }, { passive: false });
  }
  sceneInput.addEventListener("touchcancel", cancelContacts);
}
fx.oncontextmenu = (e) => e.preventDefault();
addEventListener("keydown", (e) => {
  touched = true;
  if (e.key === "Escape") {
    returnToObject();
    return;
  }
  if (e.key === "p") begin("point", 4);
  if (e.key === "l") begin("line", 4);
  if (e.key === "f") activateFace();
  if (phase === "inspect" && e.key.startsWith("Arrow")) {
    e.preventDefault();
    if (e.key === "ArrowDown") pitch = clamp(pitch + 0.13, -0.2, 1.47);
    if (e.key === "ArrowUp") pitch = clamp(pitch - 0.13, -0.2, 1.47);
    if (e.key === "ArrowLeft") yaw -= 0.16;
    if (e.key === "ArrowRight") yaw += 0.16;
    wake();
  }
});
addEventListener("resize", () => {
  pathCache = null;
  resize();
});
let hiddenAt = null;
addEventListener("visibilitychange", () => {
  if (document.hidden) {
    hiddenAt = performance.now();
    if (raf) cancelAnimationFrame(raf);
    raf = 0;
    clearTimeout(hold);
    lastTap = null;
    drag = null;
    pointers.clear();
    edgeScrub = 0;
  } else {
    if (hiddenAt !== null) {
      const gap = performance.now() - hiddenAt;
      if (phase === "birth" || phase === "inspect") start += gap;
      if (phase === "enter" || phase === "landing") entry += gap;
      hiddenAt = null;
    }
    wake();
  }
});
async function loadGift() {
  const id = ++loadId;
  ConverterWorld.invalidate();
  try {
    let plate;
    if (ConverterWorld.needsPlate(place)) {
      plate = new Image();
      plate.src = window.INFOSET_PREVIEW_PLATES?.[place] || "scenes/" + place + ".webp";
      await plate.decode();
      if (id !== loadId) return;
    }
    const next = await ConverterWorld.load(gift, plate);
    if (!next || id !== loadId) return;
    stage = next;
    ConverterWorld.resize(stage, W, H, D);
    start = performance.now();
    if (params.get("entry") === "world") {
      route = "face";
      phase = "landing";
      start -= ConverterWorld.settledTime * 1000;
      announce.textContent = "设定世界，长按返回";
    } else {
      phase = "birth";
    }
    wake();
  } catch (error) {
    if (id !== loadId) return;
    console.error("Converter scene unavailable", error);
    announce.textContent = "三维场景载入失败";
    if (nativeHost) {
      if (allowLine) notifyHost("line");
      else if (allowPoint) notifyHost("point");
    }
  }
}

addEventListener("pagehide", event => {
  if (event.persisted) return;
  ++loadId;
  cancelAnimationFrame(raf);
  clearTimeout(hold);
  stage = null;
  ConverterWorld.release();
});

// Retain the existing hidden fitting room and host API. Normal opens go straight to the gift.
function changeGift(next) {
  if (!next) return;
  const scene = published(next.scene) ? next.scene : place;
  if (next.weather && next.timeOfDay && !matchingEnvironment(scene, next.weather, next.timeOfDay)) return;
  const current = fitEnvironment(scene, gift.weather, gift.timeOfDay);
  const env = matchingEnvironment(scene, next.weather, next.timeOfDay) ||
    (next.weather ? editEnvironment(scene, current, "weather", next.weather) : editEnvironment(scene, current, "timeOfDay", next.timeOfDay));
  clearTimeout(hold);
  touched = false;
  gift = { scene, ...env };
  place = scene;
  route = "";
  phase = "loading";
  pathCache = null;
  drawn = [];
  drag = null;
  shot = null;
  lastTap = null;
  yaw = -0.53;
  pitch = 0.44;
  Object.assign(inspectView, {zoom:1, left:0, top:0});
  worldYaw = worldPitch = edgeScrub = 0;
  pointers.clear();
  void loadGift();
}
window.InfoSETGift = Object.freeze({
  get current() {
    return { ...gift };
  },
  ...(!nativeHost && { choose: chooseGift, open: changeGift }),
});
function openStudio() {
  if (document.querySelector("dialog")) return;
  const dialog = document.createElement("dialog"),
    form = document.createElement("form");
  dialog.setAttribute("aria-label", "回家礼试配");
  dialog.append(form);
  for (const [key, label, items] of [
    ["scene", "地点", places],
    ["weather", "天气", weatherNames],
    ["timeOfDay", "时段", timeNames],
  ]) {
    const row = document.createElement("label"),
      select = document.createElement("select");
    row.textContent = label;
    select.name = key;
    for (const [id, caption] of Object.entries(items))
      select.add(
        new Option(
          Array.isArray(caption) ? caption[0] : caption,
          id,
          false,
          id === gift[key],
        ),
      );
    row.append(select);
    form.append(row);
  }
  const fields = form.elements;
  const output = document.createElement("output");
  const refresh = env => {
    fields.weather.value = env.weather;
    fields.timeOfDay.value = env.timeOfDay;
    for (const [key, labels, other, otherLabels] of [
      ["weather", weatherNames, "timeOfDay", timeNames], ["timeOfDay", timeNames, "weather", weatherNames],
    ]) {
      fields[key].replaceChildren();
      for (const id of Object.keys(labels).filter(id => mapEnvironments[fields.scene.value].some(e => e[key] === id))) {
        const option = new Option(labels[id], id, false, id === env[key]);
        fields[key].add(option);
        const next = editEnvironment(fields.scene.value, env, key, option.value);
        option.text = labels[option.value] + (env[other] === next[other] ? "" : " · 同时切到" + otherLabels[next[other]]);
      }
    }
    output.textContent = ["scene", "weather", "timeOfDay"].map(key => key + "=" + fields[key].value).join(" · ");
  };
  let selected = fitEnvironment(gift.scene, gift.weather, gift.timeOfDay);
  form.onchange = e => {
    const key = e.target.name;
    if (key === "scene") selected = fitEnvironment(fields.scene.value, selected.weather, selected.timeOfDay);
    else if (key === "weather" || key === "timeOfDay") selected = editEnvironment(fields.scene.value, selected, key, e.target.value);
    refresh(selected);
  };
  const randomize = document.createElement("button");
  randomize.type = "button";
  randomize.textContent = "随机天气与时段";
  randomize.onclick = () => { selected = pick(mapEnvironments[fields.scene.value]); refresh(selected); };
  form.append(output, randomize);
  refresh(selected);
  const submit = document.createElement("button");
  submit.textContent = "观看组合";
  form.append(submit);
  const cancel = document.createElement("button");
  cancel.type = "button";
  cancel.textContent = "取消";
  cancel.onclick = () => dialog.close();
  form.append(cancel);
  form.onsubmit = (e) => {
    e.preventDefault();
    changeGift(Object.fromEntries(new FormData(form)));
    dialog.close();
  };
  dialog.onclose = () => dialog.remove();
  document.body.append(dialog);
  dialog.showModal();
}
addEventListener("keydown", (e) => {
  if (!nativeHost && e.shiftKey && e.code === "KeyG") {
    e.preventDefault();
    openStudio();
  }
});
if (!nativeHost && location.hash === "#studio") openStudio();
resize();
void loadGift();
