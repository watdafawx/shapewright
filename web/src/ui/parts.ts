// Parts panel: up to 16 extra shapes combined with the main shape by UNITE / SUBTRACT / INTERSECT / EXCLUDE.

import { defaultParams } from '../gen';
import { promoteBlocker, promotePart } from '../gen/promote';
import { toSculpt } from '../gen/sculpt';
import type { Operation, Part, ShapeParams } from '../gen/types';
import { defaultLabelColor } from '../render/mesh';
import { blockThumb, blockTitle, openBlockPicker } from './blocks';
import { bindBlockHover } from './highlight';
import { segmentedControl, shapeLabel, shapePicker } from './controls';
import type { Ctx } from './ctx';
import { ShapeEditor } from './editor';
import { MAIN_SEL } from './partGizmo';
import { clamp, h, icon, iconButton, popover, toast } from './dom';

const MAX_PARTS = 16;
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

export class PartsPanel {
  readonly el = h('div', { class: 'parts' });
  private outliner = h('div', { class: 'outliner', role: 'listbox', 'aria-label': 'Objects' });
  private addBtn = h('button', { class: 'btn primary', type: 'button', onClick: () => this.add() }, icon('plus', 14), 'Add part');
  private info = h('span', { class: 'muted' });
  private rows: { el: HTMLElement; name: HTMLElement; meta: HTMLElement; eye: HTMLButtonElement }[] = [];
  private sig = '';
  private counts: number[] = [];
  /** the object the gizmo or the list has selected (-1 none, MAIN_SEL main) */
  private selected = MAIN_SEL;
  /** the object the properties show: the last real selection */
  private shown = MAIN_SEL;
  /** called when an object is picked in the list */
  onSelect: ((index: number) => void) | null = null;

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
      tool('swap', 'down', 'Swap with the first part (it becomes the main shape)', () => this.swapMain()),
      tool('copy', 'copy', 'Duplicate', () => (this.shown === MAIN_SEL ? this.duplicateMain() : this.duplicate(this.shown))),
      tool('convert', 'hammer', 'Convert to sculpt: bake the shape and its modifiers into blocks you can edit face by face', () => this.convert(this.shown)),
      tool('trash', 'trash', 'Remove', () => (this.shown === MAIN_SEL ? this.removeMain() : this.remove(this.shown)), 'danger')));
    this.buildPartProps();
    this.el.append(
      h('div', { class: 'panel-head' }, this.info, this.addBtn),
      this.outliner,
      h('section', { class: 'props', 'aria-label': 'Properties' }, propsHead, this.mainProps, this.partProps));
  }

  /** the main shape's parameter editor lives in the properties when the main shape is shown */
  mountMain(el: HTMLElement): void { this.mainProps.append(this.mainMirror.el, el); }

  // ------------------------------------------------------------------------------------------------ list actions

  /** show or hide an object (MAIN_SEL = the main shape); used by the eye buttons and the H hotkey */
  toggleHidden(i: number): void {
    this.ctx.store.update((p) => {
      const s = i === MAIN_SEL ? p.params : p.params.parts[i]?.shape;
      if (!s) return;
      if (s.hidden) delete s.hidden; else s.hidden = true;
    });
  }

  showAll(): void {
    this.ctx.store.update((p) => { delete p.params.hidden; for (const q of p.params.parts) delete q.shape.hidden; });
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
    });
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
    store.update((p) => { p.params = promotePart(p.params, k, keepOld); });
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

  /** bakes the main shape (MAIN_SEL) or part `i` into a SCULPT in the same place; its turn stays a setting */
  convert(i: number): void {
    const { store } = this.ctx;
    const shape = i === MAIN_SEL ? store.state.params : store.state.params.parts[i]?.shape;
    if (!shape) return;
    if (shape.type === 'SCULPT') { toast('Already a sculpt: select it and press the Sculpt button.', 'info'); return; }
    if (shape.type === 'SCHEMATIC') { toast('Schematics cannot be converted to a sculpt yet.', 'info'); return; }
    let next: ShapeParams;
    try { next = toSculpt(shape); } catch (e) { toast((e as Error).message, 'error'); return; }
    store.update((p) => {
      if (i === MAIN_SEL) p.params = { ...next, parts: p.params.parts };
      else { const part = p.params.parts[i]; if (part) part.shape = { ...next, parts: [] }; }
    });
    this.pick(i);
    toast('Converted to a sculpt. Press Sculpt in the view toolbar to edit faces.', 'ok');
  }

  add(): void {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) return;
    const base = defaultParams('SPHERE');
    store.update((p) => {
      p.params.parts.push({ shape: { ...base, size: Math.max(2, Math.round(p.params.size / 2)) }, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '' });
    });
    this.rebuild();
    this.pick(store.state.params.parts.length - 1);
  }

  private move(i: number, d: -1 | 1): void {
    const j = i + d;
    const { store } = this.ctx;
    if (i < 0 || j < 0 || j >= store.state.params.parts.length) return;
    store.update((p) => { const a = p.params.parts; [a[i], a[j]] = [a[j], a[i]]; });
    this.rebuild();
    this.pick(j);
  }

  remove(i: number): void {
    this.ctx.store.update((p) => { p.params.parts.splice(i, 1); });
    this.rebuild();
    this.pick(this.ctx.store.state.params.parts.length ? Math.min(i, this.ctx.store.state.params.parts.length - 1) : MAIN_SEL);
  }

  duplicate(i: number): void {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) return;
    store.update((p) => { const src = p.params.parts[i]; p.params.parts.splice(i + 1, 0, JSON.parse(JSON.stringify(src)) as Part); });
    this.rebuild();
    this.pick(i + 1);
  }

  // ------------------------------------------------------------------------------------------------ selection

  /** marks an object in the list and shows its properties (-1 clears the highlight but keeps the properties) */
  private mark(i: number): void {
    this.selected = i;
    if (i !== -1) this.shown = i;
    this.rows.forEach((r, k) => r.el.classList.toggle('selected', (k === 0 ? MAIN_SEL : k - 1) === i));
    this.showProps();
  }

  /** the 3D gizmo selected an object */
  setSelected(i: number): void {
    this.mark(i);
    this.rows[i === MAIN_SEL ? 0 : i + 1]?.el.scrollIntoView({ block: 'nearest' });
  }

  setCounts(labelCounts: number[]): void { this.counts = labelCounts; this.syncRows(); }

  private signature(): string { return this.ctx.store.state.params.parts.map((p) => p.shape.type).join(','); }

  sync(): void {
    const parts = this.ctx.store.state.params.parts;
    if (this.shown >= parts.length) this.shown = MAIN_SEL;
    if (this.selected >= parts.length) this.selected = -1;
    if (this.signature() !== this.sig || parts.length + 1 !== this.rows.length) this.rebuild();
    this.info.textContent = `Objects · ${parts.length} / ${MAX_PARTS} parts`;
    this.addBtn.disabled = parts.length >= MAX_PARTS;
    this.syncRows();
    this.showProps();
  }

  // ------------------------------------------------------------------------------------------------ outliner

  private rebuild(): void {
    this.sig = this.signature();
    this.outliner.textContent = '';
    const n = this.ctx.store.state.params.parts.length;
    this.rows = [];
    for (let i = -1; i < n; i++) {
      const idx = i === -1 ? MAIN_SEL : i;
      const eye = iconButton('eye', 'Show or hide (H)', () => this.toggleHidden(idx));
      const name = h('span', { class: 'out-name' });
      const meta = h('span', { class: 'muted out-meta' });
      const el = h('div', { class: 'out-row', role: 'option', tabindex: 0 }, eye, h('span', { class: 'dot', style: { background: hex(defaultLabelColor(i)) } }), name, meta);
      el.addEventListener('click', (e) => { if (!(e.target as HTMLElement).closest('button')) this.pick(idx); });
      el.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); this.pick(idx); } });
      this.rows.push({ el, name, meta, eye });
      this.outliner.append(el);
    }
    this.rows.forEach((r, k) => r.el.classList.toggle('selected', (k === 0 ? MAIN_SEL : k - 1) === this.selected));
  }

  private syncRows(): void {
    const params = this.ctx.store.state.params;
    if (this.rows.length !== params.parts.length + 1) return;
    this.rows.forEach((r, k) => {
      const s = k === 0 ? params : params.parts[k - 1].shape;
      const part = k === 0 ? null : params.parts[k - 1];
      r.name.textContent = k === 0 ? `Main: ${shapeLabel(params.type)}` : `${k}. ${shapeLabel(s.type)}`;
      const count = this.counts[k];
      r.meta.textContent = `${part ? `${OPS.find((o) => o.v === part.operation)?.label ?? ''}${part.repeat > 1 ? ` ×${part.repeat}` : ''}` : ''}${count !== undefined ? ` ${count.toLocaleString()}` : ''}`;
      r.el.classList.toggle('is-hidden', !!s.hidden);
      r.eye.classList.toggle('off', !!s.hidden);
    });
  }

  // ------------------------------------------------------------------------------------------------ properties

  private showProps(): void {
    const params = this.ctx.store.state.params;
    const main = this.shown === MAIN_SEL;
    this.mainProps.hidden = !main;
    this.partProps.hidden = main;
    const n = params.parts.length;
    this.propsTitle.textContent = main ? `Main: ${shapeLabel(params.type)}` : `${this.shown + 1}. ${shapeLabel(params.parts[this.shown]?.shape.type ?? '')}`;
    this.tools.up.hidden = this.tools.down.hidden = main;
    this.tools.up.disabled = this.shown <= 0;
    this.tools.down.disabled = this.shown >= n - 1;
    this.tools.swap.hidden = !main;
    this.tools.swap.disabled = n === 0;
    this.tools.trash.title = main ? 'Remove the main shape (the first part takes over)' : 'Remove part';
    if (main) this.mainMirror.sync(); else this.partSync();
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

    const op = segmentedControl({ label: 'Operation', options: OPS.map((o) => o.label), small: true, onPick: (k) => ed((p) => { p.operation = OPS[k].v; }, 'op') });
    op.el.querySelectorAll('.seg-btn').forEach((b, k) => { (b as HTMLElement).title = OPS[k].hint; });

    const typeBtn = h('button', { class: 'btn wide', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false' });
    typeBtn.addEventListener('click', () => {
      const i = this.shown;
      const sp = shapePicker(ctx, (type) => {
        pop.close();
        store.update((p) => {
          const old = p.params.parts[i].shape;
          p.params.parts[i].shape = { ...defaultParams(type), size: type === 'SCHEMATIC' || type === 'TEXT' ? 1 : old.size };
        });
      }, { compact: true });
      const pop = popover(typeBtn, sp.el, { width: 300, className: 'shape-pop' });
      sp.sync(part().shape.type);
      sp.focusSearch();
    });

    const mkNum = (label: string, get: () => number, set: (p: Part, v: number) => void, min: number, max: number): { el: HTMLElement; sync(): void } => {
      const input = h('input', { class: 'input num', type: 'number', min, max, step: 1, 'aria-label': label });
      input.addEventListener('input', () => { if (Number.isFinite(input.valueAsNumber)) ed((p) => set(p, clamp(Math.round(input.valueAsNumber), min, max)), label); });
      return { el: h('label', { class: 'field' }, h('span', { class: 'plabel' }, label), input), sync: () => { if (document.activeElement !== input) input.value = String(get()); } };
    };
    const nx = mkNum('X', () => part().x, (p, v) => { p.x = v; }, -512, 512);
    const ny = mkNum('Y', () => part().y, (p, v) => { p.y = v; }, -512, 512);
    const nz = mkNum('Z', () => part().z, (p, v) => { p.z = v; }, -512, 512);
    const nr = mkNum('Repeat', () => part().repeat, (p, v) => { p.repeat = v; }, 1, 64);
    nr.el.title = 'Copies placed around the main shape\'s vertical axis';
    const center = h('button', { class: 'btn', type: 'button', title: 'Offset so this part sits in the middle of the main shape', onClick: async () => {
      const i = this.shown;
      try {
        const off = await ctx.client.centerOffset(store.state.params, i);
        if (!off) return;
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
