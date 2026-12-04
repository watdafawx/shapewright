// Pure maths for the ViewCube: directions of faces / edges / corners, naming, and camera-orbit interpolation. No DOM, no three.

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

/** The 26 regions (6 faces, 12 edges, 8 corners). */
export function allCubeKeys(): CubeKey[] {
  const out: CubeKey[] = [];
  for (let x = -1; x <= 1; x++) for (let y = -1; y <= 1; y++) for (let z = -1; z <= 1; z++) if (x || y || z) out.push([x, y, z]);
  return out;
}

/** 'face' | 'edge' | 'corner' by number of non-zero components */
export function cubeKind(k: CubeKey): 'face' | 'edge' | 'corner' {
  const n = Math.abs(k[0]) + Math.abs(k[1]) + Math.abs(k[2]);
  return n === 1 ? 'face' : n === 2 ? 'edge' : 'corner';
}

/**
 * The 3x3 cells of one cube face: for a face (outward normal `n`) and cell column c / row r (-1..1, left to right and top to bottom
 * as drawn), the region key it triggers. `face` is one of the six names used by the CSS transforms in viewCube.ts.
 */
export type CubeFace = 'front' | 'back' | 'right' | 'left' | 'top' | 'bottom';
export function faceCellKey(face: CubeFace, c: number, r: number): CubeKey {
  switch (face) {
    case 'front': return [c, -r, 1];
    case 'back': return [-c, -r, -1];
    case 'right': return [1, -r, -c];
    case 'left': return [-1, -r, c];
    case 'top': return [c, 1, r];
    case 'bottom': return [c, -1, -r];
  }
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
