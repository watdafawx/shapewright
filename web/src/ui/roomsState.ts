// Rooms mode form state: a concrete form (every value visible in the UI) that builds a RoomSpec. No DOM.
// The form starts from a style preset (suggestSpec); editing the size keeps automatic openings in step.

import { defaultConfig, extraStylesOf, stylesOf, themes, type CeilingConfig, type DesignerConfig, type FloorConfig, type WallConfig } from '../designers';
import { composeBuilding, composeLayout, composeRoom, roomStyles, rowLayout, suggestSpec, validateSpec, wallSides } from '../rooms';
import type { BuildingOptions, Opening, RoomSpec, RoomStyle, WallSide } from '../rooms';
import type { RoomBuild } from '../worker/docProtocol';

export type { RoomStyle, WallSide };
export { roomStyles, wallSides };

export type BuildKind = 'room' | 'building' | 'layout';
export type WallDesign = string; // a wall style, or OPEN for no wall
export const OPEN = 'OPEN';

export interface RoomsForm {
  v: 1;
  preset: RoomStyle;
  width: number; depth: number; height: number; wallThickness: number;
  seed: number;
  floorStyle: string; ceilingStyle: string;
  ceilingOn: boolean; roofGable: boolean;
  postsOn: boolean; postBlock: string;
  /** one design per wall; with sameAsNorth the other three follow the north wall (style and seed) */
  sameAsNorth: boolean;
  wallStyles: Record<WallSide, WallDesign>;
  wallSeeds: Record<WallSide, number>;
  openings: Opening[];
  /** openings follow the preset and the room size until the user edits the list */
  openingsAuto: boolean;
  slotBlocks: string[];
  themeId: string | null;
  /** the preset's own floor / ceiling blocks stay until the shared blocks are changed */
  keepPartBlocks: boolean;
  build: BuildKind;
  levels: number; stairwell: boolean;
  layoutCount: number; layoutAxis: 'x' | 'z';
}

export const LIMITS = {
  width: { min: 3, max: 160 }, depth: { min: 3, max: 160 }, height: { min: 2, max: 96 }, wallThickness: { min: 1, max: 3 },
  levels: { min: 1, max: 8 }, layoutCount: { min: 1, max: 8 },
} as const;

export const wallStyleList = (): { classic: string[]; extra: string[] } => ({ classic: stylesOf('wall').filter((s) => !(extraStylesOf('wall') as readonly string[]).includes(s)) as string[], extra: [...extraStylesOf('wall')] as string[] });

const clone = <T>(v: T): T => JSON.parse(JSON.stringify(v)) as T;
const int = (v: unknown, lo: number, hi: number, d: number): number => { const n = Math.round(Number(v)); return Number.isFinite(n) ? Math.max(lo, Math.min(hi, n)) : d; };

/** A form filled from a preset at a size. */
export function formFromPreset(preset: RoomStyle, width = 13, depth = 11, height = 7, seed = 1): RoomsForm {
  const spec = suggestSpec(width, depth, height, preset, { seed });
  const wall = (s: WallSide): WallDesign => spec.walls[s]?.style ?? OPEN;
  return {
    v: 1, preset, width: spec.width, depth: spec.depth, height: spec.height, wallThickness: spec.wallThickness, seed,
    floorStyle: String(spec.floor.style), ceilingStyle: String(spec.ceiling?.style ?? defaultConfig('ceiling').style),
    ceilingOn: spec.ceiling !== null, roofGable: spec.roofFlat === false,
    postsOn: !!spec.cornerPosts, postBlock: spec.cornerPosts?.block ?? 'minecraft:stripped_oak_log',
    sameAsNorth: false,
    wallStyles: { north: wall('north'), east: wall('east'), south: wall('south'), west: wall('west') },
    wallSeeds: { north: seed, east: seed, south: seed, west: seed },
    openings: clone(spec.openings), openingsAuto: true,
    slotBlocks: [...(spec.slotBlocks ?? themes[0].blocks)], themeId: spec.themeId ?? null,
    keepPartBlocks: true,
    build: 'room', levels: 2, stairwell: true, layoutCount: 2, layoutAxis: 'x',
  };
}

/** Problems with the form itself (before the spec is built). */
export function formErrors(f: RoomsForm): string[] {
  const e: string[] = [];
  const chk = (v: number, lim: { min: number; max: number }, what: string): void => { if (!Number.isInteger(v) || v < lim.min || v > lim.max) e.push(`${what} must be ${lim.min} to ${lim.max}`); };
  chk(f.width, LIMITS.width, 'Width'); chk(f.depth, LIMITS.depth, 'Depth'); chk(f.height, LIMITS.height, 'Height'); chk(f.wallThickness, LIMITS.wallThickness, 'Wall thickness');
  chk(f.levels, LIMITS.levels, 'Levels'); chk(f.layoutCount, LIMITS.layoutCount, 'Rooms in a row');
  return e;
}

function restyle<K extends 'floor' | 'wall' | 'ceiling'>(kind: K, cfg: DesignerConfig & { slotBlocks?: string[] }, style: string, keep: string[]): DesignerConfig & { slotBlocks?: string[] } {
  if (String(cfg.style) === style) return cfg;
  const d = defaultConfig(kind, style) as unknown as Record<string, unknown>;
  const old = cfg as unknown as Record<string, unknown>;
  const out: Record<string, unknown> = { ...d };
  for (const k of keep) if (old[k] !== undefined) out[k] = old[k];
  return out as unknown as DesignerConfig & { slotBlocks?: string[] };
}

/** The RoomSpec of a form. */
export function buildSpec(f: RoomsForm): RoomSpec {
  const spec = suggestSpec(f.width, f.depth, f.height, f.preset, { seed: f.seed, roof: f.roofGable, wallThickness: f.wallThickness });
  spec.openings = clone(f.openings);
  // shared blocks
  spec.slotBlocks = f.themeId ? undefined : [...f.slotBlocks];
  if (f.themeId) spec.themeId = f.themeId; else delete spec.themeId;
  const own = (c: { slotBlocks?: string[] } | null): void => { if (c && !f.keepPartBlocks) delete c.slotBlocks; };
  spec.floor = restyle('floor', spec.floor, f.floorStyle, ['width', 'depth', 'seed', 'slotBlocks']) as FloorConfig & { slotBlocks?: string[] };
  own(spec.floor);
  if (f.ceilingOn) {
    const base = spec.ceiling ?? { ...defaultConfig('ceiling', f.ceilingStyle), width: spec.floor.width, depth: spec.floor.depth, seed: f.seed } as CeilingConfig;
    spec.ceiling = restyle('ceiling', base, f.ceilingStyle, ['width', 'depth', 'seed', 'slotBlocks']) as CeilingConfig & { slotBlocks?: string[] };
    own(spec.ceiling);
  } else spec.ceiling = null;
  for (const side of wallSides) {
    const src: WallSide = f.sameAsNorth ? 'north' : side;
    const style = f.wallStyles[src];
    const prev = spec.walls[side];
    if (style === OPEN) { spec.walls[side] = null; continue; }
    const seeded = { ...(prev ?? (defaultConfig('wall', style) as WallConfig)), seed: f.wallSeeds[src] };
    const next = restyle('wall', seeded as WallConfig, style, ['width', 'height', 'seed', 'slotBlocks']) as WallConfig & { slotBlocks?: string[] };
    own(next);
    spec.walls[side] = next;
  }
  spec.cornerPosts = f.postsOn ? { block: f.postBlock, ...(spec.cornerPosts?.height !== undefined ? { height: spec.cornerPosts.height } : {}) } : undefined;
  spec.roofFlat = !f.roofGable;
  return spec;
}

/** Everything wrong with the form, as readable lines (empty = ready to build). */
export function problems(f: RoomsForm): string[] {
  const e = formErrors(f);
  if (e.length) return e;
  try { return validateSpec(buildSpec(f)); } catch (err) { return [(err as Error).message]; }
}

/** What to send to the worker for the current form. */
export function buildJob(f: RoomsForm): RoomBuild {
  const spec = buildSpec(f);
  if (f.build === 'building' && f.levels > 1) {
    const opts: BuildingOptions = { stairwell: f.stairwell };
    return { kind: 'building', floors: Array.from({ length: f.levels }, () => clone(spec)), opts };
  }
  if (f.build === 'layout' && f.layoutCount > 1) return { kind: 'layout', specs: Array.from({ length: f.layoutCount }, () => clone(spec)), axis: f.layoutAxis };
  return { kind: 'room', spec };
}

/** Run a build without the worker (used by tests and as the worker's own implementation). */
export function runBuild(b: RoomBuild): ReturnType<typeof composeRoom> {
  if (b.kind === 'room') return composeRoom(b.spec);
  if (b.kind === 'building') return composeBuilding(b.floors, b.opts);
  return composeLayout(rowLayout(b.specs, b.axis));
}

// ------------------------------------------------------------------------------------------------ form edits

/** Change the room size; automatic openings follow the preset at the new size. */
export function withSize(f: RoomsForm, patch: Partial<Pick<RoomsForm, 'width' | 'depth' | 'height' | 'wallThickness'>>): RoomsForm {
  const next = { ...f, ...patch };
  if (next.openingsAuto && formErrors(next).length === 0) next.openings = clone(suggestSpec(next.width, next.depth, next.height, next.preset, { seed: next.seed, wallThickness: next.wallThickness }).openings);
  return next;
}

/** Switch the preset: everything but the size comes from the new preset. */
export function withPreset(f: RoomsForm, preset: RoomStyle): RoomsForm {
  const n = formFromPreset(preset, int(f.width, LIMITS.width.min, LIMITS.width.max, 13), int(f.depth, LIMITS.depth.min, LIMITS.depth.max, 11), int(f.height, LIMITS.height.min, LIMITS.height.max, 7), f.seed);
  return { ...n, build: f.build, levels: f.levels, stairwell: f.stairwell, layoutCount: f.layoutCount, layoutAxis: f.layoutAxis, wallThickness: n.wallThickness };
}

export function withOpenings(f: RoomsForm, openings: Opening[]): RoomsForm { return { ...f, openings, openingsAuto: false }; }

/** A fresh opening on a wall that fits the current size. */
export function newOpening(f: RoomsForm, kind: Opening['kind'], wall: WallSide = 'south'): Opening {
  const span = wall === 'north' || wall === 'south' ? f.width : f.depth;
  const width = Math.max(1, Math.min(kind === 'window' ? 3 : 3, span));
  const height = Math.max(1, Math.min(kind === 'door' ? 3 : kind === 'arch' ? 4 : 2, f.height - (kind === 'window' ? 2 : 0)));
  return { wall, offset: 'center', width, height, kind, ...(kind === 'window' ? { sill: Math.min(2, Math.max(0, f.height - height)) } : {}) };
}

export function withSharedBlocks(f: RoomsForm, slotBlocks: string[], themeId: string | null): RoomsForm { return { ...f, slotBlocks, themeId, keepPartBlocks: false }; }

// ------------------------------------------------------------------------------------------------ persistence

/** A saved form, checked and repaired; null when it is unusable. */
export function sanitizeForm(raw: unknown): RoomsForm | null {
  const o = raw as Partial<RoomsForm> | null;
  if (!o || typeof o !== 'object' || o.v !== 1) return null;
  const preset = roomStyles.includes(o.preset as RoomStyle) ? (o.preset as RoomStyle) : 'medieval';
  const base = formFromPreset(preset, int(o.width, LIMITS.width.min, LIMITS.width.max, 13), int(o.depth, LIMITS.depth.min, LIMITS.depth.max, 11), int(o.height, LIMITS.height.min, LIMITS.height.max, 7), int(o.seed, 0, 99999, 1));
  const f: RoomsForm = { ...base };
  f.wallThickness = int(o.wallThickness, 1, 3, base.wallThickness);
  const wallStyles = new Set<string>([OPEN, ...(stylesOf('wall') as readonly string[])]);
  const floorStyles = new Set<string>(stylesOf('floor') as readonly string[]);
  const ceilStyles = new Set<string>(stylesOf('ceiling') as readonly string[]);
  if (typeof o.floorStyle === 'string' && floorStyles.has(o.floorStyle)) f.floorStyle = o.floorStyle;
  if (typeof o.ceilingStyle === 'string' && ceilStyles.has(o.ceilingStyle)) f.ceilingStyle = o.ceilingStyle;
  if (typeof o.ceilingOn === 'boolean') f.ceilingOn = o.ceilingOn;
  if (typeof o.roofGable === 'boolean') f.roofGable = o.roofGable;
  if (typeof o.postsOn === 'boolean') f.postsOn = o.postsOn;
  if (typeof o.postBlock === 'string' && o.postBlock) f.postBlock = o.postBlock;
  if (typeof o.sameAsNorth === 'boolean') f.sameAsNorth = o.sameAsNorth;
  for (const s of wallSides) {
    const ws = o.wallStyles?.[s]; if (typeof ws === 'string' && wallStyles.has(ws)) f.wallStyles[s] = ws;
    f.wallSeeds[s] = int(o.wallSeeds?.[s], 0, 99999, base.wallSeeds[s]);
  }
  if (Array.isArray(o.openings)) f.openings = o.openings.filter((p) => p && typeof p === 'object' && wallSides.includes(p.wall) && ['door', 'window', 'arch'].includes(p.kind)).map((p) => clone(p)).slice(0, 64);
  f.openingsAuto = o.openingsAuto !== false;
  if (f.openingsAuto) f.openings = base.openings;
  if (Array.isArray(o.slotBlocks) && o.slotBlocks.length === 5 && o.slotBlocks.every((b) => typeof b === 'string')) f.slotBlocks = [...o.slotBlocks];
  f.themeId = typeof o.themeId === 'string' && themes.some((t) => t.id === o.themeId) ? o.themeId : null;
  f.keepPartBlocks = o.keepPartBlocks !== false;
  f.build = o.build === 'building' || o.build === 'layout' ? o.build : 'room';
  f.levels = int(o.levels, 1, 8, 2); f.stairwell = o.stairwell !== false;
  f.layoutCount = int(o.layoutCount, 1, 8, 2); f.layoutAxis = o.layoutAxis === 'z' ? 'z' : 'x';
  return f;
}

// ------------------------------------------------------------------------------------------------ model with undo

export class RoomsModel {
  form: RoomsForm;
  private undoStack: RoomsForm[] = [];
  private redoStack: RoomsForm[] = [];
  private listeners = new Set<() => void>();
  private lastKey = '';
  private lastTime = 0;

  constructor(saved?: unknown) { this.form = sanitizeForm(saved) ?? formFromPreset('medieval'); }

  subscribe(fn: () => void): () => void { this.listeners.add(fn); return () => { this.listeners.delete(fn); }; }
  private emit(): void { for (const l of this.listeners) l(); }

  get canUndo(): boolean { return this.undoStack.length > 0; }
  get canRedo(): boolean { return this.redoStack.length > 0; }

  /** Replace the form. Edits with the same key within 800 ms are one undo step (sliders, typing). */
  set(next: RoomsForm, key?: string): void {
    if (JSON.stringify(next) === JSON.stringify(this.form)) return;
    const t = Date.now();
    if (!(key && key === this.lastKey && t - this.lastTime < 800)) { this.undoStack.push(this.form); if (this.undoStack.length > 100) this.undoStack.shift(); }
    this.redoStack = [];
    this.lastKey = key ?? ''; this.lastTime = t;
    this.form = next;
    this.emit();
  }
  patch(p: Partial<RoomsForm>, key?: string): void { this.set({ ...this.form, ...p }, key); }

  undo(): void { const p = this.undoStack.pop(); if (!p) return; this.redoStack.push(this.form); this.form = p; this.lastKey = ''; this.emit(); }
  redo(): void { const n = this.redoStack.pop(); if (!n) return; this.undoStack.push(this.form); this.form = n; this.lastKey = ''; this.emit(); }
}
