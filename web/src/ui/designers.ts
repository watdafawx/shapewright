// Designers mode: Floor / Wall / Ceiling pattern generators with a 2D slot-grid editor, five slot blocks, a live
// textured 3D view, export and "send to Tools".

import { themes } from '../designers';
import type { BlockGrid } from '../gen/types';
import { getBlock, rgbOf } from '../palette';
import { defaultBlockColor } from '../render/style';
import { paramControl, segmentedControl, type ParamCtl } from './controls';
import type { DocClient } from './docClient';
import { DesignEditor } from './designEditor';
import { CONTROLS, DesignerModel, SLOT_NAMES, TABS, paramSpecOf, randomSeed, type DesignerTab } from './designerState';
import { clear, download, h, humanize, icon, safeFileName, toast } from './dom';
import { blockField, helpLine, selectField, type Field } from './form';
import { frameOf } from './frames';
import type { Viewport } from './viewport';

export interface DesignersDeps {
  docs: DocClient;
  viewport: Viewport;
  /** open this grid in Tools mode */
  sendToTools(grid: BlockGrid, name: string): void;
}

const noDrag = { store: { setDragging: (): void => {} } };

export class DesignersMode {
  readonly model = new DesignerModel();
  readonly left = h('div', { class: 'mode-pane' });
  readonly right = h('div', { class: 'mode-pane' });
  readonly stageEl: HTMLElement;
  private editor: DesignEditor;
  private tabCtl: ParamCtl;
  private controls = new Map<DesignerTab, { el: HTMLElement; sync(): void }>();
  private controlHost = h('div', { class: 'dz-controls' });
  private slotFields: Field<string>[] = [];
  private themeSel = selectField('Theme', [{ value: '', label: 'Custom' }, ...themes.map((t) => ({ value: t.id, label: t.displayName ?? humanize(t.id) }))], themes[0].id);
  private nameInput = h('input', { class: 'input', type: 'text', maxlength: 60, spellcheck: 'false', 'aria-label': 'File name' });
  private info = h('p', { class: 'muted small' });
  private viewTimer = 0;
  private fitNext = true;
  private active = false;
  private grid: BlockGrid | null = null;
  private onHistory: () => void = () => {};

  constructor(private deps: DesignersDeps) {
    const m = this.model;
    this.editor = new DesignEditor({
      model: m,
      colorOf: (slot) => this.slotColor(slot),
      onEdit: () => this.scheduleView(),
      onUndo: () => this.undo(),
      onRedo: () => this.redo(),
    });
    this.stageEl = this.editor.el;

    // left: tabs + controls
    this.tabCtl = segmentedControl({ label: 'Design', options: TABS.map((t) => t.label), onPick: (i) => { m.setTab(TABS[i].id); } });
    this.left.append(
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Designer'), h('div', { class: 'pad-x' }, this.tabCtl.el)),
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Settings'), h('div', { class: 'pad-x' }, this.controlHost,
        h('div', { class: 'row gap wrap-row' },
          h('button', { class: 'btn', type: 'button', title: 'Roll a new random seed', onClick: () => m.setConfig({ seed: randomSeed() }) }, icon('dice', 14), 'Randomize'),
          h('button', { class: 'btn', type: 'button', title: 'Throw away painting and generate this design again', onClick: () => this.regenerate() }, icon('rotate', 14), 'Regenerate')),
        helpLine('Pick a style and tweak the settings; the grid on the left of the view shows one cell per block. Paint on it to change the pattern. Changing a setting rebuilds the grid (Ctrl+Z brings your painting back).'))),
    );

    // right: blocks + export
    const slots = SLOT_NAMES.map((name, i) => {
      const f = blockField(name, m.slotBlocks[i], { onChange: (id) => m.setSlotBlock(i, id) });
      this.slotFields.push(f);
      return f.el;
    });
    this.themeSel.onChange((id) => { if (id) m.applyTheme(id); });
    const nameRow = h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'File name'), this.nameInput);
    const btn = (label: string, ic: string, fn: () => void | Promise<void>, primary = false): HTMLButtonElement => {
      const b = h('button', { class: `btn export-btn${primary ? ' primary' : ''}`, type: 'button' }, icon(ic, 14), h('span', null, label));
      b.addEventListener('click', async () => {
        b.disabled = true;
        try { await fn(); } catch (e) { toast(`Failed: ${(e as Error).message}`, 'error', 6000); }
        b.disabled = false;
      });
      return b;
    };
    this.right.append(
      h('div', { class: 'pane-pad' },
        h('h3', { class: 'sub first' }, 'Blocks'),
        this.themeSel.el,
        h('div', { class: 'slot-list' }, slots),
        helpLine('Each cell of the pattern uses one of five slots. Base is the backing layer, Primary / Secondary / Trim / Accent are the pattern colours. Pick a theme or choose your own blocks.'),
        h('h3', { class: 'sub' }, 'Export'),
        nameRow,
        h('div', { class: 'btn-grid' }, btn('Structure .nbt', 'download', () => this.exportAs('nbt'), true), btn('Litematic', 'download', () => this.exportAs('litematic'))),
        btn('Open in Tools', 'arrowRight', () => this.send()),
        this.info,
        helpLine('The design is exported with its backing blocks, exactly as the in-game screen places it. Open in Tools to rotate, replace blocks or make a blueprint.')),
    );

    this.nameInput.addEventListener('input', () => { this.nameTouched = true; });
    m.subscribe((why) => this.onModel(why));
    this.buildControls();
    this.syncAll();
  }

  // ---------------------------------------------------------------------------------------------- slots + colours

  slotColor(slot: number): number {
    const id = this.model.slotBlocks[slot];
    const b = id ? getBlock(id) : undefined;
    return b ? rgbOf(b.color) : defaultBlockColor(id ?? 'minecraft:air');
  }

  // ---------------------------------------------------------------------------------------------- controls

  private buildControls(): void {
    const m = this.model;
    for (const tab of TABS.map((t) => t.id)) {
      const ctls: { key: string; ctl: ParamCtl; opts?: readonly string[]; kind: string }[] = [];
      const el = h('div', { class: 'editor' });
      for (const c of CONTROLS[tab]) {
        const spec = paramSpecOf(c);
        const ctl = paramControl(spec, noDrag, (v) => {
          const value = c.kind === 'select' ? (c.options ?? [])[Math.round(v)] : c.kind === 'switch' ? v >= 0.5 : v;
          if (m.tab === tab) m.setConfig({ [c.key]: value }, `cfg:${c.key}`);
        });
        if (c.hint) ctl.el.title = c.hint;
        ctls.push({ key: c.key, ctl, opts: c.options, kind: c.kind });
        el.appendChild(ctl.el);
      }
      this.controls.set(tab, {
        el,
        sync: () => {
          const cfg = m.cfgs[tab] as unknown as Record<string, unknown>;
          for (const c of ctls) {
            const raw = cfg[c.key];
            const v = c.kind === 'select' ? Math.max(0, (c.opts ?? []).indexOf(String(raw))) : c.kind === 'switch' ? (raw ? 1 : 0) : Number(raw);
            c.ctl.sync(v, 0);
          }
        },
      });
    }
  }

  private syncAll(): void {
    const m = this.model;
    this.tabCtl.sync(TABS.findIndex((t) => t.id === m.tab), 0);
    clear(this.controlHost);
    const c = this.controls.get(m.tab)!;
    this.controlHost.appendChild(c.el);
    c.sync();
    this.slotFields.forEach((f, i) => f.set(m.slotBlocks[i]));
    this.themeSel.set(m.theme ?? '');
    if (document.activeElement !== this.nameInput && !this.nameTouched) this.nameInput.value = `shapewright-${m.tab}`;
    this.editor.refresh();
  }
  private nameTouched = false;

  private onModel(why: 'edit' | 'paint' | 'history' | 'tab'): void {
    if (why === 'paint') return;
    if (why === 'tab') this.fitNext = true;
    this.syncAll();
    if (why === 'edit' || why === 'tab') this.editor.refit();
    this.scheduleView();
    this.onHistory();
  }

  private regenerate(): void { this.model.regenerate(); }

  // ---------------------------------------------------------------------------------------------- 3D view

  scheduleView(): void {
    if (this.viewTimer) return;
    this.viewTimer = window.setTimeout(() => { this.viewTimer = 0; void this.pushView(); }, 30);
  }

  private async pushView(): Promise<void> {
    if (!this.active) return;
    const grid = this.model.grid();
    this.grid = grid;
    try {
      const r = await this.deps.docs.view(grid);
      if (!r || !this.active) return;
      this.deps.viewport.show(frameOf(r.view));
      if (this.fitNext) { this.fitNext = false; this.deps.viewport.view.fitToContent(); }
    } catch (e) { toast(`Preview failed: ${(e as Error).message}`, 'error', 5000); }
  }

  // ---------------------------------------------------------------------------------------------- actions

  currentGrid(): BlockGrid { return this.grid ?? this.model.grid(); }

  private async exportAs(format: 'nbt' | 'litematic'): Promise<void> {
    const grid = this.model.grid();
    if (grid.voxels.length === 0) { toast('Nothing to export: the design is empty', 'info'); return; }
    const name = safeFileName(this.nameInput.value || `shapewright-${this.model.tab}`);
    const t0 = performance.now();
    const r = await this.deps.docs.export(grid, format, name);
    download(`${name}.${format}`, r.bytes as Uint8Array<ArrayBuffer>);
    this.info.textContent = `Last export: ${r.blocks.toLocaleString()} blocks, ${r.size.join(' × ')}, ${(r.bytes.length / 1024).toFixed(0)} KB in ${Math.round(performance.now() - t0)} ms.`;
    toast(`${format === 'nbt' ? 'Structure' : 'Litematic'} saved (${r.blocks.toLocaleString()} blocks)`, 'ok');
  }

  private send(): void {
    const grid = this.model.grid();
    if (grid.voxels.length === 0) { toast('Nothing to send: the design is empty', 'info'); return; }
    this.deps.sendToTools(grid, safeFileName(this.nameInput.value || `shapewright-${this.model.tab}`));
  }

  // ---------------------------------------------------------------------------------------------- mode API

  setHistoryListener(fn: () => void): void { this.onHistory = fn; }
  get canUndo(): boolean { return this.model.canUndo; }
  get canRedo(): boolean { return this.model.canRedo; }
  undo(): void { this.model.undo(); }
  redo(): void { this.model.redo(); }

  activate(): void {
    this.active = true;
    this.fitNext = true;
    this.syncAll();
    this.editor.refit();
    void this.pushView();
  }
  deactivate(): void { this.active = false; }
}
