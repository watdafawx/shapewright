// Pure maths for the ViewCube: directions of faces / edges / corners, naming, 2D projection / hit testing for the canvas cube, and camera-orbit interpolation. No DOM, no three.

export type Vec3 = [number, number, number];
/** a cube region: each component -1, 0 or 1 (camera sits on that side of the shape). Not all zero. */
export type CubeKey = readonly [number, number, number];

/**
 * Minecraft convention (matches the View menu presets): +Y up, front = camera on +Z, back = -Z, right = +X, left = -X.
 * Top / bottom keep a tiny Z offset so the camera knows which way is up on screen.
 */
export const TOP_NUDGE = 0.0001;

/** Camera offset direction (unit vector, from the target to the camera) for a face, edge or corner. */
export function cubeDirection(k: CubeKey): Vec3 {
  let [x, y, z] = k;
  if (x === 0 && y === 0 && z === 0) throw new Error('cubeDirection: zero key');
  if (x === 0 && z === 0) z = TOP_NUDGE; // same sign for top and bottom, like the presets
  const len = Math.hypot(x, y, z);
  // the top / bottom presets are [0, ±1, 0.0001] (not normalised); the length difference is below 1e-8
  return [x / len, y / len, z / len];
}

export function cubeKeyId(k: CubeKey): string { return `${k[0]},${k[1]},${k[2]}`; }

const FACE_NAME: Record<string, string> = { '1,0,0': 'Right', '-1,0,0': 'Left', '0,1,0': 'Top', '0,-1,0': 'Bottom', '0,0,1': 'Front', '0,0,-1': 'Back' };

/** "Front", "Front-Top", "Front-Top-Right" ... : parts ordered front/back, top/bottom, left/right. */
export function cubeName(k: CubeKey): string {
  const parts: string[] = [];
  if (k[2] !== 0) parts.push(k[2] > 0 ? 'Front' : 'Back');
  if (k[1] !== 0) parts.push(k[1] > 0 ? 'Top' : 'Bottom');
  if (k[0] !== 0) parts.push(k[0] > 0 ? 'Right' : 'Left');
  return parts.length === 1 ? FACE_NAME[cubeKeyId(k)] : parts.join('-');
}

/** a face is split in thirds: the outer thirds are edges / corners, the middle is the face itself */
export const THIRD = 1 / 6;

/** the region of the cube under a point on its surface (cube centred on the origin, side 1) */
export function keyAtPoint(p: { x: number; y: number; z: number }): CubeKey {
  const f = (v: number): number => (v > THIRD ? 1 : v < -THIRD ? -1 : 0);
  return [f(p.x), f(p.y), f(p.z)];
}

// ---------------------------------------------------------------------------------------------- 2D projection (the cube is drawn on a plain canvas)

export interface Quat { x: number; y: number; z: number; w: number }

/** rotate `v` by the inverse of the unit quaternion `q` (world direction -> camera space: x right, y up, z toward the viewer) */
export function rotateByInverse(q: Quat, v: Vec3): Vec3 {
  const x = -q.x, y = -q.y, z = -q.z;
  // t = 2 * (q' x v); v' = v + w t + q' x t
  const tx = 2 * (y * v[2] - z * v[1]), ty = 2 * (z * v[0] - x * v[2]), tz = 2 * (x * v[1] - y * v[0]);
  return [
    v[0] + q.w * tx + (y * tz - z * ty),
    v[1] + q.w * ty + (z * tx - x * tz),
    v[2] + q.w * tz + (x * ty - y * tx),
  ];
}

export interface FaceDef {
  label: string;
  /** outward normal */
  n: Vec3;
  /** directions of the label's right and up as seen from outside (u x v = n) */
  u: Vec3;
  v: Vec3;
}

export const CUBE_FACES: readonly FaceDef[] = [
  { label: 'Right', n: [1, 0, 0], u: [0, 0, -1], v: [0, 1, 0] },
  { label: 'Left', n: [-1, 0, 0], u: [0, 0, 1], v: [0, 1, 0] },
  { label: 'Top', n: [0, 1, 0], u: [1, 0, 0], v: [0, 0, -1] },
  { label: 'Bottom', n: [0, -1, 0], u: [1, 0, 0], v: [0, 0, 1] },
  { label: 'Front', n: [0, 0, 1], u: [1, 0, 0], v: [0, 1, 0] },
  { label: 'Back', n: [0, 0, -1], u: [-1, 0, 0], v: [0, 1, 0] },
];

export type P2 = [number, number];
export interface ProjectedFace {
  face: FaceDef;
  /** 1 = facing the viewer, 0 = edge on */
  depth: number;
  /** screen position of the face centre and of one face-width to the right / up (cube side = 1, y grows downward, origin = cube centre) */
  c: P2;
  u: P2;
  v: P2;
  /** the four corners as screen points: (-u,-v), (+u,-v), (+u,+v), (-u,+v) */
  corners: P2[];
}

const screen = (cam: Vec3): P2 => [cam[0], -cam[1]];

/** The faces that face the viewer under camera orientation `q`, farthest first (paint in this order). */
export function projectCube(q: Quat): ProjectedFace[] {
  const out: ProjectedFace[] = [];
  for (const face of CUBE_FACES) {
    const nv = rotateByInverse(q, face.n);
    if (nv[2] < 0.01) continue;
    const c = screen([nv[0] * 0.5, nv[1] * 0.5, nv[2] * 0.5]);
    const u = screen(rotateByInverse(q, face.u)), v = screen(rotateByInverse(q, face.v));
    const at = (a: number, b: number): P2 => [c[0] + 0.5 * (a * u[0] + b * v[0]), c[1] + 0.5 * (a * u[1] + b * v[1])];
    out.push({ face, depth: nv[2], c, u, v, corners: [at(-1, -1), at(1, -1), at(1, 1), at(-1, 1)] });
  }
  return out.sort((a, b) => a.depth - b.depth);
}

/** The cube region under screen point (x, y) (cube side = 1, origin = cube centre, y downward), or null off the cube. */
export function cubeHit(q: Quat, x: number, y: number): CubeKey | null {
  const faces = projectCube(q);
  for (let i = faces.length - 1; i >= 0; i--) {
    const f = faces[i];
    const det = f.u[0] * f.v[1] - f.u[1] * f.v[0];
    if (Math.abs(det) < 1e-9) continue;
    const dx = x - f.c[0], dy = y - f.c[1];
    const a = (dx * f.v[1] - dy * f.v[0]) / det, b = (f.u[0] * dy - f.u[1] * dx) / det;
    if (Math.abs(a) > 0.5 || Math.abs(b) > 0.5) continue;
    const { n, u, v } = f.face;
    return keyAtPoint({ x: n[0] * 0.5 + u[0] * a + v[0] * b, y: n[1] * 0.5 + u[1] * a + v[1] * b, z: n[2] * 0.5 + u[2] * a + v[2] * b });
  }
  return null;
}

/** Screen polygons (one per visible face the region touches) that highlight region `key`: the hovered third(s) of each face. */
export function hotPolygons(q: Quat, key: CubeKey): P2[][] {
  const polys: P2[][] = [];
  for (const f of projectCube(q)) {
    const n = f.face.n;
    const a = n[0] !== 0 ? 0 : n[1] !== 0 ? 1 : 2;
    if (key[a] !== n[a]) continue; // the region does not reach this face
    const b = (a + 1) % 3, c = (a + 2) % 3;
    const range = (k: number): [number, number] => (k === 0 ? [-THIRD, THIRD] : k > 0 ? [THIRD, 0.5] : [-0.5, -THIRD]);
    const rb = range(key[b]), rc = range(key[c]);
    const pt = (vb: number, vc: number): P2 => {
      const w: Vec3 = [0, 0, 0];
      w[a] = n[a] * 0.5; w[b] = vb; w[c] = vc;
      return screen(rotateByInverse(q, w));
    };
    polys.push([pt(rb[0], rc[0]), pt(rb[1], rc[0]), pt(rb[1], rc[1]), pt(rb[0], rc[1])]);
  }
  return polys;
}

// ---------------------------------------------------------------------------------------------- orbit maths

/** Camera position relative to the target as spherical angles: az = atan2(x, z), pol = angle from +Y. */
export interface OrbitPose { az: number; pol: number; dist: number; }

const EPS = 1e-4;
export function poseFromOffset(x: number, y: number, z: number): OrbitPose {
  const dist = Math.hypot(x, y, z) || 1;
  const pol = Math.acos(Math.max(-1, Math.min(1, y / dist)));
  return { az: Math.atan2(x, z), pol: Math.max(EPS, Math.min(Math.PI - EPS, pol)), dist };
}

export function offsetFromPose(p: OrbitPose): Vec3 {
  const s = Math.sin(p.pol) * p.dist;
  return [s * Math.sin(p.az), Math.cos(p.pol) * p.dist, s * Math.cos(p.az)];
}

/** Shortest signed angular difference b - a, in (-PI, PI]. */
export function angleDelta(a: number, b: number): number {
  let d = (b - a) % (2 * Math.PI);
  if (d > Math.PI) d -= 2 * Math.PI;
  else if (d <= -Math.PI) d += 2 * Math.PI;
  return d;
}

/** Orbit interpolation along the shortest azimuth path (plain slerp is undefined between opposite views like front / back). */
export function lerpPose(a: OrbitPose, b: OrbitPose, t: number): OrbitPose {
  return {
    az: a.az + angleDelta(a.az, b.az) * t,
    pol: a.pol + (b.pol - a.pol) * t,
    dist: a.dist + (b.dist - a.dist) * t,
  };
}

export const easeOutCubic = (t: number): number => 1 - Math.pow(1 - Math.max(0, Math.min(1, t)), 3);

/** Quick turn: the pose rotated by `quarters` * 90 degrees around the vertical axis. */
export function quickTurn(p: OrbitPose, quarters: number): OrbitPose {
  return { ...p, az: p.az + quarters * (Math.PI / 2) };
}

/** Free orbit by a pixel drag on the cube (dx right turns the view like dragging the scene, dy tilts). */
export function dragPose(p: OrbitPose, dx: number, dy: number, radPerPx = 0.012): OrbitPose {
  return { ...p, az: p.az - dx * radPerPx, pol: Math.max(EPS, Math.min(Math.PI - EPS, p.pol - dy * radPerPx)) };
}
