// Material list and export panels.

import { paramsToJson, paramsToShareCode, webOnlyWarning } from '../io';
import type { GenStats } from '../worker/protocol';
import { baseId, blockThumb, blockTitle } from './blocks';
import type { Ctx } from './ctx';
import { copyText, download, h, icon, safeFileName, toast } from './dom';
import { sendToGameButton } from './game';
import { bindBlockHover } from './highlight';
import { encodeShare } from './store';

const STACK = 64;

export const stacks = (n: number): string => {
  const s = Math.floor(n / STACK), r = n % STACK;
  return s > 0 ? `${s} × ${STACK}${r ? ` + ${r}` : ''}` : `${r}`;
};

/** Merge states of the same block (stairs facings etc.) so the list is one line per block. */
export function mergeCounts(counts: [string, number][]): [string, number][] {
  const m = new Map<string, number>();
  for (const [s, n] of counts) { const k = baseId(s); m.set(k, (m.get(k) ?? 0) + n); }
  return [...m].sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1));
}

export function materialsCsv(rows: [string, number][]): string {
  const lines = ['block,name,count,stacks_of_64,remainder'];
  for (const [id, n] of rows) lines.push(`${id},"${blockTitle(id)}",${n},${Math.floor(n / STACK)},${n % STACK}`);
  return lines.join('\n') + '\n';
}

export function materialsJson(rows: [string, number][]): string {
  return JSON.stringify({ total: rows.reduce((t, [, n]) => t + n, 0), blocks: rows.map(([id, n]) => ({ block: id, name: blockTitle(id), count: n, stacks: Math.floor(n / STACK), remainder: n % STACK })) }, null, 2);
}

// ------------------------------------------------------------------------------------------------ materials

export class MaterialsPanel {
  readonly el = h('div', { class: 'materials' });
  private body = h('div', { class: 'mat-list' });
  private total = h('div', { class: 'mat-total' });
  private rows: [string, number][] = [];
  private stale = false;

  constructor(private ctx: Ctx) {
    const csv = h('button', { class: 'btn', type: 'button', onClick: () => this.save('csv') }, icon('download', 14), 'CSV');
    const json = h('button', { class: 'btn', type: 'button', onClick: () => this.save('json') }, icon('download', 14), 'JSON');
    const copy = h('button', { class: 'btn', type: 'button', onClick: async () => { toast(await copyText(materialsCsv(this.rows)) ? 'Material list copied' : 'Copy failed', 'ok'); } }, icon('copy', 14), 'Copy');
    this.el.append(h('div', { class: 'panel-head' }, this.total, h('div', { class: 'row gap' }, copy, csv, json)), this.body);
  }

  private save(kind: 'csv' | 'json'): void {
    if (!this.rows.length) { toast('Nothing to export yet', 'info'); return; }
    const name = safeFileName(this.ctx.store.state.name);
    if (kind === 'csv') download(`${name}-materials.csv`, materialsCsv(this.rows), 'text/csv');
    else download(`${name}-materials.json`, materialsJson(this.rows), 'application/json');
  }

  setStats(stats: GenStats | null, final: boolean): void {
    if (stats?.counts) { this.rows = mergeCounts(stats.counts); this.stale = false; this.render(); }
    else if (!final) { this.stale = true; this.body.classList.add('stale'); }
    else if (stats) { this.rows = []; this.render(); }
  }

  private render(): void {
    this.body.classList.toggle('stale', this.stale);
    this.body.textContent = '';
    const sum = this.rows.reduce((t, [, n]) => t + n, 0);
    this.total.textContent = this.rows.length ? `${sum.toLocaleString()} blocks · ${this.rows.length} types · ${stacks(sum)} stacks` : 'No blocks';
    if (!this.rows.length) { this.body.append(h('div', { class: 'empty' }, h('p', { class: 'muted' }, 'The material list appears once a shape is built.'))); return; }
    const frag = document.createDocumentFragment();
    for (const [id, n] of this.rows) {
      const mrow = h('div', { class: 'mrow', tabindex: 0 }, blockThumb(id, 24), h('span', { class: 'mname', title: id }, blockTitle(id)),
        h('span', { class: 'mcount' }, n.toLocaleString()), h('span', { class: 'mstack muted' }, stacks(n)));
      bindBlockHover(mrow, () => id);
      frag.appendChild(mrow);
    }
    this.body.appendChild(frag);
  }
}

// ------------------------------------------------------------------------------------------------ export

export class ExportPanel {
  readonly el = h('div', { class: 'export' });
  private nameInput = h('input', { class: 'input', type: 'text', 'aria-label': 'File name', spellcheck: 'false', maxlength: 60 });
  private info = h('p', { class: 'muted small' });
  private webOnly = h('p', { class: 'export-warn small', role: 'status', hidden: true });
  private busy = false;
  private buttons: HTMLButtonElement[] = [];

  constructor(private ctx: Ctx, private screenshot: () => void) {
    const { store } = ctx;
    this.nameInput.addEventListener('input', () => store.update((s) => { s.name = this.nameInput.value.slice(0, 80); }, { key: 'name' }));
    const btn = (label: string, ic: string, fn: () => void | Promise<void>, primary = false): HTMLButtonElement => {
      const b = h('button', { class: `btn export-btn${primary ? ' primary' : ''}`, type: 'button' }, icon(ic, 14), h('span', null, label));
      b.addEventListener('click', async () => {
        if (this.busy) return;
        this.busy = true; this.buttons.forEach((x) => { x.disabled = true; });
        try { await fn(); } catch (e) { toast(`Export failed: ${(e as Error).message}`, 'error', 6000); }
        this.busy = false; this.buttons.forEach((x) => { x.disabled = false; });
      });
      this.buttons.push(b);
      return b;
    };
    this.el.append(
      h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'File name'), this.nameInput),
      h('h3', { class: 'sub' }, 'Schematic for Minecraft'),
      h('div', { class: 'btn-grid' },
        btn('Structure .nbt', 'download', () => this.exportBlocks('nbt'), true),
        btn('Litematic', 'download', () => this.exportBlocks('litematic')),
        btn('Sponge .schem', 'download', () => this.exportBlocks('schem'))),
      sendToGameButton(async () => {
        const s = store.state;
        const r = await ctx.client.export('nbt', s.name || 'Shapewright', { params: s.params, palette: s.palette, seed: s.seed, fit: ctx.fit.args() });
        if (r.blocks === 0) { toast('Nothing to send: the shape is empty', 'info'); return null; }
        return { name: this.fileBase(), bytes: r.bytes };
      }),
      this.info,
      h('h3', { class: 'sub' }, 'Shapewright'),
      h('div', { class: 'btn-grid' },
        btn('Preset .json', 'download', () => { download(`${this.fileBase()}.json`, paramsToJson(store.state.params), 'application/json'); toast('Preset saved', 'ok'); }),
        btn('Copy share code', 'copy', async () => { toast(await copyText(paramsToShareCode(store.state.params)) ? 'Shape share code (EBS1) copied' : 'Copy failed', 'ok'); }),
        btn('Copy project link', 'link', async () => { toast(await copyText(this.link()) ? 'Link copied. It holds the whole project.' : 'Copy failed', 'ok'); }),
        btn('Screenshot .png', 'camera', () => this.screenshot())),
      this.webOnly,
      h('p', { class: 'muted small' }, 'The share code (EBS1:…) imports straight into the Shapewright mod. The project link also holds the palette. Drop any schematic, preset, or code on this page to import it.'));
  }

  link(): string {
    const u = new URL(location.href);
    u.hash = `p=${encodeShare(this.ctx.store.state)}`;
    return u.toString();
  }

  private fileBase(): string { return safeFileName(this.ctx.store.state.name || this.ctx.store.state.params.type.toLowerCase()); }

  private async exportBlocks(format: 'nbt' | 'litematic' | 'schem'): Promise<void> {
    const { store, client } = this.ctx;
    const s = store.state;
    const t0 = performance.now();
    const r = await client.export(format, s.name || 'Shapewright', { params: s.params, palette: s.palette, seed: s.seed, fit: this.ctx.fit.args() });
    if (r.blocks === 0) { toast('Nothing to export: the shape is empty', 'info'); return; }
    download(`${this.fileBase()}.${format}`, r.bytes as Uint8Array<ArrayBuffer>);
    this.info.textContent = `Last export: ${r.blocks.toLocaleString()} blocks, ${r.size.join(' × ')}, ${(r.bytes.length / 1024).toFixed(0)} KB in ${Math.round(performance.now() - t0)} ms.`;
    const label = format === 'nbt' ? 'Structure' : format === 'schem' ? 'Sponge .schem' : 'Litematic';
    toast(`${label} saved (${r.blocks.toLocaleString()} blocks)`, 'ok');
  }

  sync(): void {
    const s = this.ctx.store.state;
    if (document.activeElement !== this.nameInput) this.nameInput.value = s.name;
    const warn = webOnlyWarning(s.params);
    if (this.webOnly.textContent !== warn) { this.webOnly.textContent = warn; this.webOnly.hidden = !warn; }
  }
}
