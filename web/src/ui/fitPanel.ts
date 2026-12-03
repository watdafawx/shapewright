// Smooth fit setting of the Shapes mode: the main block follows the shape surface with slabs (and stairs).
// A view setting, not part of the project: kept in localStorage, applied to preview, export and "Open in Tools".

import { blockFamily } from '../fit';
import type { FitArgs, PaletteState } from '../worker/protocol';
import { blockTitle } from './blocks';
import { h, icon, lsGet, lsSet } from './dom';
import { helpLine, segField } from './form';

export type FitChoice = 'off' | 'slabs' | 'slabs+stairs';
const KEY = 'shapewright.fit';
const CHOICES: FitChoice[] = ['off', 'slabs', 'slabs+stairs'];

export function readFitChoice(raw: string | null): FitChoice { return CHOICES.includes(raw as FitChoice) ? (raw as FitChoice) : 'off'; }

/** The block the fit works on: the first palette entry. */
export function mainBlock(palette: PaletteState): string | null { return palette.entries[0]?.block ?? null; }

/** Fit arguments for a request, or undefined when the fit is off or the main block has no slab / stair family. */
export function fitArgsFor(choice: FitChoice, palette: PaletteState): FitArgs | undefined {
  if (choice === 'off') return undefined;
  const block = mainBlock(palette);
  if (!block || !blockFamily(block)) return undefined;
  return { mode: choice, block };
}

export class FitSetting {
  readonly el = h('div', { class: 'fit-panel' });
  private choice: FitChoice = readFitChoice(lsGet(KEY));
  private hint = h('p', { class: 'muted small fit-hint' });
  private seg = segField<FitChoice>('Smooth fit', [
    { value: 'off', label: 'Off', title: 'Plain cubes' },
    { value: 'slabs', label: 'Slabs', title: 'Half blocks where the surface cuts a block in half' },
    { value: 'slabs+stairs', label: 'Slabs + stairs', title: 'Slabs and stairs along the surface' },
  ], this.choice);
  private listeners: (() => void)[] = [];

  constructor(private palette: () => PaletteState) {
    this.seg.onChange((v) => { this.choice = v; lsSet(KEY, v); this.refresh(); for (const l of this.listeners) l(); });
    this.el.append(h('div', { class: 'panel-head' }, icon('layers', 14), h('strong', null, 'Smooth fit')), this.seg.el, this.hint,
      helpLine('Slabs and stairs follow the surface of the shape so it looks less blocky. Uses the first block of the palette; the export contains the slab and stair blockstates.'));
    this.refresh();
  }

  get mode(): FitChoice { return this.choice; }
  onChange(fn: () => void): void { this.listeners.push(fn); }
  args(): FitArgs | undefined { return fitArgsFor(this.choice, this.palette()); }

  /** the palette may have changed: refresh the hint */
  refresh(): void {
    const block = mainBlock(this.palette());
    if (this.choice === 'off') { this.hint.textContent = ''; return; }
    if (!block) this.hint.textContent = 'Add a block to the palette to use the smooth fit.';
    else if (!blockFamily(block)) this.hint.textContent = `${blockTitle(block)} has no slab or stair version: the fit is skipped. Put a block like Stone Bricks or Oak Planks first in the palette.`;
    else this.hint.textContent = `Fitting ${blockTitle(block)} (first palette block). The other palette blocks are not used while the fit is on.`;
  }
}
