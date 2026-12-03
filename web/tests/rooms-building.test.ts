import { describe, expect, it } from 'vitest';
import { composeBuilding, composeLayout, composeRoom, rowLayout } from '../src/rooms';
import { exportStructureNbt, importAny } from '../src/io';
import { at, plainSpec, solid } from './rooms-util';

const AIR = 'minecraft:air';

describe('composeBuilding', () => {
  it('stacks heights: default slab = ceiling + floor rows, levels keep their own interiors', () => {
    const a = plainSpec({ height: 6 }), b = plainSpec({ height: 5 }), c = plainSpec({ height: 7 });
    const { grid, parts } = composeBuilding([a, b, c]);
    // level0: interior 1..6, ceiling 7; level1 floor top 8 (gap 2), interior 9..13, ceiling 14; level2 floor top 15, interior 16..22, ceiling 23
    expect(grid.origin).toEqual([-1, 0, -1]);
    expect(grid.size).toEqual([17, 24, 13]);
    const i1 = parts.find(p => p.name === 'level1.interior')!.bbox, i2 = parts.find(p => p.name === 'level2.interior')!.bbox;
    expect(i1).toEqual({ min: [0, 9, 0], max: [14, 13, 10] });
    expect(i2).toEqual({ min: [0, 16, 0], max: [14, 22, 10] });
    for (const [lo, hi] of [[1, 6], [9, 13], [16, 22]]) for (let y = lo; y <= hi; y++) for (let z = 0; z < 11; z++) for (let x = 0; x < 15; x++)
      if (solid(grid, x, y, z)) throw new Error(`interior block at ${x},${y},${z}`);
    for (const y of [0, 7, 8, 14, 15, 23]) for (let z = -1; z <= 11; z++) for (let x = -1; x <= 15; x++)
      if (!solid(grid, x, y, z)) throw new Error(`gap in slab/wall row y=${y} at ${x},${z}`);
  });
  it('shared walls stay closed over the whole height', () => {
    const { grid } = composeBuilding([plainSpec(), plainSpec(), plainSpec()]);
    for (let y = 0; y < grid.size[1]; y++) for (let x = -1; x <= 15; x++) for (const z of [-1, 11]) expect(solid(grid, x, y, z)).toBe(true);
  });
  it('floorGapThickness widens the slab (lower ceiling grows)', () => {
    const { grid, parts } = composeBuilding([plainSpec({ height: 6 }), plainSpec({ height: 6 })], { floorGapThickness: 4 });
    const i1 = parts.find(p => p.name === 'level1.interior')!.bbox;
    expect(i1.min[1]).toBe(6 + 4 + 1);
    for (let y = 7; y <= 10; y++) expect(solid(grid, 5, y, 5)).toBe(true);
    expect(solid(grid, 5, 11, 5)).toBe(false);
    expect(grid.size[1]).toBe(1 + 6 + 4 + 6 + 1);
  });
  it('open-top lower room: upper floor sits directly on its walls', () => {
    const { grid, parts } = composeBuilding([plainSpec({ height: 6, ceiling: null }), plainSpec({ height: 4 })], { floorGapThickness: 5 });
    expect(parts.find(p => p.name === 'level1.interior')!.bbox.min[1]).toBe(6 + 1 + 1);
    expect(solid(grid, 5, 7, 5)).toBe(true);
    expect(solid(grid, 5, 6, 5)).toBe(false);
  });
  it('align center offsets smaller upper rooms', () => {
    const big = plainSpec({ width: 21, depth: 15 }), small = plainSpec({ width: 11, depth: 9 });
    big.floor = { ...big.floor, width: 21, depth: 15 };
    const { parts } = composeBuilding([big, small], { align: 'center' });
    expect(parts.find(p => p.name === 'level1.interior')!.bbox.min.slice(0, 1)).toEqual([5]);
    expect(parts.find(p => p.name === 'level1.interior')!.bbox.min[2]).toBe(3);
  });
  it('stairwell: stairs rise one block per step, headroom and slab hole are open', () => {
    const lo = plainSpec({ width: 11, depth: 13, height: 6 }), hi = plainSpec({ width: 11, depth: 13, height: 6 });
    const { grid, parts } = composeBuilding([lo, hi], { stairwell: true });
    const R = 6 + 2;
    for (let k = 0; k < R; k++) for (const x of [0, 1]) {
      expect(at(grid, x, 1 + k, k)).toMatch(/^minecraft:stone_brick_stairs\[.*facing=south/);
      for (let h = 1; h <= 3; h++) expect(at(grid, x, 1 + k + h, k)).toBe(AIR);
    }
    // floor of the upper level around the landing is intact
    expect(solid(grid, 0, 8, R)).toBe(true);
    expect(solid(grid, 5, 8, 5)).toBe(true);
    expect(parts.some(p => p.name === 'level0.stairwell')).toBe(true);
    // the slab is open above the upper steps
    expect(at(grid, 0, 7, 6)).toBe('minecraft:stone_brick_stairs[facing=south,half=bottom]');
    expect(solid(grid, 0, 9, 7)).toBe(false);
    expect(solid(grid, 0, 8, 6)).toBe(false);
  });
  it('stairwell alternates side on the next level and throws when it cannot fit', () => {
    const s = () => plainSpec({ width: 11, depth: 13, height: 6 });
    const { grid } = composeBuilding([s(), s(), s()], { stairwell: true });
    // level1 stairs start at the far end on the east side going north
    expect(at(grid, 9, 9, 12)).toMatch(/facing=north/);
    expect(() => composeBuilding([plainSpec({ depth: 6, width: 6 }), plainSpec({ depth: 6, width: 6 })], { stairwell: true })).toThrow(RangeError);
  });
  it('rejects empty list and bad gap', () => {
    expect(() => composeBuilding([])).toThrow(RangeError);
    expect(() => composeBuilding([plainSpec(), plainSpec()], { floorGapThickness: 0 })).toThrow(RangeError);
  });
  it('round-trips through NBT', () => {
    const { grid } = composeBuilding([plainSpec({ width: 11, depth: 13 }), plainSpec({ width: 11, depth: 13 })], { stairwell: true });
    const back = importAny(exportStructureNbt(grid), 'b.nbt');
    expect(back.size).toEqual(grid.size);
    expect(Array.from(back.voxels, v => back.palette[v])).toEqual(Array.from(grid.voxels, v => grid.palette[v]));
  });
});

describe('composeLayout', () => {
  it('rowLayout shares touching walls and composeLayout keeps exact total width', () => {
    const a = plainSpec({ wallThickness: 2 }), b = plainSpec({ wallThickness: 2, width: 9 });
    b.floor = { ...b.floor, width: 9 }; b.ceiling = { ...b.ceiling!, width: 9 };
    const placed = rowLayout([a, b]);
    expect(placed.map(p => [p.x, p.z])).toEqual([[0, 0], [17, 0]]);
    const { grid, parts } = composeLayout(placed);
    // outer: -2 .. (17 + 9 + 2 - 1) = 27  -> 30 wide
    expect(grid.origin[0]).toBe(-2);
    expect(grid.size[0]).toBe(15 + 2 + 9 + 2 * 2);
    expect(grid.size[2]).toBe(11 + 4);
    expect(parts.find(p => p.name === 'room1.interior')!.bbox.min).toEqual([17, 1, 0]);
    // shared wall: x 15..16 solid everywhere in the interior rows
    for (let y = 1; y <= 8; y++) for (let z = 0; z < 11; z++) for (const x of [15, 16]) expect(solid(grid, x, y, z)).toBe(true);
    // both interiors still air
    for (let y = 1; y <= 8; y++) for (let z = 0; z < 11; z++) { expect(solid(grid, 7, y, z)).toBe(false); expect(solid(grid, 20, y, z)).toBe(false); }
  });
  it('a door in the shared wall survives the merge', () => {
    const a = plainSpec({ wallThickness: 2, openings: [{ wall: 'east', offset: 'center', width: 3, height: 3, kind: 'door' }] });
    const b = plainSpec({ wallThickness: 2 });
    const { grid } = composeLayout(rowLayout([a, b]));
    // east wall of a = x 15,16 ; door z centred: (11-3)/2 = 4 from the left (south end) -> z 4..6 by symmetry
    for (const x of [15, 16]) for (const z of [4, 5, 6]) for (let y = 1; y <= 3; y++) expect(at(grid, x, y, z)).toBe(AIR);
    expect(solid(grid, 15, 4, 5)).toBe(true);
    expect(solid(grid, 15, 1, 3)).toBe(true);
  });
  it('z layout and different heights', () => {
    const a = plainSpec({ height: 6 }), b = plainSpec({ height: 10 });
    const placed = rowLayout([a, b], 'z');
    expect(placed[1]).toMatchObject({ x: 0, z: 12 });
    const { grid } = composeLayout(placed);
    expect(grid.size[1]).toBe(1 + 10 + 1);
    expect(solid(grid, 7, 9, 12 + 5)).toBe(false);
    expect(solid(grid, 7, 11, 12 + 5)).toBe(true);
  });
  it('rejects interiors that touch another room or walls', () => {
    const a = plainSpec();
    expect(() => composeLayout([{ spec: a, x: 0, z: 0 }, { spec: plainSpec(), x: 10, z: 0 }])).toThrow(RangeError);
    expect(() => composeLayout([{ spec: a, x: 0, z: 0 }, { spec: plainSpec(), x: 15, z: 0 }])).toThrow(RangeError); // would put a's interior against b's wall
    expect(() => composeLayout([{ spec: a, x: 0, z: 0 }, { spec: plainSpec(), x: 16, z: 0 }])).not.toThrow();
  });
  it('single room layout equals the room (shifted)', () => {
    const r = composeRoom(plainSpec()).grid;
    const { grid } = composeLayout([{ spec: plainSpec(), x: 5, z: 7 }]);
    expect(grid.origin).toEqual([r.origin[0] + 5, r.origin[1], r.origin[2] + 7]);
    expect(Array.from(grid.voxels, v => grid.palette[v])).toEqual(Array.from(r.voxels, v => r.palette[v]));
  });
  it('empty layout is an empty grid', () => {
    expect(composeLayout([]).grid.size).toEqual([0, 0, 0]);
  });
});
