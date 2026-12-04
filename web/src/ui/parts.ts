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

interface Card {
  el: HTMLElement;
  sync(part: Part, count: number | undefined): void;
}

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
  private list = h('div', { class: 'part-list' });
  private addBtn = h('button', { class: 'btn primary', type: 'button', onClick: () => this.add() }, icon('plus', 14), 'Add part');
  private cards: Card[] = [];
  private sig = '';
  private expanded: boolean[] = [];
  private counts: number[] = [];
  private empty = h('div', { class: 'empty' }, h('p', null, 'No extra parts yet.'),
    h('p', { class: 'muted' }, 'Parts are extra shapes combined with the main one: unite a roof onto a tower, subtract a doorway, intersect two shapes.'));
  private info = h('span', { class: 'muted' });
  /** card the gizmo has selected (-1 none) */
  private selected = -1;
  /** called when a card header is clicked */
  onSelect: ((index: number) => void) | null = null;

  private mainTitle = h('span', { class: 'part-title' });
  private mainBody = h('div', { class: 'part-body', id: 'part-body-main', hidden: false });
  private mainToggle = h('button', { class: 'part-toggle open', type: 'button', 'aria-expanded': 'true', 'aria-controls': 'part-body-main' },
    icon('chevron', 12), h('span', { class: 'dot', title: 'Preview colour of the main shape', style: { background: hex(defaultLabelColor(-1)) } }), this.mainTitle, h('span', { class: 'muted part-meta' }, 'Unite'));
  private mainEye = iconButton('eye', 'Show or hide the main shape (H)', () => this.toggleHidden(-2));
  private mainMirror = mirrorRow(() => this.ctx.store.state.params, (fn, key) => this.ctx.store.update((p) => fn(p.params), { key: `main:${key}` }));
  private mainCard = h('section', { class: 'part main', 'aria-label': 'Main shape' },
    h('div', { class: 'part-head' }, this.mainToggle,
      h('div', { class: 'part-actions' },
        this.mainEye,
        iconButton('down', 'Swap with the first part (it becomes the main shape)', () => this.swapMain()),
        iconButton('copy', 'Copy the main shape into a new part', () => this.duplicateMain()),
        iconButton('hammer', 'Convert to sculpt: bake the shape and its modifiers into blocks you can edit face by face', () => this.convert(MAIN_SEL)),
        iconButton('trash', 'Remove the main shape (the first part takes over)', () => this.removeMain(), 'danger'))),
    this.mainBody);

  constructor(private ctx: Ctx) {
    this.mainToggle.addEventListener('click', () => {
      this.mark(MAIN_SEL); this.onSelect?.(MAIN_SEL);
      this.setMainOpen(this.mainBody.hidden);
    });
    this.el.append(h('div', { class: 'panel-head' }, this.info, this.addBtn), this.mainCard, this.empty, this.list);
  }

  private setMainOpen(on: boolean): void {
    this.mainBody.hidden = !on;
    this.mainToggle.setAttribute('aria-expanded', String(on));
    this.mainToggle.classList.toggle('open', on);
  }

  /** the main shape's parameter editor lives in the main card */
  mountMain(el: HTMLElement): void { this.mainBody.prepend(this.mainMirror.el); this.mainBody.append(el); }

  /** show or hide an object (-2 = the main shape); used by the cards and the H hotkey */
  toggleHidden(i: number): void {
    this.ctx.store.update((p) => {
      const s = i === -2 ? p.params : p.params.parts[i]?.shape;
      if (!s) return;
      if (s.hidden) delete s.hidden; else s.hidden = true;
    });
  }

  showAll(): void {
    this.ctx.store.update((p) => { delete p.params.hidden; for (const q of p.params.parts) delete q.shape.hidden; });
  }

  /** copies the main shape (without its parts) into a new Unite part at the origin */
  duplicateMain(): void {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) return;
    store.update((p) => {
      const copy = JSON.parse(JSON.stringify(p.params)) as ShapeParams;
      copy.parts = [];
      p.params.parts.push({ shape: copy, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '' });
    });
    this.expanded[store.state.params.parts.length - 1] = true;
    this.rebuild();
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
    if (!keepOld) this.expanded.splice(k, 1);
    store.update((p) => { p.params = promotePart(p.params, k, keepOld); });
    this.rebuild();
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
    this.mark(i);
    this.onSelect?.(i);
    toast('Converted to a sculpt. Press Sculpt in the view toolbar to edit faces.', 'ok');
  }

  private mark(i: number): void {
    this.selected = i;
    this.mainCard.classList.toggle('selected', i === MAIN_SEL);
    this.cards.forEach((c, k) => c.el.classList.toggle('selected', k === i));
  }

  /** highlight a card and open it (the 3D gizmo selected that part) */
  setSelected(i: number): void {
    this.mark(i);
    if (i === MAIN_SEL) { this.setMainOpen(true); this.mainCard.scrollIntoView({ block: 'nearest' }); return; }
    const card = this.cards[i];
    if (card) {
      const t = card.el.querySelector<HTMLButtonElement>('.part-toggle');
      if (t && t.getAttribute('aria-expanded') !== 'true') t.click();
      card.el.scrollIntoView({ block: 'nearest' });
    }
  }

  setCounts(labelCounts: number[]): void { this.counts = labelCounts; this.syncCounts(); }
  private syncCounts(): void {
    const parts = this.ctx.store.state.params.parts;
    if (this.cards.length !== parts.length) return;
    this.cards.forEach((c, i) => c.sync(parts[i], this.counts[i + 2]));
  }

  private signature(): string { return this.ctx.store.state.params.parts.map((p) => p.shape.type).join(','); }

  sync(): void {
    const parts = this.ctx.store.state.params.parts;
    const sig = this.signature();
    if (sig !== this.sig || parts.length !== this.cards.length) this.rebuild();
    this.info.textContent = `Objects · ${parts.length} / ${MAX_PARTS} parts`;
    const mainParams = this.ctx.store.state.params;
    this.mainTitle.textContent = `Main: ${shapeLabel(mainParams.type)}`;
    this.mainCard.classList.toggle('is-hidden', !!mainParams.hidden);
    this.mainEye.classList.toggle('off', !!mainParams.hidden);
    this.mainMirror.sync();
    this.addBtn.disabled = parts.length >= MAX_PARTS;
    this.empty.hidden = parts.length > 0;
    this.syncCounts();
  }

  private rebuild(): void {
    this.sig = this.signature();
    this.list.textContent = '';
    this.cards = this.ctx.store.state.params.parts.map((_, i) => this.card(i));
    for (const c of this.cards) this.list.appendChild(c.el);
  }

  private edit(i: number, fn: (p: Part) => void, key: string): void {
    this.ctx.store.update((p) => { const part = p.params.parts[i]; if (part) fn(part); }, { key: `part${i}:${key}` });
  }

  add(): void {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) return;
    const base = defaultParams('SPHERE');
    store.update((p) => {
      p.params.parts.push({ shape: { ...base, size: Math.max(2, Math.round(p.params.size / 2)) }, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '' });
    });
    this.expanded[store.state.params.parts.length - 1] = true;
    this.rebuild();
    this.list.lastElementChild?.scrollIntoView({ block: 'nearest' });
  }

  private move(i: number, d: -1 | 1): void {
    const j = i + d;
    const { store } = this.ctx;
    if (j < 0 || j >= store.state.params.parts.length) return;
    store.update((p) => { const a = p.params.parts; [a[i], a[j]] = [a[j], a[i]]; });
    [this.expanded[i], this.expanded[j]] = [this.expanded[j], this.expanded[i]];
    this.rebuild();
  }

  remove(i: number): void {
    this.ctx.store.update((p) => { p.params.parts.splice(i, 1); });
    this.expanded.splice(i, 1);
    this.rebuild();
  }

  duplicate(i: number): void {
    const { store } = this.ctx;
    if (store.state.params.parts.length >= MAX_PARTS) return;
    store.update((p) => { const src = p.params.parts[i]; p.params.parts.splice(i + 1, 0, JSON.parse(JSON.stringify(src)) as Part); });
    this.expanded.splice(i + 1, 0, true);
    this.rebuild();
  }

  private card(i: number): Card {
    const { ctx } = this;
    const store = ctx.store;
    const part = (): Part => store.state.params.parts[i];
    const color = h('span', { class: 'dot', title: 'Preview colour of this part', style: { background: hex(defaultLabelColor(i)) } });
    const title = h('span', { class: 'part-title' });
    const meta = h('span', { class: 'muted part-meta' });
    const toggle = h('button', { class: 'part-toggle', type: 'button', 'aria-expanded': String(!!this.expanded[i]), 'aria-controls': `part-body-${i}` }, icon('chevron', 12), color, title, meta);
    const body = h('div', { class: 'part-body', id: `part-body-${i}`, hidden: !this.expanded[i] });
    const setOpen = (on: boolean): void => { this.expanded[i] = on; body.hidden = !on; toggle.setAttribute('aria-expanded', String(on)); toggle.classList.toggle('open', on); };
    toggle.addEventListener('click', () => { this.mark(i); this.onSelect?.(i); setOpen(body.hidden); if (!body.hidden) editor.sync(); });
    toggle.classList.toggle('open', !!this.expanded[i]);
    const eyeBtn = iconButton('eye', 'Show or hide this part (H)', () => this.toggleHidden(i));
    const actions = h('div', { class: 'part-actions' },
      eyeBtn, iconButton('up', 'Move up', () => this.move(i, -1)), iconButton('down', 'Move down', () => this.move(i, 1)),
      iconButton('copy', 'Duplicate part', () => this.duplicate(i)),
      iconButton('hammer', 'Convert to sculpt: bake the shape and its modifiers into blocks you can edit face by face', () => this.convert(i)),
      iconButton('trash', 'Remove part', () => this.remove(i), 'danger'));
    const head = h('div', { class: 'part-head' }, toggle, actions);
    const mirror = mirrorRow(() => part().shape, (fn, key) => this.edit(i, (p) => fn(p.shape), `shape:${key}`));

    // operation
    const op = segmentedControl({ label: 'Operation', options: OPS.map((o) => o.label), small: true, onPick: (k) => this.edit(i, (p) => { p.operation = OPS[k].v; }, 'op') });
    op.el.querySelectorAll('.seg-btn').forEach((b, k) => { (b as HTMLElement).title = OPS[k].hint; });

    // shape type
    const typeBtn = h('button', { class: 'btn wide', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false' });
    typeBtn.addEventListener('click', () => {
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

    // offsets
    const mkNum = (label: string, get: () => number, set: (p: Part, v: number) => void, min: number, max: number): { el: HTMLElement; sync(): void } => {
      const input = h('input', { class: 'input num', type: 'number', min, max, step: 1, 'aria-label': label });
      input.addEventListener('input', () => { if (Number.isFinite(input.valueAsNumber)) this.edit(i, (p) => set(p, clamp(Math.round(input.valueAsNumber), min, max)), label); });
      return { el: h('label', { class: 'field' }, h('span', { class: 'plabel' }, label), input), sync: () => { if (document.activeElement !== input) input.value = String(get()); } };
    };
    const nx = mkNum('X', () => part().x, (p, v) => { p.x = v; }, -512, 512);
    const ny = mkNum('Y', () => part().y, (p, v) => { p.y = v; }, -512, 512);
    const nz = mkNum('Z', () => part().z, (p, v) => { p.z = v; }, -512, 512);
    const nr = mkNum('Repeat', () => part().repeat, (p, v) => { p.repeat = v; }, 1, 64);
    nr.el.title = 'Copies placed around the main shape\'s vertical axis';
    const center = h('button', { class: 'btn', type: 'button', title: 'Offset so this part sits in the middle of the main shape', onClick: async () => {
      try {
        const off = await ctx.client.centerOffset(store.state.params, i);
        if (!off) return;
        this.edit(i, (p) => { p.x = off[0]; p.y = off[1]; p.z = off[2]; }, 'center');
      } catch (e) { toast(`Could not center: ${(e as Error).message}`, 'error'); }
    } }, icon('target', 14), 'Center in main');

    // block override
    const blockBtn = h('button', { class: 'btn wide', type: 'button', 'aria-haspopup': 'dialog' });
    const blockClear = iconButton('x', 'Use the main palette', () => this.edit(i, (p) => { p.block = ''; }, 'block'));
    bindBlockHover(blockBtn, () => part().block);
    blockBtn.addEventListener('click', () => openBlockPicker(blockBtn, part().block || null, (id) => this.edit(i, (p) => { p.block = id; }, 'block')));

    const editor = new ShapeEditor({
      get: () => part().shape,
      edit: (fn, key) => this.edit(i, (p) => fn(p.shape), `shape:${key}`),
    }, ctx, { groupPrefix: 'part:' });

    body.append(op.el,
      h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Shape'), typeBtn),
      h('div', { class: 'offsets' }, nx.el, ny.el, nz.el, nr.el),
      h('div', { class: 'row gap' }, center),
      mirror.el,
      h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Block'), h('div', { class: 'row gap grow' }, blockBtn, blockClear)),
      editor.el);

    const el = h('section', { class: 'part', 'aria-label': `Part ${i + 1}` }, head, body);
    return {
      el,
      sync: (p, count) => {
        const s: ShapeParams = p.shape;
        title.textContent = `${i + 1}. ${shapeLabel(s.type)}`;
        el.classList.toggle('is-hidden', !!s.hidden);
        eyeBtn.classList.toggle('off', !!s.hidden);
        mirror.sync();
        meta.textContent = `${OPS.find((o) => o.v === p.operation)?.label ?? ''}${p.repeat > 1 ? ` ×${p.repeat}` : ''}${count !== undefined ? ` · ${count.toLocaleString()}` : ''}`;
        op.sync(OPS.findIndex((o) => o.v === p.operation), 0);
        typeBtn.textContent = shapeLabel(s.type);
        for (const n of [nx, ny, nz, nr]) n.sync();
        blockBtn.textContent = '';
        if (p.block) blockBtn.append(blockThumb(p.block, 16), h('span', null, blockTitle(p.block)));
        else blockBtn.append(h('span', { class: 'muted' }, 'Main palette'));
        blockClear.hidden = !p.block;
        if (!body.hidden) editor.sync();
      },
    };
  }
}
