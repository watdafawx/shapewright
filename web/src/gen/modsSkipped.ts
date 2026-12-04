// Which modifiers the generator would skip (output too big / too much work), computed WITHOUT changing generation:
// the same base grid generation builds, run through applyModsChecked, keeping only the skipped list. The editor shows
// the reasons next to the modifier rows. Pure; callers run it debounced and only when mods exist.

import { Grid, CELL_MAIN } from './grid';
import { applyModifiers, modifiersActive } from './modifiers';
import { applyModsChecked, type ModSkip } from './mods';
import { normalize } from './params';
import { buildShape } from './shapes';
import { SCULPT, decodeSculpt } from './sculptCode';
import { rotateGrid } from './transform';
import type { GenOptions, ShapeParams } from './types';

export type { ModSkip };

/** Largest bounding-box volume (cells) the preflight lets the editor compute on the main thread. */
export const SKIP_CHECK_MAX_VOXELS = 20_000_000;

export interface SkipReport {
  main: ModSkip[];
  /** one list per part (index = part index) */
  parts: ModSkip[][];
  /** one list per group (index = group index), computed on the members' union */
  groups: ModSkip[][];
  /** false when the check was skipped because the shape is too big to compute cheaply (nothing is known) */
  checked: boolean;
}

/** Rough bounding-box voxel count of one shape before its modifiers; cheap, no generation. */
export function estimateVoxels(p: ShapeParams): number {
  if (p.type === SCULPT || p.type === 'SCHEMATIC' || p.type === 'TEXT') return 0; // bounded elsewhere / small
  const e = 2 * Math.max(1, p.size) + 1;
  return e * e * e;
}

const hasActiveMods = (mods: ShapeParams['mods']): boolean => !!mods && mods.some((m) => m.on);

/** The shape as generation builds it right before its modifier stack. */
function baseGrid(p: ShapeParams, o: GenOptions | undefined): Grid {
  const base = p.type === 'SCHEMATIC'
    ? Grid.fromList((o?.schematics ?? (() => new Int32Array(0)))(p.schematic))
    : p.type === SCULPT ? decodeSculpt(p.sculpt) : buildShape(p);
  if (base.d.length === 0) return base;
  return modifiersActive(p) ? applyModifiers(base, p) : base;
}

/** Skipped modifiers of one shape's own stack (its parts ignored). null = too big to check cheaply. */
export function skippedForShape(params: ShapeParams, o?: GenOptions): ModSkip[] | null {
  if (!hasActiveMods(params.mods)) return [];
  if (estimateVoxels(params) > SKIP_CHECK_MAX_VOXELS) return null;
  const p = normalize({ ...params, parts: [] });
  const g = baseGrid(p, o);
  if (g.d.length === 0) return [];
  return applyModsChecked(g, p).skipped;
}

/** Union of a group's member parts (their own turn and offset), the grid the group's mods run on. Approximate: ignores member operations other than UNITE / EXCLUDE. */
function groupGrid(p: ShapeParams, id: string, o: GenOptions | undefined): Grid | null {
  const grids: Grid[] = [];
  p.parts.forEach((part) => {
    if (part.group !== id || (part.operation !== 'UNITE' && part.operation !== 'EXCLUDE')) return;
    if (estimateVoxels(part.shape) > SKIP_CHECK_MAX_VOXELS) return;
    const sp = normalize({ ...part.shape, parts: [] });
    const g = baseGrid(sp, o);
    if (g.d.length === 0) return;
    const withMods = hasActiveMods(sp.mods) ? applyModsChecked(g, sp).grid : g;
    grids.push(rotateGrid(withMods, sp.values.rotate_x, sp.values.rotate_y, sp.values.rotate_z).translate(part.x, part.y, part.z));
  });
  let lo: number[] | null = null, hi: number[] | null = null;
  for (const g of grids) {
    const b = g.tight();
    if (!b) continue;
    lo = lo ? lo.map((v, a) => Math.min(v, b.lo[a])) : [...b.lo];
    hi = hi ? hi.map((v, a) => Math.max(v, b.hi[a])) : [...b.hi];
  }
  if (!lo || !hi) return null;
  const box = (hi[0] - lo[0] + 1) * (hi[1] - lo[1] + 1) * (hi[2] - lo[2] + 1);
  if (box > SKIP_CHECK_MAX_VOXELS) return null;
  const out = Grid.box(lo, hi);
  for (const g of grids) {
    const b = g.tight();
    if (!b) continue;
    for (let x = b.lo[0]; x <= b.hi[0]; x++) for (let y = b.lo[1]; y <= b.hi[1]; y++) for (let z = b.lo[2]; z <= b.hi[2]; z++) if (g.get(x, y, z) !== 0) out.set(x, y, z, CELL_MAIN);
  }
  return out;
}

/** Skipped modifiers for the main shape, every part and every group. Does not run the build. */
export function skippedMods(params: ShapeParams, o?: GenOptions): SkipReport {
  let checked = true;
  const note = (r: ModSkip[] | null): ModSkip[] => { if (r === null) { checked = false; return []; } return r; };
  const main = note(skippedForShape(params, o));
  const parts = params.parts.map((part) => note(skippedForShape(part.shape, o)));
  const groups = (params.groups ?? []).map((g) => {
    if (!hasActiveMods(g.mods)) return [];
    const grid = groupGrid(params, g.id, o);
    if (!grid) return [];
    return applyModsChecked(grid, { ...normalize({ ...params, parts: [] }), mods: g.mods }).skipped;
  });
  return { main, parts, groups, checked };
}

/** One-line text for a skipped modifier, shown on its row. */
export function skipMessage(s: ModSkip): string {
  return `Skipped: output too big (${s.reason})`;
}

/** Skipped modifiers of one group's stack (run on its members' union). null = nothing to check or too big to check cheaply. */
export function skippedForGroup(params: ShapeParams, groupId: string, o?: GenOptions): ModSkip[] | null {
  const g = (params.groups ?? []).find((q) => q.id === groupId);
  if (!g || !hasActiveMods(g.mods)) return [];
  const grid = groupGrid(params, g.id, o);
  if (!grid) return null;
  return applyModsChecked(grid, { ...normalize({ ...params, parts: [] }), mods: g.mods }).skipped;
}
