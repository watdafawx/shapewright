// Tools mode: a schematic document you can open, transform, combine, convert, inspect and export. The shell owns the
// document (grid + undo history), runs every operation in the document worker and shows the result in the 3D view.

import type { BlockGrid } from '../gen/types';
import type { OpResult, ViewData } from '../worker/docProtocol';
import type { PaletteState } from '../worker/protocol';
import type { DocClient } from './docClient';
import { h, icon, lsGet, lsSet, safeFileName, toast } from './dom';
import { frameOf } from './frames';
import type { ToolsApi, SecondDoc } from './toolsApi';
import { fileKind } from './toolsFormat';
import { ToolsOps } from './toolsOps';
import { AnalysisView, BlueprintView, ExportView, MaterialsView, type PanelLike } from './toolsViews';
import type { DocOp } from './toolsTypes';
import { clearDoc, loadDoc, saveDoc } from './docStore';
import { DocHistory } from './history';
import type { Viewport } from './viewport';

export interface ToolsDeps {
  docs: DocClient;
  viewport: Viewport;
  /** the textured grid of the Shapes mode, or null when nothing is built yet */
  shapeGrid(): Promise<{ grid: BlockGrid; name: string } | null>;
  /** the grid of the Designers mode */
  designerGrid(): { grid: BlockGrid; name: string };
  shapePalette(): PaletteState;
  shapeSeed(): number;
}

const emptyGrid = (): BlockGrid => ({ origin: [0, 0, 0], size: [0, 0, 0], palette: ['minecraft:air'], voxels: new Uint16Array(0) });
const MAKES_GRID = new Set<DocOp['k']>(['pixelArt', 'terrain', 'obj']);
const DEFAULT_NAME: Partial<Record<DocOp['k'], string>> = { pixelArt: 'pixel-art', terrain: 'terrain', obj: 'model' };
const TAB_IDS = ['materials', 'blueprint', 'analysis', 'export'] as const;
type TabId = (typeof TAB_IDS)[number];

export class ToolsMode {
  readonly left = h('div', { class: 'mode-pane' });
  readonly right = h('div', { class: 'mode-pane' });
  readonly history = new DocHistory();
  private docName = 'schematic';
  private secondDoc: SecondDoc | null = null;
  private secondListeners: (() => void)[] = [];
  private active = false;
  private busyCount = 0;
  private lastView: ViewData | null = null;
  private onHistory: () => void = () => {};

  private info = h('p', { class: 'doc-info' });
  private ops: ToolsOps;
  private views: Record<TabId, PanelLike>;
  private tabButtons = new Map<TabId, HTMLButtonElement>();
  private panes = new Map<TabId, HTMLElement>();
  private tab: TabId = 'materials';
  private layerRange = h('input', { class: 'range', type: 'range', 'aria-label': 'Top visible layer', min: 0, max: 0, value: 0 });
  private layerOut = h('output', { class: 'num-out' });
  private layerSingle = h('input', { class: 'chk', type: 'checkbox', id: 'layer-single' });
  private layerBar = h('div', { class: 'layer-bar', hidden: true });

  constructor(private deps: ToolsDeps) {
    const api: ToolsApi = {
      docs: deps.docs,
      grid: () => this.history.grid,
      name: () => this.docName,
      apply: (label, op) => this.apply(label, op),
      second: () => this.secondDoc,
      loadSecond: (f) => this.loadSecond(f),
      clearSecond: () => this.setSecond(null),
      onSecond: (fn) => { this.secondListeners.push(fn); },
      shapePalette: () => deps.shapePalette(),
      shapeSeed: () => deps.shapeSeed(),
    };
    this.ops = new ToolsOps(api);
    this.views = {
      materials: new MaterialsView(api),
      blueprint: new BlueprintView(api),
      analysis: new AnalysisView(api),
      export: new ExportView(api, () => deps.viewport.screenshot(safeFileName(this.docName))),
    };

    // ------------------------------------------------------------------------------------ left: document + ops
    const file = h('input', { type: 'file', hidden: true, 'aria-hidden': 'true', tabindex: -1, accept: '.nbt,.litematic,.schem,.schematic,.obj,.mtl,image/*' });
    file.addEventListener('change', () => { if (file.files?.length) void this.loadFiles(Array.from(file.files)); file.value = ''; });
    const open = h('button', { class: 'btn primary', type: 'button', title: 'Open a .nbt, .litematic or .schem file (or drop it on the page)', onClick: () => file.click() }, icon('upload', 14), h('span', null, 'Open file…'));
    const fromShapes = h('button', { class: 'btn', type: 'button', title: 'Use what the Shapes mode builds right now', onClick: () => void this.fromShapes() }, icon('cube', 14), h('span', null, 'From Shapes'));
    const fromDesign = h('button', { class: 'btn', type: 'button', title: 'Use the current Designers result', onClick: () => this.receive(deps.designerGrid().grid, deps.designerGrid().name) }, icon('grid', 14), h('span', null, 'From Designer'));

    this.layerRange.addEventListener('input', () => this.applyCut());
    this.layerSingle.addEventListener('change', () => this.applyCut());
    this.layerBar.append(
      h('span', { class: 'plabel' }, 'Layer'), this.layerRange, this.layerOut,
      h('label', { class: 'check', for: 'layer-single', title: 'Show only this layer' }, this.layerSingle, h('span', null, 'Single')));

    this.left.append(
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Document'),
        h('div', { class: 'pad-x' }, this.info, h('div', { class: 'btn-row' }, open, fromShapes, fromDesign), file,
          h('p', { class: 'help-line muted small' }, icon('info', 12), h('span', null, 'Open a schematic, or take the current Shapes or Designer result. Every change below is undoable (Ctrl+Z).')))),
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Operations'), this.ops.el),
    );

    // ------------------------------------------------------------------------------------ right: tabs
    const saved = lsGet('shapewright.toolsTab') as TabId | null;
    if (saved && TAB_IDS.includes(saved)) this.tab = saved;
    const labels: Record<TabId, { label: string; icon: string }> = {
      materials: { label: 'Materials', icon: 'list' }, blueprint: { label: 'Blueprint', icon: 'grid' },
      analysis: { label: 'Analysis', icon: 'chart' }, export: { label: 'Export', icon: 'download' },
    };
    const tabList = h('div', { class: 'tabs', role: 'tablist', 'aria-label': 'Tools panels' });
    for (const id of TAB_IDS) {
      const b = h('button', { class: 'tab', type: 'button', role: 'tab', id: `ttab-${id}`, 'aria-controls': `tpane-${id}`, onClick: () => this.selectTab(id) }, icon(labels[id].icon, 14), h('span', null, labels[id].label));
      this.tabButtons.set(id, b);
      tabList.appendChild(b);
      this.panes.set(id, h('div', { class: 'pane', role: 'tabpanel', id: `tpane-${id}`, 'aria-labelledby': `ttab-${id}` }, this.views[id].el));
    }
    tabList.addEventListener('keydown', (e) => {
      if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
      const i = TAB_IDS.indexOf(this.tab);
      const n = TAB_IDS[(i + (e.key === 'ArrowRight' ? 1 : TAB_IDS.length - 1)) % TAB_IDS.length];
      this.selectTab(n); this.tabButtons.get(n)!.focus(); e.preventDefault();
    });
    this.right.append(tabList, ...this.panes.values());
    this.selectTab(this.tab);
    this.syncInfo();
  }

  /** the layer slider bar lives at the bottom of the 3D view */
  get layerBarEl(): HTMLElement { return this.layerBar; }

  // ---------------------------------------------------------------------------------------------- tabs

  private selectTab(id: TabId): void {
    this.tab = id;
    lsSet('shapewright.toolsTab', id);
    for (const [k, b] of this.tabButtons) { const on = k === id; b.setAttribute('aria-selected', String(on)); b.tabIndex = on ? 0 : -1; this.panes.get(k)!.hidden = !on; }
    this.syncViews();
  }

  private syncViews(): void { for (const id of TAB_IDS) this.views[id].setVisible(this.active && id === this.tab); }
  private invalidateViews(): void { for (const id of TAB_IDS) this.views[id].invalidate(); }

  // ---------------------------------------------------------------------------------------------- lifecycle

  setHistoryListener(fn: () => void): void { this.onHistory = fn; this.history.subscribe(fn); this.history.subscribe(() => this.schedulePersist()); }

  // ---------------------------------------------------------------------------------------------- keep the document across reloads

  private persistTimer = 0;
  private persistedGrid: BlockGrid | null = null;

  private schedulePersist(): void {
    if (this.persistTimer) window.clearTimeout(this.persistTimer);
    this.persistTimer = window.setTimeout(() => { this.persistTimer = 0; void this.persist(); }, 1500);
  }

  private async persist(): Promise<void> {
    const grid = this.history.grid;
    if (grid === this.persistedGrid) return;
    if (this.busy) { this.schedulePersist(); return; }
    try {
      if (!grid || grid.voxels.length === 0) { await clearDoc(); this.persistedGrid = grid; return; }
      const r = await this.deps.docs.export(grid, 'nbt', this.docName);
      if (await saveDoc(this.docName, r.bytes)) this.persistedGrid = grid;
    } catch { /* keeping the document is a convenience */ }
  }

  /** Reopen the document of the last session (called once at start). A document the user opened meanwhile wins. */
  async restore(): Promise<void> {
    const saved = await loadDoc();
    if (!saved || this.history.grid) return;
    try {
      const r = await this.deps.docs.run({ k: 'import', bytes: saved.bytes, fileName: `${saved.name}.nbt`, view: this.active });
      if (!r || this.history.grid) return;
      this.setDocument(r.grid, saved.name, r.view);
      this.persistedGrid = this.history.grid;
    } catch { /* damaged entry: start empty */ }
  }

  activate(): void {
    this.active = true;
    this.layerBar.hidden = !this.history.grid;
    void this.showCurrent();
    this.syncViews();
  }

  deactivate(): void {
    this.active = false;
    this.deps.viewport.setCutY(null, null);
    this.layerBar.hidden = true;
    this.syncViews();
  }

  get busy(): boolean { return this.busyCount > 0; }

  // ---------------------------------------------------------------------------------------------- undo / redo

  get canUndo(): boolean { return this.history.canUndo && !this.busy; }
  get canRedo(): boolean { return this.history.canRedo && !this.busy; }

  undo(): void {
    if (this.busy || !this.history.canUndo) return;
    const label = this.history.undoLabel;
    if (!this.history.undo()) return;
    toast(`Undid ${label ?? 'change'}`, 'info', 1800);
    this.docChanged();
  }

  redo(): void {
    if (this.busy || !this.history.canRedo) return;
    const label = this.history.redoLabel;
    if (!this.history.redo()) return;
    toast(`Redid ${label ?? 'change'}`, 'info', 1800);
    this.docChanged();
  }

  /** the history moved: show the grid and refresh the panels */
  private docChanged(): void {
    this.ops.sync();
    this.invalidateViews();
    void this.showCurrent();
  }

  // ---------------------------------------------------------------------------------------------- document

  /** Replace the document (new file, Shapes result, Designer result). */
  setDocument(grid: BlockGrid, name: string, view?: ViewData): void {
    this.docName = safeFileName(name) || 'schematic';
    this.history.reset({ grid, label: 'Open' });
    this.lastView = null; // a new document: frame it
    this.ops.sync();
    this.invalidateViews();
    if (view && this.active) this.show(view, true); else void this.showCurrent();
  }

  /** a grid sent here from another mode */
  receive(grid: BlockGrid, name: string): void {
    this.setDocument(grid, name);
    toast(`Opened ${name} in Tools`, 'ok');
  }

  private async fromShapes(): Promise<void> {
    this.busyCount++;
    try {
      const r = await this.deps.shapeGrid();
      if (!r) { toast('The Shapes mode has no build yet', 'info'); return; }
      this.setDocument(r.grid, r.name);
      toast(`Using the Shapes result (${r.grid.size.join(' × ')})`, 'ok');
    } catch (e) { toast(`Could not get the Shapes result: ${(e as Error).message}`, 'error', 5000); }
    finally { this.busyCount--; this.onHistory(); }
  }

  private async showCurrent(): Promise<void> {
    if (!this.active) return;
    const grid = this.history.grid ?? emptyGrid();
    try {
      const r = await this.deps.docs.view(grid);
      if (r && this.active) this.show(r.view, !this.lastView || this.lastView.stats.cells === 0);
    } catch (e) { toast(`View failed: ${(e as Error).message}`, 'error', 5000); }
  }

  private show(view: ViewData, fit = false): void {
    this.lastView = view;
    this.deps.viewport.show(frameOf(view));
    if (fit && view.stats.cells > 0) this.deps.viewport.view.fitToContent();
    this.syncLayerBar();
    this.syncInfo();
  }

  private syncInfo(): void {
    const g = this.history.grid;
    if (!g) { this.info.textContent = 'No schematic open.'; this.info.classList.add('muted'); return; }
    this.info.classList.remove('muted');
    const n = this.lastView?.stats.cells;
    this.info.textContent = `${this.docName}: ${g.size.join(' × ')}${n !== undefined ? `, ${n.toLocaleString('en-US')} blocks` : ''}`;
  }

  // ---------------------------------------------------------------------------------------------- layer slider

  private syncLayerBar(): void {
    const b = this.deps.viewport.sliceBoundsY;
    const has = !!this.history.grid && b.max > b.min && (this.lastView?.stats.cells ?? 0) > 0;
    this.layerBar.hidden = !has;
    if (!has) { this.deps.viewport.setCutY(null, null); return; }
    const wasTop = Number(this.layerRange.value) >= Number(this.layerRange.max);
    this.layerRange.min = String(b.min);
    this.layerRange.max = String(b.max);
    const cur = Number(this.layerRange.value);
    this.layerRange.value = String(wasTop || cur < b.min || cur > b.max ? b.max : cur);
    this.applyCut();
  }

  private applyCut(): void {
    const v = Number(this.layerRange.value), max = Number(this.layerRange.max), min = Number(this.layerRange.min);
    const single = this.layerSingle.checked;
    this.layerOut.textContent = single ? `y ${v}` : v >= max ? `all (${min} to ${max})` : `up to y ${v}`;
    if (single) this.deps.viewport.setCutY(v, v);
    else this.deps.viewport.setCutY(null, v >= max ? null : v);
  }

  // ---------------------------------------------------------------------------------------------- operations

  /** Run one op on the document in the worker, push the result on the history and report it. */
  async apply(label: string, op: DocOp): Promise<boolean> {
    const base = this.history.grid;
    if (!base && !MAKES_GRID.has(op.k)) { toast('Open a schematic first', 'info'); return false; }
    if (this.busy) { toast('Still working on the last step', 'info'); return false; }
    this.busyCount++; this.onHistory();
    const t0 = performance.now();
    try {
      const r: OpResult = await this.deps.docs.op({ k: 'op', op, grid: base, view: true });
      if (!base) this.docName = DEFAULT_NAME[op.k] ?? this.docName;
      if (MAKES_GRID.has(op.k) || !base) {
        // a converter makes a new document, but the old one stays one undo step away
        if (base) this.history.push({ grid: r.grid, label }); else this.history.reset({ grid: r.grid, label });
      } else this.history.push({ grid: r.grid, label });
      this.ops.sync();
      this.invalidateViews();
      if (r.view) this.show(r.view, !base || MAKES_GRID.has(op.k));
      const ms = Math.round(performance.now() - t0);
      toast(`${label}: ${r.message}${ms > 400 ? ` (${(ms / 1000).toFixed(1)} s)` : ''}`, 'ok', 3600);
      return true;
    } catch (e) {
      toast(`${label} failed: ${(e as Error).message}`, 'error', 6000);
      return false;
    } finally { this.busyCount--; this.onHistory(); }
  }

  // ---------------------------------------------------------------------------------------------- files

  /** Open files: schematics become the document, images and models go to the converters. */
  async loadFiles(files: File[]): Promise<void> {
    for (const f of files) {
      const kind = fileKind(f.name);
      try {
        if (kind === 'schematic') await this.loadDocument(f);
        else if (kind === 'image' || kind === 'obj' || kind === 'mtl') await this.ops.acceptFile(f);
        else toast(`${f.name}: Tools opens .nbt, .litematic and .schem files, images and .obj models`, 'info', 4500);
      } catch (e) { toast(`Could not open ${f.name}: ${(e as Error).message}`, 'error', 6000); }
    }
  }

  private async loadDocument(f: File): Promise<void> {
    this.busyCount++; this.onHistory();
    try {
      const bytes = new Uint8Array(await f.arrayBuffer());
      const r = await this.deps.docs.run({ k: 'import', bytes, fileName: f.name, view: true });
      if (!r) return;
      this.setDocument(r.grid, f.name.replace(/\.[^.]+$/, ''), r.view);
      toast(`Opened ${f.name}: ${r.message}`, 'ok');
    } finally { this.busyCount--; this.onHistory(); }
  }

  private async loadSecond(f: File): Promise<void> {
    try {
      const bytes = new Uint8Array(await f.arrayBuffer());
      const r = await this.deps.docs.run({ k: 'import', bytes, fileName: f.name, view: false });
      if (!r) return;
      this.setSecond({ name: f.name.replace(/\.[^.]+$/, ''), grid: r.grid });
      toast(`Second schematic: ${r.message}`, 'ok');
    } catch (e) { toast(`Could not open ${f.name}: ${(e as Error).message}`, 'error', 6000); }
  }

  private setSecond(s: SecondDoc | null): void {
    this.secondDoc = s;
    for (const l of this.secondListeners) l();
  }
}
