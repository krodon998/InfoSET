// The model exporter stores each material batch in set coordinates.
// Build an index over the near architecture once, then check the camera's near plane on every orbit.
import { Box3, BufferGeometry, DoubleSide, Matrix4, Ray, Vector3 } from "three";
import { MeshBVH, CENTER } from "three-mesh-bvh";

const identity = new Matrix4();
const up = new Vector3(0, 1, 0);
export function cameraObstacles(model, shelter, target) {
  const solids = [],
    bounds = new Box3();
  function index(mesh) {
    if (!mesh.isMesh || mesh.isInstancedMesh || (mesh.material.transparent && !/glass/i.test(mesh.material.name)))
      return;
    // BVH queries below are in world space. Nested carriage, roof and glazing
    // groups contribute in their authored position, not around the origin.
    const source=mesh.geometry;
    if(!source.boundingBox) source.computeBoundingBox();
    bounds.copy(source.boundingBox).applyMatrix4(mesh.matrixWorld);
    if(bounds.distanceToPoint(target)>24) return;
    let geometry=source;
    if(!mesh.matrixWorld.equals(identity)) {
      // Rays need positions and indices only. Leave per-vertex colour, UVs
      // and normals on the render mesh when indexing a transformed assembly.
      geometry=new BufferGeometry();
      geometry.setAttribute("position",source.attributes.position.clone().applyMatrix4(mesh.matrixWorld));
      geometry.setIndex(source.index);
      geometry.computeBoundingBox();
    }
    geometry.userData.collisionMaterial = mesh.material.name;
    solids.push(
      new MeshBVH(geometry, {
        strategy: CENTER,
        indirect: true,
        maxLeafTris: 16,
      }),
    );
  }
  model.updateMatrixWorld(true);
  model.traverse(index);
  if (shelter) index(shelter);
  return solids;
}

const ray = new Ray(),
  dir = new Vector3(),
  right = new Vector3(),
  origin = new Vector3();
function reach(solids, point, direction, maximum, near = 0.06) {
  ray.set(point, direction);
  let nearest = maximum;
  for (const tree of solids) {
    if(!ray.intersectsBox(tree.geometry.boundingBox)) continue;
    const hit = tree.raycastFirst(ray, DoubleSide, near, nearest);
    if (hit) nearest = hit.distance;
  }
  return nearest;
}
export function rainFloor(solids, x, z) {
  const start = new Vector3(x, 16, z);
  const d = reach(solids, start, new Vector3(0, -1, 0), 20);
  return Math.max(0.025, start.y - d);
}
// x/z is the projected impact at ground level. Cast along the very line
// drawn on screen, so wind-driven drops meet the upstream edge of a roof.
export function slantedRainFloor(solids, x, z, top, tiltX, tiltZ) {
  origin.set(x-top*tiltX,top,z-top*tiltZ);
  dir.set(tiltX,-1,tiltZ).normalize();
  const d=reach(solids,origin,dir,(top-.025)/-dir.y);
  return Math.max(.025,top+d*dir.y);
}
function clearance(st, theta, pitch, radius) {
  dir.set(
    Math.sin(theta) * Math.cos(pitch),
    Math.sin(pitch),
    Math.cos(theta) * Math.cos(pitch),
  );
  right.crossVectors(up, dir).normalize();
  let length = radius + 0.26;
  for (const side of [0, -0.14, 0.14]) {
    origin.copy(st.target).addScaledVector(right, side);
    length = Math.min(length, reach(st.collision, origin, dir, length));
  }
  return Math.max(0.1, length - 0.26);
}
export function orbitPosition(st, theta, pitch, radius, original) {
  if (original) return st.camera.position.copy(st.reference.position);
  if (
    st.lastCamera &&
    st.lastCamera[0] === theta &&
    st.lastCamera[1] === pitch &&
    st.lastCamera[2] === radius
  )
    return st.camera.position.copy(st.lastEye);
  let bestPitch = pitch,
    bestDistance = clearance(st, theta, pitch, radius);
  // Look over a roof or rail before shrinking the orbit. Every candidate is swept from the same pivot.
  if (bestDistance < radius - 0.18) {
    let score = bestDistance;
    for (const lift of [0.08, 0.16, 0.26, 0.38, 0.54, 0.72, 0.93]) {
      const angle = Math.min(1.44, pitch + lift),
        d = clearance(st, theta, angle, radius);
      const value = d - radius * 0.36 * lift;
      if (value > score) {
        score = value;
        bestPitch = angle;
        bestDistance = d;
      }
      if (d >= radius - 0.05 || angle === 1.44) break;
    }
  }
  const horiz = Math.cos(bestPitch) * bestDistance;
  st.camera.position.set(
    st.target.x + Math.sin(theta) * horiz,
    st.target.y + Math.sin(bestPitch) * bestDistance,
    st.target.z + Math.cos(theta) * horiz,
  );
  st.lastCamera = [theta, pitch, radius];
  if (!st.lastEye) st.lastEye = new Vector3();
  st.lastEye.copy(st.camera.position);
}
