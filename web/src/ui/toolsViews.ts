// Right panel of Tools mode: Materials, Blueprint, Analysis and Export. Each panel recomputes (in the document worker)
// when it is visible and the document changed, never while hidden.

import { blockTitle, paintThumb } from './blocks';
import { bindBlockHover } from './highlight';
import { sendToGameButton } from './game';
import { copyText, download, h, icon, safeFileName, toast } from './dom';
import { checkField, fieldRow, helpLine, numField, segField, selectField } from './form';
import type { ToolsApi } from './toolsApi';
import { filterEntries, materialsCsv, materialsText, percent, sheetTextOps, stackLabel } from './toolsFormat';
import type { Axis } from './toolsTypes';
import type { LayerMaterialsResult, MaterialsResult, SheetResult } from '../worker/docProtocol';

export interface PanelLike { el: HTMLElement; setVisible(v: boolean): void; invalidate(): void }

/** common stale / visible bookkeeping */
abstract class Panel implements PanelLike {
  readonly el = h('div', { class: 'pane-pad' });
  protected visible = false;
  protected stale = true;
  private running = false;
  private again = false;

  setVisible(v: boolean): void { this.visible = v; if (v && this.stale) void this.kick(); }
  invalidate(): void { this.stale = true; if (this.visible) void this.kick(); }

  private async kick(): Promise<void> {
    if (this.running) { this.again = true; return; }
    this.running = true;
    try {
      do { this.again = false; this.stale = false; await this.refresh(); } while (this.again);
    } catch (e) { toast(`${(e as Error).message}`, 'error', 5000); } finally { this.running = false; }
  }

  protected abstract refresh(): Promise<void>;
  protected refreshNow(): void { this.stale = true; void this.kick(); }
}

const note = (text: string): HTMLElement => h('p', { class: 'muted small empty-note' }, text);

// ------------------------------------------------------------------------------------------------ materials

export class MaterialsView extends Panel {
  private list = h('div', { class: 'mat-list' });
  private summary = h('p', { class: 'muted small' });
  private filter = h('input', { class: 'input', type: 'search', placeholder: 'Filter blocks…', 'aria-label': 'Filter materials', autocomplete: 'off' });
  private byState = checkField('Count each block state separately', false, 'Stairs facing north and south become separate rows');
  private data: MaterialsResult | null = null;

  constructor(private api: ToolsApi) {
    super();
    this.filter.addEventListener('input', () => this.render());
    this.byState.onChange(() => this.refreshNow());
    const btn = (label: string, ic: string, fn: () => void): HTMLButtonElement => h('button', { class: 'btn', type: 'button', onClick: fn }, icon(ic, 14), h('span', null, label));
    this.el.append(
      h('h3', { class: 'sub first' }, 'Materials'),
      this.filter, this.byState.el, this.summary, this.list,
      h('div', { class: 'btn-grid' },
        btn('Copy text', 'copy', () => this.copy(false)), btn('Copy CSV', 'copy', () => this.copy(true))),
      btn('Download CSV', 'download', () => this.save()),
      helpLine('Blocks to gather for the whole schematic, with stacks of 64 (or the right stack size). Filter by name; copy the list for a chat or a spreadsheet.'),
    );
  }

  protected async refresh(): Promise<void> {
    const g = this.api.grid();
    if (!g) { this.data = null; this.render(); return; }
    const r = await this.api.docs.run({ k: 'materials', grid: g, byState: this.byState.get() });
    if (r) this.data = r;
    this.render();
  }

  private shown() { return this.data ? filterEntries(this.data.entries, this.filter.value, blockTitle) : []; }

  private render(): void {
    const d = this.data;
    this.list.replaceChildren();
    if (!d) { this.summary.textContent = ''; this.list.append(note('Open or create a schematic to see its materials.')); return; }
    const rows = this.shown();
    this.summary.textContent = `${d.blocks.toLocaleString('en-US')} blocks, ${d.items.toLocaleString('en-US')} items, ${d.entries.length} types${rows.length !== d.entries.length ? ` (${rows.length} shown)` : ''}`;
    if (rows.length === 0) { this.list.append(note(d.entries.length ? 'No block matches the filter.' : 'The schematic is empty.')); return; }
    const frag = document.createDocumentFragment();
    for (const e of rows.slice(0, 600)) {
      const th = h('span', { class: 'bthumb', 'aria-hidden': 'true' });
      paintThumb(th, e.id, 22);
      const st = e.block.includes('[') ? e.block.slice(e.block.indexOf('[')) : '';
      const mrow = h('div', { class: 'mat-row', title: e.block, tabindex: 0 },
        th,
        h('span', { class: 'n' }, blockTitle(e.id), st ? h('span', { class: 'muted small' }, ` ${st}`) : null),
        h('span', { class: 'cnt' }, e.count.toLocaleString('en-US')),
        h('span', { class: 'stk muted small' }, stackLabel(e.items, e.stackSize)));
      bindBlockHover(mrow, () => e.block);
      frag.append(mrow);
    }
    if (rows.length > 600) frag.append(note(`${rows.length - 600} more rows: filter to find them, or copy the full list.`));
    this.list.append(frag);
  }

  private async copy(csv: boolean): Promise<void> {
    const rows = this.shown();
    if (!rows.length) { toast('Nothing to copy', 'info'); return; }
    const copied = await copyText(csv ? materialsCsv(rows, blockTitle) : materialsText(rows, blockTitle));
    if (copied) toast(`Copied ${rows.length} rows`, 'ok');
    else toast('Copy failed: the browser blocked clipboard access', 'error');
  }

  private save(): void {
    const rows = this.shown();
    if (!rows.length) { toast('Nothing to save', 'info'); return; }
    download(`${safeFileName(this.api.name())}-materials.csv`, materialsCsv(rows, blockTitle), 'text/csv');
  }
}

// ------------------------------------------------------------------------------------------------ blueprint

export class BlueprintView extends Panel {
  private axis = segField<Axis>('Layers along', [{ value: 'y', label: 'Y (floors)', title: 'One sheet tile per floor, seen from above' }, { value: 'x', label: 'X' }, { value: 'z', label: 'Z' }], 'y');
  private cell = selectField('Cell size (px)', [{ value: '0', label: 'Auto' }, { value: '4', label: '4' }, { value: '8', label: '8' }, { value: '12', label: '12' }, { value: '16', label: '16' }, { value: '24', label: '24' }], '0');
  private every = numField('Grid line every', { value: 5, min: 0, max: 32, title: '0 = no grid lines' });
  private ghost = checkField('Faint layer below', true, 'Show the layer underneath as a hint');
  private canvas = h('canvas', { class: 'bp-canvas', role: 'img', 'aria-label': 'Blueprint layer sheet. Click to enlarge.' });
  private info = h('p', { class: 'muted small' });
  private details = h('div', { class: 'bp-layers' });
  private last: SheetResult | null = null;
  private wrap = h('div', { class: 'bp-wrap' }, this.canvas);

  constructor(private api: ToolsApi) {
    super();
    for (const f of [this.axis, this.cell, this.ghost]) f.onChange(() => this.refreshNow());
    this.every.input.addEventListener('change', () => this.refreshNow());
    this.canvas.addEventListener('click', () => this.enlarge());
    const dl = h('button', { class: 'btn primary', type: 'button', onClick: () => this.png() }, icon('download', 14), h('span', null, 'Download PNG'));
    const per = h('button', { class: 'btn', type: 'button', onClick: () => void this.layerMaterials() }, icon('list', 14), h('span', null, 'Materials per layer'));
    this.el.append(
      h('h3', { class: 'sub first' }, 'Blueprint'),
      this.axis.el, fieldRow(this.cell, this.every), this.ghost.el,
      this.wrap, this.info,
      h('div', { class: 'btn-grid' }, dl, per), this.details,
      helpLine('A build sheet: every layer on its own tile with the layer number and block count. Click the picture to enlarge it. Block colours follow the textures.'),
    );
    this.wrap.hidden = true;
  }

  protected async refresh(): Promise<void> {
    const g = this.api.grid();
    this.details.replaceChildren();
    if (!g) { this.wrap.hidden = true; this.last = null; this.info.textContent = 'Open or create a schematic to make a blueprint.'; return; }
    const r = await this.api.docs.run({ k: 'sheet', grid: g, args: { axis: this.axis.get(), cellPx: Number(this.cell.get()), gridEvery: this.every.get(), ghost: this.ghost.get() } });
    if (!r) return;
    this.last = r;
    if (!r.data || r.width === 0) { this.wrap.hidden = true; this.info.textContent = 'The schematic is empty: nothing to draw.'; return; }
    this.draw(this.canvas, r);
    this.wrap.hidden = false;
    this.info.textContent = `${r.layers} layer${r.layers === 1 ? '' : 's'}, ${r.width} × ${r.height} px, ${r.cellPx} px per block`;
  }

  /** the sheet pixels on white, with the layer labels drawn as canvas text */
  private draw(c: HTMLCanvasElement, r: SheetResult): void {
    c.width = r.width; c.height = r.height;
    const ctx = c.getContext('2d')!;
    ctx.fillStyle = '#ffffff';
    ctx.fillRect(0, 0, r.width, r.height);
    const off = document.createElement('canvas');
    off.width = r.width; off.height = r.height;
    off.getContext('2d')!.putImageData(new ImageData(new Uint8ClampedArray(r.data!), r.width, r.height), 0, 0);
    ctx.imageSmoothingEnabled = false;
    ctx.drawImage(off, 0, 0);
    ctx.fillStyle = '#1b1f27';
    ctx.textBaseline = 'alphabetic';
    const lh = r.tiles[0]?.label.height ?? 20;
    for (const t of sheetTextOps(r.tiles)) {
      ctx.font = `${t.bold ? '600 ' : ''}${Math.max(9, Math.round(lh * 0.72))}px system-ui, sans-serif`;
      ctx.textAlign = t.align;
      ctx.fillText(t.text, t.x, t.y);
    }
  }

  private png(): void {
    if (!this.last?.data) { toast('Nothing to download yet', 'info'); return; }
    this.canvas.toBlob((b) => { if (b) download(`${safeFileName(this.api.name())}-blueprint.png`, b, 'image/png'); else toast('Could not make the PNG', 'error'); }, 'image/png');
  }

  private enlarge(): void {
    if (!this.last?.data) return;
    const big = h('canvas', { class: 'bp-big', role: 'img', 'aria-label': 'Blueprint, enlarged' });
    this.draw(big, this.last);
    const close = (): void => { dlg.remove(); window.removeEventListener('keydown', onKey, true); };
    const onKey = (e: KeyboardEvent): void => { if (e.key === 'Escape') { e.stopPropagation(); close(); } };
    const dlg = h('div', { class: 'bp-modal', role: 'dialog', 'aria-modal': 'true', 'aria-label': 'Blueprint' },
      h('div', { class: 'bp-modal-bar' }, h('span', null, 'Blueprint'), h('button', { class: 'btn icon', type: 'button', 'aria-label': 'Close', onClick: close }, icon('x', 14))),
      h('div', { class: 'bp-modal-body' }, big));
    dlg.addEventListener('click', (e) => { if (e.target === dlg) close(); });
    window.addEventListener('keydown', onKey, true);
    document.body.appendChild(dlg);
    (dlg.querySelector('button') as HTMLButtonElement).focus();
  }

  private async layerMaterials(): Promise<void> {
    const g = this.api.grid();
    if (!g) return;
    const r: LayerMaterialsResult | null = await this.api.docs.run({ k: 'layerMaterials', grid: g, axis: this.axis.get() });
    if (!r) return;
    this.details.replaceChildren(...r.layers.map((l) => {
      const body = h('div', { class: 'bp-layer-body' }, l.entries.map((e) => h('div', { class: 'mat-row' },
        h('span', { class: 'n' }, blockTitle(e.id)), h('span', { class: 'cnt' }, e.count.toLocaleString('en-US')), h('span', { class: 'stk muted small' }, stackLabel(e.items, e.stackSize)))));
      return h('details', { class: 'bp-layer' }, h('summary', null, `Layer ${l.layer + 1}`, h('span', { class: 'muted small' }, ` ${this.axis.get()} = ${l.world}  ·  ${l.total.toLocaleString('en-US')} blocks`)), body);
    }));
    if (r.layers.length === 0) this.details.append(note('No layers to list.'));
  }
}

// ------------------------------------------------------------------------------------------------ analysis

export class AnalysisView extends Panel {
  private body = h('div', { class: 'ana' });

  constructor(private api: ToolsApi) {
    super();
    this.el.append(h('h3', { class: 'sub first' }, 'Analysis'), this.body,
      helpLine('Size, fill, centre of mass and how mirror-symmetric the build is on each axis. Load a second schematic under Combine to see what differs.'));
    api.onSecond(() => this.invalidate());
  }

  protected async refresh(): Promise<void> {
    const g = this.api.grid();
    this.body.replaceChildren();
    if (!g) { this.body.append(note('Open or create a schematic to analyse it.')); return; }
    const second = this.api.second();
    const r = await this.api.docs.run({ k: 'analyze', grid: g, other: second?.grid ?? null });
    if (!r) return;
    const s = r.stats;
    const row = (k: string, v: string | HTMLElement): HTMLElement => h('div', { class: 'ana-row' }, h('span', { class: 'muted' }, k), h('span', { class: 'v' }, v));
    const v3 = (a: readonly number[]): string => a.map((n) => (Number.isInteger(n) ? String(n) : n.toFixed(1))).join(' × ');
    const sym = (a: Axis): HTMLElement => {
      const x = s.symmetry?.[a];
      if (!x) return h('span', null, '–');
      return h('span', { class: x.symmetric ? 'ok-text' : '' }, x.symmetric ? 'Symmetric' : x.shapeSymmetric ? `Shape only (blocks ${percent(x.blocks)})` : `${percent(x.shape)} shape, ${percent(x.blocks)} blocks`);
    };
    this.body.append(
      h('div', { class: 'ana-table' },
        row('Blocks', s.blockCount.toLocaleString('en-US')),
        row('Grid size', v3(s.dims)),
        row('Content size', s.bbox ? v3(s.bbox.size) : 'empty'),
        row('Fill', percent(s.fillRatio)),
        row('Centre of mass', s.centerOfMass ? s.centerOfMass.map((n) => n.toFixed(1)).join(', ') : '–'),
        row('Block types', `${s.distinctBlocks} (${s.distinctStates} states)`),
        row('Palette entries', `${s.paletteEntries}${s.paletteHasWaste ? ' (has unused or duplicate entries: use Compact palette)' : ''}`),
        row('Mirror X', sym('x')), row('Mirror Y', sym('y')), row('Mirror Z', sym('z'))),
    );
    if (second) {
      const d = r.diff;
      this.body.append(h('h4', { class: 'sub2' }, `Compared with ${second.name}`));
      if (d) this.body.append(h('div', { class: 'ana-table' },
        row('Identical', `${d.same.toLocaleString('en-US')} blocks`), row('Different blocks', d.replaced.toLocaleString('en-US')),
        row('Only in second', d.added.toLocaleString('en-US')), row('Only in this', d.removed.toLocaleString('en-US')),
        row('Compared cells', d.compared.toLocaleString('en-US'))));
    }
  }
}

// ------------------------------------------------------------------------------------------------ export

export class ExportView extends Panel {
  private nameInput = h('input', { class: 'input', type: 'text', maxlength: 60, spellcheck: 'false', 'aria-label': 'File name' });
  private info = h('p', { class: 'muted small' });
  private touched = false;

  constructor(private api: ToolsApi, screenshot: () => void) {
    super();
    this.nameInput.addEventListener('input', () => { this.touched = true; });
    const btn = (label: string, ic: string, fn: () => void | Promise<void>, primary = false): HTMLButtonElement => {
      const b = h('button', { class: `btn export-btn${primary ? ' primary' : ''}`, type: 'button' }, icon(ic, 14), h('span', null, label));
      b.addEventListener('click', async () => {
        b.disabled = true;
        try { await fn(); } catch (e) { toast(`Failed: ${(e as Error).message}`, 'error', 6000); }
        b.disabled = false;
      });
      return b;
    };
    this.el.append(
      h('h3', { class: 'sub first' }, 'Export'),
      h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'File name'), this.nameInput),
      h('div', { class: 'btn-grid' }, btn('Structure .nbt', 'download', () => this.save('nbt'), true), btn('Litematic', 'download', () => this.save('litematic'))),
      sendToGameButton(async () => {
        const g = this.api.grid();
        if (!g || g.voxels.length === 0) { toast('Nothing to send: the document is empty', 'info'); return null; }
        const name = safeFileName(this.nameInput.value || this.api.name());
        return { name, bytes: (await this.api.docs.export(g, 'nbt', name)).bytes };
      }),
      btn('Screenshot (PNG)', 'camera', screenshot),
      this.info,
      helpLine('Saves the current document, exactly as you see it (the view slice only hides layers, it does not cut the file). .nbt loads with a structure block, .litematic with Litematica.'),
    );
  }

  protected async refresh(): Promise<void> {
    if (!this.touched || !this.nameInput.value) this.nameInput.value = safeFileName(this.api.name());
  }

  private async save(format: 'nbt' | 'litematic'): Promise<void> {
    const g = this.api.grid();
    if (!g || g.voxels.length === 0) { toast('Nothing to export: the document is empty', 'info'); return; }
    const name = safeFileName(this.nameInput.value || this.api.name());
    const t0 = performance.now();
    const r = await this.api.docs.export(g, format, name);
    download(`${name}.${format}`, r.bytes as Uint8Array<ArrayBuffer>);
    this.info.textContent = `Last export: ${r.blocks.toLocaleString('en-US')} blocks, ${r.size.join(' × ')}, ${(r.bytes.length / 1024).toFixed(0)} KB in ${Math.round(performance.now() - t0)} ms.`;
    toast(`${format === 'nbt' ? 'Structure' : 'Litematic'} saved (${r.blocks.toLocaleString('en-US')} blocks)`, 'ok');
  }
}
