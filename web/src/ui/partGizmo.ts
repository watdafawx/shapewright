// Ties the 3D gizmo to the project's parts: click a part in the view (or its card) to select it, then move, turn or scale it
// by dragging. Moves write the part's x/y/z, turns its rotate_x/y/z, scaling its size.

import { Gizmo, type GizmoDrag, type GizmoMode, type GizmoPhase } from '../render/gizmo';
import type { PickInfo, VoxelView } from '../render/index';
import type { Ctx } from './ctx';
import { clamp, h } from './dom';

type Box = { lo: number[]; hi: number[] } | null;

/** Which way the model's rotate_* values turn compared with the right-handed gizmo ring. */
const ROT_SIGN = [1, 1, 1] as const;
const ROT_KEYS = ['rotate_x', 'rotate_y', 'rotate_z'] as const;
const POS_KEYS = ['x', 'y', 'z'] as const;

export class PartGizmo {
  readonly bar = h('div', { class: 'tb-group', role: 'group', 'aria-label': 'Part gizmo', hidden: true });
  private gizmo: Gizmo;
  private selected = -1;
  private boxes: Box[] = [];
  private seq = 0;
  private active = false;
  private modeButtons = new Map<GizmoMode, HTMLButtonElement>();
  private start: { pos: number[]; size: number; rot: number[] } | null = null;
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
    this.selected = i >= 0 && i < n ? i : -1;
    if (notify) this.onSelect?.(this.selected);
    if (this.boxes.length !== n) this.refresh();
    this.place();
  }

  /** recompute part boxes after the model changed (stale answers are dropped) */
  refresh(): void {
    if (!this.active) return;
    const params = this.ctx.store.state.params;
    if (this.selected >= params.parts.length) this.select(-1);
    if (params.parts.length === 0) { this.boxes = []; this.gizmo.setCenter(null); return; }
    const id = ++this.seq;
    void this.ctx.client.partBoxes(params).then((b) => {
      if (id !== this.seq) return;
      this.boxes = b;
      if (!this.gizmo.dragging) this.place();
    }, () => { /* generator busy or failed: keep the last boxes */ });
  }

  private place(): void {
    const b = this.boxes[this.selected];
    if (!this.active || !b) { this.gizmo.setCenter(null); return; }
    this.gizmo.setCenter([(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2]);
  }

  private pick(p: PickInfo | null, _ev: PointerEvent): void {
    if (!this.active) return;
    if (!p) { this.select(-1); return; }
    if (p.label !== null && p.label >= 0) { this.select(p.label); return; }
    let best = -1, bestVol = Infinity;
    this.boxes.forEach((b, i) => {
      if (!b) return;
      if (p.x < b.lo[0] || p.x > b.hi[0] || p.y < b.lo[1] || p.y > b.hi[1] || p.z < b.lo[2] || p.z > b.hi[2]) return;
      const vol = (b.hi[0] - b.lo[0] + 1) * (b.hi[1] - b.lo[1] + 1) * (b.hi[2] - b.lo[2] + 1);
      if (vol < bestVol) { best = i; bestVol = vol; }
    });
    this.select(best);
  }

  private drag(d: GizmoDrag, phase: GizmoPhase): void {
    const { store } = this.ctx;
    const i = this.selected;
    const part = store.state.params.parts[i];
    if (!part) return;
    if (phase === 'start') {
      this.start = { pos: [part.x, part.y, part.z], size: part.shape.size, rot: ROT_KEYS.map((k) => part.shape.values[k] ?? 0) };
      store.setDragging(true);
      return;
    }
    const s = this.start;
    if (!s) return;
    const key = `part${i}:gizmo:${d.mode}${d.axis}`;
    if (d.mode === 'move') {
      const v = Math.round(d.value);
      store.update((p) => { const q = p.params.parts[i]; if (q) q[POS_KEYS[d.axis]] = clamp(s.pos[d.axis] + v, -512, 512); }, { key });
    } else if (d.mode === 'rotate') {
      const step = this.shift ? 5 : 15;
      const snapped = Math.round((d.value * ROT_SIGN[d.axis]) / step) * step;
      const k = ROT_KEYS[d.axis];
      let v = s.rot[d.axis] + snapped;
      v = ((((v + 180) % 360) + 360) % 360) - 180;
      store.update((p) => { const q = p.params.parts[i]; if (q) q.shape.values[k] = v; }, { key });
    } else {
      const size = clamp(Math.round(s.size * d.value), 1, 256);
      store.update((p) => { const q = p.params.parts[i]; if (q) q.shape.size = size; }, { key });
    }
    if (phase === 'end') {
      this.start = null;
      store.setDragging(false);
      this.refresh();
    }
  }

  private shift = false;
}
