import { describe, expect, it } from 'vitest';
import * as THREE from 'three';
import {
  angleDelta, cubeDirection, cubeHit, cubeName, dragPose, easeOutCubic, hotPolygons, keyAtPoint, lerpPose, offsetFromPose,
  poseFromOffset, projectCube, quickTurn, rotateByInverse, type CubeKey,
} from '../src/render/viewCubeLogic';

/** the 26 regions (6 faces, 12 edges, 8 corners) */
function allKeys(): CubeKey[] {
  const out: CubeKey[] = [];
  for (let x = -1; x <= 1; x++) for (let y = -1; y <= 1; y++) for (let z = -1; z <= 1; z++) if (x || y || z) out.push([x, y, z]);
  return out;
}
const kind = (k: CubeKey): 'face' | 'edge' | 'corner' => ({ 1: 'face', 2: 'edge', 3: 'corner' } as const)[(Math.abs(k[0]) + Math.abs(k[1]) + Math.abs(k[2])) as 1 | 2 | 3];
/** camera orientation looking at the origin from a position (y up) */
function camQ(pos: [number, number, number]): { x: number; y: number; z: number; w: number } {
  const c = new THREE.PerspectiveCamera();
  c.position.set(...pos); c.lookAt(0, 0, 0); c.updateMatrixWorld();
  return c.quaternion;
}

describe('cube directions', () => {
  it('faces match the View menu presets', () => {
    expect(cubeDirection([0, 0, 1])).toEqual([0, 0, 1]); // front
    expect(cubeDirection([0, 0, -1])).toEqual([0, 0, -1]); // back
    expect(cubeDirection([1, 0, 0])).toEqual([1, 0, 0]); // right
    expect(cubeDirection([-1, 0, 0])).toEqual([-1, 0, 0]); // left
    const top = cubeDirection([0, 1, 0]), bottom = cubeDirection([0, -1, 0]);
    expect(top[1]).toBeCloseTo(1, 6); expect(top[2]).toBeGreaterThan(0);
    expect(bottom[1]).toBeCloseTo(-1, 6); expect(bottom[2]).toBeGreaterThan(0);
  });
  it('edges and corners are unit vectors on the right side', () => {
    expect(cubeDirection([1, 1, 0]).map((n) => +n.toFixed(9))).toEqual([+Math.SQRT1_2.toFixed(9), +Math.SQRT1_2.toFixed(9), 0]);
    const c = cubeDirection([-1, 1, 1]);
    expect(Math.hypot(...c)).toBeCloseTo(1, 12);
    expect(c[0]).toBeLessThan(0); expect(c[1]).toBeGreaterThan(0); expect(c[2]).toBeGreaterThan(0);
    for (const k of allKeys()) expect(Math.hypot(...cubeDirection(k))).toBeCloseTo(1, 9);
  });
  it('26 regions, correct kinds and names', () => {
    const keys = allKeys();
    expect(keys).toHaveLength(26);
    expect(keys.filter((k) => kind(k) === 'face')).toHaveLength(6);
    expect(keys.filter((k) => kind(k) === 'edge')).toHaveLength(12);
    expect(keys.filter((k) => kind(k) === 'corner')).toHaveLength(8);
    expect(cubeName([0, 0, 1])).toBe('Front');
    expect(cubeName([0, 1, 0])).toBe('Top');
    expect(cubeName([-1, 0, 0])).toBe('Left');
    expect(cubeName([1, 1, 0])).toBe('Top-Right');
    expect(cubeName([-1, -1, -1])).toBe('Back-Bottom-Left');
    expect(new Set(keys.map(cubeName)).size).toBe(26);
  });
});

describe('orbit maths', () => {
  it('pose <-> offset roundtrip', () => {
    for (const o of [[3, 4, 5], [-2, 1, -7], [0, 5, 0.0001], [1, -1, 1]] as [number, number, number][]) {
      const p = poseFromOffset(...o);
      const b = offsetFromPose(p);
      expect(b[0]).toBeCloseTo(o[0], 3); expect(b[1]).toBeCloseTo(o[1], 3); expect(b[2]).toBeCloseTo(o[2], 3);
    }
  });
  it('front is azimuth 0, right +90, back 180', () => {
    expect(poseFromOffset(0, 0, 5).az).toBeCloseTo(0);
    expect(poseFromOffset(5, 0, 0).az).toBeCloseTo(Math.PI / 2);
    expect(Math.abs(poseFromOffset(0, 0, -5).az)).toBeCloseTo(Math.PI);
  });
  it('angleDelta takes the short way', () => {
    expect(angleDelta(0.1, 2 * Math.PI - 0.1)).toBeCloseTo(-0.2);
    expect(angleDelta(-3, 3)).toBeCloseTo(6 - 2 * Math.PI);
  });
  it('lerpPose endpoints and midpoint', () => {
    const a = poseFromOffset(0, 0, 10), b = poseFromOffset(10, 0, 0);
    expect(lerpPose(a, b, 0).az).toBeCloseTo(a.az);
    expect(lerpPose(a, b, 1).az).toBeCloseTo(b.az);
    expect(lerpPose(a, b, 0.5).az).toBeCloseTo(Math.PI / 4);
    // wrap-around: 170deg -> -170deg passes through 180, not through 0
    const p = lerpPose({ az: 2.97, pol: 1, dist: 4 }, { az: -2.97, pol: 2, dist: 8 }, 0.5);
    expect(Math.abs(p.az)).toBeGreaterThan(3); expect(p.pol).toBeCloseTo(1.5); expect(p.dist).toBeCloseTo(6);
  });
  it('quickTurn adds quarter turns, drag moves like OrbitControls', () => {
    const p = poseFromOffset(0, 3, 6);
    expect(quickTurn(p, 1).az).toBeCloseTo(p.az + Math.PI / 2);
    expect(quickTurn(p, -2).az).toBeCloseTo(p.az - Math.PI);
    expect(dragPose(p, 10, 0).az).toBeLessThan(p.az);
    expect(dragPose(p, 0, 10).pol).toBeLessThan(p.pol);
    expect(dragPose(p, 0, -1e6).pol).toBeLessThan(Math.PI);
    expect(dragPose(p, 0, 1e6).pol).toBeGreaterThan(0);
  });
  it('easing', () => {
    expect(easeOutCubic(0)).toBe(0); expect(easeOutCubic(1)).toBe(1); expect(easeOutCubic(2)).toBe(1);
    expect(easeOutCubic(0.5)).toBeGreaterThan(0.5);
  });
});

describe('cube hover regions', () => {
  it('maps a point on the surface to face / edge / corner', () => {
    expect(keyAtPoint({ x: 0, y: 0, z: 0.5 })).toEqual([0, 0, 1]);
    expect(keyAtPoint({ x: 0.4, y: 0, z: 0.5 })).toEqual([1, 0, 1]);
    expect(keyAtPoint({ x: -0.4, y: 0.45, z: 0.5 })).toEqual([-1, 1, 1]);
    expect(keyAtPoint({ x: 0.1, y: -0.5, z: -0.1 })).toEqual([0, -1, 0]);
  });
});

describe('2D cube projection', () => {
  it('rotateByInverse undoes the camera rotation', () => {
    const q = camQ([3, 2, 5]);
    const v = rotateByInverse(q, [0, 0, 1]);
    // the camera looks along -z of its own space, toward the origin: the origin direction (-pos) maps to (0, 0, -1)
    const toOrigin = rotateByInverse(q, [-3 / Math.hypot(3, 2, 5), -2 / Math.hypot(3, 2, 5), -5 / Math.hypot(3, 2, 5)]);
    expect(toOrigin[2]).toBeCloseTo(-1, 6);
    expect(Math.hypot(...v)).toBeCloseTo(1, 9);
  });
  it('front view shows only the front face, centred', () => {
    const q = camQ([0, 0, 5]);
    const faces = projectCube(q);
    expect(faces).toHaveLength(1);
    expect(faces[0].face.label).toBe('Front');
    expect(faces[0].c[0]).toBeCloseTo(0, 9);
    // label axes: right is +x on screen, up is -y on screen (y grows downward)
    expect(faces[0].u[0]).toBeCloseTo(1, 9);
    expect(faces[0].v[1]).toBeCloseTo(-1, 9);
  });
  it('an iso view shows three faces, nearest last', () => {
    const faces = projectCube(camQ([1, 1, 1]));
    expect(faces.map((f) => f.face.label).sort()).toEqual(['Front', 'Right', 'Top']);
    expect(faces[0].depth).toBeLessThanOrEqual(faces[2].depth);
  });
  it('hit testing agrees with the face names from the front', () => {
    const q = camQ([0, 0, 5]);
    expect(cubeHit(q, 0, 0)).toEqual([0, 0, 1]);
    expect(cubeHit(q, 0.4, -0.4)).toEqual([1, 1, 1]); // right and up on screen = +x, +y
    expect(cubeHit(q, -0.4, 0.4)).toEqual([-1, -1, 1]);
    expect(cubeHit(q, 0.4, 0)).toEqual([1, 0, 1]);
    expect(cubeHit(q, 0.6, 0)).toBeNull();
    expect(cubeHit(q, 0, 0.7)).toBeNull();
  });
  it('the iso centre is the nearest corner; the Top face hit has +y', () => {
    const q = camQ([1, 1, 1]);
    expect(cubeHit(q, 0, 0)).toEqual([1, 1, 1]);
    const top = projectCube(q).find((f) => f.face.label === 'Top')!;
    const k = cubeHit(q, top.c[0], top.c[1])!;
    expect(k).toEqual([0, 1, 0]);
  });
  it('the top view puts Back at the top of the screen and Front at the bottom', () => {
    const q = camQ([0, 5, 0.0001]);
    expect(cubeHit(q, 0, 0)).toEqual([0, 1, 0]);
    expect(cubeHit(q, 0, -0.45)).toEqual([0, 1, -1]); // screen up = -z (back)
    expect(cubeHit(q, 0, 0.45)).toEqual([0, 1, 1]);
  });
  it('every hit region has a polygon on a visible face; hot polygons stay inside the cube outline', () => {
    const q = camQ([2, 1.5, 3]);
    let hits = 0;
    for (let y = -0.8; y <= 0.8; y += 0.05) for (let x = -0.8; x <= 0.8; x += 0.05) {
      const k = cubeHit(q, x, y);
      if (!k) continue;
      hits++;
      const polys = hotPolygons(q, k);
      expect(polys.length).toBeGreaterThan(0);
      for (const p of polys) for (const pt of p) expect(Math.hypot(pt[0], pt[1])).toBeLessThan(0.87);
    }
    expect(hits).toBeGreaterThan(100);
  });
  it('face hover polygon is the middle ninth of the face', () => {
    const q = camQ([0, 0, 5]);
    const [poly] = hotPolygons(q, [0, 0, 1]);
    const xs = poly.map((p) => p[0]), ys = poly.map((p) => p[1]);
    expect(Math.max(...xs) - Math.min(...xs)).toBeCloseTo(1 / 3, 9);
    expect(Math.max(...ys) - Math.min(...ys)).toBeCloseTo(1 / 3, 9);
  });
});
