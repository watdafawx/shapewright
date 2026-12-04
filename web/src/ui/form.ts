// Small form widgets shared by the Designers and Tools panels: labelled number / select / checkbox fields and a block field.

import { getBlock } from '../palette';
import { blockThumb, blockTitle, openBlockPicker, paintThumb } from './blocks';
import { clamp, h, icon } from './dom';
import { bindBlockHover } from './highlight';

let uid = 0;
const nextId = (p: string): string => `${p}-${++uid}`;

export interface Field<T> { el: HTMLElement; get(): T; set(v: T): void; input: HTMLElement }

export function numField(label: string, o: { value: number; min?: number; max?: number; step?: number; title?: string; integer?: boolean }): Field<number> {
  const id = nextId('nf');
  const input = h('input', { class: 'input num', type: 'number', id, min: o.min, max: o.max, step: o.step ?? 1, value: String(o.value), title: o.title, inputmode: 'decimal' });
  const el = h('div', { class: 'field' }, h('label', { class: 'plabel', for: id }, label), input);
  const get = (): number => {
    let v = input.valueAsNumber;
    if (!Number.isFinite(v)) v = o.value;
    if (o.integer !== false && Number.isInteger(o.step ?? 1)) v = Math.round(v);
    return clamp(v, o.min ?? -1e9, o.max ?? 1e9);
  };
  return { el, input, get, set: (v) => { input.value = String(v); } };
}

export function selectField<T extends string>(label: string, options: { value: T; label: string }[], value: T): Field<T> & { onChange(fn: (v: T) => void): void; setOptions(options: { value: T; label: string }[], keep?: boolean): void } {
  const id = nextId('sf');
  const sel = h('select', { class: 'input', id });
  const fill = (opts: { value: T; label: string }[]): void => { sel.replaceChildren(...opts.map((o) => h('option', { value: o.value }, o.label))); };
  fill(options);
  sel.value = value;
  const el = h('div', { class: 'field' }, h('label', { class: 'plabel', for: id }, label), sel);
  return {
    el, input: sel, get: () => sel.value as T, set: (v) => { sel.value = v; },
    onChange: (fn) => sel.addEventListener('change', () => fn(sel.value as T)),
    setOptions: (opts, keep = true) => { const cur = sel.value; fill(opts); if (keep && opts.some((o) => o.value === cur)) sel.value = cur; },
  };
}

export function checkField(label: string, checked: boolean, title?: string): Field<boolean> & { onChange(fn: (v: boolean) => void): void } {
  const id = nextId('cf');
  const input = h('input', { type: 'checkbox', id, checked, class: 'chk' });
  const el = h('label', { class: 'check', for: id, title }, input, h('span', null, label));
  return { el, input, get: () => input.checked, set: (v) => { input.checked = v; }, onChange: (fn) => input.addEventListener('change', () => fn(input.checked)) };
}

/** A button that shows a block (thumbnail + name) and opens the block picker. `get()` is '' until something is chosen. */
export function blockField(label: string, initial: string, o: { onChange?: (id: string) => void; empty?: string } = {}): Field<string> & { button: HTMLButtonElement } {
  let value = initial;
  const thumb = h('span', { class: 'bthumb', 'aria-hidden': 'true' });
  const name = h('span', { class: 'n' });
  const button = h('button', { class: 'bfield', type: 'button', title: 'Choose a block' }, thumb, name, icon('chevron', 12));
  const paint = (): void => {
    if (value) { paintThumb(thumb, value, 24); thumb.style.visibility = ''; name.textContent = blockTitle(value); name.classList.remove('muted'); }
    else { thumb.style.visibility = 'hidden'; name.textContent = o.empty ?? 'Choose a block'; name.classList.add('muted'); }
  };
  const set = (id: string): void => { value = id; paint(); };
  button.addEventListener('click', () => openBlockPicker(button, value || null, (id) => { set(id); o.onChange?.(id); }));
  paint();
  const el = h('div', { class: 'field' }, h('span', { class: 'plabel' }, label), button);
  bindBlockHover(el, () => value);
  return { el, input: button, button, get: () => value, set };
}

/** An id the catalog knows, or the id itself with its namespace added. */
export function fullId(id: string): string {
  const t = id.trim();
  if (!t) return '';
  return getBlock(t) || t.includes(':') ? t : `minecraft:${t}`;
}

export function helpLine(text: string): HTMLElement { return h('p', { class: 'help-line muted small' }, icon('info', 12), h('span', null, text)); }

/** A collapsible group of controls for the left panel. */
export function accordion(id: string, title: string, iconName: string, body: HTMLElement, open = false): HTMLDetailsElement {
  const d = h('details', { class: 'group acc', open, dataset: { id } }, h('summary', null, icon('chevron', 12), icon(iconName, 14), title), h('div', { class: 'group-body' }, body));
  return d;
}

export { blockThumb };

/** A small row of mutually exclusive buttons. */
export function segField<T extends string>(label: string, options: { value: T; label: string; title?: string }[], value: T, onChange?: (v: T) => void): Field<T> & { onChange(fn: (v: T) => void): void } {
  let cur = value;
  const listeners: ((v: T) => void)[] = onChange ? [onChange] : [];
  const buttons = options.map((o) => h('button', { class: 'seg-btn', type: 'button', role: 'radio', title: o.title ?? o.label, 'aria-checked': 'false', onClick: () => set(o.value, true) }, o.label));
  const group = h('div', { class: 'seg', role: 'radiogroup', 'aria-label': label }, buttons);
  function set(v: T, fire = false): void {
    cur = v;
    options.forEach((o, i) => { const on = o.value === v; buttons[i].setAttribute('aria-checked', String(on)); buttons[i].classList.toggle('on', on); buttons[i].tabIndex = on ? 0 : -1; });
    if (fire) for (const l of listeners) l(v);
  }
  set(value);
  const el = h('div', { class: 'field' }, h('span', { class: 'plabel' }, label), group);
  return { el, input: group, get: () => cur, set: (v) => set(v), onChange: (fn) => { listeners.push(fn); } };
}

/** A row of fields laid out in equal columns. */
export function fieldRow(...fields: (HTMLElement | Field<unknown>)[]): HTMLElement {
  return h('div', { class: 'frow', style: { gridTemplateColumns: `repeat(${fields.length}, minmax(0, 1fr))` } }, fields.map((f) => ('el' in f ? f.el : f)));
}
