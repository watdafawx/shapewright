// Multi-room assembly: vertical stacks (buildings) and horizontal layouts with shared walls.
import type { BlockGrid } from '../gen/types';
import { emptyGrid, merge } from '../tools';
import { Canvas } from './canvas';
import { composeRoom, cutOpenings, roomGeo, validateSpec } from './compose';
import type { Bbox, RoomPart, RoomResult, RoomSpec } from './types';

export interface BuildingOptions {
  /** cut a stair + hole between every pair of floors */
  stairwell?: boolean;
  /**
   * Rows between the lower room's top interior row and the upper room's floor top, inclusive of both
   * slabs (lower ceiling + upper floor). Default = lower ceilingThickness + upper floorThickness.
   * Ignored (= upper floorThickness) when the lower room has no ceiling.
   */
  floorGapThickness?: number;
  /** 'interior' (default): interior corners line up. 'center': interior centres line up. */
  align?: 'interior' | 'center';
  /** stair block id for the stairwell (default minecraft:stone_brick_stairs) */
  stairBlock?: string;
}

const moveBox = (b: Bbox, dx: number, dy: number, dz: number): Bbox =>
  ({ min: [b.min[0] + dx, b.min[1] + dy, b.min[2] + dz], max: [b.max[0] + dx, b.max[1] + dy, b.max[2] + dz] });
const movedParts = (parts: RoomPart[], prefix: string, dx: number, dy: number, dz: number): RoomPart[] =>
  parts.map(p => ({ name: prefix + p.name, bbox: moveBox(p.bbox, dx, dy, dz) }));

/** Stacks rooms bottom to top. Level i is composed with its own spec; parts are named `level<i>.<part>`. */
export function composeBuilding(floors: RoomSpec[], opts: BuildingOptions = {}): RoomResult {
  if (floors.length === 0) throw new RangeError('composeBuilding needs at least one room');
  floors.forEach((f, i) => { const p = validateSpec(f); if (p.length) throw new RangeError(`Invalid RoomSpec at level ${i}: ${p.join('; ')}`); });
  const gap = opts.floorGapThickness;
  if (gap !== undefined && (!Number.isInteger(gap) || gap < 1 || gap > 12)) throw new RangeError('floorGapThickness must be an integer 1..12');
  const n = floors.length;
  const ftOf = (s: RoomSpec): number => Math.max(1, Math.min(4, Math.trunc(s.floorThickness ?? 1)));
  // slab rows between level i and i+1, and the ceiling thickness that level i needs for it
  const G: number[] = [], ctOver: Array<number | undefined> = [];
  for (let i = 0; i < n - 1; i++) {
    const lo = floors[i], ftU = ftOf(floors[i + 1]);
    if (!lo.ceiling) { G.push(ftU); ctOver.push(undefined); continue; }
    const ctDef = roomGeo(lo).ct;
    const g = gap ?? ctDef + ftU;
    G.push(g); ctOver.push(Math.max(1, g - ftU));
  }
  const yOff: number[] = [0], dx: number[] = [0], dz: number[] = [0];
  for (let i = 1; i < n; i++) {
    yOff.push(yOff[i - 1] + floors[i - 1].height + G[i - 1]);
    const a = floors[0], b = floors[i];
    dx.push(opts.align === 'center' ? Math.floor((a.width - b.width) / 2) : 0);
    dz.push(opts.align === 'center' ? Math.floor((a.depth - b.depth) / 2) : 0);
  }
  const results = floors.map((s, i) => composeRoom(s, ctOver[i]));
  let grid: BlockGrid = results[0].grid;
  for (let i = 1; i < n; i++) grid = merge(grid, results[i].grid, [dx[i], yOff[i], dz[i]], 'overlay');
  const parts: RoomPart[] = [];
  results.forEach((r, i) => parts.push(...movedParts(r.parts, `level${i}.`, dx[i], yOff[i], dz[i])));

  if (opts.stairwell && n > 1) {
    const c = Canvas.fromGrid(grid);
    const stairs = opts.stairBlock ?? 'minecraft:stone_brick_stairs';
    for (let i = 0; i < n - 1; i++) {
      const s = floors[i];
      const alongZ = s.depth >= s.width;
      const L = alongZ ? s.depth : s.width, Lc = alongZ ? s.width : s.depth;
      const R = s.height + G[i];
      if (L < R + 1 || Lc < 2) throw new RangeError(`Stairwell does not fit level ${i}: needs interior length >= ${R + 1} along the stair axis (has ${L}) and width >= 2`);
      const up = i % 2 === 0, c0 = up ? 0 : Lc - 2;
      const facing = alongZ ? (up ? 'south' : 'north') : (up ? 'east' : 'west');
      const stair = c.id(`${stairs}[facing=${facing},half=bottom]`);
      const top = s.height + G[i] + floors[i + 1].height; // top interior row of the next level, room i coordinates
      for (let k = 0; k < R; k++) {
        const along = up ? k : L - 1 - k;
        for (let cc = c0; cc < c0 + 2; cc++) {
          const x = (alongZ ? cc : along) + dx[i], z = (alongZ ? along : cc) + dz[i];
          c.fillBox(x, yOff[i] + 2 + k, z, x, yOff[i] + Math.min(4 + k, top), z, 0);
          c.set(x, yOff[i] + 1 + k, z, stair);
        }
      }
      parts.push({ name: `level${i}.stairwell`, bbox: alongZ
        ? { min: [c0 + dx[i], yOff[i] + 1, dz[i]], max: [c0 + 1 + dx[i], yOff[i] + R, L - 1 + dz[i]] }
        : { min: [dx[i], yOff[i] + 1, c0 + dz[i]], max: [L - 1 + dx[i], yOff[i] + R, c0 + 1 + dz[i]] } });
    }
    grid = c.toGrid();
  }
  return { grid, parts };
}

export interface Placement {
  spec: RoomSpec;
  /** room-coordinate position of the room's interior min corner in the layout (x = east, z = south) */
  x: number;
  z: number;
}

/** Positions for rooms in a row that share their touching walls (room i+1 starts at room i's inner wall edge). */
export function rowLayout(specs: RoomSpec[], axis: 'x' | 'z' = 'x'): Placement[] {
  const out: Placement[] = [];
  let pos = 0;
  specs.forEach((spec, i) => {
    if (i > 0) pos += spec.wallThickness;
    out.push(axis === 'x' ? { spec, x: pos, z: 0 } : { spec, x: 0, z: pos });
    pos += axis === 'x' ? spec.width : spec.depth;
  });
  return out;
}

/**
 * Merges rooms into one schematic. Walls that overlap are shared (later room wins), then every room's
 * openings are cut again so a door in a shared wall survives. Interiors must not touch other rooms' walls.
 */
export function composeLayout(rooms: Placement[]): RoomResult {
  if (rooms.length === 0) return { grid: emptyGrid(), parts: [] };
  rooms.forEach((r, i) => {
    const p = validateSpec(r.spec);
    if (p.length) throw new RangeError(`Invalid RoomSpec in room ${i}: ${p.join('; ')}`);
    if (!Number.isInteger(r.x) || !Number.isInteger(r.z)) throw new RangeError(`Room ${i}: x and z must be integers`);
  });
  for (let i = 0; i < rooms.length; i++) for (let j = 0; j < rooms.length; j++) {
    if (i === j) continue;
    const a = rooms[i], b = rooms[j], wt = b.spec.wallThickness;
    // a's interior against b's whole outer footprint
    if (a.x < b.x + b.spec.width + wt && a.x + a.spec.width > b.x - wt && a.z < b.z + b.spec.depth + wt && a.z + a.spec.depth > b.z - wt)
      throw new RangeError(`Room ${i} interior overlaps room ${j}'s walls`);
  }
  const results = rooms.map(r => composeRoom(r.spec));
  let grid = results[0].grid;
  const first = rooms[0];
  grid = merge(emptyGrid(), grid, [first.x, 0, first.z], 'overlay');
  for (let i = 1; i < rooms.length; i++) grid = merge(grid, results[i].grid, [rooms[i].x, 0, rooms[i].z], 'overlay');
  const c = Canvas.fromGrid(grid);
  const parts: RoomPart[] = [];
  rooms.forEach((r, i) => {
    const g = roomGeo(r.spec);
    const holes = cutOpenings(c, r.spec, g, r.x, 0, r.z);
    const own = results[i].parts.map(p => p.name.startsWith('opening.') ? null : p).filter((p): p is RoomPart => p !== null);
    parts.push(...movedParts(own, `room${i}.`, r.x, 0, r.z));
    holes.forEach((b, k) => parts.push({ name: `room${i}.opening.${k}.${r.spec.openings[k].kind}`, bbox: b }));
  });
  return { grid: c.toGrid(), parts };
}
