// ShapeEditor: everything needed to edit one ShapeParams (main shape or a part's shape): size, orientation, hollow,
// per-type extras (formula / text / schematic) and the grouped, auto-generated parameter controls.

import { specOf } from '../gen/params';
import { usesSavedBlocks } from '../gen/savedBlocks';
import { ParseException, parse } from '../gen/expr';
import { ALL as EQ_PRESETS, match as matchPreset, type Preset } from '../gen/equationPresets';
import type { Orientation, ParamSpec, ShapeParams, ShapeSpec } from '../gen/types';
import { ModStack } from './modStack';
import { GROUP_ORDER, groupOf, paramControl, segmentedControl, sliderControl, switchControl, type ParamCtl } from './controls';
import type { Ctx } from './ctx';
import { libraryButton } from './schematicLibrary';
import { paletteFromSchematic } from './schematicPalette';
import { h, humanize, icon, lsGet, lsSet, toast } from './dom';

export interface EditorHost {
  get(): ShapeParams;
  /** mutate the live shape; `key` coalesces consecutive edits into one undo step */
  edit(fn: (s: ShapeParams) => void, key: string): void;
}

/** Name of the accordion for settings only the Shapewright mod uses (the web preview ignores them). */
export const IN_GAME_GROUP = 'In-game only';
export const IN_GAME_NOTE = 'Only used by the Shapewright mod in game';

/** Types with no curved outer surface to fit slabs / stairs onto: flat or fixed block data. */
const NO_SURFACE_FIT = new Set(['TEXT', 'FLOOR', 'SCHEMATIC', 'SCULPT']);

/**
 * Whether an in-game-only row is worth showing for `type`. Surface smoothing (smooth, fit) means nothing on shapes without a curved
 * surface. A row that is switched on (`value` != 0) always shows, so nothing set is ever hidden.
 */
export function inGameRowRelevant(key: string, type: string, value: number): boolean {
  if (value) return true;
  if ((key === 'smooth' || key === 'fit') && NO_SURFACE_FIT.has(type)) return false;
  return true;
}

const ORIENT: { v: Orientation; label: string }[] = [{ v: 'FLAT', label: 'Flat' }, { v: 'UPRIGHT_NS', label: 'Upright N–S' }, { v: 'UPRIGHT_EW', label: 'Upright E–W' }];

function openGroups(): Record<string, boolean> {
  try { return JSON.parse(lsGet('shapewright.groups') ?? '{}') as Record<string, boolean>; } catch { return {}; }
}

export class ShapeEditor {
  readonly el = h('div', { class: 'editor' });
  private builtType = '';
  private size!: ParamCtl;
  private orient!: ParamCtl;
  private hollow!: ReturnType<typeof switchControl>;
  private ctls = new Map<string, ParamCtl>();
  private extra: { sync(s: ShapeParams): void } | null = null;
  private sizeRow!: HTMLElement;
  private stack: ModStack;
  /** the In-game only accordion: its rows by param key, so rows irrelevant to the shape type can hide */
  private inGame: { det: HTMLElement; count: HTMLElement; keys: string[] } | null = null;

  constructor(private host: EditorHost, private ctx: Ctx, private opts: { groupPrefix?: string } = {}) {
    this.stack = new ModStack(host, ctx);
  }

  sync(): void {
    const s = this.host.get();
    if (s.type !== this.builtType) this.build(s.type);
    const spec = specOf(s.type);
    this.size.sync(s.size, s.size);
    const resizable = s.type !== 'SCHEMATIC' && s.type !== 'TEXT' && s.type !== 'SCULPT';
    this.sizeRow.hidden = !resizable;
    this.orient.el.hidden = s.type === 'SCULPT';
    this.orient.sync(ORIENT.findIndex((o) => o.v === s.orientation), s.size);
    this.hollow.el.hidden = !spec.hollowable;
    this.hollow.sync(s.hollow ? 1 : 0, s.size);
    for (const [k, c] of this.ctls) c.sync(s.values[k], s.size);
    this.syncInGame(s);
    this.extra?.sync(s);
    this.stack.sync(s);
  }

  private syncInGame(s: ShapeParams): void {
    const g = this.inGame;
    if (!g) return;
    let shown = 0;
    for (const k of g.keys) {
      const c = this.ctls.get(k);
      if (!c) continue;
      const ok = inGameRowRelevant(k, s.type, s.values[k] ?? 0);
      c.el.hidden = !ok;
      if (ok) shown++;
    }
    g.det.hidden = shown === 0;
    g.count.textContent = String(shown);
  }

  private build(type: string): void {
    this.builtType = type;
    this.ctls.clear();
    this.inGame = null;
    this.el.textContent = '';
    const spec = specOf(type);
    const host = this.host;
    const ctx = this.ctx;

    // size
    const sizeSpec: ParamSpec = { key: 'size', default: Math.max(1, spec.defaultSize), min: 1, max: 256, scales: false, integer: true, step: 1, options: [] };
    const sizeCtl = sliderControl({ label: 'Size', spec: sizeSpec, ctx, onInput: (v) => host.edit((s) => { s.size = v; }, 'size') });
    sizeCtl.el.querySelector('label')!.title = 'Radius / main extent in blocks. Double-click to reset. Shift = fine.';
    this.size = sizeCtl;
    this.sizeRow = sizeCtl.el;

    this.orient = segmentedControl({
      label: 'Orientation', options: ORIENT.map((o) => o.label), small: true,
      onPick: (i) => host.edit((s) => { s.orientation = ORIENT[i].v; }, 'orientation'),
    });
    this.hollow = switchControl({ label: 'Hollow', onToggle: (on) => host.edit((s) => { s.hollow = on; }, 'hollow'), hint: 'Leave only the outer shell' });

    this.el.append(this.extraBlock(type), sizeCtl.el, this.orient.el, this.hollow.el);

    // grouped params
    const byGroup = new Map<string, ParamSpec[]>();
    for (const p of spec.params) {
      const g = groupOf(p.key);
      if (!g) continue;
      (byGroup.get(g) ?? byGroup.set(g, []).get(g)!).push(p);
    }
    const open = openGroups();
    const prefix = this.opts.groupPrefix ?? '';
    for (const g of GROUP_ORDER) {
      const list = byGroup.get(g);
      if (!list?.length) continue;
      const defaultOpen = g === 'Shape'; // every other accordion starts closed (a saved open / closed choice wins)
      const id = prefix + g;
      const body = h('div', { class: 'group-body' });
      for (const p of list) {
        const c = paramControl(p, ctx, (v) => host.edit((s) => { s.values[p.key] = v; }, `v:${p.key}`));
        this.ctls.set(p.key, c);
        body.appendChild(c.el);
      }
      if (g === IN_GAME_GROUP) body.prepend(h('p', { class: 'muted small' }, IN_GAME_NOTE));
      const count = h('span', { class: 'count' }, list.length);
      const det = h('details', { class: 'group', open: open[id] ?? defaultOpen }, h('summary', null, icon('chevron', 12), g, count), body);
      if (g === IN_GAME_GROUP) this.inGame = { det, count, keys: list.map((p) => p.key) };
      det.addEventListener('toggle', () => { const o = openGroups(); o[id] = det.open; lsSet('shapewright.groups', JSON.stringify(o)); });
      this.el.appendChild(det);
    }
    this.el.appendChild(this.stack.el);
  }

  private extraBlock(type: string): HTMLElement {
    this.extra = null;
    if (type === 'EQUATION') { const b = equationBlock(this.host, this.ctx); this.extra = b; return b.el; }
    if (type === 'TEXT') { const b = textBlock(this.host); this.extra = b; return b.el; }
    if (type === 'SCHEMATIC') { const b = schematicBlock(this.host, this.ctx); this.extra = b; return b.el; }
    return h('span', { hidden: true });
  }
}

// ------------------------------------------------------------------------------------------------ equation

const EQ_HELP = 'Variables x, y, z. Constants pi, tau, e. Functions: sin cos tan asin acos atan sinh cosh tanh sqrt cbrt abs exp ln log floor ceil round sign mod min max atan2 pow noise hash. '
  + 'Modes: curve / below / above use a relation in x and y (extruded by Height); surface and solid read z = f(x, y); volume reads a relation in x, y, z (e.g. x^2+y^2+z^2 < 64).';

function equationBlock(host: EditorHost, ctx: Ctx): { el: HTMLElement; sync(s: ShapeParams): void } {
  const errId = `eqerr-${++eqUid}`;
  const ta = h('textarea', { class: 'input mono', rows: 2, spellcheck: 'false', autocomplete: 'off', 'aria-label': 'Formula', 'aria-describedby': errId, placeholder: 'y = 2sin(x)' });
  const err = h('div', { class: 'err', id: errId, role: 'status' });
  const presetSel = h('select', { class: 'input', 'aria-label': 'Equation preset' }, h('option', { value: '' }, 'Presets…'));
  const groups: [string, Preset[]][] = [['2D curves and fills', EQ_PRESETS.filter((p) => p.mode < 3)], ['3D surfaces and terrain', EQ_PRESETS.filter((p) => p.mode === 3 || p.mode === 4)], ['3D volumes', EQ_PRESETS.filter((p) => p.mode === 5)]];
  for (const [name, list] of groups) presetSel.appendChild(h('optgroup', { label: name }, list.map((p) => h('option', { value: p.id }, humanize(p.id)))));
  let preset: Preset | null = null;
  let a = 1, b = 1;
  const mkSlider = (which: 'a' | 'b'): { ctl: ParamCtl; wrap: HTMLElement; spec: ParamSpec } => {
    const spec: ParamSpec = { key: `eq_${which}`, default: 1, min: 0, max: 1, scales: false, integer: false, step: 0.1, options: [] };
    const ctl = sliderControl({ label: '', spec, ctx, onInput: (v) => {
      if (!preset) return;
      if (which === 'a') a = v; else b = v;
      const p = preset;
      host.edit((s) => { s.schematic = p.formula(a, b); }, 'eq:ab');
    } });
    return { ctl, wrap: ctl.el, spec };
  };
  const sa = mkSlider('a'), sb = mkSlider('b');
  const retune = (which: 'a' | 'b', sl: ReturnType<typeof mkSlider>, p: Preset | null): void => {
    const def = p ? (which === 'a' ? p.paramA : p.paramB) : null;
    sl.wrap.hidden = !def;
    if (!def) return;
    Object.assign(sl.spec, { min: def.min, max: def.max, step: def.step, default: def.defaultValue });
    sl.wrap.querySelector('label')!.textContent = humanize(def.labelKey.split('.').pop() ?? which);
  };
  const showErr = (s: ShapeParams): void => {
    const surface = Math.round(s.values.eq_mode) >= 3;
    try { parse(s.schematic, surface); err.textContent = ''; ta.classList.remove('invalid'); ta.setAttribute('aria-invalid', 'false'); }
    catch (e) { err.textContent = `Formula error: ${e instanceof ParseException || e instanceof Error ? e.message : 'invalid'}`; ta.classList.add('invalid'); ta.setAttribute('aria-invalid', 'true'); }
  };
  ta.addEventListener('input', () => { const t = ta.value; host.edit((s) => { s.schematic = t; }, 'eq:text'); });
  presetSel.addEventListener('change', () => {
    const p = EQ_PRESETS.find((x) => x.id === presetSel.value) ?? null;
    preset = p;
    if (!p) return;
    a = p.defaultA(); b = p.defaultB();
    host.edit((s) => { Object.assign(s, p.applyTo(s, a, b)); }, 'eq:preset');
  });
  const el = h('div', { class: 'special' },
    h('div', { class: 'prm' }, h('label', { class: 'plabel' }, 'Formula'), ta, err),
    h('div', { class: 'prm row-inline' }, h('span', { class: 'plabel' }, 'Preset'), presetSel),
    sa.wrap, sb.wrap,
    h('details', { class: 'help' }, h('summary', null, 'Reference'), h('p', { class: 'muted' }, EQ_HELP)));
  return {
    el,
    sync(s) {
      if (document.activeElement !== ta && ta.value !== s.schematic) ta.value = s.schematic;
      showErr(s);
      if (!preset || preset.formula(a, b) !== s.schematic.trim()) {
        const m = matchPreset(s);
        preset = m ?? null;
        if (m) { a = m.defaultA(); b = m.defaultB(); }
      }
      presetSel.value = preset?.id ?? '';
      retune('a', sa, preset); retune('b', sb, preset);
      if (preset?.paramA) sa.ctl.sync(a, 0);
      if (preset?.paramB) sb.ctl.sync(b, 0);
    },
  };
}
let eqUid = 0;

// ------------------------------------------------------------------------------------------------ text

function textBlock(host: EditorHost): { el: HTMLElement; sync(s: ShapeParams): void } {
  const input = h('input', { class: 'input', type: 'text', maxlength: 64, 'aria-label': 'Text', placeholder: 'Hello', spellcheck: 'false' });
  input.addEventListener('input', () => { const t = input.value; host.edit((s) => { s.schematic = t; }, 'text'); });
  const el = h('div', { class: 'special' }, h('div', { class: 'prm' }, h('label', { class: 'plabel' }, 'Text'), input),
    h('p', { class: 'muted' }, 'Drawn with a 5×7 pixel font. Letters, digits and basic punctuation.'));
  return { el, sync(s) { if (document.activeElement !== input && input.value !== s.schematic) input.value = s.schematic; } };
}

// ------------------------------------------------------------------------------------------------ schematic

function schematicBlock(host: EditorHost, ctx: Ctx): { el: HTMLElement; sync(s: ShapeParams): void } {
  const sel = h('select', { class: 'input', 'aria-label': 'Schematic source' });
  const info = h('p', { class: 'muted' });
  const picker = h('input', { type: 'file', accept: '.nbt,.litematic,.schem,.schematic', hidden: true, 'aria-hidden': 'true', tabindex: -1 });
  // import from here adds the file to the library and uses it for THIS shape (a part stays a part): the top-bar import replaces the main shape instead
  picker.addEventListener('change', () => {
    const files = Array.from(picker.files ?? []);
    picker.value = '';
    void (async () => {
      for (const f of files) {
        try {
          const info = await ctx.schematics.add(new Uint8Array(await f.arrayBuffer()), f.name);
          host.edit((s) => { s.schematic = info.name; }, 'schem');
          toast(`Imported ${info.name}: ${info.size.join(' × ')}, ${info.blocks.toLocaleString()} blocks`, 'ok');
        } catch (e) { toast(`Could not import ${f.name}: ${(e as Error).message}`, 'error', 6000); }
      }
    })();
  });
  const importBtn = h('button', { class: 'btn', type: 'button', onClick: () => picker.click() }, icon('upload', 14), 'Import file');
  const removeBtn = h('button', { class: 'btn', type: 'button', title: 'Remove this schematic from the library', onClick: () => { if (sel.value) ctx.schematics.remove(sel.value); } }, icon('trash', 14), 'Remove');
  const paletteBtn = h('button', { class: 'btn', type: 'button', title: 'Set the palette from the blocks of this schematic (top 16, weighted by count; stairs, slabs and walls count for their full block). Also saves five theme roles for the Designers and Rooms theme lists.',
    onClick: () => { const n = sel.value; if (!n || paletteBtn.disabled) return; paletteBtn.disabled = true; void paletteFromSchematic(ctx, n).finally(() => { paletteBtn.disabled = !ctx.schematics.get(sel.value); }); } }, icon('layers', 14), 'Palette from schematic');
  sel.addEventListener('change', () => { const v = sel.value; host.edit((s) => { s.schematic = v; }, 'schem'); });
  const fill = (cur: string, saved: boolean): void => {
    const names = ctx.schematics.list().map((i) => i.name);
    const want = ['', ...names];
    if (cur && !names.includes(cur)) want.push(cur);
    const have = Array.from(sel.options).map((o) => o.value);
    if (want.join('\u0000') !== have.join('\u0000')) {
      sel.textContent = '';
      for (const n of want) sel.appendChild(h('option', { value: n }, n === '' ? 'Choose a schematic…' : n));
    }
    sel.value = cur;
    const i = ctx.schematics.get(cur);
    info.textContent = i ? `${i.size[0]} × ${i.size[1]} × ${i.size[2]} blocks, ${i.blocks.toLocaleString()} solid, ${i.distinct} block types. ${saved
      ? 'Saved: builds with its own blocks, turned and mirrored with the shape. Turns that are not quarter turns and modifiers that move blocks (stretch, taper, twist, bend, shear, wave) use the palette; a block override wins.'
      : 'Held: uses its shape only; the palette decides the blocks.'}`
      : names.length ? 'Pick one of your imported schematics.' : 'Import a .nbt, .litematic or .schem file (or drop it anywhere on the page). It becomes a shape you can transform, combine and repaint.';
    removeBtn.disabled = !i;
    paletteBtn.disabled = !i;
  };
  let last = '';
  let lastSaved = true;
  ctx.schematics.onChange(() => fill(last, lastSaved));
  const el = h('div', { class: 'special' }, h('div', { class: 'prm' }, h('label', { class: 'plabel' }, 'Schematic'), sel),
    h('div', { class: 'row gap wrap-row' }, importBtn, libraryButton(ctx, { onUse: (name) => host.edit((s) => { s.schematic = name; }, 'schem') }), paletteBtn, removeBtn, picker), info);
  return { el, sync(s) { last = s.schematic; lastSaved = usesSavedBlocks(s); fill(last, lastSaved); } };
}
