// Pure logic behind the part gizmo (no DOM, no three): what to outline and ghost, which transform modes a shape allows,
// drag readout text, when part boxes need recomputing and the typing-target key gate. Tested in tests/gizmo-logic.test.ts.

import { defaultLabelColor } from '../render/mesh';
import type { GizmoMode } from '../render/gizmo';
import type { ShapeParams } from '../gen/types';
import { groupIndexOf, groupSel, isGroupSel } from './groupSel';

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

/** Why `mode` cannot be used on a selected group, or null when it can (groups only move). */
export function groupModeBlockReason(mode: GizmoMode): string | null {
  return mode === 'move' ? null : 'Groups can only be moved: rotate or scale their parts instead';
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
export function dragReadout(mode: GizmoMode, axis: number, applied: number, extra?: { total?: number }): string {
  if (mode === 'move') return `${signed(applied)} ${AXES[axis]}`;
  if (mode === 'rotate') return `${signed(applied)}°${extra?.total !== undefined ? ` (${extra.total}°)` : ''} ${AXES[axis]}`;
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
    return `group${gi}:${params.groups?.length ?? 0}:${JSON.stringify({ ...grp, x: 0, y: 0, z: 0 })}:${members.join(',')}`;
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
