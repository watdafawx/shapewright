// ViewCube: a small CSS-3D cube in the viewport corner that mirrors the camera, snaps to faces / edges / corners on click,
// orbits on drag, plus two quarter-turn chevrons and an XYZ axis indicator. Everything redraws only when the camera moved.

import * as THREE from 'three';
import type { VoxelView } from '../render';
import { cubeDirection, cubeKeyId, cubeKind, cubeName, faceCellKey, type CubeFace, type CubeKey } from '../render/viewCubeLogic';
import { h } from './dom';

const FACES: { face: CubeFace; label: string }[] = [
  { face: 'front', label: 'Front' }, { face: 'back', label: 'Back' }, { face: 'right', label: 'Right' },
  { face: 'left', label: 'Left' }, { face: 'top', label: 'Top' }, { face: 'bottom', label: 'Bottom' },
];

const AXIS_COLORS = { x: '#e5484d', y: '#46a758', z: '#3e63dd' } as const;
const AXES_SIZE = 56;
/** pointer travel (px) before a press on the cube turns from a click into an orbit drag */
const DRAG_THRESHOLD = 4;

/**
 * The CSS matrix that shows world-space cube points as the camera sees them. World is Y-up, CSS is Y-down, so the camera's
 * inverse rotation is conjugated with a Y flip.
 */
export function cubeMatrixCss(q: THREE.Quaternion): string {
  const e = new THREE.Matrix4().makeRotationFromQuaternion(q.clone().invert()).elements.slice();
  for (let col = 0; col < 3; col++) for (let row = 0; row < 3; row++) if ((row === 1) !== (col === 1)) e[col * 4 + row] = -e[col * 4 + row];
  return `matrix3d(${e.map((n) => (Math.abs(n) < 1e-9 ? 0 : +n.toFixed(6))).join(',')})`;
}

export class ViewCube {
  /** cube + quarter-turn chevrons (top-right of the viewport) */
  readonly el: HTMLElement;
  /** axis indicator canvas (bottom-left of the viewport) */
  readonly axes: HTMLCanvasElement;
  private cube: HTMLElement;
  private cells = new Map<string, HTMLElement[]>();
  private hot: string | null = null;
  private lastQ = new THREE.Quaternion(NaN, 0, 0, 1);
  private drag: { id: number; x: number; y: number; lx: number; ly: number; key: CubeKey | null; moved: boolean } | null = null;
  private tmp = new THREE.Vector3();

  constructor(private readonly view: VoxelView) {
    this.cube = h('div', { class: 'vc-cube' });
    for (const { face, label } of FACES) {
      const f = h('div', { class: `vc-face vc-${face}` });
      for (let r = -1; r <= 1; r++) for (let c = -1; c <= 1; c++) {
        const key = faceCellKey(face, c, r);
        const id = cubeKeyId(key);
        const cell = h('div', { class: `vc-cell vc-${cubeKind(key)}`, title: `${cubeName(key)} view` });
        cell.dataset.key = id;
        f.append(cell);
        const list = this.cells.get(id);
        if (list) list.push(cell); else this.cells.set(id, [cell]);
      }
      f.append(h('span', { class: 'vc-label', 'aria-hidden': 'true' }, label));
      this.cube.append(f);
    }
    const scene = h('div', { class: 'vc-scene' }, this.cube);
    const turnL = h('button', { class: 'vc-turn', type: 'button', title: 'Turn the view 90° left', 'aria-label': 'Turn view 90 degrees left' }, '‹');
    const turnR = h('button', { class: 'vc-turn', type: 'button', title: 'Turn the view 90° right', 'aria-label': 'Turn view 90 degrees right' }, '›');
    turnL.addEventListener('click', () => this.view.quickTurn(-1));
    turnR.addEventListener('click', () => this.view.quickTurn(1));
    this.el = h('div', { class: 'viewcube', role: 'group', 'aria-label': 'View cube' }, scene, h('div', { class: 'vc-turns' }, turnL, turnR));

    // keep every press on the widget away from the viewport underneath (orbit, selection, gizmos)
    for (const t of ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'click', 'dblclick', 'contextmenu']) {
      this.el.addEventListener(t, (e) => { e.stopPropagation(); if (t === 'contextmenu') e.preventDefault(); });
    }
    scene.addEventListener('pointerdown', (e) => this.onDown(e as PointerEvent));
    scene.addEventListener('pointermove', (e) => this.onMove(e as PointerEvent));
    scene.addEventListener('pointerup', (e) => this.onUp(e as PointerEvent));
    scene.addEventListener('pointercancel', () => { this.drag = null; });
    scene.addEventListener('pointerleave', () => { if (!this.drag) this.setHot(null); });

    this.axes = h('canvas', { class: 'vc-axes', width: AXES_SIZE, height: AXES_SIZE, 'aria-hidden': 'true' });
    view.controls.addEventListener('change', () => this.sync());
    this.sync(true);
  }

  /** Redraw the cube and axes when the camera orientation changed (or `force`, e.g. after a theme switch). */
  sync(force = false): void {
    const q = this.view.camera.quaternion;
    if (!force && q.equals(this.lastQ)) return;
    this.lastQ.copy(q);
    this.cube.style.transform = cubeMatrixCss(q);
    this.drawAxes(q);
  }

  private drawAxes(q: THREE.Quaternion): void {
    const ctx = this.axes.getContext('2d');
    if (!ctx) return;
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const px = Math.round(AXES_SIZE * dpr);
    if (this.axes.width !== px) { this.axes.width = px; this.axes.height = px; }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, AXES_SIZE, AXES_SIZE);
    const inv = q.clone().invert();
    const c = AXES_SIZE / 2, len = c - 10;
    const items = (['x', 'y', 'z'] as const).map((a) => {
      const v = this.tmp.set(a === 'x' ? 1 : 0, a === 'y' ? 1 : 0, a === 'z' ? 1 : 0).applyQuaternion(inv);
      return { a, x: v.x, y: -v.y, z: v.z };
    }).sort((p, r) => p.z - r.z);
    ctx.font = '700 10px system-ui, sans-serif';
    ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
    ctx.lineCap = 'round';
    for (const it of items) {
      const ex = c + it.x * len, ey = c + it.y * len;
      ctx.globalAlpha = it.z < -0.05 ? 0.5 : 1;
      ctx.strokeStyle = AXIS_COLORS[it.a];
      ctx.lineWidth = 2;
      ctx.beginPath(); ctx.moveTo(c, c); ctx.lineTo(ex, ey); ctx.stroke();
      ctx.fillStyle = AXIS_COLORS[it.a];
      ctx.beginPath(); ctx.arc(ex + it.x * 5, ey + it.y * 5, 6, 0, Math.PI * 2); ctx.fill();
      ctx.fillStyle = '#fff';
      ctx.fillText(it.a.toUpperCase(), ex + it.x * 5, ey + it.y * 5 + 0.5);
    }
    ctx.globalAlpha = 1;
  }

  // ---------------------------------------------------------------------------------------------- pointer

  private keyOf(t: EventTarget | null): CubeKey | null {
    const id = (t as HTMLElement | null)?.dataset?.key;
    if (!id) return null;
    return id.split(',').map(Number) as unknown as CubeKey;
  }

  private setHot(id: string | null): void {
    if (id === this.hot) return;
    if (this.hot) for (const c of this.cells.get(this.hot) ?? []) c.classList.remove('hot');
    this.hot = id;
    if (id) for (const c of this.cells.get(id) ?? []) c.classList.add('hot');
  }

  private onDown(e: PointerEvent): void {
    if (e.button !== 0) return;
    this.drag = { id: e.pointerId, x: e.clientX, y: e.clientY, lx: e.clientX, ly: e.clientY, key: this.keyOf(e.target), moved: false };
    try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } catch { /* synthetic pointers */ }
    e.preventDefault();
  }

  private onMove(e: PointerEvent): void {
    const d = this.drag;
    if (!d || d.id !== e.pointerId) {
      this.setHot(this.keyOf(e.target) ? (e.target as HTMLElement).dataset.key ?? null : null);
      return;
    }
    if (!d.moved && Math.hypot(e.clientX - d.x, e.clientY - d.y) < DRAG_THRESHOLD) return;
    d.moved = true;
    this.setHot(null);
    this.view.orbitByPixels(e.clientX - d.lx, e.clientY - d.ly);
    d.lx = e.clientX; d.ly = e.clientY;
  }

  private onUp(e: PointerEvent): void {
    const d = this.drag;
    if (!d || d.id !== e.pointerId) return;
    this.drag = null;
    try { (e.currentTarget as HTMLElement).releasePointerCapture(e.pointerId); } catch { /* already released */ }
    if (!d.moved && d.key) this.view.animateToDir(cubeDirection(d.key));
    // the pointer may have left the cube while captured
    const under = document.elementFromPoint(e.clientX, e.clientY) as HTMLElement | null;
    this.setHot(under?.dataset?.key ?? null);
  }

}
