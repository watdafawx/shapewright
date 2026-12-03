/**
 * Blockstate rotation / mirroring. A transform is a 3x3 signed permutation matrix (row-major) acting on
 * (x, y, z) = (east, up, south). transformState() rewrites the properties of one state string so that
 * rotated stairs, logs, doors, fences, signs, rails ... still point the right way.
 *
 * Conventions (all angles are quarter turns):
 *   rotY(1): clockwise seen from above, north -> east -> south -> west.
 *   rotX(1): seen from the east looking west, clockwise: up -> north, south -> up.
 *   rotZ(1): seen from the south looking north, clockwise: up -> east, east -> down.
 */

import { formatState, parseState } from './grid.js';
import type { Axis } from './grid.js';

export type Mat = readonly number[];

export const IDENTITY: Mat = [1, 0, 0, 0, 1, 0, 0, 0, 1];

export function matMul(a: Mat, b: Mat): Mat {
  const r = new Array<number>(9);
  for (let i = 0; i < 3; i++) {
    for (let j = 0; j < 3; j++) {
      r[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j];
    }
  }
  return r;
}

const ROT_Y1: Mat = [0, 0, -1, 0, 1, 0, 1, 0, 0];
const ROT_X1: Mat = [1, 0, 0, 0, 0, 1, 0, -1, 0];
const ROT_Z1: Mat = [0, 1, 0, -1, 0, 0, 0, 0, 1];

function matPow(m: Mat, k: number): Mat {
  let r = IDENTITY;
  const n = ((k % 4) + 4) % 4;
  for (let i = 0; i < n; i++) r = matMul(m, r);
  return r;
}

export function matRotY(k: number): Mat {
  return matPow(ROT_Y1, k);
}
export function matRotX(k: number): Mat {
  return matPow(ROT_X1, k);
}
export function matRotZ(k: number): Mat {
  return matPow(ROT_Z1, k);
}
export function matRot(axis: Axis, k: number): Mat {
  return axis === 'x' ? matRotX(k) : axis === 'y' ? matRotY(k) : matRotZ(k);
}
export function matFlip(axis: Axis): Mat {
  return axis === 'x' ? [-1, 0, 0, 0, 1, 0, 0, 0, 1] : axis === 'y' ? [1, 0, 0, 0, -1, 0, 0, 0, 1] : [1, 0, 0, 0, 1, 0, 0, 0, -1];
}

export function matDet(m: Mat): number {
  return (
    m[0] * (m[4] * m[8] - m[5] * m[7]) - m[1] * (m[3] * m[8] - m[5] * m[6]) + m[2] * (m[3] * m[7] - m[4] * m[6])
  );
}

export function matIsIdentity(m: Mat): boolean {
  for (let i = 0; i < 9; i++) if (m[i] !== IDENTITY[i]) return false;
  return true;
}

// ---------------------------------------------------------------------------------------------
// directions
// ---------------------------------------------------------------------------------------------

const DIR_VEC: Record<string, readonly [number, number, number]> = {
  north: [0, 0, -1],
  south: [0, 0, 1],
  east: [1, 0, 0],
  west: [-1, 0, 0],
  up: [0, 1, 0],
  down: [0, -1, 0],
};

function vecName(x: number, y: number, z: number): string | null {
  if (y === 0 && x === 0) return z < 0 ? 'north' : z > 0 ? 'south' : null;
  if (y === 0 && z === 0) return x > 0 ? 'east' : 'west';
  if (x === 0 && z === 0) return y > 0 ? 'up' : 'down';
  return null;
}

function mapDir(m: Mat, name: string): string | null {
  const d = DIR_VEC[name];
  if (!d) return null;
  return vecName(m[0] * d[0] + m[1] * d[1] + m[2] * d[2], m[3] * d[0] + m[4] * d[1] + m[5] * d[2], m[6] * d[0] + m[7] * d[1] + m[8] * d[2]);
}

function isVertical(name: string): boolean {
  return name === 'up' || name === 'down';
}

/** Blocks whose `facing` may legally be up/down (besides the four horizontals). */
const VERTICAL_FACING =
  /piston|observer|dispenser|dropper|barrel|end_rod|lightning_rod|amethyst|bud$|cluster$|command_block|shulker_box|crafter|sculk_sensor/;
/** Blocks with six boolean/enum connection properties (vertical ones included). */
const MULTIFACE = /(^|:)(vine|glow_lichen|sculk_vein|resin_clump|chorus_plant|fire)$/;

const HORIZ_KEYS = ['north', 'east', 'south', 'west'];
const RAIL_SHAPE = /^(ascending_)?(north|east|south|west)(_(north|east|south|west))?$/;
const STAIR_SHAPE = /^(inner|outer)_(left|right)$/;

const enum YMode {
  Keep,
  Invert,
  Side,
}

function swapLR(v: string): string {
  return v === 'left' ? 'right' : v === 'right' ? 'left' : v;
}
function swapTB(v: string): string {
  return v === 'top' ? 'bottom' : v === 'bottom' ? 'top' : v;
}

/**
 * Rotates / mirrors the properties of one blockstate string. Unknown properties are left alone.
 * Returns the canonical state string (properties sorted).
 */
export function transformState(state: string, m: Mat): string {
  const ps = parseState(state);
  if (ps.props.length === 0) return ps.id;
  const id = ps.id;
  const y = m[4];
  const yMode: YMode = y === 1 ? YMode.Keep : y === -1 ? YMode.Invert : YMode.Side;
  const chiral = yMode !== YMode.Side && m[0] * m[8] - m[2] * m[6] < 0;
  const multiface = MULTIFACE.test(id);

  const out: Array<[string, string]> = [];
  // connection keys collected and permuted at the end
  const conn = new Map<string, string>();

  for (let i = 0; i < ps.props.length; i++) {
    const key = ps.props[i][0];
    let val = ps.props[i][1];
    switch (key) {
      case 'facing': {
        const nn = mapDir(m, val);
        if (nn !== null && (!isVertical(nn) || isVertical(val) || VERTICAL_FACING.test(id))) val = nn;
        break;
      }
      case 'axis': {
        const j = val === 'x' ? 0 : val === 'y' ? 1 : val === 'z' ? 2 : -1;
        if (j >= 0) {
          const a = Math.abs(m[j]) === 1 ? 0 : Math.abs(m[3 + j]) === 1 ? 1 : 2;
          val = a === 0 ? 'x' : a === 1 ? 'y' : 'z';
        }
        break;
      }
      case 'half':
        if (yMode === YMode.Invert) val = swapTB(val);
        break;
      case 'type':
        if (yMode === YMode.Invert) val = swapTB(val);
        if (chiral) val = swapLR(val);
        break;
      case 'hinge':
        if (chiral) val = swapLR(val);
        break;
      case 'face':
        if (yMode === YMode.Invert) val = val === 'floor' ? 'ceiling' : val === 'ceiling' ? 'floor' : val;
        break;
      case 'shape':
        if (STAIR_SHAPE.test(val)) {
          if (chiral) val = val.endsWith('left') ? val.slice(0, -4) + 'right' : val.slice(0, -5) + 'left';
        } else if (RAIL_SHAPE.test(val) && yMode !== YMode.Side) {
          val = mapRailShape(m, val);
        }
        break;
      case 'rotation': {
        const r = parseInt(val, 10);
        if (r >= 0 && r < 16 && yMode !== YMode.Side) {
          const th = (r * Math.PI) / 8;
          const vx = -Math.sin(th);
          const vz = Math.cos(th);
          const nx = m[0] * vx + m[2] * vz;
          const nz = m[6] * vx + m[8] * vz;
          const nr = Math.round(Math.atan2(-nx, nz) / (Math.PI / 8));
          val = String(((nr % 16) + 16) % 16);
        }
        break;
      }
      case 'orientation': {
        const us = val.indexOf('_');
        if (us > 0) {
          const a = mapDir(m, val.slice(0, us));
          const b = mapDir(m, val.slice(us + 1));
          if (a !== null && b !== null) val = a + '_' + b;
        }
        break;
      }
      default:
        if (HORIZ_KEYS.indexOf(key) >= 0 || (multiface && (key === 'up' || key === 'down'))) {
          conn.set(key, val);
          continue; // re-emitted below
        }
    }
    out.push([key, val]);
  }

  if (conn.size > 0) {
    for (const [k, v] of conn) {
      const nk = mapDir(m, k);
      // a connection that cannot move (it would point up/down) stays where it is
      if (nk !== null && (!isVertical(nk) || multiface)) out.push([nk, v]);
      else out.push([k, v]);
    }
  }
  return formatState(id, out);
}

function mapRailShape(m: Mat, shape: string): string {
  if (shape.startsWith('ascending_')) {
    const d = mapDir(m, shape.slice(10));
    return d !== null && !isVertical(d) ? 'ascending_' + d : shape;
  }
  const us = shape.indexOf('_');
  const a = mapDir(m, shape.slice(0, us));
  const b = mapDir(m, shape.slice(us + 1));
  if (a === null || b === null || isVertical(a) || isVertical(b)) return shape;
  const set = new Set([a, b]);
  if (set.has('north') && set.has('south')) return 'north_south';
  if (set.has('east') && set.has('west')) return 'east_west';
  const ns = set.has('north') ? 'north' : 'south';
  const ew = set.has('east') ? 'east' : 'west';
  return ns + '_' + ew;
}

/** Transforms every palette entry (index 0 stays air). Results are canonical state strings. */
export function transformPalette(palette: readonly string[], m: Mat): string[] {
  const out = new Array<string>(palette.length);
  out[0] = palette[0];
  const cache = new Map<string, string>();
  for (let i = 1; i < palette.length; i++) {
    const s = palette[i];
    let r = cache.get(s);
    if (r === undefined) {
      r = transformState(s, m);
      cache.set(s, r);
    }
    out[i] = r;
  }
  return out;
}
