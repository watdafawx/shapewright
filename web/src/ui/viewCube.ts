// ViewCube: a small cube in the viewport corner that mirrors the camera, snaps to faces / edges / corners on click, orbits on
// drag, plus two quarter-turn chevrons and an XYZ axis indicator. It is drawn on a plain 2D canvas (the six faces projected with
// the camera orientation, see render/viewCubeLogic.ts), so it needs no second WebGL context. It redraws only when the camera
// moved or the hover changed. Focus the cube for keyboard use: arrows turn the view 90 degrees, Enter / Home snap to front.

import type { VoxelView } from '../render';
import { cubeDirection, cubeHit, cubeKeyId, cubeName, hotPolygons, keyAtPoint, projectCube, rotateByInverse, type CubeKey } from '../render/viewCubeLogic';
import { h } from './dom';

export { keyAtPoint };

const AXIS_COLORS = { x: '#e5484d', y: '#46a758', z: '#3e63dd' } as const;
const AXES_SIZE = 56;
const CUBE_PX = 84;
/** edge length of the drawn cube in css px (its diagonal still fits the canvas) */
const SIDE = 44;
/** pointer travel (px) before a press on the cube turns from a click into an orbit drag */
const DRAG_THRESHOLD = 4;

function cssColor(name: string, fallback: string): string {
  const v = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  return v || fallback;
}

interface Palette { face: string; line: string; fg: string; accent: string }

export class ViewCube {
  /** cube + quarter-turn chevrons (top-right of the viewport) */
  readonly el: HTMLElement;
  /** axis indicator canvas (bottom-left of the viewport) */
  readonly axes: HTMLCanvasElement;
  private canvas: HTMLCanvasElement;
  private colors: Palette = { face: '#2a2d33', line: '#555a63', fg: '#e6e8ec', accent: '#3e63dd' };
  private hot: string | null = null;
  private hotKey: CubeKey | null = null;
  private lastQ = { x: NaN, y: 0, z: 0, w: 1 };
  private drag: { id: number; x: number; y: number; lx: number; ly: number; key: CubeKey | null; moved: boolean } | null = null;
  private cleanups: (() => void)[] = [];
  private readonly onControls = (): void => this.sync();

  constructor(private readonly view: VoxelView) {
    this.canvas = h('canvas', { class: 'vc-canvas', width: CUBE_PX, height: CUBE_PX });
    const scene = h('div', { class: 'vc-scene' }, this.canvas);
    const turnL = h('button', { class: 'vc-turn', type: 'button', title: 'Turn the view 90° left', 'aria-label': 'Turn view 90 degrees left' }, '‹');
    const turnR = h('button', { class: 'vc-turn', type: 'button', title: 'Turn the view 90° right', 'aria-label': 'Turn view 90 degrees right' }, '›');
    this.el = h('div', {
      class: 'viewcube', role: 'group', tabindex: 0,
      'aria-label': 'View cube. Arrow keys turn the view by 90 degrees, Enter or Home shows the front.',
    }, scene, h('div', { class: 'vc-turns' }, turnL, turnR));

    const on = <E extends Event>(t: EventTarget, type: string, fn: (e: E) => void): void => {
      t.addEventListener(type, fn as EventListener);
      this.cleanups.push(() => t.removeEventListener(type, fn as EventListener));
    };
    on(turnL, 'click', () => this.view.quickTurn(-1));
    on(turnR, 'click', () => this.view.quickTurn(1));
    // keep every press on the widget away from the viewport underneath (orbit, selection, gizmos)
    for (const t of ['pointerdown', 'pointerup', 'mousedown', 'mouseup', 'click', 'dblclick', 'contextmenu']) {
      on<Event>(this.el, t, (e) => { e.stopPropagation(); if (t === 'contextmenu') e.preventDefault(); });
    }
    on<PointerEvent>(scene, 'pointerdown', (e) => this.onDown(e));
    on<PointerEvent>(scene, 'pointermove', (e) => this.onMove(e));
    on<PointerEvent>(scene, 'pointerup', (e) => this.onUp(e));
    on(scene, 'pointercancel', () => { this.drag = null; });
    on(scene, 'pointerleave', () => { if (!this.drag) this.setHot(null); });
    on<KeyboardEvent>(this.el, 'keydown', (e) => this.onKey(e));

    this.axes = h('canvas', { class: 'vc-axes', width: AXES_SIZE, height: AXES_SIZE, 'aria-hidden': 'true' });
    view.controls.addEventListener('change', this.onControls);
    this.sync(true);
  }

  /** Remove every listener (including the camera one) and the elements. The cube is dead afterwards. */
  dispose(): void {
    this.view.controls.removeEventListener('change', this.onControls);
    for (const c of this.cleanups) c();
    this.cleanups = [];
    this.drag = null;
    this.el.remove();
    this.axes.remove();
  }

  /** read the theme tokens (called on theme switches) */
  private restyle(): void {
    this.colors = {
      face: cssColor('--surface-2', '#2a2d33'), line: cssColor('--line-strong', '#555a63'),
      fg: cssColor('--fg', '#e6e8ec'), accent: cssColor('--accent', '#3e63dd'),
    };
  }

  /** Redraw the cube and axes when the camera orientation changed (or `force`, e.g. after a theme switch). */
  sync(force = false): void {
    const q = this.view.camera.quaternion;
    const l = this.lastQ;
    if (!force && q.x === l.x && q.y === l.y && q.z === l.z && q.w === l.w) return;
    if (force) this.restyle();
    l.x = q.x; l.y = q.y; l.z = q.z; l.w = q.w;
    this.draw();
    this.drawAxes();
  }

  private dpr(): number { return Math.min(window.devicePixelRatio || 1, 2); }

  private draw(): void {
    const ctx = this.canvas.getContext('2d');
    if (!ctx) return;
    const dpr = this.dpr(), px = Math.round(CUBE_PX * dpr);
    if (this.canvas.width !== px) { this.canvas.width = px; this.canvas.height = px; }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, CUBE_PX, CUBE_PX);
    const q = this.lastQ, m = CUBE_PX / 2, c = this.colors;
    const at = (p: [number, number]): [number, number] => [m + p[0] * SIDE, m + p[1] * SIDE];
    const trace = (pts: [number, number][]): void => {
      ctx.beginPath();
      pts.map(at).forEach((p, i) => (i ? ctx.lineTo(p[0], p[1]) : ctx.moveTo(p[0], p[1])));
      ctx.closePath();
    };
    ctx.lineJoin = 'round';
    for (const f of projectCube(q)) {
      trace(f.corners);
      ctx.fillStyle = c.face; ctx.fill();
      // faces turned away from the viewer are a little darker
      ctx.fillStyle = `rgba(0, 0, 0, ${(0.3 * (1 - f.depth)).toFixed(3)})`; ctx.fill();
      // the label lies in the face plane: an affine map (orthographic projection) from a 100-unit face square
      ctx.save();
      const [cx, cy] = at(f.c), k = SIDE / 100;
      ctx.transform(f.u[0] * k, f.u[1] * k, -f.v[0] * k, -f.v[1] * k, cx, cy);
      ctx.fillStyle = c.fg; ctx.font = '600 19px system-ui, sans-serif'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
      ctx.fillText(f.face.label.toUpperCase(), 0, 2);
      ctx.restore();
      trace(f.corners);
      ctx.strokeStyle = c.line; ctx.lineWidth = 1; ctx.stroke();
    }
    if (this.hotKey) {
      ctx.fillStyle = c.accent; ctx.globalAlpha = 0.6;
      for (const poly of hotPolygons(q, this.hotKey)) { trace(poly); ctx.fill(); }
      ctx.globalAlpha = 1;
    }
  }

  private drawAxes(): void {
    const ctx = this.axes.getContext('2d');
    if (!ctx) return;
    const dpr = this.dpr();
    const px = Math.round(AXES_SIZE * dpr);
    if (this.axes.width !== px) { this.axes.width = px; this.axes.height = px; }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, AXES_SIZE, AXES_SIZE);
    const q = this.view.camera.quaternion;
    const c = AXES_SIZE / 2, len = c - 10;
    const items = (['x', 'y', 'z'] as const).map((a) => {
      const v = rotateByInverse(q, a === 'x' ? [1, 0, 0] : a === 'y' ? [0, 1, 0] : [0, 0, 1]);
      return { a, x: v[0], y: -v[1], z: v[2] };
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

  // ---------------------------------------------------------------------------------------------- pointer + keyboard

  /** the cube region under a pointer event, or null when the pointer is off the cube */
  private keyAt(e: PointerEvent): CubeKey | null {
    const r = this.canvas.getBoundingClientRect();
    if (!r.width || !r.height) return null;
    const x = (((e.clientX - r.left) / r.width) * CUBE_PX - CUBE_PX / 2) / SIDE;
    const y = (((e.clientY - r.top) / r.height) * CUBE_PX - CUBE_PX / 2) / SIDE;
    return cubeHit(this.view.camera.quaternion, x, y);
  }

  private setHot(key: CubeKey | null): void {
    const id = key ? cubeKeyId(key) : null;
    if (id === this.hot) return;
    this.hot = id;
    this.hotKey = key;
    this.canvas.title = key ? `${cubeName(key)} view` : '';
    this.draw();
  }

  private onDown(e: PointerEvent): void {
    if (e.button !== 0) return;
    this.drag = { id: e.pointerId, x: e.clientX, y: e.clientY, lx: e.clientX, ly: e.clientY, key: this.keyAt(e), moved: false };
    try { (e.currentTarget as HTMLElement).setPointerCapture(e.pointerId); } catch { /* synthetic pointers */ }
    e.preventDefault();
    this.el.focus({ preventScroll: true });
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

  /** arrows turn the view by 90 degrees (up / down look from the top / bottom), Enter or Home snap to front */
  private onKey(e: KeyboardEvent): void {
    if (e.target !== this.el || e.ctrlKey || e.metaKey || e.altKey) return;
    switch (e.key) {
      case 'ArrowLeft': this.view.quickTurn(-1); break;
      case 'ArrowRight': this.view.quickTurn(1); break;
      case 'ArrowUp': this.view.animateToDir(cubeDirection([0, 1, 0])); break;
      case 'ArrowDown': this.view.animateToDir(cubeDirection([0, -1, 0])); break;
      case 'Enter': case 'Home': this.view.animateToDir(cubeDirection([0, 0, 1])); break;
      default: return;
    }
    e.preventDefault();
    e.stopPropagation();
  }
}
