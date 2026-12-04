import { describe, expect, it } from 'vitest';
import * as THREE from 'three';
import {
  allCubeKeys, angleDelta, cubeDirection, cubeKeyId, cubeKind, cubeName, dragPose, easeOutCubic, faceCellKey, lerpPose, offsetFromPose,
  poseFromOffset, quickTurn, type CubeFace, type CubeKey,
} from '../src/render/viewCubeLogic';
import { cubeMatrixCss } from '../src/ui/viewCube';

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
    for (const k of allCubeKeys()) expect(Math.hypot(...cubeDirection(k))).toBeCloseTo(1, 9);
  });
  it('26 regions, correct kinds and names', () => {
    const keys = allCubeKeys();
    expect(keys).toHaveLength(26);
    expect(keys.filter((k) => cubeKind(k) === 'face')).toHaveLength(6);
    expect(keys.filter((k) => cubeKind(k) === 'edge')).toHaveLength(12);
    expect(keys.filter((k) => cubeKind(k) === 'corner')).toHaveLength(8);
    expect(cubeName([0, 0, 1])).toBe('Front');
    expect(cubeName([0, 1, 0])).toBe('Top');
    expect(cubeName([-1, 0, 0])).toBe('Left');
    expect(cubeName([1, 1, 0])).toBe('Top-Right');
    expect(cubeName([-1, -1, -1])).toBe('Back-Bottom-Left');
    expect(new Set(keys.map(cubeName)).size).toBe(26);
  });
  it('every region appears on the right number of drawn cells, each on a face it touches', () => {
    const faces: CubeFace[] = ['front', 'back', 'right', 'left', 'top', 'bottom'];
    const seen = new Map<string, number>();
    for (const f of faces) for (let r = -1; r <= 1; r++) for (let c = -1; c <= 1; c++) {
      const k = faceCellKey(f, c, r);
      seen.set(cubeKeyId(k), (seen.get(cubeKeyId(k)) ?? 0) + 1);
      // the cell's normal axis component is the face normal
      const normal: Record<CubeFace, CubeKey> = { front: [0, 0, 1], back: [0, 0, -1], right: [1, 0, 0], left: [-1, 0, 0], top: [0, 1, 0], bottom: [0, -1, 0] };
      const n = normal[f];
      expect(k[0] * n[0] + k[1] * n[1] + k[2] * n[2]).toBe(1);
    }
    for (const k of allCubeKeys()) expect(seen.get(cubeKeyId(k))).toBe({ face: 1, edge: 2, corner: 3 }[cubeKind(k)]);
  });
  it('adjacent cells on a face are spatially adjacent (no mirrored mapping)', () => {
    // front face: right column is +X, top row is +Y
    expect(faceCellKey('front', 1, -1)).toEqual([1, 1, 1]);
    // right face seen from +X: its left column is the front side (+Z), top row is up
    expect(faceCellKey('right', -1, -1)).toEqual([1, 1, 1]);
    expect(faceCellKey('back', -1, -1)).toEqual([1, 1, -1]);
    expect(faceCellKey('left', -1, -1)).toEqual([-1, 1, -1]);
    expect(faceCellKey('top', -1, 1)).toEqual([-1, 1, 1]); // bottom-left of top as drawn = front-left
    expect(faceCellKey('bottom', -1, -1)).toEqual([-1, -1, 1]);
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

describe('cube CSS matrix', () => {
  const parse = (css: string): THREE.Matrix4 => new THREE.Matrix4().fromArray(css.slice(9, -1).split(',').map(Number));
  it('identity camera -> identity matrix', () => {
    expect(parse(cubeMatrixCss(new THREE.Quaternion()))).toEqual(new THREE.Matrix4());
  });
  it('the face the camera looks at points to the viewer (+Z in CSS)', () => {
    const cam = new THREE.PerspectiveCamera();
    const cssNormal: Record<string, THREE.Vector3> = { // CSS (Y down) normals of the face elements
      right: new THREE.Vector3(1, 0, 0), left: new THREE.Vector3(-1, 0, 0), top: new THREE.Vector3(0, -1, 0), front: new THREE.Vector3(0, 0, 1), back: new THREE.Vector3(0, 0, -1),
    };
    const views: [string, [number, number, number]][] = [['right', [9, 0, 0]], ['left', [-9, 0, 0]], ['top', [0, 9, 0.001]], ['front', [0, 0, 9]], ['back', [0, 0, -9]]];
    for (const [face, pos] of views) {
      cam.position.set(...pos); cam.lookAt(0, 0, 0); cam.updateMatrixWorld();
      const m = parse(cubeMatrixCss(cam.quaternion));
      const n = cssNormal[face].clone().applyMatrix4(m);
      expect(n.z, face).toBeGreaterThan(0.99);
    }
  });
  it('world up stays up on screen (CSS -Y) for a tilted camera', () => {
    const cam = new THREE.PerspectiveCamera();
    cam.position.set(5, 4, 6); cam.lookAt(0, 0, 0); cam.updateMatrixWorld();
    const up = new THREE.Vector3(0, -1, 0).applyMatrix4(parse(cubeMatrixCss(cam.quaternion)));
    expect(up.y).toBeLessThan(0);
  });
});
