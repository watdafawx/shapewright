// Pure box math behind "align objects to each other" (Align section of the properties) and drag snapping in the 3D view.
// No DOM, no three. Boxes are the inclusive cell boxes the generator reports (world coordinates, hi inclusive), so the
// max face of a box sits at hi + 1. Tested in tests/snap-logic.test.ts.

import { isDerivedPart } from '../gen/instances';
import type { ShapeParams } from '../gen/types';
import { MAIN_SEL, objectName, type Box } from './gizmoLogic';
import { groupIndexOf, groupSel, isGroupSel } from './groupSel';

export type BoxN = { lo: number[]; hi: number[] };
export type AlignMode = 'min' | 'max' | 'center' | 'before' | 'after';

/** every mode with the text of its button and what it does (the axis name is filled in by the caller) */
export const ALIGN_MODES: { mode: AlignMode; text: string; word: string; hint: string }[] = [
  { mode: 'min', text: 'Min', word: 'min', hint: 'my low face on the low face of the target' },
  { mode: 'center', text: 'Center', word: 'center', hint: 'my middle on the middle of the target (an even span rounds up)' },
  { mode: 'max', text: 'Max', word: 'max', hint: 'my high face on the high face of the target' },
  { mode: 'before', text: 'Touch-', word: 'touch low side', hint: 'sit against the low side of the target: blocks adjacent, no overlap' },
  { mode: 'after', text: 'Touch+', word: 'touch high side', hint: 'sit against the high side of the target: blocks adjacent, no overlap' },
];

const AX = ['X', 'Y', 'Z'] as const;

/**
 * Integer world move along `axis` that lines `moving` up with `target`.
 * min: low faces equal. max: high faces equal. center: middles equal (an even difference of spans rounds toward +, like
 * centeredOffset). before: moving.hi = target.lo - 1 (touching, no overlap). after: moving.lo = target.hi + 1.
 */
export function alignDelta(moving: BoxN, target: BoxN, axis: number, mode: AlignMode): number {
  const m = moving, t = target;
  let d: number;
  switch (mode) {
    case 'min': d = t.lo[axis] - m.lo[axis]; break;
    case 'max': d = t.hi[axis] - m.hi[axis]; break;
    case 'center': d = Math.ceil((t.lo[axis] + t.hi[axis] - m.lo[axis] - m.hi[axis]) / 2); break;
    case 'before': d = t.lo[axis] - 1 - m.hi[axis]; break;
    default: d = t.hi[axis] + 1 - m.lo[axis]; break;
  }
  return d + 0; // no -0
}

/** world move for all three axes at once (centre on every axis) */
export function alignAll(moving: BoxN, target: BoxN, mode: AlignMode = 'center'): [number, number, number] {
  return [alignDelta(moving, target, 0, mode), alignDelta(moving, target, 1, mode), alignDelta(moving, target, 2, mode)];
}

/** `box` moved by `d` */
export function shiftBox(box: BoxN, d: readonly number[]): BoxN {
  return { lo: box.lo.map((v, a) => v + d[a]), hi: box.hi.map((v, a) => v + d[a]) };
}

// ------------------------------------------------------------------------------------------------ drag snapping

export type SnapKind = 'min' | 'max' | 'center' | 'before' | 'after';

export interface SnapGuide {
  axis: number;
  /** coordinate of the guide plane on that axis (faces are whole numbers, centres can end in .5) */
  pos: number;
  kind: SnapKind;
  /** index in the `others` list of the object it aligned to */
  target: number;
  /** extent (low, high face) of the moving box and the target together on each axis; draw the frame on the two other axes */
  span: [number, number][];
}

export interface SnapResult {
  /** extra move per axis to add to the raw move (0 where nothing snapped) */
  delta: [number, number, number];
  guides: SnapGuide[];
}

export const SNAP_THRESHOLD = 2;
/** tie-break when two candidates are equally near: faces beat centres beat touching */
const KIND_RANK: Record<SnapKind, number> = { min: 0, max: 0, before: 1, after: 1, center: 2 };

/**
 * For every axis in `axes`: the move that makes a face / centre of `moving` line up with a face, centre or adjacent face of
 * one of `others`, taking the nearest within `threshold` blocks. `moving` is where the box would be now (raw move applied).
 * Null boxes are skipped. Axes that find nothing keep delta 0 and no guide.
 */
export function snapCandidates(moving: BoxN, others: readonly Box[], threshold = SNAP_THRESHOLD, axes: readonly number[] = [0, 1, 2]): SnapResult {
  const delta: [number, number, number] = [0, 0, 0];
  const found: { axis: number; d: number; kind: SnapKind; target: number }[] = [];
  for (const axis of axes) {
    let best: { d: number; kind: SnapKind; target: number } | null = null;
    others.forEach((t, target) => {
      if (!t) return;
      for (const mode of ['min', 'max', 'center', 'before', 'after'] as const) {
        const d = alignDelta(moving, t, axis, mode);
        const ad = Math.abs(d);
        if (ad > threshold) continue;
        if (!best || ad < Math.abs(best.d) || (ad === Math.abs(best.d) && KIND_RANK[mode] < KIND_RANK[best.kind])) best = { d, kind: mode, target };
      }
    });
    if (best) found.push({ axis, ...(best as { d: number; kind: SnapKind; target: number }) });
  }
  const moved = shiftBox(moving, [0, 0, 0]);
  for (const f of found) { delta[f.axis] = f.d; moved.lo[f.axis] += f.d; moved.hi[f.axis] += f.d; }
  const guides: SnapGuide[] = found.map((f) => {
    const t = others[f.target] as BoxN;
    const a = f.axis;
    const pos = f.kind === 'min' ? t.lo[a] : f.kind === 'max' ? t.hi[a] + 1 : f.kind === 'before' ? t.lo[a] : f.kind === 'after' ? t.hi[a] + 1 : (t.lo[a] + t.hi[a] + 1) / 2;
    const span = [0, 1, 2].map((k) => [Math.min(moved.lo[k], t.lo[k]), Math.max(moved.hi[k], t.hi[k]) + 1] as [number, number]);
    return { axis: a, pos, kind: f.kind, target: f.target, span };
  });
  return { delta, guides };
}

/** 'X face', 'Z center' */
export function guideLabel(g: Pick<SnapGuide, 'axis' | 'kind'>): string {
  return `${AX[g.axis]} ${g.kind === 'center' ? 'center' : 'face'}`;
}

/** drag readout part: 'snapped: X face, Z center' ('' when nothing snapped) */
export function snapReadout(guides: readonly Pick<SnapGuide, 'axis' | 'kind'>[]): string {
  return guides.length ? `snapped: ${guides.map(guideLabel).join(', ')}` : '';
}

// ------------------------------------------------------------------------------------------------ align targets and labels

export interface AlignTarget { id: number; key: string; label: string }

/**
 * Every object `moving` can be aligned to, main shape first: other parts, other groups. A moved part never lists itself or its
 * own group; a moved group never lists itself or its member parts. Labels are the display names ('Main' for the main shape).
 */
export function alignTargets(params: ShapeParams, moving: number): AlignTarget[] {
  const out: AlignTarget[] = [{ id: MAIN_SEL, key: 'main', label: 'Main' }];
  const groups = params.groups ?? [];
  const ownGroup = isGroupSel(moving) ? groups[groupIndexOf(moving)]?.id : params.parts[moving]?.group;
  params.parts.forEach((p, i) => {
    if (i === moving) return;
    if (ownGroup !== undefined && p.group === ownGroup) return;
    if (isDerivedPart(params, i)) return; // a copy inside an instance group: its group is the target
    out.push({ id: i, key: `part:${i}`, label: objectName(params, i) });
  });
  groups.forEach((g, gi) => {
    if (g.id === ownGroup) return;
    out.push({ id: groupSel(gi), key: `group:${g.id}`, label: objectName(params, groupSel(gi)) });
  });
  return out;
}

/** box of selection id `id` in the frame boxes (parts then main last; groups in `groups` order); null when it has none */
export function boxOfId(boxes: readonly Box[], groupBoxes: readonly Box[], id: number): Box {
  if (isGroupSel(id)) return groupBoxes[groupIndexOf(id)] ?? null;
  return boxes[id === MAIN_SEL ? boxes.length - 1 : id] ?? null;
}

/** undo label: 'Align Wing to Tower: center X', 'Align Wing to Main: center all' */
export function alignLabel(params: ShapeParams, moving: number, target: number, what: { mode: AlignMode; axis: number } | 'all'): string {
  const head = `Align ${objectName(params, moving)} to ${target === MAIN_SEL ? 'Main' : objectName(params, target)}`;
  if (what === 'all') return `${head}: center all`;
  const w = ALIGN_MODES.find((m) => m.mode === what.mode)?.word ?? what.mode;
  return `${head}: ${w} ${AX[what.axis]}`;
}

/** tooltip / aria text of one align button */
export function alignButtonTitle(mode: AlignMode, axis: number, targetLabel: string): string {
  const m = ALIGN_MODES.find((x) => x.mode === mode);
  return `${m?.text ?? mode} ${AX[axis]}: ${m?.hint ?? ''} (${targetLabel}, ${AX[axis]} axis)`;
}

/** Why an align cannot run now, or null: frame not ready, or the moving / target box is missing (hidden or empty). */
export const ALIGN_WAITING = 'Waiting for the build to finish';
export function alignBlockReason(ready: boolean, moving: Box, target: Box, targetLabel: string): string | null {
  if (!ready) return ALIGN_WAITING;
  if (!moving) return 'This object has no blocks to align (hidden or empty)';
  if (!target) return `${targetLabel} has no blocks to align to (hidden or empty)`;
  return null;
}

/**
 * The boxes a drag of `ids` may snap to: the main shape, every other part and every other group. Left out: the dragged
 * objects themselves, the members of a dragged group, and the group around a dragged part (its box contains the part).
 */
export function snapTargets(params: Pick<ShapeParams, 'parts' | 'groups'>, boxes: readonly Box[], groupBoxes: readonly Box[], ids: readonly number[]): Box[] {
  const groups = params.groups ?? [];
  const skipGroups = new Set<string>();
  for (const id of ids) {
    if (isGroupSel(id)) { const g = groups[groupIndexOf(id)]; if (g) skipGroups.add(g.id); } else { const g = params.parts[id]?.group; if (g !== undefined) skipGroups.add(g); }
  }
  const out: Box[] = [];
  params.parts.forEach((p, i) => {
    if (ids.includes(i) || (p.group !== undefined && skipGroups.has(p.group))) return;
    out.push(boxes[i] ?? null);
  });
  out.push(boxes[params.parts.length] ?? null); // the main shape
  groups.forEach((g, gi) => { if (!skipGroups.has(g.id)) out.push(groupBoxes[gi] ?? null); });
  return out;
}
