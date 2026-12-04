// ViewCube: a small CSS-3D cube in the viewport corner that mirrors the camera, snaps to faces / edges / corners on click,
// orbits on drag, plus two quarter-turn chevrons and an XYZ axis indicator. Everything redraws only when the camera moved.

import * as THREE from 'three';
import type { VoxelView } from '../render';
import { cubeDirection, cubeKeyId, cubeName, type CubeKey } from '../render/viewCubeLogic';
import { h } from './dom';

const AXIS_COLORS = { x: '#e5484d', y: '#46a758', z: '#3e63dd' } as const;
const AXES_SIZE = 56;
const CUBE_PX = 84;
/** pointer travel (px) before a press on the cube turns from a click into an orbit drag */
const DRAG_THRESHOLD = 4;
/** a face is split in thirds: the outer thirds are edges / corners, the middle is the face itself */
const THIRD = 1 / 6;
/** BoxGeometry material order: +x, -x, +y, -y, +z, -z */
const FACE_LABELS = ['Right', 'Left', 'Top', 'Bottom', 'Front', 'Back'];

/** the region of the cube under a point on its surface (cube centred on the origin, side 1) */
export function keyAtPoint(p: { x: number; y: number; z: number }): CubeKey {
  const f = (v: number): number => (v > THIRD ? 1 : v < -THIRD ? -1 : 0);
  return [f(p.x), f(p.y), f(p.z)];
}

function cssColor(name: string, fallback: string): THREE.Color {
  const v = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  try { const c = new THREE.Color(); c.setStyle(v || fallback); return c; } catch { return new THREE.Color(fallback); }
}

export class ViewCube {
  /** cube + quarter-turn chevrons (top-right of the viewport) */
  readonly el: HTMLElement;
  /** axis indicator canvas (bottom-left of the viewport) */
  readonly axes: HTMLCanvasElement;
  private canvas: HTMLCanvasElement;
  private renderer: THREE.WebGLRenderer | null = null;
  private scene = new THREE.Scene();
  private cam = new THREE.OrthographicCamera(-1, 1, 1, -1, 0.1, 10);
  private box: THREE.Mesh;
  private edges: THREE.LineSegments;
  private hotMesh: THREE.Mesh;
  private hot: string | null = null;
  private lastQ = new THREE.Quaternion(NaN, 0, 0, 1);
  private drag: { id: number; x: number; y: number; lx: number; ly: number; key: CubeKey | null; moved: boolean } | null = null;
  private tmp = new THREE.Vector3();
  private ray = new THREE.Raycaster();

  constructor(private readonly view: VoxelView) {
    this.canvas = h('canvas', { class: 'vc-canvas', width: CUBE_PX, height: CUBE_PX });
    try {
      this.renderer = new THREE.WebGLRenderer({ canvas: this.canvas, alpha: true, antialias: true });
      this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
      this.renderer.setSize(CUBE_PX, CUBE_PX, false);
    } catch { this.renderer = null; }

    this.box = new THREE.Mesh(new THREE.BoxGeometry(1, 1, 1), FACE_LABELS.map(() => new THREE.MeshBasicMaterial()));
    this.edges = new THREE.LineSegments(new THREE.EdgesGeometry(this.box.geometry), new THREE.LineBasicMaterial());
    this.hotMesh = new THREE.Mesh(new THREE.BoxGeometry(1, 1, 1), new THREE.MeshBasicMaterial({ transparent: true, opacity: 0.6, polygonOffset: true, polygonOffsetFactor: -2, polygonOffsetUnits: -2 }));
    this.hotMesh.visible = false;
    this.scene.add(this.box, this.edges, this.hotMesh);
    this.restyle();

    const scene = h('div', { class: 'vc-scene' }, this.canvas);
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

  /** (re)build the face labels and colours from the current theme tokens */
  private restyle(): void {
    const face = cssColor('--surface-2', '#2a2d33'), line = cssColor('--line-strong', '#555a63'), fg = cssColor('--fg', '#e6e8ec'), accent = cssColor('--accent', '#3e63dd');
    const mats = this.box.material as THREE.MeshBasicMaterial[];
    FACE_LABELS.forEach((label, i) => {
      const c = document.createElement('canvas');
      c.width = c.height = 128;
      const g = c.getContext('2d');
      if (g) {
        g.fillStyle = `#${face.getHexString()}`; g.fillRect(0, 0, 128, 128);
        g.fillStyle = `#${fg.getHexString()}`; g.font = '600 26px system-ui, sans-serif'; g.textAlign = 'center'; g.textBaseline = 'middle';
        g.fillText(label.toUpperCase(), 64, 66);
      }
      mats[i].map?.dispose();
      const tex = new THREE.CanvasTexture(c);
      tex.colorSpace = THREE.SRGBColorSpace;
      mats[i].map = tex;
      mats[i].needsUpdate = true;
    });
    (this.edges.material as THREE.LineBasicMaterial).color.copy(line);
    (this.hotMesh.material as THREE.MeshBasicMaterial).color.copy(accent);
  }

  /** Redraw the cube and axes when the camera orientation changed (or `force`, e.g. after a theme switch). */
  sync(force = false): void {
    const q = this.view.camera.quaternion;
    if (!force && q.equals(this.lastQ)) return;
    if (force) this.restyle();
    this.lastQ.copy(q);
    this.cam.quaternion.copy(q);
    this.cam.position.set(0, 0, 4).applyQuaternion(q);
    this.renderer?.render(this.scene, this.cam);
    this.drawAxes(q);
  }

  private redraw(): void { this.renderer?.render(this.scene, this.cam); }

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

  /** the cube region under a pointer event, or null when the pointer is off the cube */
  private keyAt(e: PointerEvent): CubeKey | null {
    const r = this.canvas.getBoundingClientRect();
    if (!r.width || !r.height) return null;
    this.ray.setFromCamera(new THREE.Vector2(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1), this.cam);
    const hit = this.ray.intersectObject(this.box, false)[0];
    return hit ? keyAtPoint(this.box.worldToLocal(hit.point.clone())) : null;
  }

  private setHot(key: CubeKey | null): void {
    const id = key ? cubeKeyId(key) : null;
    if (id === this.hot) return;
    this.hot = id;
    this.canvas.title = key ? `${cubeName(key)} view` : '';
    if (!key) this.hotMesh.visible = false;
    else {
      // a slab covering just the hovered third(s): full thickness on the axes that are set, the middle third on the others
      const size = key.map((k) => (k === 0 ? 2 * THIRD : 0.5 - THIRD)) as [number, number, number];
      const pos = key.map((k) => (k === 0 ? 0 : k * (THIRD + (0.5 - THIRD) / 2))) as [number, number, number];
      this.hotMesh.scale.set(size[0] + 0.01, size[1] + 0.01, size[2] + 0.01);
      this.hotMesh.position.set(pos[0], pos[1], pos[2]);
      this.hotMesh.visible = true;
    }
    this.redraw();
  }

  private onDown(e: PointerEvent): void {
    if (e.button !== 0) return;
    this.drag = { id: e.pointerId, x: e.clientX, y: e.clientY, lx: e.clientX, ly: e.clientY, key: this.keyAt(e), moved: false };
    try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } catch { /* synthetic pointers */ }
    e.preventDefault();
  }

  private onMove(e: PointerEvent): void {
    const d = this.drag;
    if (!d || d.id !== e.pointerId) { this.setHot(this.keyAt(e)); return; }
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
    this.setHot(this.keyAt(e));
  }
}
