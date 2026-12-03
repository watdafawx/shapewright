// The shape functions of ShapeGenerator.java, in the shape's own frame (u, v face plane, w depth), writing into a
// Sink. Same arithmetic, rounding and branch order as the Java code; only the data structures differ.

import { Grid, Sink } from './grid';
import { JavaRandom } from './javaRandom';
import { FONT_HEIGHT, FONT_SPACE, glyphOf } from './pixelFont';
import { parse } from './expr';
import { fdiv, fmod, hyp, toRad } from './mathx';
import type { ShapeParams } from './types';

// -- helpers -----------------------------------------------------------------------------------------------------

const trunc = Math.trunc;

/** floor(sqrt(n)) for a non-negative integer */
function isqrt(n: number): number {
  let r = Math.floor(Math.sqrt(n));
  while ((r + 1) * (r + 1) <= n) r++;
  while (r * r > n) r--;
  return r;
}

/** Vertices of a regular polygon as x0,y0,x1,y1...; `rotation` is a fraction of one side's angle. */
export function regularPolygon(sides: number, radius: number, rotation: number): Float64Array {
  const pts = new Float64Array(sides * 2);
  for (let i = 0; i < sides; i++) {
    const a = 2 * Math.PI * (i + rotation) / sides - Math.PI / 2;
    // + 0.5 so edge blocks whose centers sit on the boundary are included
    pts[2 * i] = (radius + 0.5) * Math.cos(a);
    pts[2 * i + 1] = (radius + 0.5) * Math.sin(a);
  }
  return pts;
}

/** Even-odd ray cast against the block's center. */
export function inPolygon(x: number, y: number, poly: Float64Array): boolean {
  let inside = false;
  const n = poly.length / 2;
  for (let i = 0, j = n - 1; i < n; j = i++) {
    const xi = poly[2 * i], yi = poly[2 * i + 1], xj = poly[2 * j], yj = poly[2 * j + 1];
    if ((yi > y) !== (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}

function inEllipse(u: number, v: number, rx: number, ry: number): boolean {
  return (u * u) / (rx * rx) + (v * v) / (ry * ry) <= 1;
}

/** Shapes whose hollow form is a 3D shell; the others handle hollow themselves. */
export function shellIn3D(type: string): boolean {
  switch (type) {
    case 'TORUS': case 'ELLIPSOID': case 'CONE': case 'PYRAMID': case 'BOX': case 'SPHERE':
    case 'CYLINDER': case 'WEDGE': case 'CAPSULE': case 'OCTAHEDRON': case 'BEZIER_TUBE':
      return true;
    default:
      return false;
  }
}

/** Keeps the cells with at least one empty face neighbor. */
export function shell(g: Grid): Grid {
  const out = new Grid(g.x0, g.y0, g.z0, g.sx, g.sy, g.sz);
  const { d, sx, sy, sz } = g;
  const o = out.d;
  const sy1 = sx * sz;
  for (let j = 0; j < sy; j++) {
    for (let k = 0; k < sz; k++) {
      const row = (j * sz + k) * sx;
      const edgeRow = j === 0 || j === sy - 1 || k === 0 || k === sz - 1;
      for (let i = 0; i < sx; i++) {
        const idx = row + i;
        if (d[idx] === 0) continue;
        if (edgeRow || i === 0 || i === sx - 1 || d[idx - 1] === 0 || d[idx + 1] === 0
          || d[idx - sx] === 0 || d[idx + sx] === 0 || d[idx - sy1] === 0 || d[idx + sy1] === 0) o[idx] = d[idx];
      }
    }
  }
  return out;
}

// -- gear ---------------------------------------------------------------------------------------------------------

/** Layers [start, end) of a part: aligned to the bottom (0), center (1) or top (2) of the tallest part, then offset. */
function layers(height: number, offset: number, tallest: number, align: number): [number, number] {
  const base = align === 1 ? fdiv(tallest - height, 2) : align === 2 ? tallest - height : 0;
  return [base + offset, base + offset + height];
}

function gear(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, hollow = p.hollow;
  const teeth = gi('teeth'), toothLength = gi('tooth_length');
  const toothWidth = v.tooth_width, rotation = v.tooth_rotation;
  const rimWidth = gi('rim_width');
  const frameSize = gi('frame_size'), frameWidth = gi('frame_width');
  const innerSize = gi('inner_size'), innerWidth = gi('inner_width');
  const hubSize = gi('hub_size');
  const bodyH = gi('body_height'), frameH = gi('frame_height');
  const innerH = gi('inner_height'), hubH = gi('hub_height'), toothH = gi('tooth_height');
  const tallest = Math.max(Math.max(bodyH, frameH), Math.max(Math.max(innerH, hubH), toothH));
  const align = gi('align');
  const body = layers(bodyH, gi('body_start'), tallest, align);
  const frame = layers(frameH, gi('frame_start'), tallest, align);
  const inner = layers(innerH, gi('inner_start'), tallest, align);
  const hub = layers(hubH, gi('hub_start'), tallest, align);
  const tooth = layers(toothH, gi('tooth_start'), tallest, align);

  const dirs = new Float64Array(teeth * 2);
  for (let t = 0; t < teeth; t++) {
    const a = 2 * Math.PI * (t + rotation) / teeth - Math.PI / 2;
    dirs[2 * t] = Math.cos(a);
    dirs[2 * t + 1] = Math.sin(a);
  }
  const reach = Math.max(Math.max(r + toothLength, frameSize), Math.max(innerSize, hubSize)) + 1;
  const all = [body, frame, inner, hub, tooth];
  const wlo = Math.min(...all.map(a => a[0])), whi = Math.max(...all.map(a => a[1])) - 1;
  const out = new Sink(p.orientation, [-reach, reach, -reach, reach, wlo, whi]);
  for (let u = -reach; u <= reach; u++) {
    for (let w = -reach; w <= reach; w++) {
      const vv = w; // v coordinate
      const d = hyp(u, vv);
      const k = Math.max(Math.abs(u), Math.abs(vv)); // square ring index
      const inBody = d < r + 0.5 && (!hollow || d >= r + 0.5 - rimWidth);
      const solid = inBody && !hollow;
      if (solid && k <= hubSize) out.run(u, vv, hub[0], hub[1]);
      if (solid && k <= innerSize && k > innerSize - innerWidth) out.run(u, vv, inner[0], inner[1]);
      if (solid && k <= frameSize && k > frameSize - frameWidth) out.run(u, vv, frame[0], frame[1]);
      if (inBody) out.run(u, vv, body[0], body[1]);
      // inTooth
      for (let t = 0; t < teeth; t++) {
        const dx = dirs[2 * t], dy = dirs[2 * t + 1];
        const along = u * dx + vv * dy;
        const across = Math.abs(-u * dy + vv * dx);
        if (along >= r - 1 && along <= r + toothLength && across < toothWidth / 2) {
          out.run(u, vv, tooth[0], tooth[1]);
          break;
        }
      }
    }
  }
  return out;
}

// -- round and curved shapes ---------------------------------------------------------------------------------------

function torus(p: ShapeParams): Sink {
  const major = p.size, tube = Math.round(p.values.tube_radius);
  const reach = major + tube + 1;
  const out = new Sink(p.orientation, [-reach, reach, -reach, reach, -tube - 1, tube + 1]);
  for (let u = -reach; u <= reach; u++)
    for (let v = -reach; v <= reach; v++) {
      const ring = hyp(u, v) - major;
      for (let w = -tube - 1; w <= tube + 1; w++) if (hyp(ring, w) < tube + 0.5) out.add(u, v, w);
    }
  return out;
}

function inPointedArch(u: number, v: number, a: number, ratio: number): boolean {
  const vv = v / ratio, r2 = 4 * a * a;
  return (u - a) * (u - a) + vv * vv <= r2 && (u + a) * (u + a) + vv * vv <= r2;
}

/** Half an elliptical ring standing on v = 0, extruded along w. */
function arch(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const size = p.size;
  const rx = size + 0.5, ry = size * v.height_ratio + 0.5;
  const thickness = gi('thickness'), depth = gi('depth');
  const pointed = gi('style') === 1;
  const ratio = v.height_ratio;
  const ix = rx - thickness, iy = ry - thickness;
  const height = trunc(Math.ceil(pointed ? Math.sqrt(3) * rx * ratio + 1 : ry));
  const out = new Sink(p.orientation, [-size, size, 0, height, 0, depth - 1]);
  for (let u = -size; u <= size; u++)
    for (let w = 0; w <= height; w++) {
      if (pointed) {
        if (!inPointedArch(u, w, rx, ratio)) continue;
        if (ix > 0 && inPointedArch(u, w, ix, ratio)) continue;
      } else {
        if (!inEllipse(u, w, rx, ry)) continue;
        if (ix > 0 && iy > 0 && inEllipse(u, w, ix, iy)) continue;
      }
      out.run(u, w, 0, depth);
    }
  return out;
}

/** Spiral staircase: a ribbon between the inner and outer radius climbing `turns` times, around an optional pole. */
function helix(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const outer = p.size, inner = gi('inner_radius'), height = gi('height'), thickness = gi('thickness');
  const turns = v.turns, risePerTurn = height / turns, pole = gi('pole_radius');
  const out = new Sink(p.orientation, [-outer, outer, -outer, outer, 0, height - 1]);
  const turnCount = Math.ceil(turns);
  for (let u = -outer; u <= outer; u++)
    for (let w = -outer; w <= outer; w++) {
      const d = hyp(u, w);
      if (pole > 0 && d < pole + 0.5) {
        out.run(u, w, 0, height);
        continue;
      }
      if (d > outer + 0.5 || d < inner - 0.5) continue;
      const turn = (Math.atan2(w, u) + Math.PI) / (2 * Math.PI); // 0..1 around the axis
      for (let k = 0; k < turnCount; k++) {
        const step = trunc(Math.floor((turn + k) * risePerTurn));
        if (step >= height) break;
        out.run(u, w, step, Math.min(height, step + thickness));
      }
    }
  return out;
}

function ellipsoid(p: ShapeParams): Sink {
  const v = p.values;
  const size = p.size;
  const rx = size + 0.5, rv = v.radius_z + 0.5, rw = v.radius_y + 0.5;
  const vLo = trunc(-rv), vHi = Math.floor(rv), wLo = trunc(-rw), wHi = Math.floor(rw);
  const out = new Sink(p.orientation, [-size, size, vLo, vHi, wLo, wHi]);
  const rx2 = rx * rx, rv2 = rv * rv, rw2 = rw * rw;
  for (let u = -size; u <= size; u++)
    for (let a = vLo; a <= rv; a++)
      for (let w = wLo; w <= rw; w++)
        if (u * u / rx2 + a * a / rv2 + w * w / rw2 <= 1) out.add(u, a, w);
  return out;
}

/** A polygon extruded `height` blocks; hollow keeps only its outline (open top and bottom unless closedCaps). */
function extrudedPolygon(orientation: ShapeParams['orientation'], poly: Float64Array, height: number, hollow: boolean, closedCaps: boolean): Sink {
  let reach = 1;
  for (let i = 0; i < poly.length; i += 2)
    reach = Math.max(reach, Math.ceil(Math.max(Math.abs(poly[i]), Math.abs(poly[i + 1]))) + 1);
  const out = new Sink(orientation, [-reach, reach, -reach, reach, 0, height - 1]);
  const n = 2 * reach + 1;
  const face = new Uint8Array(n * n);
  for (let u = -reach; u <= reach; u++)
    for (let v = -reach; v <= reach; v++) if (inPolygon(u, v, poly)) face[(u + reach) * n + (v + reach)] = 1;
  const at = (u: number, v: number): boolean => u >= -reach && u <= reach && v >= -reach && v <= reach && face[(u + reach) * n + (v + reach)] === 1;
  for (let u = -reach; u <= reach; u++)
    for (let v = -reach; v <= reach; v++) {
      if (!face[(u + reach) * n + (v + reach)]) continue;
      const interior = hollow && at(u + 1, v) && at(u - 1, v) && at(u, v + 1) && at(u, v - 1);
      if (!interior) out.run(u, v, 0, height);
      else if (closedCaps) {
        out.add(u, v, 0);
        if (height - 1 !== 0) out.add(u, v, height - 1);
      }
    }
  return out;
}

function prism(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  return extrudedPolygon(p.orientation, regularPolygon(gi('sides'), p.size, v.rotation), gi('height'), p.hollow, gi('caps') === 1);
}

function star(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const points = gi('points');
  const outer = p.size + 0.5, inner = outer * v.inner_ratio;
  const pts = new Float64Array(points * 4);
  for (let i = 0; i < points * 2; i++) {
    const a = Math.PI * (i + 2 * v.rotation) / points - Math.PI / 2;
    const r = i % 2 === 0 ? outer : inner;
    pts[2 * i] = r * Math.cos(a);
    pts[2 * i + 1] = r * Math.sin(a);
  }
  return extrudedPolygon(p.orientation, pts, gi('height'), p.hollow, gi('caps') === 1);
}

/** Round (sides = 0) or polygonal cone narrowing to a point at the top. */
function cone(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, height = gi('height'), sides = gi('sides');
  const out = new Sink(p.orientation, [-r, r, -r, r, 0, height - 1]);
  for (let w = 0; w < height; w++) {
    const layerRadius = r * (height - w) / height;
    if (sides >= 3) {
      const poly = regularPolygon(sides, layerRadius, 0);
      for (let u = -r; u <= r; u++)
        for (let a = -r; a <= r; a++) if (inPolygon(u, a, poly)) out.add(u, a, w);
    } else {
      for (let u = -r; u <= r; u++)
        for (let a = -r; a <= r; a++) if (hyp(u, a) < layerRadius + 0.5) out.add(u, a, w);
    }
  }
  return out;
}

/** Square pyramid: each layer's half-width shrinks evenly from the base to a point. */
function pyramid(p: ShapeParams): Sink {
  const half = p.size, height = Math.round(p.values.height);
  const out = new Sink(p.orientation, [-half, half, -half, half, 0, height - 1]);
  for (let w = 0; w < height; w++) {
    const h = Math.round(half * (height - 1 - w) / Math.max(1, height - 1));
        for (let u = -h; u <= h; u++)
      for (let a = -h; a <= h; a++) out.add(u, a, w);
  }
  return out;
}

function bowlSurface(u: number, v: number, r: number, depth: number): number {
  const t = hyp(u, v) / r;
  return Math.round(depth * t * t);
}

/** Paraboloid dish: a shell `thickness` blocks thick, `depth` deep at the rim. */
function bowl(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, depth = gi('depth'), thickness = gi('thickness');
  // Rim blocks can sit just outside radius r (up to r + 0.5), where the paraboloid is a bit deeper
  const reach = Math.ceil(depth * (1 + 0.5 / r) * (1 + 0.5 / r)) + thickness + 2;
  const out = new Sink(p.orientation, [-r, r, -r, r, 0, reach]);
  for (let u = -r; u <= r; u++)
    for (let a = -r; a <= r; a++) {
      if (hyp(u, a) > r + 0.5) continue;
      const surface = bowlSurface(u, a, r, depth);
      // On the steep rim, reach up to the highest neighbor so the wall has no holes
      let top = surface + thickness;
      for (let n = 0; n < 4; n++) {
        const nu = u + (n === 0 ? 1 : n === 1 ? -1 : 0), nv = a + (n === 2 ? 1 : n === 3 ? -1 : 0);
        if (hyp(nu, nv) <= r + 0.5) top = Math.max(top, bowlSurface(nu, nv, r, depth));
      }
      out.run(u, a, surface, top);
    }
  return out;
}

/** Wheel: a rim, evenly spaced spokes and a square hub. */
function wheel(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, rim = gi('wheel_rim'), spokes = gi('spokes');
  const spokeWidth = v.spoke_width, hub = gi('hub_size'), thickness = gi('thickness');
  const out = new Sink(p.orientation, [-r, r, -r, r, 0, thickness - 1]);
  const cs = new Float64Array(spokes * 2);
  for (let s = 0; s < spokes; s++) {
    const a = 2 * Math.PI * s / spokes - Math.PI / 2;
    cs[2 * s] = Math.cos(a);
    cs[2 * s + 1] = Math.sin(a);
  }
  for (let u = -r; u <= r; u++)
    for (let a = -r; a <= r; a++) {
      const d = hyp(u, a);
      if (d > r + 0.5) continue;
      let filled = d >= r + 0.5 - rim || Math.max(Math.abs(u), Math.abs(a)) <= hub;
      for (let s = 0; s < spokes && !filled; s++) {
        const c = cs[2 * s], sn = cs[2 * s + 1];
        const along = u * c + a * sn;
        const across = Math.abs(-u * sn + a * c);
        filled = along >= 0 && across < spokeWidth / 2 + 0.25;
      }
      if (filled) out.run(u, a, 0, thickness);
    }
  return out;
}

// -- tower --------------------------------------------------------------------------------------------------------

function tower(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, height = gi('height'), sides = gi('sides');
  const wall = gi('wall'), battlement = gi('battlement');
  const door = gi('door') === 1, roof = gi('roof') === 1;
  const windows = gi('windows'), floors = gi('floors');
  const outer = sides >= 3 ? regularPolygon(sides, r, 0.5) : null;
  const inner = sides >= 3 && r - wall >= 0 ? regularPolygon(sides, r - wall, 0.5) : null;
  // Merlon + gap about two blocks each along the outside, an even count so it stays symmetric
  const merlons = Math.max(4, 2 * Math.round(Math.PI * r / 2));
  const doorHalf = r >= 5 ? 1 : 0, doorHeight = height >= 5 ? 3 : 2;
  const windowBase = Math.max(2, trunc(height / 2));
  const hasWindows = windows > 0 && windowBase + 2 <= height - 1;
  const floorLayers: number[] = [];
  for (let f = 0; f < floors; f++) floorLayers.push(Math.max(1, Math.round(Math.fround(Math.fround((f + 1) * height) / Math.fround(floors + 1)))));
  const roofHeight = Math.max(2, r + 1);
  const out = new Sink(p.orientation, [-r - 1, r + 1, -r - 1, r + 1, 0, height + Math.max(battlement, roofHeight) + 1]);

  for (let u = -r - 1; u <= r + 1; u++)
    for (let a = -r - 1; a <= r + 1; a++) {
      const inOuter = outer ? inPolygon(u, a, outer) : hyp(u, a) < r + 0.5;
      const inWall = outer
        ? inOuter && (inner === null || !inPolygon(u, a, inner))
        : inOuter && hyp(u, a) >= r + 0.5 - wall;
      if (!inOuter) continue;
      if (!inWall) {
        for (const layer of floorLayers) out.add(u, a, layer);
        continue;
      }
      const turn = (Math.atan2(a, u) + Math.PI) / (2 * Math.PI);
      const merlon = trunc(Math.floor(turn * merlons)) % 2 === 0;
      const top = height + (!roof && merlon ? battlement : 0);
      const doorColumn = door && a < 0 && Math.abs(u) <= doorHalf;
      let windowColumn = false;
      if (hasWindows) {
        // Windows sit between the door (at a quarter turn) and each other
        for (let k = 0; k < windows && !windowColumn; k++) {
          const centre = 0.25 + (k + 0.5) / windows;
          const apart = Math.abs(((turn - centre) % 1 + 1.5) % 1 - 0.5);
          // Within three quarters of a block of the window's centre line: one column, or two on a diagonal
          windowColumn = hyp(u, a) * Math.sin(apart * 2 * Math.PI) <= 0.75 && apart < 0.25;
        }
      }
      for (let w = 0; w < top; w++) {
        if (doorColumn && w < doorHeight) continue;
        if (windowColumn && w >= windowBase && w < windowBase + 2) continue;
        out.add(u, a, w);
      }
    }

  if (roof) {
    // Cone cap, one block wider than the wall all round so it overhangs
    for (let k = 0; k < roofHeight; k++) {
      const radius = (r + 1) * (roofHeight - k) / roofHeight;
      const poly = sides >= 3 ? regularPolygon(sides, radius, 0.5) : null;
      for (let u = -r - 1; u <= r + 1; u++)
        for (let a = -r - 1; a <= r + 1; a++) {
          const inside = poly ? inPolygon(u, a, poly) : hyp(u, a) < radius + 0.5;
          if (inside) out.add(u, a, height + k);
        }
    }
  }
  return out;
}

// -- floor --------------------------------------------------------------------------------------------------------

/** Whether (u, v) is inside the outline of half-extents rx, ry (outline index as in ShapeType.FLOOR). */
function inOutline(outline: number, u: number, v: number, rx: number, ry: number): boolean {
  if (rx < 0 || ry < 0 || Math.abs(u) > rx || Math.abs(v) > ry) return false;
  const nu = Math.abs(u) / (rx + 0.5), nv = Math.abs(v) / (ry + 0.5);
  switch (outline) {
    case 1: return Math.pow(nu, 4) + Math.pow(nv, 4) <= 1;       // rounded
    case 2: return nu * nu + nv * nv <= 1;                         // ellipse
    case 3: return nu + nv <= 1;                                   // diamond
    case 4: return nu + nv <= 1.5;                                 // octagon
    case 5: return nv <= 1 && nu + nv * 0.5 <= 1;                  // hexagon
    case 6: return nu <= 0.34 || nv <= 0.34;                       // plus
    case 7: {                                                      // star, five tips
      const rho = hyp(u / (rx + 0.5), v / (ry + 0.5)), phi = Math.atan2(v / (ry + 0.5), u / (rx + 0.5));
      const tip = (1 + Math.cos(5 * (phi - Math.PI / 2))) / 2;     // 1 at the five tips, 0 between them
      return rho <= 0.4 + 0.6 * Math.pow(tip, 1.5);
    }
    case 8: {                                                      // heart, point down
      const hx = u / (rx + 0.5) * 1.14, hy = v / (ry + 0.5) * 1.135 + 0.135;
      const t = hx * hx + hy * hy - 1;
      return t * t * t - hx * hx * hy * hy * hy <= 0;
    }
    case 9: return nu <= (1 - v / (ry + 0.5)) / 2 + 0.02;          // triangle, point up
    default: return true;                                          // rectangle
  }
}

/** True for the blocks the pattern keeps. Tiles are counted from the floor's corner so both sides match. */
function floorPattern(pattern: number, outline: number, u: number, v: number, rx: number, ry: number, tile: number): boolean {
  const a = u + rx, b = v + ry; // from the corner, never negative
  switch (pattern) {
    case 1: return (fdiv(a, tile) + fdiv(b, tile)) % 2 === 0;           // checker
    case 2: return fdiv(a, tile) % 2 === 0;                              // stripes
    case 3: return fdiv(b, tile) % 2 === 0;                              // rows
    case 4: return fdiv(a + b, tile) % 2 === 0;                          // diagonal
    case 5: return !inOutline(outline, u, v, rx - tile, ry - tile);      // border
    case 6: return a % (tile + 1) === 0 || b % (tile + 1) === 0;         // grid lines
    case 7: {                                                            // bricks, running bond
      const row = fdiv(b, tile);
      return (fdiv(a + (row % 2) * tile, tile * 2) + row) % 2 === 0;
    }
    case 8: return (fdiv(a + b, tile) + fdiv(a - b, tile)) % 2 === 0;    // diamonds
    case 9: return a % (tile * 2) < tile && b % (tile * 2) < tile;       // dots
    case 10: return trunc(Math.floor(hyp(u, v) / tile)) % 2 === 0;       // rings
    case 11: {                                                           // chevron: diagonal bands that flip every two rows
      const ca = fdiv(a, tile), cb = fdiv(b, tile);
      const lean = fmod(fdiv(cb, 2), 2) === 0 ? cb : -cb;
      return fmod(ca + lean, 4) < 2;
    }
    case 12: {                                                           // basketweave: 2 x 2 groups of alternating direction
      const ca = fdiv(a, tile), cb = fdiv(b, tile);
      const horizontal = fmod(fdiv(ca, 2) + fdiv(cb, 2), 2) === 0;
      return horizontal ? fmod(cb, 2) === 0 : fmod(ca, 2) === 0;
    }
    case 13: return fmod(fdiv(b + Math.round(Math.sin(a / (tile * 2.0)) * tile), tile), 2) === 0; // wave
    case 14: return fmod(trunc(Math.floor(hyp(u, v) / tile - Math.atan2(v, u) / (2 * Math.PI))), 2) === 0; // spiral
    case 15: {                                                           // scatter: about three tiles in four, hashed
      let h = (Math.imul(fdiv(a, tile), 374761393) + Math.imul(fdiv(b, tile), 668265263)) | 0;
      h = Math.imul(h ^ (h >>> 13), 1274126177);
      h ^= h >>> 16;
      return ((h >>> 4) & 3) !== 0;
    }
    default: return true;                                                // solid
  }
}

/** Rectangle-ish floor: an outline picks the footprint, a tile pattern picks which blocks of it stay. */
function floor(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const rx = p.size, ry = gi('length'), thickness = gi('thickness');
  const outline = gi('outline'), pattern = gi('pattern'), tile = gi('tile');
  const invert = gi('invert') === 1;
  const out = new Sink(p.orientation, [-rx, rx, -ry, ry, 0, thickness - 1]);
  for (let u = -rx; u <= rx; u++)
    for (let a = -ry; a <= ry; a++) {
      if (!inOutline(outline, u, a, rx, ry)) continue;
      if (floorPattern(pattern, outline, u, a, rx, ry, tile) === invert) continue;
      out.run(u, a, 0, thickness);
    }
  return out;
}

/** Half an ellipsoid: base radius `size`, height `size * height_ratio`; hollow is a shell `wall` thick with an open base. */
function dome(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, wall = gi('wall');
  const rx = r + 0.5, rh = r * v.height_ratio + 0.5;
  const flip = gi('flip') === 1;
  const ix = rx - wall, ih = rh - wall;
  const hmax = trunc(rh);
  const out = new Sink(p.orientation, [-r, r, -r, r, flip ? -hmax : 0, flip ? 0 : hmax]);
  const rx2 = rx * rx, rh2 = rh * rh, ix2 = ix * ix, ih2 = ih * ih;
  for (let u = -r; u <= r; u++)
    for (let a = -r; a <= r; a++) {
      const d2 = u * u + a * a;
      for (let w = 0; w <= hmax; w++) {
        if (d2 / rx2 + w * w / rh2 > 1) continue;
        if (p.hollow && ix > 0 && ih > 0 && d2 / ix2 + w * w / ih2 <= 1) continue;
        out.add(u, a, flip ? -w : w);
      }
    }
  return out;
}

// -- stairs, pipe, spiral -----------------------------------------------------------------------------------------

function stairBox(out: Sink, u0: number, u1: number, v0: number, v1: number, top: number, solid: boolean): void {
  for (let u = u0; u <= u1; u++)
    for (let v = v0; v <= v1; v++) out.run(u, v, solid ? 0 : top - 1, top);
}

function stairs(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const out = new Sink(p.orientation);
  const a = p.size, width = 2 * a + 1;
  const steps = gi('steps'), rise = gi('rise'), run = gi('run');
  const turn = gi('turn');
  const solid = gi('fill') === 0;
  const first = turn === 0 ? steps : Math.max(1, trunc(steps / 2));
  for (let i = 0; i < first; i++) stairBox(out, -a, a, i * run, (i + 1) * run - 1, (i + 1) * rise, solid);
  if (turn === 0) return out;

  const landV0 = first * run, landV1 = landV0 + width - 1;
  stairBox(out, -a, turn === 3 ? a + width : a, landV0, landV1, first * rise, solid);
  for (let j = 0; j < steps - first; j++) {
    const top = (first + 1 + j) * rise;
    switch (turn) {
      case 1: stairBox(out, -a - (j + 1) * run, -a - 1 - j * run, landV0, landV1, top, solid); break;
      case 2: stairBox(out, a + 1 + j * run, a + (j + 1) * run, landV0, landV1, top, solid); break;
      default: stairBox(out, a + 1, a + width, landV0 - (j + 1) * run, landV0 - 1 - j * run, top, solid);
    }
  }
  return out;
}

/** A tube of outer radius `size` with a wall; the elbow turns it 90 degrees toward +u on a bend. */
function pipe(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, wall = gi('wall'), length = gi('pipe_length');
  const elbow = gi('bend') === 1;
  const bend = Math.max(gi('bend_radius'), r + 1), arm = gi('pipe_arm');
  const outer = r + 0.5, inner = r + 0.5 - wall;
  const maxU = elbow ? bend + arm : 0, maxW = length + (elbow ? bend : 0);
  const out = new Sink(p.orientation, [-r - 1, maxU + r + 1, -r - 1, r + 1, 0, maxW + r + 1]);
  for (let u = -r - 1; u <= maxU + r + 1; u++)
    for (let a = -r - 1; a <= r + 1; a++)
      for (let w = 0; w <= maxW + r + 1; w++) {
        let t: number;
        if (w < length) {
          t = hyp(u, a);                                   // first leg, up the w axis
        } else if (!elbow) {
          continue;
        } else if (u < bend) {
          const ring = hyp(u - bend, w - length) - bend;   // quarter turn around (bend, length)
          t = hyp(ring, a);
        } else if (u < bend + arm) {
          t = hyp(a, w - length - bend);                   // arm, along +u
        } else {
          continue;
        }
        if (t < outer && t >= inner) out.add(u, a, w);
      }
  return out;
}

/** Archimedean spiral arms from the center out to the size, traced so each arm is unbroken. */
function spiral(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, arms = gi('arms'), height = gi('height');
  const turns = v.turns, reach = v.arm_width / 2;
  const R = r + Math.ceil(reach) + 2;
  const n = 2 * R + 1;
  const face = new Uint8Array(n * n);
  const lim = Math.max(reach, 0.5);
  for (let k = 0; k < arms; k++) {
    // Small steps along the curve; stamp every block within half the arm width of it
    for (let t = 0; t <= r; t += 0.05) {
      const a = 2 * Math.PI * (turns * t / r + k / arms);
      const cu = t * Math.cos(a), cv = t * Math.sin(a);
      const uMax = Math.ceil(cu + reach), vMax = Math.ceil(cv + reach);
      for (let u = Math.floor(cu - reach); u <= uMax; u++)
        for (let w = Math.floor(cv - reach); w <= vMax; w++)
          if (hyp(u - cu, w - cv) <= lim) face[(u + R) * n + (w + R)] = 1;
    }
  }
  const out = new Sink(p.orientation, [-R, R, -R, R, 0, height - 1]);
  for (let u = -R; u <= R; u++)
    for (let w = -R; w <= R; w++) if (face[(u + R) * n + (w + R)]) out.run(u, w, 0, height);
  return out;
}

// -- text ---------------------------------------------------------------------------------------------------------

/** Block letters from the pixel font: each pixel a scale x scale square, depth blocks thick, lines split at '|'. */
function text(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const scale = gi('scale'), depth = gi('depth'), spacing = gi('letter_spacing');
  const bold = gi('bold') === 1;
  const lines = p.schematic.split('|');
  const lineHeight = FONT_HEIGHT + 2;
  const out = new Sink(p.orientation);
  for (let line = 0; line < lines.length; line++) {
    const txt = lines[line].length > 64 ? lines[line].substring(0, 64) : lines[line];
    // Pixels of this line: (column, row from the bottom)
    const pixels: number[] = [];
    let cursor = 0;
    for (let i = 0; i < txt.length; i++) {
      const ch = txt.charAt(i);
      if (ch === ' ') { cursor += FONT_SPACE + spacing; continue; }
      const rows = glyphOf(ch);
      for (let r = 0; r < rows.length; r++)
        for (let col = 0; col < rows[r].length; col++) {
          if (rows[r].charAt(col) !== '1') continue;
          pixels.push(cursor + col, FONT_HEIGHT - 1 - r);
          if (bold) pixels.push(cursor + col + 1, FONT_HEIGHT - 1 - r);
        }
      cursor += rows[0].length + (bold ? 1 : 0) + spacing;
    }
    const width = Math.max(0, cursor - spacing);
    const base = (lines.length - 1 - line) * lineHeight; // first line on top
    for (let i = 0; i < pixels.length; i += 2) {
      const u0 = (pixels[i] - trunc(width / 2)) * scale, v0 = (pixels[i + 1] + base) * scale;
      for (let du = 0; du < scale; du++)
        for (let dv = 0; dv < scale; dv++) out.run(u0 + du, v0 + dv, 0, depth);
    }
  }
  return out;
}

// -- basic solids -------------------------------------------------------------------------------------------------

/** Cuboid, 2 * size + 1 wide and 2 * length + 1 long. */
function box(p: ShapeParams): Sink {
  const v = p.values;
  const rx = p.size, rv = Math.round(v.length), height = Math.round(v.height);
  const out = new Sink(p.orientation, [-rx, rx, -rv, rv, 0, height - 1]);
  for (let u = -rx; u <= rx; u++)
    for (let a = -rv; a <= rv; a++) out.run(u, a, 0, height);
  return out;
}

function sphere(p: ShapeParams): Sink {
  const r = p.size;
  const out = new Sink(p.orientation, [-r, r, -r, r, -r, r]);
  // sqrt(u^2 + v^2 + w^2) < r + 0.5  <=>  u^2 + v^2 + w^2 <= r^2 + r (integers)
  const lim = r * r + r;
  for (let u = -r; u <= r; u++)
    for (let a = -r; a <= r; a++) {
      const rest = lim - u * u - a * a;
      if (rest < 0) continue;
      const w = isqrt(rest);
      out.run(u, a, -w, w + 1);
    }
  return out;
}

function cylinder(p: ShapeParams): Sink {
  const r = p.size, height = Math.round(p.values.height);
  const out = new Sink(p.orientation, [-r, r, -r, r, 0, height - 1]);
  const lim = r * r + r;
  for (let u = -r; u <= r; u++)
    for (let a = -r; a <= r; a++) if (u * u + a * a <= lim) out.run(u, a, 0, height);
  return out;
}

/** Ramp: every column is as tall as the slope from the full height on the -v side down to the +v side. */
function wedge(p: ShapeParams): Sink {
  const v = p.values;
  const rx = p.size, rv = Math.round(v.length), height = Math.round(v.height);
  const span = 2.0 * rv + 1;
  const out = new Sink(p.orientation, [-rx, rx, -rv, rv, 0, height - 1]);
  for (let a = -rv; a <= rv; a++) {
    const columnHeight = Math.max(1, trunc(Math.ceil(height * (1 - (a + rv) / span))));
    for (let u = -rx; u <= rx; u++) out.run(u, a, 0, columnHeight);
  }
  return out;
}

/** Cylinder with a half sphere on each end; `height` is the whole length. */
function capsule(p: ShapeParams): Sink {
  const r = p.size, height = Math.max(Math.round(p.values.height), 1);
  const low = r, high = height - 1 - r; // the straight part is between these layers
  const out = new Sink(p.orientation, [-r, r, -r, r, 0, height - 1]);
  const lim = r * r + r;
  for (let u = -r; u <= r; u++)
    for (let a = -r; a <= r; a++) {
      const base = u * u + a * a;
      if (base > lim) continue;
      for (let w = 0; w < height; w++) {
        const along = high >= low ? Math.max(low, Math.min(high, w)) : trunc((low + high) / 2);
        if (base + (w - along) * (w - along) <= lim) out.add(u, a, w);
      }
    }
  return out;
}

/** Circle outline: blocks between the outer radius `size` and `ring_width` inside it, `height` tall. */
function ring(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, width = gi('ring_width'), height = gi('height');
  const out = new Sink(p.orientation, [-r, r, -r, r, 0, height - 1]);
  for (let u = -r; u <= r; u++)
    for (let a = -r; a <= r; a++) {
      const d = hyp(u, a);
      if (d < r + 0.5 && d >= r + 0.5 - width) out.run(u, a, 0, height);
    }
  return out;
}

/** Ellipse of half-width `size` and half-length `radius_z`; outline keeps `wall` blocks inside the edge. */
function ellipse(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const a = p.size, b = gi('radius_z'), wall = gi('wall'), height = gi('height');
  const outline = gi('ellipse_mode') === 1;
  const rx = a + 0.5, ry = b + 0.5, ix = rx - wall, iy = ry - wall;
  const out = new Sink(p.orientation, [-a, a, -b, b, 0, height - 1]);
  for (let u = -a; u <= a; u++)
    for (let w = -b; w <= b; w++) {
      if (!inEllipse(u, w, rx, ry)) continue;
      if (outline && ix > 0 && iy > 0 && inEllipse(u, w, ix, iy)) continue;
      out.run(u, w, 0, height);
    }
  return out;
}

/** Round tube along a cubic Bezier from the origin to the end point, bent toward the two control points. */
function bezierTube(p: ShapeParams): Sink {
  const v = p.values;
  const pt = [[0, 0, 0], [v.bz1_x, v.bz1_y, v.bz1_z], [v.bz2_x, v.bz2_y, v.bz2_z], [v.bz_end_x, v.bz_end_y, v.bz_end_z]];
  const r = Math.max(0, p.size - 0.5) + 0.5;
  let polygon = 0;
  for (let i = 0; i < 3; i++)
    polygon += Math.sqrt((pt[i + 1][0] - pt[i][0]) * (pt[i + 1][0] - pt[i][0]) + (pt[i + 1][1] - pt[i][1]) * (pt[i + 1][1] - pt[i][1]) + (pt[i + 1][2] - pt[i][2]) * (pt[i + 1][2] - pt[i][2]));
  const steps = trunc(Math.min(4000, Math.max(16, Math.ceil(polygon * 3))));
  const reach = Math.ceil(r);
  const centers = new Float64Array((steps + 1) * 3);
  let lo0 = Infinity, lo1 = Infinity, lo2 = Infinity, hi0 = -Infinity, hi1 = -Infinity, hi2 = -Infinity;
  for (let s = 0; s <= steps; s++) {
    const t = s / steps, m = 1 - t;
    for (let a = 0; a < 3; a++)
      centers[3 * s + a] = m * m * m * pt[0][a] + 3 * m * m * t * pt[1][a] + 3 * m * t * t * pt[2][a] + t * t * t * pt[3][a];
    const cu = Math.round(centers[3 * s]), cv = Math.round(centers[3 * s + 1]), cw = Math.round(centers[3 * s + 2]);
    if (cu < lo0) lo0 = cu;
    if (cu > hi0) hi0 = cu;
    if (cv < lo1) lo1 = cv;
    if (cv > hi1) hi1 = cv;
    if (cw < lo2) lo2 = cw;
    if (cw > hi2) hi2 = cw;
  }
  const out = new Sink(p.orientation, [lo0 - reach, hi0 + reach, lo1 - reach, hi1 + reach, lo2 - reach, hi2 + reach]);
  const r2 = r * r;
  for (let s = 0; s <= steps; s++) {
    const c0 = centers[3 * s], c1 = centers[3 * s + 1], c2 = centers[3 * s + 2];
    const cu = Math.round(c0), cv = Math.round(c1), cw = Math.round(c2);
    for (let du = -reach; du <= reach; du++)
      for (let dv = -reach; dv <= reach; dv++)
        for (let dw = -reach; dw <= reach; dw++) {
          const u = cu + du, a = cv + dv, w = cw + dw;
          const d2 = (u - c0) * (u - c0) + (a - c1) * (a - c1) + (w - c2) * (w - c2);
          if (d2 < r2) out.add(u, a, w);
        }
  }
  return out;
}

// -- equation -----------------------------------------------------------------------------------------------------

/**
 * Formula shape. Curve modes treat the text as a relation in x, y (block position over eq_scale) and extrude it
 * `height` blocks; surface modes read it as z = f(x, y). Unparseable text builds nothing.
 */
function equation(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const out = new Sink(p.orientation);
  const mode = gi('eq_mode');
  const volume = mode === 5;
  const surface = mode >= 3 && !volume;
  let parsed;
  try {
    parsed = parse(p.schematic, surface || volume);
  } catch {
    return out;
  }
  const rx = p.size, rv = gi('length'), height = gi('height'), thick = gi('thickness');
  const scale = v.eq_scale;
  if (volume) {
    equationVolume(parsed, rx, rv, height, thick, scale, out);
    return out;
  }
  if (surface) {
    const nu = 2 * rx + 3, nv = 2 * rv + 3;
    const top = new Int32Array(nu * nv);
    const ok = new Uint8Array(nu * nv);
    for (let u = -rx - 1; u <= rx + 1; u++)
      for (let a = -rv - 1; a <= rv + 1; a++) {
        const h = parsed.rhs.eval(u / scale, a / scale, 0) * scale;
        if (!Number.isFinite(h)) continue;
        const idx = (u + rx + 1) * nv + (a + rv + 1);
        ok[idx] = 1;
        top[idx] = Math.round(Math.max(-256, Math.min(256, h)));
      }
    let low = 0x7fffffff;
    for (let i = 0; i < top.length; i++) if (ok[i] && top[i] < low) low = top[i];
    const lowest = low === 0x7fffffff ? 0 : low;
    for (let u = -rx; u <= rx; u++)
      for (let a = -rv; a <= rv; a++) {
        const idx = (u + rx + 1) * nv + (a + rv + 1);
        if (!ok[idx]) continue;
        const tp = top[idx];
        // Solid fills down to the lowest point of the formula; surface is a shell thick blocks deep
        let bottom = mode === 4 ? -256 : tp - thick + 1;
        if (mode === 3) {
          // Reach down to lower neighbours so steep slopes have no gaps
          const nb = [idx + nv, idx - nv, idx + 1, idx - 1];
          for (const n of nb) if (ok[n]) bottom = Math.min(bottom, top[n] + 1);
          bottom = Math.min(bottom, tp);
        } else {
          bottom = lowest;
        }
        for (let w = bottom; w <= tp; w++) out.add(u, a, w);
      }
    return out;
  }
  const half = Math.max(0.5, thick / 2.0);
  const diff = parsed.diff, rel = parsed.relation;
  for (let u = -rx; u <= rx; u++)
    for (let a = -rv; a <= rv; a++) {
      const g = diff.eval(u / scale, a / scale, 0);
      if (Number.isNaN(g)) continue;
      let inside: boolean;
      if (mode === 1 && rel !== '>') inside = g <= 0;
      else if (mode === 2 || (mode === 1 && rel === '>')) inside = g >= 0;
      else if (rel === '<' && mode === 0) inside = g <= 0;
      else if (rel === '>' && mode === 0) inside = g >= 0;
      else {
        // Distance to the curve in blocks: |g| over the slope of g measured in block steps
        const gx = diff.eval((u + 0.5) / scale, a / scale, 0) - diff.eval((u - 0.5) / scale, a / scale, 0);
        const gy = diff.eval(u / scale, (a + 0.5) / scale, 0) - diff.eval(u / scale, (a - 0.5) / scale, 0);
        const slope = hyp(gx, gy);
        inside = !Number.isNaN(slope) && (slope < 1e-12 ? Math.abs(g) < 1e-9 : Math.abs(g) / slope <= half);
      }
      if (inside) out.run(u, a, 0, height);
    }
  return out;
}

/** Volume mode: f(x, y, z) over a box of half-extents (size, length, height). */
function equationVolume(parsed: ReturnType<typeof parse>, rx: number, rv: number, rz: number, thick: number, scale: number, out: Sink): void {
  const f = parsed.diff, rel = parsed.relation;
  const half = Math.max(0.6, thick / 2.0);
  for (let u = -rx; u <= rx; u++)
    for (let a = -rv; a <= rv; a++)
      for (let w = -rz; w <= rz; w++) {
        const x = u / scale, y = a / scale, z = w / scale;
        const g = f.eval(x, y, z);
        if (Number.isNaN(g)) continue;
        let inside: boolean;
        if (rel === '<') inside = g <= 0;
        else if (rel === '>') inside = g >= 0;
        else {
          // Distance to the surface in blocks: |g| over the gradient measured in block steps
          const gx = f.eval((u + 0.5) / scale, y, z) - f.eval((u - 0.5) / scale, y, z);
          const gy = f.eval(x, (a + 0.5) / scale, z) - f.eval(x, (a - 0.5) / scale, z);
          const gz = f.eval(x, y, (w + 0.5) / scale) - f.eval(x, y, (w - 0.5) / scale);
          const slope = Math.sqrt(gx * gx + gy * gy + gz * gz);
          inside = !Number.isNaN(slope) && (slope < 1e-12 ? Math.abs(g) < 1e-9 : Math.abs(g) / slope <= half);
        }
        if (inside) out.add(u, a, w);
      }
}

// -- shard ring ---------------------------------------------------------------------------------------------------

/** Floating crescent blades spaced around a ring; each shard gets its own random size, yaw, tilt and position. */
function shardRing(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const out = new Sink(p.orientation);
  const count = gi('shards');
  const ringR = p.size, baseSize = gi('shard_size'), thick = gi('shard_thickness');
  const curl = v.curl, jitter = v.size_jitter;
  const tilt = toRad(v.tilt), swirl = toRad(v.swirl);
  const scatter = gi('scatter'), lift = gi('lift');
  const seed = gi('seed');
  const stretch = 1.9;
  for (let i = 0; i < count; i++) {
    const rng = new JavaRandom(seed * 1_000_003 + i * 7_919 + 17);
    const ang = 2 * Math.PI * (i + (rng.nextDouble() - 0.5) * 0.6) / count;
    const rad = ringR + (rng.nextDouble() * 2 - 1) * scatter;
    const cx = rad * Math.cos(ang), cy = rad * Math.sin(ang), cz = (rng.nextDouble() * 2 - 1) * lift;
    const s = Math.max(2, baseSize * (1 + (rng.nextDouble() * 2 - 1) * jitter));
    const yaw = ang + Math.PI / 2 + swirl + (rng.nextDouble() - 0.5) * 0.5;
    const pitch = tilt * (rng.nextDouble() * 2 - 1);
    const roll = tilt * 0.6 * (rng.nextDouble() * 2 - 1);
    const flip = rng.nextBoolean() ? 1 : -1;
    // Local axes (a along the blade, b across, n normal) in world coordinates: R = Rz(yaw) Ry(pitch) Rx(roll)
    const cyw = Math.cos(yaw), syw = Math.sin(yaw), cp = Math.cos(pitch), sp = Math.sin(pitch);
    const cr = Math.cos(roll), sr = Math.sin(roll);
    const ax0 = cyw * cp, ax1 = syw * cp, ax2 = -sp;
    const ay0 = cyw * sp * sr - syw * cr, ay1 = syw * sp * sr + cyw * cr, ay2 = cp * sr;
    const az0 = cyw * sp * cr + syw * sr, az1 = syw * sp * cr - cyw * sr, az2 = cp * cr;
    // A cut disc bigger than the outer one makes the horns sharp; centre thickness stays curl * s
    const cutR = s * 1.45, cut = curl * s + cutR - s;
    const reach = Math.ceil(s * stretch) + 2;
    const ox = Math.round(cx), oy = Math.round(cy), oz = Math.round(cz);
    const n = 2 * reach + 1;
    const shard = new Uint8Array(n * n * n);
    for (let dx = -reach; dx <= reach; dx++)
      for (let dy = -reach; dy <= reach; dy++)
        for (let dz = -reach; dz <= reach; dz++) {
          const px = ox + dx - cx, py = oy + dy - cy, pz = oz + dz - cz;
          const a = (px * ax0 + py * ax1 + pz * ax2) / stretch;
          const b = flip * (px * ay0 + py * ay1 + pz * ay2);
          const nn = px * az0 + py * az1 + pz * az2;
          const inner = s - hyp(a, b);
          const outer = hyp(a, b - cut) - cutR;
          const depth = Math.min(inner, outer);
          if (depth < 0) continue;
          const half = Math.max(0.9, thick * 0.5 * Math.min(1, depth / Math.max(1, curl * s * 0.5)));
          if (Math.abs(nn) <= half) shard[((dx + reach) * n + (dy + reach)) * n + (dz + reach)] = 1;
        }
    // Drop stray single blocks where a thin tip aliased apart
    const sx = n * n, sy = n;
    for (let dx = 0; dx < n; dx++)
      for (let dy = 0; dy < n; dy++)
        for (let dz = 0; dz < n; dz++) {
          const idx = (dx * n + dy) * n + dz;
          if (!shard[idx]) continue;
          let nb = 0;
          if (dx + 1 < n && shard[idx + sx]) nb++;
          if (dx > 0 && shard[idx - sx]) nb++;
          if (dy + 1 < n && shard[idx + sy]) nb++;
          if (dy > 0 && shard[idx - sy]) nb++;
          if (dz + 1 < n && shard[idx + 1]) nb++;
          if (dz > 0 && shard[idx - 1]) nb++;
          if (nb >= 2) out.add(ox + dx - reach, oy + dy - reach, oz + dz - reach);
        }
  }
  return out;
}

// -- the rest -----------------------------------------------------------------------------------------------------

/** Concave quarter round: full height against the -v end, easing down to one block at the +v end. */
function quarterPipe(p: ShapeParams): Sink {
  const v = p.values;
  const rx = p.size, rv = Math.round(v.length), height = Math.round(v.height);
  const span = Math.max(1, 2.0 * rv);
  const out = new Sink(p.orientation, [-rx, rx, -rv, rv, 0, height - 1]);
  for (let a = -rv; a <= rv; a++) {
    const x = (a + rv) / span; // 0 at the wall (full height), 1 at the flat end
    const rise = 1 - Math.sqrt(Math.max(0, 1 - (1 - x) * (1 - x)));
    const columnHeight = Math.max(1, trunc(Math.ceil(height * rise - 1e-9)));
    for (let u = -rx; u <= rx; u++) out.run(u, a, 0, columnHeight);
  }
  return out;
}

/** Two pyramids base to base: every block within `size` steps (taxicab) of the middle. */
function octahedron(p: ShapeParams): Sink {
  const r = p.size;
  const out = new Sink(p.orientation, [-r, r, -r, r, -r, r]);
  for (let u = -r; u <= r; u++)
    for (let a = -r; a <= r; a++) {
      const rest = r - Math.abs(u) - Math.abs(a);
      if (rest < 0) continue;
      out.run(u, a, -rest, rest + 1);
    }
  return out;
}

function frustumRadius(r: number, ratio: number, w: number, height: number): number {
  return r * (1 - (1 - ratio) * (height <= 1 ? 0 : w / (height - 1)));
}

function inFrustumLayer(u: number, v: number, poly: Float64Array | null, radius: number): boolean {
  return poly !== null ? inPolygon(u, v, poly) : hyp(u, v) < radius + 0.5;
}

/** Truncated cone (sides = 0) or pyramid; hollow keeps a wall, the top of every step and optional closed caps. */
function frustum(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const r = p.size, height = gi('height'), sides = gi('sides'), wall = gi('wall');
  const ratio = v.top_ratio;
  const hollow = p.hollow, closed = gi('caps') === 1;
  const out = new Sink(p.orientation, [-r - 1, r + 1, -r - 1, r + 1, 0, height - 1]);
  for (let w = 0; w < height; w++) {
    const radius = frustumRadius(r, ratio, w, height);
    const poly = sides >= 3 ? regularPolygon(sides, radius, 0) : null;
    const inner = sides >= 3 && radius - wall >= 0 ? regularPolygon(sides, radius - wall, 0) : null;
    const aboveRadius = w < height - 1 ? frustumRadius(r, ratio, w + 1, height) : -1;
    const above = sides >= 3 && w < height - 1 ? regularPolygon(sides, aboveRadius, 0) : null;
    const cap = closed && (w === 0 || w === height - 1);
    for (let u = -r - 1; u <= r + 1; u++)
      for (let a = -r - 1; a <= r + 1; a++) {
        if (!inFrustumLayer(u, a, poly, radius)) continue;
        if (hollow && !cap) {
          const ringHere = poly !== null ? inner === null || !inPolygon(u, a, inner)
            : hyp(u, a) >= radius + 0.5 - wall;
          // The top of a step stays covered; the very top layer is the (open) cap
          const stepTop = w < height - 1 && !inFrustumLayer(u, a, above, aboveRadius);
          if (!ringHere && !stepTop) continue;
        }
        out.add(u, a, w);
      }
  }
  return out;
}

/** Roof surface height above the eave line at (u, v); negative past the eave (overhang). */
function roofHeight(p: ShapeParams, style: number, a: number, len: number, u: number, v: number): number {
  const pitch = p.values.pitch, run = a + 0.5;
  const side = run - Math.abs(u); // distance in from the eave
  switch (style) {
    case 1: {
      const endIn = len + 0.5 - Math.abs(v);
      const ridge = Math.round(p.values.ridge_length);
      if (ridge <= 0) return pitch * Math.min(side, endIn);
      // Ridge as long as asked: the end slopes rise from the end of the building to the ridge's end
      const rh = Math.min(ridge / 2.0, len), ridgeHeight = pitch * run;
      const end = Math.abs(v) <= rh ? ridgeHeight : ridgeHeight * endIn / (len + 0.5 - rh);
      return Math.min(pitch * side, end);
    }
    case 2: return pitch * (run - u); // high on the -u side
    case 3: {
      // Steep lower slope over the outer 40% of the run (75% of the rise), shallow slope above it
      const ridgeHeight = pitch * run, bend = 0.4 * run;
      return side <= bend ? ridgeHeight * 0.75 * side / bend
        : ridgeHeight * (0.75 + 0.25 * (side - bend) / (run - bend));
    }
    default: return pitch * side;
  }
}

/** Roof shell over |u| <= size (+ overhang), |v| <= length (+ overhang), `thickness` blocks deep. */
function roof(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const a = p.size, len = gi('length'), oh = gi('overhang'), t = gi('thickness');
  const style = gi('roof_style');
  const closedEnds = gi('gable_ends') === 1 && style !== 1;
  const ru = a + oh, rv = len + oh;
  const nv = 2 * rv + 3;
  const top = new Int32Array((2 * ru + 3) * nv); // one extra ring so neighbours are always defined
  for (let u = -ru - 1; u <= ru + 1; u++)
    for (let w = -rv - 1; w <= rv + 1; w++) {
      const cu = Math.max(-ru, Math.min(ru, u)), cv = Math.max(-rv, Math.min(rv, w));
      let cell = trunc(Math.ceil(roofHeight(p, style, a, len, cu, cv) - 1e-9)) - 1;
      if (Math.abs(cu) <= a && Math.abs(cv) <= len) cell = Math.max(0, cell);
      top[(u + ru + 1) * nv + (w + rv + 1)] = cell;
    }
  const out = new Sink(p.orientation);
  for (let u = -ru; u <= ru; u++)
    for (let w = -rv; w <= rv; w++) {
      const idx = (u + ru + 1) * nv + (w + rv + 1);
      const tp = top[idx];
      let bottom = tp - t + 1;
      // Reach down to the lower neighbours so a steep slope has no gaps
      bottom = Math.min(bottom, top[idx + nv] + 1, top[idx - nv] + 1, top[idx + 1] + 1, top[idx - 1] + 1);
      out.run(u, w, Math.min(bottom, tp), tp + 1);
      if (closedEnds && Math.abs(u) <= a && Math.abs(w) <= len && len - Math.abs(w) < t)
        out.run(u, w, 0, tp + 1);
    }
  return out;
}

/** Hanging cable / catenary spanning [-size, +size] along u, sagging `sag` blocks in the middle. */
function catenary(p: ShapeParams): Sink {
  const v = p.values, gi = (k: string) => Math.round(v[k]);
  const half = Math.max(1, p.size);
  const sag = gi('sag');
  const thick = Math.max(1, gi('thickness'));
  const endDrop = gi('end_drop');
  const rad = (thick - 1) * 0.5;
  const steps = Math.max(half * 8, 32);
  const out = new Sink(p.orientation);
  const w0 = Math.floor(-rad), w1 = Math.ceil(rad);
  for (let i = 0; i <= steps; i++) {
    const t = -1.0 + 2.0 * i / steps; // -1..1
    const cu = t * half;
    const cv = sag * t * t + endDrop * (t + 1.0) * 0.5;
    const u0 = Math.floor(cu - rad), u1 = Math.ceil(cu + rad);
    const v0 = Math.floor(cv - rad), v1 = Math.ceil(cv + rad);
    for (let u = u0; u <= u1; u++)
      for (let a = v0; a <= v1; a++)
        for (let w = w0; w <= w1; w++)
          if (Math.sqrt((u - cu) * (u - cu) + (a - cv) * (a - cv) + w * w) <= rad + 0.55) out.add(u, a, w);
  }
  return out;
}

// -- dispatch -----------------------------------------------------------------------------------------------------

const SHAPES: Record<string, (p: ShapeParams) => Sink> = {
  GEAR: gear, TORUS: torus, ARCH: arch, HELIX: helix, ELLIPSOID: ellipsoid, PRISM: prism, STAR: star,
  CONE: cone, PYRAMID: pyramid, BOWL: bowl, WHEEL: wheel, TOWER: tower, SPIRAL: spiral, TEXT: text,
  FLOOR: floor, DOME: dome, STAIRS: stairs, PIPE: pipe, BOX: box, SPHERE: sphere, CYLINDER: cylinder,
  WEDGE: wedge, CAPSULE: capsule, OCTAHEDRON: octahedron, FRUSTUM: frustum, ROOF: roof, CATENARY: catenary,
  RING: ring, QUARTER_PIPE: quarterPipe, ELLIPSE: ellipse, BEZIER_TUBE: bezierTube, EQUATION: equation,
  SHARD_RING: shardRing,
};

/** Occupied local bounds before orientation, anchoring and shell removal. */
export function localBounds(p: ShapeParams): import('./grid').Bounds | null {
  return SHAPES[p.type]?.(p).localBounds() ?? null;
}

/**
 * ShapeGenerator.oriented for a math shape: its cells in world axes, anchored (lowest block at y = 0, depth axis
 * centred when horizontal), hollowed to a shell where the shape uses a 3D shell. Values are all 1.
 */
export function buildShape(p: ShapeParams): Grid {
  const fn = SHAPES[p.type];
  if (!fn) return Grid.empty(); // SCHEMATIC is supplied from outside
  let g = fn(p).finish();
  if (p.hollow && shellIn3D(p.type) && !g.isEmpty()) g = shell(g);
  return g;
}
