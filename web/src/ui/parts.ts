// Parts panel: up to 16 extra shapes combined with the main shape by UNITE / SUBTRACT / INTERSECT / EXCLUDE, optionally collected in groups.
// The outliner is a tree: groups show as rows with their member parts beneath. It supports names (double-click / F2), multi-select
// (Ctrl/Shift+click), drag-to-reorder and drag-into-group, copy/paste and a context menu. Ctrl+G groups the selected parts.

import { defaultParams } from '../gen';
import { planeToValue, valueToPlane } from '../gen/mirrorPlane';
import { skippedForGroup } from '../gen/modsSkipped';
import { promoteBlocker, promotePart } from '../gen/promote';
import type { Group, Operation, Part, ShapeParams } from '../gen/types';
import { defaultLabelColor } from '../render/mesh';
import { blockThumb, blockTitle, openBlockPicker } from './blocks';
import { bindBlockHover } from './highlight';
import { segmentedControl, selectControl, shapeLabel, shapePicker, sliderControl, type ParamCtl } from './controls';
import { PIVOT_ANCHORS, type Bounds3 } from '../gen/groupPivot';
import { parseSculpt } from '../gen/sculptCode';
import { specOf } from '../gen/params';
import type { Ctx } from './ctx';
import { ShapeEditor, type EditorHost } from './editor';
import { ModStack } from './modStack';
import { libraryButton, setLibraryPartAdder } from './schematicLibrary';
import { isTypingTarget, mainTurn, worldToStoredDelta, type Box } from './gizmoLogic';
import { ALIGN_MODES, ALIGN_WAITING, alignAll, alignBlockReason, alignButtonTitle, alignDelta, alignLabel, alignTargets, boxOfId, type AlignMode } from './snapLogic';
import {
  MAX_GROUPS, OP_BADGE, deleteGroup, duplicateGroup, groupBlocker, groupIndexById, groupLabel, groupParts, membersOf, moveToGroup, pruneEmptyGroups,
  groupDropGap, moveGroupBlock, removeFromGroup, LOST_EFFECT_LABEL, bakeGroup, bakeProbe, cellBlocksOfGrid, cellsOfGrid, duplicateBlocker, duplicateCapacity,
  planUngroup, ungroupNeedsBounds, type MemberBounds,
} from './groupOps';
import { groupIndexOf, groupSel, isGroupSel } from './groupSel';
import { instanceIssues, mainAsPart } from '../gen/instances';
import { createInstance, instanceCount, instanceName, isInstance, makeUnique, originalOf } from './instanceOps';
import { MAIN_SEL } from './partGizmo';
import { TransformSection, type TransformApi } from './transformPanel';
import { clamp, h, icon, iconButton, popover, toast, type Popover } from './dom';
import {
  MAX_NAME, MAX_PARTS, afterDelete, buildRows, clipboardPayload, countLabel, decodeClipboardG, displayName, dropParts, duplicatePlan, encodeClipboardG,
  groupsOf, inRowOrder, newPartPlacement, normalizeShapeName, partsOf, pastePlan, pruneSelectionG, rangeSelectRows,
  historySnap, remapGroupSel, reshape, selectionAfterHistoryMap, toggleSelection, type HistorySnap, type OutRow,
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
    num.addEventListener('input', () => { if (Number.isFinite(num.valueAsNumber)) edit((s) => { s.mirror = { ...(s.mirror ?? {}), [a]: planeToValue(num.valueAsNumber) }; }, `mirrorpos${a}`); });
    row.append(btn, num);
    return { btn, num, a };
  });
  return { el: row, sync: () => {
    const m = get().mirror;
    for (const { btn, num, a } of parts) {
      const on = m?.[a] !== undefined;
      btn.setAttribute('aria-pressed', String(on));
      num.hidden = !on;
      if (on && document.activeElement !== num) num.value = String(valueToPlane(m![a] as number));
    }
  } };
}

interface Row { el: HTMLElement; name: HTMLElement; meta: HTMLElement; eye: HTMLButtonElement; chev?: HTMLButtonElement; link: HTMLElement }
interface MenuItem { label: string; run: () => void; disabled?: boolean; danger?: boolean; title?: string }
/** where a drag would land: the parts[] gap, and the group the parts join (undefined = root) */
interface Drop { gap: number; group: string | undefined }

export class PartsPanel {
  readonly el = h('div', { class: 'parts' });
  private outliner = h('div', { class: 'outliner', role: 'listbox', 'aria-label': 'Objects', 'aria-multiselectable': 'true' });
  private addBtn = h('button', { class: 'btn primary', type: 'button', onClick: () => this.add() }, icon('plus', 14), 'Add part');
  private groupBtn = iconButton('folder', 'Group selected parts (Ctrl+G)', () => this.groupSelected());
  private info = h('span', { class: 'muted' });
  /** the visible rows (tree order) and their elements, same length */
  private model: OutRow[] = [];
  private rows: Row[] = [];
  private sig = '';
  private counts: number[] = [];
  /** ids of collapsed groups (outliner only, not saved) */
  private collapsed = new Set<string>();
  /**
   * every selected object in the order they were picked: MAIN_SEL = main, 0..n-1 = parts, groupSel(i) = group i
   */
  private sel: number[] = [MAIN_SEL];
  /** the primary object: the gizmo target and what the properties show (-1 none) */
  private selected = MAIN_SEL;
  /** the object the properties show: the last real selection */
  private shown = MAIN_SEL;
  /** where Shift+click and Shift+arrows start their range */
  private anchor = MAIN_SEL;
  /** called when the primary object changes in the list (a group arrives as groupSel(i), see groupSel.ts) */
  onSelect: ((index: number) => void) | null = null;
  /** called whenever the object the properties show (and the left shape picker targets) may have changed */
  onTarget: (() => void) | null = null;
  /** part and group identity keys at the last store change, to map the selection across undo / redo */
  private keys: HistorySnap = { parts: [], keys: [], groups: [] };
  /** bumped whenever the part list is rebuilt or replaced: async work captured against an older value is stale */
  private layoutRev = 0;

  // rename, drag, menu, clipboard
  private cancelRename: (() => void) | null = null;
  private dragIds: number[] | null = null;
  /** id of the group being dragged as a whole block (dragIds is [] then) */
  private dragGroup: string | null = null;
  private drop: Drop | null = null;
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
  private groupProps = h('div', { class: 'props-body' });
  private mainMirror = mirrorRow(() => this.ctx.store.state.params, (fn, key) => this.ctx.store.update((p) => fn(p.params), { key: `main:${key}` }));
  /** the latest frame's boxes when they match the document (set by the app from the gizmo); null: no frame ready yet */
  boxSource: (() => { boxes: Box[]; groupBoxes: Box[] } | null) | null = null;
  /** typed scale / dimensions / multi transforms: set by the app (the gizmo does the work) */
  transformApi: TransformApi | null = null;
  /** one Transform section per properties body (main, part, group); only the shown one is visible */
  private transforms: TransformSection[] = [];
  /** target of the Align section ('main', 'part:N' or 'group:ID'): shared by the part and group panels */
  private alignKey = 'main';
  private aligns: { sync(): void }[] = [];
  private partSync: () => void = () => { /* set when built */ };
  private groupSync: () => void = () => { /* set when built */ };

  constructor(private ctx: Ctx) {
    const tool = (key: string, name: string, label: string, fn: () => void, cls = ''): HTMLButtonElement => (this.tools[key] = iconButton(name, label, fn, cls));
    const propsHead = h('div', { class: 'props-head' }, this.propsTitle, h('div', { class: 'part-actions' },
      tool('up', 'up', 'Move up in the list', () => this.move(this.shown, -1)),
      tool('down', 'down', 'Move down in the list', () => this.move(this.shown, 1)),
      tool('swap', 'shuffle', 'Swap with the first part (it becomes the main shape)', () => (this.shown === MAIN_SEL ? this.swapMain() : this.promote(this.shown, true))),
      tool('copy', 'copy', 'Duplicate', () => (this.shown === MAIN_SEL ? this.duplicateMain() : this.duplicate(this.shown))),
      tool('instance', 'link', 'Duplicate as instance (Alt+D): a linked copy that follows this object', () => this.instance(this.shown)),
      tool('convert', 'hammer', 'Convert to sculpt: bake the shape and its modifiers into blocks you can edit face by face', () => this.convert(this.shown)),
      tool('trash', 'trash', 'Remove', () => (this.shown === MAIN_SEL ? this.removeMain() : this.remove(this.shown)), 'danger')));
    this.buildPartProps();
    this.buildGroupProps();
    this.el.append(
      h('div', { class: 'panel-head' }, this.info, h('div', { class: 'row gap' }, this.groupBtn, libraryButton(ctx, { compact: true }), this.addBtn)),
      this.outliner,
      h('section', { class: 'props', 'aria-label': 'Properties' }, propsHead, this.mainProps, this.partProps, this.groupProps));
    this.outliner.addEventListener('dragover', (e) => {
      if (!this.dragIds || e.target !== this.outliner) return; // empty space below the rows: drop at the end, outside every group
      e.preventDefault();
      this.showDrop(this.rows.length - 1, 'drop-after', { gap: this.parts.length, group: undefined });
    });
    this.outliner.addEventListener('drop', (e) => { if (this.dragIds && e.target === this.outliner) { e.preventDefault(); this.finishDrop(); } });
    this.keys = historySnap(this.params);
    ctx.store.subscribe((kind) => this.onStore(kind));
    window.addEventListener('copy', (e) => this.onCopy(e));
    window.addEventListener('keydown', (e) => this.groupKey(e));
    window.addEventListener('paste', (e) => this.onPaste(e));
    setLibraryPartAdder((name, size) => this.addSchematicPart(name, size));
  }

  /** the main shape's parameter editor lives in the properties when the main shape is shown */
  mountMain(el: HTMLElement): void { this.mainProps.append(this.mainMirror.el, this.makeTransform().el, el); }

  private makeTransform(): TransformSection {
    const t = new TransformSection(() => this.transformApi);
    this.transforms.push(t);
    return t;
  }

  /** the Transform sections re-read the selection (a frame of boxes arrived, or the app swapped the api) */
  syncTransform(): void { for (const t of this.transforms) if (!t.el.parentElement?.closest('[hidden]')) t.sync(); }

  // ------------------------------------------------------------------------------------------------ helpers

  /** the object the properties show and the left shape picker changes: a part index, MAIN_SEL, or groupSel(i) (the picker falls back to main) */
  get targetId(): number { return this.shown; }

  /** undo / redo / load swap the whole project: keep the selection on the same objects, or fall back to the main shape */
  private onStore(kind: string): void {
    const after = historySnap(this.params);
    const same = (a: string[], b: string[]): boolean => a.length === b.length && a.every((k, i) => k === b[i]);
    const changed = !same(after.keys, this.keys.keys) || !same(after.groups, this.keys.groups);
    if (kind === 'history' || kind === 'load') {
      this.layoutRev++;
      const m = selectionAfterHistoryMap(this.sel, this.selected, this.keys, after);
      const shown = selectionAfterHistoryMap([this.shown], this.shown, this.keys, after).primary;
      const anchor = selectionAfterHistoryMap([this.anchor], this.anchor, this.keys, after).primary;
      const moved = m.primary !== this.selected || m.sel.length !== this.sel.length || shown !== this.shown;
      this.sel = m.sel; this.selected = m.primary; this.shown = shown; this.anchor = anchor;
      this.keys = after;
      if (moved) this.onSelect?.(this.selected);
      return;
    }
    if (changed) this.layoutRev++;
    this.keys = after;
  }

  private get params(): ShapeParams { return this.ctx.store.state.params; }
  private get parts(): Part[] { return this.params.parts; }
  private get groups(): Group[] { return this.params.groups ?? []; }

  private rowIdx(id: number): number { return this.model.findIndex((r) => r.id === id); }

  /** the shape of object `id` in the current project (undefined for groups) */
  private shapeOf(id: number): ShapeParams | undefined { return id === MAIN_SEL ? this.params : id >= 0 ? this.parts[id]?.shape : undefined; }

  private groupOfId(id: number): Group | undefined { return isGroupSel(id) ? this.groups[groupIndexOf(id)] : undefined; }

  /** the thing that carries the hidden flag of object `id` in `params` */
  private hiddenHolder(params: ShapeParams, id: number): { hidden?: boolean } | undefined {
    if (id === MAIN_SEL) return params;
    if (isGroupSel(id)) return params.groups?.[groupIndexOf(id)];
    return params.parts[id]?.shape;
  }

  /** objects an action started on `i` applies to: the whole selection when `i` is in a multi-selection, else just `i` */
  private targets(i: number): number[] { return this.sel.length > 1 && this.sel.includes(i) ? inRowOrder(this.sel, this.model) : [i]; }

  /** selected parts an edit started on part `i` applies to */
  private partTargets(i: number): number[] { return this.sel.length > 1 && this.sel.includes(i) ? partsOf(this.sel) : [i]; }

  // ------------------------------------------------------------------------------------------------ list actions

  /** show or hide an object (MAIN_SEL = the main shape, groupSel(i) = a group); used by the eye buttons and the H hotkey. Acts on the whole selection when `i` is part of a multi-selection. */
  toggleHidden(i: number): void {
    const first = this.hiddenHolder(this.params, i);
    if (!first) return;
    const ids = this.targets(i);
    const hide = !first.hidden;
    const g = this.groupOfId(i);
    const label = ids.length > 1 ? countLabel(hide ? 'Hide' : 'Show', ids.length, 'object')
      : g ? `${hide ? 'Hide' : 'Show'} group ${groupLabel(g, groupIndexOf(i))}` : `${hide ? 'Hide' : 'Show'} ${i === MAIN_SEL ? 'main shape' : 'part'}`;
    this.ctx.store.update((p) => {
      for (const id of ids) {
        const s = this.hiddenHolder(p.params, id);
        if (!s) continue;
        if (hide) s.hidden = true; else delete s.hidden;
      }
    }, { label });
  }

  showAll(): void {
    this.ctx.store.update((p) => { delete p.params.hidden; for (const q of p.params.parts) delete q.shape.hidden; for (const g of p.params.groups ?? []) delete g.hidden; }, { label: 'Show all' });
  }

  /** selects an object from code (list click, new part): marks it and tells the gizmo */
  private pick(i: number): void { this.mark(i); this.onSelect?.(i); }

  /** copies the main shape (without its parts) into a new Unite part at the origin */
  duplicateMain(): void {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) return;
    store.update((p) => {
      p.params.parts.push(mainAsPart(p.params));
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
      if (id >= 0 && this.parts[id]?.instanceOf !== undefined) { why ||= 'A linked instance follows its original: convert the original, or press Make unique first.'; continue; }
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
        if (id === MAIN_SEL) p.params = { ...next, parts: p.params.parts, ...(p.params.groups ? { groups: p.params.groups } : {}) };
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

  /** adds a SCHEMATIC part for an imported schematic (the schematic library's "Add as new part") and selects it */
  addSchematicPart(name: string, size: readonly number[]): boolean {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) { toast(`A shape holds at most ${MAX_PARTS} parts.`, 'error'); return false; }
    store.update((p) => {
      // beside the main shape, using the schematic's own width (a schematic part ignores `size`)
      const x = Math.max(-512, Math.min(512, Math.round(p.params.size / 2 + (size[0] ?? 0) / 2)));
      p.params.parts.push({ shape: { ...defaultParams('SCHEMATIC'), schematic: name, name: name.slice(0, MAX_NAME) }, operation: 'UNITE', x, y: 0, z: 0, block: '', repeat: 1, camo: '' });
    }, { label: 'Add schematic part' });
    this.rebuild();
    this.pick(store.state.params.parts.length - 1);
    return true;
  }

  private move(i: number, d: -1 | 1): void {
    const j = i + d;
    const { store } = this.ctx;
    if (i < 0 || j < 0 || j >= store.state.params.parts.length) return;
    store.update((p) => { const a = p.params.parts; [a[i], a[j]] = [a[j], a[i]]; }, { label: 'Reorder parts' });
    this.rebuild();
    this.pick(j);
  }

  /** removes part `i`, or every selected part when `i` is in a multi-selection; a group id removes that group with its members. Groups left empty go too. */
  remove(i: number): void {
    if (isGroupSel(i)) { this.deleteGroupAt(groupIndexOf(i)); return; }
    const del = this.sel.length > 1 && this.sel.includes(i) ? partsOf(this.sel) : [i];
    if (!del.length) return;
    this.ctx.store.update((p) => {
      for (const k of [...del].sort((a, b) => b - a)) p.params.parts.splice(k, 1);
      p.params = pruneEmptyGroups(p.params);
    }, { label: countLabel('Delete', del.length) });
    this.rebuild();
    this.pick(afterDelete(del, this.parts.length));
  }

  /** duplicates part `i` (copy lands right after it), or every selected part when `i` is in a multi-selection; a group id duplicates the group */
  duplicate(i: number): void {
    if (isGroupSel(i)) { this.duplicateGroupAt(groupIndexOf(i)); return; }
    const { store } = this.ctx;
    const room = MAX_PARTS - store.state.params.parts.length;
    const sources = this.sel.length > 1 && this.sel.includes(i) ? partsOf(this.sel) : [i];
    if (sources.length > room) { toast(`Duplicate needs ${sources.length} part slots, ${room} available.`, 'info'); return; }
    const plan = duplicatePlan(sources, room);
    if (!plan.sources.length) return;
    store.update((p) => {
      for (const k of [...plan.sources].sort((a, b) => b - a)) p.params.parts.splice(k + 1, 0, JSON.parse(JSON.stringify({ ...p.params.parts[k], shape: { ...p.params.parts[k].shape, path: Array.from(p.params.parts[k].shape.path) } })) as Part);
    }, { label: countLabel('Duplicate', plan.sources.length) });
    this.rebuild();
    this.setSelection(plan.created, plan.created[plan.created.length - 1], true);
  }

  // ------------------------------------------------------------------------------------------------ instances (linked copies, gen/instances.ts)

  /** display name of object `id` (part or group) for labels and the "Linked to" banner */
  private objectLabel(id: number): string {
    const g = this.groupOfId(id);
    if (g) return groupLabel(g, groupIndexOf(id));
    const s = this.shapeOf(id);
    return s ? s.name?.trim() || shapeLabel(s.type) : '';
  }

  /** Alt+D: a linked copy of part `i` (or group groupSel(i)) next to it, selected, as one undo step. An instance's instance links to the same original. */
  instance(i: number): void {
    if (i === -1) return;
    const before = this.params;
    const orig = originalOf(before, i) ?? i;
    const res = createInstance(before, i, instanceName(this.objectLabel(orig)));
    if ('error' in res) { toast(res.error, 'error', 4000); return; }
    this.ctx.store.update((p) => { p.params = res.params; }, { label: `${res.label}: ${this.objectLabel(orig)}` });
    this.afterGroupEdit(before, [res.id]);
  }

  /** the instance `i` gets its own copy of what it shows now (the link is dropped), as one undo step */
  makeUniqueAt(i: number): void {
    const before = this.params;
    const next = makeUnique(before, i);
    if (!next) return;
    this.ctx.store.update((p) => { p.params = next; }, { label: `Make unique: ${this.objectLabel(i)}` });
    this.afterGroupEdit(before, [i]);
  }

  /** selects the original of instance `i` */
  selectOriginal(i: number): void {
    const o = originalOf(this.params, i);
    if (o === null) return;
    if (o >= 0) { const gid = this.parts[o]?.group; if (gid !== undefined && this.collapsed.delete(gid)) this.rebuild(); }
    this.anchor = o;
    this.pick(o);
    this.rows[this.rowIdx(o)]?.el.scrollIntoView({ block: 'nearest' });
  }

  // ------------------------------------------------------------------------------------------------ groups

  /** the selected parts become a new group (Ctrl+G) */
  groupSelected(): void {
    const ids = partsOf(this.sel);
    const why = groupBlocker(this.params, ids);
    const res = why ? null : groupParts(this.params, ids);
    if (!res) { toast(why || 'Could not group.', 'info'); return; }
    const before = this.params;
    this.ctx.store.update((p) => { p.params = res.params; }, { label: countLabel('Group', ids.length) });
    this.collapsed.delete(res.groupId);
    this.afterGroupEdit(before, [groupSel(groupIndexById(this.params, res.groupId))]);
  }

  /** the groups an Ungroup on the current selection (group rows and the groups of selected parts) acts on, as ids */
  private groupIdsOfSelection(): string[] {
    const ids = new Set<string>();
    for (const gi of groupsOf(this.sel)) { const g = this.groups[gi]; if (g) ids.add(g.id); }
    for (const i of partsOf(this.sel)) { const g = this.parts[i]?.group; if (g !== undefined) ids.add(g); }
    return [...ids];
  }

  /** Ctrl+Shift+G: dissolve the selected groups (or the groups of the selected parts); members stay where they are */
  ungroupSelected(): void {
    const ids = this.groupIdsOfSelection();
    if (!ids.length) { toast('Select a group, or a part inside one, to ungroup.', 'info'); return; }
    void this.ungroupIds(ids);
  }

  /** Bounds (tight cells of the shape before its own turn) of the members of group `id` that planUngroup needs to carry a rotation; asked of the worker. */
  private async ungroupBounds(p: ShapeParams, id: string): Promise<MemberBounds | undefined> {
    const need = ungroupNeedsBounds(p, id);
    if (!need.length) return undefined;
    const got = new Map<number, Bounds3 | null | undefined>();
    await Promise.all(need.map(async (i) => {
      try {
        const c = parseSculpt((await this.ctx.client.toSculpt({ ...p.parts[i].shape, parts: [] })).sculpt);
        got.set(i, c ? { lo: [c.x0, c.y0, c.z0], hi: [c.x0 + c.sx - 1, c.y0 + c.sy - 1, c.z0 + c.sz - 1] } : undefined);
      } catch (e) { got.set(i, /no blocks/.test((e as Error).message) ? null : undefined); }
    }));
    return (i) => got.get(i);
  }

  /** Ungroups (or, with `bake`, bakes) group `id` of `cur`: the new params, where the parts went (order[new] = old), what was lost, the new indices of the members */
  private async ungroupStep(cur: ShapeParams, id: string, bake: boolean):
    Promise<{ params: ShapeParams; order: number[]; lost: string[]; moved: number[]; merged: boolean } | { error: string } | null> {
    const members = membersOf(cur, id);
    if (bake) {
      const probe = bakeProbe(cur, id);
      if (!probe) return null;
      const { palette, seed } = this.ctx.store.state;
      const grid = await this.ctx.client.grid({ params: probe, palette, seed });
      const res = bakeGroup(cur, id, cellsOfGrid(grid), cellBlocksOfGrid(grid));
      if ('error' in res) return res;
      return { params: res.params, order: res.order, lost: [], moved: res.partIndices, merged: res.blocksMerged };
    }
    const plan = planUngroup(cur, id, await this.ungroupBounds(cur, id));
    if (!plan) return null;
    return { params: plan.params, order: plan.order, lost: plan.lost, moved: plan.order.flatMap((o, j) => (members.includes(o) ? [j] : [])), merged: false };
  }

  /** Runs ungroupStep over `ids` in turn; groups in `bakeIds` are baked. Selection indices follow the parts through every reorder. */
  private async ungroupRun(before: ShapeParams, ids: string[], bakeIds: ReadonlySet<string>):
    Promise<{ params: ShapeParams; sel: number[]; lost: { id: string; name: string; effects: string[] }[]; names: string[]; merged: boolean } | { error: string }> {
    let cur = before;
    let sel: number[] = [];
    const lost: { id: string; name: string; effects: string[] }[] = [];
    const names: string[] = [];
    let merged = false;
    for (const id of ids) {
      const gi = groupIndexById(cur, id);
      const g = cur.groups?.[gi];
      if (!g) continue;
      const name = groupLabel(g, groupIndexById(before, id));
      const step = await this.ungroupStep(cur, id, bakeIds.has(id));
      if (!step) continue;
      if ('error' in step) return { error: `${name}: ${step.error}` };
      names.push(name);
      if (step.lost.length) lost.push({ id, name, effects: step.lost });
      if (step.merged) merged = true;
      sel = [...new Set([...sel.flatMap((o) => { const j = step.order.indexOf(o); return j < 0 ? [] : [j]; }), ...step.moved])];
      cur = step.params;
    }
    return { params: cur, sel, lost, names, merged };
  }

  /** Asks what to do with the effects ungrouping cannot move onto the parts: bake the look into one sculpt, or drop them. Null = cancelled. */
  private askLost(items: { name: string; effects: string[] }[]): Promise<'bake' | 'discard' | null> {
    return new Promise((resolve) => {
      let done = false;
      let pop: Popover | null = null;
      const finish = (v: 'bake' | 'discard' | null): void => { if (done) return; done = true; resolve(v); pop?.close(); };
      const btn = (label: string, title: string, v: 'bake' | 'discard' | null, cls = 'btn'): HTMLButtonElement =>
        h('button', { class: cls, type: 'button', title, onClick: () => finish(v) }, label);
      const body = h('div', { class: 'col', style: { padding: '10px', gap: '8px' } },
        h('div', null, 'Ungrouping cannot keep everything. These effects cannot move onto the parts:'),
        h('ul', { style: { margin: '0', paddingLeft: '18px' } },
          ...items.map((it) => h('li', null, `${it.name}: ${it.effects.map((e) => LOST_EFFECT_LABEL[e] ?? e).join(', ')}`))),
        h('div', { class: 'row gap' },
          btn('Bake appearance', 'Keep how it looks: the group becomes one sculpt part (a free-edit block shape; its parts are merged)', 'bake', 'btn primary'),
          btn('Discard effects', 'Dissolve the group into its parts; the effects above are dropped and the build changes', 'discard'),
          btn('Cancel', 'Leave the group as it is', null)));
      pop = popover(this.el, body, { width: 340, onClose: () => finish(null) });
    });
  }

  private async ungroupIds(ids: string[]): Promise<void> {
    const before = this.params;
    const snap = JSON.stringify(before);
    const stale = (): boolean => JSON.stringify(this.params) !== snap;
    try {
      let res = await this.ungroupRun(before, ids, new Set());
      if ('error' in res) { toast(res.error, 'error', 4000); return; }
      let mode: 'bake' | 'discard' | null = null;
      if (res.lost.length) {
        mode = await this.askLost(res.lost);
        if (!mode) return;
        if (mode === 'bake') {
          res = await this.ungroupRun(before, ids, new Set(res.lost.map((l) => l.id)));
          if ('error' in res) { toast(`${res.error} Use Discard effects, or cancel.`, 'error', 5000); return; }
        }
      }
      if (stale()) { toast('The build changed while ungrouping. Ungroup again.', 'info'); return; }
      if (res.params === before) return;
      const { params: next, names } = res;
      const who = names.length === 1 ? names[0] : `${names.length} groups`;
      const lostText = res.lost.map((l) => `${l.name} (${l.effects.join(', ')})`).join('; ');
      const label = `Ungroup ${who}${mode === 'bake' ? ' (baked appearance)' : mode === 'discard' ? ` (dropped ${[...new Set(res.lost.flatMap((l) => l.effects))].join(', ')})` : ''}`;
      this.ctx.store.update((p) => { p.params = next; }, { label });
      if (mode === 'discard') toast(`Ungrouped: dropped ${lostText}. Undo brings it back.`, 'info', 4200);
      else if (mode === 'bake') toast(res.merged ? 'Baked into a sculpt. The parts had different blocks, so it uses the palette. Undo brings the group back.' : 'Baked into a sculpt. Undo brings the group back.', 'info', 3600);
      this.afterGroupEdit(before, [...res.sel].sort((x, y) => x - y));
    } catch (e) { toast(`Could not ungroup: ${(e as Error).message}`, 'error', 4000); }
  }

  /** deletes group `gi` with its member parts */
  deleteGroupAt(gi: number): void {
    const g = this.groups[gi];
    if (!g) return;
    const before = this.params;
    const n = membersOf(before, g.id).length;
    this.ctx.store.update((p) => { p.params = deleteGroup(p.params, g.id); }, { label: `Delete group ${groupLabel(g, gi)}${n ? ` and ${n} ${n === 1 ? 'part' : 'parts'}` : ''}` });
    this.afterGroupEdit(before, [MAIN_SEL]);
  }

  /** copies group `gi` with its members next to it */
  duplicateGroupAt(gi: number): void {
    const g = this.groups[gi];
    if (!g) return;
    const before = this.params;
    const res = duplicateGroup(before, g.id);
    if (!res) { toast(duplicateBlocker(before, g.id) || 'Could not duplicate the group.', 'info', 4000); return; }
    this.ctx.store.update((p) => { p.params = res.params; }, { label: `Duplicate group ${groupLabel(g, gi)}` });
    this.afterGroupEdit(before, [groupSel(groupIndexById(this.params, res.groupId))]);
  }

  /** the parts join group `groupId`, keeping their place in the build */
  joinGroup(ids: number[], groupId: string): void {
    const before = this.params;
    const g = before.groups?.find((q) => q.id === groupId);
    if (g?.instanceOf !== undefined) { toast('An instance group takes its parts from its original: add the parts there.', 'info'); return; }
    const next = moveToGroup(before, ids, groupId);
    if (!g || next === before) return;
    this.ctx.store.update((p) => { p.params = next; }, { label: `${countLabel('Move', ids.length)} into ${groupLabel(g, groupIndexById(before, groupId))}` });
    this.collapsed.delete(groupId);
    this.afterGroupEdit(before, ids);
  }

  /** the parts leave their groups, keeping their place in the build */
  leaveGroup(ids: number[]): void {
    const before = this.params;
    const next = removeFromGroup(before, ids);
    if (next === before) return;
    this.ctx.store.update((p) => { p.params = next; }, { label: `${countLabel('Remove', ids.length)} from group` });
    this.afterGroupEdit(before, ids);
  }

  /**
   * After an edit that can reorder or drop groups: group selections follow their group by id, the outliner is rebuilt, then
   * `select` (when given) becomes the selection with its last entry as the primary.
   */
  private afterGroupEdit(before: ShapeParams, select?: number[]): void {
    const g0 = before.groups, g1 = this.params.groups;
    this.sel = remapGroupSel(this.sel, g0, g1);
    const one = (v: number, fallback: number): number => (isGroupSel(v) ? (remapGroupSel([v], g0, g1)[0] ?? fallback) : v);
    this.selected = one(this.selected, MAIN_SEL);
    this.shown = one(this.shown, MAIN_SEL);
    this.anchor = one(this.anchor, MAIN_SEL);
    this.rebuild();
    if (select && select.length) this.setSelection(select, select[select.length - 1], true);
    else { this.paint(); this.onSelect?.(this.selected); }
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
    if (notify) { this.onSelect?.(primary); this.onMulti?.(ids.slice()); }
  }

  /** fires after a user selection change with the whole set (after onSelect, which carries only the primary) */
  onMulti: ((ids: number[]) => void) | null = null;

  /** the 3D view changed the selection set: mirror it here without notifying back */
  setMulti(ids: number[]): void {
    if (ids.length === 0) return;
    this.sel = ids.slice();
    this.selected = ids[ids.length - 1];
    if (this.selected !== -1) this.shown = this.selected;
    this.paint();
  }

  /** the 3D gizmo selected an object (a part inside a collapsed group opens the group) */
  setSelected(i: number): void {
    const gid = i >= 0 ? this.parts[i]?.group : undefined;
    if (gid !== undefined && this.collapsed.delete(gid)) this.rebuild();
    this.mark(i);
    this.rows[this.rowIdx(i)]?.el.scrollIntoView({ block: 'nearest' });
  }

  /** list click: plain selects one, Ctrl/Cmd toggles, Shift selects the range from the anchor */
  private rowClick(idx: number, e: { ctrlKey: boolean; metaKey: boolean; shiftKey: boolean }): void {
    if (e.ctrlKey || e.metaKey) {
      const next = toggleSelection(this.sel, idx);
      this.anchor = idx;
      this.setSelection(next, next.includes(idx) ? idx : (next[next.length - 1] ?? -1), true);
    } else if (e.shiftKey) {
      const from = this.anchor === -1 || !this.sel.length ? idx : this.anchor;
      this.setSelection(rangeSelectRows(this.model, from, idx), idx, true);
    } else { this.anchor = idx; this.pick(idx); }
  }

  private focusRow(row: number): void { this.rows[row]?.el.focus(); this.rows[row]?.el.scrollIntoView({ block: 'nearest' }); }

  setCounts(labelCounts: number[]): void { this.counts = labelCounts; this.syncRows(); }

  private signature(model: readonly OutRow[]): string {
    return `${model.map((r) => r.id).join(',')}|${this.parts.map((p) => p.shape.type).join(',')}|${this.groups.map((g) => g.id).join(',')}`;
  }

  sync(): void {
    const { params } = this;
    const n = params.parts.length, ng = (params.groups ?? []).length;
    const bad = (v: number): boolean => v >= n || (isGroupSel(v) && groupIndexOf(v) >= ng);
    if (bad(this.shown)) this.shown = MAIN_SEL;
    if (bad(this.selected)) this.selected = -1;
    this.sel = pruneSelectionG(this.sel, n, ng);
    if (bad(this.anchor)) this.anchor = MAIN_SEL;
    if (this.signature(buildRows(params, this.collapsed)) !== this.sig) this.rebuild();
    this.addBtn.disabled = n >= MAX_PARTS;
    this.syncRows();
    this.paint();
  }

  // ------------------------------------------------------------------------------------------------ outliner

  private rebuild(): void {
    this.layoutRev++;
    this.cancelRename?.();
    this.closeMenuFn?.();
    this.model = buildRows(this.params, this.collapsed);
    this.sig = this.signature(this.model);
    this.outliner.textContent = '';
    this.rows = [];
    for (const r of this.model) {
      const idx = r.id;
      const eye = iconButton('eye', 'Show or hide (H)', () => this.toggleHidden(idx));
      const name = h('span', { class: 'out-name', title: 'Double-click to rename (F2)' });
      const meta = h('span', { class: 'muted out-meta' });
      let lead: HTMLElement;
      let chev: HTMLButtonElement | undefined;
      if (r.kind === 'group') {
        const g = this.groups[r.group!];
        const id = g?.id ?? '';
        // an instance group has no member rows (its parts are copies of the original's): no chevron
        if (g?.instanceOf === undefined) {
          const open = !this.collapsed.has(id);
          chev = iconButton('chevron', open ? 'Collapse group' : 'Expand group', () => this.toggleCollapse(id), `out-chev${open ? '' : ' closed'}`);
          chev.setAttribute('aria-expanded', String(open));
        }
        lead = h('span', { class: 'out-folder' }, icon('folder', 14));
      } else lead = h('span', { class: 'dot', style: { background: hex(defaultLabelColor(r.kind === 'main' ? -1 : r.part!)) } });
      // link mark of instances (title and visibility set in syncRows)
      const link = h('span', { class: 'out-link', hidden: true }, icon('link', 12));
      const el = h('div', {
        class: `out-row${r.kind === 'group' ? ' group' : ''}${r.indent ? ' indent' : ''}`, role: 'option', tabindex: -1, 'aria-selected': 'false',
        'aria-level': r.indent + 1, draggable: r.kind !== 'main' ? 'true' : undefined,
      }, chev, eye, lead, name, link, meta);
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
      this.rows.push({ el, name, meta, eye, chev, link });
      this.outliner.append(el);
    }
    this.syncRows();
    this.paint();
  }

  private toggleCollapse(id: string): void {
    if (this.collapsed.has(id)) this.collapsed.delete(id); else this.collapsed.add(id);
    // a hidden member cannot stay selected: select the group instead
    const gi = groupIndexById(this.params, id);
    if (this.collapsed.has(id)) {
      const inside = (v: number): boolean => v >= 0 && this.parts[v]?.group === id;
      if (this.sel.some(inside) || inside(this.shown)) { this.anchor = groupSel(gi); this.pick(groupSel(gi)); }
    }
    this.rebuild();
  }

  private syncRows(): void {
    const { params } = this;
    if (this.rows.length !== this.model.length) return;
    const issues = instanceIssues(params);
    this.model.forEach((m, k) => {
      const r = this.rows[k];
      // instances carry a link mark naming their original; originals with instances say how many follow them
      const orig = m.kind === 'main' ? null : originalOf(params, m.id);
      const follows = instanceCount(params, m.id);
      r.link.hidden = orig === null && follows === 0;
      r.link.classList.toggle('original', orig === null);
      r.link.title = orig !== null ? `Linked instance of ${this.objectLabel(orig)}` : `${follows} ${follows === 1 ? 'instance follows' : 'instances follow'} this`;
      if (m.kind === 'group') {
        const g = this.groups[m.group!];
        if (!g) return;
        const n = membersOf(params, g.id).length;
        const missing = issues.find((x) => x.group === g.id)?.missing ?? 0;
        r.name.textContent = groupLabel(g, m.group!);
        r.name.title = 'Double-click to rename (F2)';
        r.meta.textContent = `${OP_BADGE[g.operation]}${g.repeat > 1 ? ` ×${g.repeat}` : ''} · ${n} ${n === 1 ? 'part' : 'parts'}${missing ? ` (${missing} missing: part limit)` : ''}`;
        r.el.classList.toggle('is-hidden', !!g.hidden);
        r.eye.classList.toggle('off', !!g.hidden);
        return;
      }
      const s = m.kind === 'main' ? params : params.parts[m.part!]?.shape;
      const part = m.kind === 'main' ? null : params.parts[m.part!];
      if (!s) return;
      const row = m.kind === 'main' ? 0 : m.part! + 1;
      const label = shapeLabel(s.type);
      r.name.textContent = displayName(s.name, row, label);
      r.name.title = s.name ? `${displayName(undefined, row, label)} (double-click to rename)` : 'Double-click to rename (F2)';
      const count = this.counts[row];
      r.meta.textContent = `${part ? `${OPS.find((o) => o.v === part.operation)?.label ?? ''}${part.repeat > 1 ? ` ×${part.repeat}` : ''}` : ''}${count !== undefined ? ` ${count.toLocaleString()}` : ''}`;
      r.el.classList.toggle('is-hidden', !!s.hidden);
      r.eye.classList.toggle('off', !!s.hidden);
    });
  }

  /** selection highlight, aria and the roving tab stop; then the properties and the header count */
  private paint(): void {
    const stop = this.rows[this.rowIdx(this.shown)] ? this.rowIdx(this.shown) : 0;
    this.model.forEach((m, k) => {
      const r = this.rows[k];
      if (!r) return;
      const on = this.sel.includes(m.id);
      r.el.classList.toggle('selected', on);
      r.el.classList.toggle('primary', on && m.id === this.selected);
      r.el.setAttribute('aria-selected', String(on));
      r.el.tabIndex = k === stop ? 0 : -1;
    });
    const n = this.parts.length, ng = this.groups.length;
    this.info.textContent = `Objects · ${n} / ${MAX_PARTS} parts${ng ? ` · ${ng} ${ng === 1 ? 'group' : 'groups'}` : ''}${this.sel.length > 1 ? ` · ${this.sel.length} selected` : ''}`;
    this.groupBtn.disabled = !partsOf(this.sel).length || ng >= MAX_GROUPS;
    this.showProps();
  }

  /** keys on a focused row: arrows move (Shift extends; Left/Right fold a group), Home/End jump, F2 renames, Ctrl+A selects all, the menu key opens the context menu */
  private rowKey(idx: number, e: KeyboardEvent): void {
    if (e.target !== e.currentTarget) return; // typing in the rename box, or a button inside the row
    const last = this.model.length - 1;
    const row = this.rowIdx(idx);
    const go = (to: number): void => {
      e.preventDefault(); e.stopPropagation(); // keep the gizmo from nudging the part
      const r = Math.max(0, Math.min(last, to)), id = this.model[r].id;
      if (e.shiftKey) this.setSelection(rangeSelectRows(this.model, this.anchor === -1 || !this.sel.length ? idx : this.anchor, id), id, true);
      else { this.anchor = id; this.pick(id); }
      this.focusRow(r);
    };
    const g = this.groupOfId(idx);
    if (e.key === 'ArrowDown') go(row + 1);
    else if (e.key === 'ArrowUp') go(row - 1);
    else if (e.key === 'Home') go(0);
    else if (e.key === 'End') go(last);
    else if ((e.key === 'ArrowLeft' || e.key === 'ArrowRight') && g) {
      e.preventDefault(); e.stopPropagation();
      if ((e.key === 'ArrowLeft') !== this.collapsed.has(g.id)) { this.toggleCollapse(g.id); this.focusRow(this.rowIdx(idx)); }
    }
    else if (e.key === 'F2') { e.preventDefault(); this.startRename(idx); }
    else if ((e.key === 'a' || e.key === 'A') && (e.ctrlKey || e.metaKey)) { e.preventDefault(); this.setSelection(this.model.map((m) => m.id), idx, true); }
    else if (e.key === 'ContextMenu' || (e.key === 'F10' && e.shiftKey)) {
      e.preventDefault();
      const r = this.rows[row].el.getBoundingClientRect();
      if (!this.sel.includes(idx)) { this.anchor = idx; this.pick(idx); }
      this.openMenu(idx, r.left + 24, r.bottom - 4);
    } else if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); this.rowClick(idx, e); }
  }

  // ------------------------------------------------------------------------------------------------ rename

  /** replaces the row's name with a text box. Enter commits, Esc cancels, leaving the box commits. Works on the main shape, parts and groups. */
  startRename(id: number): void {
    const row = this.rows[this.rowIdx(id)];
    const shape = this.shapeOf(id);
    const grp = this.groupOfId(id);
    if (!row || (!shape && !grp)) return;
    this.cancelRename?.();
    this.closeMenuFn?.();
    const gi = isGroupSel(id) ? groupIndexOf(id) : -1;
    const gid = grp?.id;
    const initial = (grp ? grp.name : shape?.name) ?? '';
    const placeholder = grp ? `Group ${gi + 1}` : displayName(undefined, id === MAIN_SEL ? 0 : id + 1, shapeLabel(shape!.type));
    const input = h('input', { class: 'input out-rename', type: 'text', maxlength: MAX_NAME, 'aria-label': grp ? 'Group name' : 'Object name', placeholder, value: initial });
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
            const s = gid !== undefined ? p.params.groups?.find((q) => q.id === gid) : id === MAIN_SEL ? p.params : p.params.parts[id]?.shape;
            if (!s) return;
            if (next) s.name = next; else delete s.name;
          }, { label: grp ? 'Rename group' : id === MAIN_SEL ? 'Rename main shape' : 'Rename part' });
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

  // ------------------------------------------------------------------------------------------------ drag to reorder / into groups

  private dragStart(idx: number, e: DragEvent): void {
    if (idx === MAIN_SEL || (idx < 0 && !isGroupSel(idx)) || (e.target as HTMLElement).closest('input')) { e.preventDefault(); return; }
    if (isGroupSel(idx)) {
      const g = this.groupOfId(idx);
      if (!g) { e.preventDefault(); return; }
      this.dragGroup = g.id; this.dragIds = [];
      e.dataTransfer?.setData('text/plain', 'shapewright-reorder');
      if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move';
      this.rows[this.rowIdx(idx)]?.el.classList.add('dragging');
      return;
    }
    if (!this.sel.includes(idx)) { this.anchor = idx; this.pick(idx); }
    this.dragIds = this.sel.length > 1 ? partsOf(this.sel) : [idx];
    e.dataTransfer?.setData('text/plain', 'shapewright-reorder');
    if (e.dataTransfer) e.dataTransfer.effectAllowed = 'move';
    for (const k of this.dragIds) this.rows[this.rowIdx(k)]?.el.classList.add('dragging');
  }

  /**
   * Where a drag over row `idx` lands. Part rows: upper half = before, lower half = after, and the parts take that row's group.
   * Group rows: the top quarter is "before the group" (outside it), the rest drops INTO the group. Main: after it, outside every group.
   */
  private dragOver(idx: number, e: DragEvent): void {
    if (!this.dragIds) return;
    e.preventDefault();
    if (e.dataTransfer) e.dataTransfer.dropEffect = 'move';
    const k = this.rowIdx(idx);
    const m = this.model[k];
    if (!m) return;
    const r = this.rows[k].el.getBoundingClientRect();
    const y = e.clientY - r.top;
    if (this.dragGroup !== null) {
      // a whole group moves as a block: before / after the row's top-level item (an ungrouped part or another group's block)
      if (m.kind === 'main') { this.showDrop(k, 'drop-after', { gap: 0, group: undefined }); return; }
      const after = y >= r.height / 2;
      const gap = groupDropGap(this.params, this.dragGroup, m.kind === 'group' ? { group: this.groups[m.group!]?.id ?? '' } : { part: m.part! }, after);
      if (gap === null) { this.clearDrop(); return; }
      this.showDrop(k, after ? 'drop-after' : 'drop-before', { gap, group: undefined });
      return;
    }
    if (m.kind === 'main') { this.showDrop(k, 'drop-after', { gap: 0, group: undefined }); return; }
    if (m.kind === 'group') {
      const g = this.groups[m.group!];
      const mem = membersOf(this.params, g.id);
      // an instance group takes no parts (its members are copies of the original's): before or after it only
      if (g.instanceOf !== undefined) {
        if (y < r.height / 2) this.showDrop(k, 'drop-before', { gap: mem.length ? mem[0] : this.parts.length, group: undefined });
        else this.showDrop(k, 'drop-after', { gap: mem.length ? mem[mem.length - 1] + 1 : this.parts.length, group: undefined });
        return;
      }
      if (y < r.height * 0.25) this.showDrop(k, 'drop-before', { gap: mem.length ? mem[0] : this.parts.length, group: undefined });
      else this.showDrop(k, 'drop-into', { gap: mem.length ? mem[mem.length - 1] + 1 : this.parts.length, group: g.id });
      return;
    }
    const part = this.parts[m.part!];
    const before = y < r.height / 2;
    this.showDrop(k, before ? 'drop-before' : 'drop-after', { gap: before ? m.part! : m.part! + 1, group: part?.group });
  }

  private showDrop(row: number, cls: 'drop-before' | 'drop-after' | 'drop-into', drop: Drop): void {
    this.clearDrop();
    this.drop = drop;
    this.rows[row]?.el.classList.add(cls);
  }

  private clearDrop(): void {
    for (const r of this.rows) r.el.classList.remove('drop-before', 'drop-after', 'drop-into');
    this.drop = null;
  }

  private endDrag(): void {
    this.clearDrop();
    for (const r of this.rows) r.el.classList.remove('dragging');
    this.dragIds = null;
    this.dragGroup = null;
  }

  private finishDrop(): void {
    const ids = this.dragIds, drop = this.drop, grp = this.dragGroup;
    this.endDrag();
    if (grp !== null) { if (drop) this.moveGroupTo(grp, drop.gap); return; }
    if (ids && drop) this.dropMove(ids, drop.gap, drop.group);
  }

  /** moves parts `ids` to the gap `gap` (0 = first) and into group `group` (undefined = root), as one undo step */
  dropMove(ids: number[], gap: number, group: string | undefined): void {
    const before = this.params;
    const res = dropParts(before, ids, gap, group);
    if (!res) return;
    const joined = ids.some((i) => before.parts[i]?.group !== group);
    const g = group === undefined ? undefined : before.groups?.find((q) => q.id === group);
    const label = !joined ? 'Reorder parts' : g ? `${countLabel('Move', ids.length)} into ${groupLabel(g, groupIndexById(before, g.id))}` : `${countLabel('Move', ids.length)} out of group`;
    this.ctx.store.update((p) => { p.params = res.params; }, { label });
    if (group !== undefined) this.collapsed.delete(group);
    this.afterGroupEdit(before, res.created);
  }

  /** moves the whole block of group `groupId` to the parts[] gap `gap` (0 = first): parts[] order is the op order. One undo step. */
  moveGroupTo(groupId: string, gap: number): void {
    const before = this.params;
    const gi = groupIndexById(before, groupId);
    const res = moveGroupBlock(before, groupId, gap);
    if (!res || gi < 0) return;
    this.ctx.store.update((p) => { p.params = res.params; }, { label: `Move group ${groupLabel(before.groups![gi], gi)}` });
    this.afterGroupEdit(before, [groupSel(groupIndexById(this.params, groupId))]);
  }

  /** moves parts `ids` to the gap `gap` (0 = first) as one undo step; they keep their group when they share one */
  reorder(ids: number[], gap: number): void {
    const groups = new Set(ids.map((i) => this.parts[i]?.group));
    this.dropMove(ids, gap, groups.size === 1 ? [...groups][0] : undefined);
  }

  // ------------------------------------------------------------------------------------------------ context menu

  private openMenu(idx: number, x: number, y: number): void {
    this.closeMenuFn?.();
    const grp = this.groupOfId(idx);
    const shape = this.shapeOf(idx);
    if (!shape && !grp) return;
    const ids = this.targets(idx);
    const multi = ids.length > 1;
    const nParts = ids.filter((k) => k >= 0).length;
    const full = this.parts.length >= MAX_PARTS;
    const hidden = this.hiddenHolder(this.params, idx)?.hidden;
    const items: MenuItem[] = [];
    // linked copies: make one, or (on an instance) jump to its original / cut the link
    const linkItems = (): MenuItem[] => {
      if (multi) return [];
      const out: MenuItem[] = [{ label: 'Duplicate as instance (Alt+D)', run: () => this.instance(idx), disabled: grp ? this.groups.length >= MAX_GROUPS : full }];
      if (isInstance(this.params, idx)) {
        out.push({ label: 'Select original', run: () => this.selectOriginal(idx), disabled: originalOf(this.params, idx) === null });
        out.push({ label: 'Make unique', run: () => this.makeUniqueAt(idx) });
      }
      return out;
    };
    if (grp) {
      const gi = groupIndexOf(idx);
      const dupWhy = duplicateBlocker(this.params, grp.id);
      const dupNeed = duplicateCapacity(this.params, grp.id);
      const dupTitle = dupNeed ? `Adds ${dupNeed.need} ${dupNeed.need === 1 ? 'part' : 'parts'} (${dupNeed.free} free)` : '';
      const dupLabel = dupNeed ? `Duplicate (+${dupNeed.need} ${dupNeed.need === 1 ? 'part' : 'parts'}${dupWhy ? `, ${dupNeed.free} free` : ''})` : 'Duplicate';
      items.push(
        { label: 'Rename', run: () => this.startRename(idx), disabled: multi },
        { label: dupLabel, run: () => this.duplicateGroupAt(gi), disabled: !!dupWhy, title: dupWhy || dupTitle },
        ...linkItems(),
        { label: hidden ? (multi ? 'Show selected' : 'Show') : (multi ? 'Hide selected' : 'Hide'), run: () => this.toggleHidden(idx) },
        { label: 'Ungroup', run: () => void this.ungroupIds([grp.id]) },
        { label: 'Delete group', run: () => this.deleteGroupAt(gi), danger: true },
      );
    } else {
      items.push(
        { label: 'Rename', run: () => this.startRename(idx), disabled: multi },
        { label: multi ? `Duplicate ${nParts} parts` : 'Duplicate', run: () => (idx === MAIN_SEL ? this.duplicateMain() : this.duplicate(idx)), disabled: full || (multi && !nParts) },
        ...linkItems(),
        { label: hidden ? (multi ? 'Show selected' : 'Show') : (multi ? 'Hide selected' : 'Hide'), run: () => this.toggleHidden(idx) },
        { label: multi ? `Convert ${ids.length} to sculpt` : 'Convert to sculpt', run: () => this.convert(idx) },
      );
      if (!multi) {
        if (idx === MAIN_SEL) items.push({ label: 'Swap with first part', run: () => this.swapMain(), disabled: !this.parts.length });
        else items.push({ label: 'Swap with main', run: () => { this.promote(idx, true); } });
      }
      const pids = ids.filter((k) => k >= 0);
      if (pids.length) {
        const inGroup = pids.filter((k) => this.parts[k]?.group !== undefined);
        items.push({ label: pids.length > 1 ? `Group ${pids.length} parts` : 'Group selected', run: () => { if (!this.sel.includes(idx)) this.pick(idx); this.groupSelected(); }, disabled: this.groups.length >= MAX_GROUPS });
        if (inGroup.length) {
          items.push({ label: 'Ungroup', run: () => void this.ungroupIds([...new Set(inGroup.map((k) => this.parts[k].group!))]) });
          items.push({ label: 'Remove from group', run: () => this.leaveGroup(pids) });
        }
        this.groups.forEach((g, gi) => {
          if (g.instanceOf !== undefined || pids.every((k) => this.parts[k]?.group === g.id)) return;
          items.push({ label: `Add to group › ${groupLabel(g, gi)}`, run: () => this.joinGroup(pids, g.id) });
        });
      }
      items.push({ label: multi ? `Delete ${nParts} parts` : 'Delete', run: () => (idx === MAIN_SEL ? this.removeMain() : this.remove(idx)), danger: true, disabled: multi && !nParts });
    }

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
      if (refocus) this.rows[this.rowIdx(idx)]?.el.focus();
    };
    this.menuEl = menu;
    this.closeMenuFn = () => close(false);
  }

  // ------------------------------------------------------------------------------------------------ keyboard + copy and paste

  /** Ctrl+G groups the selected parts, Ctrl+Shift+G ungroups (list or viewport focused) */
  private groupKey(e: KeyboardEvent): void {
    if (!(e.ctrlKey || e.metaKey) || e.altKey || e.defaultPrevented || e.key.toLowerCase() !== 'g') return;
    if (!this.clipScope(e.target)) return;
    e.preventDefault();
    if (e.shiftKey) this.ungroupSelected(); else this.groupSelected();
  }

  /** Ctrl+C with the list or the viewport focused: the selected parts (a selected group brings its members and itself) go to the clipboard (and to a fallback kept in memory) */
  private onCopy(e: ClipboardEvent): void {
    if (!e.clipboardData || e.defaultPrevented || !this.clipScope(document.activeElement) || window.getSelection()?.toString()) return;
    const { parts, groups } = clipboardPayload(this.params, this.sel);
    if (!parts.length) { toast('Select one or more objects to copy.', 'info'); return; }
    e.preventDefault();
    const text = encodeClipboardG(parts, groups);
    this.memClip = text;
    this.pasteRound = 0;
    this.lastPasted = '';
    e.clipboardData.setData('text/plain', text);
    toast(`Copied ${parts.length} ${parts.length === 1 ? 'part' : 'parts'}${groups.length ? ` and ${groups.length} ${groups.length === 1 ? 'group' : 'groups'}` : ''}. Ctrl+V pastes.`, 'ok', 1800);
  }

  /** Ctrl+V: our own text (or an empty / unreadable clipboard with something copied here) pastes parts; anything else is left to the app */
  private onPaste(e: ClipboardEvent): void {
    if (!this.clipScope(e.target)) return;
    const text = e.clipboardData?.getData('text/plain') ?? '';
    const got = decodeClipboardG(text) ?? (text.trim() ? null : decodeClipboardG(this.memClip));
    if (!got) return;
    e.preventDefault();
    this.pasteParts(got.parts, text.startsWith('shapewright-parts:') ? text : (this.memClip ?? ''), got.groups);
  }

  /** the list or the viewport has focus, no text is selected and the panel is on screen */
  private clipScope(target: EventTarget | null): boolean {
    if (!this.el.offsetParent || isTypingTarget(target)) return false;
    const t = target as HTMLElement | null;
    return !t || t === document.body || t.tagName === 'CANVAS' || this.outliner.contains(t);
  }

  /** appends the parts one block off the originals (more each time the same copy is pasted), up to the 16-part limit; `groups` come along under new ids */
  pasteParts(incoming: Part[], source = '', groups: Group[] = []): void {
    const { store } = this.ctx;
    if (!incoming.length) return;
    const partRoom = MAX_PARTS - this.parts.length, groupRoom = MAX_GROUPS - this.groups.length;
    if (incoming.length > partRoom) { toast(`Paste needs ${incoming.length} part slots, ${partRoom} available.`, 'info'); return; }
    if (groups.length > groupRoom) { toast(`Paste needs ${groups.length} group slots, ${groupRoom} available.`, 'info'); return; }
    this.pasteRound = source && source === this.lastPasted ? this.pasteRound + 1 : 0;
    this.lastPasted = source;
    const before = this.params;
    const plan = pastePlan(before, incoming, groups, this.pasteRound + 1);
    store.update((p) => {
      p.params.parts.push(...plan.parts);
      if (plan.groups.length) p.params.groups = [...(p.params.groups ?? []), ...plan.groups];
    }, { label: groups.length ? `Paste ${countLabel('', plan.fit).trim()} and group` : countLabel('Paste', plan.fit) });
    this.afterGroupEdit(before, plan.created);
    toast(`Pasted ${plan.fit} ${plan.fit === 1 ? 'part' : 'parts'}.`, 'ok', 1800);
  }

  // ------------------------------------------------------------------------------------------------ properties

  private showProps(): void {
    const { params } = this;
    const main = this.shown === MAIN_SEL;
    const isGroup = isGroupSel(this.shown);
    this.mainProps.hidden = !main;
    this.partProps.hidden = main || isGroup;
    this.groupProps.hidden = !isGroup;
    const n = params.parts.length;
    const shape = main ? params : isGroup ? undefined : params.parts[this.shown]?.shape;
    const grp = this.groupOfId(this.shown);
    this.propsTitle.textContent = grp ? groupLabel(grp, groupIndexOf(this.shown)) : displayName(shape?.name, main ? 0 : this.shown + 1, shapeLabel(shape?.type ?? ''));
    const multi = this.sel.length > 1 && this.sel.includes(this.shown);
    const nSel = multi ? this.sel.length : 1;
    const nPartSel = multi ? partsOf(this.sel).length : 1;
    this.tools.up.hidden = this.tools.down.hidden = main || isGroup;
    this.tools.swap.hidden = this.tools.convert.hidden = isGroup;
    this.tools.instance.disabled = isGroup ? this.groups.length >= MAX_GROUPS : n >= MAX_PARTS;
    this.tools.convert.disabled = !main && !isGroup && !multi && this.parts[this.shown]?.instanceOf !== undefined;
    this.tools.up.disabled = this.shown <= 0;
    this.tools.down.disabled = this.shown >= n - 1;
    this.tools.swap.disabled = main && n === 0;
    this.tools.swap.title = main ? 'Swap with the first part (it becomes the main shape)' : 'Swap with the main shape';
    this.tools.swap.setAttribute('aria-label', this.tools.swap.title);
    const dupGroupId = isGroup ? this.groupOfId(this.shown)?.id : undefined;
    const dupWhy = dupGroupId ? duplicateBlocker(this.params, dupGroupId) : '';
    const dupNeed = dupGroupId ? duplicateCapacity(this.params, dupGroupId) : null;
    this.tools.copy.title = isGroup ? (dupWhy || `Duplicate the group: adds ${dupNeed?.need ?? 0} ${dupNeed?.need === 1 ? 'part' : 'parts'} (${dupNeed?.free ?? 0} free)`) : multi && !main ? `Duplicate ${nPartSel} selected parts` : 'Duplicate';
    this.tools.convert.title = multi ? `Convert ${nSel} selected objects to sculpts` : 'Convert to sculpt: bake the shape and its modifiers into blocks you can edit face by face';
    this.tools.trash.title = isGroup ? 'Delete the group and its parts' : main ? 'Remove the main shape (the first part takes over)' : multi ? `Remove ${nPartSel} selected parts` : 'Remove part';
    if (main) this.mainMirror.sync(); else if (isGroup) this.groupSync(); else this.partSync();
    if (!main) this.syncAlign();
    this.syncTransform();
    this.onTarget?.();
  }

  private edit(i: number, fn: (p: Part) => void, key: string): void {
    this.ctx.store.update((p) => { const part = p.params.parts[i]; if (part) fn(part); }, { key: `part${i}:${key}` });
  }

  /**
   * The instance banner at the top of the part and group properties: on an instance "Linked to <original>" with Select
   * original and Make unique; on an original with instances how many follow it. Hidden otherwise.
   */
  private linkBanner(): { el: HTMLElement; sync(): void } {
    const text = h('span', { class: 'link-text' });
    const selBtn = h('button', { class: 'btn small', type: 'button', title: 'Select the object this instance follows', onClick: () => this.selectOriginal(this.shown) }, 'Select original');
    const uniqBtn = h('button', { class: 'btn small', type: 'button', title: 'Cut the link: this object keeps what it shows now as its own copy (one undo step)', onClick: () => this.makeUniqueAt(this.shown) }, icon('unlock', 14), 'Make unique');
    const el = h('div', { class: 'link-banner', role: 'note', hidden: true }, icon('link', 14), text, h('div', { class: 'row gap' }, selBtn, uniqBtn));
    return { el, sync: () => {
      const id = this.shown;
      const orig = id === MAIN_SEL ? null : originalOf(this.params, id);
      const follows = instanceCount(this.params, id);
      const linked = id !== MAIN_SEL && isInstance(this.params, id);
      el.hidden = !linked && follows === 0;
      el.classList.toggle('original', !linked);
      text.textContent = linked ? `Linked to ${orig !== null ? this.objectLabel(orig) : 'its original'}` : `${follows} ${follows === 1 ? 'instance follows' : 'instances follow'} this ${isGroupSel(id) ? 'group' : 'part'}`;
      selBtn.hidden = uniqBtn.hidden = !linked;
      selBtn.disabled = orig === null;
    } };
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

    // which group the part belongs to (offsets are then relative to the group)
    const groupSelect = h('select', { class: 'input', 'aria-label': 'Group', title: 'Group this part belongs to. Changing it keeps the part where it is.' }) as HTMLSelectElement;
    let groupSig = '';
    groupSelect.addEventListener('change', () => {
      const ids = this.partTargets(this.shown);
      if (groupSelect.value) this.joinGroup(ids, groupSelect.value); else this.leaveGroup(ids);
    });
    const groupRow = h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Group'), groupSelect);

    const editor = new ShapeEditor({
      get: () => part().shape,
      edit: (fn, key) => ed((p) => fn(p.shape), `shape:${key}`),
    }, ctx, { groupPrefix: 'part:' });

    // a linked instance: the shape, its settings and the block come from the original (hidden here); size (its scale) and
    // turn are its own, so they get controls of their own in place of the shape editor
    const banner = this.linkBanner();
    const sizeSpec = { key: 'size', default: 8, min: 1, max: 256, scales: false, integer: true, step: 1, options: [] as string[] };
    const ownSize = sliderControl({ label: 'Size', spec: sizeSpec, ctx, onInput: (v) => ed((p) => { p.shape.size = clamp(Math.round(v), 1, 256); }, 'shape:size') });
    const rotSpec = specOf('BOX').params.find((q) => q.key === 'rotate_x')!;
    const ownRot = (['rotate_x', 'rotate_y', 'rotate_z'] as const).map((key, a) => ({ key, ctl: sliderControl({ label: `Rotate ${'XYZ'[a]}`, spec: { ...rotSpec, key }, ctx,
      onInput: (v) => ed((p) => { p.shape.values = { ...p.shape.values, [key]: v }; }, `shape:v:${key}`) }) }));
    const ownNote = h('p', { class: 'muted small' });
    const own = h('div', { class: 'instance-own', hidden: true }, ownSize.el, ...ownRot.map((r) => r.ctl.el), ownNote);
    const shapeRow = h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Shape'), typeBtn);
    const blockRow = h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Block'), h('div', { class: 'row gap grow' }, blockBtn, blockClear));

    this.partProps.append(banner.el, op.el,
      this.makeAlign(),
      shapeRow,
      h('div', { class: 'offsets' }, nx.el, ny.el, nz.el, nr.el),
      h('div', { class: 'row gap' }, center),
      this.makeTransform().el,
      mirror.el,
      groupRow,
      blockRow,
      own,
      editor.el);

    this.partSync = () => {
      const p = part();
      if (!p) return;
      banner.sync();
      const linked = p.instanceOf !== undefined;
      shapeRow.hidden = blockRow.hidden = editor.el.hidden = linked;
      own.hidden = !linked;
      if (linked) {
        ownSize.sync(p.shape.size, p.shape.size);
        for (const r of ownRot) r.ctl.sync(p.shape.values[r.key] ?? 0, p.shape.size);
        const o = originalOf(this.params, this.shown);
        ownNote.textContent = `Shape, settings, modifiers and block follow ${o !== null ? this.objectLabel(o) : 'the original'}. Offset, operation, repeat, mirror, size and turn are this instance's own.`;
      }
      mirror.sync();
      op.sync(OPS.findIndex((o) => o.v === p.operation), 0);
      typeBtn.textContent = shapeLabel(p.shape.type);
      for (const n of [nx, ny, nz, nr]) n.sync();
      blockBtn.textContent = '';
      if (p.block) blockBtn.append(blockThumb(p.block, 16), h('span', null, blockTitle(p.block)));
      else blockBtn.append(h('span', { class: 'muted' }, 'Main palette'));
      blockClear.hidden = !p.block;
      // instance groups take no parts: they are not offered here
      const gs = this.groups.map((g, i) => ({ g, i })).filter(({ g }) => g.instanceOf === undefined);
      groupRow.hidden = gs.length === 0;
      const sig = gs.map(({ g, i }) => `${g.id}:${groupLabel(g, i)}`).join('|');
      if (sig !== groupSig) {
        groupSig = sig;
        groupSelect.textContent = '';
        groupSelect.append(h('option', { value: '' }, 'None'), ...gs.map(({ g, i }) => h('option', { value: g.id }, groupLabel(g, i))));
      }
      groupSelect.value = p.group ?? '';
      if (!linked) editor.sync();
    };
  }

  /** frames changed (a build finished): the Align buttons re-check whether the boxes are ready */
  syncAlign(): void { for (const a of this.aligns) a.sync(); }

  /**
   * The Align section: line the shown part or group up with another object (the main shape by default) per axis, from the
   * latest frame's boxes. One click is one undo step. The move is a world delta; it becomes a stored offset change through the
   * main shape's turn (a part inside a group needs nothing extra: its box already includes the group offset and offsets add).
   */
  private makeAlign(): HTMLElement {
    const store = this.ctx.store;
    const select = h('select', { class: 'input', 'aria-label': 'Align target', title: 'The object to line this one up with' }) as HTMLSelectElement;
    let sig = '';
    const targets = () => alignTargets(this.params, this.shown);
    const current = () => { const t = targets(); return t.find((x) => x.key === this.alignKey) ?? t[0]; };
    select.addEventListener('change', () => { this.alignKey = select.value; this.syncAlign(); });
    const status = h('p', { class: 'muted small align-note', hidden: true, role: 'status' });

    const state = () => {
      const src = this.boxSource?.() ?? null;
      const t = current();
      const mb = src ? boxOfId(src.boxes, src.groupBoxes, this.shown) : null;
      const tb = src ? boxOfId(src.boxes, src.groupBoxes, t.id) : null;
      return { t, mb, tb, reason: alignBlockReason(!!src, mb, tb, t.label) };
    };
    const run = (what: { mode: AlignMode; axis: number } | 'all'): void => {
      const { t, mb, tb, reason } = state();
      if (reason || !mb || !tb) { toast(reason ?? 'Nothing to align', 'info'); return; }
      const world = what === 'all' ? alignAll(mb, tb) : [0, 1, 2].map((a) => (a === what.axis ? alignDelta(mb, tb, a, what.mode) : 0));
      const st = worldToStoredDelta(world, mainTurn(this.params));
      if (st.every((v) => v === 0)) { toast('Already aligned', 'info'); return; }
      const label = alignLabel(this.params, this.shown, t.id, what);
      const gid = isGroupSel(this.shown) ? this.groups[groupIndexOf(this.shown)]?.id : undefined;
      const pi = this.shown;
      store.update((p) => {
        const q: { x: number; y: number; z: number } | undefined = gid !== undefined ? p.params.groups?.find((g) => g.id === gid) : p.params.parts[pi];
        if (q) { q.x = clamp(q.x + st[0], -512, 512); q.y = clamp(q.y + st[1], -512, 512); q.z = clamp(q.z + st[2], -512, 512); }
      }, { label });
    };

    const btns: { btn: HTMLButtonElement; mode: AlignMode; axis: number }[] = [];
    const rows = [0, 1, 2].map((axis) => h('div', { class: 'align-row', role: 'group', 'aria-label': `Align ${'XYZ'[axis]}` },
      h('span', { class: 'plabel' }, 'XYZ'[axis]),
      ...ALIGN_MODES.map(({ mode, text }) => {
        const btn = h('button', { class: 'btn small', type: 'button', onClick: () => run({ mode, axis }) }, text);
        btns.push({ btn, mode, axis });
        return btn;
      })));
    const all = h('button', { class: 'btn', type: 'button', onClick: () => run('all') }, icon('target', 14), 'Center all');

    const el = h('div', { class: 'align', role: 'group', 'aria-label': 'Align' },
      h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Align to'), select),
      ...rows, h('div', { class: 'row gap' }, all), status);
    const sync = (): void => {
      const t = targets();
      // same wording as the outliner rows: "Main: Sculpt", "4. Cylinder · Group 2", "Group 2"
      const optionText = (x: { id: number; label: string }): string => {
        const ps = this.params;
        if (x.id === MAIN_SEL) return displayName(ps.name?.trim() || undefined, 0, shapeLabel(ps.type));
        if (isGroupSel(x.id)) return x.label;
        const part = ps.parts[x.id];
        if (!part) return x.label;
        const gi = part.group !== undefined ? (ps.groups ?? []).findIndex((g) => g.id === part.group) : -1;
        const base = displayName(part.shape.name?.trim() || undefined, x.id + 1, shapeLabel(part.shape.type));
        return gi >= 0 ? `${base} · ${groupLabel(ps.groups![gi], gi)}` : base;
      };
      const texts = t.map(optionText);
      const nsig = t.map((x, i) => `${x.key}:${texts[i]}`).join('|');
      if (nsig !== sig) {
        sig = nsig;
        select.textContent = '';
        select.append(...t.map((x, i) => h('option', { value: x.key }, texts[i])));
      }
      const { t: cur, reason } = state();
      select.value = cur.key;
      for (const { btn, mode, axis } of btns) {
        const title = reason ?? alignButtonTitle(mode, axis, cur.label);
        btn.disabled = !!reason;
        btn.title = title;
        btn.setAttribute('aria-label', title);
      }
      all.disabled = !!reason;
      all.title = reason ?? `Center on ${cur.label} on all three axes`;
      all.setAttribute('aria-label', all.title);
      // the brief "waiting for the build" state (every edit triggers one) stays in the button tooltips: showing it in the panel made it jump on every change
      const note = reason && reason !== ALIGN_WAITING ? reason : '';
      if (status.textContent !== note) status.textContent = note;
      status.hidden = !note;
    };
    this.aligns.push({ sync });
    return el;
  }

  /** the controls for the selected group: name, operation, offset, repeat, hidden, mirror and the modifier stack of the whole group */
  private buildGroupProps(): void {
    const { ctx } = this;
    const store = ctx.store;
    const grp = (): Group | undefined => this.groups[groupIndexOf(this.shown)];
    /** edits the shown group (looked up by id at edit time, so a reorder cannot retarget it); `key` coalesces typing into one undo step */
    const gedit = (fn: (g: Group) => void, key: string, what?: string): void => {
      const g0 = grp();
      if (!g0) return;
      const id = g0.id, name = groupLabel(g0, groupIndexOf(this.shown));
      store.update((p) => { const g = p.params.groups?.find((q) => q.id === id); if (g) fn(g); }, { key: `group:${id}:${key}`, label: what ? `${what} ${name}` : undefined });
    };

    const nameIn = h('input', { class: 'input', type: 'text', maxlength: MAX_NAME, 'aria-label': 'Group name', placeholder: 'Group name' });
    nameIn.addEventListener('input', () => gedit((g) => { const v = normalizeShapeName(nameIn.value); if (v) g.name = v; else delete g.name; }, 'name', 'Rename group'));

    const op = segmentedControl({ label: 'Operation', options: OPS.map((o) => o.label), small: true, onPick: (k) => gedit((g) => { g.operation = OPS[k].v; }, 'op', `Set operation of group`) });
    op.el.querySelectorAll('.seg-btn').forEach((b, k) => { (b as HTMLElement).title = `${OPS[k].hint} (the whole group)`; });

    const mkNum = (label: string, field: 'x' | 'y' | 'z' | 'repeat', min: number, max: number): { el: HTMLElement; sync(): void } => {
      const input = h('input', { class: 'input num', type: 'number', min, max, step: 1, 'aria-label': `Group ${label}` });
      input.addEventListener('input', () => {
        if (!Number.isFinite(input.valueAsNumber)) return;
        const v = clamp(Math.round(input.valueAsNumber), min, max);
        gedit((g) => { g[field] = v; }, label, field === 'repeat' ? 'Change repeat of group' : `Move group`);
      });
      const el = h('label', { class: 'field' }, h('span', { class: 'plabel' }, label), input);
      return { el, sync: () => { const g = grp(); if (g && document.activeElement !== input) input.value = String(g[field]); } };
    };
    const nx = mkNum('X', 'x', -512, 512), ny = mkNum('Y', 'y', -512, 512), nz = mkNum('Z', 'z', -512, 512), nr = mkNum('Repeat', 'repeat', 1, 64);
    nx.el.title = ny.el.title = nz.el.title = 'Moves every member of the group together; the members themselves are untouched';
    nr.el.title = 'Copies of the whole group placed around the main shape\'s vertical axis';

    const hiddenBtn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': 'false', title: 'Leave the whole group out of the build' }, icon('eye', 14), 'Hidden');
    hiddenBtn.addEventListener('click', () => gedit((g) => { if (g.hidden) delete g.hidden; else g.hidden = true; }, 'hidden', 'Toggle group'));

    // mirror and modifiers are shaped like ShapeParams fields: edit a scratch object, then write the result back to the group
    const scratch = (g: Group): ShapeParams => ({ mirror: g.mirror, mods: g.mods, size: this.params.size } as unknown as ShapeParams);
    const writeBack = (g: Group, t: ShapeParams): void => {
      if (t.mirror && Object.keys(t.mirror).length) g.mirror = t.mirror; else delete g.mirror;
      if (t.mods?.length) g.mods = t.mods; else delete g.mods;
    };
    const host: EditorHost = {
      get: () => scratch(grp() ?? ({} as Group)),
      edit: (fn, key) => gedit((g) => { const t = scratch(g); fn(t); writeBack(g, t); }, key, key.startsWith('mods') ? 'Edit modifiers of group' : 'Change mirror of group'),
    };
    const mirror = mirrorRow(host.get, host.edit);
    // skipped-modifier notes (same 'Skipped: ...' line as the shape stacks): the group's mods run on its members' union, so the check does too
    const stack = new ModStack(host, ctx, {
      key: (t) => { const q = this.params; return JSON.stringify([grp()?.id, t.mods, q.size, q.values, q.orientation, historySnap(q).parts]); },
      check: () => { const g = grp(); return g ? skippedForGroup(this.params, g.id) : null; },
    });

    // rotation: the same slider as a part's turn (-180..180, step 15); one undo step per drag / typed value
    const rotSpec = specOf('BOX').params.find((q) => q.key === 'rotate_x')!;
    const rotCtl = (field: 'rx' | 'ry' | 'rz', label: string): ParamCtl => sliderControl({ label, spec: { ...rotSpec, key: field }, ctx,
      onInput: (v) => gedit((g) => { if (v) g[field] = v; else delete g[field]; }, `rot:${field}`, 'Rotate group') });
    const rots = { rx: rotCtl('rx', 'Rotate X'), ry: rotCtl('ry', 'Rotate Y'), rz: rotCtl('rz', 'Rotate Z') };
    const rotDet = h('details', { class: 'group', open: true, title: 'Turns the whole group about its pivot (after its mods and mirror, before its offset and repeat)' },
      h('summary', null, icon('chevron', 12), 'Rotation'), h('div', { class: 'group-body' }, rots.rx.el, rots.ry.el, rots.rz.el));

    // pivot: an anchor on the group's grid bounds plus a whole-block offset
    const pivotOf = (g: Group): NonNullable<Group['pivot']> => g.pivot ?? { anchor: 0, x: 0, y: 0, z: 0 };
    const setPivot = (g: Group, fn: (pv: NonNullable<Group['pivot']>) => void): void => {
      const pv = { ...pivotOf(g) }; fn(pv);
      if (pv.anchor === 0 && !pv.x && !pv.y && !pv.z) delete g.pivot; else g.pivot = pv;
    };
    const anchorSel = selectControl({ label: 'Anchor', options: [...PIVOT_ANCHORS], onPick: (i) => gedit((g) => setPivot(g, (pv) => { pv.anchor = clamp(i, 0, 3) as 0 | 1 | 2 | 3; }), 'pivot:anchor', 'Move pivot of group') });
    anchorSel.el.title = "Where the pivot sits on the group's bounding box: its centre, the centre of its base, or its min / max corner";
    const pivNum = (axis: 'x' | 'y' | 'z'): { el: HTMLElement; sync(g: Group): void } => {
      const input = h('input', { class: 'input num', type: 'number', min: -512, max: 512, step: 1, 'aria-label': `Pivot ${axis.toUpperCase()} offset` });
      input.addEventListener('input', () => {
        if (!Number.isFinite(input.valueAsNumber)) return;
        const v = clamp(Math.round(input.valueAsNumber), -512, 512);
        gedit((g) => setPivot(g, (pv) => { pv[axis] = v; }), `pivot:${axis}`, 'Move pivot of group');
      });
      return { el: h('label', { class: 'field' }, h('span', { class: 'plabel' }, axis.toUpperCase()), input), sync: (g) => { if (document.activeElement !== input) input.value = String(pivotOf(g)[axis]); } };
    };
    const pvx = pivNum('x'), pvy = pivNum('y'), pvz = pivNum('z');
    pvx.el.title = pvy.el.title = pvz.el.title = 'Pivot offset from the anchor, in blocks';
    const pivReset = h('button', { class: 'btn', type: 'button', title: 'Pivot back to the centre of the group' }, 'Reset');
    pivReset.addEventListener('click', () => gedit((g) => { delete g.pivot; }, 'pivot:reset', 'Reset pivot of group'));
    const pivDet = h('details', { class: 'group', open: true, title: 'The point the group rotates about' }, h('summary', null, icon('chevron', 12), 'Pivot'),
      h('div', { class: 'group-body' }, anchorSel.el, h('div', { class: 'offsets' }, pvx.el, pvy.el, pvz.el), h('div', { class: 'row gap' }, pivReset)));

    const ungroupBtn = h('button', { class: 'btn', type: 'button', title: 'Dissolve the group: members keep their place, orientation and offset. If the group has modifiers or effects the parts cannot take over, you choose to bake the appearance into a sculpt or discard them (Ctrl+Shift+G)', onClick: () => { const g = grp(); if (g) void this.ungroupIds([g.id]); } }, icon('folder', 14), 'Ungroup');
    const info = h('p', { class: 'muted small' });

    const banner = this.linkBanner();
    this.groupProps.append(banner.el,
      h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Name'), nameIn),
      op.el,
      h('div', { class: 'offsets' }, nx.el, ny.el, nz.el, nr.el),
      h('div', { class: 'row gap' }, hiddenBtn, ungroupBtn),
      this.makeTransform().el,
      this.makeAlign(),
      rotDet, pivDet,
      mirror.el, stack.el, info);

    this.groupSync = () => {
      const g = grp();
      if (!g) return;
      banner.sync();
      // an instance group's members and modifiers come from its original: the stack is hidden (the original edits them)
      const linked = g.instanceOf !== undefined;
      stack.el.hidden = linked;
      if (document.activeElement !== nameIn) nameIn.value = g.name ?? '';
      nameIn.placeholder = `Group ${groupIndexOf(this.shown) + 1}`;
      op.sync(OPS.findIndex((o) => o.v === g.operation), 0);
      for (const n of [nx, ny, nz, nr]) n.sync();
      rots.rx.sync(g.rx ?? 0, this.params.size); rots.ry.sync(g.ry ?? 0, this.params.size); rots.rz.sync(g.rz ?? 0, this.params.size);
      anchorSel.sync(pivotOf(g).anchor, 0);
      pvx.sync(g); pvy.sync(g); pvz.sync(g);
      pivReset.disabled = !g.pivot;
      hiddenBtn.setAttribute('aria-pressed', String(!!g.hidden));
      mirror.sync();
      if (!linked) stack.sync(scratch(g));
      const n = membersOf(this.params, g.id).length;
      if (linked) {
        const o = originalOf(this.params, this.shown);
        info.textContent = `${n} ${n === 1 ? 'part' : 'parts'} and the modifiers follow ${o !== null ? this.objectLabel(o) : 'the original'} (edit them there). Name, operation, offset, repeat, hidden, mirror, rotation, scale and pivot are this instance's own.`;
        return;
      }
      info.textContent = `${n} ${n === 1 ? 'part' : 'parts'} combine with each other first; then the mirror, modifiers, rotation about the pivot, offset and repeat above apply to the result, which joins the build by ${OPS.find((o) => o.v === g.operation)?.label.toLowerCase()}.`;
    };
  }
}

