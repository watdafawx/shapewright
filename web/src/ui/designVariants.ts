// Variants gallery for the Designers: a grid of rendered 2D thumbnails of designs near the current settings.
// Click one to adopt it, "More like this" on a thumbnail (or "Similar") mutates around it, "Reroll" asks again.

import type { DesignerConfig } from '../designers';
import type { VariantsResult } from '../worker/docProtocol';
import type { DocClient } from './docClient';
import { CONTROLS, randomSeed, type DesignerModel } from './designerState';
import { clear, h, icon, toast } from './dom';

const COUNT = 12;

/** Draw slots into a canvas, one pixel per cell (the CSS scales it up crisply). */
export function drawSlots(canvas: HTMLCanvasElement, width: number, height: number, slots: Int8Array, colorOf: (slot: number) => number): void {
  canvas.width = width; canvas.height = height;
  const g = canvas.getContext('2d')!;
  const data = g.createImageData(width, height);
  const px = new Uint32Array(data.data.buffer);
  const table = [0, 1, 2, 3, 4, 5].map((s) => { const c = colorOf(s); return (0xff000000 | ((c & 0xff) << 16) | (c & 0xff00) | ((c >> 16) & 0xff)) >>> 0; });
  for (let i = 0; i < slots.length; i++) { const s = slots[i]; px[i] = s < 0 ? 0 : table[s]; }
  g.putImageData(data, 0, 0);
}

/** Settings of a config that the form controls know about. */
export function patchOf(tab: 'floor' | 'wall' | 'ceiling', cfg: DesignerConfig): Record<string, number | string | boolean> {
  const src = cfg as unknown as Record<string, unknown>;
  const out: Record<string, number | string | boolean> = {};
  for (const c of CONTROLS[tab]) { const v = src[c.key]; if (typeof v === 'number' || typeof v === 'string' || typeof v === 'boolean') out[c.key] = v; }
  return out;
}

export class VariantsGallery {
  readonly el = h('div', { class: 'vg' });
  private grid = h('div', { class: 'vg-grid', role: 'list', 'aria-label': 'Design variants' });
  private note = h('p', { class: 'muted small vg-note' }, 'Press Variants to see designs near the current settings.');
  private strength = h('input', { class: 'range', type: 'range', min: 5, max: 100, step: 5, value: 35, 'aria-label': 'Change strength' });
  private strengthOut = h('output', { class: 'num-out' }, '35%');
  private result: VariantsResult | null = null;
  private source: { config: DesignerConfig; similar: boolean } | null = null;
  private tab = '';
  private busy = false;

  constructor(private o: { model: DesignerModel; docs: DocClient; colorOf: (slot: number) => number }) {
    const btn = (label: string, ic: string, title: string, fn: () => void): HTMLButtonElement =>
      h('button', { class: 'btn', type: 'button', title, onClick: fn }, icon(ic, 14), h('span', null, label));
    this.strength.addEventListener('input', () => { this.strengthOut.textContent = `${this.strength.value}%`; });
    this.el.append(
      h('div', { class: 'btn-row' },
        btn('Variants', 'shuffle', 'Show different designs near the current settings', () => void this.generate({ config: this.current(), similar: false })),
        btn('More like current', 'wand', 'Small changes around the current settings (strength below)', () => void this.generate({ config: this.current(), similar: true })),
        btn('Reroll', 'dice', 'Ask again with a new random draw', () => void this.generate(this.source ?? { config: this.current(), similar: false }))),
      h('div', { class: 'prm' }, h('span', { class: 'plabel' }, 'Strength'), this.strengthOut, this.strength),
      this.note, this.grid);
  }

  private current(): DesignerConfig { return JSON.parse(JSON.stringify(this.o.model.cfgs[this.o.model.tab])) as DesignerConfig; }

  /** the tab changed or the style did: thumbnails no longer belong to the form */
  reset(): void {
    this.result = null; this.source = null;
    clear(this.grid);
    this.note.hidden = false;
    this.note.textContent = 'Press Variants to see designs near the current settings.';
  }

  /** a slot block changed: redraw the thumbnails with the new colours */
  recolor(): void { this.render(); }

  async generate(src: { config: DesignerConfig; similar: boolean }): Promise<void> {
    if (this.busy) return;
    this.busy = true; this.el.classList.add('busy');
    this.source = src;
    this.tab = this.o.model.tab;
    try {
      const r = await this.o.docs.run({ k: 'variants', config: src.config, n: COUNT, seed: randomSeed(), strength: src.similar ? Number(this.strength.value) / 100 : undefined }, 'variants');
      if (!r || this.tab !== this.o.model.tab) return;
      this.result = r;
      this.render();
      if (r.configs.length === 0) toast('No different designs found for this style: change a setting first', 'info');
    } catch (e) { toast(`Variants failed: ${(e as Error).message}`, 'error', 5000); }
    finally { this.busy = false; this.el.classList.remove('busy'); }
  }

  private render(): void {
    clear(this.grid);
    const r = this.result;
    if (!r) return;
    this.note.hidden = r.configs.length > 0;
    this.note.textContent = 'Nothing different to show.';
    const same = (a: DesignerConfig, b: DesignerConfig): boolean => JSON.stringify(a) === JSON.stringify(b);
    r.configs.forEach((cfg, i) => {
      const d = r.designs[i];
      const canvas = h('canvas', { class: 'vg-canvas', 'aria-hidden': 'true' });
      drawSlots(canvas, d.width, d.height, d.slots, this.o.colorOf);
      const adopted = same(cfg, this.current());
      const more = h('button', { class: 'btn icon vg-more', type: 'button', title: 'More like this', 'aria-label': `More like variant ${i + 1}`, onClick: (e: MouseEvent) => { e.stopPropagation(); void this.generate({ config: cfg, similar: true }); } }, icon('wand', 12));
      const open = h('button', { class: `vg-item${adopted ? ' on' : ''}`, type: 'button', role: 'listitem', title: `Use variant ${i + 1} (seed ${cfg.seed})`, 'aria-label': `Use variant ${i + 1}`,
        onClick: () => { this.o.model.setConfig(patchOf(this.o.model.tab, cfg), 'adopt'); this.render(); } }, canvas);
      this.grid.append(h('div', { class: 'vg-cell' }, open, more));
    });
  }
}
