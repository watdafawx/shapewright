// Swaps which shape plays the main role. Parts sit at offsets from the main shape's origin, so the swap shifts every other
// offset by the chosen part's, which leaves the build unchanged. A part inside a group first leaves it (its position gains the
// group's offset); the other groups move by the opposite of that world position, their members stay put inside them.

import { MAIN_LINK, mainAsPart, newPartId } from './instances';
import type { Group, ShapeParams } from './types';

/** values that turn or anchor the whole build, so they stay with the main slot */
const WHOLE = ['rotate_x', 'rotate_y', 'rotate_z', 'anchor', 'anchor_x', 'anchor_y', 'anchor_z'];
const LIMIT = 512;
const lim = (v: number): number => Math.max(-LIMIT, Math.min(LIMIT, v));
const overflows = (v: number): boolean => v < -LIMIT || v > LIMIT;

/** the group part `k` belongs to (undefined when ungrouped) */
function groupOf(p: ShapeParams, k: number): Group | undefined {
  const id = p.parts[k]?.group;
  return id === undefined ? undefined : p.groups?.find((g) => g.id === id);
}

/** where part `k` sits relative to the main origin once its group's offset is added (a plain offset; mirrors and mods are not part of it) */
export function partWorldOffset(p: ShapeParams, k: number): [number, number, number] {
  const q = p.parts[k], g = groupOf(p, k);
  return [q.x + (g?.x ?? 0), q.y + (g?.y ?? 0), q.z + (g?.z ?? 0)];
}

/** Why part `k` cannot become the main shape, or null when it can. */
export function promoteBlocker(p: ShapeParams, k: number): string | null {
  const part = p.parts[k];
  if (!part) return 'No such part.';
  const turned = ['rotate_x', 'rotate_y', 'rotate_z'].some((key) => (part.shape.values[key] ?? 0) !== 0);
  if (part.operation !== 'UNITE' || part.repeat > 1 || turned) return 'Only a plain Unite part (no repeat, no turn) can become the main shape.';
  // the main slot has no block override or camouflage of its own, so the swap would drop them
  if (part.block) return 'This part has its own block (' + part.block + '); the main shape cannot hold one. Clear the block on the part first.';
  if (part.camo) return 'This part has camouflage set; the main shape cannot hold it. Clear it first.';
  // leaving the group drops the group's mirror, modifiers and repeat for this part: only a plain group offset can be carried over
  const own = groupOf(p, k);
  if (own && (own.repeat > 1 || own.operation !== 'UNITE' || own.mirror && Object.values(own.mirror).some((v) => v !== undefined) || own.mods?.some((m) => m.on) || own.rx || own.ry || own.rz)) {
    return 'Its group has a mirror, modifiers, rotation, repeat or a non-Unite operation, which the main shape cannot hold. Move the part out of the group first.';
  }
  // every other offset is re-based on the chosen part and saturates at +-512, which would move that part
  const [cx, cy, cz] = partWorldOffset(p, k);
  for (let j = 0; j < p.parts.length; j++) {
    if (j === k || p.parts[j].group !== undefined) continue;
    const q = p.parts[j];
    if (overflows(q.x - cx) || overflows(q.y - cy) || overflows(q.z - cz)) return 'Another part would end up more than ' + LIMIT + ' blocks from the new main shape. Move it closer first.';
  }
  for (const g of p.groups ?? []) if (overflows(g.x - cx) || overflows(g.y - cy) || overflows(g.z - cz)) return 'A group would end up more than ' + LIMIT + ' blocks from the new main shape. Move it closer first.';
  return null;
}

/** A copy of `old` where part `k` is the main shape; the old main shape becomes part `k` (keepOld) or is dropped. Throws the promoteBlocker reason when the swap would lose something. */
export function promotePart(old: ShapeParams, k: number, keepOld: boolean): ShapeParams {
  const blocked = promoteBlocker(old, k);
  if (blocked) throw new Error(blocked);
  const chosen = old.parts[k];
  const [cx, cy, cz] = partWorldOffset(old, k);
  const next = JSON.parse(JSON.stringify(chosen.shape)) as ShapeParams;
  for (const key of WHOLE) if (key in old.values) next.values[key] = old.values[key];
  next.sizing = old.sizing;
  next.path = Int32Array.from(old.path);
  next.centerBlock = old.centerBlock;
  // ungrouped parts move by the opposite of the new origin; grouped ones sit inside their group, which moves instead
  next.parts = old.parts.filter((_, j) => j !== k).map((q) => (q.group !== undefined ? { ...q } : { ...q, x: lim(q.x - cx), y: lim(q.y - cy), z: lim(q.z - cz) }));
  if (old.groups?.length) next.groups = old.groups.map((g) => ({ ...JSON.parse(JSON.stringify(g)) as Group, x: lim(g.x - cx), y: lim(g.y - cy), z: lim(g.z - cz) }));
  const oldMainId = keepOld && next.parts.some(q => q.instanceOf === MAIN_LINK) ? newPartId(old.parts) : undefined;
  for (const part of next.parts) {
    if (part.instanceOf === MAIN_LINK) {
      if (oldMainId) part.instanceOf = oldMainId;
      else { delete part.instanceOf; delete part.instanceScale; }
    } else if (chosen.id && part.instanceOf === chosen.id) part.instanceOf = MAIN_LINK;
  }
  if (keepOld) {
    const prev = mainAsPart(old);
    if (oldMainId) prev.id = oldMainId;
    prev.x = lim(-cx); prev.y = lim(-cy); prev.z = lim(-cz);
    next.parts.splice(k, 0, prev);
  }
  return next;
}
