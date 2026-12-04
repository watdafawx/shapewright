// Blender-style modifiers on a finished shape (port of ShapeModifiers.java): taper, twist, shear, wave, bend, then
// grow/shrink, noise and decimate. Taper, twist, shear and wave work per layer by inverse mapping so walls stay
// solid; bend samples several points per block.

import { Grid } from './grid';
import { depthAxis, dilateAxis } from './transform';
import { toRad } from './mathx';
import type { ShapeParams } from './types';

const num = (p: ShapeParams, key: string): number => p.values[key];
const int = (p: ShapeParams, key: string): number => Math.round(p.values[key]);

/** True when any modifier would change the shape. */
export function modifiersActive(p: ShapeParams): boolean {
  return num(p, 'twist') !== 0 || num(p, 'taper') !== 0 || num(p, 'shear') !== 0 || num(p, 'wave') !== 0 || num(p, 'bend_angle') !== 0
    || int(p, 'grow') !== 0 || int(p, 'noise') !== 0 || int(p, 'decimate') !== 0;
}

function axisOf(p: ShapeParams): number {
  const choice = int(p, 'deform_axis');
  return choice === 0 ? depthAxis(p.orientation) : choice - 1;
}

/** The origin of the deform in the cells' own coordinates (start, middle or end along the axis, middle across it, plus offsets). */
export function modifierOrigin(g: Grid, p: ShapeParams): [number, number, number] {
  const b = g.tight();
  if (!b) return [0, 0, 0];
  const axis = axisOf(p);
  const o: [number, number, number] = [0, 0, 0];
  for (let i = 0; i < 3; i++) o[i] = (b.lo[i] + b.hi[i]) / 2.0;
  switch (int(p, 'deform_origin')) {
    case 1: o[axis] = (b.lo[axis] + b.hi[axis]) / 2.0; break;
    case 2: o[axis] = b.hi[axis]; break;
    default: o[axis] = b.lo[axis];
  }
  o[0] += int(p, 'origin_x');
  o[1] += int(p, 'origin_y');
  o[2] += int(p, 'origin_z');
  return o;
}

/** Applies the modifiers and puts the shape back on its base (the lowest block stays where it was). */
export function applyModifiers(g: Grid, p: ShapeParams, info?: { lift: number }): Grid {
  if (!modifiersActive(p)) return g;
  const before = g.tight();
  if (!before) return g;
  const out = deform(g, p);
  const after = out.tight();
  if (!after) return out;
  const lift = before.lo[1] - after.lo[1];
  if (info) info.lift = lift;
  return lift === 0 ? out : out.translate(0, lift, 0);
}

/** The raw deform, before the shape is put back on its base. */
export function deform(g: Grid, p: ShapeParams): Grid {
  const axis = axisOf(p);
  const origin = modifierOrigin(g, p);
  let out = g;
  if (num(p, 'twist') !== 0 || num(p, 'taper') !== 0 || num(p, 'shear') !== 0 || num(p, 'wave') !== 0) out = layerDeform(out, p, axis, origin);
  if (num(p, 'bend_angle') !== 0) out = bend(out, num(p, 'bend_angle'), axis, origin);
  const growBy = int(p, 'grow');
  if (growBy !== 0) out = grow(out, growBy);
  if (int(p, 'noise') !== 0) out = noise(out, int(p, 'noise'), int(p, 'seed'));
  if (int(p, 'decimate') !== 0) out = decimate(out, int(p, 'decimate'), int(p, 'seed'));
  return out;
}

// -- taper / twist / shear / wave ---------------------------------------------------------------------------------

function layerDeform(src: Grid, p: ShapeParams, axis: number, origin: number[]): Grid {
  const tb = src.tight();
  if (!tb) return src;
  const a = (axis + 1) % 3, b = (axis + 2) % 3;
  const lo = tb.lo, hi = tb.hi;
  const span = hi[axis] - lo[axis];
  const pa = origin[a], pb = origin[b];
  const taper = num(p, 'taper'), twist = num(p, 'twist'), shear = num(p, 'shear'), wave = num(p, 'wave'), waveLength = num(p, 'wave_length');

  const nl = hi[axis] - lo[axis] + 1;
  const scales = new Float64Array(nl), coss = new Float64Array(nl), sins = new Float64Array(nl), shifts = new Float64Array(nl);
  let reach = 1;
  for (let i = 0; i < nl; i++) {
    const t = lo[axis] + i;
    const s = span === 0 ? 0 : (t - origin[axis]) / span;
    const scale = Math.max(0.05, 1 - taper * s);
    const angle = toRad(twist * s);
    let shift = shear * s;
    if (wave !== 0 && waveLength > 0) shift += wave * Math.sin(2 * Math.PI * (t - origin[axis]) / waveLength);
    scales[i] = scale; coss[i] = Math.cos(angle); sins[i] = Math.sin(angle); shifts[i] = shift;
    reach = Math.max(reach, Math.ceil(scale) + 1);
  }

  const { d, sx, sy, sz } = src;
  const pv = [0, 0, 0], tv = [0, 0, 0];
  // Pass 1: where the blocks land (bounds of the candidates)
  let minA = Infinity, maxA = -Infinity, minB = Infinity, maxB = -Infinity;
  const target = (layer: number): void => {
    const da = (pv[a] - pa) * scales[layer], db = (pv[b] - pb) * scales[layer];
    tv[a] = Math.round(pa + da * coss[layer] - db * sins[layer] + shifts[layer]);
    tv[b] = Math.round(pb + da * sins[layer] + db * coss[layer]);
  };
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let i = 0; i < sx; i++) {
        if (d[row + i] === 0) continue;
        pv[0] = src.x0 + i; pv[1] = src.y0 + j; pv[2] = src.z0 + k;
        target(pv[axis] - lo[axis]);
        if (tv[a] < minA) minA = tv[a];
        if (tv[a] > maxA) maxA = tv[a];
        if (tv[b] < minB) minB = tv[b];
        if (tv[b] > maxB) maxB = tv[b];
      }
    }
  const rlo = [0, 0, 0], rhi = [0, 0, 0];
  rlo[axis] = lo[axis]; rhi[axis] = hi[axis];
  rlo[a] = minA - reach; rhi[a] = maxA + reach;
  rlo[b] = minB - reach; rhi[b] = maxB + reach;
  const out = Grid.box(rlo, rhi);
  const od = out.d, osx = out.sx, osz = out.sz;
  const idxOf = (x: number, y: number, z: number): number => ((y - rlo[1]) * osz + (z - rlo[2])) * osx + (x - rlo[0]);
  // Pass 2: mark, then grow the marks by `reach` across the axis
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let i = 0; i < sx; i++) {
        if (d[row + i] === 0) continue;
        pv[0] = src.x0 + i; pv[1] = src.y0 + j; pv[2] = src.z0 + k;
        tv[0] = pv[0]; tv[1] = pv[1]; tv[2] = pv[2];
        target(pv[axis] - lo[axis]);
        od[idxOf(tv[0], tv[1], tv[2])] = 1;
      }
    }
  dilateAxis(out, a, reach);
  dilateAxis(out, b, reach);

  // hit: does the block (offset by oa, ob inside its cell) map back into the original?
  const hit = (layer: number, oa: number, ob: number): boolean => {
    const scale = scales[layer], cos = coss[layer], sin = sins[layer];
    const da = pv[a] + oa - pa - shifts[layer], db = pv[b] + ob - pb;
    // Turn back, then undo the scale
    const ra = (da * cos + db * sin) / scale, rb = (-da * sin + db * cos) / scale;
    tv[0] = pv[0]; tv[1] = pv[1]; tv[2] = pv[2];
    tv[a] = Math.round(pa + ra);
    tv[b] = Math.round(pb + rb);
    return src.get(tv[0], tv[1], tv[2]) !== 0;
  };
  for (let j = 0; j < out.sy; j++)
    for (let k = 0; k < out.sz; k++) {
      const row = (j * osz + k) * osx;
      for (let i = 0; i < osx; i++) {
        if (od[row + i] === 0) continue;
        pv[0] = rlo[0] + i; pv[1] = rlo[1] + j; pv[2] = rlo[2] + k;
        const layer = pv[axis] - lo[axis];
        if (hit(layer, 0, 0)) continue;
        // Thin walls: count the block when enough of its corners land inside the original
        let hits = 0;
        for (let corner = 0; corner < 4; corner++) {
          const oa = (corner & 1) === 0 ? -0.3 : 0.3, ob = (corner & 2) === 0 ? -0.3 : 0.3;
          if (hit(layer, oa, ob)) hits++;
        }
        if (hits < 2) od[row + i] = 0;
      }
    }
  return out;
}

// -- bend -------------------------------------------------------------------------------------------------------------

/** Bends the axis into an arc of `degrees` over the shape's length, curving toward +a (the next axis). */
function bend(src: Grid, degrees: number, axis: number, origin: number[]): Grid {
  const tb = src.tight();
  if (!tb) return src;
  const a = (axis + 1) % 3;
  const lo = tb.lo, hi = tb.hi;
  const span = hi[axis] - lo[axis] + 1;
  const radius = span / toRad(degrees); // signed: negative curves toward -a
  const pa = origin[a];
  const n = Math.min(7, 3 + Math.trunc(Math.abs(degrees) / 45));
  const step = 1.0 / n;
  const nl = hi[axis] - lo[axis] + 1;
  // sin / cos of the bend angle for every layer and sample along the axis
  const sinT = new Float64Array(nl * n), cosT = new Float64Array(nl * n);
  for (let L = 0; L < nl; L++)
    for (let i = 0; i < n; i++) {
      const t = (lo[axis] + L) + (i - (n - 1) / 2.0) * step - origin[axis];
      const phi = t / radius;
      sinT[L * n + i] = Math.sin(phi);
      cosT[L * n + i] = Math.cos(phi);
    }
  const dOff = new Float64Array(n);
  for (let j = 0; j < n; j++) dOff[j] = (j - (n - 1) / 2.0) * step;

  const { d, sx, sy, sz } = src;
  const pv = [0, 0, 0], wv = [0, 0, 0];
  const sweep = (visit: (L: number) => void): void => {
    for (let j = 0; j < sy; j++)
      for (let k = 0; k < sz; k++) {
        const row = (j * sz + k) * sx;
        for (let i = 0; i < sx; i++) {
          if (d[row + i] === 0) continue;
          pv[0] = src.x0 + i; pv[1] = src.y0 + j; pv[2] = src.z0 + k;
          visit(pv[axis] - lo[axis]);
        }
      }
  };
  const land = (L: number, i: number, j: number): void => {
    const dd = pv[a] + dOff[j] - pa;
    const r = radius - dd;
    wv[0] = pv[0]; wv[1] = pv[1]; wv[2] = pv[2];
    wv[axis] = Math.round(origin[axis] + r * sinT[L * n + i]);
    wv[a] = Math.round(pa + radius - r * cosT[L * n + i]);
  };
  let l0 = Infinity, l1 = Infinity, l2 = Infinity, h0 = -Infinity, h1 = -Infinity, h2 = -Infinity;
  sweep(L => {
    for (let i = 0; i < n; i++)
      for (let j = 0; j < n; j++) {
        land(L, i, j);
        if (wv[0] < l0) l0 = wv[0];
        if (wv[0] > h0) h0 = wv[0];
        if (wv[1] < l1) l1 = wv[1];
        if (wv[1] > h1) h1 = wv[1];
        if (wv[2] < l2) l2 = wv[2];
        if (wv[2] > h2) h2 = wv[2];
      }
  });
  const out = Grid.box([l0, l1, l2], [h0, h1, h2]);
  const od = out.d, osx = out.sx, osz = out.sz;
  sweep(L => {
    for (let i = 0; i < n; i++)
      for (let j = 0; j < n; j++) {
        land(L, i, j);
        od[((wv[1] - l1) * osz + (wv[2] - l2)) * osx + (wv[0] - l0)] = 1;
      }
  });
  return out;
}

// -- grow, noise, decimate ---------------------------------------------------------------------------------------

/** Dilates (amount > 0) or erodes (< 0) by that many blocks, face neighbors each step. */
function grow(src: Grid, amount: number): Grid {
  const tb = src.tight();
  if (!tb) return src;
  const steps = Math.abs(amount);
  const pad = steps + 1;
  const lo = [tb.lo[0] - pad, tb.lo[1] - pad, tb.lo[2] - pad], hi = [tb.hi[0] + pad, tb.hi[1] + pad, tb.hi[2] + pad];
  let cur = Grid.box(lo, hi);
  for (let j = 0; j < src.sy; j++)
    for (let k = 0; k < src.sz; k++) {
      const row = (j * src.sz + k) * src.sx;
      for (let i = 0; i < src.sx; i++)
        if (src.d[row + i] !== 0) cur.d[((src.y0 + j - lo[1]) * cur.sz + (src.z0 + k - lo[2])) * cur.sx + (src.x0 + i - lo[0])] = 1;
    }
  const { sx, sy, sz } = cur;
  const sxz = sx * sz, total = sx * sy * sz;
  let a = cur.d, b = new Uint8Array(total);
  for (let step = 0; step < steps; step++) {
    b.fill(0);
    if (amount > 0) {
      for (let i = sxz; i < total - sxz; i++) {
        if (a[i] !== 0) { b[i] = 1; continue; }
        if (a[i - 1] !== 0 || a[i + 1] !== 0 || a[i - sx] !== 0 || a[i + sx] !== 0 || a[i - sxz] !== 0 || a[i + sxz] !== 0) b[i] = 1;
      }
    } else {
      for (let i = sxz; i < total - sxz; i++)
        if (a[i] !== 0 && a[i - 1] !== 0 && a[i + 1] !== 0 && a[i - sx] !== 0 && a[i + sx] !== 0 && a[i - sxz] !== 0 && a[i + sxz] !== 0) b[i] = 1;
    }
    const t = a; a = b; b = t;
    // Java stops when the set runs empty; an empty set stays empty, so nothing to do
  }
  cur = new Grid(lo[0], lo[1], lo[2], sx, sy, sz, a);
  return cur.cropped();
}

function hash(x: number, y: number, z: number, seed: number): number {
  let h = (Math.imul(x, 374761393) + Math.imul(y, 668265263) + Math.imul(z, 1274126177) + Math.imul(seed, 1103515245)) | 0;
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  h ^= h >>> 16;
  return h & 0x7fffffff;
}

/** Pushes every block up to `amount` blocks along each axis, hashed from its position so it never changes. */
function noise(src: Grid, amount: number, seed: number): Grid {
  const tb = src.tight();
  if (!tb) return src;
  const lo = [tb.lo[0] - amount, tb.lo[1] - amount, tb.lo[2] - amount], hi = [tb.hi[0] + amount, tb.hi[1] + amount, tb.hi[2] + amount];
  const out = Grid.box(lo, hi);
  const span = 2 * amount + 1;
  const { d, sx, sy, sz } = src;
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let i = 0; i < sx; i++) {
        if (d[row + i] === 0) continue;
        const x = src.x0 + i, y = src.y0 + j, z = src.z0 + k;
        const h = hash(x, y, z, seed);
        const dx = (h % span) - amount, dy = (Math.floor(h / span) % span) - amount, dz = (Math.floor(h / (span * span)) % span) - amount;
        out.d[((y + dy - lo[1]) * out.sz + (z + dz - lo[2])) * out.sx + (x + dx - lo[0])] = 1;
      }
    }
  return out.cropped();
}

/** Drops `percent` of the blocks, chosen by hash (weathered, crumbling look). */
function decimate(src: Grid, percent: number, seed: number): Grid {
  const out = new Grid(src.x0, src.y0, src.z0, src.sx, src.sy, src.sz);
  const { d, sx, sy, sz } = src;
  const s2 = seed + 7919;
  for (let j = 0; j < sy; j++)
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      for (let i = 0; i < sx; i++) {
        if (d[row + i] === 0) continue;
        if (hash(src.x0 + i, src.y0 + j, src.z0 + k, s2) % 100 >= percent) out.d[row + i] = 1;
      }
    }
  return out;
}
