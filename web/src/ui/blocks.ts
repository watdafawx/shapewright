// Block catalog helpers for the UI: atlas thumbnails and the searchable block picker.

import { blocks, getBlock, rgbOf } from '../palette';
import { defaultBlockColor } from '../render/style';
import { clear, h, humanize, icon, popover, type Popover } from './dom';

export const ATLAS = { cols: 32, rows: 16, tile: 16 };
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
  el.style.backgroundImage = `url(${atlasUrl()})`;
  el.style.backgroundSize = `${ATLAS.cols * ATLAS.tile * s}px ${ATLAS.rows * ATLAS.tile * s}px`;
  el.style.backgroundPosition = `-${(t % ATLAS.cols) * ATLAS.tile * s}px -${Math.floor(t / ATLAS.cols) * ATLAS.tile * s}px`;
}

// ------------------------------------------------------------------------------------------------ picker

let pickerCategory = 'all';
let pickerShape = 'cube';

/** Searchable block picker popover. `onPick` receives a namespaced block id. */
export function openBlockPicker(anchor: HTMLElement, current: string | null, onPick: (id: string) => void): Popover {
  const cats = ['all', ...Array.from(new Set(blocks.map((b) => b.category))).sort()];
  const search = h('input', { class: 'input', type: 'search', placeholder: 'Search blocks', 'aria-label': 'Search blocks', spellcheck: 'false', autocomplete: 'off' });
  const grid = h('div', { class: 'bgrid', role: 'listbox', 'aria-label': 'Blocks' });
  const count = h('span', { class: 'muted' });
  const catSel = h('select', { class: 'input', 'aria-label': 'Category' },
    cats.map((c) => h('option', { value: c }, c === 'all' ? 'All categories' : humanize(c))));
  const shapeSel = h('select', { class: 'input', 'aria-label': 'Block shape' },
    ['cube', 'all', 'stairs', 'slab', 'wall', 'fence'].map((c) => h('option', { value: c }, c === 'cube' ? 'Full blocks' : c === 'all' ? 'All shapes' : humanize(c))));
  catSel.value = pickerCategory;
  shapeSel.value = pickerShape;
  const body = h('div', { class: 'picker' },
    h('div', { class: 'picker-head' }, h('div', { class: 'search' }, icon('search', 14), search), h('div', { class: 'row' }, catSel, shapeSel)),
    grid, h('div', { class: 'picker-foot' }, count));
  const pop = popover(anchor, body, { width: 360, className: 'picker-pop' });

  const render = (): void => {
    const q = search.value.trim().toLowerCase();
    pickerCategory = catSel.value;
    pickerShape = shapeSel.value;
    clear(grid);
    let n = 0;
    const frag = document.createDocumentFragment();
    for (const b of blocks) {
      if (pickerCategory !== 'all' && b.category !== pickerCategory) continue;
      if (pickerShape !== 'all' && b.shape !== pickerShape) continue;
      if (q && !b.name.toLowerCase().includes(q) && !b.id.includes(q)) continue;
      n++;
      if (n > 600) continue;
      const btn = h('button', { class: `bcell${b.id === current ? ' sel' : ''}`, type: 'button', role: 'option', title: b.name, 'aria-label': b.name,
        'aria-selected': b.id === current ? 'true' : 'false', onClick: () => { pop.close(); onPick(b.id); } }, blockThumb(b.id, 32));
      frag.appendChild(btn);
    }
    grid.appendChild(frag);
    count.textContent = n === 0 ? 'No blocks match' : `${n} block${n === 1 ? '' : 's'}${n > 600 ? ' (first 600 shown)' : ''}`;
  };
  search.addEventListener('input', render);
  catSel.addEventListener('change', render);
  shapeSel.addEventListener('change', render);
  render();
  search.focus();
  return pop;
}
