// Parts panel: up to 16 extra shapes combined with the main shape by UNITE / SUBTRACT / INTERSECT / EXCLUDE.
// The outliner supports names (double-click / F2), multi-select (Ctrl/Shift+click), drag-to-reorder, copy/paste and a context menu.

import { defaultParams } from '../gen';
import { promoteBlocker, promotePart } from '../gen/promote';
import type { Operation, Part, ShapeParams } from '../gen/types';
import { defaultLabelColor } from '../render/mesh';
import { blockThumb, blockTitle, openBlockPicker } from './blocks';
import { bindBlockHover } from './highlight';
import { segmentedControl, shapeLabel, shapePicker } from './controls';
import type { Ctx } from './ctx';
import { ShapeEditor } from './editor';
import { isTypingTarget } from './gizmoLogic';
import { MAIN_SEL } from './partGizmo';
import { clamp, h, icon, iconButton, popover, toast } from './dom';
import {
  MAX_NAME, MAX_PARTS, afterDelete, applyOrder, countLabel, decodeClipboard, displayName, duplicatePlan, encodeClipboard, idOf, inListOrder,
  isIdentity, newPartPlacement, normalizeShapeName, offsetParts, partsOf, pasteCapacity, pruneSelection, rangeSelect, remapAfterOrder, reorderOrder, reshape,
  rowOf, selectionAfterHistory, structureKeys, toggleSelection,
} from './outlinerLogic';

const OPS: { v: Operation; label: string; hint: string }[] = [
  { v: 'UNITE', label: 'Unite', hint: 'Add this shape' },
  { v: 'SUBTRACT', label: 'Subtract', hint: 'Cut this shape out' },
  { v: 'INTERSECT', label: 'Intersect', hint: 'Keep only the overlap' },
  { v: 'EXCLUDE', label: 'Exclude', hint: 'Keep what does not overlap (XOR)' },
];

const hex = (c: number): string => `#${c.toString(16).padStart(6, '0')}`;

/** Mirror controls for one shape: X / Y / Z toggles, each with the plane position (in blocks from the main shape's origin, half blocks allowed). */
function mirrorRow(get: () => ShapeParams, edit: (fn: (s: ShapeParams) => void, key: string) => void): { el: HTMLElement; sync(): void } {
  const row = h('div', { class: 'mirror-row' }, h('span', { class: 'plabel' }, 'Mirror'));
  const parts = (['x', 'y', 'z'] as const).map((a) => {
    const btn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': 'false', title: `Reflect across a plane on the ${a.toUpperCase()} axis` }, a.toUpperCase());
    const num = h('input', { class: 'input num', type: 'number', step: 0.5, 'aria-label': `Mirror ${a.toUpperCase()} plane position`, title: 'Plane position in blocks from the main shape origin' });
    btn.addEventListener('click', () => edit((s) => { const m = { ...(s.mirror ?? {}) }; if (m[a] === undefined) m[a] = 0; else delete m[a]; if (Object.keys(m).length) s.mirror = m; else delete s.mirror; }, `mirror${a}`));
    num.addEventListener('input', () => { if (Number.isFinite(num.valueAsNumber)) edit((s) => { s.mirror = { ...(s.mirror ?? {}), [a]: Math.round(num.valueAsNumber * 2) }; }, `mirrorpos${a}`); });
    row.append(btn, num);
    return { btn, num, a };
  });
  return { el: row, sync: () => {
    const m = get().mirror;
    for (const { btn, num, a } of parts) {
      const on = m?.[a] !== undefined;
      btn.setAttribute('aria-pressed', String(on));
      num.hidden = !on;
      if (on && document.activeElement !== num) num.value = String((m![a] as number) / 2);
    }
  } };
}

interface Row { el: HTMLElement; name: HTMLElement; meta: HTMLElement; eye: HTMLButtonElement }
interface MenuItem { label: string; run: () => void; disabled?: boolean; danger?: boolean }

export class PartsPanel {
  readonly el = h('div', { class: 'parts' });
  private outliner = h('div', { class: 'outliner', role: 'listbox', 'aria-label': 'Objects', 'aria-multiselectable': 'true' });
  private addBtn = h('button', { class: 'btn primary', type: 'button', onClick: () => this.add() }, icon('plus', 14), 'Add part');
  private info = h('span', { class: 'muted' });
  private rows: Row[] = [];
  private sig = '';
  private counts: number[] = [];
  /** every selected object (MAIN_SEL = main), in the order they were picked */
  private sel: number[] = [MAIN_SEL];
  /** the primary object: the gizmo target and what the properties show (-1 none) */
  private selected = MAIN_SEL;
  /** the object the properties show: the last real selection */
  private shown = MAIN_SEL;
  /** where Shift+click and Shift+arrows start their range */
  private anchor = MAIN_SEL;
  /** called when the primary object changes in the list */
  onSelect: ((index: number) => void) | null = null;
  /** called whenever the object the properties show (and the left shape picker targets) may have changed */
  onTarget: (() => void) | null = null;
  /** part identity keys at the last store change, to map the selection across undo / redo */
  private keys: string[] = [];
  /** bumped whenever the part list is rebuilt or replaced: async work captured against an older value is stale */
  private layoutRev = 0;

  // rename, drag, menu, clipboard
  private cancelRename: (() => void) | null = null;
  private dragIds: number[] | null = null;
  private dropGap = -1;
  private menuEl: HTMLElement | null = null;
  private closeMenuFn: (() => void) | null = null;
  private memClip: string | null = null;
  private pasteRound = 0;
  private lastPasted = '';

  // properties
  private propsTitle = h('span', { class: 'props-title' });
  private tools: Record<string, HTMLButtonElement> = {};
  private mainProps = h('div', { class: 'props-body' });
  private partProps = h('div', { class: 'props-body' });
  private mainMirror = mirrorRow(() => this.ctx.store.state.params, (fn, key) => this.ctx.store.update((p) => fn(p.params), { key: `main:${key}` }));
  private partSync: () => void = () => { /* set when built */ };

  constructor(private ctx: Ctx) {
    const tool = (key: string, name: string, label: string, fn: () => void, cls = ''): HTMLButtonElement => (this.tools[key] = iconButton(name, label, fn, cls));
    const propsHead = h('div', { class: 'props-head' }, this.propsTitle, h('div', { class: 'part-actions' },
      tool('up', 'up', 'Move up in the list', () => this.move(this.shown, -1)),
      tool('down', 'down', 'Move down in the list', () => this.move(this.shown, 1)),
      tool('swap', 'shuffle', 'Swap with the first part (it becomes the main shape)', () => (this.shown === MAIN_SEL ? this.swapMain() : this.promote(this.shown, true))),
      tool('copy', 'copy', 'Duplicate', () => (this.shown === MAIN_SEL ? this.duplicateMain() : this.duplicate(this.shown))),
      tool('convert', 'hammer', 'Convert to sculpt: bake the shape and its modifiers into blocks you can edit face by face', () => this.convert(this.shown)),
      tool('trash', 'trash', 'Remove', () => (this.shown === MAIN_SEL ? this.removeMain() : this.remove(this.shown)), 'danger')));
    this.buildPartProps();
    this.el.append(
      h('div', { class: 'panel-head' }, this.info, this.addBtn),
      this.outliner,
      h('section', { class: 'props', 'aria-label': 'Properties' }, propsHead, this.mainProps, this.partProps));
    this.outliner.addEventListener('dragover', (e) => {
      if (!this.dragIds || e.target !== this.outliner) return; // empty space below the rows: drop after the last part
      e.preventDefault();
      this.showDrop(this.rows.length - 1, 'after', this.rows.length - 1);
    });
    this.outliner.addEventListener('drop', (e) => { if (this.dragIds && e.target === this.outliner) { e.preventDefault(); this.finishDrop(); } });
    this.keys = structureKeys(this.parts);
    ctx.store.subscribe((kind) => this.onStore(kind));
    window.addEventListener('keydown', (e) => this.clipKey(e));
    window.addEventListener('paste', (e) => this.onPaste(e));
  }

  /** the main shape's parameter editor lives in the properties when the main shape is shown */
  mountMain(el: HTMLElement): void { this.mainProps.append(this.mainMirror.el, el); }

  // ------------------------------------------------------------------------------------------------ helpers

  /** the object the properties show and the left shape picker changes: a part index, or MAIN_SEL */
  get targetId(): number { return this.shown; }

  /** undo / redo / load swap the whole project: keep the selection on the same objects, or fall back to the main shape */
  private onStore(kind: string): void {
    const after = structureKeys(this.parts);
    if (kind === 'history' || kind === 'load') {
      this.layoutRev++;
      const m = selectionAfterHistory(this.sel, this.selected, this.keys, after);
      const shown = selectionAfterHistory([this.shown], this.shown, this.keys, after).primary;
      const anchor = selectionAfterHistory([this.anchor], this.anchor, this.keys, after).primary;
      const changed = m.primary !== this.selected || m.sel.length !== this.sel.length || shown !== this.shown;
      this.sel = m.sel; this.selected = m.primary; this.shown = shown; this.anchor = anchor;
      this.keys = after;
      if (changed) this.onSelect?.(this.selected);
      return;
    }
    if (after.length !== this.keys.length || after.some((k, i) => k !== this.keys[i])) this.layoutRev++;
    this.keys = after;
  }

  private get parts(): Part[] { return this.ctx.store.state.params.parts; }

  /** the shape of object `id` in the current project */
  private shapeOf(id: number): ShapeParams | undefined { return id === MAIN_SEL ? this.ctx.store.state.params : this.parts[id]?.shape; }

  /** objects an action started on `i` applies to: the whole selection when `i` is in a multi-selection, else just `i` */
  private targets(i: number): number[] { return this.sel.length > 1 && this.sel.includes(i) ? inListOrder(this.sel) : [i]; }

  /** selected parts an edit started on part `i` applies to */
  private partTargets(i: number): number[] { return this.sel.length > 1 && this.sel.includes(i) ? partsOf(this.sel) : [i]; }

  // ------------------------------------------------------------------------------------------------ list actions

  /** show or hide an object (MAIN_SEL = the main shape); used by the eye buttons and the H hotkey. Acts on the whole selection when `i` is part of a multi-selection. */
  toggleHidden(i: number): void {
    const shape = this.shapeOf(i);
    if (!shape) return;
    const ids = this.targets(i);
    const hide = !shape.hidden;
    const label = ids.length > 1 ? countLabel(hide ? 'Hide' : 'Show', ids.length, 'object') : `${hide ? 'Hide' : 'Show'} ${i === MAIN_SEL ? 'main shape' : 'part'}`;
    this.ctx.store.update((p) => {
      for (const id of ids) {
        const s = id === MAIN_SEL ? p.params : p.params.parts[id]?.shape;
        if (!s) continue;
        if (hide) s.hidden = true; else delete s.hidden;
      }
    }, { label });
  }

  showAll(): void {
    this.ctx.store.update((p) => { delete p.params.hidden; for (const q of p.params.parts) delete q.shape.hidden; }, { label: 'Show all' });
  }

  /** selects an object from code (list click, new part): marks it and tells the gizmo */
  private pick(i: number): void { this.mark(i); this.onSelect?.(i); }

  /** copies the main shape (without its parts) into a new Unite part at the origin */
  duplicateMain(): void {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) return;
    store.update((p) => {
      const copy = JSON.parse(JSON.stringify(p.params)) as ShapeParams;
      copy.parts = [];
      p.params.parts.push({ shape: copy, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '' });
    }, { label: 'Duplicate main shape' });
    this.rebuild();
    this.pick(store.state.params.parts.length - 1);
  }

  /**
   * Makes part `k` the main shape. The old main shape becomes a Unite part (kept) or is dropped. The saved format keeps one
   * main shape, so this swaps which shape plays that role: every other part's offset moves by the opposite amount, and the
   * build-wide turn and anchor stay with the main slot. Returns false (with a toast) when the part cannot take over.
   */
  promote(k: number, keepOld: boolean): boolean {
    const { store } = this.ctx;
    if (!store.state.params.parts[k]) return false;
    const why = promoteBlocker(store.state.params, k);
    if (why) { toast(`${why} Set it to Unite, repeat 1, turn 0 first.`, 'error'); return false; }
    store.update((p) => { p.params = promotePart(p.params, k, keepOld); }, { label: keepOld ? `Swap main with part ${k + 1}` : 'Remove main shape' });
    this.rebuild();
    this.pick(MAIN_SEL);
    return true;
  }

  /** swap the main shape with the first part */
  swapMain(): void { if (this.ctx.store.state.params.parts.length) this.promote(0, true); }

  /** remove the main shape: the first part takes its place */
  removeMain(): void {
    if (!this.ctx.store.state.params.parts.length) { toast('Main is the only shape. Add a part first, or pick another shape.', 'info'); return; }
    this.promote(0, false);
  }

  /** bakes the main shape (MAIN_SEL) or part `i` into a SCULPT in the same place; its turn stays a setting. On a multi-selection it converts every selected object. */
  async convert(i: number): Promise<void> {
    const { store } = this.ctx;
    const ids = this.targets(i);
    const rev = this.layoutRev;
    const done: { id: number; next: ShapeParams }[] = [];
    let why = '';
    const jobs: { id: number; shape: ShapeParams }[] = [];
    for (const id of ids) {
      const shape = this.shapeOf(id);
      if (!shape) continue;
      if (shape.type === 'SCULPT') { why ||= 'Already a sculpt: select it and press the Sculpt button.'; continue; }
      if (shape.type === 'SCHEMATIC') { why ||= 'Schematics cannot be converted to a sculpt yet.'; continue; }
      jobs.push({ id, shape });
    }
    // baking runs in the worker, so a big shape cannot freeze the page
    const baked = await Promise.all(jobs.map(async ({ id, shape }) => {
      try { return { id, next: { ...(await this.ctx.client.toSculpt(shape)), ...(shape.name ? { name: shape.name } : {}) } as ShapeParams }; } catch (e) { why ||= (e as Error).message; return null; }
    }));
    if (rev !== this.layoutRev) { toast('The object list changed while converting. Convert again.', 'info'); return; }
    for (const b of baked) if (b) done.push(b);
    if (!done.length) { if (why) toast(why, why.startsWith('Already') || why.startsWith('Schematics') ? 'info' : 'error'); return; }
    store.update((p) => {
      for (const { id, next } of done) {
        if (id === MAIN_SEL) p.params = { ...next, parts: p.params.parts };
        else { const part = p.params.parts[id]; if (part) part.shape = { ...next, parts: [] }; }
      }
    }, { label: done.length === 1 ? 'Convert to sculpt' : `Convert ${done.length} objects to sculpt` });
    this.onSelect?.(this.selected);
    toast(done.length === 1 ? 'Converted to a sculpt. Press Sculpt in the view toolbar to edit faces.' : `Converted ${done.length} objects to sculpts.${why ? ` Skipped the rest: ${why}` : ''}`, 'ok');
  }

  add(): void {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) return;
    const base = defaultParams('SPHERE');
    store.update((p) => {
      // beside the main shape (not buried inside it), so the new part is visible at once
      const { size, x } = newPartPlacement(p.params.size);
      p.params.parts.push({ shape: { ...base, size }, operation: 'UNITE', x, y: 0, z: 0, block: '', repeat: 1, camo: '' });
    }, { label: 'Add part' });
    this.rebuild();
    this.pick(store.state.params.parts.length - 1);
  }

  private move(i: number, d: -1 | 1): void {
    const j = i + d;
    const { store } = this.ctx;
    if (i < 0 || j < 0 || j >= store.state.params.parts.length) return;
    store.update((p) => { const a = p.params.parts; [a[i], a[j]] = [a[j], a[i]]; }, { label: 'Reorder parts' });
    this.rebuild();
    this.pick(j);
  }

  /** removes part `i`, or every selected part when `i` is in a multi-selection */
  remove(i: number): void {
    const del = this.sel.length > 1 && this.sel.includes(i) ? partsOf(this.sel) : [i];
    if (!del.length) return;
    this.ctx.store.update((p) => { for (const k of [...del].sort((a, b) => b - a)) p.params.parts.splice(k, 1); }, { label: countLabel('Delete', del.length) });
    this.rebuild();
    this.pick(afterDelete(del, this.parts.length));
  }

  /** duplicates part `i` (copy lands right after it), or every selected part when `i` is in a multi-selection */
  duplicate(i: number): void {
    const { store } = this.ctx;
    const room = MAX_PARTS - store.state.params.parts.length;
    if (room <= 0) return;
    const sources = this.sel.length > 1 && this.sel.includes(i) ? partsOf(this.sel) : [i];
    const plan = duplicatePlan(sources, room);
    if (!plan.sources.length) return;
    store.update((p) => {
      for (const k of [...plan.sources].sort((a, b) => b - a)) p.params.parts.splice(k + 1, 0, JSON.parse(JSON.stringify({ ...p.params.parts[k], shape: { ...p.params.parts[k].shape, path: Array.from(p.params.parts[k].shape.path) } })) as Part);
    }, { label: countLabel('Duplicate', plan.sources.length) });
    this.rebuild();
    if (plan.created.length < sources.length) toast(`Part limit reached: duplicated ${plan.created.length} of ${sources.length}.`, 'info');
    this.setSelection(plan.created, plan.created[plan.created.length - 1], true);
  }

  // ------------------------------------------------------------------------------------------------ selection

  /** marks one object in the list and shows its properties (-1 clears the highlight but keeps the properties) */
  private mark(i: number): void {
    this.sel = i === -1 ? [] : [i];
    if (i !== -1) this.anchor = i;
    this.selected = i;
    if (i !== -1) this.shown = i;
    this.paint();
  }

  /** selects several objects at once; `primary` is the one the properties and the gizmo follow */
  private setSelection(ids: number[], primary: number, notify: boolean): void {
    this.sel = ids;
    this.selected = primary;
    if (primary !== -1) this.shown = primary;
    this.paint();
    if (notify) this.onSelect?.(primary);
  }

  /** the 3D gizmo selected an object */
  setSelected(i: number): void {
    this.mark(i);
    this.rows[rowOf(i)]?.el.scrollIntoView({ block: 'nearest' });
  }

  /** list click: plain selects one, Ctrl/Cmd toggles, Shift selects the range from the anchor */
  private rowClick(idx: number, e: { ctrlKey: boolean; metaKey: boolean; shiftKey: boolean }): void {
    if (e.ctrlKey || e.metaKey) {
      const next = toggleSelection(this.sel, idx);
      this.anchor = idx;
      this.setSelection(next, next.includes(idx) ? idx : (next[next.length - 1] ?? -1), true);
    } else if (e.shiftKey) {
      const from = this.anchor === -1 || !this.sel.length ? idx : this.anchor;
      this.setSelection(rangeSelect(from, idx, this.parts.length), idx, true);
    } else { this.anchor = idx; this.pick(idx); }
  }

  private focusRow(row: number): void { this.rows[row]?.el.focus(); this.rows[row]?.el.scrollIntoView({ block: 'nearest' }); }

  setCounts(labelCounts: number[]): void { this.counts = labelCounts; this.syncRows(); }

  private signature(): string { return this.ctx.store.state.params.parts.map((p) => p.shape.type).join(','); }

  sync(): void {
    const parts = this.ctx.store.state.params.parts;
    if (this.shown >= parts.length) this.shown = MAIN_SEL;
    if (this.selected >= parts.length) this.selected = -1;
    this.sel = pruneSelection(this.sel, parts.length);
    if (this.anchor >= parts.length) this.anchor = MAIN_SEL;
    if (this.signature() !== this.sig || parts.length + 1 !== this.rows.length) this.rebuild();
    this.addBtn.disabled = parts.length >= MAX_PARTS;
    this.syncRows();
    this.paint();
  }

  // ------------------------------------------------------------------------------------------------ outliner

  private rebuild(): void {
    this.layoutRev++;
    this.cancelRename?.();
    this.closeMenuFn?.();
    this.sig = this.signature();
    this.outliner.textContent = '';
    const n = this.ctx.store.state.params.parts.length;
    this.rows = [];
    for (let i = -1; i < n; i++) {
      const idx = i === -1 ? MAIN_SEL : i;
      const eye = iconButton('eye', 'Show or hide (H)', () => this.toggleHidden(idx));
      const name = h('span', { class: 'out-name', title: 'Double-click to rename (F2)' });
      const meta = h('span', { class: 'muted out-meta' });
      const el = h('div', { class: 'out-row', role: 'option', tabindex: -1, 'aria-selected': 'false', draggable: idx >= 0 ? 'true' : undefined }, eye, h('span', { class: 'dot', style: { background: hex(defaultLabelColor(i)) } }), name, meta);
      el.addEventListener('click', (e) => { if (!(e.target as HTMLElement).closest('button, input')) this.rowClick(idx, e); });
      el.addEventListener('dblclick', (e) => { if ((e.target as HTMLElement).closest('.out-name')) this.startRename(idx); });
      el.addEventListener('keydown', (e) => this.rowKey(idx, e));
      el.addEventListener('contextmenu', (e) => {
        e.preventDefault();
        if (!this.sel.includes(idx)) { this.anchor = idx; this.pick(idx); }
        this.openMenu(idx, e.clientX, e.clientY);
      });
      el.addEventListener('dragstart', (e) => this.dragStart(idx, e));
      el.addEventListener('dragover', (e) => this.dragOver(idx, e));
      el.addEventListener('drop', (e) => { if (this.dragIds) { e.preventDefault(); this.finishDrop(); } });
      el.addEventListener('dragend', () => this.endDrag());
      this.rows.push({ el, name, meta, eye });
      this.outliner.append(el);
    }
    this.paint();
  }

  private syncRows(): void {
    const params = this.ctx.store.state.params;
    if (this.rows.length !== params.parts.length + 1) return;
    this.rows.forEach((r, k) => {
      const s = k === 0 ? params : params.parts[k - 1].shape;
      const part = k === 0 ? null : params.parts[k - 1];
      const label = shapeLabel(s.type);
      r.name.textContent = displayName(s.name, k, label);
      r.name.title = s.name ? `${displayName(undefined, k, label)} (double-click to rename)` : 'Double-click to rename (F2)';
      const count = this.counts[k];
      r.meta.textContent = `${part ? `${OPS.find((o) => o.v === part.operation)?.label ?? ''}${part.repeat > 1 ? ` ×${part.repeat}` : ''}` : ''}${count !== undefined ? ` ${count.toLocaleString()}` : ''}`;
      r.el.classList.toggle('is-hidden', !!s.hidden);
      r.eye.classList.toggle('off', !!s.hidden);
    });
  }

  /** selection highlight, aria and the roving tab stop; then the properties and the header count */
  private paint(): void {
    const stop = this.rows[rowOf(this.shown)] ? rowOf(this.shown) : 0;
    this.rows.forEach((r, k) => {
      const id = idOf(k), on = this.sel.includes(id);
      r.el.classList.toggle('selected', on);
      r.el.classList.toggle('primary', on && id === this.selected);
      r.el.setAttribute('aria-selected', String(on));
      r.el.tabIndex = k === stop ? 0 : -1;
    });
    const n = this.parts.length;
    this.info.textContent = `Objects · ${n} / ${MAX_PARTS} parts${this.sel.length > 1 ? ` · ${this.sel.length} selected` : ''}`;
    this.showProps();
  }

  /** keys on a focused row: arrows move (Shift extends), Home/End jump, F2 renames, Ctrl+A selects all, the menu key opens the context menu */
  private rowKey(idx: number, e: KeyboardEvent): void {
    if (e.target !== e.currentTarget) return; // typing in the rename box, or a button inside the row
    const n = this.parts.length;
    const row = rowOf(idx);
    const go = (to: number): void => {
      e.preventDefault(); e.stopPropagation(); // keep the gizmo from nudging the part
      const r = Math.max(0, Math.min(n, to)), id = idOf(r);
      if (e.shiftKey) this.setSelection(rangeSelect(this.anchor === -1 || !this.sel.length ? idx : this.anchor, id, n), id, true);
      else { this.anchor = id; this.pick(id); }
      this.focusRow(r);
    };
    if (e.key === 'ArrowDown') go(row + 1);
    else if (e.key === 'ArrowUp') go(row - 1);
    else if (e.key === 'Home') go(0);
    else if (e.key === 'End') go(n);
    else if (e.key === 'F2') { e.preventDefault(); this.startRename(idx); }
    else if ((e.key === 'a' || e.key === 'A') && (e.ctrlKey || e.metaKey)) { e.preventDefault(); this.setSelection(rangeSelect(MAIN_SEL, n - 1, n), idx, true); }
    else if (e.key === 'ContextMenu' || (e.key === 'F10' && e.shiftKey)) {
      e.preventDefault();
      const r = this.rows[row].el.getBoundingClientRect();
      if (!this.sel.includes(idx)) { this.anchor = idx; this.pick(idx); }
      this.openMenu(idx, r.left + 24, r.bottom - 4);
    } else if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); this.rowClick(idx, e); }
  }

  // ------------------------------------------------------------------------------------------------ rename

  /** replaces the row's name with a text box. Enter commits, Esc cancels, leaving the box commits. */
  startRename(id: number): void {
    const row = this.rows[rowOf(id)];
    const shape = this.shapeOf(id);
    if (!row || !shape) return;
    this.cancelRename?.();
    this.closeMenuFn?.();
    const initial = shape.name ?? '';
    const placeholder = displayName(undefined, rowOf(id), shapeLabel(shape.type));
    const input = h('input', { class: 'input out-rename', type: 'text', maxlength: MAX_NAME, 'aria-label': 'Object name', placeholder, value: initial });
    const wasDraggable = row.el.getAttribute('draggable');
    row.el.removeAttribute('draggable');
    row.name.hidden = true;
    row.name.after(input);
    let finished = false;
    const finish = (commit: boolean, refocus: boolean): void => {
      if (finished) return;
      finished = true;
      this.cancelRename = null;
      const value = input.value;
      input.remove();
      row.name.hidden = false;
      if (wasDraggable) row.el.setAttribute('draggable', wasDraggable);
      if (commit) {
        const next = normalizeShapeName(value);
        if (next !== normalizeShapeName(initial)) {
          this.ctx.store.update((p) => {
            const s = id === MAIN_SEL ? p.params : p.params.parts[id]?.shape;
            if (!s) return;
            if (next) s.name = next; else delete s.name;
          }, { label: id === MAIN_SEL ? 'Rename main shape' : 'Rename part' });
        }
      }
      this.syncRows();
      this.showProps();
      if (refocus) row.el.focus();
    };
    this.cancelRename = () => finish(false, false);
    input.addEventListener('keydown', (e) => {
      e.stopPropagation();
      if (e.key === 'Enter') { e.preventDefault(); finish(true, true); }
      else if (e.key === 'Escape') { e.preventDefault(); finish(false, true); }
    });
    input.addEventListener('blur', () => finish(true, false));
    input.addEventListener('click', (e) => e.stopPropagation());
    input.addEventListener('dblclick', (e) => e.stopPropagation());
    input.focus();
    input.select();
  }

  // ------------------------------------------------------------------------------------------------ drag to reorder

  private dragStart(idx: number, e: DragEvent): void {
    if (idx < 0 || (e.target as HTMLElement).closest('input')) { e.preventDefault(); return; }
    if (!this.sel.includes(idx)) { this.anchor = idx; this.pick(idx); }
    this.dragIds = this.sel.length > 1 ? partsOf(this.sel) : [idx];
    e.dataTransfer?.setData('text/plain', 'shapewright-reorder');
    if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move';
    for (const k of this.dragIds) this.rows[rowOf(k)]?.el.classList.add('dragging');
  }

  private dragOver(idx: number, e: DragEvent): void {
    if (!this.dragIds) return;
    e.preventDefault();
    if (e.dataTransfer) e.dataTransfer.dropEffect = 'move';
    const row = rowOf(idx);
    const r = this.rows[row].el.getBoundingClientRect();
    const before = row > 0 && e.clientY < r.top + r.height / 2;
    // the gap is a part index: 0 sits right under the main row
    this.showDrop(row, before ? 'before' : 'after', before ? row - 1 : row);
  }

  private showDrop(row: number, side: 'before' | 'after', gap: number): void {
    this.clearDrop();
    this.dropGap = gap;
    this.rows[row]?.el.classList.add(side === 'before' ? 'drop-before' : 'drop-after');
  }

  private clearDrop(): void {
    for (const r of this.rows) r.el.classList.remove('drop-before', 'drop-after');
    this.dropGap = -1;
  }

  private endDrag(): void {
    this.clearDrop();
    for (const r of this.rows) r.el.classList.remove('dragging');
    this.dragIds = null;
  }

  private finishDrop(): void {
    const ids = this.dragIds, gap = this.dropGap;
    this.endDrag();
    if (ids && gap >= 0) this.reorder(ids, gap);
  }

  /** moves parts `ids` to the gap `gap` (0 = first) as one undo step */
  reorder(ids: number[], gap: number): void {
    const n = this.parts.length;
    const order = reorderOrder(n, ids, gap);
    if (isIdentity(order)) return;
    const keep = remapAfterOrder(this.sel, order);
    const primary = remapAfterOrder([this.selected], order)[0];
    this.ctx.store.update((p) => { p.params.parts = applyOrder(p.params.parts, order); }, { label: 'Reorder parts' });
    this.rebuild();
    this.setSelection(keep, primary, true);
  }

  // ------------------------------------------------------------------------------------------------ context menu

  private openMenu(idx: number, x: number, y: number): void {
    this.closeMenuFn?.();
    const shape = this.shapeOf(idx);
    if (!shape) return;
    const ids = this.targets(idx);
    const multi = ids.length > 1;
    const nParts = ids.filter((k) => k >= 0).length;
    const full = this.parts.length >= MAX_PARTS;
    const items: MenuItem[] = [
      { label: 'Rename', run: () => this.startRename(idx), disabled: multi },
      { label: multi ? `Duplicate ${nParts} parts` : 'Duplicate', run: () => (idx === MAIN_SEL ? this.duplicateMain() : this.duplicate(idx)), disabled: full || (multi && !nParts) },
      { label: shape.hidden ? (multi ? 'Show selected' : 'Show') : (multi ? 'Hide selected' : 'Hide'), run: () => this.toggleHidden(idx) },
      { label: multi ? `Convert ${ids.length} to sculpt` : 'Convert to sculpt', run: () => this.convert(idx) },
    ];
    if (!multi) {
      if (idx === MAIN_SEL) items.push({ label: 'Swap with first part', run: () => this.swapMain(), disabled: !this.parts.length });
      else items.push({ label: 'Swap with main', run: () => { this.promote(idx, true); } });
    }
    items.push({ label: multi ? `Delete ${nParts} parts` : 'Delete', run: () => (idx === MAIN_SEL ? this.removeMain() : this.remove(idx)), danger: true, disabled: multi && !nParts });

    const menu = h('div', { class: 'ctx-menu', role: 'menu', 'aria-label': 'Object actions' });
    const buttons: HTMLButtonElement[] = [];
    for (const it of items) {
      const b = h('button', { class: `ctx-item${it.danger ? ' danger' : ''}`, role: 'menuitem', type: 'button', tabindex: -1, disabled: it.disabled }, it.label);
      b.addEventListener('click', () => { close(false); it.run(); });
      buttons.push(b);
      menu.append(b);
    }
    document.body.append(menu);
    const w = menu.offsetWidth, hgt = menu.offsetHeight;
    menu.style.left = `${Math.max(4, Math.min(x, window.innerWidth - w - 4))}px`;
    menu.style.top = `${Math.max(4, Math.min(y, window.innerHeight - hgt - 4))}px`;
    const enabled = buttons.filter((b) => !b.disabled);
    enabled[0]?.focus();
    menu.addEventListener('keydown', (e) => {
      const at = enabled.indexOf(document.activeElement as HTMLButtonElement);
      if (e.key === 'ArrowDown') { e.preventDefault(); enabled[(at + 1) % enabled.length]?.focus(); }
      else if (e.key === 'ArrowUp') { e.preventDefault(); enabled[(at - 1 + enabled.length) % enabled.length]?.focus(); }
      else if (e.key === 'Home') { e.preventDefault(); enabled[0]?.focus(); }
      else if (e.key === 'End') { e.preventDefault(); enabled[enabled.length - 1]?.focus(); }
      else if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(true); }
      else if (e.key === 'Tab') { e.preventDefault(); close(true); }
    });
    const outside = (e: Event): void => { if (!menu.contains(e.target as Node)) close(false); };
    const away = (): void => close(false);
    document.addEventListener('pointerdown', outside, true);
    window.addEventListener('blur', away);
    window.addEventListener('resize', away);
    window.addEventListener('scroll', away, true);
    const close = (refocus: boolean): void => {
      if (this.menuEl !== menu) return;
      this.menuEl = null; this.closeMenuFn = null;
      document.removeEventListener('pointerdown', outside, true);
      window.removeEventListener('blur', away);
      window.removeEventListener('resize', away);
      window.removeEventListener('scroll', away, true);
      menu.remove();
      if (refocus) this.rows[rowOf(idx)]?.el.focus();
    };
    this.menuEl = menu;
    this.closeMenuFn = () => close(false);
  }

  // ------------------------------------------------------------------------------------------------ copy and paste

  /** Ctrl+C with the list or the viewport focused: the selected parts go to the clipboard (and to a fallback kept in memory) */
  private clipKey(e: KeyboardEvent): void {
    if (!(e.ctrlKey || e.metaKey) || e.altKey || e.shiftKey || e.defaultPrevented || e.key.toLowerCase() !== 'c') return;
    if (!this.clipScope(e.target) || window.getSelection()?.toString()) return;
    const ids = partsOf(this.sel);
    if (!ids.length) { toast('Select one or more parts to copy (the main shape stays put).', 'info'); return; }
    e.preventDefault();
    const text = encodeClipboard(ids.map((k) => this.parts[k]));
    this.memClip = text;
    this.pasteRound = 0;
    this.lastPasted = '';
    try { void navigator.clipboard.writeText(text).catch(() => { /* the in-memory copy stays */ }); } catch { /* no clipboard API */ }
    toast(`Copied ${ids.length} ${ids.length === 1 ? 'part' : 'parts'}. Ctrl+V pastes.`, 'ok', 1800);
  }

  /** Ctrl+V: our own text (or an empty / unreadable clipboard with something copied here) pastes parts; anything else is left to the app */
  private onPaste(e: ClipboardEvent): void {
    if (!this.clipScope(e.target)) return;
    const text = e.clipboardData?.getData('text/plain') ?? '';
    const parts = decodeClipboard(text) ?? (text.trim() ? null : decodeClipboard(this.memClip));
    if (!parts) return;
    e.preventDefault();
    this.pasteParts(parts, text.startsWith('shapewright-parts:') ? text : (this.memClip ?? ''));
  }

  /** the list or the viewport has focus, no text is selected and the panel is on screen */
  private clipScope(target: EventTarget | null): boolean {
    if (!this.el.offsetParent || isTypingTarget(target)) return false;
    const t = target as HTMLElement | null;
    return !t || t === document.body || t.tagName === 'CANVAS' || this.outliner.contains(t);
  }

  /** appends the parts one block off the originals (more each time the same copy is pasted), up to the 16-part limit */
  pasteParts(incoming: Part[], source = ''): void {
    const { store } = this.ctx;
    const fit = pasteCapacity(store.state.params.parts.length, incoming.length);
    if (!fit) { toast(`Part limit reached (${MAX_PARTS}).`, 'info'); return; }
    this.pasteRound = source && source === this.lastPasted ? this.pasteRound + 1 : 0;
    this.lastPasted = source;
    const add = offsetParts(incoming.slice(0, fit), this.pasteRound + 1);
    const first = store.state.params.parts.length;
    store.update((p) => { p.params.parts.push(...add); }, { label: countLabel('Paste', add.length) });
    this.rebuild();
    const created = add.map((_, k) => first + k);
    this.setSelection(created, created[created.length - 1], true);
    toast(fit < incoming.length ? `Pasted ${fit} of ${incoming.length} parts (limit ${MAX_PARTS}).` : `Pasted ${fit} ${fit === 1 ? 'part' : 'parts'}.`, fit < incoming.length ? 'info' : 'ok', 1800);
  }

  // ------------------------------------------------------------------------------------------------ properties

  private showProps(): void {
    const params = this.ctx.store.state.params;
    const main = this.shown === MAIN_SEL;
    this.mainProps.hidden = !main;
    this.partProps.hidden = main;
    const n = params.parts.length;
    const shape = main ? params : params.parts[this.shown]?.shape;
    this.propsTitle.textContent = displayName(shape?.name, rowOf(this.shown), shapeLabel(shape?.type ?? ''));
    const multi = this.sel.length > 1 && this.sel.includes(this.shown);
    const nSel = multi ? this.sel.length : 1;
    const nPartSel = multi ? partsOf(this.sel).length : 1;
    this.tools.up.hidden = this.tools.down.hidden = main;
    this.tools.up.disabled = this.shown <= 0;
    this.tools.down.disabled = this.shown >= n - 1;
    this.tools.swap.disabled = main && n === 0;
    this.tools.swap.title = main ? 'Swap with the first part (it becomes the main shape)' : 'Swap with the main shape';
    this.tools.swap.setAttribute('aria-label', this.tools.swap.title);
    this.tools.copy.title = multi && !main ? `Duplicate ${nPartSel} selected parts` : 'Duplicate';
    this.tools.convert.title = multi ? `Convert ${nSel} selected objects to sculpts` : 'Convert to sculpt: bake the shape and its modifiers into blocks you can edit face by face';
    this.tools.trash.title = main ? 'Remove the main shape (the first part takes over)' : multi ? `Remove ${nPartSel} selected parts` : 'Remove part';
    if (main) this.mainMirror.sync(); else this.partSync();
    this.onTarget?.();
  }

  private edit(i: number, fn: (p: Part) => void, key: string): void {
    this.ctx.store.update((p) => { const part = p.params.parts[i]; if (part) fn(part); }, { key: `part${i}:${key}` });
  }

  /** the controls for the selected part, built once and re-pointed at whichever part is shown */
  private buildPartProps(): void {
    const { ctx } = this;
    const store = ctx.store;
    const part = (): Part => store.state.params.parts[this.shown];
    const ed = (fn: (p: Part) => void, key: string): void => this.edit(this.shown, fn, key);
    const mirror = mirrorRow(() => part().shape, (fn, key) => ed((p) => fn(p.shape), `shape:${key}`));

    const op = segmentedControl({ label: 'Operation', options: OPS.map((o) => o.label), small: true, onPick: (k) => {
      const i = this.shown, ids = this.partTargets(i);
      store.update((p) => { for (const id of ids) { const q = p.params.parts[id]; if (q) q.operation = OPS[k].v; } },
        { key: `part${i}:op`, label: ids.length > 1 ? `Set operation on ${ids.length} parts` : 'Set operation' });
    } });
    op.el.querySelectorAll('.seg-btn').forEach((b, k) => { (b as HTMLElement).title = OPS[k].hint; });

    const typeBtn = h('button', { class: 'btn wide', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false' });
    typeBtn.addEventListener('click', () => {
      const i = this.shown;
      const sp = shapePicker(ctx, (type) => {
        pop.close();
        const cur = store.state.params.parts[i]?.shape;
        if (!cur) return;
        if (cur.type === 'SCULPT' && type !== 'SCULPT' && !window.confirm('Replace the sculpt with a new shape? The edited blocks are lost (Undo brings them back).')) return;
        store.update((p) => {
          const q = p.params.parts[i];
          if (q) q.shape = reshape(q.shape, type, false);
        }, { label: 'Change part shape' });
      }, { compact: true });
      const pop = popover(typeBtn, sp.el, { width: 300, className: 'shape-pop' });
      sp.sync(part().shape.type);
      sp.focusSearch();
    });

    /** a number box for the shown part. Offsets (X/Y/Z) nudge every other selected part by the same change. */
    const mkNum = (label: string, field: 'x' | 'y' | 'z' | 'repeat', min: number, max: number, nudge: boolean): { el: HTMLElement; sync(): void } => {
      const input = h('input', { class: 'input num', type: 'number', min, max, step: 1, 'aria-label': label });
      input.addEventListener('input', () => {
        if (!Number.isFinite(input.valueAsNumber)) return;
        const i = this.shown, v = clamp(Math.round(input.valueAsNumber), min, max);
        const others = nudge ? this.partTargets(i).filter((k) => k !== i) : [];
        const d = v - (store.state.params.parts[i]?.[field] ?? v);
        store.update((p) => {
          const q = p.params.parts[i];
          if (!q) return;
          q[field] = v;
          for (const k of others) { const o = p.params.parts[k]; if (o) o[field] = clamp(o[field] + d, min, max); }
        }, { key: `part${i}:${label}`, label: others.length ? `Move ${others.length + 1} parts` : undefined });
      });
      return { el: h('label', { class: 'field' }, h('span', { class: 'plabel' }, label), input), sync: () => { if (document.activeElement !== input) input.value = String(part()[field]); } };
    };
    const nx = mkNum('X', 'x', -512, 512, true);
    const ny = mkNum('Y', 'y', -512, 512, true);
    const nz = mkNum('Z', 'z', -512, 512, true);
    const nr = mkNum('Repeat', 'repeat', 1, 64, false);
    nr.el.title = 'Copies placed around the main shape\'s vertical axis';
    const center = h('button', { class: 'btn', type: 'button', title: 'Offset so this part sits in the middle of the main shape', onClick: async () => {
      const i = this.shown, rev = this.layoutRev;
      try {
        const off = await ctx.client.centerOffset(store.state.params, i);
        if (!off) return;
        // reorder / delete / undo while the worker was busy: index i may be a different part now
        if (rev !== this.layoutRev || !store.state.params.parts[i]) { toast('The part list changed while centering. Press Center again.', 'info'); return; }
        this.edit(i, (p) => { p.x = off[0]; p.y = off[1]; p.z = off[2]; }, 'center');
      } catch (e) { toast(`Could not center: ${(e as Error).message}`, 'error'); }
    } }, icon('target', 14), 'Center in main');

    const blockBtn = h('button', { class: 'btn wide', type: 'button', 'aria-haspopup': 'dialog' });
    const blockClear = iconButton('x', 'Use the main palette', () => ed((p) => { p.block = ''; }, 'block'));
    bindBlockHover(blockBtn, () => part()?.block ?? '');
    blockBtn.addEventListener('click', () => openBlockPicker(blockBtn, part().block || null, (id) => ed((p) => { p.block = id; }, 'block')));

    const editor = new ShapeEditor({
      get: () => part().shape,
      edit: (fn, key) => ed((p) => fn(p.shape), `shape:${key}`),
    }, ctx, { groupPrefix: 'part:' });

    this.partProps.append(op.el,
      h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Shape'), typeBtn),
      h('div', { class: 'offsets' }, nx.el, ny.el, nz.el, nr.el),
      h('div', { class: 'row gap' }, center),
      mirror.el,
      h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Block'), h('div', { class: 'row gap grow' }, blockBtn, blockClear)),
      editor.el);

    this.partSync = () => {
      const p = part();
      if (!p) return;
      mirror.sync();
      op.sync(OPS.findIndex((o) => o.v === p.operation), 0);
      typeBtn.textContent = shapeLabel(p.shape.type);
      for (const n of [nx, ny, nz, nr]) n.sync();
      blockBtn.textContent = '';
      if (p.block) blockBtn.append(blockThumb(p.block, 16), h('span', null, blockTitle(p.block)));
      else blockBtn.append(h('span', { class: 'muted' }, 'Main palette'));
      blockClear.hidden = !p.block;
      editor.sync();
    };
  }
}
