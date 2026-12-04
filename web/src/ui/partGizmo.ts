// Ties the 3D gizmo to the project's parts: click a part in the view (or its card) to select it, then move, turn or scale it
// by dragging. Moves write the part's x/y/z, turns its rotate_x/y/z, scaling its size.

import { Gizmo, type GizmoDrag, type GizmoMode, type GizmoPhase } from '../render/gizmo';
import type { PickInfo, VoxelView } from '../render/index';
import type { Ctx } from './ctx';
import type { ShapeParams } from '../gen/types';
import { clamp, h } from './dom';

type Box = { lo: number[]; hi: number[] } | null;

/** Which way the model's rotate_* values turn compared with the right-handed gizmo ring. */
const ROT_SIGN = [1, 1, 1] as const;
const ROT_KEYS = ['rotate_x', 'rotate_y', 'rotate_z'] as const;
const POS_KEYS = ['x', 'y', 'z'] as const;
/** selection value for the main shape (-1 is nothing) */
export const MAIN_SEL = -2;

export class PartGizmo {
  readonly bar = h('div', { class: 'tb-group', role: 'group', 'aria-label': 'Part gizmo', hidden: true });
  private gizmo: Gizmo;
  private selected = -1;
  private boxes: Box[] = [];
  private seq = 0;
  private active = false;
  private modeButtons = new Map<GizmoMode, HTMLButtonElement>();
  private start: { pos: number[]; size: number; rot: number[]; all: number[][] } | null = null;
  /** list operations, set by the app (the Parts panel owns them) */
  actions: { add(): void; duplicate(i: number): void; remove(i: number): void; duplicateMain(): void; removeMain(): void; toggleHidden(i: number): void; showAll(): void } | null = null;
  /** called when selection changes (card highlight) */
  onSelect: ((index: number) => void) | null = null;

  constructor(private view: VoxelView, private ctx: Ctx) {
    this.gizmo = new Gizmo(view);
    this.gizmo.onDrag = (d, phase) => this.drag(d, phase);
    const modes: [GizmoMode, string, string][] = [['move', 'Move', 'Drag the arrows to move the selected part'], ['rotate', 'Rotate', 'Drag a ring to turn the selected part (15° steps, Shift = 5°)'], ['scale', 'Scale', 'Drag a cube to resize the selected part']];
    for (const [m, label, title] of modes) {
      const b = h('button', { class: 'btn tb toggle', type: 'button', title, 'aria-pressed': String(m === 'move'), onClick: () => this.setMode(m) }, label);
      this.modeButtons.set(m, b);
      this.bar.append(b);
    }
    const track = (e: KeyboardEvent | PointerEvent): void => { this.shift = e.shiftKey; };
    window.addEventListener('keydown', track);
    window.addEventListener('keyup', track);
    window.addEventListener('pointermove', track);
    window.addEventListener('keydown', (e) => this.key(e));
    view.onPick = (p, ev) => this.pick(p, ev);
    ctx.store.subscribe(() => this.refresh());
  }

  /** on in Shapes mode only */
  setActive(on: boolean): void {
    this.active = on;
    this.bar.hidden = !on;
    if (!on) this.gizmo.setCenter(null); else this.refresh();
  }

  setMode(m: GizmoMode): void {
    this.gizmo.setMode(m);
    for (const [k, b] of this.modeButtons) b.setAttribute('aria-pressed', String(k === m));
  }

  get index(): number { return this.selected; }

  select(i: number, notify = true): void {
    const n = this.ctx.store.state.params.parts.length;
    this.selected = i === MAIN_SEL || (i >= 0 && i < n) ? i : -1;
    if (notify) this.onSelect?.(this.selected);
    if (this.boxes.length !== n + 1) this.refresh();
    this.place();
  }

  /** recompute part boxes after the model changed (stale answers are dropped) */
  refresh(): void {
    if (!this.active) return;
    const params = this.ctx.store.state.params;
    if (this.selected >= params.parts.length) this.select(-1);
    const id = ++this.seq;
    void this.ctx.client.partBoxes(params).then((b) => {
      if (id !== this.seq) return;
      this.boxes = b;
      if (!this.gizmo.dragging) this.place();
    }, () => { /* generator busy or failed: keep the last boxes */ });
  }

  /** box of the selection (the main shape's box comes last in the list) */
  private box(): Box {
    return this.boxes[this.selected === MAIN_SEL ? this.boxes.length - 1 : this.selected] ?? null;
  }

  private place(): void {
    const b = this.box();
    if (!this.active || !b) { this.gizmo.setCenter(null); return; }
    this.gizmo.setCenter([(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2]);
  }

  private pick(p: PickInfo | null, _ev: PointerEvent): void {
    if (!this.active) return;
    if (!p) { this.select(-1); return; }
    if (p.label !== null) { this.select(p.label >= 0 ? p.label : MAIN_SEL); return; }
    let best = -1, bestVol = Infinity;
    this.boxes.forEach((b, k) => {
      if (!b) return;
      const i = k === this.boxes.length - 1 ? MAIN_SEL : k;
      if (p.x < b.lo[0] || p.x > b.hi[0] || p.y < b.lo[1] || p.y > b.hi[1] || p.z < b.lo[2] || p.z > b.hi[2]) return;
      const vol = (b.hi[0] - b.lo[0] + 1) * (b.hi[1] - b.lo[1] + 1) * (b.hi[2] - b.lo[2] + 1);
      if (vol < bestVol) { best = i; bestVol = vol; }
    });
    this.select(best);
  }

  private drag(d: GizmoDrag, phase: GizmoPhase): void {
    const { store } = this.ctx;
    const i = this.selected;
    const main = i === MAIN_SEL;
    // the main shape is the origin: moving it shifts every part the other way
    const target = (p: typeof store.state): ShapeParams | undefined => (main ? p.params : p.params.parts[i]?.shape);
    const shape = target(store.state);
    const part = main ? null : store.state.params.parts[i];
    if (!shape) return;
    if (phase === 'start') {
      this.start = {
        pos: part ? [part.x, part.y, part.z] : [0, 0, 0], size: shape.size, rot: ROT_KEYS.map((k) => shape.values[k] ?? 0),
        all: store.state.params.parts.map((q) => [q.x, q.y, q.z]),
      };
      store.setDragging(true);
      return;
    }
    const s = this.start;
    if (!s) return;
    const key = `${main ? 'main' : `part${i}`}:gizmo:${d.mode}${d.axis}`;
    if (d.mode === 'move') {
      const v = Math.round(d.value);
      store.update((p) => {
        if (main) p.params.parts.forEach((q, k) => { q[POS_KEYS[d.axis]] = clamp(s.all[k][d.axis] - v, -512, 512); });
        else { const q = p.params.parts[i]; if (q) q[POS_KEYS[d.axis]] = clamp(s.pos[d.axis] + v, -512, 512); }
      }, { key });
    } else if (d.mode === 'rotate') {
      const step = this.shift ? 5 : 15;
      const snapped = Math.round((d.value * ROT_SIGN[d.axis]) / step) * step;
      const k = ROT_KEYS[d.axis];
      let v = s.rot[d.axis] + snapped;
      v = ((((v + 180) % 360) + 360) % 360) - 180;
      store.update((p) => { const q = target(p); if (q) q.values[k] = v; }, { key });
    } else {
      const size = clamp(Math.round(s.size * d.value), 1, 256);
      store.update((p) => { const q = target(p); if (q) q.size = size; }, { key });
    }
    if (phase === 'end') {
      this.start = null;
      store.setDragging(false);
      this.refresh();
    }
  }

  private shift = false;

  /** Hotkeys (only when no text field or button has focus): G R T mode, Del/X delete, Ctrl+D duplicate, Insert add, Esc deselect, [ ] or Tab cycle, arrows and PgUp/PgDn nudge, F frame. */
  private key(e: KeyboardEvent): void {
    if (!this.active || e.altKey || !this.view.canvas.offsetParent) return;
    const t = e.target as HTMLElement | null;
    if (t && t !== document.body && t !== this.view.canvas) return;
    const n = this.ctx.store.state.params.parts.length;
    const i = this.selected;
    const k = e.key;
    const lower = k.toLowerCase();
    const done = (): void => { e.preventDefault(); };
    if (e.ctrlKey || e.metaKey) {
      if (lower === 'd' && i !== -1) { done(); this.duplicate(i); }
      return;
    }
    if (k === 'Insert' || k === '+') { done(); this.actions?.add(); this.select(this.ctx.store.state.params.parts.length - 1); return; }
    if (lower === 'h') { done(); if (e.shiftKey) this.actions?.showAll(); else if (i !== -1) this.actions?.toggleHidden(i); return; }
    if (lower === 'g' && !e.shiftKey) { done(); this.setMode('move'); return; }
    if (lower === 'r' && !e.shiftKey) { done(); this.setMode('rotate'); return; }
    if (lower === 't' && !e.shiftKey) { done(); this.setMode('scale'); return; }
    if (k === 'Escape') { if (i !== -1) { done(); this.select(-1); } return; }
    if (k === '[' || k === ']' || k === 'Tab') {
      done();
      // order: main, part 1 .. n
      const dir = k === '[' || (k === 'Tab' && e.shiftKey) ? -1 : 1;
      const at = i === MAIN_SEL ? 0 : i + 1;
      const next = i === -1 ? (dir > 0 ? 0 : n) : (at + dir + n + 1) % (n + 1);
      this.select(next === 0 ? MAIN_SEL : next - 1);
      return;
    }
    if (i === -1) return;
    if (i === MAIN_SEL && (k === 'Delete' || k === 'Backspace' || lower === 'x')) { done(); this.actions?.removeMain(); return; }
    if (i !== MAIN_SEL && (k === 'Delete' || k === 'Backspace' || lower === 'x')) { done(); this.actions?.remove(i); this.select(Math.min(i, n - 2)); return; }
    const step = e.shiftKey ? 5 : 1;
    const nudge = (axis: 0 | 1 | 2, d: number): void => {
      done();
      this.ctx.store.update((p) => {
        if (i === MAIN_SEL) for (const q of p.params.parts) q[POS_KEYS[axis]] = clamp(q[POS_KEYS[axis]] - d * step, -512, 512);
        else { const q = p.params.parts[i]; if (q) q[POS_KEYS[axis]] = clamp(q[POS_KEYS[axis]] + d * step, -512, 512); }
      }, { key: `${i === MAIN_SEL ? 'main' : `part${i}`}:nudge${axis}` });
    };
    if (k === 'ArrowLeft') nudge(0, -1);
    else if (k === 'ArrowRight') nudge(0, 1);
    else if (k === 'ArrowUp') nudge(2, -1);
    else if (k === 'ArrowDown') nudge(2, 1);
    else if (k === 'PageUp') nudge(1, 1);
    else if (k === 'PageDown') nudge(1, -1);
  }

  private duplicate(i: number): void {
    if (i === MAIN_SEL) { this.actions?.duplicateMain(); this.select(this.ctx.store.state.params.parts.length - 1); this.setMode('move'); return; }
    this.actions?.duplicate(i);
    this.select(i + 1);
    this.setMode('move');
  }

  /** True when a part is selected, so F can frame it instead of fitting everything. */
  frame(): boolean {
    const b = this.box();
    if (!b) return false;
    const c: [number, number, number] = [(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2];
    const r = Math.max(b.hi[0] - b.lo[0] + 1, b.hi[1] - b.lo[1] + 1, b.hi[2] - b.lo[2] + 1, 4) * 0.9;
    const cam = this.view.camera, ctl = this.view.controls;
    const dir = cam.position.clone().sub(ctl.target).normalize();
    ctl.target.set(c[0], c[1], c[2]);
    cam.position.set(c[0], c[1], c[2]).addScaledVector(dir, r * 2.4);
    ctl.update();
    this.view.invalidate();
    return true;
  }
}
