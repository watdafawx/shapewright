// Designer state: the three generator configs, the five slot blocks, painting on the slot grid and undo/redo.
// No DOM. Generation is synchronous (every style takes under 5 ms even at the largest size).

import type { BlockGrid, ParamSpec } from '../gen/types';
import {
  ACCENT, EMPTY, ceilingStyles, designedToGrid, floorOutlines, floorStyles, generateCeiling, generateFloor, generateWall, paint, themes, wallStyles,
  type CeilingConfig, type Designed, type FloorConfig, type PaintSymmetry, type WallConfig,
} from '../designers';
import type { DesignerConfigs, DesignerKind } from '../worker/docProtocol';

export type DesignerTab = DesignerKind;
export const TABS: { id: DesignerTab; label: string }[] = [{ id: 'floor', label: 'Floor' }, { id: 'wall', label: 'Wall' }, { id: 'ceiling', label: 'Ceiling' }];
export const SLOT_NAMES = ['Base', 'Primary', 'Secondary', 'Trim', 'Accent'] as const;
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

const size = (key: string, min: number, max: number, def: number): ControlSpec => ({ key, kind: 'range', min, max, step: 2, default: def, hint: 'Odd sizes only' });

export const CONTROLS: Record<DesignerTab, ControlSpec[]> = {
  floor: [
    { key: 'style', kind: 'select', options: floorStyles, default: 'MANDALA' },
    { key: 'outline', kind: 'select', options: floorOutlines, default: 'CIRCLE' },
    size('width', 11, 81, 31), size('depth', 11, 81, 31),
    { key: 'symmetry', kind: 'range', min: 4, max: 12, step: 1, default: 8 },
    { key: 'complexity', kind: 'range', min: 1, max: 5, step: 1, default: 3 },
    { key: 'seed', kind: 'range', min: 0, max: 99999, step: 1, default: 1 },
    { key: 'border', kind: 'switch', default: true },
    { key: 'relief', kind: 'switch', default: false, hint: 'Primary and trim blocks get a second block on top' },
  ],
  wall: [
    { key: 'style', kind: 'select', options: wallStyles, default: 'MEDIEVAL_BAY' },
    size('width', 7, 35, 17), { key: 'height', kind: 'range', min: 7, max: 35, step: 1, default: 17 },
    { key: 'bays', kind: 'range', min: 1, max: 5, step: 1, default: 3 },
    { key: 'depthLayers', kind: 'range', min: 1, max: 3, step: 1, default: 2, hint: 'Relief depth in blocks' },
    { key: 'seed', kind: 'range', min: 0, max: 99999, step: 1, default: 1 },
    { key: 'openWindow', kind: 'switch', default: true },
    { key: 'battlements', kind: 'switch', default: false },
    { key: 'doorway', kind: 'switch', default: false },
  ],
  ceiling: [
    { key: 'style', kind: 'select', options: ceilingStyles, default: 'COFFERED' },
    size('width', 11, 61, 31), size('depth', 11, 61, 31),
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

/** Clamp a control value to its range (sizes stay odd). */
export function coerceValue(tab: DesignerTab, key: string, v: number | string | boolean): number | string | boolean {
  const c = CONTROLS[tab].find((x) => x.key === key);
  if (!c) return v;
  if (c.kind === 'switch') return !!v;
  if (c.kind === 'select') return (c.options ?? []).includes(String(v)) ? String(v) : c.default;
  let n = Math.round(Number(v));
  if (!Number.isFinite(n)) n = Number(c.default);
  if (c.step === 2) n |= 1;
  return Math.max(c.min ?? n, Math.min(c.max ?? n, n));
}

export function generateDesign(tab: DesignerTab, cfgs: DesignerConfigs): Designed {
  if (tab === 'floor') return generateFloor(cfgs.floor);
  if (tab === 'wall') return generateWall(cfgs.wall);
  return generateCeiling(cfgs.ceiling);
}

export function randomSeed(): number { return Math.floor(Math.random() * 100000); }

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
  slotBlocks: string[] = [...themes[0].blocks];
  theme: string | null = themes[0].id;
  designs: Partial<Record<DesignerTab, Designed>> = {};
  private undoStack: Snapshot[] = [];
  private redoStack: Snapshot[] = [];
  private listeners = new Set<(why: 'edit' | 'paint' | 'history' | 'tab') => void>();
  private lastKey = '';
  private lastTime = 0;
  private stroke: Snapshot | null = null;

  constructor() { this.designs[this.tab] = generateDesign(this.tab, this.cfgs); }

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
    patch = Object.fromEntries(Object.entries(patch).map(([k, v]) => [k, coerceValue(this.tab, k, v)]));
    const same = Object.entries(patch).every(([k, v]) => cfg[k] === v);
    if (same) return;
    this.record(key ?? `cfg:${Object.keys(patch).join(',')}`);
    Object.assign(cfg, patch);
    this.designs[this.tab] = generateDesign(this.tab, this.cfgs);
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

  /** How many cells hold each slot (-1 = empty first). */
  slotCounts(): number[] {
    const out = new Array<number>(6).fill(0);
    for (const v of this.design.slots) out[v === EMPTY ? 0 : v + 1]++;
    return out;
  }
}
