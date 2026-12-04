// Whole-shape transforms on grids: turning (ShapeGenerator.rotateLabeled), repeating around an axis
// (repeatAround) and the anchor move. All of them find result blocks by inverse mapping like the Java code, so
// walls stay solid; the candidate sets are rebuilt as marked voxels instead of hash sets.

import { Grid } from './grid';
import { fdiv, toRad } from './mathx';

/** The axis a shape's face looks along: up for flat shapes, through the face for upright ones (0 x, 1 y, 2 z). */
export function depthAxis(orientation: string): number {
  return orientation === 'FLAT' ? 1 : orientation === 'UPRIGHT_NS' ? 2 : 0;
}

/** Middle of the cells' bounding box (half-block values for even spans). */
export function center(g: Grid): [number, number, number] {
  const b = g.tight();
  if (!b) return [0, 0, 0];
  return [(b.lo[0] + b.hi[0]) / 2.0, (b.lo[1] + b.hi[1]) / 2.0, (b.lo[2] + b.hi[2]) / 2.0];
}

/** Grows the marks of one axis by `r` in both directions (a line dilation), in place. */
export function dilateAxis(g: Grid, axis: number, r: number): void {
  if (r <= 0 || g.d.length === 0) return;
  const { sx, sy, sz } = g;
  const src = g.d.slice();
  const d = g.d;
  const stride = axis === 0 ? 1 : axis === 1 ? sx * sz : sx;
  const extent = axis === 0 ? sx : axis === 1 ? sy : sz;
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let i = 0; i < sx; i++) {
        const idx = row + i;
        if (src[idx] === 0) continue;
        const c = axis === 0 ? i : axis === 1 ? j : k;
        const lo = Math.max(-r, -c), hi = Math.min(r, extent - 1 - c);
        for (let e = lo; e <= hi; e++) d[idx + e * stride] = 1;
      }
    }
}

// -- rotation -----------------------------------------------------------------------------------------------------

// Exact values at quarter turns keep 90 degree rotations free of rounding error
function cosD(degrees: number): number {
  const d = ((degrees % 360) + 360) % 360;
  if (d === 0) return 1;
  if (d === 90 || d === 270) return 0;
  if (d === 180) return -1;
  return Math.cos(toRad(degrees));
}

function sinD(degrees: number): number {
  const d = ((degrees % 360) + 360) % 360;
  if (d === 0 || d === 180) return 0;
  if (d === 90) return 1;
  if (d === 270) return -1;
  return Math.sin(toRad(degrees));
}

function multiply(a: number[], b: number[]): number[] {
  const out = [0, 0, 0, 0, 0, 0, 0, 0, 0];
  for (let i = 0; i < 3; i++)
    for (let j = 0; j < 3; j++) {
      let s = 0;
      for (let k = 0; k < 3; k++) s += a[i * 3 + k] * b[k * 3 + j];
      out[i * 3 + j] = s;
    }
  return out;
}

/** R = Rz * Ry * Rx for angles in degrees, row-major. */
export function rotationMatrix(rx: number, ry: number, rz: number): number[] {
  const x = [1, 0, 0, 0, cosD(rx), -sinD(rx), 0, sinD(rx), cosD(rx)];
  const y = [cosD(ry), 0, sinD(ry), 0, 1, 0, -sinD(ry), 0, cosD(ry)];
  const z = [cosD(rz), -sinD(rz), 0, sinD(rz), cosD(rz), 0, 0, 0, 1];
  return multiply(z, multiply(y, x));
}

export function isIdentityTurn(rx: number, ry: number, rz: number): boolean {
  return rx % 360 === 0 && ry % 360 === 0 && rz % 360 === 0;
}

/**
 * Turns cells around their bounding-box center by the given degrees (X, then Y, then Z), keeping the lowest layer
 * where it was. Every block of the result is looked up in the original shape (inverse mapping); quarter turns are
 * exact, other angles also count a block when enough of its corners fall inside the original. Labels (cell
 * values) come from the original block a result block maps back to.
 */
export function rotateGrid(g: Grid, rx: number, ry: number, rz: number, info?: { dy: number }): Grid {
  if (isIdentityTurn(rx, ry, rz)) return g;
  const tb = g.tight();
  if (!tb) return g;
  const m = rotationMatrix(rx, ry, rz);
  const exact = rx % 90 === 0 && ry % 90 === 0 && rz % 90 === 0;
  const lo = tb.lo, hi = tb.hi;
  // A whole-block pivot keeps quarter turns exact (no half-block rounding)
  const c0 = fdiv(lo[0] + hi[0], 2), c1 = fdiv(lo[1] + hi[1], 2), c2 = fdiv(lo[2] + hi[2], 2);
  const reach = exact ? 0 : 1;

  const m00 = m[0], m01 = m[1], m02 = m[2], m10 = m[3], m11 = m[4], m12 = m[5], m20 = m[6], m21 = m[7], m22 = m[8];

  // Region that holds every forward-mapped block plus its neighbours
  let rl0 = Infinity, rl1 = Infinity, rl2 = Infinity, rh0 = -Infinity, rh1 = -Infinity, rh2 = -Infinity;
  for (let corner = 0; corner < 8; corner++) {
    const dx = ((corner & 1) ? hi[0] : lo[0]) - c0, dy = ((corner & 2) ? hi[1] : lo[1]) - c1, dz = ((corner & 4) ? hi[2] : lo[2]) - c2;
    const q0 = m00 * dx + m01 * dy + m02 * dz + c0, q1 = m10 * dx + m11 * dy + m12 * dz + c1, q2 = m20 * dx + m21 * dy + m22 * dz + c2;
    if (q0 < rl0) rl0 = q0;
    if (q0 > rh0) rh0 = q0;
    if (q1 < rl1) rl1 = q1;
    if (q1 > rh1) rh1 = q1;
    if (q2 < rl2) rl2 = q2;
    if (q2 > rh2) rh2 = q2;
  }
  const margin = 1 + reach;
  const x0 = Math.floor(rl0) - margin, y0 = Math.floor(rl1) - margin, z0 = Math.floor(rl2) - margin;
  const out = new Grid(x0, y0, z0, Math.ceil(rh0) + margin - x0 + 1, Math.ceil(rh1) + margin - y0 + 1, Math.ceil(rh2) + margin - z0 + 1);
  const od = out.d, osx = out.sx, osz = out.sz;

  // Mark where each original block lands
  {
    const { d, sx, sy, sz } = g;
    for (let j = 0; j < sy; j++) {
      const y = g.y0 + j - c1;
      for (let k = 0; k < sz; k++) {
        const z = g.z0 + k - c2, row = (j * sz + k) * sx;
        for (let i = 0; i < sx; i++) {
          if (d[row + i] === 0) continue;
          const x = g.x0 + i - c0;
          const tx = Math.round(m00 * x + m01 * y + m02 * z + c0), ty = Math.round(m10 * x + m11 * y + m12 * z + c1), tz = Math.round(m20 * x + m21 * y + m22 * z + c2);
          od[((ty - y0) * osz + (tz - z0)) * osx + (tx - x0)] = 1;
        }
      }
    }
  }
  if (reach > 0) {
    dilateAxis(out, 0, reach);
    dilateAxis(out, 1, reach);
    dilateAxis(out, 2, reach);
  }

  // labelAt: turn a point back into the original frame (m transposed) and look it up
  const labelAt = (x: number, y: number, z: number): number => {
    const dx = x - c0, dy = y - c1, dz = z - c2;
    return g.get(Math.round(m00 * dx + m10 * dy + m20 * dz + c0), Math.round(m01 * dx + m11 * dy + m21 * dz + c1),
      Math.round(m02 * dx + m12 * dy + m22 * dz + c2));
  };

  for (let j = 0; j < out.sy; j++)
    for (let k = 0; k < out.sz; k++) {
      const row = (j * osz + k) * osx;
      for (let i = 0; i < osx; i++) {
        if (od[row + i] === 0) continue;
        const x = x0 + i, y = y0 + j, z = z0 + k;
        let label = labelAt(x, y, z);
        if (label === 0 && !exact) {
          let hits = 0, first = 0;
          for (let corner = 0; corner < 8; corner++) {
            const ox = (corner & 1) === 0 ? -0.3 : 0.3, oy = (corner & 2) === 0 ? -0.3 : 0.3, oz = (corner & 4) === 0 ? -0.3 : 0.3;
            const l = labelAt(x + ox, y + oy, z + oz);
            if (l !== 0) {
              hits++;
              if (first === 0) first = l;
            }
          }
          if (hits >= 3) label = first;
        }
        od[row + i] = label;
      }
    }
  const ob = out.tight();
  if (!ob) return Grid.empty();
  if (info) info.dy = lo[1] - ob.lo[1];
  out.translate(0, lo[1] - ob.lo[1], 0);
  return out.cropped();
}

// -- repeat around an axis -----------------------------------------------------------------------------------------

/**
 * The cells plus `count - 1` copies turned evenly around the given axis through the pivot (a part repeated around
 * the main shape: spokes, pillars, teeth). Copies are found by inverse mapping so turned copies stay solid.
 */
export function repeatAround(g: Grid, count: number, axis: number, pivot: number[]): Grid {
  if (count <= 1) return g;
  const tb = g.tight();
  if (!tb) return g;
  const a = (axis + 1) % 3, b = (axis + 2) % 3;
  const pa = pivot[a], pb = pivot[b];
  // Everything stays within R of the axis, so one region fits the original and every copy
  let R = 0;
  for (let corner = 0; corner < 4; corner++) {
    const da = ((corner & 1) ? tb.hi[a] : tb.lo[a]) - pa, db = ((corner & 2) ? tb.hi[b] : tb.lo[b]) - pb;
    R = Math.max(R, Math.sqrt(da * da + db * db));
  }
  R = Math.ceil(R) + 3;
  const lo = [0, 0, 0], hi = [0, 0, 0];
  lo[axis] = tb.lo[axis]; hi[axis] = tb.hi[axis];
  lo[a] = Math.floor(pa - R); hi[a] = Math.ceil(pa + R);
  lo[b] = Math.floor(pb - R); hi[b] = Math.ceil(pb + R);
  const out = Grid.box(lo, hi);
  const marks = Grid.box(lo, hi);
  const od = out.d, md = marks.d;
  const sx = out.sx, sz = out.sz, sy = out.sy;
  const idxOf = (x: number, y: number, z: number): number => ((y - lo[1]) * sz + (z - lo[2])) * sx + (x - lo[0]);

  // the original cells
  for (let j = 0; j < g.sy; j++)
    for (let k = 0; k < g.sz; k++) {
      const row = (j * g.sz + k) * g.sx;
      for (let i = 0; i < g.sx; i++) if (g.d[row + i] !== 0) od[idxOf(g.x0 + i, g.y0 + j, g.z0 + k)] = 1;
    }

  const v = [0, 0, 0], t = [0, 0, 0];
  for (let kk = 1; kk < count; kk++) {
    const angle = toRad(360.0 * kk / count);
    let cos = Math.cos(angle), sin = Math.sin(angle);
    if (Math.abs(cos) < 1e-9) cos = 0;
    if (Math.abs(sin) < 1e-9) sin = 0;
    md.fill(0);
    for (let j = 0; j < g.sy; j++)
      for (let k = 0; k < g.sz; k++) {
        const row = (j * g.sz + k) * g.sx;
        for (let i = 0; i < g.sx; i++) {
          if (g.d[row + i] === 0) continue;
          v[0] = g.x0 + i; v[1] = g.y0 + j; v[2] = g.z0 + k;
          const da = v[a] - pa, db = v[b] - pb;
          t[0] = v[0]; t[1] = v[1]; t[2] = v[2];
          t[a] = Math.round(pa + da * cos - db * sin);
          t[b] = Math.round(pb + da * sin + db * cos);
          md[idxOf(t[0], t[1], t[2])] = 1;
        }
      }
    dilateAxis(marks, a, 1);
    dilateAxis(marks, b, 1);
    for (let j = 0; j < sy; j++)
      for (let k = 0; k < sz; k++) {
        const row = (j * sz + k) * sx;
        for (let i = 0; i < sx; i++) {
          if (md[row + i] === 0) continue;
          v[0] = lo[0] + i; v[1] = lo[1] + j; v[2] = lo[2] + k;
          const da = v[a] - pa, db = v[b] - pb;
          t[0] = v[0]; t[1] = v[1]; t[2] = v[2];
          t[a] = Math.round(pa + da * cos + db * sin); // turned back
          t[b] = Math.round(pb - da * sin + db * cos);
          if (g.get(t[0], t[1], t[2]) !== 0) od[row + i] = 1;
        }
      }
  }
  return out.cropped();
}

// -- anchor ---------------------------------------------------------------------------------------------------------

/**
 * Moves the finished shape so the chosen anchor point (0 base center, 1 center, 2 top center, 3 lowest corner),
 * shifted by the anchor offsets, lands on the placement point. The default leaves it as it is.
 */
export function moveAnchor(g: Grid, mode: number, ox: number, oy: number, oz: number): Grid {
  if (mode === 0 && ox === 0 && oy === 0 && oz === 0) return g;
  const b = g.tight();
  if (!b) return g;
  const lo = b.lo, hi = b.hi;
  let ax = 0, ay = 0, az = 0;
  switch (mode) {
    case 1: ax = fdiv(lo[0] + hi[0], 2); ay = fdiv(lo[1] + hi[1], 2); az = fdiv(lo[2] + hi[2], 2); break;
    case 2: ax = fdiv(lo[0] + hi[0], 2); ay = hi[1]; az = fdiv(lo[2] + hi[2], 2); break;
    case 3: ax = lo[0]; ay = lo[1]; az = lo[2]; break;
    default: break;
  }
  return g.translate(-(ax + ox), -(ay + oy), -(az + oz));
}
