import { parse } from '../gen/expr';
import type { ShapeParams } from '../gen/types';

/** Continuous occupancy; integer coordinates are block centers, each spanning +/- 0.5. */
export type Sampler = ((x: number, y: number, z: number) => boolean) & {
  around?: (x: number, y: number, z: number) => Sampler;
};

/** ShapeFields.java, including its strict/non-strict boundary comparisons. */
export function fieldOf(p: ShapeParams): Sampler | null {
  const r = p.size, v = p.values, int = (k: string) => Math.round(v[k]);
  const ellipse = (u: number, a: number, rx: number, ry: number) => u * u / (rx * rx) + a * a / (ry * ry) <= 1;
  switch (p.type) {
    case 'SPHERE': return (u, a, w) => Math.sqrt(u * u + a * a + w * w) < r + 0.5;
    case 'ELLIPSOID': {
      const rx = r + 0.5, ry = v.radius_z + 0.5, rz = v.radius_y + 0.5;
      return (u, a, w) => u * u / (rx * rx) + a * a / (ry * ry) + w * w / (rz * rz) <= 1;
    }
    case 'CYLINDER': return (u, a, w) => w >= -0.5 && w <= int('height') - 0.5 && Math.hypot(u, a) < r + 0.5;
    case 'ELLIPSE': {
      const rx = r + 0.5, ry = int('radius_z') + 0.5, wall = int('wall'), ix = rx - wall, iy = ry - wall;
      return (u, a, w) => w >= -0.5 && w <= int('height') - 0.5 && ellipse(u, a, rx, ry)
        && !(int('ellipse_mode') === 1 && ix > 0 && iy > 0 && ellipse(u, a, ix, iy));
    }
    case 'TORUS': return (u, a, w) => Math.hypot(Math.hypot(u, a) - r, w) < int('tube_radius') + 0.5;
    case 'CONE': {
      if (int('sides') >= 3) return null;
      const h = int('height');
      return (u, a, w) => w >= -0.5 && w <= h - 0.5 && Math.hypot(u, a) < r * (h - Math.max(0, w)) / h + 0.5;
    }
    case 'DOME': {
      if (p.hollow) return null;
      const rx = r + 0.5, rh = r * v.height_ratio + 0.5;
      return (u, a, w0) => {
        const w = int('flip') === 1 ? -w0 : w0;
        return w >= -0.5 && (u * u + a * a) / (rx * rx) + w * w / (rh * rh) <= 1;
      };
    }
    case 'CAPSULE': {
      const h = Math.max(int('height'), 1), low = r, high = h - 1 - r;
      return (u, a, w) => {
        if (w < -0.5 || w > h - 0.5) return false;
        const along = high >= low ? Math.max(low, Math.min(high, w)) : (low + high) / 2;
        return Math.sqrt(u * u + a * a + (w - along) * (w - along)) < r + 0.5;
      };
    }
    case 'WEDGE': {
      const rv = int('length'), h = int('height'), span = 2 * rv + 1;
      return (u, a, w) => w >= -0.5 && Math.abs(u) <= r + 0.5 && Math.abs(a) <= rv + 0.5
        && w <= Math.max(0, h * (1 - (a + rv + 0.5) / span) - 0.5);
    }
    case 'QUARTER_PIPE': {
      const rv = int('length'), h = int('height'), span = Math.max(1, 2 * rv);
      return (u, a, w) => {
        if (w < -0.5 || Math.abs(u) > r + 0.5 || Math.abs(a) > rv + 0.5) return false;
        const x = Math.max(0, Math.min(1, (a + rv) / span));
        const rise = 1 - Math.sqrt(Math.max(0, 1 - (1 - x) * (1 - x)));
        return w <= Math.max(0, h * rise - 0.5);
      };
    }
    case 'BEZIER_TUBE': return tube(p);
    case 'EQUATION': return equation(p);
    default: return null;
  }
}

function tube(p: ShapeParams): Sampler {
  const v = p.values, pt = [[0, 0, 0], [v.bz1_x, v.bz1_y, v.bz1_z], [v.bz2_x, v.bz2_y, v.bz2_z], [v.bz_end_x, v.bz_end_y, v.bz_end_z]];
  const reach = Math.max(0.5, p.size);
  let polygon = 0;
  for (let i = 0; i < 3; i++) polygon += Math.sqrt(Math.pow(pt[i + 1][0] - pt[i][0], 2)
    + Math.pow(pt[i + 1][1] - pt[i][1], 2) + Math.pow(pt[i + 1][2] - pt[i][2], 2));
  const steps = Math.min(4000, Math.max(16, Math.ceil(polygon * 4))), all = new Float64Array((steps + 1) * 3);
  for (let s = 0; s <= steps; s++) {
    const t = s / steps, m = 1 - t;
    for (let a = 0; a < 3; a++) all[3 * s + a] = m * m * m * pt[0][a] + 3 * m * m * t * pt[1][a]
      + 3 * m * t * t * pt[2][a] + t * t * t * pt[3][a];
  }
  const sampler = (list: Float64Array): Sampler => (u, a, w) => {
    for (let i = 0; i < list.length; i += 3) {
      const du = list[i] - u, dv = list[i + 1] - a, dw = list[i + 2] - w;
      if (du * du + dv * dv + dw * dw < reach * reach) return true;
    }
    return false;
  };
  const out = sampler(all);
  out.around = (u, a, w) => {
    const near = new Float64Array(all.length);
    let n = 0;
    for (let i = 0; i < all.length; i += 3) {
      const du = all[i] - u, dv = all[i + 1] - a, dw = all[i + 2] - w;
      if (du * du + dv * dv + dw * dw <= (reach + 1) * (reach + 1)) {
        near[n++] = all[i]; near[n++] = all[i + 1]; near[n++] = all[i + 2];
      }
    }
    return sampler(near.subarray(0, n));
  };
  return out;
}

function equation(p: ShapeParams): Sampler | null {
  const v = p.values, mode = Math.round(v.eq_mode), surface = mode >= 3;
  if (mode === 5) return null;
  let parsed;
  try { parsed = parse(p.schematic, surface); } catch { return null; }
  const rx = p.size, rv = Math.round(v.length), thick = Math.round(v.thickness), height = Math.round(v.height), scale = v.eq_scale;
  const { rhs, diff, relation } = parsed;
  if (surface) {
    let floor = Infinity;
    if (mode === 4) for (let u = -rx; u <= rx; u++) for (let a = -rv; a <= rv; a++) {
      const h = rhs(u / scale, a / scale, 0) * scale;
      if (Number.isFinite(h)) floor = Math.min(floor, h);
    }
    return (u, a, w) => {
      if (Math.abs(u) > rx + 0.5 || Math.abs(a) > rv + 0.5) return false;
      const h = rhs(u / scale, a / scale, 0) * scale;
      if (!Number.isFinite(h)) return false;
      const top = Math.max(-256, Math.min(256, h)) + 0.5;
      if (w > top) return false;
      if (mode === 4) return w >= floor - 0.5;
      const hx = rhs((u + 0.5) / scale, a / scale, 0) - rhs((u - 0.5) / scale, a / scale, 0);
      const hy = rhs(u / scale, (a + 0.5) / scale, 0) - rhs(u / scale, (a - 0.5) / scale, 0);
      const slope = Math.hypot(hx * scale, hy * scale), factor = Number.isNaN(slope) ? 1 : Math.sqrt(1 + slope * slope);
      return w >= top - thick * factor;
    };
  }
  const half = Math.max(0.25, thick / 2);
  return (u, a, w) => {
    if (w < -0.5 || w > height - 0.5 || Math.abs(u) > rx + 0.5 || Math.abs(a) > rv + 0.5) return false;
    const g = diff(u / scale, a / scale, 0);
    if (Number.isNaN(g)) return false;
    if (mode === 1 && relation !== '>' || mode === 0 && relation === '<') return g <= 0;
    if (mode === 2 || mode === 1 && relation === '>' || mode === 0 && relation === '>') return g >= 0;
    const gx = diff((u + 0.5) / scale, a / scale, 0) - diff((u - 0.5) / scale, a / scale, 0);
    const gy = diff(u / scale, (a + 0.5) / scale, 0) - diff(u / scale, (a - 0.5) / scale, 0);
    const slope = Math.hypot(gx, gy);
    return !Number.isNaN(slope) && (slope < 1e-12 ? Math.abs(g) < 1e-9 : Math.abs(g) / slope <= half);
  };
}
