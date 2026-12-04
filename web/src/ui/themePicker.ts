// Searchable, grouped theme list with a 5-swatch preview, plus "From colour palette..." (maps a colour palette to the five slots).

import { themeGroup, themeTags, THEME_GROUPS, themes, type ThemeDef } from '../designers';
import { blocks, colorPalettes, getBlock, rgbOf, themeFromColors } from '../palette';
import { clear, h, humanize, icon, popover, type Popover } from './dom';
import { colorStrip } from './library';
import { baseId } from './blocks';
import { schematicThemes } from './schematicPalette';

export interface ThemeFieldOptions {
  label: string;
  /** Text of the "no theme" entry, e.g. "Custom" or "Custom blocks". */
  customLabel: string;
  /** Called with a theme id, or '' for the custom entry. */
  onTheme(id: string): void;
  /** Called with five slot blocks made from a colour palette (the theme becomes custom). */
  onColors(slotBlocks: string[], name: string): void;
}

export interface ThemeField {
  el: HTMLElement;
  /** Show the given theme id ('' = custom); `slotBlocks` are the current blocks, used for the swatches of a custom set. */
  set(id: string, slotBlocks?: readonly string[]): void;
  get(): string;
}

const hex = (rgb: number): string => `#${(rgb & 0xffffff).toString(16).padStart(6, '0')}`;
const nameOf = (t: ThemeDef): string => t.displayName ?? humanize(t.id);

/** Five little colour chips for a slot block list. */
export function themeSwatches(slotBlocks: readonly string[]): HTMLElement {
  const sw = h('span', { class: 'theme-sw', 'aria-hidden': 'true' });
  for (const b of slotBlocks.slice(0, 5)) {
    const info = getBlock(baseId(b));
    const i = h('i');
    i.style.background = info ? hex(rgbOf(info.color)) : '#808080';
    i.title = info ? info.name : b;
    sw.append(i);
  }
  return sw;
}

export function themeField(o: ThemeFieldOptions): ThemeField {
  let value = '';
  let shown: readonly string[] = [];
  const name = h('span', { class: 'n' });
  const swHost = h('span', { style: { display: 'inline-flex' } });
  const button = h('button', { class: 'theme-btn', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false', title: 'Choose a theme (mouse wheel steps through them)' }, swHost, name, icon('chevron', 12));
  const el = h('div', { class: 'field' }, h('span', { class: 'plabel' }, o.label), button);

  const paint = (): void => {
    const t = themes.find((x) => x.id === value);
    name.textContent = t ? nameOf(t) : o.customLabel;
    name.classList.toggle('muted', !t);
    clear(swHost);
    const bl = t ? t.blocks : shown;
    if (bl.length) swHost.append(themeSwatches(bl));
  };

  const open = (): void => {
    const search = h('input', { class: 'input', type: 'search', placeholder: 'Search themes', 'aria-label': 'Search themes', spellcheck: 'false', autocomplete: 'off' });
    const list = h('div', { class: 'tp-list', role: 'listbox', 'aria-label': 'Themes' });
    const body = h('div', { class: 'tp' }, h('div', { class: 'search' }, icon('search', 14), search), list);
    const pop: Popover = popover(button, body, { width: 320, className: 'theme-pop' });
    let mode: 'themes' | 'colors' = 'themes';
    let items: HTMLButtonElement[] = [];
    let active = -1;

    const setActive = (i: number): void => {
      items[active]?.classList.remove('active');
      active = items.length ? (i + items.length) % items.length : -1;
      const it = items[active];
      if (it) { it.classList.add('active'); it.scrollIntoView({ block: 'nearest' }); }
    };
    const item = (label: string, pre: Element | null, cls: string, pick: () => void, sel = false): HTMLButtonElement => {
      const b = h('button', { class: `tp-item ${cls}${sel ? ' sel' : ''}`, type: 'button', role: 'option', 'aria-selected': String(sel), onClick: pick }, pre, h('span', { class: 'n' }, label));
      items.push(b);
      return b;
    };

    const renderThemes = (): void => {
      const q = search.value.trim().toLowerCase();
      list.textContent = '';
      items = []; active = -1;
      const frag = document.createDocumentFragment();
      if (!q || o.customLabel.toLowerCase().includes(q)) frag.append(item(o.customLabel, null, 'custom', () => { pop.close(); o.onTheme(''); }, value === ''));
      if (!q || 'from colour palette colors colours'.includes(q)) {
        frag.append(item('From colour palette…', icon('layers', 14), 'special', () => { mode = 'colors'; search.value = ''; search.placeholder = 'Search colour palettes'; renderColors(); search.focus(); }));
      }
      const fromSchem = schematicThemes().filter((t) => !q || 'from schematic'.includes(q) || t.name.toLowerCase().includes(q));
      if (fromSchem.length) {
        frag.append(h('div', { class: 'tp-group', role: 'presentation' }, 'From schematics'));
        for (const t of fromSchem) frag.append(item(`From schematic: ${t.name}`, themeSwatches(t.blocks), '', () => { pop.close(); o.onColors([...t.blocks], t.name); }));
      }
      for (const g of THEME_GROUPS) {
        const inGroup = themes.filter((t) => themeGroup(t) === g.label && (!q || q.split(/\s+/).every((w) => nameOf(t).toLowerCase().includes(w) || t.id.includes(w) || themeTags(t).some((x) => x.includes(w)))));
        if (inGroup.length === 0) continue;
        frag.append(h('div', { class: 'tp-group', role: 'presentation' }, g.label));
        for (const t of inGroup) frag.append(item(nameOf(t), themeSwatches(t.blocks), '', () => { pop.close(); o.onTheme(t.id); }, t.id === value));
      }
      if (items.length === 0) frag.append(h('p', { class: 'lib-empty muted' }, 'No themes match.'));
      list.append(frag);
      const selIdx = items.findIndex((b) => b.classList.contains('sel'));
      if (q) setActive(0);
      else if (selIdx >= 0) { items[selIdx].scrollIntoView({ block: 'nearest' }); }
    };

    const renderColors = (): void => {
      const q = search.value.trim().toLowerCase();
      list.textContent = '';
      items = []; active = -1;
      const frag = document.createDocumentFragment();
      const back = h('button', { class: 'btn tp-back', type: 'button', onClick: () => { mode = 'themes'; search.value = ''; search.placeholder = 'Search themes'; renderThemes(); search.focus(); } }, icon('chevron', 12), 'Themes');
      (back.firstChild as SVGElement).style.transform = 'rotate(90deg)';
      frag.append(back);
      let n = 0;
      for (const cp of colorPalettes) {
        if (q && !q.split(/\s+/).every((w) => cp.name.toLowerCase().includes(w) || cp.tags.some((x) => x.includes(w)))) continue;
        n++;
        frag.append(item(cp.name, colorStrip(cp.colors), '', () => {
          if (blocks.length === 0) return;
          pop.close();
          o.onColors(themeFromColors(cp.colors, blocks), cp.name);
        }));
      }
      if (n === 0) frag.append(h('p', { class: 'lib-empty muted' }, 'No colour palettes match.'));
      list.append(frag);
      if (q) setActive(0);
    };

    search.addEventListener('input', () => (mode === 'themes' ? renderThemes() : renderColors()));
    search.addEventListener('keydown', (e) => {
      if (e.key === 'ArrowDown') { e.preventDefault(); setActive(active + 1); }
      else if (e.key === 'ArrowUp') { e.preventDefault(); setActive(active - 1); }
      else if (e.key === 'Enter') { e.preventDefault(); (items[active < 0 ? 0 : active])?.click(); }
    });
    renderThemes();
    search.focus();
  };

  button.addEventListener('click', open);
  // wheel over the closed button steps through the themes, like the dropdown it replaces
  button.addEventListener('wheel', (e) => {
    if (e.ctrlKey || e.deltaY === 0) return;
    e.preventDefault();
    const idx = themes.findIndex((t) => t.id === value);
    const next = e.deltaY > 0 ? (idx < 0 ? 0 : idx + 1) : (idx < 0 ? themes.length - 1 : idx - 1);
    const t = themes[next];
    if (t) o.onTheme(t.id);
  }, { passive: false });

  paint();
  return {
    el, get: () => value,
    set: (id, slotBlocks) => { value = id; shown = slotBlocks ?? []; paint(); },
  };
}
