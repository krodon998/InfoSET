'use strict';
const fx = document.querySelector('#opening'),
  pen = fx.getContext('2d', { alpha: false });
const announce = document.querySelector('#status');
const params = new URLSearchParams(location.search);
const reduce = params.get('reduce') === '1' || matchMedia('(prefers-reduced-motion:reduce)').matches;
const nativeHost = params.get('native') === '1';
const clamp = (x, a = 0, b = 1) => Math.min(b, Math.max(a, x)),
  mix = (a, b, t) => a + (b - a) * t;
const smooth = (x) => {
    const t = clamp(x);
    return t * t * (3 - 2 * t);
  },
  pi = Math.PI,
  TAU = pi * 2;
const places = {
  lodge: '跨山溪的廊屋',
  tide: '潮汐观测站',
  coast: '海边小别墅',
  duplex: '双层小公寓',
  villa: '泳池别墅',
  garden: '池塘花园',
  studio: '阁楼工作间',
  glass: '临水温室',
  train: '夜车卧铺',
  roof: '旧城屋顶厨房',
};
const climates = {
  sunbreak: ['太阳雨刚停的低晨光', '#597c89', '#f4dbab', 1.08, 0, 0, 0.26],
  sunshower: ['太阳雨', '#6799ad', '#f7d8a0', 1.16, 0.37, 0, 0.3],
  downpour: ['昏暗大雨', '#1d303c', '#79898a', 0.69, 1, 0, 0.59],
  thunder: ['雷雨', '#1f273a', '#72768d', 0.65, 0.88, 0, 0.78],
  dawn: ['晨光', '#8296a2', '#ffdfae', 1.17, 0, 0, 0.16],
  dusk: ['暮光', '#5e5977', '#edaf93', 0.96, 0, 0, 0.22],
  gale: ['乌云大风', '#414f5a', '#9ba4a0', 0.83, 0, 0, 1],
  snowdawn: ['大雪初晨', '#91a6b7', '#e2dfd2', 1.1, 0, 0.89, 0.48],
  snownight: ['雪夜', '#152038', '#677b98', 0.66, 0, 0.67, 0.39],
};
const traces = { draft: '摊开的设计稿', notes: '写了一半的手记', scraps: '散开的废纸' };
const day = new Date(),
  dateKey = [day.getFullYear(), day.getMonth() + 1, day.getDate()].join('-');
function dayHash(text) {
  let h = 2166136261;
  for (const c of text) h = Math.imul(h ^ c.charCodeAt(0), 16777619);
  return h >>> 0;
}
const pick = (list, n) => list[n % list.length],
  allowed = (o, k) => Object.hasOwn(o, k);
function chooseGift(input = {}) {
  let firstDay = dateKey;
  try {
    firstDay = localStorage.getItem('infoset.first-gift') || dateKey;
    localStorage.setItem('infoset.first-gift', firstDay);
  } catch {}
  const n = dayHash(dateKey + '|Aire'),
    first = firstDay === dateKey;
  const moods = {
    quiet: ['lodge', 'sunbreak'],
    curious: ['glass', 'sunshower'],
    homesick: ['studio', 'dusk'],
    wandering: ['train', 'snownight'],
  };
  const holidays = { 春节: ['roof', 'dawn'], 中秋: ['garden', 'dusk'], 圣诞节: ['duplex', 'snownight'] };
  const themed =
    (allowed(holidays, input.holiday) && holidays[input.holiday]) ||
    (allowed(moods, input.mood) && moods[input.mood]);
  const scene = params.get('scene') || input.scene,
    weather = params.get('weather') || input.weather || input.realWeather,
    trace = params.get('trace') || input.trace;
  return {
    scene: allowed(places, scene)
      ? scene
      : themed?.[0] || (first ? 'lodge' : pick(Object.keys(places), n)),
    weather: allowed(climates, weather)
      ? weather
      : themed?.[1] || (first ? 'sunbreak' : pick(Object.keys(climates), n >>> 10)),
    trace: allowed(traces, trace) ? trace : first ? 'draft' : pick(Object.keys(traces), n >>> 19),
  };
}
let gift = chooseGift(window.INFOSET_GIFT),
  place = gift.scene,
  weather = gift.weather,
  sky = climates[weather];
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
  cross = (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]],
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
  return {
    p: add(
      V[corners[0]],
      add(mul(sub(V[corners[1]], V[corners[0]]), a), mul(sub(V[corners[2]], V[corners[0]]), b)),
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
  g.addColorStop(1, 'transparent');
  pen.fillStyle = g;
  pen.fillRect(x - r, y - r, r * 2, r * 2);
}
function setVisibleFaces() {
  const pts = V.map(project);
  drawn = F.map((f, i) => ({ i, p: f.map((j) => pts[j]) })).filter(
    ({ p }) => (p[1][0] - p[0][0]) * (p[2][1] - p[0][1]) > (p[1][1] - p[0][1]) * (p[2][0] - p[0][0]),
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
  let nearest = [...visible].sort((i, j) => dist(p, pts[i]) - dist(p, pts[j]))[0];
  let candidates = E.map(([a, b], i) => {
    const A = pts[a],
      B = pts[b],
      dx = B[0] - A[0],
      dy = B[1] - A[1],
      len = Math.hypot(dx, dy) || 1,
      at = clamp(((x - A[0]) * dx + (y - A[1]) * dy) / (len * len));
    return { i, ax: dx / len, ay: dy / len, d: dist(p, [A[0] + dx * at, A[1] + dy * at]) };
  })
    .filter((e) => drawn.some((f) => E[e.i].every((j) => F[f.i].includes(j))))
    .sort((a, b) => a.d - b.d);
  return {
    vertex: nearest !== undefined && dist(p, pts[nearest]) <= clamp(S * 0.32, 11, 20) ? nearest : null,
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
        (n, j) => v * v * v * n + 3 * v * v * t * a[j] + 3 * v * t * t * b[j] + t * t * t * c[j],
      ),
    );
  }
}
function flightPath() {
  const { R, cx, cy } = atlas(),
    pt = (x, y) => [cx + x * R, cy + y * R],
    edge = E[chosenEdge].map((i) => project(V[i]).slice(0, 2));
  if (!slideForward) edge.reverse();
  const path = [...edge],
    B = (x1, y1, x2, y2, x3, y3) => bezier(path, pt(x1, y1), pt(x2, y2), pt(x3, y3));
  // The hand-drawn route winds in, drops below the core, takes a wider orbit, then descends to the horizon.
  B(0.97, -0.85, 0.69, -1.26, 0.14, -1.02);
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
  return { path, lengths, length };
}

// The camera plate contains only architecture, lighting and props. The sheet,
// reflected solid, water, droplets, weather and converter live on separate layers.
let W = 1,
  H = 1,
  D = 1,
  S = 1,
  yaw = -0.53,
  pitch = 0.44,
  phase = 'loading',
  route = '',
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
let deskBox = { x: 0, y: 0, w: 1, h: 1 },
  displayBox = deskBox,
  worldYaw = 0,
  worldPitch = 0,
  shot = null;
const image = new Image(),
  background = document.createElement('canvas');
const drips = Array.from({ length: 124 }, () => [random(), random(), random(), random()]);
const seeds = Array.from({ length: 185 }, () => [random(), random(), random(), random()]);
const cm = () => Math.min(W, H * 0.68);
function project(p) {
  const [x, y, z] = sub(p, origin),
    a = Math.cos(yaw) * x + Math.sin(yaw) * z,
    b = -Math.sin(yaw) * x + Math.cos(yaw) * z;
  const c = Math.sin(pitch),
    d = Math.cos(pitch),
    depth = c * y + d * b,
    k = 26 / (26 - depth);
  return [W * 0.51 + S * a * k, H * 0.512 - S * (d * y - c * b) * k, depth];
}
function scenePoint(u, v) {
  return [displayBox.x + u * displayBox.w, displayBox.y + v * displayBox.h];
}
function resize() {
  W = innerWidth;
  H = innerHeight;
  D = Math.min(devicePixelRatio || 1, 1.75);
  S = cm() * 0.084;
  fx.width = Math.round(W * D);
  fx.height = Math.round(H * D);
  pen.setTransform(D, 0, 0, D, 0, 0);
  preparePlate();
  wake();
}
const grades = {
  sunbreak: ['#eed39a', 0.05],
  sunshower: ['#f7d79e', 0.11],
  downpour: ['#132c43', 0.44],
  thunder: ['#101c36', 0.55],
  dawn: ['#f4ce95', 0.2],
  dusk: ['#75485d', 0.34],
  gale: ['#384956', 0.29],
  snowdawn: ['#d8e9f1', 0.3],
  snownight: ['#111f45', 0.7],
};
function preparePlate() {
  if (!image.naturalWidth) return;
  const portrait = W / H < 0.86;
  const h = portrait ? Math.max(H, W / 0.6) : H * 1.04;
  const w = h * 0.6;
  deskBox = { x: (W - w) * 0.43, y: (H - h) * 0.44, w, h };
  background.width = fx.width;
  background.height = fx.height;
  const g = background.getContext('2d');
  g.setTransform(D, 0, 0, D, 0, 0);
  if (!portrait) {
    const cover = Math.max(W / image.width, H / image.height);
    g.drawImage(
      image,
      (W - image.width * cover) / 2,
      (H - image.height * cover) / 2,
      image.width * cover,
      image.height * cover,
    );
    g.fillStyle = '#13201ee8';
    g.fillRect(0, 0, W, H);
  }
  g.drawImage(image, deskBox.x, deskBox.y, w, h);
  const [tone, alpha] = grades[weather];
  g.globalAlpha = alpha;
  g.fillStyle = tone;
  g.fillRect(0, 0, W, H);
  g.globalAlpha = 1;
}
function sheet(clock) {
  const p = (x, y) => scenePoint(x, y),
    a = p(0.28915, 0.90686),
    b = p(0.56632, 0.94209),
    c = p(0.6096, 0.87428),
    d = p(0.36411, 0.84747);
  const rise = smooth((clock - 0.64) / 0.84),
    lift = displayBox.h * 0.049 * rise;
  function surface(u, v) {
    const base = lerp(lerp(a, b, u), lerp(d, c, u), v),
      bend = Math.pow(u * v, 3.6);
    return [base[0] + bend * rise * displayBox.w * 0.014, base[1] - bend * lift];
  }
  pen.save();
  pen.shadowColor = '#211c17a8';
  pen.shadowOffsetY = 2 + 5 * rise;
  pen.shadowBlur = 3 + 5 * rise;
  polygon([a, b, c, d]);
  pen.fillStyle = '#96846a';
  pen.fill();
  pen.restore();
  // Continuous strips follow a curling corner, including ink and the shaded underside.
  for (let i = 0; i < 19; i++)
    for (let j = 0; j < 8; j++) {
      const u = i / 19,
        v = j / 8,
        uv = (u + 0.025) * (v + 0.063),
        light = rise * uv ** 4;
      polygon([
        surface(u, v),
        surface((i + 1) / 19, v),
        surface((i + 1) / 19, (j + 1) / 8),
        surface(u, (j + 1) / 8),
      ]);
      pen.fillStyle =
        'rgb(' + [218 + 31 * light, 207 + 34 * light, 180 + 43 * light].map(Math.round) + ')';
      pen.fill();
      pen.strokeStyle = pen.fillStyle;
      pen.lineWidth = 0.45;
      pen.stroke();
    }
  function ruling(u, v, x, y, color = '#766b6288', width = 0.55) {
    line(
      Array.from({ length: 13 }, (_, i) => surface(mix(u, x, i / 12), mix(v, y, i / 12))),
      color,
      width,
    );
  }
  if (gift.trace === 'draft') {
    for (const q of [
      [0.1, 0.22, 0.7, 0.22],
      [0.1, 0.22, 0.1, 0.75],
      [0.1, 0.75, 0.7, 0.75],
      [0.7, 0.75, 0.7, 0.22],
      [0.11, 0.47, 0.34, 0.47],
      [0.34, 0.25, 0.34, 0.72],
      [0.36, 0.48, 0.68, 0.48],
      [0.36, 0.53, 0.55, 0.53],
      [0.07, 0.17, 0.75, 0.17],
      [0.76, 0.13, 0.76, 0.81],
    ])
      ruling(...q);
    for (let i = 0; i < 7; i++) ruling(0.42 + i * 0.034, 0.54, 0.42 + i * 0.034, 0.7);
  } else if (gift.trace === 'notes') {
    for (let i = 0; i < 9; i++)
      for (let j = 0; j < 5; j++)
        ruling(
          0.11 + j * 0.14,
          0.2 + i * 0.063,
          0.2 + j * 0.14 + 0.021 * Math.sin(i + j),
          0.21 + i * 0.063,
        );
  } else {
    for (let i = 0; i < 5; i++) ruling(0.14 + i * 0.11, 0.28, 0.28 + i * 0.072, 0.68, '#85786899');
  }
  line(
    Array.from({ length: 33 }, (_, i) => surface(i / 32, 1)),
    '#fff2d7c9',
    0.85,
  );
}
function reflector(t, alpha) {
  if (alpha <= 0) return;
  const pts = V.map(project),
    cx = W * 0.51,
    cy = H * 0.512,
    center = [cx, scenePoint(0.51, 0.679)[1]];
  const width = cm() * 0.245,
    height = width * 0.43;

  // Reuse one small optical buffer: water reflects the current orientation of the object.
  const buf = reflector.buf || (reflector.buf = document.createElement('canvas'));
  if (buf.width !== 188) {
    buf.width = 188;
    buf.height = 112;
  }
  const g = buf.getContext('2d');
  g.clearRect(0, 0, 188, 112);
  drawn.forEach(({ i }) => {
    g.beginPath();
    F[i].forEach((idx, j) => {
      const p = pts[idx],
        x = 94 + ((p[0] - cx) / S) * 57,
        y = 52 - ((p[1] - cy) / S) * 45;
      j ? g.lineTo(x, y) : g.moveTo(x, y);
    });
    g.closePath();
    g.fillStyle = ['#e3e7dc', '#b9c7c9', '#d1d9d5', '#f2efe1', '#fff4df'][i];
    g.fill();
  });
  pen.save();
  pen.globalAlpha = alpha * 0.83;
  const row = Math.max(0.85, height / 40);
  for (let i = 0; i < height; i += row) {
    const u = i / height,
      k = Math.sin(i * 1.13 - t * 3.1) + 0.7 * Math.sin(i * 0.43 + t * 2.4);
    pen.globalAlpha = alpha * (0.41 + 0.48 * (0.5 + 0.5 * Math.sin(i * 0.96 + t * 1.5)));
    pen.drawImage(
      buf,
      0,
      u * 110,
      188,
      Math.max(1, (row / height) * 110),
      center[0] - width * 0.5 + k * width * 0.035,
      center[1] + i - height * 0.5,
      width,
      row * 0.96,
    );
  }
  pen.restore();
}
function airAndSurface(clock) {
  const wet = ['lodge', 'tide', 'coast', 'villa', 'garden', 'glass'].includes(place);
  const clear = weather === 'sunbreak' || weather === 'sunshower' || weather === 'dawn';
  if (wet) {
    pen.save();
    for (let j = 0; j < 4; j++) {
      const u = (clock * 0.6 + j * 0.293) % 1,
        [x, y] = scenePoint(0.465 + j * 0.054, 0.626 + j * 0.025);
      const r = displayBox.w * (0.004 + 0.029 * u);
      pen.beginPath();
      pen.ellipse(x, y, r, r * 0.19, 0.04, 0, TAU);
      pen.strokeStyle = 'rgba(221,237,230,' + (1 - u) * 0.43 + ')';
      pen.lineWidth = 0.65;
      pen.stroke();
    }
    if (clear || weather === 'gale') {
      for (let j = 0; j < 3; j++) {
        const [x, y] = scenePoint(0.4 + 0.15 * j + 0.02 * Math.sin(clock + j), 0.567 + j * 0.022);
        pen.save();
        pen.translate(x, y);
        pen.scale(1, 0.075);
        halo(0, 0, displayBox.w * 0.25, 'rgba(223,232,223,.14)');
        pen.restore();
      }
    }
    pen.restore();
  }
  if (clear) {
    for (const [u, v, k, n] of seeds.slice(0, 27)) {
      const [x, y] = scenePoint(
        0.26 + u * 0.49 + 0.007 * Math.sin(n + clock),
        0.33 + v * 0.33 + 0.003 * Math.sin(k * 5 + clock * 0.8),
      );
      pen.fillStyle = 'rgba(255,238,194,' + (0.13 + n * 0.29) + ')';
      pen.beginPath();
      pen.arc(x, y, 0.34 + k * 0.64, 0, TAU);
      pen.fill();
    }
  }
}

function environment(clock, world = 0) {
  const dx = clamp(Math.sin(yaw + 0.53) * 3, -3, 3),
    dy = clamp((pitch - 0.44) * 2, -2, 2);
  const z = 1.018 + world * 0.79,
    ox = W * (1 - z) * 0.54 + dx + worldYaw * world,
    oy = H * (1 - z) * 0.46 + dy + worldPitch * world;
  displayBox = { x: ox + deskBox.x * z, y: oy + deskBox.y * z, w: deskBox.w * z, h: deskBox.h * z };
  pen.fillStyle = '#25312f';
  pen.fillRect(0, 0, W, H);
  pen.drawImage(background, ox, oy, W * z, H * z);
  // Distort only narrow bands inside the visible water channel, narrowing toward the bridge.
  if (['lodge', 'coast', 'tide', 'villa', 'garden', 'glass'].includes(place)) {
    for (let j = 0; j < 50; j++) {
      const v = 0.571 + j * 0.0045,
        u = (v - 0.57) / 0.23,
        l = 0.49 - 0.12 * u,
        r = 0.55 + 0.22 * u;
      const x = deskBox.x + deskBox.w * l,
        y = deskBox.y + deskBox.h * v,
        rw = deskBox.w * (r - l);
      const yOffset = Math.sin(clock * 2.9 + j * 0.51) * 0.55;
      if (y >= 0 && y < H - 2 && x >= 0 && x + rw < W)
        pen.drawImage(
          background,
          x * D,
          y * D,
          rw * D,
          1.32 * D,
          ox + (x + Math.sin(j * 0.68 + clock * 3) * 1.6) * z,
          oy + (y + yOffset) * z,
          rw * z,
          1.39 * z,
        );
    }
  }
  if (place === 'lodge' || place === 'glass' || place === 'train') {
    pen.save();
    for (const [u, v, k, n] of drips) {
      const x = 0.137 + 0.07 * u + (v - 0.5) * 0.014,
        y = 0.05 + v * 0.66 + (k > 0.91 ? 0.014 * Math.sin(clock * 1.2 + n) : 0);
      const [px, py] = scenePoint(x, y),
        r = (0.28 + k * k * 1.24) * Math.min(1.55, displayBox.w / 390);
      pen.fillStyle = '#18282e75';
      pen.beginPath();
      pen.ellipse(px, py, r, r * (1.12 + n * 0.84), -0.07, 0, TAU);
      pen.fill();
      line(
        [
          [px - r * 0.38, py - r * 0.56],
          [px + r * 0.25, py - r * 0.84],
        ],
        '#ffe8cfc9',
        Math.max(0.48, r * 0.5),
      );
    }
    pen.restore();
  }
  const precip = sky[4] || sky[5];
  if (precip || weather === 'gale') {
    for (const [x, y, k, n] of seeds) {
      if (k > (precip || 0.19)) continue;
      const speed = sky[4] ? 0.28 : 0.075,
        py = ((y + clock * speed * (0.5 + n)) % 1) * H,
        px = W * ((x + 0.02 * Math.sin(clock + n * 6) + 1) % 1);
      if (sky[4])
        line(
          [
            [px, py],
            [px - 1.7 - k * 2.1, py + 4 + n * 13],
          ],
          '#e2ebec69',
          0.55 + n * 0.46,
        );
      else if (sky[5]) {
        pen.fillStyle = '#e5edf1b5';
        pen.beginPath();
        pen.arc(px, py, 0.65 + n * 1.76, 0, TAU);
        pen.fill();
      } else
        line(
          [
            [px, py],
            [px + 7, py - 2],
          ],
          '#a7ab7888',
          1,
        );
    }
  }
  if (weather === 'thunder') {
    pen.fillStyle = 'rgba(218,233,255,' + 0.38 * Math.exp(-(((clock % 6) - 0.78) ** 2) / 0.011) + ')';
    pen.fillRect(0, 0, W, H);
  }
  airAndSurface(clock);
  sheet(clock);
}
function object(alpha) {
  if (alpha <= 0) return;
  const pts = V.map(project);
  pen.save();
  pen.globalAlpha = alpha;
  for (const { i, p } of drawn) {
    const light = clamp(0.48 + 0.38 * Math.cos(yaw + (i * pi) / 2 + 0.51), 0.1, 0.93),
      n = i === 4 ? 247 : Math.round(170 + light * 67);
    const g = pen.createLinearGradient(p[0][0], p[0][1], pts[4][0] + 1, pts[4][1] + 1);
    g.addColorStop(0, 'rgb(' + n + ',' + (n + 2) + ',' + (n + 2) + ')');
    g.addColorStop(0.68, 'rgb(' + (n - 5) + ',' + (n - 1) + ',' + (n + 3) + ')');
    g.addColorStop(1, '#ced8de');
    polygon(p);
    pen.fillStyle = g;
    pen.fill();
    pen.strokeStyle = '#fcf9e6d5';
    pen.lineWidth = 0.8;
    pen.stroke();
    if (i !== 4) {
      pen.save();
      polygon(p);
      pen.clip();
      const A = p[0],
        B = p[1],
        C = pts[4];
      for (let j = 1; j <= 5; j++) {
        const u = 0.53 + j * 0.047;
        line([lerp(A, C, u), lerp(B, C, u)], '#ffffff38', 0.65);
      }
      pen.restore();
    }
  }
  pen.restore();
}
function formation(a) {
  const k = smooth((a - 2.5) / 1.3);
  if (k <= 0 || k >= 1) return;
  for (const d of dust) {
    const q = smooth((k - d.k * 0.2) / 0.8),
      p = project(
        add(d.p, [
          (1 - q) * Math.cos(d.ang + q * 2) * 2.3,
          (1 - q) * (0.85 - d.seed * 1.65),
          (1 - q) * Math.sin(d.ang) * 1.6,
        ]),
      );
    pen.fillStyle = 'rgba(246,249,240,' + Math.sin(pi * k) * (0.45 + d.k * 0.53) + ')';
    pen.fillRect(p[0], p[1], 0.8 + d.k, 0.6 + d.seed);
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
  halo(x, y, r * 0.88, '#c3dbffdb');
  const p = [];
  for (let j = 0; j < 8; j++) {
    const th = (j * pi) / 4,
      k = j % 2 ? r * 0.054 : r * (j % 4 ? 1.22 : 0.86);
    p.push([x + Math.cos(th) * k, y + Math.sin(th) * k]);
  }
  polygon(p);
  pen.fillStyle = '#fcfeff';
  pen.fill();
  pen.restore();
}
function celestialPaper(t) {
  const { R, cx, cy } = atlas(),
    a = smooth((t - 0.06) / 0.26);
  pen.save();
  pen.globalAlpha = a;
  const ground = pen.createLinearGradient(0, 0, W, H);
  ground.addColorStop(0, '#ecedf5');
  ground.addColorStop(0.48, '#f4f4f8');
  ground.addColorStop(1, '#dce3f5');
  pen.fillStyle = ground;
  pen.fillRect(0, 0, W, H);
  const stripe = pen.createLinearGradient(0, 0, 0, cy + R * 1.16);
  stripe.addColorStop(0, '#1f3052');
  stripe.addColorStop(0.48, '#526998df');
  stripe.addColorStop(1, '#aebbd400');
  pen.fillStyle = stripe;
  pen.fillRect(cx - R * 0.4, 0, R * 0.8, cy + R * 1.16);
  for (const [u, v, k] of seeds) {
    const x = cx - R * 0.4 + u * R * 0.8,
      y = v * (cy + R * 0.32);
    pen.fillStyle = 'rgba(246,249,255,' + (0.35 + k * 0.6) + ')';
    pen.fillRect(x, y, k > 0.93 ? 1.45 : 0.78, k > 0.93 ? 1.45 : 0.78);
  }
  const grid = smooth((t - 0.3) / 0.32);
  pen.globalAlpha = a * grid;
  for (const k of [0.6, 1.13, 1.57]) {
    pen.beginPath();
    pen.arc(cx, cy, R * k, 0, TAU);
    pen.strokeStyle = '#586da050';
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
        [cx + x * (R * 1.13 + (i % 7 ? 2 : 5)), cy + y * (R * 1.13 + (i % 7 ? 2 : 5))],
      ],
      '#5572ac7a',
      0.64,
    );
  }
  for (const [u, v, k, n] of seeds) {
    const x = (u - 0.5) * W,
      y = v * H,
      pt = [cx + x, y];
    if (Math.abs(x) > R * 0.9 && n > 0.54) line([pt, [pt[0] + 1.22, pt[1]]], '#6982b293', 0.65);
  }
  line(
    [
      [cx, 0],
      [cx, cy + R * 0.8],
    ],
    '#9baec17a',
    0.7,
  );
  pen.restore();
}
// Each sample carries signed depth. Paint the rear strip, the opaque globe,
// then the near strip; thickness collapses when the enamel face turns edge-on.
function belt(front, t) {
  const { R, cx, cy } = atlas(),
    reveal = smooth((t - 0.27) / 0.36),
    phaseAngle = -2.45;
  if (!reveal) return;
  function sample(i) {
    const s = i / 128,
      a = phaseAngle + s * TAU * 1.19,
      z = Math.sin(a),
      x = R * 1.03 * Math.cos(a),
      y = R * 0.253 * z;
    const twist = s * TAU * 1.52 - 0.88 + t * 0.62,
      wide = R * (0.019 + 0.125 * Math.sin(pi * s) ** 0.78);
    return {
      x: cx + x * 0.936 + y * 0.351,
      y: cy - x * 0.351 + y * 0.936,
      z,
      w: wide * Math.sin(twist),
      twist,
    };
  }
  const count = Math.ceil(128 * reveal);
  for (let i = 0; i < count; i++) {
    const A = sample(i),
      B = sample(Math.min(i + 1, 128 * reveal));
    if (A.z + B.z > 0 !== front) continue;
    const silver = A.w < 0,
      dx = B.x - A.x,
      dy = B.y - A.y,
      len = Math.hypot(dx, dy) || 1,
      nx = -dy / len,
      ny = dx / len;
    const strips = silver
      ? ['#8d9ec1', '#d7e1f5', '#f5f8ff', '#c6d2e9', '#a4b6d9']
      : ['#273e9c', '#344fb9', '#5274e6', '#7795ff', '#3e54b9'];
    for (let j = 0; j < 5; j++) {
      const l = -1 + (2 * j) / 5,
        h = l + 0.41;
      polygon([
        [A.x + nx * A.w * l, A.y + ny * A.w * l],
        [B.x + nx * B.w * l, B.y + ny * B.w * l],
        [B.x + nx * B.w * h, B.y + ny * B.w * h],
        [A.x + nx * A.w * h, A.y + ny * A.w * h],
      ]);
      pen.fillStyle = strips[j];
      pen.fill();
      pen.lineWidth = 0.39;
      pen.strokeStyle = strips[j];
      pen.stroke();
    }
    line(
      [
        [A.x + nx * A.w, A.y + ny * A.w],
        [B.x + nx * B.w, B.y + ny * B.w],
      ],
      '#f2f7ff',
      1.0,
    );
  }
}
function globe(t) {
  const { cx, cy, R } = atlas(),
    r = R * 0.39 * smooth((t - 0.21) / 0.2);
  if (r < 0.5) return;
  pen.save();
  pen.beginPath();
  pen.arc(cx, cy, r, 0, TAU);
  pen.clip();
  const g = pen.createRadialGradient(cx - r * 0.37, cy - r * 0.49, 0, cx, cy, r * 1.09);
  g.addColorStop(0, '#f5f9ff');
  g.addColorStop(0.36, '#b7ccf1');
  g.addColorStop(0.67, '#708ac5');
  g.addColorStop(0.88, '#4f65a6');
  g.addColorStop(1, '#dce7ff');
  pen.fillStyle = g;
  pen.fillRect(cx - r, cy - r, r * 2, r * 2);
  pen.translate(cx, cy);
  pen.rotate(-0.16);
  pen.globalAlpha = smooth((t - 0.38) / 0.17);
  for (let i = 0; i < 15; i++) {
    const ang = (i * pi) / 15 + t * 0.7 - 0.5;
    pen.beginPath();
    pen.ellipse(0, 0, Math.max(0.25, r * Math.abs(Math.sin(ang))), r, 0, -pi / 2, pi / 2);
    pen.strokeStyle = '#f0f6ffb0';
    pen.lineWidth = 0.7;
    pen.stroke();
  }
  for (let j = -4; j <= 4; j++) {
    const dy = r * j * 0.19,
      rx = Math.sqrt(r * r - dy * dy);
    pen.beginPath();
    pen.ellipse(0, dy, rx, rx * 0.16, 0, 0, TAU);
    pen.strokeStyle = '#dfe9ffd1';
    pen.lineWidth = 0.72;
    pen.stroke();
  }
  pen.restore();
}
let pathCache = null;
function mainStroke(t, front) {
  const { cx, cy, R } = atlas(),
    curve = pathCache || (pathCache = flightPath()),
    { path, lengths, length } = curve;
  const travel = clamp((t - 0.14) / 0.7),
    head = mix(lengths[1], length, smooth(travel));
  // Depth belongs to the recorded segment, so a rear strand stays occluded even after its tip emerges.
  for (let j = 1; j < path.length && lengths[j - 1] < head; j++) {
    const A = path[j - 1],
      B = lerp(A, path[j], clamp((head - lengths[j - 1]) / (lengths[j] - lengths[j - 1] || 1)));
    const s = lengths[j] / length,
      z = Math.sin(s * TAU * 2.35 - 1.06);
    if (z >= 0 !== front) continue;
    const tip = clamp(1 - (head - lengths[j]) / (length * 0.18)),
      w = R * 0.037 * tip * Math.sin(pi * clamp((s - 0.06) / 0.76)) ** 2;
    const dx = B[0] - A[0],
      dy = B[1] - A[1],
      mag = Math.hypot(dx, dy) || 1,
      nx = (-dy / mag) * w,
      ny = (dx / mag) * w;
    if (w > 0.35) {
      polygon([
        [A[0] - nx, A[1] - ny],
        [B[0] - nx, B[1] - ny],
        [B[0] + nx, B[1] + ny],
        [A[0] + nx, A[1] + ny],
      ]);
      pen.fillStyle = z > 0.32 ? '#829eee' : '#c3d2ee';
      pen.fill();
    }
    line([A, B], tip > 0.15 ? '#708ddd' : '#7488b342', tip > 0.15 ? 1.7 : 0.75);
    if (head <= lengths[j]) {
      halo(B[0], B[1], 8, '#adcdff');
      pen.fillStyle = '#fff';
      pen.fillRect(B[0] - 1, B[1] - 1, 2, 2);
    }
  }
}
function horizon(t) {
  const a = smooth((t - 0.824) / 0.146);
  if (a <= 0) return;
  const cx = W / 2,
    cy = horizonY(cx),
    w = (W * 0.5 + 1) * a;
  const pts = Array.from({ length: 81 }, (_, i) => {
    const x = cx + w * (i / 40 - 1);
    return [x, horizonY(x)];
  });
  pen.save();
  pen.globalAlpha = a;
  polygon([...pts, [cx + w, H], [cx - w, H]]);
  pen.clip();
  const g = pen.createLinearGradient(0, cy, 0, H);
  g.addColorStop(0, '#d0ddf7');
  g.addColorStop(1, '#e9edf8');
  pen.fillStyle = g;
  pen.fillRect(0, cy, W, H - cy);
  for (let j = -12; j <= 12; j++)
    line(
      [
        [cx, cy],
        [cx + j * W * 0.16, cy + 166],
      ],
      '#6988bd59',
      0.7,
    );
  for (let j = 1; j < 7; j++)
    line(
      pts.map(([x, y]) => [x, y + 4 * 1.62 ** j]),
      '#748ab64b',
      0.72,
    );
  pen.restore();
  line(pts, '#788ec4', 1.34);
  halo(cx, cy, 26, '#c6d6ff');
  star(cx, cy, 9, 1);
}
// A single ruled surface opens from the wide return loop. Its face passes
// through edge-on silver before the cobalt reverse catches the morning light.
function engravedSail(t, front) {
  const sweep = smooth((t - 0.34) / 0.34);
  if (!sweep) return;
  const { cx, cy, R } = atlas();
  const knots = [
    [-1.18, 1.4, 0.06],
    [-0.98, 0.91, 0.31],
    [-0.55, 0.55, 0.69],
    [0.13, 0.23, 0.55],
    [0.84, -0.19, 0.1],
    [0.92, -0.59, -0.42],
    [0.56, -0.85, -0.77],
    [0.18, -1.2, -0.67],
    [-0.12, -1.43, -0.41],
  ];
  function at(v) {
    const f = clamp(v) * (knots.length - 1),
      i = Math.min(knots.length - 2, Math.floor(f)),
      u = f - i;
    const p = knots[Math.max(0, i - 1)],
      a = knots[i],
      b = knots[i + 1],
      q = knots[Math.min(knots.length - 1, i + 2)];
    const val = (k) =>
      0.5 *
      (2 * a[k] +
        (-p[k] + b[k]) * u +
        (2 * p[k] - 5 * a[k] + 4 * b[k] - q[k]) * u * u +
        (-p[k] + 3 * a[k] - 3 * b[k] + q[k]) * u * u * u);
    return [cx + val(0) * R, cy + val(1) * R, val(2)];
  }
  const N = 110;
  for (let i = 0; i < N * sweep; i++) {
    const u = i / N,
      v = Math.min((i + 1) / N, sweep),
      a = at(u),
      b = at(v);
    if (a[2] > 0.43 !== front) continue;
    const d = Math.hypot(b[0] - a[0], b[1] - a[1]) || 1,
      nx = (a[1] - b[1]) / d,
      ny = (b[0] - a[0]) / d;
    const width = (f) => R * (0.026 + 0.19 * Math.sin(f * pi) ** 0.7) * Math.sin(f * TAU * 1.15 + 0.5);
    const wa = width(u),
      wb = width(v),
      pt = (p, w, k) => [p[0] + nx * w * k, p[1] + ny * w * k];
    const fading = 0.54 + 0.4 * Math.sin(u * pi);
    pen.save();
    pen.globalAlpha = fading;
    polygon([pt(a, wa, -1), pt(b, wb, -1), pt(b, wb, 1), pt(a, wa, 1)]);
    const g = pen.createLinearGradient(...pt(a, wa, -1), ...pt(a, wa, 1));
    g.addColorStop(0, wa > 0 ? '#edf3ff' : '#364ba5');
    g.addColorStop(0.48, wa > 0 ? '#a7b9e7' : '#7d96d5');
    g.addColorStop(1, wa > 0 ? '#d1dcf7' : '#d3ddf4');
    pen.fillStyle = g;
    pen.fill();
    pen.strokeStyle = wa > 0 ? '#c0cfec' : '#889fcf';
    pen.lineWidth = 0.4;
    pen.stroke();
    line([pt(a, wa, 1), pt(b, wb, 1)], '#fcfcff', 0.85);
    if (i % 2 === 0)
      for (let k = -0.9; k < 0.96; k += 0.12) {
        const z = pt(a, wa, k),
          r = 0.22 + 0.5 * (0.5 + 0.5 * Math.sin(i * 0.15 + k * 3));
        pen.fillStyle = wa > 0 ? '#38518c90' : '#e8f0ff99';
        pen.fillRect(z[0], z[1], r * 1.42, r);
      }
    pen.restore();
  }
}
function chartMarks(t) {
  const { cx, cy, R } = atlas(),
    a = smooth((t - 0.37) / 0.31);
  if (!a) return;
  pen.save();
  pen.globalAlpha = a;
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
      pen.strokeStyle = 'rgba(72,101,182,' + (0.12 + amp * 0.23) + ')';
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
    g.addColorStop(0, '#fbfdff');
    g.addColorStop(0.54, '#7c96c9');
    g.addColorStop(1, '#344b85');
    pen.fillStyle = g;
    pen.beginPath();
    pen.arc(x, y, r, 0, TAU);
    pen.fill();
  }
  pen.restore();
}

function software(t) {
  const fuse = smooth(t / 0.19),
    { cx, cy, R } = atlas();
  celestialPaper(t);
  if (t < 0.23) {
    const ends = E[chosenEdge].map((i) => V[i]);
    for (const d of dust) {
      const p = project(lerp(d.p, lerp(...ends, d.k), smooth((fuse - d.seed * 0.13) / 0.87)));
      pen.fillStyle = '#f8f4e9c9';
      pen.fillRect(p[0], p[1], 1.2, 1.2);
    }
    line(ends.map(project), '#f9fcff', 1.5);
  }
  chartMarks(t);
  engravedSail(t, false);
  mainStroke(t, false);
  belt(false, t);
  globe(t);
  engravedSail(t, true);
  belt(true, t);
  mainStroke(t, true);
  star(cx, cy, R * 0.43, smooth((t - 0.51) / 0.16));
  const { path, lengths, length } = pathCache;
  const head = mix(lengths[1], length, smooth(clamp((t - 0.14) / 0.7)));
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
    const spine = path.slice(finalStart, i < 0 ? path.length : i);
    spine.push(at);
    line(spine, '#a5b9f7', 1.8);
    star(at[0], at[1], 6, 1);
  }
  horizon(t);
  const landing = smooth((t - .89) / .11);
  if (landing) {
    pen.save();
    pen.globalAlpha = landing;
    pen.fillStyle = '#273957';
    pen.textAlign = 'left';
    pen.font = '13px system-ui, sans-serif';
    pen.fillText('Infoset', 22, 51);
    pen.font = '34px "Noto Serif CJK SC", serif';
    pen.fillText('此间', 22, 98);
    const center = W / 2, baseline = H - 33;
    pen.beginPath();
    pen.moveTo(center - 48, baseline - 20);
    pen.arcTo(center + 60, baseline - 20, center + 60, baseline, 20);
    pen.arcTo(center + 60, baseline + 20, center + 40, baseline + 20, 20);
    pen.arcTo(center - 60, baseline + 20, center - 60, baseline, 20);
    pen.arcTo(center - 60, baseline - 20, center - 40, baseline - 20, 20);
    pen.closePath();pen.fillStyle='#d7e2f6';pen.fill();
    pen.textAlign='center';pen.fillStyle='#243856';pen.font='14px system-ui, sans-serif';
    pen.fillText('对 Aire 说…',center,baseline+5);
    pen.restore();
  }
}
function notifyHost(destination) {
  if (nativeHost) location.assign('/enter/' + destination);
}
function begin(which, id) {
  if (phase !== 'inspect') return;
  chosen = id ?? 4;
  if (which === 'line') chosenEdge = id ?? 4;
  if (which === 'face') chosenFace = id ?? drawn[0]?.i ?? 0;
  route = which;
  phase = 'enter';
  entry = performance.now();
  edgeScrub = 0;
  pathCache = null;
  if (which === 'face') {
    shot = document.createElement('canvas');
    shot.width = fx.width;
    shot.height = fx.height;
    shot.getContext('2d').drawImage(fx, 0, 0);
    notifyHost('face');
  }
  pointers.clear();
  drag = null;
  wake();
}
function returnToObject() {
  if (phase !== 'enter' && phase !== 'landing') return;
  const world = route === 'face';
  phase = 'inspect';
  route = '';
  shot = null;
  worldYaw = worldPitch = 0;
  drag = null;
  pointers.clear();
  edgeScrub = 0;
  announce.textContent = '转换器';
  if (world) notifyHost('back');
  wake();
}
function activateFace() {
  begin('face', drawn[0]?.i ?? 0);
}
function frame(ms) {
  raf = 0;
  if (phase === 'loading') return;
  age = Math.max(0, (ms - start) / 1000);
  if (phase === 'birth' && (reduce || age >= 4.1)) {
    phase = 'inspect';
    announce.textContent = '转换器已凝实';
  }
  const t =
    phase === 'enter'
      ? clamp((ms - entry) / (reduce ? 170 : route === 'line' ? 5700 : route === 'face' ? 1450 : 920))
      : phase === 'landing'
        ? 1
        : 0;
  const a = phase === 'birth' ? age : 5;
  const clock = a < 1.15 ? a : 1.15 + 0.39 * (1 - (1 - clamp((a - 1.15) / 1.17)) ** 3);
  const world = route === 'face' ? smooth(t) : 0;
  if (!(route === 'line' && t >= 0.33)) {
    environment(
      clock + (phase === 'landing' && route === 'face' && !reduce ? (ms - entry) / 1000 : 0),
      world,
    );
    setVisibleFaces();
    reflector(
      clock,
      smooth((a - 0.2) / 0.73) * (1 - world) * (route === 'line' ? 1 - smooth(t / 0.22) : 1),
    );
    object(
      smooth((a - 2.55) / 1.22) *
        (1 - world) *
        (route === 'line' ? 1 - smooth(t / 0.175) : 1) *
        (1 - edgeScrub * 0.32),
    );
    if (phase === 'birth') formation(a);
  }
  if (edgeScrub)
    line(
      E[chosenEdge].map((i) => project(V[i])),
      '#fcfdff',
      1.5 + edgeScrub * 1.7,
    );
  if (route === 'line') software(t);
  if (route === 'point') {
    const [x, y] = project(V[chosen]);
    halo(x, y, 1 + cm() * 0.45 * Math.sin(pi * t), '#fff1d2ba');
    pen.fillStyle = 'rgba(220,235,242,' + smooth((t - 0.46) / 0.54) + ')';
    pen.fillRect(0, 0, W, H);
  }
  if (route === 'face' && shot && t < 1) {
    const face = F[chosenFace].map((i) => project(V[i])),
      c = face.reduce((a, b) => [a[0] + b[0] / face.length, a[1] + b[1] / face.length], [0, 0]);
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
    pen.clip('evenodd');
    pen.drawImage(shot, 0, 0, W, H);
    pen.restore();
  }
  if (phase === 'enter' && t >= 1) {
    phase = 'landing';
    announce.textContent =
      route === 'face' ? '设定世界，长按返回' : route === 'line' ? '此间' : 'InfoOS 锁屏';
    if (route !== 'face') notifyHost(route);
  }
  if (phase === 'birth' || phase === 'enter' || (phase === 'landing' && route === 'face' && !reduce))
    wake();
}
function wake() {
  if (!raf && !document.hidden) raf = requestAnimationFrame(frame);
}
const pointers = new Map();
let drag = null,
  lastTap = null,
  hold = 0;
fx.onpointerdown = (e) => {
  fx.setPointerCapture(e.pointerId);
  if (phase === 'landing') {
    hold = setTimeout(returnToObject, 650);
    drag = { world: true, x: e.clientX, y: e.clientY };
    return;
  }
  if (phase !== 'inspect') return;
  const p = [e.clientX, e.clientY];
  pointers.set(e.pointerId, p);
  if (pointers.size === 2) {
    const [a, b] = [...pointers.values()];
    drag = { pinch: true, length: dist(a, b), face: pointOnFace((a[0] + b[0]) / 2, (a[1] + b[1]) / 2) };
    return;
  }
  drag = { start: p, prev: p, geo: nearGeometry(...p), type: '' };
};
fx.onpointermove = (e) => {
  if (!drag) return;
  const p = [e.clientX, e.clientY];
  if (drag.world) {
    if (Math.hypot(p[0] - drag.x, p[1] - drag.y) > 4) {
      clearTimeout(hold);
      worldYaw = clamp(worldYaw + p[0] - drag.x, -W * 0.15, W * 0.15);
      worldPitch = clamp(worldPitch + p[1] - drag.y, -H * 0.14, H * 0.14);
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
    if (a && b && drag.face !== undefined && dist(a, b) > drag.length * 1.18 + 4)
      begin('face', drag.face);
    return;
  }
  const dx = p[0] - drag.start[0],
    dy = p[1] - drag.start[1],
    len = Math.hypot(dx, dy),
    edge = drag.geo.edge;
  if (!drag.type && len > 5)
    drag.type = edge && Math.abs(dx * edge.ax + dy * edge.ay) > len * 0.83 ? 'edge' : 'orbit';
  if (drag.type === 'edge') {
    const v = dx * edge.ax + dy * edge.ay;
    slideForward = v >= 0;
    chosenEdge = edge.i;
    edgeScrub = clamp(Math.abs(v) / clamp(S * 0.7, 18, 43));
    if (edgeScrub === 1) begin('line', edge.i);
  } else if (drag.type === 'orbit') {
    yaw += (p[0] - drag.prev[0]) * 0.008;
    pitch = clamp(pitch + (p[1] - drag.prev[1]) * 0.008, -0.2, 1.47);
    drag.prev = p;
  }
  wake();
};
fx.onpointerup = (e) => {
  clearTimeout(hold);
  pointers.delete(e.pointerId);
  if (phase === 'inspect' && drag && !drag.type && !drag.pinch && !drag.world) {
    const { vertex, face } = drag.geo,
      ms = performance.now(),
      p = [e.clientX, e.clientY];
    if (vertex !== null) begin('point', vertex);
    else if (face !== undefined) {
      if (lastTap && ms - lastTap.ms < 420 && lastTap.face === face && dist(lastTap.p, p) < 24) {
        begin('face', face);
        lastTap = null;
      } else lastTap = { face, p, ms };
    }
  }
  drag = null;
  edgeScrub = 0;
  wake();
};
fx.onpointercancel = () => {
  clearTimeout(hold);
  drag = null;
  pointers.clear();
  edgeScrub = 0;
  wake();
};
fx.oncontextmenu = (e) => e.preventDefault();
addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    returnToObject();
    return;
  }
  if (e.key === 'p') begin('point', 4);
  if (e.key === 'l') begin('line', 4);
  if (e.key === 'f') activateFace();
  if (phase === 'inspect' && e.key.startsWith('Arrow')) {
    e.preventDefault();
    if (e.key === 'ArrowDown') pitch = clamp(pitch + 0.13, -0.2, 1.47);
    if (e.key === 'ArrowUp') pitch = clamp(pitch - 0.13, -0.2, 1.47);
    if (e.key === 'ArrowLeft') yaw -= 0.16;
    if (e.key === 'ArrowRight') yaw += 0.16;
    wake();
  }
});
addEventListener('resize', () => {
  pathCache = null;
  resize();
});
let hiddenAt = null;
addEventListener('visibilitychange', () => {
  if (document.hidden) {
    hiddenAt = performance.now();
    if (raf) cancelAnimationFrame(raf);
    raf = 0;
    clearTimeout(hold);
    drag = null;
    pointers.clear();
    edgeScrub = 0;
  } else {
    if (hiddenAt !== null) {
      const gap = performance.now() - hiddenAt;
      if (phase === 'birth') start += gap;
      if (phase === 'enter' || phase === 'landing') entry += gap;
      hiddenAt = null;
    }
    wake();
  }
});
image.onload = () => {
  preparePlate();
  start = performance.now();
  phase = 'birth';
  wake();
};
image.onerror = () => {
  if (nativeHost) notifyHost('point');
  else announce.textContent = '场景载入失败';
};

// Retain the existing hidden fitting room and host API. Normal opens go straight to the gift.
function changeGift(next) {
  if (!next) return;
  const scene = allowed(places, next.scene) ? next.scene : place;
  const climate = allowed(climates, next.weather) ? next.weather : weather;
  const trace = allowed(traces, next.trace) ? next.trace : gift.trace;
  gift = { scene, weather: climate, trace };
  place = scene;
  weather = climate;
  sky = climates[climate];
  route = '';
  phase = 'loading';
  pathCache = null;
  drawn = [];
  drag = null;
  shot = null;
  lastTap = null;
  yaw = -0.53;
  pitch = 0.44;
  worldYaw = worldPitch = edgeScrub = 0;
  pointers.clear();
  image.src = 'scenes/' + place + '.webp';
}
window.InfoSETGift = Object.freeze({
  get current() {
    return { ...gift };
  },
  choose: chooseGift,
  open: changeGift,
});
function openStudio() {
  if (document.querySelector('dialog')) return;
  const dialog = document.createElement('dialog'),
    form = document.createElement('form');
  dialog.setAttribute('aria-label', '回家礼试配');
  dialog.append(form);
  for (const [key, label, items] of [
    ['scene', '地点', places],
    ['weather', '天气', climates],
    ['trace', '桌面痕迹', traces],
  ]) {
    const row = document.createElement('label'),
      select = document.createElement('select');
    row.textContent = label;
    select.name = key;
    for (const [id, caption] of Object.entries(items))
      select.add(new Option(Array.isArray(caption) ? caption[0] : caption, id, false, id === gift[key]));
    row.append(select);
    form.append(row);
  }
  const submit = document.createElement('button');
  submit.textContent = '观看组合';
  form.append(submit);
  const cancel = document.createElement('button');
  cancel.type = 'button';
  cancel.textContent = '取消';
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
addEventListener('keydown', (e) => {
  if (e.shiftKey && e.code === 'KeyG') {
    e.preventDefault();
    openStudio();
  }
});
if (location.hash === '#studio') openStudio();
resize();
image.src = 'scenes/' + place + '.webp';
