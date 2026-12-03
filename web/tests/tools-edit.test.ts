import { describe, expect, it } from 'vitest';
import {
  countBlocks, fillHollow, findBlocks, floodFill, floodRegion, hollowOut, removeBlock, replaceBlocks, replaceWithPalette,
} from '../src/tools/index.js';
import { createPalette } from '../src/palette/index.js';
import { at, makeGrid, states } from './tools-util.js';

const solidCube = (n: number, block = 'minecraft:stone') => makeGrid([n, n, n], () => block);
const count = (g: { voxels: Uint16Array }) => g.voxels.reduce((n, v) => n + (v ? 1 : 0), 0);

describe('replaceBlocks / removeBlock', () => {
  const g = makeGrid([4, 1, 1], (x) => ['minecraft:stone', 'minecraft:oak_stairs[facing=north,half=bottom]', 'minecraft:oak_stairs[facing=east,half=top]', 'minecraft:dirt'][x]);

  it('replaces by id (any properties) and counts', () => {
    const r = replaceBlocks(g, { 'minecraft:stone': 'minecraft:glass', 'oak_stairs': 'minecraft:air' });
    expect(r.count).toBe(3);
    expect(states(r.grid)).toEqual(['minecraft:glass', 'minecraft:air', 'minecraft:air', 'minecraft:dirt']);
  });
  it('matchProperties compares the whole state', () => {
    const r = replaceBlocks(g, { 'minecraft:oak_stairs[half=bottom,facing=north]': 'minecraft:gold_block' }, { matchProperties: true });
    expect(r.count).toBe(1);
    expect(states(r.grid)).toEqual(['minecraft:stone', 'minecraft:gold_block', 'minecraft:oak_stairs[facing=east,half=top]', 'minecraft:dirt']);
    const none = replaceBlocks(g, { 'minecraft:oak_stairs': 'minecraft:gold_block' }, { matchProperties: true });
    expect(none.count).toBe(0);
  });
  it('carries properties between same-kind blocks, not between different kinds', () => {
    const r = replaceBlocks(g, { 'minecraft:oak_stairs': 'minecraft:stone_stairs' });
    expect(at(r.grid, 1, 0, 0)).toBe('minecraft:stone_stairs[facing=north,half=bottom]');
    expect(at(r.grid, 2, 0, 0)).toBe('minecraft:stone_stairs[facing=east,half=top]');
    const r2 = replaceBlocks(g, { 'minecraft:oak_stairs': 'minecraft:stone' });
    expect(at(r2.grid, 1, 0, 0)).toBe('minecraft:stone');
    const r3 = replaceBlocks(g, { 'minecraft:oak_stairs': 'minecraft:stone_stairs[waterlogged=true]' });
    expect(at(r3.grid, 1, 0, 0)).toBe('minecraft:stone_stairs[waterlogged=true]');
  });
  it('rules apply to the original blocks (swap works)', () => {
    const r = replaceBlocks(g, { 'minecraft:stone': 'minecraft:dirt', 'minecraft:dirt': 'minecraft:stone' });
    expect(at(r.grid, 0, 0, 0)).toBe('minecraft:dirt');
    expect(at(r.grid, 3, 0, 0)).toBe('minecraft:stone');
    expect(r.count).toBe(2);
  });
  it('does not mutate the input and compacts the palette', () => {
    const before = g.voxels.slice();
    const r = replaceBlocks(g, { 'minecraft:stone': 'minecraft:dirt' });
    expect(g.voxels).toEqual(before);
    expect(r.grid.palette).not.toContain('minecraft:stone');
  });
  it('removeBlock counts and clears', () => {
    const r = removeBlock(g, ['minecraft:stone', 'minecraft:dirt']);
    expect(r.count).toBe(2);
    expect(count(r.grid)).toBe(2);
    expect(removeBlock(g, /stairs/).count).toBe(2);
    expect(removeBlock(g, (s) => s.endsWith('dirt')).count).toBe(1);
  });
});

describe('replaceWithPalette', () => {
  it('replaces only matching blocks with palette blocks, gradient runs bottom -> top', () => {
    const g = makeGrid([3, 4, 3], (_x, y) => (y === 3 ? 'minecraft:dirt' : 'minecraft:stone'));
    const pal = createPalette(['minecraft:red_wool', 'minecraft:white_wool'], 'GRADIENT', 1);
    const r = replaceWithPalette(g, 'minecraft:stone', pal, 0);
    expect(r.count).toBe(27);
    expect(at(r.grid, 1, 0, 1)).toBe('minecraft:red_wool');
    expect(at(r.grid, 1, 2, 1)).toBe('minecraft:white_wool');
    expect(at(r.grid, 1, 3, 1)).toBe('minecraft:dirt');
    expect(r.grid.palette).not.toContain('minecraft:stone');
  });
  it('RANDOM keeps to the palette and respects the seed', () => {
    const g = makeGrid([8, 8, 8], () => 'minecraft:stone');
    const pal = createPalette([{ block: 'minecraft:a', weight: 3 }, { block: 'minecraft:b', weight: 1 }], 'RANDOM', 1);
    const a = replaceWithPalette(g, 'stone', pal, 5).grid;
    const b = replaceWithPalette(g, 'stone', pal, 5).grid;
    expect(a.voxels).toEqual(b.voxels);
    expect(new Set(a.palette)).toEqual(new Set(['minecraft:air', 'minecraft:a', 'minecraft:b']));
    const na = a.voxels.filter((v) => a.palette[v] === 'minecraft:a').length;
    expect(na).toBeGreaterThan(256); // ~75% of 512
    expect(replaceWithPalette(g, 'dirt', pal, 5).count).toBe(0);
  });
  it('works with a grid origin (pattern uses world coordinates)', () => {
    const g = makeGrid([2, 2, 2], () => 'minecraft:stone', [100, 64, -20]);
    const r = replaceWithPalette(g, 'minecraft:stone', createPalette(['minecraft:a', 'minecraft:b'], 'LAYERS', 1), 0);
    expect(r.grid.origin).toEqual([100, 64, -20]);
    expect(at(r.grid, 0, 0, 0)).not.toBe(at(r.grid, 0, 1, 0));
  });
});

describe('hollowOut / fillHollow', () => {
  it('hollows a solid cube to a 1 thick shell', () => {
    const r = hollowOut(solidCube(5));
    expect(r.count).toBe(27);
    expect(count(r.grid)).toBe(125 - 27);
    expect(at(r.grid, 2, 2, 2)).toBe('minecraft:air');
    expect(at(r.grid, 1, 1, 1)).toBe('minecraft:air');
    expect(at(r.grid, 0, 2, 2)).toBe('minecraft:stone');
    expect(at(r.grid, 1, 0, 1)).toBe('minecraft:stone');
  });
  it('thickness 2 and 26-connectivity', () => {
    expect(hollowOut(solidCube(5), { thickness: 2 }).count).toBe(1);
    expect(hollowOut(solidCube(7), { thickness: 2 }).count).toBe(27);
    expect(hollowOut(solidCube(5), { connectivity: 26 }).count).toBe(27);
    expect(hollowOut(solidCube(7), { connectivity: 26, thickness: 2 }).count).toBe(27);
    expect(hollowOut(solidCube(4)).count).toBe(8);
  });
  it('edgeIsAir=false does not shell the grid faces', () => {
    const open = makeGrid([5, 5, 5], (_x, y) => (y === 4 ? null : 'minecraft:stone')); // open top
    expect(at(hollowOut(open).grid, 0, 1, 2)).toBe('minecraft:stone');
    expect(at(hollowOut(open, { edgeIsAir: false }).grid, 0, 1, 2)).toBe('minecraft:air');
    expect(at(hollowOut(open, { edgeIsAir: false }).grid, 2, 3, 2)).toBe('minecraft:stone'); // under the open top
  });
  it('a sphere keeps a closed shell (interior removed, shell sealed against 6-flood)', () => {
    const n = 21, c = 10;
    const ball = makeGrid([n, n, n], (x, y, z) => ((x - c) ** 2 + (y - c) ** 2 + (z - c) ** 2 <= 81 ? 'minecraft:stone' : null));
    const h = hollowOut(ball).grid;
    expect(count(h)).toBeLessThan(count(ball));
    expect(at(h, c, c, c)).toBe('minecraft:air');
    // sealed: filling the cavity touches only the inside
    const f = fillHollow(h, 'minecraft:water');
    expect(f.count).toBe(count(ball) - count(h));
  });
  it('exteriorOnly keeps walls around sealed cavities thick', () => {
    const g = makeGrid([7, 7, 7], (x, y, z) => (x === 3 && y === 3 && z === 3 ? null : 'minecraft:stone'));
    expect(at(hollowOut(g).grid, 3, 3, 4)).toBe('minecraft:stone');
    expect(at(hollowOut(g, { exteriorOnly: true }).grid, 3, 3, 4)).toBe('minecraft:air');
    expect(at(hollowOut(g, { exteriorOnly: true, connectivity: 26 }).grid, 3, 3, 4)).toBe('minecraft:air');
  });
  it('fillHollow fills sealed air only', () => {
    const shell = hollowOut(solidCube(5)).grid;
    const f = fillHollow(shell, 'minecraft:water');
    expect(f.count).toBe(27);
    expect(at(f.grid, 2, 2, 2)).toBe('minecraft:water');
    // open a hole: nothing is sealed any more
    const holed = removeBlock(makeGrid([5, 5, 5], (x, y, z) => (x === 0 || y === 0 || z === 0 || x === 4 || y === 4 || z === 4 ? 'minecraft:stone' : null), [0, 0, 0]), () => false).grid;
    holed.voxels[2 + 5 * (2 + 5 * 4)] = 0; // hole in the top face
    expect(fillHollow(holed, 'minecraft:water').count).toBe(0);
  });
});

describe('floodFill', () => {
  // two stone voxels touching only diagonally, plus dirt
  const g = makeGrid([3, 1, 3], (x, _y, z) => (x === 0 && z === 0 ? 'minecraft:stone' : x === 1 && z === 1 ? 'minecraft:stone' : x === 2 && z === 2 ? 'minecraft:dirt' : null), [10, 0, 10]);

  it('6-connectivity stops at diagonals, 18 does not reach corner-only voxels, 26 does', () => {
    expect(floodRegion(g, [10, 0, 10]).count).toBe(1);
    expect(floodRegion(g, [10, 0, 10], { connectivity: 18 }).count).toBe(2);
    expect(floodRegion(g, [10, 0, 10], { connectivity: 26 }).count).toBe(2);
    const cube = makeGrid([3, 3, 3], (x, y, z) => ((x === 0 && y === 0 && z === 0) || (x === 1 && y === 1 && z === 1) ? 'minecraft:stone' : null));
    expect(floodRegion(cube, [0, 0, 0], { connectivity: 18 }).count).toBe(1);
    expect(floodRegion(cube, [0, 0, 0], { connectivity: 26 }).count).toBe(2);
  });
  it('fills air regions and respects solid mode', () => {
    const r = floodFill(g, [12, 0, 10], 'minecraft:water');
    // 6-connected air pocket (1,0) (2,0) (2,1)
    expect(r.count).toBe(3);
    expect(at(r.grid, 1, 0, 0)).toBe('minecraft:water');
    expect(floodRegion(g, [10, 0, 10], { match: 'solid', connectivity: 26 }).count).toBe(3);
    expect(floodRegion(g, [99, 0, 99]).count).toBe(0);
  });
});

describe('countBlocks / findBlocks', () => {
  it('lists blocks with stacks, double slabs count twice, upper doors and beds once', () => {
    const g = makeGrid([130, 1, 1], (x) => (x < 130 ? 'minecraft:stone' : null));
    const m = countBlocks(g);
    expect(m).toHaveLength(1);
    expect(m[0]).toMatchObject({ id: 'minecraft:stone', count: 130, items: 130, stacks: 2, remainder: 2, stackSize: 64 });

    const mix = makeGrid([8, 1, 1], (x) =>
      ['minecraft:oak_slab[type=double]', 'minecraft:oak_slab[type=bottom]', 'minecraft:oak_door[half=lower]', 'minecraft:oak_door[half=upper]',
        'minecraft:red_bed[part=foot]', 'minecraft:red_bed[part=head]', 'minecraft:oak_wall_sign[facing=north]', 'minecraft:oak_sign[rotation=1]'][x]);
    const byId = Object.fromEntries(countBlocks(mix).map((e) => [e.id, e]));
    expect(byId['minecraft:oak_slab']).toMatchObject({ count: 2, items: 3 });
    expect(byId['minecraft:oak_door']).toMatchObject({ count: 2, items: 1 });
    expect(byId['minecraft:red_bed']).toMatchObject({ items: 1, stackSize: 1 });
    expect(byId['minecraft:oak_sign']).toMatchObject({ count: 2, items: 2, stackSize: 16 });
    expect(countBlocks(mix, { byState: true }).length).toBe(8);
    expect(countBlocks(mix)[0].block).toBe('minecraft:oak_slab'); // most items first
  });
  it('findBlocks returns world coordinates', () => {
    const g = makeGrid([3, 2, 2], (x, y, z) => ((x + y + z) % 2 === 0 ? 'minecraft:gold_block' : 'minecraft:stone'), [10, 20, 30]);
    const f = findBlocks(g, 'gold_block');
    expect(f.length / 3).toBe(6);
    expect(Array.from(f.slice(0, 3))).toEqual([10, 20, 30]);
    expect(findBlocks(g, 'minecraft:gold_block', { limit: 2 }).length).toBe(6);
    expect(findBlocks(g, 'minecraft:air').length).toBe(0);
  });
});
