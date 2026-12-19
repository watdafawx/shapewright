// Designer state: the three generator configs, the five slot blocks, painting on the slot grid and undo/redo.
// No DOM. Generation is synchronous (every style takes under 5 ms even at the largest size).

import type { BlockGrid, ParamSpec } from '../gen/types';
import {
  ACCENT, EMPTY, WEAR, ceilingStyles, composerOf, defaultConfig, designedToGrid, extraStylesOf, fieldStyles, floorOutlines, floorStyles, focalStyles, frameStyles,
  generateCeiling, generateFloor, generateWall, paint, suggestSlotBlocks, themes, wallStyles,
  type CeilingConfig, type ComposerConfig, type Designed, type FloorConfig, type PaintSymmetry, type SuggestMode, type SuggestSource, type WallConfig,
} from '../designers';
import { blocks } from '../palette';
import type { DesignerConfigs, DesignerKind } from '../worker/docProtocol';

export type DesignerTab = DesignerKind;
export const TABS: { id: DesignerTab; label: string }[] = [{ id: 'floor', label: 'Floor' }, { id: 'wall', label: 'Wall' }, { id: 'ceiling', label: 'Ceiling' }];
export const SLOT_NAMES = ['Base', 'Primary', 'Secondary', 'Trim', 'Accent'] as const;
/** Grid value 5: the worn base of a composed floor. It is not a palette slot: its block is a look-alike of the Base block. */
export const WEAR_NAME = 'Worn base';
/** Name of any grid value (-1 empty, 0..4 the slots, 5 worn base). */
export const slotName = (v: number): string => v === EMPTY ? 'Empty' : v === WEAR ? WEAR_NAME : SLOT_NAMES[v] ?? `Slot ${v}`;
export type PaintTool = 'brush' | 'fill' | 'eraser' | 'eyedropper';
export type MirrorMode = 'none' | 'x' | 'quad' | 'full';
export const MIRRORS: { id: MirrorMode; label: string; title: string }[] = [
  { id: 'none', label: 'Off', title: 'Paint one cell at a time' },
  { id: 'x', label: '2×', title: 'Mirror left / right' },
  { id: 'quad', label: '4×', title: 'Mirror left / right and top / bottom' },
  { id: 'full', label: '8×', title: 'Mirror four ways and across the diagonals (square grids)' },
];

export function mirrorToPaint(m: MirrorMode): PaintSymmetry {
  return m === 'none' ? 'NONE' : m === 'x' ? 2 : m === 'quad' ? 4 : 8;
}

// ------------------------------------------------------------------------------------------------ configs + controls

export interface ControlSpec {
  key: string;
  kind: 'select' | 'range' | 'switch';
  options?: readonly string[];
  min?: number; max?: number; step?: number;
  default: number | string | boolean;
  hint?: string;
}

/** Slider range wide enough for every style; the style decides what is really allowed (see sizeLimits). */
const size = (key: string, def: number, hint = 'Classic styles: 5 to 81 (wall bays 5 to 35), any size, even or odd. New styles: 5 to 129'): ControlSpec => ({ key, kind: 'range', min: 5, max: 129, step: 1, default: def, hint });

export interface SizeLimit { min: number; max: number; odd: boolean }
const CLASSIC_LIMITS: Record<DesignerTab, Record<string, SizeLimit>> = {
  // The Java Config limits: any parity (an even side has its center between two blocks)
  floor: { width: { min: 5, max: 81, odd: false }, depth: { min: 5, max: 81, odd: false } },
  wall: { width: { min: 5, max: 35, odd: false }, height: { min: 7, max: 35, odd: false } },
  ceiling: { width: { min: 5, max: 81, odd: false }, depth: { min: 5, max: 81, odd: false } },
};
/** The size limit of a control for a style (classic = Java ports, new = web styles), or null for non-size controls. */
export function sizeLimits(tab: DesignerTab, key: string, style?: string): SizeLimit | null {
  const classic = CLASSIC_LIMITS[tab][key];
  if (!classic) return null;
  return style && isNewStyle(tab, style) ? { min: 5, max: 129, odd: false } : classic;
}
export function isNewStyle(tab: DesignerTab, style: string): boolean { return (extraStylesOf(tab) as readonly string[]).includes(style); }

/** The controls of a COMPOSED floor's layers (FloorConfig.composer): not in CONTROLS, they edit a nested object. */
export const COMPOSER_CONTROLS = {
  field: fieldStyles, frame: frameStyles, focal: focalStyles,
} as const;
/** True when a floor style ignores the outline and symmetry controls (a composed floor is the full room rectangle). */
export const hasNoOutline = (style: string): boolean => style === 'COMPOSED';

export const CONTROLS: Record<DesignerTab, ControlSpec[]> = {
  floor: [
    { key: 'style', kind: 'select', options: floorStyles, default: 'MANDALA' },
    { key: 'outline', kind: 'select', options: floorOutlines, default: 'CIRCLE' },
    size('width', 31), size('depth', 31),
    { key: 'symmetry', kind: 'range', min: 4, max: 12, step: 1, default: 8 },
    { key: 'complexity', kind: 'range', min: 1, max: 5, step: 1, default: 3 },
    { key: 'seed', kind: 'range', min: 0, max: 99999, step: 1, default: 1 },
    { key: 'border', kind: 'switch', default: true },
    { key: 'relief', kind: 'switch', default: false, hint: 'Primary and trim blocks get a second block on top' },
  ],
  wall: [
    { key: 'style', kind: 'select', options: wallStyles, default: 'MEDIEVAL_BAY' },
    size('width', 17), { key: 'height', kind: 'range', min: 5, max: 129, step: 1, default: 17 },
    { key: 'bays', kind: 'range', min: 1, max: 5, step: 1, default: 3 },
    { key: 'depthLayers', kind: 'range', min: 1, max: 3, step: 1, default: 2, hint: 'Relief depth in blocks' },
    { key: 'seed', kind: 'range', min: 0, max: 99999, step: 1, default: 1 },
    { key: 'openWindow', kind: 'switch', default: true },
    { key: 'battlements', kind: 'switch', default: false },
    { key: 'doorway', kind: 'switch', default: false },
  ],
  ceiling: [
    { key: 'style', kind: 'select', options: ceilingStyles, default: 'COFFERED' },
    size('width', 31), size('depth', 31),
    { key: 'complexity', kind: 'range', min: 1, max: 5, step: 1, default: 3 },
    { key: 'depthLayers', kind: 'range', min: 1, max: 3, step: 1, default: 2, hint: 'Relief depth in blocks' },
    { key: 'seed', kind: 'range', min: 0, max: 99999, step: 1, default: 1 },
    { key: 'border', kind: 'switch', default: true },
  ],
};

/** A ParamSpec for the shared slider / select / switch controls. */
export function paramSpecOf(c: ControlSpec): ParamSpec {
  if (c.kind === 'switch') return { key: c.key, default: c.default ? 1 : 0, min: 0, max: 1, scales: false, integer: true, step: 1, options: ['off', 'on'] };
  if (c.kind === 'select') {
    const i = Math.max(0, (c.options ?? []).indexOf(String(c.default)));
    return { key: c.key, default: i, min: 0, max: (c.options?.length ?? 1) - 1, scales: false, integer: true, step: 1, options: [...(c.options ?? [])] };
  }
  return { key: c.key, default: Number(c.default), min: c.min ?? 0, max: c.max ?? 1, scales: false, integer: true, step: c.step ?? 1, options: [] };
}

export function defaultConfigs(): DesignerConfigs {
  const build = <T>(tab: DesignerTab): T => Object.fromEntries(CONTROLS[tab].map((c) => [c.key, c.default])) as T;
  return { floor: build<FloorConfig>('floor'), wall: build<WallConfig>('wall'), ceiling: build<CeilingConfig>('ceiling') };
}

/** Clamp a control value to its range (sizes follow the style's limits). */
export function coerceValue(tab: DesignerTab, key: string, v: number | string | boolean, style?: string): number | string | boolean {
  const c = CONTROLS[tab].find((x) => x.key === key);
  if (!c) return v;
  if (c.kind === 'switch') return !!v;
  if (c.kind === 'select') return (c.options ?? []).includes(String(v)) ? String(v) : c.default;
  let n = Math.round(Number(v));
  if (!Number.isFinite(n)) n = Number(c.default);
  const lim = sizeLimits(tab, key, style);
  if (lim) { if (lim.odd) n |= 1; return Math.max(lim.min, Math.min(lim.max, n)); }
  return Math.max(c.min ?? n, Math.min(c.max ?? n, n));
}

export function generateDesign(tab: DesignerTab, cfgs: DesignerConfigs): Designed {
  if (tab === 'floor') return generateFloor(cfgs.floor);
  if (tab === 'wall') return generateWall(cfgs.wall);
  return generateCeiling(cfgs.ceiling);
}

export function randomSeed(): number { return Math.floor(Math.random() * 100000); }

/** A saved composer object checked field by field (anything unknown falls back like Java's constructor); null when absent or not an object. */
export function loadComposer(raw: unknown): ComposerConfig | null {
  const o = raw as Partial<Record<keyof ComposerConfig, unknown>> | null | undefined;
  if (!o || typeof o !== 'object') return null;
  return composerOf({ seed: 0, composer: {
    field: fieldStyles.find((v) => v === o.field) ?? 'PLAIN', frame: frameStyles.find((v) => v === o.frame) ?? 'NONE',
    focal: focalStyles.find((v) => v === o.focal) ?? 'NONE', hiddenLighting: o.hiddenLighting !== false,
    lightSpacing: typeof o.lightSpacing === 'number' && Number.isFinite(o.lightSpacing) ? o.lightSpacing : 0,
  } });
}

// ------------------------------------------------------------------------------------------------ fill

/** Cells 4-connected to (x, y) that hold the same slot as it does. */
export function floodSlots(d: Designed, x: number, y: number): number[] {
  if (x < 0 || y < 0 || x >= d.width || y >= d.height) return [];
  const target = d.slots[y * d.width + x];
  const seen = new Uint8Array(d.slots.length);
  const out: number[] = [];
  const stack = [y * d.width + x];
  seen[stack[0]] = 1;
  while (stack.length) {
    const i = stack.pop()!;
    out.push(i);
    const cx = i % d.width, cy = (i - cx) / d.width;
    const nb = [cx > 0 ? i - 1 : -1, cx < d.width - 1 ? i + 1 : -1, cy > 0 ? i - d.width : -1, cy < d.height - 1 ? i + d.width : -1];
    for (const n of nb) if (n >= 0 && !seen[n] && d.slots[n] === target) { seen[n] = 1; stack.push(n); }
  }
  return out;
}

// ------------------------------------------------------------------------------------------------ model

/** What a new designer opens with, as in the mod. Looked up by id: the theme list itself is never reordered. */
const START_THEME = themes.find((t) => t.id === 'gothic_cathedral') ?? themes[0];

export interface SavedDesigner { v: 1; tab: DesignerTab; cfgs: DesignerConfigs; slotBlocks: string[]; theme: string | null; locked: boolean[] }

interface DesignSnap { d: Designed; slots: Int8Array }
export interface Snapshot {
  tab: DesignerTab;
  cfgs: DesignerConfigs;
  slotBlocks: string[];
  theme: string | null;
  designs: Partial<Record<DesignerTab, DesignSnap>>;
}

const HISTORY_LIMIT = 100;
const COALESCE_MS = 700;

export class DesignerModel {
  tab: DesignerTab = 'floor';
  cfgs: DesignerConfigs = defaultConfigs();
  slotBlocks: string[] = [...START_THEME.blocks];
  theme: string | null = START_THEME.id;
  /** slots the suggesters must keep (not part of undo) */
  locked: boolean[] = [false, false, false, false, false];
  designs: Partial<Record<DesignerTab, Designed>> = {};
  private undoStack: Snapshot[] = [];
  private redoStack: Snapshot[] = [];
  private listeners = new Set<(why: 'edit' | 'paint' | 'history' | 'tab') => void>();
  private lastKey = '';
  private lastTime = 0;
  private stroke: Snapshot | null = null;

  constructor(saved?: unknown) {
    if (saved) this.loadState(saved);
    this.designs[this.tab] = generateDesign(this.tab, this.cfgs);
  }

  // -------------------------------------------------------------------------------------------- persistence

  /** The form state worth keeping across reloads (settings and blocks; painting is not kept). */
  saveState(): SavedDesigner {
    return { v: 1, tab: this.tab, cfgs: JSON.parse(JSON.stringify(this.cfgs)) as DesignerConfigs, slotBlocks: [...this.slotBlocks], theme: this.theme, locked: [...this.locked] };
  }

  /** Load saved state, ignoring anything that does not look right. */
  loadState(raw: unknown): void {
    const o = raw as Partial<SavedDesigner> | null;
    if (!o || typeof o !== 'object' || o.v !== 1) return;
    if (o.tab === 'floor' || o.tab === 'wall' || o.tab === 'ceiling') this.tab = o.tab;
    for (const tab of TABS.map((t) => t.id)) {
      const src = (o.cfgs as Record<string, unknown> | undefined)?.[tab] as Record<string, unknown> | undefined;
      if (!src || typeof src !== 'object') continue;
      const cfg = this.cfgs[tab] as unknown as Record<string, unknown>;
      const style = typeof src.style === 'string' ? src.style : String(cfg.style);
      for (const c of CONTROLS[tab]) {
        const v = src[c.key];
        if (v === undefined || (typeof v !== 'number' && typeof v !== 'string' && typeof v !== 'boolean')) continue;
        cfg[c.key] = coerceValue(tab, c.key, v, style);
      }
      if (tab === 'floor') { const c = loadComposer(src.composer); if (c) cfg.composer = c; else delete cfg.composer; }
    }
    if (Array.isArray(o.slotBlocks) && o.slotBlocks.length === 5 && o.slotBlocks.every((s) => typeof s === 'string' && /^[\w.-]+:[\w./-]+(\[[\w=,.-]+\])?$/.test(s))) this.slotBlocks = [...o.slotBlocks];
    this.theme = typeof o.theme === 'string' && themes.some((t) => t.id === o.theme) ? o.theme : o.theme === null ? null : this.theme;
    if (Array.isArray(o.locked) && o.locked.length === 5) this.locked = o.locked.map(Boolean);
  }

  subscribe(fn: (why: 'edit' | 'paint' | 'history' | 'tab') => void): () => void { this.listeners.add(fn); return () => this.listeners.delete(fn); }
  private emit(why: 'edit' | 'paint' | 'history' | 'tab'): void { for (const l of this.listeners) l(why); }

  get design(): Designed { return (this.designs[this.tab] ??= generateDesign(this.tab, this.cfgs)); }
  get canUndo(): boolean { return this.undoStack.length > 0; }
  get canRedo(): boolean { return this.redoStack.length > 0; }

  grid(): BlockGrid { return designedToGrid(this.design, this.slotBlocks); }

  // -------------------------------------------------------------------------------------------- history

  private snapshot(): Snapshot {
    const designs: Snapshot['designs'] = {};
    for (const k of Object.keys(this.designs) as DesignerTab[]) { const d = this.designs[k]; if (d) designs[k] = { d, slots: d.slots.slice() }; }
    return { tab: this.tab, cfgs: JSON.parse(JSON.stringify(this.cfgs)) as DesignerConfigs, slotBlocks: [...this.slotBlocks], theme: this.theme, designs };
  }

  private restore(s: Snapshot): void {
    this.tab = s.tab;
    this.cfgs = JSON.parse(JSON.stringify(s.cfgs)) as DesignerConfigs;
    this.slotBlocks = [...s.slotBlocks];
    this.theme = s.theme;
    this.designs = {};
    for (const k of Object.keys(s.designs) as DesignerTab[]) {
      const e = s.designs[k];
      if (e) { e.d.slots.set(e.slots); this.designs[k] = e.d; }
    }
    this.design; // make sure the active tab has a design
  }

  private record(key?: string): void {
    const now = Date.now();
    const coalesce = key !== undefined && key === this.lastKey && now - this.lastTime < COALESCE_MS && this.undoStack.length > 0;
    if (!coalesce) {
      this.undoStack.push(this.snapshot());
      if (this.undoStack.length > HISTORY_LIMIT) this.undoStack.shift();
    }
    this.redoStack.length = 0;
    this.lastKey = key ?? '';
    this.lastTime = now;
  }

  undo(): boolean {
    const prev = this.undoStack.pop();
    if (!prev) return false;
    this.redoStack.push(this.snapshot());
    this.restore(prev);
    this.lastKey = '';
    this.emit('history');
    return true;
  }

  redo(): boolean {
    const next = this.redoStack.pop();
    if (!next) return false;
    this.undoStack.push(this.snapshot());
    this.restore(next);
    this.lastKey = '';
    this.emit('history');
    return true;
  }

  // -------------------------------------------------------------------------------------------- edits

  setTab(tab: DesignerTab): void {
    if (tab === this.tab) return;
    this.tab = tab;
    this.design;
    this.emit('tab');
  }

  /** Change settings of the active tab and regenerate it (painting on it is lost; undo brings it back). */
  setConfig(patch: Record<string, number | string | boolean>, key?: string): void {
    const cfg = this.cfgs[this.tab] as unknown as Record<string, unknown>;
    const style = String(patch.style ?? cfg.style);
    patch = Object.fromEntries(Object.entries(patch).map(([k, v]) => [k, coerceValue(this.tab, k, v, style)]));
    const same = Object.entries(patch).every(([k, v]) => cfg[k] === v);
    if (same) return;
    this.record(key ?? `cfg:${Object.keys(patch).join(',')}`);
    Object.assign(cfg, patch);
    this.designs[this.tab] = generateDesign(this.tab, this.cfgs);
    this.emit('edit');
  }

  /**
   * Change one or more layers of a COMPOSED floor and regenerate it (painting on it is lost; undo brings it back). Layers
   * the floor has not got yet start from what the seed gives (what Java does without picked layers).
   */
  setComposer(patch: Partial<ComposerConfig>, key?: string): void {
    const cfg = this.cfgs.floor;
    const next = composerOf({ ...cfg, composer: { ...composerOf(cfg), ...patch } });
    const prev = composerOf(cfg);
    if (cfg.composer && (Object.keys(next) as (keyof ComposerConfig)[]).every((k) => next[k] === prev[k])) return;
    this.record(key ?? `composer:${Object.keys(patch).join(',')}`);
    cfg.composer = next;
    if (this.tab === 'floor') this.designs.floor = generateDesign('floor', this.cfgs);
    else delete this.designs.floor;
    this.emit('edit');
  }

  /** Switch the style and take that style's own starting size, outline and toggles (the seed stays). */
  setStyle(style: string): void {
    const d = defaultConfig(this.tab, style) as unknown as Record<string, number | string | boolean | ComposerConfig | null>;
    const { seed: _seed, composer, ...patch } = d;
    void _seed;
    this.setConfig(patch as Record<string, number | string | boolean>, 'style');
    // A composed floor starts with the Java defaults (other styles do not use the layers); the undo step above is from before
    const cfg = this.cfgs.floor;
    if (this.tab === 'floor' && composer && !cfg.composer) {
      cfg.composer = { ...(composer as ComposerConfig) };
      this.designs.floor = generateDesign('floor', this.cfgs);
      this.emit('edit');
    }
  }

  /** Replace the active design with a derived one (tiled, fitted, cropped...). One undo step. */
  setDesign(d: Designed): void {
    this.record();
    this.designs[this.tab] = d;
    this.emit('edit');
  }

  /** Generate the active design again from its settings (painting is lost; undo brings it back). */
  regenerate(): void {
    this.record();
    this.designs[this.tab] = generateDesign(this.tab, this.cfgs);
    this.emit('edit');
  }

  setSlotBlock(i: number, id: string): void {
    if (i < 0 || i > ACCENT || this.slotBlocks[i] === id) return;
    this.record();
    this.slotBlocks[i] = id;
    this.theme = null;
    this.emit('edit');
  }

  /** Set all five slot blocks at once (one undo step). */
  setSlotBlocks(next: readonly string[]): void {
    if (next.length !== 5 || next.every((b, i) => b === this.slotBlocks[i])) return;
    this.record();
    this.slotBlocks = [...next];
    this.theme = null;
    this.emit('edit');
  }

  toggleLock(i: number): void {
    if (i < 0 || i > ACCENT) return;
    this.locked[i] = !this.locked[i];
    this.emit('history'); // UI refresh only
  }

  lockedSlots(): Record<number, string> {
    const out: Record<number, string> = {};
    this.locked.forEach((l, i) => { if (l && this.slotBlocks[i]) out[i] = this.slotBlocks[i]; });
    return out;
  }

  /** Pick new slot blocks for a colour source with the chosen mode, keeping locked slots. Returns the new blocks. */
  suggest(mode: SuggestMode, source: SuggestSource, seed = 0): string[] {
    const next = suggestSlotBlocks(source, blocks, { mode, lockedSlots: this.lockedSlots(), seed });
    this.setSlotBlocks(next);
    return [...next];
  }

  applyTheme(id: string): boolean {
    const t = themes.find((x) => x.id === id);
    if (!t) return false;
    this.record();
    this.slotBlocks = [...t.blocks];
    this.theme = t.id;
    this.emit('edit');
    return true;
  }

  // -------------------------------------------------------------------------------------------- painting

  beginStroke(): void { this.stroke = this.snapshot(); }

  /** Paint a brush dab (slot -1 erases). */
  dab(x: number, y: number, slot: number, size: number, mirror: MirrorMode): void {
    paint(this.design, x, y, slot, size, mirrorToPaint(mirror));
    this.emit('paint');
  }

  /** Flood fill the region under (x, y) with `slot`. */
  fill(x: number, y: number, slot: number, mirror: MirrorMode): number {
    const d = this.design;
    const region = floodSlots(d, x, y);
    if (region.length === 0 || d.slots[region[0]] === slot) return 0;
    for (const i of region) { const cx = i % d.width; paint(d, cx, (i - cx) / d.width, slot, 1, mirrorToPaint(mirror)); }
    this.emit('paint');
    return region.length;
  }

  /** Slot at a cell, or null outside the grid. */
  slotAt(x: number, y: number): number | null {
    const d = this.design;
    return x < 0 || y < 0 || x >= d.width || y >= d.height ? null : d.slots[y * d.width + x];
  }

  /** Close a stroke: it becomes one undo step when it changed anything. */
  endStroke(): boolean {
    const s = this.stroke;
    this.stroke = null;
    if (!s) return false;
    const e = s.designs[this.tab];
    const d = this.design;
    if (e && e.d === d) {
      let changed = false;
      for (let i = 0; i < d.slots.length; i++) if (d.slots[i] !== e.slots[i]) { changed = true; break; }
      if (!changed) return false;
    }
    this.undoStack.push(s);
    if (this.undoStack.length > HISTORY_LIMIT) this.undoStack.shift();
    this.redoStack.length = 0;
    this.lastKey = '';
    this.emit('history');
    return true;
  }

  /** How many cells hold each value: [empty, Base, Primary, Secondary, Trim, Accent, worn base]. */
  slotCounts(): number[] {
    const out = new Array<number>(7).fill(0);
    for (const v of this.design.slots) out[v === EMPTY ? 0 : v + 1]++;
    return out;
  }
}
