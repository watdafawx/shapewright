// Palette panel: weighted block list, pattern, presets and the colour-based suggester.

import {
  PALETTE_PATTERNS, SUGGEST_MODES, getBlock, presets, presetToPalette, suggestFromBlocks, type PalettePattern, type SuggestMode,
} from '../palette';
import { blockThumb, blockTitle, openBlockPicker } from './blocks';
import { PaletteLibrary } from './library';
import { bindBlockHover } from './highlight';
import type { Ctx } from './ctx';
import { clamp, h, humanize, icon, iconButton, toast } from './dom';
import type { PaletteState } from '../worker/protocol';

const PATTERN_HINT: Record<string, string> = {
  RANDOM: 'Blocks scattered by weight',
  CHECKER: 'Alternating cubes, one band wide',
  LAYERS: 'Horizontal bands from bottom to top',
  GRADIENT: 'Smooth blend from the first block to the last, bottom to top',
  RINGS: 'Concentric rings around the vertical axis',
  NOISE: 'Soft patches of each block',
  NOISY_GRADIENT: 'Gradient with noisy edges',
};

export class PalettePanel {
  readonly el = h('div', { class: 'palette' });
  private list = h('div', { class: 'blist' });
  private pattern = h('select', { class: 'input', 'aria-label': 'Pattern' }, PALETTE_PATTERNS.map((p) => h('option', { value: p }, humanize(p))));
  private patternHint = h('p', { class: 'muted small' });
  private band = h('input', { class: 'input num', type: 'number', min: 1, max: 64, step: 1, 'aria-label': 'Band size' });
  private seed = h('input', { class: 'input num', type: 'number', min: 0, max: 99999, step: 1, 'aria-label': 'Pattern seed' });
  private presetSel = h('select', { class: 'input', 'aria-label': 'Palette preset' }, h('option', { value: '' }, 'Choose a preset…'),
    presets.map((p, i) => h('option', { value: i }, p.name)));
  private sugMode = h('select', { class: 'input', 'aria-label': 'Suggestion mode' }, SUGGEST_MODES.map((m) => h('option', { value: m }, humanize(m))));
  private sugCount = h('input', { class: 'input num', type: 'number', min: 2, max: 12, step: 1, value: 5, 'aria-label': 'Suggestion size' });
  private sugOut = h('div', { class: 'sug-out' });
  private sugSeed = 0;
  private sig = '';
  private library: PaletteLibrary;
  private addBtn = h('button', { class: 'btn primary', type: 'button', 'aria-haspopup': 'dialog' }, icon('plus', 14), 'Add block');

  constructor(private ctx: Ctx) {
    const { store } = ctx;
    this.library = new PaletteLibrary({
      apply: (ids, pattern, mode, name) => {
        store.update((s) => {
          if (mode === 'replace') s.palette = { entries: ids.map((block) => ({ block, weight: 1 })), pattern, band: s.palette.band };
          else for (const id of ids) if (!s.palette.entries.some((e) => e.block === id)) s.palette.entries.push({ block: id, weight: 1 });
        }, { label: mode === 'replace' ? `Palette: ${name}` : `Add palette: ${name}` });
        toast(`${mode === 'replace' ? 'Palette' : 'Added'}: ${name} (${ids.length} blocks)`, 'info');
      },
    });
    this.presetSel.addEventListener('change', () => {
      const p = presets[Number(this.presetSel.value)];
      this.presetSel.value = '';
      if (!p) return;
      const pal = presetToPalette(p, store.state.palette.band);
      store.update((s) => { s.palette = { entries: pal.entries.map((e) => (typeof e === 'string' ? { block: e, weight: 1 } : { block: e.block, weight: e.weight })), pattern: p.pattern, band: pal.band }; }, { label: 'Apply palette preset' });
    });
    this.addBtn.addEventListener('click', () => openBlockPicker(this.addBtn, null, (id) => store.update((s) => {
      const e = s.palette.entries.find((x) => x.block === id);
      if (e) e.weight = Math.min(99, e.weight + 1); else s.palette.entries.push({ block: id, weight: 1 });
    }, { label: 'Add block to palette' })));
    this.pattern.addEventListener('change', () => store.update((s) => { s.palette.pattern = this.pattern.value as PalettePattern; }, { label: 'Change pattern' }));
    this.band.addEventListener('input', () => { if (Number.isFinite(this.band.valueAsNumber)) store.update((s) => { s.palette.band = clamp(Math.round(this.band.valueAsNumber), 1, 64); }, { key: 'band' }); });
    this.seed.addEventListener('input', () => { if (Number.isFinite(this.seed.valueAsNumber)) store.update((s) => { s.seed = clamp(Math.round(this.seed.valueAsNumber), 0, 99999); }, { key: 'pseed' }); });
    const reroll = iconButton('shuffle', 'Random seed', () => store.update((s) => { s.seed = Math.floor(Math.random() * 100000); }, { label: 'Random seed' }));
    const clearBtn = h('button', { class: 'btn', type: 'button', onClick: () => store.update((s) => { s.palette.entries = []; }, { label: 'Clear palette' }) }, icon('trash', 14), 'Clear');
    const suggest = h('button', { class: 'btn', type: 'button', onClick: () => { this.sugSeed = 0; this.suggest(); } }, icon('wand', 14), 'Suggest');
    const again = h('button', { class: 'btn', type: 'button', title: 'Another variation', onClick: () => { this.sugSeed = (this.sugSeed + 1) * 7919 + Date.now() % 1000; this.suggest(); } }, icon('shuffle', 14), 'Reroll');

    this.el.append(
      h('div', { class: 'panel-head' }, this.addBtn, clearBtn),
      this.list,
      h('div', { class: 'section' },
        h('div', { class: 'prm row-inline' }, h('label', { class: 'plabel' }, 'Preset'), this.presetSel),
        h('div', { class: 'prm row-inline' }, h('label', { class: 'plabel' }, 'Pattern'), this.pattern),
        this.patternHint,
        h('div', { class: 'row gap split' },
          h('label', { class: 'field' }, h('span', { class: 'plabel' }, 'Band'), this.band),
          h('label', { class: 'field' }, h('span', { class: 'plabel' }, 'Seed'), h('span', { class: 'row gap' }, this.seed, reroll)))),
      h('div', { class: 'section' },
        h('h3', { class: 'sub' }, 'Library'),
        this.library.el),
      h('div', { class: 'section' },
        h('h3', { class: 'sub' }, 'Suggest from the first block'),
        h('div', { class: 'row gap split' }, h('label', { class: 'field' }, h('span', { class: 'plabel' }, 'Mode'), this.sugMode),
          h('label', { class: 'field narrow' }, h('span', { class: 'plabel' }, 'Count'), this.sugCount)),
        h('div', { class: 'row gap' }, suggest, again),
        this.sugOut));
  }

  private suggest(): void {
    const { store } = this.ctx;
    const first = store.state.palette.entries[0]?.block;
    if (!first) { toast('Add a block first; suggestions start from it.', 'info'); return; }
    const count = clamp(Math.round(this.sugCount.valueAsNumber) || 5, 2, 12);
    const picks = suggestFromBlocks(this.sugMode.value as SuggestMode, store.state.palette.entries.map((e) => e.block).slice(0, 1), count, this.sugSeed);
    this.sugOut.textContent = '';
    if (picks.length === 0) { this.sugOut.append(h('p', { class: 'muted' }, 'No suggestions for that block.')); return; }
    const chips = picks.map((p) => h('span', { class: 'chip', title: blockTitle(p.id) }, blockThumb(p.id, 24)));
    const apply = h('button', { class: 'btn primary', type: 'button', onClick: () => {
      store.update((s) => { s.palette.entries = picks.map((p) => ({ block: p.id, weight: 1 })); }, { label: 'Set palette' });
      this.sugOut.textContent = '';
    } }, icon('check', 14), 'Use these');
    const add = h('button', { class: 'btn', type: 'button', onClick: () => {
      store.update((s) => { for (const p of picks) if (!s.palette.entries.some((e) => e.block === p.id)) s.palette.entries.push({ block: p.id, weight: 1 }); }, { label: 'Add to palette' });
      this.sugOut.textContent = '';
    } }, 'Add to palette');
    this.sugOut.append(h('div', { class: 'chips' }, chips), h('div', { class: 'row gap' }, apply, add));
  }

  sync(): void {
    const s = this.ctx.store.state;
    const pal: PaletteState = s.palette;
    const sig = pal.entries.map((e) => e.block).join('|');
    if (sig !== this.sig) this.rebuild();
    const total = pal.entries.reduce((t, e) => t + e.weight, 0) || 1;
    const rows = this.list.children;
    for (let i = 0; i < pal.entries.length; i++) {
      const row = rows[i] as HTMLElement | undefined;
      if (!row) continue;
      const w = row.querySelector<HTMLInputElement>('input.num')!;
      if (document.activeElement !== w) w.value = String(pal.entries[i].weight);
      row.querySelector<HTMLElement>('.share')!.textContent = `${Math.round((pal.entries[i].weight / total) * 100)}%`;
      (row.querySelector('.bar > i') as HTMLElement).style.width = `${(pal.entries[i].weight / total) * 100}%`;
    }
    if (this.pattern.value !== pal.pattern) this.pattern.value = pal.pattern;
    this.patternHint.textContent = PATTERN_HINT[pal.pattern] ?? '';
    if (document.activeElement !== this.band) this.band.value = String(pal.band);
    if (document.activeElement !== this.seed) this.seed.value = String(s.seed);
  }

  private rebuild(): void {
    const { store } = this.ctx;
    const pal = store.state.palette;
    this.sig = pal.entries.map((e) => e.block).join('|');
    this.list.textContent = '';
    if (pal.entries.length === 0) {
      this.list.append(h('div', { class: 'empty' }, h('p', null, 'Palette is empty: stone is used.'), h('p', { class: 'muted' }, 'Add blocks or pick a preset below.')));
      return;
    }
    pal.entries.forEach((e, i) => {
      const w = h('input', { class: 'input num', type: 'number', min: 1, max: 99, step: 1, 'aria-label': `Weight of ${blockTitle(e.block)}` });
      w.addEventListener('input', () => { if (Number.isFinite(w.valueAsNumber)) store.update((s) => { if (s.palette.entries[i]) s.palette.entries[i].weight = clamp(Math.round(w.valueAsNumber), 1, 99); }, { key: `w${i}` }); });
      const name = h('button', { class: 'bname', type: 'button', title: `${e.block} (click to replace)`, onClick: () => openBlockPicker(name, e.block, (id) => store.update((s) => { if (s.palette.entries[i]) s.palette.entries[i].block = id; }, { label: 'Replace palette block' })) },
        blockThumb(e.block, 28), h('span', { class: 'btext' }, h('span', { class: 'n' }, blockTitle(e.block)), h('span', { class: 'bar' }, h('i'))));
      if (!getBlock(e.block.split('[')[0])) name.title += ' (not in the catalog; shown with a flat colour)';
      const row = h('div', { class: 'brow' }, name, h('span', { class: 'share muted' }), w,
        iconButton('trash', `Remove ${blockTitle(e.block)}`, () => store.update((s) => { s.palette.entries.splice(i, 1); }, { label: 'Remove palette block' }), 'danger'));
      bindBlockHover(row, () => store.state.palette.entries[i]?.block);
      this.list.appendChild(row);
    });
  }
}
