// Drag preview split: while objects are dragged, the build is shown as two meshes. "rest" (everything but the dragged parts)
// is generated once when the drag begins; "moving" (only the dragged parts) is regenerated per step, or for a plain move
// just shifted on the GPU (moveOnlyDelta). Exact only where the parts do not interact: every part and group unites, no
// instances, the main shape is unturned and unanchored (so a part's offset never moves the rest), and a group whose
// members are split up has no effect that reads its member set. Anything else keeps the full rebuild (splitPlan = null).

import { groupIndexOf, isGroupSel } from '../ui/groupSel';
import type { PartBox } from './index';
import type { Group, ShapeParams } from './types';

const MAIN_SEL = -2; // ui/partGizmo.ts

const TURN_KEYS = ['rotate_x', 'rotate_y', 'rotate_z', 'anchor', 'anchor_x', 'anchor_y', 'anchor_z'] as const;

/** a group whose result depends on which members it has (mods, mirror, repeat, turn about its pivot) */
const groupReadsMembers = (g: Group): boolean =>
  !!(g.mods?.some((m) => m.on !== false) || g.mirror || (g.repeat ?? 1) > 1 || g.rx || g.ry || g.rz);

/**
 * The part indices to split off for a drag of selection `ids` (part indices, group selections), or null when the split would
 * not show the build exactly (see the file comment). The main shape cannot be split off.
 */
export function splitPlan(p: ShapeParams, ids: readonly number[]): number[] | null {
  if (!ids.length || ids.includes(MAIN_SEL) || p.sizing === 'PATH') return null;
  if (TURN_KEYS.some((k) => (p.values[k] ?? 0) !== 0)) return null;
  const groups = p.groups ?? [];
  if (p.parts.some((q) => q.operation !== 'UNITE' || q.instanceOf !== undefined)) return null;
  if (groups.some((g) => g.operation !== 'UNITE' || g.instanceOf !== undefined)) return null;
  const drag = new Set<number>();
  for (const id of ids) {
    if (isGroupSel(id)) {
      const g = groups[groupIndexOf(id)];
      if (!g) return null;
      p.parts.forEach((q, i) => { if (q.group === g.id) drag.add(i); });
    } else if (id >= 0 && id < p.parts.length) drag.add(id);
    else return null;
  }
  if (!drag.size) return null;
  // a group split between both sides must not depend on its member set
  for (const g of groups) {
    const members = p.parts.map((q, i) => (q.group === g.id ? i : -1)).filter((i) => i >= 0);
    const moved = members.filter((i) => drag.has(i)).length;
    if (moved > 0 && moved < members.length && groupReadsMembers(g)) return null;
  }
  return [...drag].sort((a, b) => a - b);
}

/** `rest`: the build without the parts in `drag`; `moving`: only those parts (the main shape hidden, so it adds no cells). */
export function splitParams(p: ShapeParams, drag: readonly number[]): { rest: ShapeParams; moving: ShapeParams } {
  const set = new Set(drag);
  const rest: ShapeParams = { ...p, parts: p.parts.filter((_, i) => !set.has(i)) };
  const moving: ShapeParams = { ...p, hidden: true, parts: p.parts.filter((_, i) => set.has(i)) };
  return { rest, moving };
}

/** Puts the boxes of the two halves back in full-build order: parts, then the main shape last (as generateWithBoxes gives them). */
export function mergeBoxes(p: ShapeParams, drag: readonly number[], rest: readonly (PartBox | null)[], moving: readonly (PartBox | null)[],
  restGroups: readonly (PartBox | null)[], movingGroups: readonly (PartBox | null)[]): { boxes: (PartBox | null)[]; groupBoxes: (PartBox | null)[] } {
  const set = new Set(drag);
  const boxes: (PartBox | null)[] = [];
  let r = 0, m = 0;
  for (let i = 0; i < p.parts.length; i++) boxes.push(set.has(i) ? moving[m++] ?? null : rest[r++] ?? null);
  boxes.push(rest[rest.length - 1] ?? null);
  const groupBoxes = (p.groups ?? []).map((g, gi) => {
    const members = p.parts.map((q, i) => (q.group === g.id ? i : -1)).filter((i) => i >= 0);
    const all = members.length > 0 && members.every((i) => set.has(i));
    return (all ? movingGroups[gi] : restGroups[gi]) ?? null;
  });
  return { boxes, groupBoxes };
}

/** the offset fields, zeroed: what a pure translation of the finished cells may change */
const placementOnly = (): { x: number; y: number; z: number } => ({ x: 0, y: 0, z: 0 });

/**
 * The world shift that turns the moving mesh generated for `base` into the one `next` would build, when the only change is
 * the offset of the dragged parts (or of groups whose members are all dragged) by the same amount, and nothing reflects about
 * a fixed plane. Null when `next` needs a rebuild of the moving half.
 */
export function moveOnlyDelta(base: ShapeParams, next: ShapeParams, drag: readonly number[]): [number, number, number] | null {
  if (base.parts.length !== next.parts.length || (base.groups?.length ?? 0) !== (next.groups?.length ?? 0)) return null;
  const set = new Set(drag);
  const groups = base.groups ?? [];
  const whole = new Set(groups.filter((g) => { const m = base.parts.map((q, i) => (q.group === g.id ? i : -1)).filter((i) => i >= 0); return m.length > 0 && m.every((i) => set.has(i)); }).map((g) => g.id));
  // everything but the dragged offsets must be identical
  const strip = (p: ShapeParams): string => JSON.stringify({
    ...p,
    path: Array.from(p.path ?? []),
    parts: p.parts.map((q, i) => (set.has(i) ? { ...q, ...placementOnly() } : q)),
    groups: (p.groups ?? []).map((g) => (whole.has(g.id) ? { ...g, ...placementOnly() } : g)),
  });
  if (strip(base) !== strip(next)) return null;
  let d: [number, number, number] | null = null;
  for (const i of drag) {
    const a = base.parts[i], b = next.parts[i];
    const ga = groups.find((g) => g.id === a.group), gb = (next.groups ?? []).find((g) => g.id === b.group);
    // a part inside a turned group moves in the group's frame; a part or group mirror reflects about a plane that stays put
    const own = [b.x - a.x, b.y - a.y, b.z - a.z];
    if ((own[0] || own[1] || own[2]) && ga && (ga.rx || ga.ry || ga.rz)) return null;
    // repeat copies step out from the main shape's middle, so they do not just shift either
    if (a.shape.mirror || ga?.mirror || (a.repeat ?? 1) > 1 || (ga?.repeat ?? 1) > 1) return null;
    const w: [number, number, number] = [own[0] + (gb?.x ?? 0) - (ga?.x ?? 0), own[1] + (gb?.y ?? 0) - (ga?.y ?? 0), own[2] + (gb?.z ?? 0) - (ga?.z ?? 0)];
    if (!d) d = w;
    else if (d[0] !== w[0] || d[1] !== w[1] || d[2] !== w[2]) return null;
  }
  return d;
}
