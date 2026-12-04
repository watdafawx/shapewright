// Pure logic behind the part gizmo (no DOM, no three): what to outline and ghost, which transform modes a shape allows,
// drag readout text, when part boxes need recomputing and the typing-target key gate. Tested in tests/gizmo-logic.test.ts.

import { defaultLabelColor } from '../render/mesh';
import type { GizmoMode } from '../render/gizmo';
import type { Group, Modifier, ShapeParams } from '../gen/types';
import { MAX_MODS, defaultMod } from '../gen/mods';
import { groupIndexOf, groupSel, isGroupSel } from './groupSel';
import { isIdentityTurn, rotationMatrix } from '../gen/transform';

export type Box = { lo: number[]; hi: number[] } | null;

/** selection value for the main shape (-1 is nothing) */
export const MAIN_SEL = -2;

/** Shape types that have no size to scale (their extent comes from cells or text). */
const NO_SCALE = new Set(['SCULPT', 'SCHEMATIC', 'TEXT']);

/** Why `mode` cannot be used on the selected shape, or null when it can. */
export function modeBlockReason(mode: GizmoMode, shape: Pick<ShapeParams, 'type'> | null, isMain: boolean, partCount: number): string | null {
  if (!shape) return null;
  if (mode === 'scale' && NO_SCALE.has(shape.type)) return `${shape.type === 'TEXT' ? 'Text' : shape.type === 'SCULPT' ? 'Sculpts' : 'Schematics'} have no size to scale`;
  if (mode === 'move' && isMain && partCount === 0) return 'The main shape is the origin: add a part to move things around it';
  return null;
}

/** Skips fields that never change where a box sits (block names, camouflage), so palette and name edits do not recompute boxes. */
export function geometrySignature(params: ShapeParams): string {
  return JSON.stringify(params, (k, v) => (k === 'block' || k === 'camo' || k === 'centerBlock' ? undefined : v));
}

/**
 * Why `mode` cannot be used on a selected group, or null when it can (groups move, rotate about their pivot, and scale through a
 * Stretch modifier). An instance group (`instance`) cannot scale: its modifiers follow its original.
 */
export function groupModeBlockReason(mode: GizmoMode, instance = false): string | null {
  if (instance && mode === 'scale') return 'Linked instance: its modifiers follow the original. Scale the original group, or press Make unique';
  return null;
}

const GROUP_TURN_KEYS = ['rx', 'ry', 'rz'] as const;

/** `degrees` added to a group's turn `start`, wrapped into -180..180 and rounded like normalizeGroups does (0 means: remove the key) */
export function groupTurnValue(start: number, degrees: number): number {
  const v = ((((start + degrees + 180) % 360) + 360) % 360) - 180;
  return Math.round(v * 100) / 100 || 0;
}

/** Writes the group's turn about `axis`; a 0 deletes the key, so stored data stays canonical */
export function setGroupTurn(g: Group, axis: 0 | 1 | 2, value: number): void {
  const k = GROUP_TURN_KEYS[axis];
  if (value) g[k] = value; else delete g[k];
}

/** Where a group scale drag began: the Stretch modifier it edits (index in g.mods, -1 = none yet, the drag creates one) and its start factors */
export interface StretchStart { index: number; created: boolean; v: [number, number, number] }

/** The stretch modifier a scale drag on a group edits: the first existing one (on or off), else a new one is needed. null: no room for a new one (stack full). */
export function stretchStart(mods: readonly Modifier[] | undefined): StretchStart | null {
  const list = mods ?? [];
  const index = list.findIndex((m) => m.kind === 'stretch');
  if (index >= 0) { const v = list[index].v; return { index, created: false, v: [v.x ?? 1, v.y ?? 1, v.z ?? 1] }; }
  if (list.length >= MAX_MODS) return null;
  return { index: -1, created: true, v: [1, 1, 1] };
}

/** stretch factor on one axis for a drag factor: start * factor, clamped to the spec range 0.1..4 and rounded to its 0.05 step */
export function stretchAxisValue(start: number, factor: number): number {
  const v = Math.min(4, Math.max(0.1, Math.round((start * factor) / 0.05) * 0.05));
  return Math.round(v * 10000) / 10000;
}

/**
 * Sets the group's stretch for drag factor `factor` (idempotent, called on every pointer step). An existing modifier is edited
 * (and switched on); one made by the drag is inserted at index 0 and removed again (with an emptied g.mods) when the result is all 1.
 * Returns the factors written.
 */
export function applyGroupStretch(g: Group, st: StretchStart, factor: number): [number, number, number] {
  const v = st.v.map((s) => stretchAxisValue(s, factor)) as [number, number, number];
  const mods = g.mods ?? (g.mods = []);
  if (!st.created) {
    const m = mods[st.index];
    if (m && m.kind === 'stretch') { m.on = true; m.v = { ...m.v, x: v[0], y: v[1], z: v[2] }; }
    return v;
  }
  const at = mods.findIndex((m) => m.kind === 'stretch'); // there was none at the start, so any is ours
  if (v.every((x) => x === 1)) {
    if (at >= 0) mods.splice(at, 1);
    if (!mods.length) delete g.mods;
  } else if (at >= 0) mods[at].v = { x: v[0], y: v[1], z: v[2] };
  else { const m = defaultMod('stretch'); m.v = { x: v[0], y: v[1], z: v[2] }; mods.unshift(m); }
  return v;
}

/** short name for undo labels: 'Wing', or '2' for an unnamed second group ('Move group 2 X') */
export function groupShortName(g: { name?: string }, index: number): string {
  return groupLabel(g, index).replace(/^Group (\d+)$/, '$1');
}

export { isTypingTarget } from './keys';

export interface OverlayItem {
  /** part index, or MAIN_SEL */
  index: number;
  lo: number[];
  /** inclusive cell box turned into the world box lo..hi+1 by the renderer */
  hi: number[];
  color: number;
  /** a cutter ghost: fill + edges, pickable */
  ghost: boolean;
  selected: boolean;
}

/** outline colour of a selected group */
export const GROUP_COLOR = 0xffd23f;

export const CUTTER_COLORS = { SUBTRACT: 0xff4d4f, INTERSECT: 0xffa940 } as const;

/**
 * What to draw over the model: a coloured box around the selection and a red / orange ghost box for every visible
 * SUBTRACT / INTERSECT part (they add no blocks, so nothing else shows them). Hidden objects show nothing, but a hidden main shape does not hide its visible parts.
 * `boxes` is partBoxes(): parts first, the main shape last.
 */
export function overlayItems(params: ShapeParams, boxes: Box[], selected: number, groupBoxes: Box[] = []): OverlayItem[] {
  const out: OverlayItem[] = [];
  const n = params.parts.length;
  params.parts.forEach((part, i) => {
    const b = boxes[i];
    if (!b || part.shape.hidden) return;
    const cutter = part.operation === 'SUBTRACT' ? CUTTER_COLORS.SUBTRACT : part.operation === 'INTERSECT' ? CUTTER_COLORS.INTERSECT : 0;
    const sel = selected === i;
    if (cutter) out.push({ index: i, lo: b.lo, hi: b.hi, color: cutter, ghost: true, selected: sel });
    if (sel) out.push({ index: i, lo: b.lo, hi: b.hi, color: defaultLabelColor(i), ghost: false, selected: true });
  });
  const mb = boxes[n];
  if (selected === MAIN_SEL && mb && !params.hidden) out.push({ index: MAIN_SEL, lo: mb.lo, hi: mb.hi, color: defaultLabelColor(-1), ghost: false, selected: true });
  if (isGroupSel(selected)) {
    const gi = groupIndexOf(selected);
    const gb = groupBoxes[gi];
    const grp = params.groups?.[gi];
    if (gb && grp && !grp.hidden) out.push({ index: selected, lo: gb.lo, hi: gb.hi, color: GROUP_COLOR, ghost: false, selected: true });
  }
  return out;
}

/** Whether the voxel (x,y,z) lies inside an inclusive cell box. */
export function inBox(b: { lo: number[]; hi: number[] }, x: number, y: number, z: number): boolean {
  return x >= b.lo[0] && x <= b.hi[0] && y >= b.lo[1] && y <= b.hi[1] && z >= b.lo[2] && z <= b.hi[2];
}

const AXES = ['X', 'Y', 'Z'];
const signed = (v: number): string => (v > 0 ? `+${v}` : `${v}`);

/** Text next to the cursor while dragging: `+4 X`, `+30°`, `Size 18`. */
export function dragReadout(mode: GizmoMode, axis: number, applied: number, extra?: { total?: number; factor?: number }): string {
  if (mode === 'move') return `${signed(applied)} ${AXES[axis]}`;
  if (mode === 'rotate') return `${signed(applied)}°${extra?.total !== undefined ? ` (${extra.total}°)` : ''} ${AXES[axis]}`;
  if (extra?.factor !== undefined) return `Scale ${extra.factor}x`;
  return `Size ${applied} (uniform)`;
}

/**
 * Latest-wins runner for an async job: while one run is in flight, further requests only mark it dirty and run once
 * more (with whatever state is current) when it finishes.
 */
export class LatestWins {
  private busy = false;
  private dirty = false;
  constructor(private job: () => Promise<void>) {}
  request(): void {
    if (this.busy) { this.dirty = true; return; }
    this.busy = true;
    void this.job().catch(() => { /* the job reports its own failures */ }).finally(() => {
      this.busy = false;
      if (this.dirty) { this.dirty = false; this.request(); }
    });
  }
}

/**
 * Whether part boxes may be used to pick or act: they must have been generated for the document as it is now (same
 * geometry signature) and cover every object. A reorder, delete or load makes older boxes wrong for the same indices.
 */
export function boxesUsable(boxesSig: string, liveSig: string, boxCount: number, partCount: number, groupBoxCount = 0, groupCount = 0): boolean {
  return boxesSig !== '' && boxesSig === liveSig && boxCount === partCount + 1 && groupBoxCount === groupCount;
}

const TURN_KEYS = ['rotate_x', 'rotate_y', 'rotate_z'];

/**
 * Identity of the object a gizmo drag edits: everything about it except what the drag itself writes (the part offset, the
 * turn and the size). Two reads give the same key while the same object is under the drag; a delete, reorder, load or
 * undo that puts another object at the index changes it. Null when the index has no object.
 */
export function dragTargetKey(params: ShapeParams, index: number): string | null {
  const strip = (s: ShapeParams): ShapeParams => ({ ...s, size: 0, parts: [], values: Object.fromEntries(Object.entries(s.values).filter(([k]) => !TURN_KEYS.includes(k))) });
  if (isGroupSel(index)) {
    const gi = groupIndexOf(index);
    const grp = params.groups?.[gi];
    if (!grp) return null;
    const members = params.parts.map((q, k) => (q.group === grp.id ? k : -1)).filter((k) => k >= 0);
    return `group${gi}:${params.groups?.length ?? 0}:${JSON.stringify({ ...grp, x: 0, y: 0, z: 0, rx: undefined, ry: undefined, rz: undefined, mods: undefined })}:${members.join(',')}`;
  }
  if (index === MAIN_SEL) return `main:${params.parts.length}:${geometrySignature(strip(params))}`;
  const part = params.parts[index];
  if (!part) return null;
  return `part${index}:${params.parts.length}:${part.operation}:${geometrySignature(strip(part.shape))}`;
}

// ------------------------------------------------------------------------------------------------ groups in the view

/** index in params.groups of the group part `part` belongs to, or -1 */
export function groupOfPart(params: ShapeParams, part: number): number {
  const id = params.parts[part]?.group;
  return id === undefined ? -1 : (params.groups ?? []).findIndex((g) => g.id === id);
}

/**
 * What a click in the view on part `part` selects (Blender / Blockbench style): a grouped part first selects its whole
 * group; a second click on the same cell while that group is selected drills into the member part. When a member part (or
 * a sibling) is already selected, a click on a member selects it directly. `groupCell` is the cell to remember for the next click.
 */
export function resolveGroupPick(params: ShapeParams, part: number, selected: number, cell: string | null, lastGroupCell: string | null): { sel: number; groupCell: string | null } {
  const gi = groupOfPart(params, part);
  if (gi < 0) return { sel: part, groupCell: null };
  // an instance group is one object: its members are copies of the original's, never selected on their own
  if (params.groups?.[gi]?.instanceOf !== undefined) return { sel: groupSel(gi), groupCell: null };
  if (selected >= 0 && groupOfPart(params, selected) === gi) return { sel: part, groupCell: null };
  if (selected === groupSel(gi) && cell !== null && cell === lastGroupCell) return { sel: part, groupCell: null };
  return { sel: groupSel(gi), groupCell: cell };
}

/** HUD text for a grouped part ('Wing > Part 2'); null for a part outside any group */
export function groupHoverName(params: ShapeParams, part: number): string | null {
  const gi = groupOfPart(params, part);
  if (gi < 0) return null;
  const g = params.groups![gi];
  const p = params.parts[part];
  return `${groupLabel(g, gi)} > ${p.shape.name?.trim() || `Part ${part + 1}`}`;
}

/** display name of a group: its own name, else 'Group N' */
export function groupLabel(g: { name?: string }, index: number): string {
  return g.name?.trim() || `Group ${index + 1}`;
}

// ------------------------------------------------------------------------------------------------ rotated main shape, planar and multi moves

/** the main shape's turn (degrees about x, y, z); part and group offsets live in the space before it */
export function mainTurn(params: Pick<ShapeParams, 'values'>): [number, number, number] {
  const v = params.values ?? {};
  return [v.rotate_x ?? 0, v.rotate_y ?? 0, v.rotate_z ?? 0];
}

/**
 * Turns a move in the world (what the gizmo shows) into the offset change stored on the part. The generator turns the whole
 * build (parts included) by R = rotationMatrix(rx, ry, rz) about the main shape's middle (see mapBoxes in gen/index.ts), so a
 * stored offset `s` shows up in the world as R*s; the stored change for a world move `w` is therefore round(R^-1 * w) = round(R^T * w)
 * (R is orthogonal). At quarter turns this is exact; at other angles the part lands within a block of the cursor.
 */
export function worldToStoredDelta(world: readonly number[], turn: readonly [number, number, number]): [number, number, number] {
  const [rx, ry, rz] = turn;
  if (isIdentityTurn(rx, ry, rz)) return [world[0] + 0, world[1] + 0, world[2] + 0];
  const m = rotationMatrix(rx, ry, rz);
  const out: [number, number, number] = [0, 0, 0];
  for (let i = 0; i < 3; i++) out[i] = Math.round(m[i] * world[0] + m[3 + i] * world[1] + m[6 + i] * world[2]) + 0; // + 0: no -0
  return out;
}

/** the other way: where a stored offset change shows up in the world (rounded to blocks) */
export function storedToWorldDelta(stored: readonly number[], turn: readonly [number, number, number]): [number, number, number] {
  const [rx, ry, rz] = turn;
  if (isIdentityTurn(rx, ry, rz)) return [stored[0] + 0, stored[1] + 0, stored[2] + 0];
  const m = rotationMatrix(rx, ry, rz);
  const out: [number, number, number] = [0, 0, 0];
  for (let i = 0; i < 3; i++) out[i] = Math.round(m[i * 3] * stored[0] + m[i * 3 + 1] * stored[1] + m[i * 3 + 2] * stored[2]) + 0;
  return out;
}

/** Why `mode` cannot be used when several objects are selected (only moving works), or null. */
export function multiModeBlockReason(mode: GizmoMode): string | null {
  return mode === 'move' ? null : 'Select a single object to rotate or scale it';
}

/** Selection ids a multi move acts on: parts and groups, each once; the main shape is dropped and a part whose group is selected rides with the group. */
export function movableIds(params: Pick<ShapeParams, 'parts' | 'groups'>, ids: readonly number[]): number[] {
  const seen = new Set<number>();
  const groupsIn = new Set<string>();
  for (const id of ids) if (isGroupSel(id)) { const g = params.groups?.[groupIndexOf(id)]; if (g) groupsIn.add(g.id); }
  const out: number[] = [];
  for (const id of ids) {
    if (seen.has(id)) continue;
    seen.add(id);
    if (isGroupSel(id)) { if (params.groups?.[groupIndexOf(id)]) out.push(id); continue; }
    const part = params.parts[id];
    if (id < 0 || !part) continue;
    if (part.group !== undefined && groupsIn.has(part.group)) continue;
    out.push(id);
  }
  return out;
}

/** display name of a selection id: part name or 'Part N', group label, 'main shape' */
export function objectName(params: ShapeParams, id: number): string {
  if (id === MAIN_SEL) return params.name?.trim() || 'main shape';
  if (isGroupSel(id)) return groupLabel(params.groups?.[groupIndexOf(id)] ?? {}, groupIndexOf(id));
  return params.parts[id]?.shape.name?.trim() || `Part ${id + 1}`;
}

/** undo label of a move: 'Move Wing XZ', 'Move 3 parts X' ('objects' when groups are among them) */
export function moveLabel(params: ShapeParams, ids: readonly number[], axes: readonly number[]): string {
  const ax = axes.map((a) => AXES[a]).join('');
  if (ids.length === 1) return `Move ${objectName(params, ids[0])} ${ax}`;
  return `Move ${ids.length} ${ids.some(isGroupSel) ? 'objects' : 'parts'} ${ax}`;
}

/** Readout of a move over one or two axes: `+3 X, -2 Z` (the axes always both show, even at 0). */
export function moveReadout(world: readonly number[], axes: readonly number[], count = 1): string {
  const text = axes.map((a) => `${signed(world[a] + 0)} ${AXES[a]}`).join(', ');
  return count > 1 ? `${text} (${count})` : text;
}

/** Union of cell boxes (null boxes skipped); null when none. */
export function unionBox(boxes: readonly Box[]): Box {
  let lo: number[] | null = null, hi: number[] | null = null;
  for (const b of boxes) {
    if (!b) continue;
    if (!lo || !hi) { lo = [...b.lo]; hi = [...b.hi]; continue; }
    for (let a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], b.lo[a]); hi[a] = Math.max(hi[a], b.hi[a]); }
  }
  return lo && hi ? { lo, hi } : null;
}

/** Like overlayItems, with every id of `ids` outlined (a cutter ghost among them shows as selected). */
export function overlayItemsMulti(params: ShapeParams, boxes: Box[], ids: readonly number[], groupBoxes: Box[] = []): OverlayItem[] {
  if (ids.length <= 1) return overlayItems(params, boxes, ids[0] ?? -1, groupBoxes);
  const out = overlayItems(params, boxes, -1, groupBoxes).map((it) => (it.ghost && ids.includes(it.index) ? { ...it, selected: true } : it));
  for (const id of ids) for (const it of overlayItems(params, boxes, id, groupBoxes)) if (!it.ghost && it.selected) out.push(it);
  return out;
}

/** Keeps only the ids that still point at an object (a stale multi-selection never moves anything it should not). */
export function validMulti(params: Pick<ShapeParams, 'parts' | 'groups'>, ids: readonly number[]): number[] {
  const out: number[] = [];
  for (const id of ids) {
    const ok = id === MAIN_SEL || (id >= 0 && id < params.parts.length) || (isGroupSel(id) && groupIndexOf(id) < (params.groups?.length ?? 0));
    if (ok && !out.includes(id)) out.push(id);
  }
  return out;
}

/** Shift / Ctrl / Cmd click adds or removes `id` from the set (`current` is the multi set, or the single selection when none). Never empties into the main shape. */
export function toggleInSet(current: readonly number[], id: number): number[] {
  return current.includes(id) ? current.filter((v) => v !== id) : [...current, id];
}

// ------------------------------------------------------------------------------------------------ group-box pick fallback

/**
 * Index of the visible group whose box (inclusive cells) is the smallest one around the cell, or -1. Copies a group makes
 * (repeat, mirror) lie outside every member part's own box but inside the group's box, so a click there selects the group.
 */
export function groupBoxAt(params: Pick<ShapeParams, 'groups'>, groupBoxes: readonly Box[], x: number, y: number, z: number): number {
  let best = -1, bestVol = Infinity;
  groupBoxes.forEach((b, i) => {
    if (!b || params.groups?.[i]?.hidden || !inBox(b, x, y, z)) return;
    const vol = (b.hi[0] - b.lo[0] + 1) * (b.hi[1] - b.lo[1] + 1) * (b.hi[2] - b.lo[2] + 1);
    if (vol < bestVol) { best = i; bestVol = vol; }
  });
  return best;
}

// ------------------------------------------------------------------------------------------------ rotated main: closed-loop drift correction

/** Largest number of correction rounds per pointer step (a non-quarter turn may never settle exactly; it must still stop). */
export const DRIFT_ROUNDS = 4;

/** Stored-offset change that moves a box found at `actualLo` onto `intendedLo` (both world cell corners), through the main shape's turn. */
export function driftCorrection(intendedLo: readonly number[], actualLo: readonly number[], turn: readonly [number, number, number]): [number, number, number] {
  return worldToStoredDelta([intendedLo[0] - actualLo[0], intendedLo[1] - actualLo[1], intendedLo[2] - actualLo[2]], turn);
}

/**
 * Closed loop for a drag while the main shape is turned. The generator turns the whole build about the middle of its combined
 * box, so a part that sticks out past the main shape moves that middle as it is dragged and lands somewhere else than the cursor.
 * Each update is recorded under the geometry signature of the document it made, with where the dragged box should be. When the
 * frame for that signature arrives, the gap between intended and actual box corner is turned into a stored offset correction
 * that every later update adds. Frames lag, so an entry carries the correction that was in force when it was made.
 */
export class DriftTracker {
  /** stored offset added to every update (the sum of the corrections found so far) */
  corr: [number, number, number] = [0, 0, 0];
  private entries: { sig: string; lo: number[]; corr: [number, number, number] }[] = [];

  /** an update just made `sig`; the dragged box's corner should be at `intendedLo` */
  record(sig: string, intendedLo: readonly number[]): void {
    const last = this.entries[this.entries.length - 1];
    if (last && last.sig === sig) { last.lo = [...intendedLo]; return; }
    this.entries.push({ sig, lo: [...intendedLo], corr: [...this.corr] });
    if (this.entries.length > 16) this.entries.shift();
  }

  /** updates whose frame has not come back yet */
  get pending(): number { return this.entries.length; }

  /**
   * The frame for `sig` arrived with the box corner at `actualLo`. null: not one of ours (or already answered). Otherwise the
   * correction is updated and `changed` says whether it differs from before; this entry and every older one are dropped.
   */
  resolve(sig: string, actualLo: readonly number[], turn: readonly [number, number, number]): { changed: boolean; exact: boolean } | null {
    const at = this.entries.findIndex((e) => e.sig === sig);
    if (at < 0) return null;
    const e = this.entries[at];
    this.entries.splice(0, at + 1);
    const fix = driftCorrection(e.lo, actualLo, turn);
    const next: [number, number, number] = [e.corr[0] + fix[0], e.corr[1] + fix[1], e.corr[2] + fix[2]];
    const changed = next.some((v, i) => v !== this.corr[i]);
    this.corr = next;
    return { changed, exact: fix.every((v) => v === 0) };
  }

  clear(): void { this.entries = []; this.corr = [0, 0, 0]; }
}
