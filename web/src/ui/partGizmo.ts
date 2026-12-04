// Ties the 3D gizmo to the project's parts: click a part in the view (or its card) to select it, then move, turn or scale it
// by dragging. Moves write the part's x/y/z, turns its rotate_x/y/z, scaling its size.

import { Gizmo, SelectionOverlay, type GizmoDrag, type GizmoMode, type GizmoPhase } from '../render/gizmo';
import type { PickInfo, VoxelView } from '../render/index';
import type { Ctx } from './ctx';
import type { ShapeParams } from '../gen/types';
import { clamp, h } from './dom';
import type { GenFrame } from './client';
import { LatestWins, MAIN_SEL, boxesUsable, dragReadout, dragTargetKey, geometrySignature, inBox, isTypingTarget, modeBlockReason, overlayItems, type Box } from './gizmoLogic';

export { MAIN_SEL };

/** Which way the model's rotate_* values turn compared with the right-handed gizmo ring. */
const ROT_SIGN = [1, 1, 1] as const;
const ROT_KEYS = ['rotate_x', 'rotate_y', 'rotate_z'] as const;
const POS_KEYS = ['x', 'y', 'z'] as const;

export class PartGizmo {
  readonly bar = h('div', { class: 'tb-group', role: 'group', 'aria-label': 'Part gizmo', hidden: true });
  private gizmo: Gizmo;
  private overlay: SelectionOverlay;
  private selected = -1;
  private boxes: Box[] = [];
  /** geometry signature the boxes were generated for ('' = none yet) */
  private boxesSig = '';
  /** revision of the frame the boxes came from (older frames never replace newer boxes) */
  private boxesRev = 0;
  /** geometry signature of the last mesh shown (its labels index the parts of that document) */
  private meshSig = '';
  /** geometry signature of the document as it is now */
  private liveSig = '';
  private fallbackTimer = 0;
  private overlayKey = '';
  private loader = new LatestWins(() => this.load());
  private active = false;
  /** true while the gizmo is hidden on purpose (solo main shape, nothing to move) */
  private noGizmo = false;
  /** the mode the user picked; the shown one differs when the selection cannot take it */
  private wanted: GizmoMode = 'move';
  private modeButtons = new Map<GizmoMode, HTMLButtonElement>();
  private modeTitles = new Map<GizmoMode, string>();
  private readout = h('div', { class: 'gizmo-readout', hidden: true, 'aria-hidden': 'true' });
  private pointer = { x: 0, y: 0 };
  /** the running gizmo drag: where it began, and which object it edits (sel + key) so it can never hit another one */
  private start: { pos: number[]; size: number; rot: number[]; all: number[][]; sel: number; key: string; count: number } | null = null;
  private disposed = false;
  private unsubStore: () => void;
  private unsubFrames: () => void;
  /** list operations, set by the app (the Parts panel owns them) */
  actions: { add(): void; duplicate(i: number): void; remove(i: number): void; duplicateMain(): void; removeMain(): void; toggleHidden(i: number): void; showAll(): void } | null = null;
  /** called when selection changes (card highlight) */
  onSelect: ((index: number) => void) | null = null;

  constructor(private view: VoxelView, private ctx: Ctx) {
    this.gizmo = new Gizmo(view);
    this.overlay = new SelectionOverlay(view);
    document.body.append(this.readout);
    this.gizmo.onDrag = (d, phase) => this.drag(d, phase);
    const modes: [GizmoMode, string, string][] = [['move', 'Move', 'Drag the arrows to move the selected part'], ['rotate', 'Rotate', 'Drag a ring to turn the selected part (15° steps, Shift = 5°)'], ['scale', 'Scale', 'Drag the cube to resize the selected shape (uniform: one size for all axes)']];
    for (const [m, label, title] of modes) {
      const b = h('button', { class: 'btn tb toggle', type: 'button', title, 'aria-pressed': String(m === 'move'), onClick: () => { if (!this.blocked(m)) this.setMode(m); } }, label);
      this.modeButtons.set(m, b);
      this.modeTitles.set(m, title);
      this.bar.append(b);
    }
    this.liveSig = geometrySignature(ctx.store.state.params);
    window.addEventListener('keydown', this.onTrack);
    window.addEventListener('keyup', this.onTrack);
    window.addEventListener('pointermove', this.onPointer);
    window.addEventListener('keydown', this.onKeyDown);
    view.onPick = this.onPick;
    this.unsubStore = ctx.store.subscribe((kind) => this.onStore(kind));
    this.unsubFrames = ctx.client.addFrameListener(this.onFrame);
  }

  private onTrack = (e: KeyboardEvent | PointerEvent): void => { this.shift = e.shiftKey; };
  private onPointer = (e: PointerEvent): void => { this.onTrack(e); this.pointer.x = e.clientX; this.pointer.y = e.clientY; this.moveReadout(); };
  private onKeyDown = (e: KeyboardEvent): void => this.key(e);
  private onPick = (p: PickInfo | null, ev: PointerEvent): void => this.pick(p, ev);

  /** Removes every listener, subscription and scene object this gizmo added. Safe to call twice. */
  dispose(): void {
    if (this.disposed) return;
    this.disposed = true;
    this.abortDrag(true);
    window.removeEventListener('keydown', this.onTrack);
    window.removeEventListener('keyup', this.onTrack);
    window.removeEventListener('pointermove', this.onPointer);
    window.removeEventListener('keydown', this.onKeyDown);
    if (this.view.onPick === this.onPick) this.view.onPick = null;
    this.unsubStore();
    this.unsubFrames();
    if (this.fallbackTimer) clearTimeout(this.fallbackTimer);
    this.fallbackTimer = 0;
    this.gizmo.dispose();
    this.overlay.dispose();
    this.readout.remove();
    this.bar.remove();
  }

  /** Store change: a load, undo or redo (or an edit that swaps the dragged object) while a drag runs ends that drag first. */
  private onStore(kind: string): void {
    this.liveSig = geometrySignature(this.ctx.store.state.params);
    const s = this.start;
    if (s && (kind === 'load' || kind === 'history' || dragTargetKey(this.ctx.store.state.params, s.sel) !== s.key)) this.abortDrag(false);
    this.refresh();
  }

  /**
   * Boxes arrive with the mesh, from the same evaluation. A frame made for a document that has since changed is not
   * applied (its indices may mean other parts now); during a drag the outline may follow a step behind, but picking stays off.
   */
  private onFrame = (f: GenFrame): void => {
    this.meshSig = f.sig;
    if (f.revision < this.boxesRev) return;
    if (f.sig !== this.liveSig && !this.start) return;
    this.boxes = f.boxes as Box[];
    this.boxesSig = f.sig;
    this.boxesRev = f.revision;
    if (this.fallbackTimer) { clearTimeout(this.fallbackTimer); this.fallbackTimer = 0; }
    if (!this.active) return;
    if (!this.gizmo.dragging) this.place();
    this.syncOverlay();
  };

  /** the boxes were made for the document as it is now (safe to pick or act on) */
  private valid(): boolean {
    return boxesUsable(this.boxesSig, this.liveSig, this.boxes.length, this.ctx.store.state.params.parts.length);
  }

  /** boxes that can be drawn: same object count (a brief lag after an edit is fine for an outline, never for picking) */
  private drawable(): boolean {
    return this.boxes.length === this.ctx.store.state.params.parts.length + 1;
  }

  /**
   * Ends the running gizmo drag. `restore`: put the project back to how it was before the drag (the caller is about to
   * change something else, or the drag is being thrown away). Not restoring is for when the project was replaced under the
   * drag (load, undo, redo): the old snapshot would be obsolete.
   */
  private abortDrag(restore: boolean): void {
    const had = this.start !== null;
    this.start = null; // a later move or end finds nothing to apply to
    if (this.gizmo.dragging) this.gizmo.cancel();
    this.hideReadout();
    if (!had) return;
    if (restore) this.ctx.store.cancelDrag(); else this.ctx.store.setDragging(false);
    this.refresh();
  }

  /** on in Shapes mode only */
  setActive(on: boolean): void {
    this.active = on;
    this.bar.hidden = !on;
    if (!on) { this.abortDrag(true); this.gizmo.setCenter(null); this.overlay.set([]); this.overlayKey = ''; this.hideReadout(); } else this.refresh(true);
  }

  /** the user's wish; the shown mode falls back when the selection cannot take it */
  setMode(m: GizmoMode): void {
    this.wanted = m;
    this.syncModes();
  }

  get index(): number { return this.selected; }

  /** why `m` cannot be used on the current selection (null: it can) */
  private blocked(m: GizmoMode): string | null {
    const { params } = this.ctx.store.state;
    const main = this.selected === MAIN_SEL;
    const shape = main ? params : params.parts[this.selected]?.shape ?? null;
    return modeBlockReason(m, shape, main, params.parts.length);
  }

  /** grey out the modes the selection cannot take (with the reason as tooltip) and show the best remaining one */
  private syncModes(): void {
    for (const [m, btn] of this.modeButtons) {
      const why = this.selected === -1 ? null : this.blocked(m);
      btn.classList.toggle('is-disabled', !!why);
      btn.setAttribute('aria-disabled', String(!!why));
      btn.title = why ?? this.modeTitles.get(m) ?? '';
    }
    const order: GizmoMode[] = [this.wanted, 'move', 'rotate', 'scale'];
    // a lone main shape cannot move: show no gizmo at all (not a giant rotate gimbal) until the user picks a mode or adds a part
    const bare = this.selected === MAIN_SEL && this.wanted === 'move' && !!this.blocked('move');
    const shown: GizmoMode | null = bare ? null : this.selected === -1 ? this.wanted : order.find((m) => !this.blocked(m)) ?? 'rotate';
    if (bare !== this.noGizmo) { this.noGizmo = bare; if (!this.gizmo.dragging) this.place(); }
    if (shown) { this.gizmo.setMode(shown); this.gizmo.setLocked(this.selected !== -1 && !!this.blocked(shown)); }
    for (const [k, btn] of this.modeButtons) btn.setAttribute('aria-pressed', String(k === shown));
  }

  select(i: number, notify = true): void {
    const n = this.ctx.store.state.params.parts.length;
    const next = i === MAIN_SEL || (i >= 0 && i < n) ? i : -1;
    if (next !== this.selected) this.abortDrag(true); // a drag belongs to the object it started on
    this.selected = next;
    if (notify) this.onSelect?.(this.selected);
    if (!this.drawable()) this.refresh();
    this.syncModes();
    this.syncOverlay();
    this.place();
  }

  /**
   * After the model changed: keep the selection in range and the overlay in step. The boxes themselves come with the next
   * frame; only when no frame shows up (generation failed or never ran) a worker request fills them in.
   */
  refresh(force = false): void {
    if (!this.active || this.disposed) return;
    const params = this.ctx.store.state.params;
    if (this.selected >= params.parts.length) this.select(-1);
    this.syncModes();
    this.syncOverlay();
    if (!this.valid()) this.scheduleFallback(force ? 0 : 400);
  }

  private scheduleFallback(ms: number): void {
    if (this.fallbackTimer) return;
    this.fallbackTimer = window.setTimeout(() => {
      this.fallbackTimer = 0;
      // a frame is on its way (busy) or the user is mid-drag: it brings the boxes
      if (this.disposed || !this.active || this.valid() || this.ctx.client.busy || this.ctx.store.dragging) return;
      this.loader.request();
    }, ms);
  }

  /** Fallback only: ask the worker for the boxes of the current document and apply them if it did not change meanwhile. */
  private async load(): Promise<void> {
    const params = this.ctx.store.state.params;
    const sig = geometrySignature(params);
    try {
      const b = await this.ctx.client.partBoxes(params);
      if (this.disposed || geometrySignature(this.ctx.store.state.params) !== sig) return; // stale: the document moved on
      this.boxes = b;
      this.boxesSig = sig;
      if (!this.gizmo.dragging) this.place();
      this.syncOverlay();
    } catch { /* generator busy or failed: the next change tries again */ }
  }

  /** selection outline and cutter ghosts follow the boxes */
  private syncOverlay(): void {
    const items = this.active && this.drawable() ? overlayItems(this.ctx.store.state.params, this.boxes, this.selected) : [];
    const key = JSON.stringify(items);
    if (key === this.overlayKey) return;
    this.overlayKey = key;
    this.overlay.set(items);
  }

  /** box of the selection (the main shape's box comes last in the list) */
  private box(): Box {
    if (!this.drawable()) return null;
    return this.boxes[this.selected === MAIN_SEL ? this.boxes.length - 1 : this.selected] ?? null;
  }

  private place(): void {
    const b = this.box();
    if (!this.active || !b || this.noGizmo) { this.gizmo.setCenter(null); return; }
    this.gizmo.setCenter([(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2]);
  }

  private pick(p: PickInfo | null, ev: PointerEvent): void {
    if (!this.active) return;
    const live = this.valid();
    // a cutter ghost wins when nothing else is under the cursor, or when it is in front of a surface that lies inside it (the cut face)
    const ghost = live ? this.overlay.pickGhost(ev.clientX, ev.clientY) : null;
    if (ghost) {
      const gb = this.boxes[ghost.index];
      if (!p || (gb && ghost.distance < p.distance && inBox(gb, p.x, p.y, p.z))) { this.select(ghost.index); return; }
    }
    if (!p) { this.select(-1); return; }
    // boxes and mesh labels describe the document they were made for: while that is not the current one, picking is off
    if (p.label !== null) { if (this.meshSig === this.liveSig) this.select(p.label >= 0 ? p.label : MAIN_SEL); return; }
    if (!live) return;
    let best = -1, bestVol = Infinity;
    this.boxes.forEach((b, k) => {
      if (!b) return;
      const i = k === this.boxes.length - 1 ? MAIN_SEL : k;
      if (!inBox(b, p.x, p.y, p.z)) return;
      const vol = (b.hi[0] - b.lo[0] + 1) * (b.hi[1] - b.lo[1] + 1) * (b.hi[2] - b.lo[2] + 1);
      if (vol < bestVol) { best = i; bestVol = vol; }
    });
    this.select(best);
  }

  private moveReadout(): void {
    if (this.readout.hidden) return;
    this.readout.style.left = `${this.pointer.x + 18}px`;
    this.readout.style.top = `${this.pointer.y + 18}px`;
  }
  private showReadout(text: string): void {
    this.readout.textContent = text;
    this.readout.hidden = false;
    this.moveReadout();
  }
  private hideReadout(): void { this.readout.hidden = true; }

  private drag(d: GizmoDrag, phase: GizmoPhase): void {
    const { store } = this.ctx;
    if (phase === 'cancel') {
      this.hideReadout();
      if (this.start) { this.start = null; store.cancelDrag(); this.refresh(true); }
      return;
    }
    if (phase === 'start') {
      const i = this.selected;
      const main = i === MAIN_SEL;
      const shape = main ? store.state.params : store.state.params.parts[i]?.shape;
      const part = main ? null : store.state.params.parts[i];
      const key = dragTargetKey(store.state.params, i);
      if (!shape || key === null) return;
      if (this.blocked(d.mode)) return; // cannot take this transform: change nothing, record nothing
      this.start = {
        pos: part ? [part.x, part.y, part.z] : [0, 0, 0], size: shape.size, rot: ROT_KEYS.map((k) => shape.values[k] ?? 0),
        all: store.state.params.parts.map((q) => [q.x, q.y, q.z]),
        sel: i, key, count: store.state.params.parts.length,
      };
      store.setDragging(true);
      return;
    }
    const s = this.start;
    if (!s) return;
    // the drag edits the object it started on: if that is not what sits at its index any more, it ends without touching anything
    if (dragTargetKey(store.state.params, s.sel) !== s.key) { this.abortDrag(false); return; }
    const i = s.sel;
    const main = i === MAIN_SEL;
    // the main shape is the origin: moving it shifts every part the other way
    const target = (p: typeof store.state): ShapeParams | undefined => (main ? p.params : p.params.parts[i]?.shape);
    const key = `${main ? 'main' : `part${i}`}:gizmo:${d.mode}${d.axis}`;
    if (d.mode === 'move') {
      const v = Math.round(d.value);
      this.showReadout(dragReadout('move', d.axis, v));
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
      this.showReadout(dragReadout('rotate', d.axis, snapped, { total: v }));
      store.update((p) => { const q = target(p); if (q) q.values[k] = v; }, { key });
    } else {
      const size = clamp(Math.round(s.size * d.value), 1, 256);
      this.showReadout(dragReadout('scale', d.axis, size));
      store.update((p) => { const q = target(p); if (q) q.size = size; }, { key });
    }
    if (phase === 'end') {
      this.hideReadout();
      this.start = null;
      store.setDragging(false);
      this.refresh();
    }
  }

  private shift = false;

  /** Hotkeys (only when no text field or button has focus): G R T mode, Del/X delete, Ctrl+D duplicate, Insert add, Esc deselect, [ ] or Tab cycle, arrows and PgUp/PgDn nudge, F frame. */
  private key(e: KeyboardEvent): void {
    if (!this.active || e.altKey || !this.view.canvas.offsetParent) return;
    if (isTypingTarget(e.target)) return;
    // Tab keeps its normal job (moving focus) on buttons and rows; it cycles objects only with the viewport or nothing focused
    const t = e.target as HTMLElement | null;
    const plain = !t || t === document.body || t === this.view.canvas;
    const n = this.ctx.store.state.params.parts.length;
    const i = this.selected;
    const k = e.key;
    const lower = k.toLowerCase();
    const done = (): void => { e.preventDefault(); };
    if (e.ctrlKey || e.metaKey) {
      if (lower === 'd' && i !== -1) { done(); this.abortDrag(true); this.duplicate(i); }
      return;
    }
    if (k === 'Insert' || k === '+') { done(); this.abortDrag(true); this.actions?.add(); this.select(this.ctx.store.state.params.parts.length - 1); return; }
    if (lower === 'h') { done(); this.abortDrag(true); if (e.shiftKey) this.actions?.showAll(); else if (i !== -1) this.actions?.toggleHidden(i); return; }
    const mode = (m: GizmoMode): void => { done(); this.abortDrag(true); if (!this.blocked(m)) this.setMode(m); };
    if (lower === 'g' && !e.shiftKey) { mode('move'); return; }
    if (lower === 'r' && !e.shiftKey) { mode('rotate'); return; }
    if (lower === 't' && !e.shiftKey) { mode('scale'); return; }
    if (k === 'Escape') { if (i !== -1) { done(); this.select(-1); } return; }
    if (k === '[' || k === ']' || (k === 'Tab' && plain)) {
      done();
      this.abortDrag(true);
      // order: main, part 1 .. n
      const dir = k === '[' || (k === 'Tab' && e.shiftKey) ? -1 : 1;
      const at = i === MAIN_SEL ? 0 : i + 1;
      const next = i === -1 ? (dir > 0 ? 0 : n) : (at + dir + n + 1) % (n + 1);
      this.select(next === 0 ? MAIN_SEL : next - 1);
      return;
    }
    if (i === -1) return;
    const removing = k === 'Delete' || k === 'Backspace' || lower === 'x';
    if (removing) this.abortDrag(true); // delete changes what the indices mean: end the drag on the old state first
    if (i === MAIN_SEL && (k === 'Delete' || k === 'Backspace' || lower === 'x')) { done(); this.actions?.removeMain(); return; }
    if (i !== MAIN_SEL && (k === 'Delete' || k === 'Backspace' || lower === 'x')) { done(); this.actions?.remove(i); return; } // the panel removes the whole selection and reselects
    const step = e.shiftKey ? 5 : 1;
    const nudge = (axis: 0 | 1 | 2, d: number): void => {
      done();
      this.abortDrag(true);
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
    // the panel duplicates the whole selection and selects the copies
    if (i === MAIN_SEL) this.actions?.duplicateMain(); else this.actions?.duplicate(i);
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
