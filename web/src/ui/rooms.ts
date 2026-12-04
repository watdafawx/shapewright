// Rooms mode: describe a room (size, style preset, a design per wall, openings, floor, ceiling, roof, blocks), see it
// live in 3D, then build a stacked building or a row of rooms, export it or open it in Tools.

import { extraStylesOf, stylesOf, themes } from '../designers';
import type { BlockGrid } from '../gen/types';
import type { Opening } from '../rooms';
import type { RoomJobResult } from '../worker/docProtocol';
import type { DocClient } from './docClient';
import { sendToGameButton } from './game';
import { clear, download, h, humanize, icon, lsGet, lsSet, safeFileName, toast } from './dom';
import { accordion, blockField, checkField, fieldRow, helpLine, numField, segField, selectField, type Field } from './form';
import { themeField } from './themePicker';
import { frameOf } from './frames';
import {
  LIMITS, OPEN, RoomsModel, buildJob, formErrors, newOpening, problems, roomStyles, wallSides, withOpenings, withPreset, withSharedBlocks, withSize,
  type BuildKind, type RoomStyle, type RoomsForm, type WallSide,
} from './roomsState';
import { SLOT_NAMES } from './designerState';
import type { Viewport } from './viewport';

export interface RoomsDeps {
  docs: DocClient;
  viewport: Viewport;
  sendToTools(grid: BlockGrid, name: string): void;
}

const SAVE_KEY = 'shapewright.rooms.v1';
const PRESET_LABEL: Record<RoomStyle, string> = { medieval: 'Medieval', gothic: 'Gothic', classical: 'Classical', timber: 'Timber frame', castle: 'Castle', modern: 'Modern' };
const SIDE_LABEL: Record<WallSide, string> = { north: 'North', east: 'East', south: 'South', west: 'West' };
const KIND_LABEL: Record<Opening['kind'], string> = { door: 'Door', window: 'Window', arch: 'Arch' };

function loadSaved(): unknown {
  const raw = lsGet(SAVE_KEY);
  if (!raw) return undefined;
  try { return JSON.parse(raw); } catch { return undefined; }
}

/** A <select> of designer styles grouped Classic / New, optionally with an extra "no wall" choice. */
function styleSelect(kind: 'floor' | 'wall' | 'ceiling', label: string, withOpen = false): { el: HTMLElement; sel: HTMLSelectElement } {
  const extra = extraStylesOf(kind) as readonly string[];
  const all = stylesOf(kind) as readonly string[];
  const group = (name: string, list: readonly string[]): HTMLOptGroupElement => h('optgroup', { label: name }, list.map((s) => h('option', { value: s }, humanize(s))));
  const sel = h('select', { class: 'input', 'aria-label': label },
    withOpen ? h('option', { value: OPEN }, 'Open (no wall)') : null,
    group('Classic', all.filter((s) => !extra.includes(s))), group('New', all.filter((s) => extra.includes(s))));
  return { el: h('div', { class: 'field' }, h('span', { class: 'plabel' }, label), sel), sel };
}

export class RoomsMode {
  readonly model: RoomsModel;
  readonly left = h('div', { class: 'mode-pane' });
  readonly right = h('div', { class: 'mode-pane' });

  private problemBox = h('div', { class: 'problems', role: 'alert', hidden: true });
  private info = h('p', { class: 'muted small' });
  private buildInfo = h('p', { class: 'muted small' });
  private nameInput = h('input', { class: 'input', type: 'text', maxlength: 60, spellcheck: 'false', 'aria-label': 'File name', value: 'shapewright-room' });
  private nameTouched = false;

  private preset = selectField<RoomStyle>('Style preset', roomStyles.map((s) => ({ value: s, label: PRESET_LABEL[s] })), 'medieval');
  private width = numField('Width (X)', { value: 13, ...LIMITS.width });
  private depth = numField('Depth (Z)', { value: 11, ...LIMITS.depth });
  private height = numField('Height', { value: 7, ...LIMITS.height });
  private thick = numField('Wall thickness', { value: 1, ...LIMITS.wallThickness });
  private seed = numField('Seed', { value: 1, min: 0, max: 99999 });
  private sameAsNorth = checkField('Same as north', false, 'All four walls use the north wall design (style and seed)');
  private wallSel = new Map<WallSide, { sel: HTMLSelectElement; seed: Field<number>; row: HTMLElement }>();
  private floorSel = styleSelect('floor', 'Floor design');
  private ceilOn = checkField('Ceiling', true);
  private ceilSel = styleSelect('ceiling', 'Ceiling design');
  private roof = checkField('Gable roof', false, 'A pitched roof on top instead of a flat top');
  private posts = checkField('Corner posts', false);
  private postBlock = blockField('Post block', 'minecraft:stripped_oak_log', { onChange: (id) => this.model.patch({ postBlock: id }) });
  private openList = h('div', { class: 'open-list' });
  private theme = themeField({
    label: 'Theme', customLabel: 'Custom blocks',
    onTheme: (id) => {
      const m = this.model;
      if (id) { const t = themes.find((x) => x.id === id); if (t) m.set(withSharedBlocks(m.form, [...t.blocks], id)); }
      else m.set(withSharedBlocks(m.form, [...m.form.slotBlocks], null));
    },
    onColors: (slotBlocks) => this.model.set(withSharedBlocks(this.model.form, slotBlocks, null)),
  });
  private slotFields: Field<string>[] = [];
  private build = segField<BuildKind>('Build', [
    { value: 'room', label: 'Room', title: 'One room' },
    { value: 'building', label: 'Building', title: 'Rooms stacked on top of each other' },
    { value: 'layout', label: 'Layout', title: 'A row of rooms that share their walls' }], 'room');
  private levels = numField('Levels', { value: 2, ...LIMITS.levels });
  private stairwell = checkField('Stairwell', true, 'Cut a stair and a hole between the levels');
  private layoutCount = numField('Rooms', { value: 2, ...LIMITS.layoutCount });
  private layoutAxis = segField<'x' | 'z'>('Row along', [{ value: 'x', label: 'X (east)' }, { value: 'z', label: 'Z (south)' }], 'x');
  private buildExtra = h('div', { class: 'stack' });
  private buttons: HTMLButtonElement[] = [];

  private viewTimer = 0;
  private saveTimer = 0;
  private active = false;
  private fitNext = true;
  private editing = false;
  private result: RoomJobResult | null = null;
  private onHistory: () => void = () => {};
  private runId = 0;

  constructor(private deps: RoomsDeps) {
    this.model = new RoomsModel(loadSaved());
    const m = this.model;

    // ---- left: form
    this.preset.onChange((p) => m.set(withPreset(m.form, p)));
    const sizeInput = (f: Field<number>, key: 'width' | 'depth' | 'height' | 'wallThickness'): void => {
      f.input.addEventListener('input', () => {
        const v = (f.input as HTMLInputElement).valueAsNumber;
        if (Number.isFinite(v)) m.set(withSize(m.form, { [key]: Math.round(v) }), `size:${key}`);
      });
    };
    sizeInput(this.width, 'width'); sizeInput(this.depth, 'depth'); sizeInput(this.height, 'height'); sizeInput(this.thick, 'wallThickness');
    const seedInput = this.seed.input as HTMLInputElement;
    seedInput.addEventListener('input', () => { const v = seedInput.valueAsNumber; if (Number.isFinite(v)) m.set({ ...m.form, seed: Math.max(0, Math.min(99999, Math.round(v))), wallSeeds: { north: v, east: v, south: v, west: v } }, 'seed'); });
    const reroll = h('button', { class: 'btn', type: 'button', title: 'New random seed for every design', onClick: () => { const v = Math.floor(Math.random() * 100000); m.set({ ...m.form, seed: v, wallSeeds: { north: v, east: v, south: v, west: v } }); } }, icon('dice', 14), h('span', null, 'Reroll seed'));

    const roomSection = h('div', { class: 'stack' }, this.preset.el, fieldRow(this.width, this.depth, this.height), fieldRow(this.thick, this.seed), reroll,
      helpLine('The size is the inside of the room in blocks. Picking a style preset sets walls, floor, ceiling, blocks and openings in one go; everything can then be changed below.'));

    this.sameAsNorth.onChange((v) => m.patch({ sameAsNorth: v }));
    const wallRows = wallSides.map((side) => {
      const s = styleSelect('wall', `${SIDE_LABEL[side]} wall`, true);
      const seed = numField('Seed', { value: 1, min: 0, max: 99999 });
      s.sel.addEventListener('change', () => m.set({ ...m.form, wallStyles: { ...m.form.wallStyles, [side]: s.sel.value } }));
      (seed.input as HTMLInputElement).addEventListener('input', () => { const v = (seed.input as HTMLInputElement).valueAsNumber; if (Number.isFinite(v)) m.set({ ...m.form, wallSeeds: { ...m.form.wallSeeds, [side]: Math.max(0, Math.min(99999, Math.round(v))) } }, `wseed:${side}`); });
      const row = h('div', { class: 'wall-row' }, s.el, seed.el);
      this.wallSel.set(side, { sel: s.sel, seed, row });
      return row;
    });
    const wallsSection = h('div', { class: 'stack' }, this.sameAsNorth.el, wallRows,
      helpLine('Each wall has its own design and seed. With "Same as north" the other walls copy the north wall. Open leaves that side without a wall.'));

    this.floorSel.sel.addEventListener('change', () => m.patch({ floorStyle: this.floorSel.sel.value }));
    this.ceilSel.sel.addEventListener('change', () => m.patch({ ceilingStyle: this.ceilSel.sel.value }));
    this.ceilOn.onChange((v) => m.patch({ ceilingOn: v }));
    this.roof.onChange((v) => m.patch({ roofGable: v }));
    this.posts.onChange((v) => m.patch({ postsOn: v }));
    const topSection = h('div', { class: 'stack' }, this.floorSel.el, this.ceilOn.el, this.ceilSel.el, this.roof.el, this.posts.el, this.postBlock.el,
      helpLine('Floor and ceiling designs are stretched to fit the room exactly. A gable roof replaces the flat top; corner posts run up each outer corner.'));

    const add = (kind: Opening['kind']): HTMLButtonElement => h('button', { class: 'btn', type: 'button', onClick: () => {
      m.set(withOpenings(m.form, [...m.form.openings, newOpening(m.form, kind, 'south')]));
      this.renderOpenings();
    } }, icon('plus', 14), h('span', null, KIND_LABEL[kind]));
    const autoBtn = h('button', { class: 'btn', type: 'button', title: 'Throw the list away and use the preset openings again', onClick: () => {
      m.set(withSize({ ...m.form, openingsAuto: true }, {})); this.renderOpenings();
    } }, icon('rotate', 14), h('span', null, 'Preset openings'));
    const openSection = h('div', { class: 'stack' }, this.openList, h('div', { class: 'btn-row' }, add('door'), add('window'), add('arch'), autoBtn),
      helpLine('Offset counts blocks along the wall from the left, seen from outside. Sill is the wall left under the hole. Frame and glass are optional blocks.'));

    this.build.onChange((v) => m.patch({ build: v }));
    this.levels.input.addEventListener('input', () => { const v = (this.levels.input as HTMLInputElement).valueAsNumber; if (Number.isFinite(v)) m.set({ ...m.form, levels: Math.round(v) }, 'levels'); });
    this.layoutCount.input.addEventListener('input', () => { const v = (this.layoutCount.input as HTMLInputElement).valueAsNumber; if (Number.isFinite(v)) m.set({ ...m.form, layoutCount: Math.round(v) }, 'count'); });
    this.stairwell.onChange((v) => m.patch({ stairwell: v }));
    this.layoutAxis.onChange((v) => m.patch({ layoutAxis: v }));
    const buildSection = h('div', { class: 'stack' }, this.build.el, this.buildExtra,
      helpLine('Room builds one room. Building stacks N copies of this room with a stairwell. Layout puts N rooms in a row that share the wall between them.'));

    this.left.append(
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Room'), h('div', { class: 'pad-x' }, this.problemBox, roomSection)),
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Design'), h('div', { class: 'pad-x' },
        accordion('rm-walls', 'Walls', 'layers', wallsSection, true),
        accordion('rm-top', 'Floor, ceiling, roof', 'grid', topSection, false),
        accordion('rm-open', 'Openings', 'door', openSection, true))),
      h('section', { class: 'section' }, h('h2', { class: 'section-title' }, 'Build'), h('div', { class: 'pad-x' }, buildSection)),
    );

    // ---- right: blocks + export
    const slots = SLOT_NAMES.map((name, i) => {
      const f = blockField(name, m.form.slotBlocks[i], { onChange: (id) => {
        const next = [...m.form.slotBlocks]; next[i] = id; m.set(withSharedBlocks(m.form, next, null));
      } });
      this.slotFields.push(f);
      return f.el;
    });
    const btn = (label: string, ic: string, fn: () => void | Promise<void>, primary = false): HTMLButtonElement => {
      const b = h('button', { class: `btn export-btn${primary ? ' primary' : ''}`, type: 'button' }, icon(ic, 14), h('span', null, label));
      b.addEventListener('click', async () => {
        b.disabled = true;
        try { await fn(); } catch (e) { toast(`Failed: ${(e as Error).message}`, 'error', 6000); }
        b.disabled = false;
      });
      this.buttons.push(b);
      return b;
    };
    this.nameInput.addEventListener('input', () => { this.nameTouched = true; });
    this.right.append(
      h('div', { class: 'pane-pad' },
        h('h3', { class: 'sub first' }, 'Blocks'),
        this.theme.el,
        h('div', { class: 'slot-list' }, slots),
        helpLine('Shared by every part of the room: Base is the backing layer; Primary, Secondary, Trim and Accent are the pattern colours. Changing them replaces the preset\'s own floor and ceiling blocks.'),
        h('h3', { class: 'sub' }, 'Result'),
        this.buildInfo,
        h('h3', { class: 'sub' }, 'Export'),
        h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'File name'), this.nameInput),
        h('div', { class: 'btn-grid' }, btn('Structure .nbt', 'download', () => this.exportAs('nbt'), true), btn('Litematic', 'download', () => this.exportAs('litematic'))),
        sendToGameButton(async () => {
          const grid = await this.currentGrid();
          if (!grid) return null;
          if (grid.voxels.length === 0) { toast('Nothing to send: the room is empty', 'info'); return null; }
          const name = safeFileName(this.nameInput.value || 'shapewright-room');
          return { name, bytes: (await this.deps.docs.export(grid, 'nbt', name)).bytes };
        }),
        btn('Open in Tools', 'arrowRight', () => this.send()),
        this.info,
        helpLine('The room is built exactly as shown, including doors and windows. Open in Tools to rotate it, replace blocks or smooth it with slabs and stairs.')),
    );

    m.subscribe(() => this.onModel());
    this.syncAll(true);
  }

  // ---------------------------------------------------------------------------------------------- sync

  private onModel(): void {
    this.syncAll(!this.editing);
    this.scheduleSave();
    this.scheduleBuild();
    this.onHistory();
  }

  /** Put the form values into the widgets (the focused one is left alone while the user types in it). */
  private syncAll(rebuildList: boolean): void {
    const f = this.model.form;
    const setNum = (fld: Field<number>, v: number): void => { if (document.activeElement !== fld.input) fld.set(v); };
    this.preset.set(f.preset);
    setNum(this.width, f.width); setNum(this.depth, f.depth); setNum(this.height, f.height); setNum(this.thick, f.wallThickness); setNum(this.seed, f.seed);
    this.sameAsNorth.set(f.sameAsNorth);
    for (const side of wallSides) {
      const w = this.wallSel.get(side)!;
      const src = f.sameAsNorth ? 'north' : side;
      w.sel.value = f.wallStyles[src];
      setNum(w.seed, f.wallSeeds[src]);
      const off = f.sameAsNorth && side !== 'north';
      (w.sel as HTMLSelectElement).disabled = off;
      (w.seed.input as HTMLInputElement).disabled = off;
      w.row.classList.toggle('dim', off);
    }
    this.floorSel.sel.value = f.floorStyle;
    this.ceilOn.set(f.ceilingOn);
    this.ceilSel.sel.value = f.ceilingStyle;
    this.ceilSel.sel.disabled = !f.ceilingOn;
    this.roof.set(f.roofGable);
    this.posts.set(f.postsOn);
    this.postBlock.set(f.postBlock);
    (this.postBlock.button as HTMLButtonElement).disabled = !f.postsOn;
    this.theme.set(f.themeId ?? '', f.slotBlocks);
    this.slotFields.forEach((s, i) => s.set(f.slotBlocks[i]));
    this.build.set(f.build);
    setNum(this.levels, f.levels); setNum(this.layoutCount, f.layoutCount);
    this.stairwell.set(f.stairwell);
    this.layoutAxis.set(f.layoutAxis);
    clear(this.buildExtra);
    if (f.build === 'building') this.buildExtra.append(fieldRow(this.levels), this.stairwell.el);
    else if (f.build === 'layout') this.buildExtra.append(fieldRow(this.layoutCount), this.layoutAxis.el);
    if (!this.nameTouched && document.activeElement !== this.nameInput) this.nameInput.value = `shapewright-${f.build === 'room' ? 'room' : f.build}`;
    if (rebuildList) this.renderOpenings();
    this.showProblems();
  }

  private showProblems(): string[] {
    const p = problems(this.model.form);
    this.problemBox.hidden = p.length === 0;
    clear(this.problemBox);
    if (p.length) this.problemBox.append(h('strong', null, 'Fix these to build the room:'), h('ul', null, p.map((x) => h('li', null, x))));
    return p;
  }

  // ---------------------------------------------------------------------------------------------- openings editor

  private renderOpenings(): void {
    const m = this.model;
    clear(this.openList);
    const list = m.form.openings;
    if (list.length === 0) { this.openList.append(h('p', { class: 'muted small' }, 'No openings: the room is closed. Add a door or a window.')); return; }
    list.forEach((o, i) => {
      const upd = (patch: Partial<Opening>, key?: string): void => {
        const next = m.form.openings.map((x, j) => (j === i ? ({ ...x, ...patch } as Opening) : x));
        this.editing = true;
        m.set(withOpenings(m.form, next), key ? `o${i}:${key}` : undefined);
        this.editing = false;
      };
      const wall = h('select', { class: 'input', 'aria-label': `Opening ${i + 1} wall` }, wallSides.map((s) => h('option', { value: s }, SIDE_LABEL[s])));
      wall.value = o.wall;
      wall.addEventListener('change', () => upd({ wall: wall.value as WallSide }));
      const kind = h('select', { class: 'input', 'aria-label': `Opening ${i + 1} kind` }, (['door', 'window', 'arch'] as const).map((k) => h('option', { value: k }, KIND_LABEL[k])));
      kind.value = o.kind;
      kind.addEventListener('change', () => { upd({ kind: kind.value as Opening['kind'] }); this.renderOpenings(); });
      const num = (label: string, value: number, min: number, max: number, set: (v: number) => void, key: string): Field<number> => {
        const f = numField(label, { value, min, max });
        (f.input as HTMLInputElement).addEventListener('input', () => { const v = (f.input as HTMLInputElement).valueAsNumber; if (Number.isFinite(v)) set(Math.round(v)); });
        void key;
        return f;
      };
      const center = checkField('Centre', o.offset === 'center');
      const offset = num('Offset', typeof o.offset === 'number' ? o.offset : 0, 0, 160, (v) => upd({ offset: v }, 'offset'), 'offset');
      (offset.input as HTMLInputElement).disabled = o.offset === 'center';
      center.onChange((v) => { upd({ offset: v ? 'center' : 0 }); this.renderOpenings(); });
      const width = num('Width', o.width, 1, 160, (v) => upd({ width: v }, 'width'), 'width');
      const height = num('Height', o.height, 1, 96, (v) => upd({ height: v }, 'height'), 'height');
      const sill = num('Sill', o.sill ?? (o.kind === 'window' ? 2 : 0), 0, 96, (v) => upd({ sill: v }, 'sill'), 'sill');
      const frame = blockField('Frame', o.frame ?? '', { empty: 'None', onChange: (id) => upd({ frame: id || undefined }) });
      const glass = blockField('Glass', o.glass ?? '', { empty: 'Default', onChange: (id) => upd({ glass: id || undefined }) });
      const del = h('button', { class: 'btn icon', type: 'button', title: 'Remove this opening', 'aria-label': `Remove opening ${i + 1}`, onClick: () => {
        m.set(withOpenings(m.form, m.form.openings.filter((_, j) => j !== i)));
        this.renderOpenings();
      } }, icon('trash', 14));
      this.openList.append(h('div', { class: 'open-row', dataset: { index: String(i) } },
        h('div', { class: 'open-head' }, h('span', { class: 'open-n' }, `${i + 1}`), wall, kind, del),
        fieldRow(center, offset), fieldRow(width, height, sill), fieldRow(frame, glass)));
    });
  }

  // ---------------------------------------------------------------------------------------------- build + view

  private scheduleSave(): void {
    if (this.saveTimer) window.clearTimeout(this.saveTimer);
    this.saveTimer = window.setTimeout(() => { this.saveTimer = 0; lsSet(SAVE_KEY, JSON.stringify(this.model.form)); }, 400);
  }

  scheduleBuild(): void {
    if (this.viewTimer) window.clearTimeout(this.viewTimer);
    this.viewTimer = window.setTimeout(() => { this.viewTimer = 0; void this.compose(); }, 90);
  }

  private async compose(): Promise<void> {
    if (!this.active) return;
    const f = this.model.form;
    if (formErrors(f).length || this.showProblems().length) { this.buildInfo.textContent = 'Not built: fix the problems on the left.'; return; }
    const id = ++this.runId;
    try {
      const r = await this.deps.docs.run({ k: 'room', build: buildJob(f), view: true }, 'room');
      if (!r || id !== this.runId || !this.active) return;
      this.result = r;
      this.buildInfo.textContent = `${r.message}`;
      if (r.view) {
        this.deps.viewport.show(frameOf(r.view));
        if (this.fitNext) { this.fitNext = false; this.deps.viewport.view.fitToContent(); }
      }
    } catch (e) {
      this.result = null;
      this.problemBox.hidden = false;
      clear(this.problemBox);
      this.problemBox.append(h('strong', null, 'Could not build:'), h('p', null, (e as Error).message));
      this.buildInfo.textContent = 'Not built.';
    }
  }

  // ---------------------------------------------------------------------------------------------- actions

  /** The grid of the current form (fresh build when the view is stale or off). */
  private async currentGrid(): Promise<BlockGrid | null> {
    const f = this.model.form;
    const p = problems(f);
    if (p.length) { toast(`Fix the problems first: ${p[0]}`, 'error', 5000); return null; }
    const r = await this.deps.docs.run({ k: 'room', build: buildJob(f), view: false }, 'room-export');
    return r?.grid ?? null;
  }

  private async exportAs(format: 'nbt' | 'litematic'): Promise<void> {
    const grid = await this.currentGrid();
    if (!grid) return;
    if (grid.voxels.length === 0) { toast('Nothing to export: the room is empty', 'info'); return; }
    const name = safeFileName(this.nameInput.value || 'shapewright-room');
    const t0 = performance.now();
    const r = await this.deps.docs.export(grid, format, name);
    download(`${name}.${format}`, r.bytes as Uint8Array<ArrayBuffer>);
    this.info.textContent = `Last export: ${r.blocks.toLocaleString()} blocks, ${r.size.join(' × ')}, ${(r.bytes.length / 1024).toFixed(0)} KB in ${Math.round(performance.now() - t0)} ms.`;
    toast(`${format === 'nbt' ? 'Structure' : 'Litematic'} saved (${r.blocks.toLocaleString()} blocks)`, 'ok');
  }

  private async send(): Promise<void> {
    const grid = await this.currentGrid();
    if (!grid) return;
    if (grid.voxels.length === 0) { toast('Nothing to send: the room is empty', 'info'); return; }
    this.deps.sendToTools(grid, safeFileName(this.nameInput.value || 'shapewright-room'));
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
    this.syncAll(true);
    void this.compose();
  }
  deactivate(): void { this.active = false; }
}
