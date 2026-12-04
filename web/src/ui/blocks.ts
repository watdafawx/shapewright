// Block catalog helpers for the UI: atlas thumbnails and the searchable block picker.

import { blocks, getBlock, rgbOf } from '../palette';
import { defaultBlockColor } from '../render/style';
import { clear, h, humanize, icon, popover, type Popover } from './dom';
import { ListboxController } from './listboxNav';

export const ATLAS = { cols: 32, rows: 16, tile: 16 };
/** Texture atlas of the connected game (object URL of its PNG): modded block thumbnails read from it. Set by game.ts. */
export const moddedAtlas = { url: '', w: 0, h: 0 };
/** first catalog tile that belongs to the game's atlas (the bundled atlas has 32 x 16 tiles) */
const MODDED_TILE0 = ATLAS.cols * ATLAS.rows;
export const atlasUrl = (): string => `${import.meta.env.BASE_URL}blocks/atlas.png`;

export function baseId(state: string): string { const i = state.indexOf('['); return i >= 0 ? state.slice(0, i) : state; }

export function blockTitle(id: string): string {
  const b = getBlock(baseId(id));
  if (b) return b.name;
  const s = baseId(id);
  return humanize(s.slice(s.indexOf(':') + 1));
}

/** A square showing the block's side texture from the atlas (CSS background, pixelated), or a flat colour fallback. */
export function blockThumb(id: string, size = 24): HTMLElement {
  const el = h('span', { class: 'bthumb', 'aria-hidden': 'true' });
  el.style.width = el.style.height = `${size}px`;
  paintThumb(el, id, size);
  return el;
}

export function paintThumb(el: HTMLElement, id: string, size = 24): void {
  const b = getBlock(baseId(id));
  if (!b) {
    el.style.backgroundImage = 'none';
    el.style.backgroundColor = `#${defaultBlockColor(id).toString(16).padStart(6, '0')}`;
    return;
  }
  const t = b.tex.side;
  const s = size / ATLAS.tile;
  el.style.backgroundColor = `#${rgbOf(b.color).toString(16).padStart(6, '0')}`;
  if (t < 0 || (b.modded && (t < MODDED_TILE0 || !moddedAtlas.url))) { el.style.backgroundImage = 'none'; return; }
  if (b.modded) {
    const m = t - MODDED_TILE0;
    el.style.backgroundImage = `url(${moddedAtlas.url})`;
    el.style.backgroundSize = `${moddedAtlas.w * s}px ${moddedAtlas.h * s}px`;
    el.style.backgroundPosition = `-${(m % ATLAS.cols) * ATLAS.tile * s}px -${Math.floor(m / ATLAS.cols) * ATLAS.tile * s}px`;
    return;
  }
  el.style.backgroundImage = `url(${atlasUrl()})`;
  el.style.backgroundSize = `${ATLAS.cols * ATLAS.tile * s}px ${ATLAS.rows * ATLAS.tile * s}px`;
  el.style.backgroundPosition = `-${(t % ATLAS.cols) * ATLAS.tile * s}px -${Math.floor(t / ATLAS.cols) * ATLAS.tile * s}px`;
}

// ------------------------------------------------------------------------------------------------ picker

let pickerCategory = 'all';
let pickerShape = 'cube';

/** Searchable block picker popover. `onPick` receives a namespaced block id. */
export function openBlockPicker(anchor: HTMLElement, current: string | null, onPick: (id: string) => void): Popover {
  const cats = ['all', ...Array.from(new Set(blocks.filter((b) => !b.modded).map((b) => b.category))).sort()];
  const nsCounts = new Map<string, number>();
  for (const b of blocks) if (b.modded) { const ns = b.id.slice(0, b.id.indexOf(':')); nsCounts.set(ns, (nsCounts.get(ns) ?? 0) + 1); }
  if (nsCounts.size) { cats.push('modded'); for (const ns of [...nsCounts.keys()].sort()) cats.push(`ns:${ns}`); }
  const catLabel = (c: string): string => c === 'all' ? 'All categories' : c === 'modded' ? `Modded (${[...nsCounts.values()].reduce((a, b) => a + b, 0)})` : c.startsWith('ns:') ? `  ${c.slice(3)} (${nsCounts.get(c.slice(3))})` : humanize(c);
  // combobox pattern: DOM focus stays in the search box, Up / Down / Home / End move the active option (aria-activedescendant), Enter picks it
  const search = h('input', { class: 'input', type: 'search', placeholder: 'Search blocks', 'aria-label': 'Search blocks', spellcheck: 'false', autocomplete: 'off',
    role: 'combobox', 'aria-autocomplete': 'list', 'aria-haspopup': 'listbox', 'aria-expanded': 'true', 'aria-controls': 'block-picker-list' });
  const grid = h('div', { class: 'bgrid', role: 'listbox', id: 'block-picker-list', 'aria-label': 'Blocks' });
  const count = h('span', { class: 'muted' });
  const catSel = h('select', { class: 'input', 'aria-label': 'Category' },
    cats.map((c) => h('option', { value: c }, catLabel(c))));
  const shapeSel = h('select', { class: 'input', 'aria-label': 'Block shape' },
    ['cube', 'all', 'stairs', 'slab', 'wall', 'fence', ...(nsCounts.size ? ['other'] : [])].map((c) => h('option', { value: c }, c === 'cube' ? 'Full blocks' : c === 'all' ? 'All shapes' : humanize(c))));
  if (!cats.includes(pickerCategory)) pickerCategory = 'all';
  catSel.value = pickerCategory;
  shapeSel.value = pickerShape;
  if (shapeSel.value !== pickerShape) { pickerShape = 'cube'; shapeSel.value = 'cube'; }
  const body = h('div', { class: 'picker' },
    h('div', { class: 'picker-head' }, h('div', { class: 'search' }, icon('search', 14), search), h('div', { class: 'row' }, catSel, shapeSel)),
    grid, h('div', { class: 'picker-foot' }, count));
  const pop = popover(anchor, body, { width: 360, className: 'picker-pop' });

  const nav = new ListboxController({
    input: search, list: grid, firstOnEnter: true,
    options: () => Array.from(grid.children) as HTMLElement[],
    onChoose: (el) => { const id = el.dataset.block; if (id) { pop.close(); onPick(id); } },
  });
  const render = (): void => {
    const q = search.value.trim().toLowerCase();
    pickerCategory = catSel.value;
    pickerShape = shapeSel.value;
    clear(grid);
    let n = 0;
    const frag = document.createDocumentFragment();
    for (const b of blocks) {
      if (pickerCategory === 'modded' ? !b.modded : pickerCategory.startsWith('ns:') ? !b.id.startsWith(`${pickerCategory.slice(3)}:`) : pickerCategory !== 'all' && b.category !== pickerCategory) continue;
      if (pickerShape !== 'all' && b.shape !== pickerShape) continue;
      if (q && !b.name.toLowerCase().includes(q) && !b.id.includes(q)) continue;
      n++;
      if (n > 600) continue;
      const btn = h('button', { class: `bcell${b.id === current ? ' sel' : ''}`, type: 'button', role: 'option', title: b.name, 'aria-label': b.name, tabindex: -1,
        'aria-selected': b.id === current ? 'true' : 'false', onClick: () => { pop.close(); onPick(b.id); } }, blockThumb(b.id, 32));
      btn.dataset.block = b.id;
      frag.appendChild(btn);
    }
    grid.appendChild(frag);
    nav.reset(grid.querySelector('.bcell.sel') ? Array.from(grid.children).findIndex((c) => (c as HTMLElement).classList.contains('sel')) : -1);
    count.textContent = n === 0 ? 'No blocks match' : `${n} block${n === 1 ? '' : 's'}${n > 600 ? ' (first 600 shown)' : ''}`;
  };
  search.addEventListener('input', render);
  catSel.addEventListener('change', render);
  shapeSel.addEventListener('change', render);
  render();
  search.focus();
  return pop;
}
