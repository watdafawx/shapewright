// Private schematic library browser. The files are served read-only by nginx at /schematics/ (never part of the repo or the
// image); /schematics/index.json lists them (scripts/build-schematic-index.mjs). Without that file (public and dev deployments)
// every entry point stays hidden. See web/README.md.

import type { Ctx } from './ctx';
import { paletteFromSchematic } from './schematicPalette';
import { clear, closePopover, h, icon, toast } from './dom';
import {
  creatorCounts, filterItems, firstShown, formatBytes, isRenderedThumb, libFileName, libUrl, nextShown, parseIndex, type LibItem,
} from './schematicLibraryLogic';
import './schematicLibrary.css';

const BASE = `${import.meta.env.BASE_URL ?? '/'}schematics/`;
const INDEX_URL = `${BASE}index.json`;

// ------------------------------------------------------------------------------------------------ availability

let available = false;
let probed = false;
const listeners = new Set<() => void>();
const setAvailable = (v: boolean): void => { if (v === available) return; available = v; for (const l of [...listeners]) l(); };

/** Look once (HEAD, 4 s) for index.json. A dev server answers every path with index.html, so the type must be JSON. */
export function probeLibrary(): void {
  if (probed || typeof fetch === 'undefined') return;
  probed = true;
  const ac = new AbortController();
  const timer = setTimeout(() => ac.abort(), 4000);
  fetch(INDEX_URL, { method: 'HEAD', signal: ac.signal, cache: 'no-cache' })
    .then((r) => setAvailable(r.ok && /json/i.test(r.headers.get('content-type') ?? '')))
    .catch(() => setAvailable(false))
    .finally(() => clearTimeout(timer));
}

/** Show `el` only while the library exists; starts the probe on first use. */
function watch(el: HTMLElement): void {
  probeLibrary();
  el.hidden = !available;
  let wasConnected = false;
  const fn = (): void => {
    if (el.isConnected) wasConnected = true; else if (wasConnected) { listeners.delete(fn); return; } // gone from the page: stop listening
    el.hidden = !available;
  };
  listeners.add(fn);
}

// ------------------------------------------------------------------------------------------------ entry points

/** Set by the Parts panel: adds a SCHEMATIC part for an imported schematic name. */
let partAdder: ((name: string, size: [number, number, number]) => boolean) | null = null;
export function setLibraryPartAdder(fn: (name: string, size: [number, number, number]) => boolean): void { partAdder = fn; }

export interface LibraryButtonOpts {
  /** apply the picked schematic to the current shape; when absent the dialog only offers "Add as new part" */
  onUse?: (name: string) => void;
  /** icon only (narrow headers) */
  compact?: boolean;
}

/** A "Library" button, hidden until the library exists. */
export function libraryButton(ctx: Ctx, opts: LibraryButtonOpts = {}): HTMLButtonElement {
  const label = opts.compact ? 'Add a part from the schematic library' : 'Pick from the schematic library';
  const b = h('button', { class: opts.compact ? 'btn icon' : 'btn', type: 'button', title: label, 'aria-label': label, 'aria-haspopup': 'dialog', hidden: true,
    onClick: () => openSchematicLibrary(ctx, { onUse: opts.onUse }) }, icon('folder', opts.compact ? 16 : 14), opts.compact ? null : 'Library');
  watch(b);
  return b;
}

// ------------------------------------------------------------------------------------------------ index

let indexPromise: Promise<LibItem[]> | null = null;
function loadIndex(): Promise<LibItem[]> {
  indexPromise ??= fetch(INDEX_URL, { cache: 'no-cache' })
    .then((r) => { if (!r.ok) throw new Error(`HTTP ${r.status}`); return r.json(); })
    .then(parseIndex)
    .catch((e) => { indexPromise = null; setAvailable(false); throw e; });
  return indexPromise;
}

/** library file -> name in the SchematicRegistry, so picking the same file twice reuses the import */
const imported = new Map<string, string>();
let tempSeq = 0;

// ------------------------------------------------------------------------------------------------ dialog

let open: HTMLDialogElement | null = null;

export function openSchematicLibrary(ctx: Ctx, opts: { onUse?: (name: string) => void } = {}): void {
  if (open) return;
  closePopover();
  const returnTo = document.activeElement as HTMLElement | null;
  const ac = new AbortController();

  let all: LibItem[] = [];
  let list: LibItem[] = [];
  let shown = 0;
  let selected: LibItem | null = null;
  let busy = false;
  const cards = new Map<string, HTMLButtonElement>();

  const search = h('input', { class: 'input slib-search', type: 'search', placeholder: 'Search name or creator', 'aria-label': 'Search the library', autocomplete: 'off', spellcheck: 'false' });
  const creatorSel = h('select', { class: 'input slib-creator', 'aria-label': 'Creator' });
  const count = h('span', { class: 'muted slib-count', 'aria-live': 'polite' });
  const grid = h('div', { class: 'slib-grid', role: 'list', 'aria-label': 'Schematics' });
  let size = 150;
  try { const v = Number(localStorage.getItem('shapewright.libThumbSize')); if (v >= 90 && v <= 360) size = v; } catch { /* storage blocked */ }
  grid.style.setProperty('--slib-size', `${size}px`);
  const sizeInput = h('input', { type: 'range', min: '90', max: '360', step: '10', value: String(size), 'aria-label': 'Thumbnail size', title: 'Thumbnail size' });
  sizeInput.addEventListener('input', () => {
    size = Number(sizeInput.value);
    grid.style.setProperty('--slib-size', `${size}px`);
    try { localStorage.setItem('shapewright.libThumbSize', String(size)); } catch { /* storage blocked */ }
  });
  const sizeWrap = h('label', { class: 'slib-size' }, icon('image', 14), sizeInput);
  const more = h('button', { class: 'btn slib-more', type: 'button', hidden: true, onClick: () => { shown = nextShown(shown, list.length); renderCards(false); } });
  const scroller = h('div', { class: 'slib-scroll' }, grid, more);
  const detail = h('div', { class: 'slib-detail' });
  const closeBtn = h('button', { class: 'btn icon', type: 'button', title: 'Close', 'aria-label': 'Close', onClick: () => dlg.close() }, icon('x', 16));
  const dlg = h('dialog', { class: 'slib', 'aria-labelledby': 'slib-title' },
    h('div', { class: 'slib-head' }, h('h2', { id: 'slib-title' }, 'Schematic library'), count, closeBtn),
    h('div', { class: 'slib-tools' }, h('span', { class: 'slib-searchwrap' }, icon('search', 14), search), creatorSel, sizeWrap),
    scroller, detail);
  document.body.appendChild(dlg);
  open = dlg;

  const finish = (): void => {
    ac.abort();
    open = null;
    dlg.remove();
    if (returnTo && returnTo.isConnected) returnTo.focus();
  };
  dlg.addEventListener('close', finish);
  dlg.addEventListener('cancel', () => { /* native Esc closes it; the close handler cleans up */ });
  dlg.addEventListener('keydown', (e) => {
    e.stopPropagation(); // global shortcuts (delete, letters, G/R/S) must not fire behind the dialog
    if (e.key === 'Escape') { e.preventDefault(); dlg.close(); }
  });
  // click on the backdrop (the dialog element itself) closes
  dlg.addEventListener('click', (e) => { if (e.target === dlg) dlg.close(); });

  // ------------------------------------------------------------------ cards
  const makeCard = (it: LibItem): HTMLButtonElement => {
    const thumb = h('span', { class: isRenderedThumb(it.preview) ? 'slib-thumb rendered' : 'slib-thumb' });
    if (it.preview) {
      const img = h('img', { alt: '', loading: 'lazy', decoding: 'async', src: libUrl(BASE, it.preview) });
      img.addEventListener('error', () => { img.remove(); thumb.classList.add('empty'); thumb.appendChild(icon('cube', 28)); });
      thumb.appendChild(img);
    } else { thumb.classList.add('empty'); thumb.appendChild(icon('cube', 28)); }
    const b = h('button', { class: 'slib-card', type: 'button', role: 'listitem', 'aria-pressed': 'false', title: `${it.name} - ${it.creator}`,
      onClick: () => select(it) },
      thumb, h('span', { class: 'slib-name' }, it.name), h('span', { class: 'slib-meta' }, `${it.creator}`), h('span', { class: 'slib-meta' }, `${it.ext} · ${formatBytes(it.bytes)}`));
    return b;
  };

  const renderCards = (reset: boolean): void => {
    if (reset) { clear(grid); cards.clear(); scroller.scrollTop = 0; }
    const have = grid.children.length;
    const frag = document.createDocumentFragment();
    for (let i = have; i < shown; i++) {
      const it = list[i];
      const c = makeCard(it);
      if (selected && it.id === selected.id) c.setAttribute('aria-pressed', 'true');
      cards.set(it.id, c);
      frag.appendChild(c);
    }
    grid.appendChild(frag);
    const left = list.length - shown;
    more.hidden = left <= 0;
    more.textContent = `Show more (${Math.min(left, 60)} of ${left} left)`;
    count.textContent = list.length === all.length ? `${all.length.toLocaleString()} schematics` : `${list.length.toLocaleString()} of ${all.length.toLocaleString()}`;
    if (reset && !list.length) grid.appendChild(h('p', { class: 'muted slib-empty', role: 'listitem' }, 'Nothing matches.'));
  };

  const refilter = (): void => {
    list = filterItems(all, search.value, creatorSel.value);
    shown = firstShown(list.length);
    renderCards(true);
  };

  // ------------------------------------------------------------------ selection and actions
  const setBusy = (v: boolean, text = ''): void => {
    busy = v;
    for (const b of detail.querySelectorAll('button')) b.disabled = v;
    const st = detail.querySelector('.slib-status');
    if (st) st.textContent = text;
    dlg.toggleAttribute('aria-busy', v);
  };

  /** fetch + import (or reuse), then run `apply`; closes the dialog on success */
  const run = async (it: LibItem, apply: (name: string, size: [number, number, number]) => boolean): Promise<void> => {
    if (busy) return;
    setBusy(true, `Loading ${formatBytes(it.bytes)}…`);
    try {
      let name = imported.get(it.file);
      let info = name ? ctx.schematics.get(name) : undefined;
      if (!info) {
        const r = await fetch(libUrl(BASE, it.file), { signal: ac.signal });
        if (!r.ok) throw new Error(r.status === 404 ? 'file not found on the server' : `HTTP ${r.status}`);
        const bytes = new Uint8Array(await r.arrayBuffer());
        if (ac.signal.aborted) return;
        setBusy(true, 'Reading blocks…');
        info = await ctx.schematics.add(bytes, libFileName(it));
        name = info.name;
        imported.set(it.file, name);
      }
      if (ac.signal.aborted) return;
      if (apply(info.name, info.size)) {
        toast(`Imported ${info.name}: ${info.size.join(' × ')}, ${info.blocks.toLocaleString()} blocks`, 'ok');
        dlg.close();
        return;
      }
      setBusy(false, `${info.size.join(' × ')}, ${info.blocks.toLocaleString()} blocks`);
    } catch (e) {
      if (ac.signal.aborted) return;
      toast(`Could not import ${it.name}: ${(e as Error).message}`, 'error', 6000);
      setBusy(false, 'Failed. Try again.');
    }
  };

  /** fetch, count the blocks and set the palette; a file that is not already imported is read in the worker only and dropped again */
  const asPalette = async (it: LibItem): Promise<void> => {
    if (busy) return;
    setBusy(true, `Loading ${formatBytes(it.bytes)}…`);
    let temp: string | null = null;
    try {
      let name = imported.get(it.file);
      if (!name || !ctx.schematics.get(name)) {
        const r = await fetch(libUrl(BASE, it.file), { signal: ac.signal });
        if (!r.ok) throw new Error(r.status === 404 ? 'file not found on the server' : `HTTP ${r.status}`);
        const bytes = new Uint8Array(await r.arrayBuffer());
        if (ac.signal.aborted) return;
        setBusy(true, 'Reading blocks…');
        temp = `__palette_tmp_${++tempSeq}`;
        await ctx.client.importSchematic(bytes, libFileName(it), temp);
        name = temp;
      }
      if (ac.signal.aborted) return;
      setBusy(true, 'Counting blocks…');
      if (await paletteFromSchematic(ctx, name, it.name)) { if (!ac.signal.aborted) dlg.close(); return; }
      setBusy(false, 'No palette made.');
    } catch (e) {
      if (ac.signal.aborted) return;
      toast(`Could not read ${it.name}: ${(e as Error).message}`, 'error', 6000);
      setBusy(false, 'Failed. Try again.');
    } finally {
      if (temp) ctx.client.dropSchematic(temp);
    }
  };

  function select(it: LibItem): void {
    if (busy) return;
    if (selected) cards.get(selected.id)?.setAttribute('aria-pressed', 'false');
    selected = it;
    cards.get(it.id)?.setAttribute('aria-pressed', 'true');
    clear(detail);
    const acts: HTMLElement[] = [];
    if (opts.onUse) acts.push(h('button', { class: 'btn primary', type: 'button', onClick: () => void run(it, (n) => { opts.onUse?.(n); return true; }) }, 'Use for this shape'));
    if (partAdder) acts.push(h('button', { class: opts.onUse ? 'btn' : 'btn primary', type: 'button', onClick: () => void run(it, (n, s) => partAdder?.(n, s) ?? false) }, icon('plus', 14), 'Add as new part'));
    acts.push(h('button', { class: 'btn', type: 'button', title: 'Set the palette from the blocks of this schematic without adding it to your schematics', onClick: () => void asPalette(it) }, icon('layers', 14), 'Use as palette'));
    detail.append(
      h('div', { class: 'slib-sel' },
        h('strong', null, it.name),
        h('span', { class: 'muted' }, `${it.creator} · ${it.ext} · ${formatBytes(it.bytes)}`),
        it.url ? h('a', { class: 'slib-src', href: it.url, target: '_blank', rel: 'noopener noreferrer' }, 'Source post') : null,
        h('span', { class: 'muted slib-status', role: 'status', 'aria-live': 'polite' })),
      h('div', { class: 'row gap slib-acts' }, ...acts));
  }

  detail.append(h('p', { class: 'muted' }, 'Pick a schematic.'));

  // ------------------------------------------------------------------ keyboard: arrows move between cards
  grid.addEventListener('keydown', (e) => {
    const k = e.key;
    if (!['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Home', 'End'].includes(k)) return;
    const cur = (e.target as HTMLElement).closest('.slib-card');
    if (!cur) return;
    const all2 = Array.from(grid.querySelectorAll<HTMLElement>('.slib-card'));
    const i = all2.indexOf(cur as HTMLElement);
    const cols = Math.max(1, getComputedStyle(grid).gridTemplateColumns.split(' ').length);
    const j = k === 'ArrowLeft' ? i - 1 : k === 'ArrowRight' ? i + 1 : k === 'ArrowUp' ? i - cols : k === 'ArrowDown' ? i + cols : k === 'Home' ? 0 : all2.length - 1;
    const t = all2[Math.max(0, Math.min(all2.length - 1, j))];
    if (t) { e.preventDefault(); t.focus(); }
  });

  search.addEventListener('input', refilter);
  creatorSel.addEventListener('change', refilter);

  dlg.showModal();
  search.focus();
  count.textContent = 'Loading…';
  search.disabled = creatorSel.disabled = true;

  loadIndex().then((items) => {
    if (ac.signal.aborted) return;
    all = items;
    creatorSel.append(h('option', { value: '' }, `All creators (${items.length.toLocaleString()})`));
    for (const c of creatorCounts(items)) creatorSel.append(h('option', { value: c.creator }, `${c.creator} (${c.count.toLocaleString()})`));
    search.disabled = creatorSel.disabled = false;
    search.focus();
    refilter();
  }).catch((e: Error) => {
    if (ac.signal.aborted) return;
    count.textContent = '';
    clear(grid);
    grid.appendChild(h('p', { class: 'muted slib-empty', role: 'listitem' }, `Could not load the library index (${e.message}).`));
  });
}
