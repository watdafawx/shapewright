// Auto-generated parameter controls: sliders with number boxes, segmented choices, switches, and the shape picker.

import { specs } from '../gen';
import type { ParamSpec, ShapeSpec } from '../gen/types';
import { clamp, fmt, h, humanize, icon } from './dom';
import type { Ctx } from './ctx';

/** What a slider needs from the app: a drag flag (so previews can be cheap). The designers pass a no-op. */
export type DragCtx = Pick<Ctx, 'store'> | { store: { setDragging(on: boolean): void } };

let uid = 0;
const nextId = (p: string): string => `${p}-${++uid}`;

export interface ParamCtl {
  el: HTMLElement;
  /** reflect a new value; `size` is the shape size (for soft slider limits) */
  sync(value: number, size: number): void;
}

const GROUPS: Record<string, string> = {};
for (const k of ['rotate_x', 'rotate_y', 'rotate_z']) GROUPS[k] = 'Rotation';
for (const k of ['deform_axis', 'deform_origin', 'origin_x', 'origin_y', 'origin_z', 'twist', 'taper', 'shear', 'bend_angle', 'wave', 'wave_length', 'grow', 'noise', 'decimate', 'seed']) GROUPS[k] = 'Modifiers';
for (const k of ['anchor', 'anchor_x', 'anchor_y', 'anchor_z']) GROUPS[k] = 'Placement';
for (const k of ['super_glue', 'bearing', 'follow_ground', 'smooth', 'fit']) GROUPS[k] = 'In-game only';
const HIDDEN = new Set(['path_spacing', 'path_align']);
export const GROUP_ORDER = ['Shape', 'Modifiers', 'Rotation', 'Placement', 'In-game only'];

export function groupOf(key: string): string | null {
  if (HIDDEN.has(key)) return null;
  return GROUPS[key] ?? 'Shape';
}

/** Slider range for a param. Lengths that scale with the shape get a window around the current size, not the 256 maximum. */
export function softRange(spec: ParamSpec, size: number, value: number): [number, number] {
  let lo = spec.min, hi = spec.max;
  if (spec.scales && spec.max - spec.min > 48) {
    hi = Math.min(spec.max, Math.max(spec.min + 16, size * 2 + 4));
    if (spec.min < 0) lo = Math.max(spec.min, -hi);
  }
  return [Math.min(lo, value), Math.max(hi, value)];
}

export interface SliderOpts {
  label: string;
  spec: ParamSpec;
  hint?: string;
  onInput: (v: number, commit: boolean) => void;
  ctx: DragCtx;
}

function fineStep(spec: ParamSpec): number { return spec.integer ? 1 : Math.max(0.001, spec.step / 5); }

/** Slider + number box. Shift = fine steps, double-click resets, dragging reports to the store so previews stay cheap. */
export function sliderControl(o: SliderOpts): ParamCtl {
  const { spec } = o;
  const id = nextId('p');
  // the spec object may be edited later (equation presets retune their sliders), so steps are read lazily
  const coarse = (): number => (spec.integer ? Math.max(1, Math.round(spec.step)) : spec.step);
  const fine = (): number => fineStep(spec);
  const range = h('input', { class: 'range', type: 'range', id, min: spec.min, max: spec.max, step: coarse(), 'aria-label': o.label });
  const num = h('input', { class: 'input num', type: 'number', min: spec.min, max: spec.max, step: coarse(), 'aria-label': `${o.label} value`, inputmode: 'decimal' });
  const label = h('label', { for: id, class: 'plabel', title: `Double-click to reset (default ${fmt(spec.default)}). Hold Shift for fine steps.` },
    o.label, spec.scales ? h('span', { class: 'tag', title: 'This length grows with the shape size' }, '∝') : null);
  const el = h('div', { class: 'prm', dataset: { key: spec.key } }, label, num, range);

  const set = (v: number, commit: boolean): void => {
    const val = spec.integer ? Math.round(v) : Math.round(v * 10000) / 10000;
    o.onInput(clamp(val, spec.min, spec.max), commit);
  };
  const stepFor = (e: { shiftKey: boolean }): void => { range.step = String(e.shiftKey ? fine() : coarse()); };
  range.addEventListener('pointerdown', (e) => {
    stepFor(e);
    o.ctx.store.setDragging(true);
    const up = (): void => { window.removeEventListener('pointerup', up); window.removeEventListener('pointercancel', up); o.ctx.store.setDragging(false); };
    window.addEventListener('pointerup', up);
    window.addEventListener('pointercancel', up);
  });
  range.addEventListener('pointermove', stepFor);
  range.addEventListener('keydown', (e) => stepFor(e));
  range.addEventListener('keyup', (e) => stepFor(e));
  range.addEventListener('input', () => set(range.valueAsNumber, false));
  num.addEventListener('input', () => { if (num.value !== '' && Number.isFinite(num.valueAsNumber)) set(num.valueAsNumber, false); });
  num.addEventListener('change', () => { if (num.value === '' || !Number.isFinite(num.valueAsNumber)) return; set(num.valueAsNumber, true); });
  const reset = (): void => set(spec.default, true);
  label.addEventListener('dblclick', reset);
  range.addEventListener('dblclick', reset);

  return {
    el,
    sync(value, size) {
      const [lo, hi] = softRange(spec, size, value);
      if (range.min !== String(lo)) range.min = String(lo);
      if (range.max !== String(hi)) range.max = String(hi);
      num.min = String(spec.min); num.max = String(spec.max);
      if (range.step !== String(coarse()) && range.step !== String(fine())) range.step = String(coarse());
      if (document.activeElement !== num) num.value = fmt(value);
      if (range.valueAsNumber !== value) range.value = String(value);
      el.classList.toggle('dirty', Math.abs(value - spec.default) > 1e-9);
    },
  };
}

export function segmentedControl(o: { label: string; options: string[]; onPick: (i: number) => void; spec?: ParamSpec; small?: boolean }): ParamCtl {
  const id = nextId('seg');
  const buttons = o.options.map((name, i) => h('button', {
    class: 'seg-btn', type: 'button', role: 'radio', 'aria-checked': 'false', title: name,
    onClick: () => o.onPick(i),
  }, name));
  const group = h('div', { class: `seg${o.small ? ' small' : ''}`, role: 'radiogroup', 'aria-labelledby': id }, buttons);
  const label = h('span', { class: 'plabel', id }, o.label);
  const el = h('div', { class: 'prm row-inline', dataset: { key: o.spec?.key ?? '' } }, label, group);
  if (o.spec) label.addEventListener('dblclick', () => o.onPick(o.spec!.default));
  return {
    el,
    sync(value) {
      buttons.forEach((b, i) => {
        const on = i === Math.round(value);
        b.setAttribute('aria-checked', String(on));
        b.classList.toggle('on', on);
        b.tabIndex = on || (Math.round(value) < 0 && i === 0) ? 0 : -1;
      });
      if (o.spec) el.classList.toggle('dirty', Math.round(value) !== o.spec.default);
    },
  };
}

export function selectControl(o: { label: string; options: string[]; onPick: (i: number) => void; spec?: ParamSpec }): ParamCtl {
  const id = nextId('sel');
  const sel = h('select', { class: 'input', id, 'aria-label': o.label }, o.options.map((n, i) => h('option', { value: i }, n)));
  sel.addEventListener('change', () => o.onPick(sel.selectedIndex));
  const label = h('label', { class: 'plabel', for: id }, o.label);
  const el = h('div', { class: 'prm row-inline', dataset: { key: o.spec?.key ?? '' } }, label, sel);
  if (o.spec) label.addEventListener('dblclick', () => o.onPick(o.spec!.default));
  return { el, sync(v) { sel.selectedIndex = clamp(Math.round(v), 0, o.options.length - 1); if (o.spec) el.classList.toggle('dirty', Math.round(v) !== o.spec.default); } };
}

export function switchControl(o: { label: string; onToggle: (on: boolean) => void; spec?: ParamSpec; hint?: string }): ParamCtl & { setDisabled(b: boolean): void } {
  const id = nextId('sw');
  const input = h('input', { type: 'checkbox', role: 'switch', id, class: 'sw-input' });
  const track = h('span', { class: 'sw-track', 'aria-hidden': 'true' });
  const label = h('label', { class: 'plabel', for: id, title: o.hint }, o.label);
  const el = h('div', { class: 'prm row-inline', dataset: { key: o.spec?.key ?? '' } }, label, h('label', { class: 'switch', for: id }, input, track));
  input.addEventListener('change', () => o.onToggle(input.checked));
  return {
    el,
    sync(v) { input.checked = v >= 0.5; if (o.spec) el.classList.toggle('dirty', Math.round(v) !== o.spec.default); },
    setDisabled(b) { input.disabled = b; el.classList.toggle('disabled', b); },
  };
}

/** The right control for one ParamSpec. */
export function paramControl(spec: ParamSpec, ctx: DragCtx, onValue: (v: number, commit: boolean) => void): ParamCtl {
  const label = humanize(spec.key);
  if (spec.options.length > 0) {
    const opts = spec.options.map(humanize);
    if (opts.length === 2 && /^off$/i.test(spec.options[0]) && /^on$/i.test(spec.options[1])) {
      return switchControl({ label, spec, onToggle: (on) => onValue(on ? 1 : 0, true) });
    }
    const total = opts.join('').length;
    if (opts.length <= 4 && total <= 26) return segmentedControl({ label, options: opts, spec, onPick: (i) => onValue(i, true) });
    return selectControl({ label, options: opts, spec, onPick: (i) => onValue(i, true) });
  }
  return sliderControl({ label, spec, ctx, onInput: onValue });
}

// ------------------------------------------------------------------------------------------------ shape picker

export function shapeLabel(name: string): string { return humanize(name); }

export interface ShapePickerApi { el: HTMLElement; sync(current: string): void; focusSearch(): void }

/** Searchable grid of all shapes with generated icons. */
export function shapePicker(ctx: Ctx, onPick: (type: string) => void, opts: { compact?: boolean } = {}): ShapePickerApi {
  const search = h('input', { class: 'input', type: 'search', placeholder: 'Search shapes', 'aria-label': 'Search shapes', autocomplete: 'off', spellcheck: 'false' });
  const grid = h('div', { class: `sgrid${opts.compact ? ' compact' : ''}`, role: 'radiogroup', 'aria-label': 'Shape' });
  const tiles = new Map<string, HTMLButtonElement>();
  let shown = '';
  const icons = new Map<string, HTMLElement>();
  const empty = h('div', { class: 'muted pad', hidden: true }, 'No shape matches');
  const paint = (type: string, url: string): void => {
    const i = icons.get(type);
    if (i) { i.style.backgroundImage = `url(${url})`; i.textContent = ''; }
  };
  for (const s of specs as ShapeSpec[]) {
    const ic = h('span', { class: 'sicon', 'aria-hidden': 'true' }, s.name.slice(0, 2));
    icons.set(s.name, ic);
    const url = ctx.thumbs.get(s.name);
    if (url) paint(s.name, url);
    const b = h('button', { class: 'stile', type: 'button', role: 'radio', 'aria-checked': 'false', title: shapeLabel(s.name), onClick: () => onPick(s.name) },
      ic, h('span', { class: 'sname' }, shapeLabel(s.name)));
    tiles.set(s.name, b);
    grid.appendChild(b);
  }
  ctx.thumbs.onReady(paint);
  grid.appendChild(empty);
  search.addEventListener('input', () => {
    const q = search.value.trim().toLowerCase();
    let any = false;
    for (const [name, b] of tiles) {
      const show = !q || shapeLabel(name).toLowerCase().includes(q) || name.toLowerCase().includes(q);
      b.hidden = !show;
      if (show) any = true;
    }
    empty.hidden = any;
  });
  search.addEventListener('keydown', (e) => {
    if (e.key === 'Enter') { const first = [...tiles.values()].find((b) => !b.hidden); first?.click(); }
  });
  const el = h('div', { class: 'spicker' }, h('div', { class: 'search' }, icon('search', 14), search), grid);
  return {
    el,
    sync(current) {
      for (const [n, b] of tiles) { const on = n === current; b.setAttribute('aria-checked', String(on)); b.classList.toggle('on', on); }
      if (current !== shown) { shown = current; tiles.get(current)?.scrollIntoView({ block: 'nearest' }); }
    },
    focusSearch() { search.focus(); search.select(); },
  };
}
