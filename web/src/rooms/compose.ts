// Room composer: one schematic from floor / wall / ceiling designer output.
//
// Room coordinates: interior x 0..width-1, z 0..depth-1, y 1..height (north = -z, east = +x).
// The floor's top row is y = 0, so the grid origin is [-wallThickness, -(floorThickness-1), -wallThickness].
import type { BlockGrid } from '../gen/types';
import { generateFloor, generateWall, generateCeiling, themes, wornBlockFor, WEAR } from '../designers';
import { Canvas } from './canvas';
import { fitDesigned } from './fit';
import type { Bbox, Opening, RoomPart, RoomResult, RoomSpec, SlotBlocks, WallSide } from './types';
import { wallSides } from './types';

const clampInt = (v: number, lo: number, hi: number): number => Math.max(lo, Math.min(hi, Math.trunc(v)));

export interface RoomGeo {
  W: number; D: number; H: number;
  wt: number; ft: number;
  /** effective ceiling rows (0 = open top) */
  ct: number;
  /** outer box size in x / z */
  Wo: number; Do: number;
  bottomY: number;
  /** top row of the walls */
  topY: number;
  /** extra rows of gable roof above topY */
  roofRows: number;
  /** total y size of the grid */
  sy: number;
}

export function roomGeo(spec: RoomSpec, ctOverride?: number): RoomGeo {
  const W = spec.width, D = spec.depth, H = spec.height, wt = spec.wallThickness;
  const ft = clampInt(spec.floorThickness ?? 1, 1, 4);
  const ct = spec.ceiling ? (ctOverride !== undefined ? Math.max(1, ctOverride) : clampInt(spec.ceilingThickness ?? 1, 1, 4)) : 0;
  const Wo = W + 2 * wt, Do = D + 2 * wt;
  const bottomY = 1 - ft, topY = H + ct;
  const roofRows = spec.roofFlat === false ? Math.ceil(Math.min(Wo, Do) / 2) : 0;
  return { W, D, H, wt, ft, ct, Wo, Do, bottomY, topY, roofRows, sy: topY - bottomY + 1 + roofRows };
}

/** Problems with a spec, human readable. Empty = valid. */
export function validateSpec(spec: RoomSpec): string[] {
  const e: string[] = [];
  const int = (v: unknown, lo: number, hi: number, what: string): void => {
    if (typeof v !== 'number' || !Number.isInteger(v) || v < lo || v > hi) e.push(`${what} must be an integer ${lo}..${hi}`);
  };
  int(spec.width, 3, 160, 'width'); int(spec.depth, 3, 160, 'depth'); int(spec.height, 2, 96, 'height');
  int(spec.wallThickness, 1, 3, 'wallThickness');
  if (spec.floorThickness !== undefined) int(spec.floorThickness, 1, 4, 'floorThickness');
  if (spec.ceilingThickness !== undefined) int(spec.ceilingThickness, 1, 4, 'ceilingThickness');
  if (e.length) return e;
  if (spec.themeId !== undefined && !themes.some(t => t.id === spec.themeId)) e.push(`unknown themeId ${spec.themeId}`);
  for (const s of [spec.slotBlocks, spec.floor.slotBlocks, spec.ceiling?.slotBlocks, ...wallSides.map(w => spec.walls[w]?.slotBlocks)])
    if (s && s.length !== 5) e.push('slotBlocks needs exactly 5 blockstates');
  spec.openings.forEach((o, i) => {
    const p = `openings[${i}]`;
    if (!spec.walls[o.wall]) { e.push(`${p}: wall ${o.wall} is null`); return; }
    const span = o.wall === 'north' || o.wall === 'south' ? spec.width : spec.depth;
    if (!Number.isInteger(o.width) || o.width < 1) e.push(`${p}: width must be >= 1`);
    if (!Number.isInteger(o.height) || o.height < 1) e.push(`${p}: height must be >= 1`);
    const sill = openingSill(o);
    if (!Number.isInteger(sill) || sill < 0) e.push(`${p}: sill must be >= 0`);
    if (o.width > span) e.push(`${p}: width ${o.width} exceeds wall span ${span}`);
    else {
      const off = resolveOffset(o, span);
      if (off < 0 || off + o.width > span) e.push(`${p}: offset ${off} + width ${o.width} outside wall span ${span}`);
    }
    if (sill + o.height > spec.height) e.push(`${p}: sill + height ${sill + o.height} exceeds room height ${spec.height}`);
  });
  return e;
}

const openingSill = (o: Opening): number => o.sill ?? (o.kind === 'window' ? 2 : 0);
const resolveOffset = (o: Opening, span: number): number => o.offset === 'center' ? Math.floor((span - o.width) / 2) : o.offset;

function themeBlocks(id: string): SlotBlocks {
  const t = themes.find(x => x.id === id);
  if (!t) throw new RangeError(`Unknown themeId ${id}`);
  return t.blocks;
}
function slotsOf(spec: RoomSpec, own?: SlotBlocks): SlotBlocks {
  const s = own ?? spec.slotBlocks ?? (spec.themeId ? themeBlocks(spec.themeId) : themes[0].blocks);
  if (s.length !== 5) throw new RangeError('slotBlocks needs exactly 5 blockstates');
  return s;
}
const slotIds = (c: Canvas, blocks: SlotBlocks): number[] => blocks.map(b => c.id(b));

/** Wall placement: segment length, interior start along it and the (u, depth) -> room x,z mapping. */
export interface WallFrame {
  len: number;
  /** u of the first interior block (as seen from outside, left to right) */
  u0: number;
  /** room x,z of segment column u at depth d (0 = outer face) */
  at(u: number, d: number): [number, number];
}
export function wallFrame(spec: RoomSpec, g: RoomGeo, side: WallSide): WallFrame {
  const { Wo, Do, wt, D } = g;
  // outer coordinates -> room coordinates
  const sh = (xo: number, zo: number): [number, number] => [xo - wt, zo - wt];
  if (side === 'north') return { len: Wo, u0: wt, at: (u, d) => sh(Wo - 1 - u, d) };
  if (side === 'south') return { len: Wo, u0: wt, at: (u, d) => sh(u, Do - 1 - d) };
  const zs = spec.walls.north ? wt : 0;
  const ze = spec.walls.south ? wt + D : Do;
  if (side === 'east') return { len: ze - zs, u0: ze - wt - D, at: (u, d) => sh(Wo - 1 - d, ze - 1 - u) };
  return { len: ze - zs, u0: wt - zs, at: (u, d) => sh(d, zs + u) };
}

const box = (min: [number, number, number], max: [number, number, number]): Bbox => ({ min, max });

function writeFloor(c: Canvas, spec: RoomSpec, g: RoomGeo): void {
  const cfg = spec.floor;
  const blocks = slotsOf(spec, cfg.slotBlocks);
  const ids = slotIds(c, blocks);
  c.fillBox(-g.wt, g.bottomY, -g.wt, g.W + g.wt - 1, 0, g.D + g.wt - 1, ids[0]);
  // A composed floor is made for the exact room (5 to 81 a side); every other design is stretched or tiled to it
  const composed = cfg.style === 'COMPOSED' && g.W <= 81 && g.D <= 81;
  const f = fitDesigned(generateFloor(composed ? { ...cfg, width: g.W, depth: g.D } : cfg), g.W, g.D, false);
  // Value 5 (worn base of a composed floor) is built from a look-alike of the Base block, only added when it is used
  ids[WEAR] = f.slots.includes(WEAR) ? c.id(wornBlockFor(blocks[0])) : ids[0];
  for (let z = 0; z < g.D; z++) for (let x = 0; x < g.W; x++) {
    const i = z * g.W + x, s = f.slots[i];
    if (s < 0) continue;
    c.set(x, 0, z, ids[s]);
    if (cfg.relief && f.relief[i] > 0) c.set(x, 1, z, ids[s]);
  }
}

function writeCeiling(c: Canvas, spec: RoomSpec, g: RoomGeo): void {
  const cfg = spec.ceiling;
  if (!cfg) return;
  const ids = slotIds(c, slotsOf(spec, cfg.slotBlocks));
  const y0 = g.H + 1;
  c.fillBox(-g.wt, y0, -g.wt, g.W + g.wt - 1, g.H + g.ct, g.D + g.wt - 1, ids[0]);
  const hole = c.id(spec.ceilingHoleBlock ?? 'minecraft:glass');
  const f = fitDesigned(generateCeiling(cfg), g.W, g.D, false);
  for (let z = 0; z < g.D; z++) for (let x = 0; x < g.W; x++) {
    const i = z * g.W + x, s = f.slots[i], rel = f.relief[i];
    if (s < 0) { for (let k = 0; k < g.ct; k++) c.set(x, y0 + k, z, hole); continue; }
    if (rel > 0) {
      for (let k = 1; k <= rel; k++) if (y0 - k >= 1) c.set(x, y0 - k, z, ids[s]);
    } else if (rel < 0 && g.ct >= 2) { c.set(x, y0 + 1, z, ids[s]); continue; }
    c.set(x, y0, z, rel > 0 ? ids[0] : ids[s]);
  }
}

function writeWall(c: Canvas, spec: RoomSpec, g: RoomGeo, side: WallSide): void {
  const cfg = spec.walls[side];
  if (!cfg) return;
  const ids = slotIds(c, slotsOf(spec, cfg.slotBlocks));
  const fr = wallFrame(spec, g, side);
  const Hw = g.topY - g.bottomY + 1;
  const designed = generateWall({ ...cfg, height: clampInt(Hw, 7, 35) });
  const f = fitDesigned(designed, fr.len, Hw, true);
  const { wt } = g;
  const P = cfg.depthLayers > 1 && wt >= 2 ? 1 : 0;
  const lay = new Int32Array(wt);
  for (let r = 0; r < Hw; r++) {
    const y = g.topY - r;
    for (let u = 0; u < fr.len; u++) {
      const i = r * fr.len + u, s = f.slots[i], rel = f.relief[i];
      if (s < 0) lay.fill(0);
      else {
        const state = ids[s], base = ids[0];
        for (let d = 0; d < wt; d++) lay[d] = d < P ? 0 : base;
        lay[P] = state;
        lay[wt - 1] = state;
        if (rel > 0 && P >= 1) { lay[P - 1] = state; lay[P] = base; }
        else if (rel < 0 && P + 1 <= wt - 1) { lay[P] = 0; lay[P + 1] = state; }
      }
      for (let d = 0; d < wt; d++) { const [x, z] = fr.at(u, d); c.set(x, y, z, lay[d]); }
    }
  }
}

/** Cells (u, y) of an opening hole, plus its frame ring, as flat masks over (width+2) x (height+2). */
function holeMask(o: Opening): { mask: Uint8Array; w: number; h: number } {
  const w = o.width, h = o.height, mask = new Uint8Array(w * h);
  const r = w / 2, rise = Math.min(h, Math.ceil(r)), cy0 = h - rise;
  for (let j = 0; j < h; j++) for (let i = 0; i < w; i++) {
    let on = true;
    if (o.kind === 'arch' && j >= cy0 && w > 1) {
      const dx = (i + 0.5 - r) / r, dy = (j + 0.5 - cy0) / rise;
      on = dx * dx + dy * dy <= 1;
    }
    mask[j * w + i] = on ? 1 : 0;
  }
  return { mask, w, h };
}

/** Cuts every opening of the spec into `c`. (dx, dz) translates room coordinates (for layouts). */
export function cutOpenings(c: Canvas, spec: RoomSpec, g: RoomGeo, dx = 0, dy = 0, dz = 0): Bbox[] {
  const out: Bbox[] = [];
  for (const o of spec.openings) {
    const span = o.wall === 'north' || o.wall === 'south' ? spec.width : spec.depth;
    const fr = wallFrame(spec, g, o.wall);
    const u1 = fr.u0 + resolveOffset(o, span), y1 = 1 + openingSill(o);
    const { mask, w, h } = holeMask(o);
    const frame = o.frame ? c.id(o.frame) : -1, glass = o.glass && o.kind !== 'door' ? c.id(o.glass) : -1;
    const mid = (g.wt - 1) >> 1;
    let minX = Infinity, minY = Infinity, minZ = Infinity, maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
    const at = (i: number, j: number): number => (i < 0 || j < 0 || i >= w || j >= h) ? 0 : mask[j * w + i];
    // frame first (so the hole wins), only onto existing wall blocks of the two faces
    if (frame >= 0) for (let j = -1; j <= h; j++) for (let i = -1; i <= w; i++) {
      if (at(i, j)) continue;
      let near = false;
      for (let b = -1; b <= 1 && !near; b++) for (let a = -1; a <= 1; a++) if (at(i + a, j + b)) { near = true; break; }
      if (!near || y1 + j < 1) continue;
      for (const d of g.wt === 1 ? [0] : [0, g.wt - 1]) {
        const [x, z] = fr.at(u1 + i, d);
        if (c.get(x + dx, y1 + j + dy, z + dz) !== 0) c.set(x + dx, y1 + j + dy, z + dz, frame);
      }
    }
    for (let j = 0; j < h; j++) for (let i = 0; i < w; i++) {
      if (!mask[j * w + i]) continue;
      for (let d = 0; d < g.wt; d++) {
        const [x, z] = fr.at(u1 + i, d), X = x + dx, Y = y1 + j + dy, Z = z + dz;
        c.set(X, Y, Z, glass >= 0 && d === mid ? glass : 0);
        if (X < minX) minX = X; if (X > maxX) maxX = X;
        if (Y < minY) minY = Y; if (Y > maxY) maxY = Y;
        if (Z < minZ) minZ = Z; if (Z > maxZ) maxZ = Z;
      }
    }
    out.push(box([minX, minY, minZ], [maxX, maxY, maxZ]));
  }
  return out;
}

function writeRoof(c: Canvas, spec: RoomSpec, g: RoomGeo): Bbox | null {
  if (!g.roofRows) return null;
  const block = spec.roof?.block ?? 'minecraft:stone_bricks', stairs = spec.roof?.stairs ?? 'minecraft:stone_brick_stairs';
  const full = c.id(block);
  const alongX = g.Wo >= g.Do;
  const Lr = alongX ? g.Wo : g.Do, S = alongX ? g.Do : g.Wo;
  const lowFace = alongX ? 'south' : 'east', highFace = alongX ? 'north' : 'west';
  const lo = c.id(`${stairs}[facing=${lowFace},half=bottom,shape=straight]`), hi = c.id(`${stairs}[facing=${highFace},half=bottom,shape=straight]`);
  const put = (p: number, cross: number, y: number, id: number): void => {
    const xo = alongX ? p : cross, zo = alongX ? cross : p;
    c.set(xo - g.wt, y, zo - g.wt, id);
  };
  for (let k = 0; k < g.roofRows; k++) {
    const a = k, b = S - 1 - k, y = g.topY + 1 + k;
    if (a > b) break;
    for (let p = 0; p < Lr; p++) {
      if (a === b) { put(p, a, y, full); continue; }
      put(p, a, y, lo); put(p, b, y, hi);
    }
    for (const p of [0, Lr - 1]) for (let q = a + 1; q < b; q++) put(p, q, y, full);
  }
  return box([-g.wt, g.topY + 1, -g.wt], [g.Wo - g.wt - 1, g.topY + g.roofRows, g.Do - g.wt - 1]);
}

function wallBbox(spec: RoomSpec, g: RoomGeo, side: WallSide): Bbox {
  const fr = wallFrame(spec, g, side);
  const a = fr.at(0, 0), b = fr.at(fr.len - 1, g.wt - 1);
  return box([Math.min(a[0], b[0]), g.bottomY, Math.min(a[1], b[1])], [Math.max(a[0], b[0]), g.topY, Math.max(a[1], b[1])]);
}

/**
 * Builds the room schematic. Throws RangeError when {@link validateSpec} finds problems.
 * @param ctOverride (internal) ceiling rows, used by composeBuilding to widen shared floor slabs
 */
export function composeRoom(spec: RoomSpec, ctOverride?: number): RoomResult {
  const problems = validateSpec(spec);
  if (problems.length) throw new RangeError(`Invalid RoomSpec: ${problems.join('; ')}`);
  const g = roomGeo(spec, ctOverride);
  const c = new Canvas([-g.wt, g.bottomY, -g.wt], [g.Wo, g.sy, g.Do]);
  const parts: RoomPart[] = [];

  writeFloor(c, spec, g);
  parts.push({ name: 'floor', bbox: box([-g.wt, g.bottomY, -g.wt], [g.W + g.wt - 1, 0, g.D + g.wt - 1]) });
  if (spec.ceiling) {
    writeCeiling(c, spec, g);
    parts.push({ name: 'ceiling', bbox: box([-g.wt, g.H + 1, -g.wt], [g.W + g.wt - 1, g.H + g.ct, g.D + g.wt - 1]) });
  }
  for (const side of wallSides) {
    if (!spec.walls[side]) continue;
    writeWall(c, spec, g, side);
    parts.push({ name: `wall.${side}`, bbox: wallBbox(spec, g, side) });
  }

  const faces = g.wt === 1 ? [0] : [0, g.wt - 1];
  const band = (side: WallSide, yOuter: number, yInner: number, id: number): void => {
    const fr = wallFrame(spec, g, side);
    for (let u = 0; u < fr.len; u++) for (const d of faces) {
      const [x, z] = fr.at(u, d), y = d === 0 ? yOuter : yInner;
      if (c.get(x, y, z) !== 0) c.set(x, y, z, id);
    }
  };
  if (spec.baseTrim) { const id = c.id(spec.baseTrim.block); for (const s of wallSides) if (spec.walls[s]) band(s, 1, 1, id); }
  if (spec.cornice) { const id = c.id(spec.cornice.block); for (const s of wallSides) if (spec.walls[s]) band(s, g.topY, g.H, id); }

  if (spec.cornerPosts) {
    const id = c.id(spec.cornerPosts.block);
    const top = Math.min(g.topY, spec.cornerPosts.height ?? g.topY);
    for (const [x0, z0] of [[-g.wt, -g.wt], [g.W, -g.wt], [-g.wt, g.D], [g.W, g.D]])
      c.fillBox(x0, g.bottomY, z0, x0 + g.wt - 1, top, z0 + g.wt - 1, id);
    parts.push({ name: 'cornerPosts', bbox: box([-g.wt, g.bottomY, -g.wt], [g.W + g.wt - 1, top, g.D + g.wt - 1]) });
  }
  const holes = cutOpenings(c, spec, g);
  holes.forEach((b, i) => parts.push({ name: `opening.${i}.${spec.openings[i].kind}`, bbox: b }));
  const roof = writeRoof(c, spec, g);
  if (roof) parts.push({ name: 'roof', bbox: roof });
  parts.push({ name: 'interior', bbox: box([0, 1, 0], [g.W - 1, g.H, g.D - 1]) });
  const grid: BlockGrid = c.toGrid();
  return { grid, parts };
}
