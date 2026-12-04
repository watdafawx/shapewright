// Small pure helpers for the sculpt editor's hover preview and brush (no DOM, no three).

import type { Grid } from '../gen/grid';
import { isExposed, type Faces } from '../gen/sculpt';

/**
 * Same result as gen/sculpt `sliceFaces`, but it only walks the one layer `axis = at` instead of every cell of the grid: the exposed
 * faces of that layer's cells that do not face along the axis (the ring a loop cut preview draws).
 */
export function layerSliceFaces(g: Grid, axis: number, at: number): Faces {
  const lo = [g.x0, g.y0, g.z0], size = [g.sx, g.sy, g.sz];
  const rel = at - lo[axis];
  if (rel < 0 || rel >= size[axis]) return new Int32Array(0);
  const [u, v] = [(axis + 1) % 3, (axis + 2) % 3];
  const out: number[] = [];
  const c = [0, 0, 0];
  c[axis] = at;
  for (let j = 0; j < size[v]; j++) {
    c[v] = lo[v] + j;
    for (let i = 0; i < size[u]; i++) {
      c[u] = lo[u] + i;
      if (g.get(c[0], c[1], c[2]) === 0) continue;
      for (let d = 0; d < 6; d++) if (d >> 1 !== axis && isExposed(g, c[0], c[1], c[2], d)) out.push(c[0], c[1], c[2], d);
    }
  }
  return Int32Array.from(out);
}

/**
 * Widens brush cells (x,y,z triples on faces of direction `d`) to a round footprint of `radius` cells (1 = the cell itself) in the
 * plane of the face. Duplicates are fine: the brush edit ignores repeats.
 */
export function brushFootprint(cells: readonly number[], d: number, radius: number): number[] {
  const r = Math.max(1, Math.round(radius)) - 1;
  if (r === 0) return cells.slice();
  const a = d >> 1, u = (a + 1) % 3, v = (a + 2) % 3;
  const out: number[] = [];
  for (let i = 0; i < cells.length; i += 3) {
    for (let dv = -r; dv <= r; dv++) {
      for (let du = -r; du <= r; du++) {
        if (du * du + dv * dv > r * r + r) continue; // round-ish: radius 2 is a plus with corners trimmed, 3 a disc
        const c = [cells[i], cells[i + 1], cells[i + 2]];
        c[u] += du; c[v] += dv;
        out.push(c[0], c[1], c[2]);
      }
    }
  }
  return out;
}
