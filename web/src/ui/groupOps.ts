// Pure group edits on ShapeParams for the outliner. Every function returns NEW params (the input is never touched) and
// leaves them normalize-safe. No DOM. A part belongs to a group through Part.group (the group id); the group itself carries
// the shared offset / mods / mirror / repeat / operation (see gen/types.ts). Order in parts[] is the op order: only moveGroupBlock reorders it.

import { Grid } from '../gen/grid';
import { groupPivotPoint, groupTurned, type Bounds3 } from '../gen/groupPivot';
import { newPartId, resolvedPartCount } from '../gen/instances';
import { MAX_GROUPS, MAX_PARTS, defaultParams, normalizeShapeName } from '../gen/params';
import { SCULPT, encodeSculpt } from '../gen/sculptCode';
import { depthAxis, rotationMatrix } from '../gen/transform';
import { fdiv } from '../gen/mathx';
import type { BlockGrid, Group, Operation, Part, ShapeParams } from '../gen/types';

export { MAX_GROUPS };

const clone = <T>(v: T): T => structuredClone(v);

/** Name shown for a group: its custom name, else `Group n` (n = position, 1-based). */
export const groupLabel = (g: Group, index: number): string => g.name || `Group ${index + 1}`;

export const groupIndexById = (p: ShapeParams, id: string | undefined): number => (id === undefined ? -1 : (p.groups ?? []).findIndex((g) => g.id === id));

/** Part indices that belong to group `id`, ascending. */
export const membersOf = (p: ShapeParams, id: string): number[] => p.parts.flatMap((q, i) => (q.group === id ? [i] : []));

/** Next free id: g1, g2, ... */
export function newGroupId(groups: readonly Group[] | undefined): string {
  const used = new Set((groups ?? []).map((g) => g.id));
  for (let n = 1; ; n++) if (!used.has(`g${n}`)) return `g${n}`;
}

/** Default name "Group n" that no other group uses. */
export function newGroupName(groups: readonly Group[] | undefined): string {
  const used = new Set((groups ?? []).map((g) => g.name));
  for (let n = (groups?.length ?? 0) + 1; ; n++) if (!used.has(`Group ${n}`)) return `Group ${n}`;
}

/** Why `partIndices` cannot become a new group, or '' when they can. */
export function groupBlocker(p: ShapeParams, partIndices: readonly number[]): string {
  if (!partIndices.some((i) => i >= 0 && i < p.parts.length)) return 'Select one or more parts to group.';
  if ((p.groups?.length ?? 0) >= MAX_GROUPS) return `Group limit reached (${MAX_GROUPS}).`;
  return '';
}

const offsetOf = (g: Group | undefined): [number, number, number] => (g ? [g.x, g.y, g.z] : [0, 0, 0]);

/**
 * Moves the mirror planes of `shape` along with a shift of its position: a plane value is twice the plane position, in the frame
 * the part sits in (a grouped part's frame is its group's), so a shift of d blocks moves it by 2d.
 */
function shiftMirror(shape: ShapeParams, d: readonly number[]): void {
  const m = shape.mirror;
  if (!m) return;
  (['x', 'y', 'z'] as const).forEach((k, a) => { if (m[k] !== undefined) m[k] = (m[k] as number) + 2 * d[a]; });
}

/**
 * Moves a part from group `from` to group `to` (undefined = root) without changing where it ends up in the build. Its own mirror
 * planes move with it (they live in the frame of its group), so the mirrored copy stays where it was too.
 */
function rehome(part: Part, from: Group | undefined, to: Group | undefined): void {
  const a = offsetOf(from), b = offsetOf(to);
  const d = [a[0] - b[0], a[1] - b[1], a[2] - b[2]];
  part.x += d[0]; part.y += d[1]; part.z += d[2];
  shiftMirror(part.shape, d);
  if (to) part.group = to.id; else delete part.group;
}

/** Removes groups no part belongs to any more. */
export function pruneEmptyGroups(p: ShapeParams): ShapeParams {
  if (!p.groups?.length) return p;
  const used = new Set(p.parts.map((q) => q.group));
  const keep = p.groups.filter((g) => used.has(g.id));
  if (keep.length === p.groups.length) return p;
  const out = clone(p);
  if (keep.length) out.groups = clone(keep); else delete out.groups;
  return out;
}

/** The parts become members of a new Unite group at offset 0. Null when there is nothing to group or the group limit is reached. */
export function groupParts(p: ShapeParams, partIndices: readonly number[]): { params: ShapeParams; groupId: string; name: string } | null {
  if (groupBlocker(p, partIndices)) return null;
  const out = clone(p);
  const g: Group = { id: newGroupId(p.groups), name: newGroupName(p.groups), operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1 };
  const old = new Map((p.groups ?? []).map((q) => [q.id, q]));
  out.groups = [...(out.groups ?? []), g];
  for (const i of new Set(partIndices)) {
    const q = out.parts[i];
    if (q) rehome(q, q.group === undefined ? undefined : old.get(q.group), g);
  }
  return { params: pruneEmptyGroups(out), groupId: g.id, name: g.name ?? '' };
}

// ------------------------------------------------------------------------------------------------ ungroup
//
// A group builds like this (gen/index.ts layout): its members combine by their own operations into one grid; that grid gets the
// group's modifiers, mirror, rotation about the pivot, offset and repeat (in this order); then it is combined into the build with the
// group's operation, at the place of its first member in parts[]. Ungrouping keeps the build when every one of those steps can be moved
// onto the members (planUngroup): the offset always can; a quarter-turn rotation (the members take the turn together with the group's,
// positions follow), the mirror and the repeat when the members do not conflict; the group's operation when it is a plain Unite /
// Subtract of Unite parts (or a single part). What cannot (`lost`) is dropped by ungroup(); bakeGroup() keeps it as one sculpt.

/** Tight inclusive cell bounds of a member's own shape (before its own turn and offset); null = the shape is empty, undefined = unknown. */
export type MemberBounds = (partIndex: number) => Bounds3 | null | undefined;

/** What ungrouping does: the new params, the effects the members could not take over (empty = the build is unchanged), and where parts went. */
export interface UngroupPlan {
  params: ShapeParams;
  /** short names of the group effects that are dropped: 'modifiers', 'mirror', 'rotation', 'repeat', 'operation', 'offset' */
  lost: string[];
  /** order[newIndex] = oldIndex: the members are gathered at the place the group had in parts[] (that is where the group builds) */
  order: number[];
}

const quarter = (v: number | undefined): boolean => (v ?? 0) % 90 === 0;
const AXES = ['x', 'y', 'z'] as const;
const mirrorAxes = (m: ShapeParams['mirror']): number[] => (m ? [0, 1, 2].filter((a) => typeof m[AXES[a]] === 'number') : []);
const turnOf = (s: ShapeParams): [number, number, number] => [s.values.rotate_x ?? 0, s.values.rotate_y ?? 0, s.values.rotate_z ?? 0];

function mul3(a: readonly number[], b: readonly number[]): number[] {
  const o = new Array<number>(9).fill(0);
  for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) for (let k = 0; k < 3; k++) o[i * 3 + j] += a[i * 3 + k] * b[k * 3 + j];
  return o;
}
const apply3 = (m: readonly number[], v: readonly number[]): number[] => [0, 1, 2].map((a) => Math.round(m[a * 3] * v[0] + m[a * 3 + 1] * v[1] + m[a * 3 + 2] * v[2]) || 0);

/** Bounds of the box lo..hi once turned by `m` about `c` (exact for quarter turns, where the extreme cells stay extreme). */
function turnedBox(lo: readonly number[], hi: readonly number[], m: readonly number[], c: readonly number[]): { lo: number[]; hi: number[] } {
  const l = [Infinity, Infinity, Infinity], h = [-Infinity, -Infinity, -Infinity];
  for (let corner = 0; corner < 8; corner++) {
    const d = [((corner & 1) ? hi[0] : lo[0]) - c[0], ((corner & 2) ? hi[1] : lo[1]) - c[1], ((corner & 4) ? hi[2] : lo[2]) - c[2]];
    const t = apply3(m, d);
    for (let a = 0; a < 3; a++) { const v = t[a] + c[a]; if (v < l[a]) l[a] = v; if (v > h[a]) h[a] = v; }
  }
  return { lo: l, hi: h };
}

/** The part turn (rotate_x/y/z, quarter turns) whose matrix is `m`, preferring the smallest angles; null when none matches. */
function eulerOf(m: readonly number[]): [number, number, number] | null {
  let best: [number, number, number] | null = null, cost = Infinity;
  for (const rx of [0, 90, -90, 180]) for (const ry of [0, 90, -90, 180]) for (const rz of [0, 90, -90, 180]) {
    const r = rotationMatrix(rx, ry, rz);
    const c = Math.abs(rx) + Math.abs(ry) + Math.abs(rz);
    if (c < cost && r.every((v, i) => Math.abs(v - m[i]) < 1e-9)) { best = [rx, ry, rz]; cost = c; }
  }
  return best;
}

/** Member indices (into parts[]) whose shape bounds planUngroup needs to carry the group's rotation over; none when it needs no bounds. */
export function ungroupNeedsBounds(p: ShapeParams, groupId: string): number[] {
  const g = p.groups?.find((q) => q.id === groupId);
  if (!g || g.hidden || !groupTurned(g) || !quarter(g.rx) || !quarter(g.ry) || !quarter(g.rz)) return [];
  const members = membersOf(p, groupId);
  const live = members.filter((i) => !p.parts[i].shape.hidden);
  if (!live.length) return [];
  for (const i of live) {
    const q = p.parts[i];
    if (!turnOf(q.shape).every(quarter) || q.repeat > 1 || mirrorAxes(q.shape.mirror).length) return [];
  }
  return members;
}

const LIMIT_POS = 512, LIMIT_MIRROR = 2048;

/**
 * Dissolves the group, moving everything it did onto its members so the build stays the same (cells and which part each cell belongs
 * to). `bounds` gives the shape bounds of members (see ungroupNeedsBounds) for a rotated group. Effects that cannot be moved are listed
 * in `lost` and dropped (the members keep their own settings). Null for an unknown group.
 */
export function planUngroup(p: ShapeParams, groupId: string, bounds?: MemberBounds): UngroupPlan | null {
  const gi = groupIndexById(p, groupId);
  if (gi < 0) return null;
  const g = p.groups![gi];
  const members = membersOf(p, groupId);
  const out = clone(p);
  const lost: string[] = [];
  const note = (s: string): void => { if (!lost.includes(s)) lost.push(s); };
  const src = members.map((i) => p.parts[i]);
  const liveK = src.map((_, k) => k).filter((k) => !src[k].shape.hidden);
  const off = [g.x, g.y, g.z];
  // a member's own mirror planes sit in the group's frame: they move with the offset
  const shifted = (m: ShapeParams['mirror']): ShapeParams['mirror'] => {
    if (!m) return undefined;
    const o: { x?: number; y?: number; z?: number } = {};
    AXES.forEach((k, a) => { if (typeof m[k] === 'number') o[k] = (m[k] as number) + 2 * off[a]; });
    return o;
  };
  const next = src.map((q) => ({
    pos: [q.x + off[0], q.y + off[1], q.z + off[2]], op: q.operation, repeat: q.repeat,
    mirror: shifted(q.shape.mirror), turn: null as [number, number, number] | null,
  }));
  if (next.some((n) => mirrorAxes(n.mirror).some((a) => Math.abs(n.mirror![AXES[a]]!) > LIMIT_MIRROR))) note('mirror');

  if (!g.hidden && liveK.length) {
    // 1. the operation: members combine first, then the group meets the build. Exact for one part (any group operation) and for
    //    Unite parts in a Unite or Subtract group; anything else (a cut inside the group, Intersect of several) combines first.
    const ops = liveK.map((k) => src[k].operation);
    if (liveK.length === 1 && (ops[0] === 'UNITE' || ops[0] === 'EXCLUDE')) next[liveK[0]].op = g.operation;
    else if (liveK.length > 1 && ops.every((o) => o === 'UNITE') && (g.operation === 'UNITE' || g.operation === 'SUBTRACT')) for (const k of liveK) next[k].op = g.operation;
    else note('operation');
    if (g.mods?.some((m) => m.on)) note('modifiers');

    // 2. the rotation: quarter turns only (other angles resample, which does not compose); members must not mirror or repeat themselves
    let rotated = false;
    if (groupTurned(g)) {
      rotated = carryRotation(g, members, src, liveK, next, bounds);
      if (!rotated) note('rotation');
    }
    // 3. the mirror (before the rotation in the group's order, so only without one), on axes the members do not mirror themselves
    const gAxes = mirrorAxes(g.mirror);
    if (gAxes.length) {
      const planes = gAxes.map((a) => [a, (g.mirror![AXES[a]] as number) + 2 * off[a]] as const);
      const clash = liveK.some((k) => mirrorAxes(src[k].shape.mirror).some((a) => gAxes.includes(a)));
      if (rotated || clash || planes.some(([, v]) => Math.abs(v) > LIMIT_MIRROR)) note('mirror');
      else for (const k of liveK) { const m = { ...(next[k].mirror ?? {}) }; for (const [a, v] of planes) m[AXES[a]] = v; next[k].mirror = m; }
    }
    // 4. the repeat comes after the offset, so a member's repeat count becomes the group's; two repeats do not compose
    if (g.repeat > 1) {
      if (liveK.some((k) => src[k].repeat > 1)) note('repeat');
      else for (const k of liveK) next[k].repeat = g.repeat;
    }
    // a member's own repeat turns about the main shape's axis before the group moves it: moving it first changes the ring
    const axis = depthAxis(p.orientation);
    if (liveK.some((k) => src[k].repeat > 1) && off.some((v, a) => a !== axis && v !== 0)) note('offset');
    if (next.some((n) => n.pos.some((v) => Math.abs(v) > LIMIT_POS))) note('offset');
  } else if (next.some((n) => n.pos.some((v) => Math.abs(v) > LIMIT_POS))) note('offset');

  // gather the members where the group built, then dissolve it
  const first = members[0] ?? p.parts.length; // no members: every part stays
  const inGroup = new Set(members);
  const rest = p.parts.map((_, i) => i).filter((i) => !inGroup.has(i));
  const order = [...rest.filter((i) => i < first), ...members, ...rest.filter((i) => i > first)];
  out.parts = order.map((i) => {
    const k = members.indexOf(i);
    const q = out.parts[i];
    if (k < 0) return q;
    const n = next[k];
    [q.x, q.y, q.z] = n.pos;
    q.operation = n.op;
    q.repeat = n.repeat;
    if (n.mirror && Object.keys(n.mirror).length) q.shape.mirror = n.mirror; else delete q.shape.mirror;
    if (n.turn) [q.shape.values.rotate_x, q.shape.values.rotate_y, q.shape.values.rotate_z] = n.turn;
    if (g.hidden) q.shape.hidden = true;
    delete q.group;
    return q;
  });
  out.groups = (out.groups ?? []).filter((q) => q.id !== groupId);
  if (!out.groups.length) delete out.groups;
  return { params: out, lost, order };
}

/**
 * Turns the members by the group's rotation: each takes the group's turn on top of its own (one part turn, found by matrix) and the
 * offset that puts it where the turned group had it. Writes into `next`; false (and nothing written) when that cannot be done exactly.
 * Quarter turns only, so every cell maps to one cell: a cell of the member's own shape `b` goes to
 *   P + Rg (c + Rp (b - c) + (0, dyp, 0) + t - P) + offset  =  c + Rn (b - c) + (0, dyn, 0) + t'
 * with c the middle block of the shape's bounds, Rp / Rn the old / new part turn, dy the lift that keeps a turned part's lowest layer
 * in place, t / t' the old / new position and P the pivot (read from the bounds of the group's live cells).
 */
function carryRotation(
  g: Group, members: number[], src: Part[], liveK: number[],
  next: { pos: number[]; turn: [number, number, number] | null }[], bounds: MemberBounds | undefined,
): boolean {
  if (!bounds || !quarter(g.rx) || !quarter(g.ry) || !quarter(g.rz)) return false;
  const rg = rotationMatrix(g.rx ?? 0, g.ry ?? 0, g.rz ?? 0);
  type Frame = { k: number; b: Bounds3; c: number[]; rp: number[]; dyp: number };
  const frames: Frame[] = [];
  for (let k = 0; k < src.length; k++) {
    const q = src[k], live = liveK.includes(k);
    const b = bounds(members[k]);
    if (live && (b === undefined || q.repeat > 1 || mirrorAxes(q.shape.mirror).length)) return false;
    if (!turnOf(q.shape).every(quarter)) { if (live) return false; continue; }
    if (!b) continue; // empty (or, for a hidden part, unknown): nothing to place
    const c = [fdiv(b.lo[0] + b.hi[0], 2), fdiv(b.lo[1] + b.hi[1], 2), fdiv(b.lo[2] + b.hi[2], 2)];
    const rp = rotationMatrix(...turnOf(q.shape));
    frames.push({ k, b, c, rp, dyp: b.lo[1] - turnedBox(b.lo, b.hi, rp, c).lo[1] });
  }
  // the pivot comes from the bounds of the group's live cells (its grid before the group's own turn)
  let lo: number[] | null = null, hi: number[] | null = null;
  for (const f of frames) {
    if (!liveK.includes(f.k)) continue;
    const q = src[f.k], rb = turnedBox(f.b.lo, f.b.hi, f.rp, f.c);
    const fl = [rb.lo[0] + q.x, rb.lo[1] + f.dyp + q.y, rb.lo[2] + q.z], fh = [rb.hi[0] + q.x, rb.hi[1] + f.dyp + q.y, rb.hi[2] + q.z];
    lo = lo ? lo.map((v, a) => Math.min(v, fl[a])) : fl;
    hi = hi ? hi.map((v, a) => Math.max(v, fh[a])) : fh;
  }
  if (!lo || !hi) return true; // the group has no blocks: nothing to turn
  const pv = groupPivotPoint({ lo, hi }, g.pivot);
  const done: { k: number; pos: number[]; turn: [number, number, number] }[] = [];
  for (const f of frames) {
    const q = src[f.k];
    const turn = eulerOf(mul3(rg, f.rp));
    if (!turn) return false;
    const dyn = f.b.lo[1] - turnedBox(f.b.lo, f.b.hi, rotationMatrix(...turn), f.c).lo[1];
    const moved = apply3(rg, [f.c[0] + q.x - pv[0], f.c[1] + f.dyp + q.y - pv[1], f.c[2] + q.z - pv[2]]);
    done.push({ k: f.k, turn, pos: [0, 1, 2].map((a) => pv[a] + moved[a] + [g.x, g.y, g.z][a] - f.c[a] - (a === 1 ? dyn : 0)) });
  }
  for (const d of done) { next[d.k].pos = d.pos; next[d.k].turn = d.turn; }
  return true;
}

/**
 * Members leave the group where they are, and take over what the group did (see planUngroup). Effects they cannot take over
 * (`planUngroup().lost`) are dropped: that is "Discard effects". Unknown group: `p` itself.
 */
export function ungroup(p: ShapeParams, groupId: string, bounds?: MemberBounds): ShapeParams {
  return planUngroup(p, groupId, bounds)?.params ?? p;
}

/** Plain-words names of the `lost` effects, for the dialog and the undo label. */
export const LOST_EFFECT_LABEL: Record<string, string> = {
  modifiers: 'modifiers', mirror: 'mirror', rotation: 'rotation', repeat: 'repeat',
  operation: 'how its parts combine before the group meets the build (a cut or Intersect inside the group)',
  offset: 'offset on a repeated part',
};

// ------------------------------------------------------------------------------------------------ bake

/**
 * A copy of `p` that builds only group `groupId` exactly as it sits in the build (members, mods, mirror, rotation, offset, repeat),
 * as a Unite group with a hidden main shape that keeps what the group's repeat reads (its centre and orientation) and no turn or
 * anchor of its own. Generate it and hand the cells to bakeGroup. Null for an unknown group.
 */
export function bakeProbe(p: ShapeParams, groupId: string): ShapeParams | null {
  const gi = groupIndexById(p, groupId);
  if (gi < 0) return null;
  const out = clone(p);
  const g = out.groups![gi];
  delete g.instanceOf; // its members are concrete copies already
  g.operation = 'UNITE';
  out.parts = membersOf(p, groupId).map((i) => { const q = out.parts[i]; delete q.id; delete q.instanceOf; return q; });
  out.groups = [g];
  out.hidden = true;
  out.sizing = 'SCREEN';
  out.path = [];
  delete out.mirror;
  delete out.name;
  for (const k of ['rotate_x', 'rotate_y', 'rotate_z', 'anchor', 'anchor_x', 'anchor_y', 'anchor_z']) if (k in out.values) out.values[k] = 0;
  return out;
}

/** Filled cells (x,y,z triples) of a block grid: every voxel that is not air. */
export function cellsOfGrid(grid: BlockGrid): Int32Array {
  const air = grid.palette.map((s) => /^(minecraft:)?(air|cave_air|void_air)$/.test(s.split('[')[0]));
  const [sx, sy, sz] = grid.size;
  const out: number[] = [];
  let i = 0;
  for (let y = 0; y < sy; y++) for (let z = 0; z < sz; z++) for (let x = 0; x < sx; x++, i++) {
    const v = grid.voxels[i];
    if (v !== 0 && !air[v]) out.push(grid.origin[0] + x, grid.origin[1] + y, grid.origin[2] + z);
  }
  return Int32Array.from(out);
}

/** Blockstate of every filled cell of a block grid, in the order cellsOfGrid lists them. */
export function cellBlocksOfGrid(grid: BlockGrid): string[] {
  const air = grid.palette.map((s) => /^(minecraft:)?(air|cave_air|void_air)$/.test(s.split('[')[0]));
  const out: string[] = [];
  for (let i = 0; i < grid.voxels.length; i++) { const v = grid.voxels[i]; if (v !== 0 && !air[v]) out.push(grid.palette[v]); }
  return out;
}

/** Splits baked cells by member block: one cell list per explicit member block (no camo), plus '' for the rest. Null when it cannot split. */
function splitByBlock(live: readonly Part[], cells: Int32Array, blocks: readonly string[] | undefined, room: number): Map<string, number[]> | null {
  if (!blocks || blocks.length * 3 !== cells.length) return null;
  const keys = [...new Set(live.filter((q) => q.block && !q.camo).map((q) => q.block))];
  if (!keys.length) return null;
  const base = (s: string) => s.split('[')[0].replace(/^minecraft:/, '');
  const out = new Map<string, number[]>();
  for (let c = 0; c < blocks.length; c++) {
    const b = blocks[c];
    const key = keys.find((k) => k === b) ?? keys.find((k) => base(k) === base(b)) ?? '';
    let list = out.get(key);
    if (!list) out.set(key, (list = []));
    list.push(cells[3 * c], cells[3 * c + 1], cells[3 * c + 2]);
  }
  return out.size > 1 && out.size <= room ? out : null;
}

/**
 * "Bake appearance": the group and its members become ONE sculpt part holding `cells` (the generated cells of bakeProbe), placed where
 * the group built and combined with the group's operation. Keeps the build exactly; the members' own settings are gone. The sculpt
 * takes the members' block when they all share one. A Unite group whose members use different blocks bakes into one sculpt per
 * block when `blocks` (each cell's blockstate, see cellBlocksOfGrid) is given and the pieces fit in the member slots; otherwise the
 * palette decides (`blocksMerged`). An error string when nothing would be left or the cells do not fit a sculpt.
 */
export function bakeGroup(p: ShapeParams, groupId: string, cells: Int32Array, blocks?: readonly string[]):
  { params: ShapeParams; order: number[]; partIndex: number; partIndices: number[]; blocksMerged: boolean } | { error: string } {
  const gi = groupIndexById(p, groupId);
  if (gi < 0) return { error: 'No such group.' };
  const g = p.groups![gi];
  const members = membersOf(p, groupId);
  if (!members.length || cells.length === 0) return { error: 'The group has no blocks to bake.' };
  const live = members.map((i) => p.parts[i]).filter((q) => !q.shape.hidden);
  const same = live.length > 0 && live.every((q) => q.block === live[0].block && q.camo === live[0].camo);
  const split = !same && g.operation === 'UNITE' ? splitByBlock(live, cells, blocks, members.length) : null;
  const pieces: { cells: Int32Array; block: string; camo: string }[] = split
    ? [...split].map(([block, list]) => ({ cells: Int32Array.from(list), block, camo: '' }))
    : [{ cells, block: same ? live[0].block : '', camo: same ? live[0].camo : '' }];
  const name = normalizeShapeName(g.name);
  const baked: Part[] = [];
  for (const piece of pieces) {
    let code: string;
    try { code = encodeSculpt(Grid.fromList(piece.cells)); } catch (e) { return { error: e instanceof RangeError ? e.message : 'Could not bake the group.' }; }
    const shape = defaultParams(SCULPT);
    shape.sculpt = code;
    const label = name && pieces.length > 1 && piece.block ? normalizeShapeName(`${name} ${piece.block.split('[')[0].replace(/^minecraft:/, '')}`) : name;
    if (label) shape.name = label;
    baked.push({ shape, operation: g.operation, x: 0, y: 0, z: 0, block: piece.block, repeat: 1, camo: piece.camo });
  }
  const inGroup = new Set(members);
  const first = members[0];
  const rest = p.parts.map((_, i) => i).filter((i) => !inGroup.has(i));
  const before = rest.filter((i) => i < first), after = rest.filter((i) => i > first);
  const out = clone(p);
  out.parts = [...before.map((i) => out.parts[i]), ...baked, ...after.map((i) => out.parts[i])];
  out.groups = (out.groups ?? []).filter((q) => q.id !== groupId);
  if (!out.groups.length) delete out.groups;
  // order[new] = old; the baked parts stand for the group's first members
  const partIndices = baked.map((_, k) => before.length + k);
  return { params: out, order: [...before, ...members.slice(0, baked.length), ...after], partIndex: before.length, partIndices, blocksMerged: !same && live.length > 1 && !split };
}

/** Removes the group and every member part. */
export function deleteGroup(p: ShapeParams, groupId: string): ShapeParams {
  if (!p.groups?.some((q) => q.id === groupId)) return p;
  const out = clone(p);
  out.parts = out.parts.filter((q) => q.group !== groupId);
  out.groups = out.groups!.filter((q) => q.id !== groupId);
  if (!out.groups.length) delete out.groups;
  return out;
}

/** Offset of a duplicated group from the original, in blocks along +X. */
export const DUPLICATE_OFFSET = 2;

/**
 * What duplicating group `groupId` needs: the parts it adds (`need`, an instance group counts the parts of its original), the parts
 * still free (`free`) and the groups still free. Null for an unknown group.
 */
export function duplicateCapacity(p: ShapeParams, groupId: string): { need: number; free: number; groupsFree: number } | null {
  const g = p.groups?.find((q) => q.id === groupId);
  if (!g) return null;
  const src = g.instanceOf !== undefined ? p.groups?.find((q) => q.id === g.instanceOf) ?? g : g;
  return { need: membersOf(p, src.id).length, free: Math.max(0, MAX_PARTS - resolvedPartCount(p)), groupsFree: Math.max(0, MAX_GROUPS - (p.groups?.length ?? 0)) };
}

/** Why group `groupId` cannot be duplicated, saying what it needs and what is free, or '' when it can (all of it or nothing is copied). */
export function duplicateBlocker(p: ShapeParams, groupId: string): string {
  const c = duplicateCapacity(p, groupId);
  if (!c) return 'No such group.';
  if (c.groupsFree < 1) return `Group limit reached (${MAX_GROUPS}).`;
  if (c.need > c.free) return `Duplicating needs ${c.need} free ${c.need === 1 ? 'part' : 'parts'}, ${c.free} left (limit ${MAX_PARTS}).`;
  return '';
}

/**
 * Copies the group with ALL its members next to it: new id, name "X copy", offset +DUPLICATE_OFFSET on x. Null (and nothing copied)
 * when the group cap or the part cap would not fit the whole copy (see duplicateBlocker). Copies of parts that others link to get
 * fresh ids; a copied instance of an original inside the group follows the copy of that original.
 */
export function duplicateGroup(p: ShapeParams, groupId: string): { params: ShapeParams; groupId: string; copied: number; total: number } | null {
  const idx = groupIndexById(p, groupId);
  if (idx < 0 || duplicateBlocker(p, groupId)) return null;
  const members = membersOf(p, groupId);
  const out = clone(p);
  const src = out.groups![idx];
  const id = newGroupId(p.groups);
  const base = groupLabel(src, idx);
  const copy: Group = { ...clone(src), id, name: normalizeShapeName(`${base} copy`) || `${base} copy`, x: Math.max(-512, Math.min(512, src.x + DUPLICATE_OFFSET)) };
  out.groups!.push(copy);
  const fresh = new Map<string, string>(); // old part id -> id of its copy
  const made: Part[] = [];
  for (const i of members) {
    const q: Part = { ...clone(p.parts[i]), group: id };
    delete q.id;
    made.push(q);
    out.parts.push(q);
  }
  members.forEach((i, k) => {
    const old = p.parts[i].id;
    if (old !== undefined && p.parts[i].instanceOf === undefined && !(src.instanceOf !== undefined)) { const nid = newPartId(out.parts); made[k].id = nid; fresh.set(old, nid); }
  });
  for (const q of made) if (q.instanceOf !== undefined) { const to = fresh.get(q.instanceOf); if (to !== undefined) q.instanceOf = to; }
  if (resolvedPartCount(out) > MAX_PARTS) return null;
  return { params: out, groupId: id, copied: made.length, total: members.length };
}

/**
 * Parts join group `groupId` keeping their world position (the offset difference is folded into their x/y/z). An instance
 * group takes no parts (its members are copies of its original's, see gen/instances.ts): `p` comes back unchanged.
 */
export function moveToGroup(p: ShapeParams, partIndices: readonly number[], groupId: string): ShapeParams {
  const to = p.groups?.find((g) => g.id === groupId);
  if (!to || to.instanceOf !== undefined) return p;
  const out = clone(p);
  const old = new Map((p.groups ?? []).map((g) => [g.id, g]));
  let changed = false;
  for (const i of new Set(partIndices)) {
    const q = out.parts[i];
    if (!q || q.group === groupId) continue;
    rehome(q, q.group === undefined ? undefined : old.get(q.group), to);
    changed = true;
  }
  return changed ? pruneEmptyGroups(out) : p;
}

/** Parts leave their group keeping their world position (the group offset is added to x/y/z). */
export function removeFromGroup(p: ShapeParams, partIndices: readonly number[]): ShapeParams {
  const old = new Map((p.groups ?? []).map((g) => [g.id, g]));
  const out = clone(p);
  let changed = false;
  for (const i of new Set(partIndices)) {
    const q = out.parts[i];
    if (!q || q.group === undefined) continue;
    rehome(q, old.get(q.group), undefined);
    changed = true;
  }
  return changed ? pruneEmptyGroups(out) : p;
}

export type GroupPatch = Partial<Omit<Group, 'id'>>;

/** Changes group fields; a key set to undefined is removed. */
export function setGroup(p: ShapeParams, groupId: string, patch: GroupPatch): ShapeParams {
  const idx = groupIndexById(p, groupId);
  if (idx < 0) return p;
  const out = clone(p);
  const g = out.groups![idx] as unknown as Record<string, unknown>;
  for (const [k, v] of Object.entries(patch)) { if (v === undefined) delete g[k]; else g[k] = clone(v); }
  return out;
}

/** Group operation labels used in the outliner badge. */
export const OP_BADGE: Record<Operation, string> = { UNITE: 'Unite', SUBTRACT: 'Subtract', INTERSECT: 'Intersect', EXCLUDE: 'Exclude' };

/**
 * Where a selection of groups ends up after `after` replaced `before` as the group list: groups are matched by id, so
 * deleting one shifts the indices of the ones behind it. Returns the new group indices (vanished groups are dropped).
 */
export function remapGroupIndices(indices: readonly number[], before: readonly Group[] | undefined, after: readonly Group[] | undefined): number[] {
  const out: number[] = [];
  for (const i of indices) {
    const id = before?.[i]?.id;
    const j = id === undefined ? -1 : (after ?? []).findIndex((g) => g.id === id);
    if (j >= 0) out.push(j);
  }
  return out;
}

/**
 * Moves the whole block of group `groupId`'s members to the parts[] gap `gap` (0 = before the first part, n = after the last), keeping
 * their relative order. parts[] order is the op order, so this changes how the group combines with the rest. A gap that falls between two
 * members of ANOTHER group is snapped to that group's block edge nearest to the gap, so no other group is split. Null when nothing would change.
 * `order[newIndex] = oldIndex`.
 */
export function moveGroupBlock(p: ShapeParams, groupId: string, gap: number): { params: ShapeParams; order: number[]; gap: number } | null {
  const members = membersOf(p, groupId);
  if (!members.length) return null;
  const n = p.parts.length;
  let g = Math.max(0, Math.min(n, Math.trunc(gap)));
  const inner = (k: number): string | undefined => { const a = p.parts[k - 1]?.group; return a !== undefined && a !== groupId && a === p.parts[k]?.group ? a : undefined; };
  const other = inner(g);
  if (other !== undefined) {
    let lo = g, hi = g;
    while (lo > 0 && p.parts[lo - 1].group === other) lo--;
    while (hi < n && p.parts[hi].group === other) hi++;
    g = g - lo <= hi - g ? lo : hi;
  }
  const set = new Set(members);
  const order = [...Array.from({ length: g }, (_, i) => i).filter((i) => !set.has(i)), ...members, ...Array.from({ length: n - g }, (_, i) => g + i).filter((i) => !set.has(i))];
  if (order.every((v, i) => v === i)) return null;
  return { params: { ...p, parts: order.map((i) => structuredClone(p.parts[i])) }, order, gap: g };
}

/**
 * The parts[] gap a group drag lands on when dropped before or after the top-level item `target`: an ungrouped part (`{ part }`) or
 * another group's block (`{ group }`, from its first to its last member). Null when the target is the dragged group itself or has no members.
 */
export function groupDropGap(p: ShapeParams, dragged: string, target: { part: number } | { group: string }, after: boolean): number | null {
  if ('part' in target) {
    const q = p.parts[target.part];
    if (!q) return null;
    if (q.group !== undefined) return groupDropGap(p, dragged, { group: q.group }, after);
    return after ? target.part + 1 : target.part;
  }
  if (target.group === dragged) return null;
  const m = membersOf(p, target.group);
  if (!m.length) return null;
  return after ? m[m.length - 1] + 1 : m[0];
}
