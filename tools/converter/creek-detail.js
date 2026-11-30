import * as T from "three";
import { mergeGeometries } from "three/examples/jsm/utils/BufferGeometryUtils.js";
import { rainFloor } from "./orbit-camera.js";

// The passage was authored obliquely in Blender. These fittings share its local axes.
export function creekDetails(st) {
  const cc = Math.cos(-0.54),
    ss = Math.sin(-0.54);
  const at = (x, y, z) =>
    new T.Vector3(x * cc - y * ss, z, -4.4 - x * ss - y * cc);
  const bronze = [],
    black = [],
    up = new T.Vector3(0, 1, 0);
  function rod(batch, a, b, r, segments = 7) {
    const d = b.clone().sub(a),
      g = new T.CylinderGeometry(r, r, d.length(), segments);
    g.applyQuaternion(new T.Quaternion().setFromUnitVectors(up, d.normalize()));
    const c = a.clone().lerp(b, 0.5);
    g.translate(c.x, c.y, c.z);
    batch.push(g);
  }
  for (const side of [-1, 1]) {
    rod(bronze, at(-5.3, side * 1.3, 3.805), at(5.3, side * 1.3, 3.805), 0.034);
    for (let i = 0; i < 13; i++) {
      const x = -4.9 + i * 0.8;
      rod(black, at(x, side * 1.17, 3.84), at(x, side * 1.32, 3.79), 0.014);
    }
    for (const x of [-4.75, -3.1, -1.46, 0.18, 1.82, 3.46, 4.95]) {
      for (const z of [1.29, 1.36, 3.78])
        rod(bronze, at(x, side * 0.84, z), at(x, side * 0.87, z), 0.021, 6);
    }
  }
  const chainX = 2.76;
  for (let j = 0; j < 44; j++) {
    const g = new T.TorusGeometry(0.038, 0.0065, 5, 12);
    if (j % 2) g.rotateY(Math.PI / 2);
    const c = at(chainX, -1.3, 3.75 - j * 0.075);
    g.translate(c.x, c.y, c.z);
    bronze.push(g);
  }
  for (const [parts, color, metal, rough] of [
    [bronze, "#887258", 0.62, 0.36],
    [black, "#423e37", 0.37, 0.54],
  ]) {
    const mesh = new T.Mesh(
      mergeGeometries(parts),
      new T.MeshStandardMaterial({ color, metalness: metal, roughness: rough }),
    );
    mesh.castShadow = true;
    mesh.receiveShadow = true;
    st.scene.add(mesh);
    parts.forEach((g) => g.dispose());
  }
  const bank = st.collision.filter((tree) =>
    /granite|moss/i.test(tree.geometry.userData.collisionMaterial),
  );
  const vertices = [],
    colors = [],
    c1 = new T.Color("#485d3a"),
    c2 = new T.Color("#7d8c56"),
    c3 = new T.Color("#39483a");
  function leaf(a, b, c, color) {
    vertices.push(...a, ...b, ...c);
    for (let k = 0; k < 3; k++) colors.push(color.r, color.g, color.b);
  }
  for (let n = 0; n < 55; n++) {
    const x = (n % 2 ? 1 : -1) * (2.22 + ((n * 0.519) % 2.05)),
      z = -11 + ((n * 1.272) % 22);
    const h = rainFloor(bank, x, z);
    if (h < 0.16 || h > 2.5) continue;
    for (let f = 0; f < 5; f++) {
      const a = n * 1.87 + f * 1.256,
        dx = Math.cos(a),
        dz = Math.sin(a),
        len = 0.26 + (0.19 * ((n * 13 + f) % 8)) / 8;
      for (let j = 1; j <= 7; j++) {
        const t = j / 8,
          w = len * 0.18 * Math.sin(t * Math.PI) ** 0.74;
        const xx = x + dx * len * t,
          zz = z + dz * len * t,
          yy = h + 0.05 + len * 0.62 * Math.sin(t * 1.98);
        for (const side of [-1, 1])
          leaf(
            [xx, yy, zz],
            [xx + dx * 0.044, yy + 0.009, zz + dz * 0.044],
            [
              xx - side * dz * w + dx * 0.062,
              yy + 0.008,
              zz + side * dx * w + dz * 0.062,
            ],
            (n + j + f) % 4 === 0 ? c2 : side > 0 ? c1 : c3,
          );
      }
    }
  }
  const g = new T.BufferGeometry();
  g.setAttribute("position", new T.Float32BufferAttribute(vertices, 3));
  g.setAttribute("color", new T.Float32BufferAttribute(colors, 3));
  g.computeVertexNormals();
  const ferns = new T.Mesh(
    g,
    new T.MeshLambertMaterial({ side: T.DoubleSide, vertexColors: true }),
  );
  ferns.receiveShadow = true;
  st.scene.add(ferns);
}
