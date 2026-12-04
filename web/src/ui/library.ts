// Palette library: searchable block palettes and colour palettes (mapped to blocks), plus colour import.

import {
  ColorImportError, blocks, parseColorInput, colorPalettes, importColors, matchColors, paletteFromColorPalette, presetTags, presets, type BlocksFromColorsOptions,
  type ColorMatch, type ColorPalette, type PalettePattern, type ParsedColors,
} from '../palette';
import { blockThumb, blockTitle } from './blocks';
import { clamp, h, humanize, icon, lsGet, lsSet, toast } from './dom';
import { segField } from './form';
import './library.css';

export interface LibraryHooks {
  /** Put these blocks in the palette (replace everything, or add the missing ones). */
  apply(blocks: string[], pattern: PalettePattern, mode: 'replace' | 'add', name: string): void;
}

type Kind = 'blocks' | 'colors' | 'import';
const KEY = 'shapewright.library.v1';
const PAGE = 48;

const BLOCK_TAGS = ['popular', 'community', 'scifi', 'medieval', 'modern', 'fantasy', 'cozy', 'industrial', 'gothic', 'asian', 'nether', 'end', 'roof', 'floor', 'biome-colour', 'gradient', 'biome', 'architecture', 'monochrome', 'pastel', 'neon', 'wood', 'rainbow', 'stone', 'ocean', 'warm', 'cool', 'dark', 'light'];
const COLOR_TAGS = ['scheme', 'lospec', 'curated', 'pastel', 'neon', 'monochrome', 'dark', 'light', 'warm', 'cool', 'earth', 'retro', 'biome'];
const TAG_LABEL: Record<string, string> = { lospec: 'Lospec', scheme: 'Scheme', 'biome-colour': 'Biome colour', scifi: 'SciFi' };
const tagLabel = (t: string): string => TAG_LABEL[t] ?? humanize(t);

interface Saved { count: number; avoid: string; order: 'given' | 'light-dark' | 'dark-light'; kind: Kind }

function loadSaved(): Saved {
  const d: Saved = { count: 6, avoid: '', order: 'given', kind: 'blocks' };
  const raw = lsGet(KEY);
  if (!raw) return d;
  try {
    const o = JSON.parse(raw) as Partial<Saved>;
    return {
      count: typeof o.count === 'number' ? clamp(Math.round(o.count), 3, 12) : d.count,
      avoid: typeof o.avoid === 'string' ? o.avoid.slice(0, 200) : d.avoid,
      order: o.order === 'light-dark' || o.order === 'dark-light' ? o.order : 'given',
      kind: 'blocks', // always open on the Minecraft block palettes; colour palettes are the advanced tab
    };
  } catch { return d; }
}

/** CSS hard-stop gradient showing every colour of a palette. */
export function colorStrip(colors: readonly string[]): HTMLElement {
  const n = colors.length;
  const stops = colors.map((c, i) => `${c} ${(i / n) * 100}% ${((i + 1) / n) * 100}%`).join(',');
  const el = h('div', { class: 'lib-colors', 'aria-hidden': 'true' });
  el.style.background = `linear-gradient(to right,${stops})`;
  return el;
}

function thumbRow(ids: readonly string[], size = 16): HTMLElement {
  return h('div', { class: 'lib-thumbs', style: { display: 'flex', flexWrap: 'wrap', gap: '2px' } }, ids.slice(0, 12).map((id) => h('span', { title: blockTitle(id) }, blockThumb(id, size))));
}

export class PaletteLibrary {
  readonly el = h('div', { class: 'lib' });
  private saved = loadSaved();
  private kind: Kind = this.saved.kind;
  private tag = '';
  private shown = PAGE;
  private search = h('input', { class: 'input', type: 'search', placeholder: 'Search palettes', 'aria-label': 'Search palettes', spellcheck: 'false', autocomplete: 'off' });
  private kinds = segField<Kind>('Library', [
    { value: 'blocks', label: 'Blocks', title: 'Block palettes' },
    { value: 'colors', label: 'Colour palettes (advanced)', title: 'Ordinary colour palettes (Lospec, editor schemes, dyes) mapped to the nearest blocks. The Blocks tab has the Minecraft palettes.' },
    { value: 'import', label: 'Import', title: 'Paste colours or a link' }], this.kind);
  private tagBox = h('div', { class: 'lib-tags', role: 'group', 'aria-label': 'Filter by tag' });
  private grid = h('div', { class: 'lib-grid', role: 'list' });
  private foot = h('div', { class: 'muted small' });
  private preview = h('div', { class: 'lib-preview muted' });
  private count = h('input', { type: 'range', min: 3, max: 12, step: 1, value: this.saved.count, 'aria-label': 'Number of blocks' });
  private countOut = h('span', { class: 'lib-count' });
  private avoid = h('input', { class: 'input', type: 'text', placeholder: 'e.g. wool, glazed, froglight', 'aria-label': 'Avoid blocks', spellcheck: 'false', value: this.saved.avoid });
  private order = h('select', { class: 'input', 'aria-label': 'Block order' },
    h('option', { value: 'given' }, 'As in palette'), h('option', { value: 'light-dark' }, 'Light to dark'), h('option', { value: 'dark-light' }, 'Dark to light'));
  private opts = h('div', { class: 'lib-opts' });
  private browse = h('div', { class: 'lib' });
  private importBox = h('div', { class: 'lib lib-import' });
  private text = h('textarea', { class: 'input mono', rows: 3, placeholder: '#264653 #2a9d8f #e9c46a\nhttps://coolors.co/264653-2a9d8f-e9c46a\nhttps://lospec.com/palette-list/sweetie-16', 'aria-label': 'Colours to import', spellcheck: 'false' });
  private result = h('div', { class: 'lib-result' });
  private importTimer = 0;
  private importSeq = 0;

  constructor(private hooks: LibraryHooks) {
    this.order.value = this.saved.order;
    const onOpt = (): void => { this.saveOpts(); this.syncOpts(); if (this.kind === 'import') void this.runImport(false); };
    this.count.addEventListener('input', onOpt);
    this.avoid.addEventListener('input', () => { window.clearTimeout(this.importTimer); this.importTimer = window.setTimeout(onOpt, 250); });
    this.order.addEventListener('change', onOpt);
    this.opts.append(
      h('label', { class: 'field wide' }, h('span', { class: 'plabel' }, 'Blocks per palette ', this.countOut), this.count),
      h('label', { class: 'field' }, h('span', { class: 'plabel' }, 'Avoid blocks'), this.avoid),
      h('label', { class: 'field' }, h('span', { class: 'plabel' }, 'Order'), this.order));

    this.search.addEventListener('input', () => { this.shown = PAGE; this.renderGrid(); });
    this.kinds.onChange((k) => { this.kind = k; this.tag = ''; this.shown = PAGE; this.saveOpts(); this.syncKind(); });

    const go = h('button', { class: 'btn', type: 'button', onClick: () => void this.runImport(true) }, icon('search', 14), 'Preview');
    this.text.addEventListener('input', () => { window.clearTimeout(this.importTimer); this.importTimer = window.setTimeout(() => void this.runImport(false), 300); });
    this.importBox.append(
      h('label', { class: 'field' }, h('span', { class: 'plabel' }, 'Colours, Coolors link, Lospec link, .hex or .gpl text'), this.text),
      h('div', { class: 'row gap' }, go,
        h('span', { class: 'muted small' }, 'Lospec links are fetched from lospec.com; other text is read right here.')),
      this.result);

    this.browse.append(this.search, this.tagBox, this.preview, this.grid, this.foot);
    this.kinds.input.classList.add('lib-kinds');
    this.el.append(this.kinds.input, this.browse, this.importBox);
    this.syncOpts();
    this.syncKind();
  }

  private get avoidList(): string[] { return this.avoid.value.split(/[,\n;]+/).map((s) => s.trim()).filter(Boolean); }
  private get mapOpts(): BlocksFromColorsOptions {
    return { count: clamp(Math.round(this.count.valueAsNumber) || 6, 3, 12), avoid: this.avoidList, order: this.order.value as BlocksFromColorsOptions['order'], cubeOnly: true };
  }
  private saveOpts(): void {
    lsSet(KEY, JSON.stringify({ count: clamp(Math.round(this.count.valueAsNumber) || 6, 3, 12), avoid: this.avoid.value, order: this.order.value, kind: this.kind }));
  }
  private syncOpts(): void { this.countOut.textContent = `(${clamp(Math.round(this.count.valueAsNumber) || 6, 3, 12)})`; }

  private syncKind(): void {
    const imp = this.kind === 'import';
    this.browse.hidden = imp;
    this.importBox.hidden = !imp;
    this.opts.remove();
    if (this.kind === 'colors') this.browse.insertBefore(this.opts, this.tagBox);
    if (imp) this.importBox.insertBefore(this.opts, this.importBox.firstChild);
    this.preview.hidden = this.kind !== 'colors';
    this.setPreview(null);
    if (!imp) { this.renderTags(); this.renderGrid(); } else void this.runImport(false);
  }

  // ---------------------------------------------------------------------------------------------- browse
  private renderTags(): void {
    const order = this.kind === 'blocks' ? BLOCK_TAGS : COLOR_TAGS;
    const counts = new Map<string, number>();
    const lists: readonly (readonly string[])[] = this.kind === 'blocks' ? presets.map((p) => presetTags(p)) : colorPalettes.map((p) => p.tags);
    for (const tags of lists) for (const t of tags) counts.set(t, (counts.get(t) ?? 0) + 1);
    this.tagBox.textContent = '';
    for (const t of order) {
      const n = counts.get(t) ?? 0;
      if (n === 0) continue;
      const b = h('button', { class: 'lib-chip', type: 'button', 'aria-pressed': String(this.tag === t), title: `${n} palettes`, onClick: () => {
        this.tag = this.tag === t ? '' : t; this.shown = PAGE; this.renderTags(); this.renderGrid();
      } }, tagLabel(t));
      this.tagBox.append(b);
    }
  }

  private match(name: string, tags: readonly string[], extra = ''): boolean {
    if (this.tag && !tags.includes(this.tag)) return false;
    const q = this.search.value.trim().toLowerCase();
    if (!q) return true;
    return q.split(/\s+/).every((w) => name.toLowerCase().includes(w) || tags.some((t) => t.includes(w)) || extra.includes(w));
  }

  private renderGrid(): void {
    this.grid.textContent = '';
    const frag = document.createDocumentFragment();
    let total = 0;
    let made = 0;
    if (this.kind === 'blocks') {
      for (const p of presets) {
        const tags = presetTags(p);
        if (!this.match(p.name, tags)) continue;
        total++;
        if (made >= this.shown) continue;
        made++;
        frag.append(h('button', { class: 'lib-card', type: 'button', role: 'listitem', title: `${p.name}: click to use, Shift+click to add to the palette`, onClick: (e: MouseEvent) => {
          this.hooks.apply([...p.blocks], p.pattern, e.shiftKey ? 'add' : 'replace', p.name);
        } }, h('span', { class: 't' }, p.name), thumbRow(p.blocks), h('span', { class: 'm' }, `${p.blocks.length} blocks · ${humanize(p.pattern)}`)));
      }
    } else {
      for (const cp of colorPalettes) {
        if (!this.match(cp.name, cp.tags, cp.source)) continue;
        total++;
        if (made >= this.shown) continue;
        made++;
        const card = h('button', { class: 'lib-card', type: 'button', role: 'listitem', title: `${cp.name}: click to turn into blocks, Shift+click to add to the palette`, onClick: (e: MouseEvent) => this.useColors(cp, e.shiftKey) },
          h('span', { class: 't' }, cp.name), colorStrip(cp.colors), h('span', { class: 'm' }, `${cp.colors.length} colours · ${tagLabel(cp.source)}`));
        const show = (): void => this.setPreview(cp);
        card.addEventListener('pointerenter', show);
        card.addEventListener('focus', show);
        frag.append(card);
      }
    }
    this.grid.append(frag);
    if (total === 0) this.grid.append(h('p', { class: 'lib-empty muted' }, 'No palettes match.'));
    this.foot.textContent = '';
    this.foot.append(`${total} palette${total === 1 ? '' : 's'}`);
    if (total > made) {
      this.foot.append(' · ', h('button', { class: 'btn lib-more', type: 'button', onClick: () => { this.shown += PAGE; this.renderGrid(); } }, `Show ${Math.min(PAGE, total - made)} more`));
    }
  }

  private setPreview(cp: ColorPalette | null): void {
    this.preview.textContent = '';
    if (this.kind !== 'colors') return;
    if (!cp) { this.preview.append('Hover a palette to preview its blocks.'); return; }
    const m = matchColors(cp.colors, blocks, this.mapOpts);
    this.preview.append(...m.map((x) => h('span', { title: blockTitle(x.id) }, blockThumb(x.id, 22))));
  }

  private useColors(cp: ColorPalette, add: boolean): void {
    if (blocks.length === 0) { toast('The block list is still loading.', 'info'); return; }
    const p = paletteFromColorPalette(cp, blocks, this.mapOpts);
    if (p.blocks.length === 0) { toast('No blocks matched those colours.', 'error'); return; }
    this.hooks.apply([...p.blocks], p.pattern, add ? 'add' : 'replace', cp.name);
  }

  // ---------------------------------------------------------------------------------------------- import
  private async runImport(fetchNow: boolean): Promise<void> {
    const seq = ++this.importSeq;
    const text = this.text.value;
    this.result.textContent = '';
    if (!text.trim()) { this.result.append(h('p', { class: 'lib-msg' }, 'Paste colours above to see the blocks they map to.')); return; }
    let parsed: ParsedColors;
    try {
      parsed = parseColorInput(text);
      if (parsed.format === 'lospec-slug') {
        if (!fetchNow) { this.result.append(h('p', { class: 'lib-msg' }, `Lospec palette "${parsed.lospecSlug}": press Preview to load it.`)); return; }
        this.result.append(h('p', { class: 'lib-msg' }, 'Loading from Lospec…'));
        parsed = await importColors(text);
        if (seq !== this.importSeq) return;
      }
    } catch (e) {
      if (seq !== this.importSeq) return;
      this.result.textContent = '';
      this.result.append(h('p', { class: 'lib-msg err', role: 'alert' }, e instanceof ColorImportError ? e.message : `Could not read that: ${(e as Error).message}`));
      return;
    }
    this.result.textContent = '';
    const name = parsed.name ?? 'Imported colours';
    const m: ColorMatch[] = matchColors(parsed.colors, blocks, this.mapOpts);
    const note = parsed.ignored > 0 ? ` (${parsed.ignored} item${parsed.ignored === 1 ? '' : 's'} skipped)` : '';
    this.result.append(
      h('div', { class: 'lib-msg' }, `${parsed.colors.length} colour${parsed.colors.length === 1 ? '' : 's'} read${note}:`),
      colorStrip(parsed.colors),
      h('div', { class: 'lib-msg' }, m.length === 0 ? 'No blocks matched.' : `${m.length} block${m.length === 1 ? '' : 's'}:`),
      h('div', { class: 'chips' }, m.map((x) => h('span', { class: 'chip', title: `${blockTitle(x.id)} (colour distance ${x.delta.toFixed(0)})` }, blockThumb(x.id, 26)))),
      h('div', { class: 'names' }, m.map((x) => blockTitle(x.id)).join(' · ')));
    if (m.length === 0) return;
    const pattern = paletteFromColorPalette({ name, colors: parsed.colors, tags: [] }, blocks, this.mapOpts).pattern;
    this.result.append(h('div', { class: 'row gap' },
      h('button', { class: 'btn primary', type: 'button', onClick: () => this.hooks.apply(m.map((x) => x.id), pattern, 'replace', name) }, icon('check', 14), 'Use these'),
      h('button', { class: 'btn', type: 'button', onClick: () => this.hooks.apply(m.map((x) => x.id), pattern, 'add', name) }, 'Add to palette')));
  }
}
