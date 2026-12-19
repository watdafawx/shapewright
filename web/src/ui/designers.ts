// Designers mode: Floor / Wall / Ceiling pattern generators with a 2D slot-grid editor, five slot blocks, a live
// textured 3D view, export and "send to Tools".

import { composerOf, extractColors, themes, wornBlockFor, type FloorConfig, type SuggestMode } from '../designers';
import type { BlockGrid } from '../gen/types';
import { getBlock, rgbOf } from '../palette';
import { defaultBlockColor } from '../render/style';
import { paramControl, segmentedControl, type ParamCtl } from './controls';
import type { DocClient } from './docClient';
import { DesignEditor } from './designEditor';
import { COMPOSER_CONTROLS, CONTROLS, DesignerModel, SLOT_NAMES, TABS, hasNoOutline, isNewStyle, paramSpecOf, randomSeed, sizeLimits, type DesignerTab } from './designerState';
import { VariantsGallery } from './designVariants';
import { sizeSection } from './designTiling';
import { sendToGameButton } from './game';
import { clear, download, h, humanize, icon, lsGet, lsSet, safeFileName, toast } from './dom';
import { accordion, blockField, helpLine, selectField, type Field } from './form';
import { themeField } from './themePicker';
import { bindBlockHover } from './highlight';
import { decodeImage } from './imageIO';
import { frameOf } from './frames';
import type { Viewport } from './viewport';

export interface DesignersDeps {
  docs: DocClient;
  viewport: Viewport;
  /** open this grid in Tools mode */
  sendToTools(grid: BlockGrid, name: string): void;
}

const noDrag = { store: { setDragging: (): void => {} } };
const SAVE_KEY = 'shapewright.designers.v1';

function loadSaved(): unknown {
  const raw = lsGet(SAVE_KEY);
  if (!raw) return undefined;
  try { return JSON.parse(raw); } catch { return undefined; }
}

const hex = (c: number): string => `#${(c & 0xffffff).toString(16).padStart(6, '0')}`;

export class DesignersMode {
  readonly model: DesignerModel;
  readonly left = h('div', { class: 'mode-pane' });
  readonly right = h('div', { class: 'mode-pane' });
  readonly stageEl: HTMLElement;
  private editor: DesignEditor;
  private tabCtl: ParamCtl;
  private controls = new Map<DesignerTab, { el: HTMLElement; sync(): void }>();
  private lockBtns: HTMLButtonElement[] = [];
  private gallery: VariantsGallery;
  private suggestMode = selectField<SuggestMode>('Suggest by', [{ value: 'harmony', label: 'Harmony' }, { value: 'monochrome', label: 'Monochrome' }, { value: 'contrast', label: 'Contrast' }], 'harmony');
  private imageStrip = h('div', { class: 'swatch-strip', 'aria-label': 'Colours taken from the image' });
  private suggestSeed = 0;
  private saveTimer = 0;
  private controlHost = h('div', { class: 'dz-controls' });
  private slotFields: Field<string>[] = [];
  private themeSel = themeField({
    label: 'Theme', customLabel: 'Custom',
    onTheme: (id) => { if (id) this.model.applyTheme(id); },
    onColors: (slotBlocks) => this.model.setSlotBlocks(slotBlocks),
  });
  private nameInput = h('input', { class: 'input', type: 'text', maxlength: 60, spellcheck: 'false', 'aria-label': 'File name' });
  private info = h('p', { class: 'muted small' });
  private viewTimer = 0;
  private fitNext = true;
  private active = false;
  private grid: BlockGrid | null = null;
  private onHistory: () => void = () => {};

  constructor(private deps: DesignersDeps) {
    this.model = new DesignerModel(loadSaved());
    const m = this.model;
    this.gallery = new VariantsGallery({ model: m, docs: deps.docs, colorOf: (slot) => this.slotColor(slot) });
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
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Explore'), h('div', { class: 'pad-x' },
        accordion('dz-variants', 'Variants', 'shuffle', this.gallery.el, false),
        accordion('dz-size', 'Size and tiling', 'fit', sizeSection(m).el, false),
        helpLine('Variants shows other designs close to the current settings: click one to use it, or the wand to explore around it. Size and tiling builds an exact size or repeats the design.'))),
    );

    // right: blocks + export
    const slots = SLOT_NAMES.map((name, i) => {
      const f = blockField(name, m.slotBlocks[i], { onChange: (id) => m.setSlotBlock(i, id) });
      this.slotFields.push(f);
      const lock = h('button', { class: 'btn icon lock-btn', type: 'button', 'aria-pressed': 'false', title: `Lock ${name}: Suggest blocks keeps it`, 'aria-label': `Lock ${name}`, onClick: () => m.toggleLock(i) }, icon('unlock', 14));
      this.lockBtns.push(lock);
      const row = h('div', { class: 'slot-row', dataset: { slot: String(i) } }, f.el, lock);
      bindBlockHover(row, () => m.slotBlocks[i]);
      row.addEventListener('pointerenter', () => this.editor.setHighlight(i));
      row.addEventListener('pointerleave', () => this.editor.setHighlight(null));
      row.addEventListener('focusin', () => this.editor.setHighlight(i));
      row.addEventListener('focusout', () => this.editor.setHighlight(null));
      return row;
    });
    const imageInput = h('input', { type: 'file', accept: 'image/*', hidden: true, 'aria-label': 'Image to take colours from' });
    imageInput.addEventListener('change', () => { const f = imageInput.files?.[0]; imageInput.value = ''; if (f) void this.paletteFromImage(f); });
    const suggestRow = h('div', { class: 'stack' },
      this.suggestMode.el,
      h('div', { class: 'btn-row' },
        h('button', { class: 'btn', type: 'button', title: 'Pick new blocks for the unlocked slots from the Primary colour', onClick: () => this.suggestBlocks() }, icon('wand', 14), h('span', null, 'Suggest blocks')),
        h('button', { class: 'btn', type: 'button', title: 'Take the colours of a picture', onClick: () => imageInput.click() }, icon('image', 14), h('span', null, 'Palette from image')),
        imageInput),
      this.imageStrip);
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
        suggestRow,
        helpLine('Each cell of the pattern uses one of five slots. Base is the backing layer, Primary / Secondary / Trim / Accent are the pattern colours. Worn patches of a Composed Room use a look-alike of Base (cracked or mossy when the block list has one). Hover a slot to see where it is used; the lock keeps a slot when you press Suggest blocks.'),
        h('h3', { class: 'sub' }, 'Export'),
        nameRow,
        h('div', { class: 'btn-grid' }, btn('Structure .nbt', 'download', () => this.exportAs('nbt'), true), btn('Litematic', 'download', () => this.exportAs('litematic'))),
        sendToGameButton(async () => {
          const grid = this.model.grid();
          if (grid.voxels.length === 0) { toast('Nothing to send: the design is empty', 'info'); return null; }
          const name = safeFileName(this.nameInput.value || `shapewright-${this.model.tab}`);
          return { name, bytes: (await this.deps.docs.export(grid, 'nbt', name)).bytes };
        }),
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

  /** Colour of a grid value; 5 is the worn base, a look-alike of the Base block. */
  slotColor(slot: number): number {
    const id = slot >= SLOT_NAMES.length ? wornBlockFor(this.model.slotBlocks[0]) : this.model.slotBlocks[slot];
    const b = id ? getBlock(id) : undefined;
    return b ? rgbOf(b.color) : defaultBlockColor(id ?? 'minecraft:air');
  }

  // ---------------------------------------------------------------------------------------------- controls

  private buildControls(): void {
    const m = this.model;
    for (const tab of TABS.map((t) => t.id)) {
      const ctls: { key: string; ctl: ParamCtl; spec: ReturnType<typeof paramSpecOf>; opts?: readonly string[]; kind: string }[] = [];
      const el = h('div', { class: 'editor' });
      // style: grouped dropdown (the classic Java ports first, then the new web styles)
      const styleCtl = CONTROLS[tab].find((c) => c.key === 'style')!;
      const all = styleCtl.options ?? [];
      const group = (label: string, list: readonly string[]): HTMLOptGroupElement => h('optgroup', { label }, list.map((st) => h('option', { value: st }, st === 'COMPOSED' ? 'Composed Room' : humanize(st))));
      const styleSel = h('select', { class: 'input', 'aria-label': 'Style' },
        group('Classic', all.filter((x) => !isNewStyle(tab, x))), group('New', all.filter((x) => isNewStyle(tab, x))));
      styleSel.addEventListener('change', () => { if (m.tab === tab) m.setStyle(styleSel.value); });
      el.appendChild(h('div', { class: 'prm row-inline', dataset: { key: 'style' } }, h('span', { class: 'plabel' }, 'Style'), styleSel));
      for (const c of CONTROLS[tab]) {
        if (c.key === 'style') continue;
        const spec = paramSpecOf(c);
        const ctl = paramControl(spec, noDrag, (v) => {
          const value = c.kind === 'select' ? (c.options ?? [])[Math.round(v)] : c.kind === 'switch' ? v >= 0.5 : v;
          if (m.tab === tab) m.setConfig({ [c.key]: value }, `cfg:${c.key}`);
        });
        if (c.hint) ctl.el.title = c.hint;
        ctls.push({ key: c.key, ctl, spec, opts: c.options, kind: c.kind });
        el.appendChild(ctl.el);
      }
      // A composed floor: its layers (Field, Frame, Focal point, Lights) sit under the style, the outline controls it ignores are hidden
      const composer = tab === 'floor' ? this.composerControls() : null;
      // (the rows are direct children of the editor like every other control, so they get the same spacing)
      if (composer) for (const row of composer.rows) el.insertBefore(row, ctls[0].ctl.el);
      this.controls.set(tab, {
        el,
        sync: () => {
          const cfg = m.cfgs[tab] as unknown as Record<string, unknown>;
          const style = String(cfg.style);
          if (styleSel.value !== style) styleSel.value = style;
          composer?.sync(cfg as unknown as FloorConfig);
          for (const c of ctls) {
            if (tab === 'floor' && (c.key === 'outline' || c.key === 'symmetry')) c.ctl.el.style.display = hasNoOutline(style) ? 'none' : '';
            const lim = c.kind === 'range' ? sizeLimits(tab, c.key, style) : null;
            if (lim) { c.spec.min = lim.min; c.spec.max = lim.max; c.spec.step = lim.odd ? 2 : 1; }
            const raw = cfg[c.key];
            const v = c.kind === 'select' ? Math.max(0, (c.opts ?? []).indexOf(String(raw))) : c.kind === 'switch' ? (raw ? 1 : 0) : Number(raw);
            c.ctl.sync(v, 0);
          }
        },
      });
    }
  }

  /** Field / Frame / Focal point / Lights of a COMPOSED floor; shown only for that style. */
  private composerControls(): { rows: HTMLElement[]; sync(cfg: FloorConfig): void } {
    const m = this.model;
    const picks = (['field', 'frame', 'focal'] as const).map((key) => {
      const options = COMPOSER_CONTROLS[key] as readonly string[];
      const spec = paramSpecOf({ key: key === 'focal' ? 'focal_point' : key, kind: 'select', options, default: options[0] });
      const ctl = paramControl(spec, noDrag, (v) => m.setComposer({ [key]: options[Math.round(v)] }, `composer:${key}`));
      return { key, options, ctl };
    });
    const lights = paramControl(paramSpecOf({ key: 'lights', kind: 'switch', default: true }), noDrag, (v) => m.setComposer({ hiddenLighting: v >= 0.5 }, 'composer:lights'));
    lights.el.title = 'Hidden accent lights on a grid under the floor (mobs cannot spawn)';
    const rows = [...picks.map((p) => p.ctl.el), lights.el];
    return {
      rows,
      sync: (cfg) => {
        for (const r of rows) r.style.display = cfg.style === 'COMPOSED' ? '' : 'none';
        const c = composerOf(cfg);
        for (const p of picks) p.ctl.sync(Math.max(0, p.options.indexOf(c[p.key])), 0);
        lights.sync(c.hiddenLighting ? 1 : 0, 0);
      },
    };
  }

  private syncAll(): void {
    const m = this.model;
    this.tabCtl.sync(TABS.findIndex((t) => t.id === m.tab), 0);
    clear(this.controlHost);
    const c = this.controls.get(m.tab)!;
    this.controlHost.appendChild(c.el);
    c.sync();
    this.slotFields.forEach((f, i) => f.set(m.slotBlocks[i]));
    this.lockBtns.forEach((b, i) => {
      b.setAttribute('aria-pressed', String(m.locked[i]));
      b.classList.toggle('on', m.locked[i]);
      b.replaceChildren(icon(m.locked[i] ? 'lock' : 'unlock', 14));
    });
    this.themeSel.set(m.theme ?? '', m.slotBlocks);
    if (document.activeElement !== this.nameInput && !this.nameTouched) this.nameInput.value = `shapewright-${m.tab}`;
    this.editor.refresh();
  }
  private nameTouched = false;

  private onModel(why: 'edit' | 'paint' | 'history' | 'tab'): void {
    if (why === 'paint') return;
    if (why === 'tab') { this.fitNext = true; this.gallery.reset(); }
    this.scheduleSave();
    if (why === 'edit') this.gallery.recolor();
    this.syncAll();
    if (why === 'edit' || why === 'tab') this.editor.refit();
    this.scheduleView();
    this.onHistory();
  }

  private regenerate(): void { this.model.regenerate(); }

  private scheduleSave(): void {
    if (this.saveTimer) window.clearTimeout(this.saveTimer);
    this.saveTimer = window.setTimeout(() => { this.saveTimer = 0; lsSet(SAVE_KEY, JSON.stringify(this.model.saveState())); }, 400);
  }

  // ---------------------------------------------------------------------------------------------- palette helpers

  private suggestBlocks(): void {
    const m = this.model;
    const locked = Object.values(m.lockedSlots());
    const anchor = locked[0] ?? m.slotBlocks[1];
    if (m.locked.every(Boolean)) { toast('All five slots are locked: unlock one to suggest blocks', 'info'); return; }
    m.suggest(this.suggestMode.get(), { blocks: [anchor] }, ++this.suggestSeed);
    clear(this.imageStrip);
    toast('New blocks suggested (Ctrl+Z to undo)', 'ok', 2200);
  }

  private async paletteFromImage(file: File): Promise<void> {
    try {
      const img = await decodeImage(file);
      URL.revokeObjectURL(img.url);
      const colors = extractColors(img.rgba, img.w, img.h, 6);
      if (this.model.locked.every(Boolean)) { toast('All five slots are locked: unlock one first', 'info'); return; }
      this.model.suggest('image', { colors }, ++this.suggestSeed);
      this.imageStrip.replaceChildren(...colors.map((c) => h('span', { class: 'swatch', style: { background: hex(c) }, title: hex(c) })));
      toast('Blocks picked from the image colours', 'ok', 2400);
    } catch (e) { toast(`Could not read the image: ${(e as Error).message}`, 'error', 5000); }
  }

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
