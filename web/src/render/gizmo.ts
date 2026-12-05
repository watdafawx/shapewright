// Transform gizmo for the 3D view: move arrows, rotate rings and scale handles, like a 3D package. It only measures the drag
// (blocks moved, degrees turned, factor scaled); the caller decides what that means for the model.

import * as THREE from 'three';
import type { VoxelView } from './index';
import { TouchTracker, secondFingerCancels } from '../ui/touchMode';

export type GizmoMode = 'move' | 'rotate' | 'scale';
/** 'cancel': Esc or right-click during a drag; the caller restores the state from before the drag */
export type GizmoPhase = 'start' | 'move' | 'end' | 'cancel';
export interface GizmoDrag {
  mode: GizmoMode;
  /** 0 x, 1 y, 2 z */
  axis: 0 | 1 | 2;
  /** move: blocks along the axis; rotate: degrees (-180..180, right-handed about the axis); scale: factor (1 = unchanged), uniform (axis is 0) or along `axis` */
  value: number;
  /** scale only: true for the centre cube (all three axes), false for an axis handle */
  uniform?: boolean;
  /** planar move (a small square at the origin): `axis` is the axis the plane leaves out, `delta` the blocks moved on every axis (0 on the left-out one) */
  plane?: boolean;
  delta?: [number, number, number];
}

const COLORS = [0xe5484d, 0x30a46c, 0x3e63dd];
const HOVER = [0xff8589, 0x6cdba0, 0x8da4ff];
const UNIFORM = 0xe6e6e6;
const UNIFORM_HOVER = 0xffffff;
const DIRS = [new THREE.Vector3(1, 0, 0), new THREE.Vector3(0, 1, 0), new THREE.Vector3(0, 0, 1)];
/** plane basis for rotation about each axis, U x V = axis */
const BASIS: [THREE.Vector3, THREE.Vector3][] = [[DIRS[1], DIRS[2]], [DIRS[2], DIRS[0]], [DIRS[0], DIRS[1]]];
/** on-screen size of the gizmo as a fraction of the view height */
const SCREEN_FRACTION = 0.16;

function mat(i: number): THREE.MeshBasicMaterial {
  const m = new THREE.MeshBasicMaterial({ color: COLORS[i], depthTest: false, depthWrite: false, transparent: true, opacity: 0.95 });
  return m;
}

export class Gizmo {
  readonly group = new THREE.Group();
  mode: GizmoMode = 'move';
  /** reports a drag; the same object shape on start (value 0 / 1), move and end */
  onDrag: ((d: GizmoDrag, phase: GizmoPhase) => void) | null = null;

  private groups: Record<GizmoMode, THREE.Group> = { move: new THREE.Group(), rotate: new THREE.Group(), scale: new THREE.Group() };
  private handles: THREE.Mesh[] = [];
  private raycaster = new THREE.Raycaster();
  private center = new THREE.Vector3();
  private active: { axis: 0 | 1 | 2; mode: GizmoMode; start: number; pointerId: number; plane?: boolean; startPt?: [number, number]; uniform?: boolean } | null = null;
  /** the handles are shown dimmed and cannot be grabbed */
  private locked = false;
  /** swallow the context menu that follows a right-click cancel */
  private swallowMenu = false;
  /** fingers down on the view: a second one during a drag cancels it so the pinch / pan can proceed */
  private touches = new TouchTracker();
  private guide: THREE.Line;
  private hover: THREE.Mesh | null = null;
  private disposed = false;
  private prevBeforeRender: (() => void) | null = null;
  private wrappedBeforeRender: (() => void) | null = null;

  constructor(private view: VoxelView) {
    this.raycaster.params.Line = { threshold: 0.1 };
    this.group.visible = false;
    this.group.renderOrder = 1000;
    // dashed axis guide while moving (in the scene, not the gizmo group: it is not scaled to screen size)
    const gg = new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(-2000, 0, 0), new THREE.Vector3(2000, 0, 0)]);
    this.guide = new THREE.Line(gg, new THREE.LineDashedMaterial({ color: 0xffffff, dashSize: 1, gapSize: 0.8, depthTest: false, transparent: true, opacity: 0.75 }));
    this.guide.computeLineDistances();
    this.guide.visible = false;
    this.guide.renderOrder = 999;
    view.scene.add(this.guide);
    for (let a = 0; a < 3; a++) this.build(a as 0 | 1 | 2);
    for (const m of ['move', 'rotate', 'scale'] as const) this.group.add(this.groups[m]);
    this.setMode('move');
    view.scene.add(this.group);
    const c = view.canvas;
    window.addEventListener('pointerdown', this.onDown, true);
    window.addEventListener('pointermove', this.onMove);
    window.addEventListener('pointerup', this.onUp);
    window.addEventListener('pointercancel', this.onUp);
    window.addEventListener('keydown', this.onKey, true);
    window.addEventListener('contextmenu', this.onMenu, true);
    c.addEventListener('pointerleave', this.clearHover);
    const prev = view.beforeRender;
    this.prevBeforeRender = prev;
    this.wrappedBeforeRender = () => { prev?.(); this.fit(); };
    view.beforeRender = this.wrappedBeforeRender;
  }

  setCenter(c: readonly [number, number, number] | null): void {
    this.group.visible = !!c;
    if (c) { this.center.set(c[0], c[1], c[2]); this.group.position.copy(this.center); this.fit(); }
    this.view.invalidate();
  }

  setMode(m: GizmoMode): void {
    this.mode = m;
    for (const k of ['move', 'rotate', 'scale'] as const) this.groups[k].visible = k === m;
    this.view.invalidate();
  }

  get dragging(): boolean { return !!this.active; }

  /** Dims the handles and stops them being grabbed (the selected shape cannot take this transform). */
  setLocked(on: boolean): void {
    if (this.locked === on) return;
    this.locked = on;
    for (const h of this.handles) {
      const mm = h.material as THREE.MeshBasicMaterial;
      if (mm.visible) mm.opacity = on ? 0.22 : (h.userData.baseOpacity as number | undefined) ?? 0.95;
    }
    if (on) this.setHover(null);
    this.view.invalidate();
  }

  /** Abort the running drag: Esc or right-click. The caller gets phase 'cancel' and puts the model back. */
  cancel(): boolean {
    const act = this.active;
    if (!act) return false;
    this.finishDrag(act);
    this.onDrag?.(this.report(act, null), 'cancel');
    return true;
  }

  private finishDrag(act: NonNullable<Gizmo['active']>): void {
    this.active = null;
    this.guide.visible = false;
    this.view.controls.enabled = true;
    try { this.view.canvas.releasePointerCapture(act.pointerId); } catch { /* not captured */ }
    this.view.invalidate();
  }

  private build(a: 0 | 1 | 2): void {
    const dir = DIRS[a];
    const quat = new THREE.Quaternion().setFromUnitVectors(new THREE.Vector3(0, 1, 0), dir);
    const tag = (m: THREE.Mesh, mode: GizmoMode): void => { m.userData = { axis: a, mode }; m.renderOrder = 1000; this.handles.push(m); };
    // move: shaft + cone (a fat invisible cylinder makes it easy to grab)
    const shaft = new THREE.Mesh(new THREE.CylinderGeometry(0.035, 0.035, 0.7, 8), mat(a));
    shaft.position.copy(dir).multiplyScalar(0.45); shaft.quaternion.copy(quat);
    const cone = new THREE.Mesh(new THREE.ConeGeometry(0.1, 0.3, 14), mat(a));
    cone.position.copy(dir).multiplyScalar(1.0); cone.quaternion.copy(quat);
    const grab = new THREE.Mesh(new THREE.CylinderGeometry(0.12, 0.12, 1.2, 6), new THREE.MeshBasicMaterial({ visible: false }));
    grab.position.copy(dir).multiplyScalar(0.65); grab.quaternion.copy(quat);
    for (const m of [shaft, cone, grab]) { tag(m, 'move'); this.groups.move.add(m); }
    // planar move: a small square in the plane that leaves axis `a` out (XY = z, XZ = y, YZ = x), tucked in the corner between the other two arrows
    const u = DIRS[(a + 1) % 3], v = DIRS[(a + 2) % 3];
    const pq = new THREE.Quaternion().setFromUnitVectors(new THREE.Vector3(0, 0, 1), dir);
    const planeMat = new THREE.MeshBasicMaterial({ color: COLORS[a], depthTest: false, depthWrite: false, transparent: true, opacity: 0.5, side: THREE.DoubleSide });
    const square = new THREE.Mesh(new THREE.PlaneGeometry(0.24, 0.24), planeMat);
    const squareGrab = new THREE.Mesh(new THREE.PlaneGeometry(0.34, 0.34), new THREE.MeshBasicMaterial({ visible: false, side: THREE.DoubleSide }));
    for (const m of [square, squareGrab]) {
      m.position.copy(u).add(v).multiplyScalar(0.3); m.quaternion.copy(pq);
      tag(m, 'move'); m.userData.plane = true;
      this.groups.move.add(m);
    }
    square.userData.baseOpacity = 0.5;
    // rotate: a ring in the plane perpendicular to the axis
    const ring = new THREE.Mesh(new THREE.TorusGeometry(1, 0.025, 8, 64), mat(a));
    ring.quaternion.setFromUnitVectors(new THREE.Vector3(0, 0, 1), dir);
    const ringGrab = new THREE.Mesh(new THREE.TorusGeometry(1, 0.1, 6, 48), new THREE.MeshBasicMaterial({ visible: false }));
    ringGrab.quaternion.copy(ring.quaternion);
    for (const m of [ring, ringGrab]) { tag(m, 'rotate'); this.groups.rotate.add(m); }
    // scale: a stem with a small cube at its end per axis (stretches that axis only), and one cube in the middle (all three axes)
    const stem = new THREE.Mesh(new THREE.CylinderGeometry(0.03, 0.03, 0.8, 8), mat(a));
    stem.position.copy(dir).multiplyScalar(0.5); stem.quaternion.copy(quat);
    const tip = new THREE.Mesh(new THREE.BoxGeometry(0.2, 0.2, 0.2), mat(a));
    tip.position.copy(dir).multiplyScalar(1.0);
    const tipGrab = new THREE.Mesh(new THREE.BoxGeometry(0.36, 0.36, 0.36), new THREE.MeshBasicMaterial({ visible: false }));
    tipGrab.position.copy(dir).multiplyScalar(1.0);
    const stemGrab = new THREE.Mesh(new THREE.CylinderGeometry(0.1, 0.1, 0.8, 6), new THREE.MeshBasicMaterial({ visible: false }));
    stemGrab.position.copy(dir).multiplyScalar(0.5); stemGrab.quaternion.copy(quat);
    for (const m of [stem, tip, tipGrab, stemGrab]) { tag(m, 'scale'); this.groups.scale.add(m); }
    if (a === 0) {
      const cube = new THREE.Mesh(new THREE.BoxGeometry(0.36, 0.36, 0.36), new THREE.MeshBasicMaterial({ color: UNIFORM, depthTest: false, depthWrite: false, transparent: true, opacity: 0.95 }));
      const cubeGrab = new THREE.Mesh(new THREE.BoxGeometry(0.6, 0.6, 0.6), new THREE.MeshBasicMaterial({ visible: false }));
      for (const m of [cube, cubeGrab]) { tag(m, 'scale'); m.userData.uniform = true; this.groups.scale.add(m); }
    }
  }

  /** constant on-screen size */
  private fit(): void {
    if (!this.group.visible) return;
    const cam = this.view.camera;
    const dist = cam.position.distanceTo(this.center);
    const h = this.view.canvas.clientHeight || 1;
    const world = 2 * dist * Math.tan(THREE.MathUtils.degToRad(cam.fov) / 2) * SCREEN_FRACTION;
    this.group.scale.setScalar(Math.max(world, 0.01));
    this.group.updateMatrixWorld(true);
    const dm = this.guide.material as THREE.LineDashedMaterial;
    dm.dashSize = Math.max(world * 0.12, 0.05); dm.gapSize = dm.dashSize * 0.8;
    void h;
  }

  private ray(e: PointerEvent): THREE.Ray {
    const r = this.view.canvas.getBoundingClientRect();
    const ndc = new THREE.Vector2(((e.clientX - r.left) / r.width) * 2 - 1, -(((e.clientY - r.top) / r.height) * 2 - 1));
    this.raycaster.setFromCamera(ndc, this.view.camera);
    return this.raycaster.ray;
  }

  private hit(e: PointerEvent): THREE.Mesh | null {
    if (!this.group.visible || this.locked) return null;
    this.ray(e);
    const list = this.handles.filter((m) => m.userData.mode === this.mode);
    const hits = this.raycaster.intersectObjects(list, false);
    return (hits[0]?.object as THREE.Mesh | undefined) ?? null;
  }

  /** parameter along the axis line (through the gizmo centre) closest to the mouse ray */
  private along(ray: THREE.Ray, a: number): number | null {
    const u = DIRS[a], v = ray.direction;
    const w0 = this.center.clone().sub(ray.origin);
    const b = u.dot(v), d = u.dot(w0), e = v.dot(w0);
    const den = 1 - b * b;
    if (den < 1e-4) return null;
    return (b * e - d) / den;
  }

  /** angle of the mouse ray hit on the plane perpendicular to the axis */
  private angle(ray: THREE.Ray, a: number): number | null {
    const n = DIRS[a];
    const den = ray.direction.dot(n);
    if (Math.abs(den) < 1e-4) return null;
    const t = this.center.clone().sub(ray.origin).dot(n) / den;
    const p = ray.origin.clone().addScaledVector(ray.direction, t).sub(this.center);
    const [U, V] = BASIS[a];
    return Math.atan2(p.dot(V), p.dot(U));
  }

  /** where the mouse ray meets the plane that leaves axis `a` out, as offsets along the next two axes (a+1, a+2) from the centre */
  private onPlane(ray: THREE.Ray, a: number): [number, number] | null {
    const n = DIRS[a];
    const den = ray.direction.dot(n);
    if (Math.abs(den) < 1e-4) return null;
    const t = this.center.clone().sub(ray.origin).dot(n) / den;
    const p = ray.origin.clone().addScaledVector(ray.direction, t).sub(this.center);
    return [p.dot(DIRS[(a + 1) % 3]), p.dot(DIRS[(a + 2) % 3])];
  }

  /** Pixels one block along x, y and z covers at the gizmo centre (client pixels, y down); null while the gizmo is hidden. For modal keyboard transforms. */
  screenAxes(): [[number, number], [number, number], [number, number]] | null {
    if (!this.group.visible) return null;
    const r = this.view.canvas.getBoundingClientRect();
    const at = (p: THREE.Vector3): [number, number] => { const q = p.clone().project(this.view.camera); return [((q.x + 1) / 2) * r.width, ((1 - q.y) / 2) * r.height]; };
    const o = at(this.center);
    return DIRS.map((d) => { const q = at(this.center.clone().add(d)); return [q[0] - o[0], q[1] - o[1]] as [number, number]; }) as [[number, number], [number, number], [number, number]];
  }

  /** the drag event for `act` at the pointer `e` (null: the start / cancel values) */
  private report(act: NonNullable<Gizmo['active']>, e: PointerEvent | null): GizmoDrag {
    if (act.plane) {
      const delta: [number, number, number] = [0, 0, 0];
      const pt = e ? this.onPlane(this.ray(e), act.axis) : null;
      if (pt && act.startPt) { delta[(act.axis + 1) % 3] = pt[0] - act.startPt[0]; delta[(act.axis + 2) % 3] = pt[1] - act.startPt[1]; }
      return { mode: 'move', axis: act.axis, value: 0, plane: true, delta };
    }
    const v = e ? this.measure(e) : null;
    return { mode: act.mode, axis: act.mode === 'scale' && act.uniform ? 0 : act.axis, value: v ?? (act.mode === 'scale' ? 1 : 0), ...(act.mode === 'scale' ? { uniform: !!act.uniform } : {}) };
  }

  /** pixel distance from the pointer to the gizmo centre */
  private screenDist(e: PointerEvent): number {
    const r = this.view.canvas.getBoundingClientRect();
    const p = this.center.clone().project(this.view.camera);
    return Math.hypot(e.clientX - (r.left + ((p.x + 1) / 2) * r.width), e.clientY - (r.top + ((1 - p.y) / 2) * r.height));
  }

  private measure(e: PointerEvent): number | null {
    const act = this.active;
    if (!act) return null;
    if (act.mode === 'scale' && act.uniform) {
      // uniform: grows as the cursor moves away from the gizmo centre on screen
      const d = this.screenDist(e);
      return Math.min(20, Math.max(0.05, Math.exp((d - act.start) / (0.18 * (this.view.canvas.clientHeight || 600)))));
    }
    if (act.mode === 'scale') {
      // one axis: the handle follows the cursor along the axis, the factor is how far it is now against where it was grabbed
      const s = this.along(this.ray(e), act.axis);
      return s === null ? null : Math.min(20, Math.max(0.05, s / act.start));
    }
    const ray = this.ray(e);
    if (act.mode === 'rotate') {
      const ang = this.angle(ray, act.axis);
      if (ang === null) return null;
      let d = THREE.MathUtils.radToDeg(ang - act.start);
      d = ((((d + 180) % 360) + 360) % 360) - 180;
      return d;
    }
    const s = this.along(ray, act.axis);
    if (s === null) return null;
    return s - act.start;
  }

  private onDown = (e: PointerEvent): void => {
    if (this.disposed) return;
    if (secondFingerCancels(this.touches.down(e))) { if (this.active) this.cancel(); return; }
    if (this.active && e.button === 2) { e.stopImmediatePropagation(); e.preventDefault(); this.swallowMenu = true; this.cancel(); return; }
    if (e.button !== 0 || e.target !== this.view.canvas) return;
    const m = this.hit(e);
    if (!m) return;
    const axis = m.userData.axis as 0 | 1 | 2;
    const mode = this.mode;
    const ray = this.ray(e);
    const uniform = !!m.userData.uniform;
    const planar = !!m.userData.plane;
    const startPt = planar ? this.onPlane(ray, axis) : null;
    const start = planar ? (startPt ? 0 : null) : uniform ? this.screenDist(e) : mode === 'rotate' ? this.angle(ray, axis) : this.along(ray, axis);
    if (start === null) return;
    if (mode === 'scale' && !uniform && Math.abs(start) < 0.05) return; // grabbed at the centre: no distance to scale against
    e.stopImmediatePropagation();
    e.preventDefault();
    this.active = { axis, mode, start, pointerId: e.pointerId, plane: planar || undefined, startPt: startPt ?? undefined, uniform: mode === 'scale' ? uniform : undefined };
    if (mode === 'move' && !planar) {
      this.guide.position.copy(this.center);
      this.guide.quaternion.setFromUnitVectors(DIRS[0], DIRS[axis]);
      this.guide.visible = true;
    }
    this.view.controls.enabled = false;
    try { this.view.canvas.setPointerCapture(e.pointerId); } catch { /* synthetic events */ }
    this.onDrag?.(planar ? { mode, axis, value: 0, plane: true, delta: [0, 0, 0] } : { mode, axis: uniform ? 0 : axis, value: mode === 'scale' ? 1 : 0, ...(mode === 'scale' ? { uniform } : {}) }, 'start');
  };

  private onMove = (e: PointerEvent): void => {
    if (this.disposed) return;
    if (this.active) {
      if (this.active.plane) { this.onDrag?.(this.report(this.active, e), 'move'); return; }
      const v = this.measure(e);
      if (v !== null) this.onDrag?.({ ...this.report(this.active, e), value: v }, 'move');
      return;
    }
    if (e.target !== this.view.canvas || e.buttons !== 0) return;
    this.setHover(this.hit(e));
  };

  private onUp = (e: PointerEvent): void => {
    this.touches.up(e);
    const act = this.active;
    if (!act) return;
    if (e.pointerId !== act.pointerId && e.pointerType === 'touch') return; // another finger lifting is not the end of this drag
    if (e.button === 2) return; // a right-click during the drag cancels it (onDown); its release is not the end
    const d = this.report(act, e);
    this.finishDrag(act);
    this.onDrag?.(d, 'end');
  };

  private onKey = (e: KeyboardEvent): void => {
    if (e.key !== 'Escape' || !this.active) return;
    e.stopImmediatePropagation();
    e.preventDefault();
    this.cancel();
  };

  private onMenu = (e: Event): void => {
    if (!this.swallowMenu && !this.active) return;
    this.swallowMenu = false;
    e.preventDefault();
  };

  private setHover(m: THREE.Mesh | null): void {
    const axis = m ? (m.userData.axis as number) : -1;
    const planar = !!m?.userData.plane;
    if (m === this.hover) return;
    this.hover = m;
    for (const h of this.handles) {
      const mm = h.material as THREE.MeshBasicMaterial;
      if (!mm.visible) continue;
      const a = h.userData.axis as number;
      if (h.userData.uniform) mm.color.setHex(m && h.userData.uniform ? UNIFORM_HOVER : UNIFORM);
      else mm.color.setHex(a === axis && !!h.userData.plane === planar ? HOVER[a] : COLORS[a]);
    }
    this.view.canvas.style.cursor = m ? 'grab' : '';
    this.view.invalidate();
  }

  private clearHover = (): void => this.setHover(null);

  dispose(): void {
    if (this.disposed) return;
    if (this.active) this.finishDrag(this.active);
    this.disposed = true;
    if (this.view.beforeRender === this.wrappedBeforeRender) this.view.beforeRender = this.prevBeforeRender;
    this.view.canvas.style.cursor = '';
    window.removeEventListener('pointerdown', this.onDown, true);
    window.removeEventListener('pointermove', this.onMove);
    window.removeEventListener('pointerup', this.onUp);
    window.removeEventListener('pointercancel', this.onUp);
    window.removeEventListener('keydown', this.onKey, true);
    window.removeEventListener('contextmenu', this.onMenu, true);
    this.view.canvas.removeEventListener('pointerleave', this.clearHover);
    this.view.scene.remove(this.group);
    this.view.scene.remove(this.guide);
    this.guide.geometry.dispose();
    (this.guide.material as THREE.Material).dispose();
    this.group.traverse((o) => {
      const m = o as THREE.Mesh;
      m.geometry?.dispose();
      (m.material as THREE.Material | undefined)?.dispose();
    });
  }
}

/** One box to draw over the model: lo..hi are inclusive cell coordinates. */
export interface OverlayBox {
  index: number;
  lo: readonly number[];
  hi: readonly number[];
  color: number;
  /** a cutter ghost (translucent fill, pickable) instead of a plain selection outline */
  ghost: boolean;
  selected: boolean;
}

/** Selection outline and cutter ghosts: crisp wire boxes (and faint filled ghosts) drawn over the voxels, never hiding them. */
export class SelectionOverlay {
  private group = new THREE.Group();
  private pickables: THREE.Mesh[] = [];
  private disposables: { dispose(): void }[] = [];
  private raycaster = new THREE.Raycaster();

  constructor(private view: VoxelView) {
    this.group.renderOrder = 5;
    view.scene.add(this.group);
  }

  set(items: readonly OverlayBox[]): void {
    this.clear();
    for (const it of items) {
      const w = it.hi[0] - it.lo[0] + 1, h = it.hi[1] - it.lo[1] + 1, d = it.hi[2] - it.lo[2] + 1;
      const cx = it.lo[0] + w / 2, cy = it.lo[1] + h / 2, cz = it.lo[2] + d / 2;
      // a hair larger than the cells so the lines do not z-fight the voxel faces
      const box = new THREE.BoxGeometry(w + 0.02, h + 0.02, d + 0.02);
      const edges = new THREE.EdgesGeometry(box);
      const lineMat = new THREE.LineBasicMaterial({ color: it.color, transparent: true, opacity: it.ghost && !it.selected ? 0.5 : 1, depthTest: false });
      const lines = new THREE.LineSegments(edges, lineMat);
      lines.position.set(cx, cy, cz);
      lines.renderOrder = it.ghost ? 6 : 7;
      this.group.add(lines);
      this.disposables.push(box, edges, lineMat);
      if (it.ghost) {
        const fillMat = new THREE.MeshBasicMaterial({ color: it.color, transparent: true, opacity: it.selected ? 0.18 : 0.08, depthWrite: false, side: THREE.DoubleSide });
        const fill = new THREE.Mesh(box, fillMat);
        fill.position.set(cx, cy, cz);
        fill.renderOrder = 4;
        fill.userData.index = it.index;
        this.group.add(fill);
        this.pickables.push(fill);
        this.disposables.push(fillMat);
      }
    }
    this.view.invalidate();
  }

  /** The nearest cutter ghost under a client pixel, with its distance along the view ray. */
  pickGhost(clientX: number, clientY: number): { index: number; distance: number } | null {
    if (this.pickables.length === 0) return null;
    const r = this.view.canvas.getBoundingClientRect();
    if (r.width === 0 || r.height === 0) return null;
    this.raycaster.setFromCamera(new THREE.Vector2(((clientX - r.left) / r.width) * 2 - 1, -(((clientY - r.top) / r.height) * 2 - 1)), this.view.camera);
    this.group.updateMatrixWorld(true);
    const hit = this.raycaster.intersectObjects(this.pickables, false)[0];
    return hit ? { index: hit.object.userData.index as number, distance: hit.distance } : null;
  }

  private clear(): void {
    this.group.clear();
    this.pickables = [];
    for (const d of this.disposables) d.dispose();
    this.disposables = [];
  }

  dispose(): void {
    this.clear();
    this.view.scene.remove(this.group);
  }
}
