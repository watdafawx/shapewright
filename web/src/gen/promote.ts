// Swaps which shape plays the main role. Parts sit at offsets from the main shape's origin, so the swap shifts every other
// offset by the chosen part's, which leaves the build unchanged.

import { defaultParams } from './params';
import type { ShapeParams } from './types';

/** values that turn or anchor the whole build, so they stay with the main slot */
const WHOLE = ['rotate_x', 'rotate_y', 'rotate_z', 'anchor', 'anchor_x', 'anchor_y', 'anchor_z'];
const LIMIT = 512;
const lim = (v: number): number => Math.max(-LIMIT, Math.min(LIMIT, v));

/** Why part `k` cannot become the main shape, or null when it can. */
export function promoteBlocker(p: ShapeParams, k: number): string | null {
  const part = p.parts[k];
  if (!part) return 'No such part.';
  const turned = ['rotate_x', 'rotate_y', 'rotate_z'].some((key) => (part.shape.values[key] ?? 0) !== 0);
  if (part.operation !== 'UNITE' || part.repeat > 1 || turned) return 'Only a plain Unite part (no repeat, no turn) can become the main shape.';
  return null;
}

/** A copy of `old` where part `k` is the main shape; the old main shape becomes part `k` (keepOld) or is dropped. */
export function promotePart(old: ShapeParams, k: number, keepOld: boolean): ShapeParams {
  const chosen = old.parts[k];
  const next = JSON.parse(JSON.stringify(chosen.shape)) as ShapeParams;
  for (const key of WHOLE) if (key in old.values) next.values[key] = old.values[key];
  next.orientation = old.orientation;
  next.sizing = old.sizing;
  next.path = Array.from(old.path);
  next.centerBlock = old.centerBlock;
  next.parts = old.parts.filter((_, j) => j !== k).map((q) => ({ ...q, x: lim(q.x - chosen.x), y: lim(q.y - chosen.y), z: lim(q.z - chosen.z) }));
  if (keepOld) {
    const prev = JSON.parse(JSON.stringify({ ...old, path: Array.from(old.path) })) as ShapeParams;
    prev.parts = [];
    const fresh = defaultParams(prev.type).values;
    for (const key of WHOLE) if (key in prev.values) prev.values[key] = fresh[key] ?? 0;
    prev.centerBlock = '';
    next.parts.splice(k, 0, { shape: prev, operation: 'UNITE', x: lim(-chosen.x), y: lim(-chosen.y), z: lim(-chosen.z), block: '', repeat: 1, camo: '' });
  }
  return next;
}
