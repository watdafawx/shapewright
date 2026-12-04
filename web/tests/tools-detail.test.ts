import { describe, expect, it } from 'vitest';
import { placeLights, rollAt, scatterBlocks, trimEdges } from '../src/tools/detail.js';
import { at, makeGrid, states } from './tools-util.js';

const BRICK = 'minecraft:stone_bricks';

describe('rollAt', () => {
  it('is deterministic and within [0, 1)', () => {
    for (let i = 0; i < 200; i++) {
      const a = rollAt(i, i * 3, i * 7, 5);
      expect(a).toBe(rollAt(i, i * 3, i * 7, 5));
      expect(a).toBeGreaterThanOrEqual(0);
      expect(a).toBeLessThan(1);
    }
  });
  it('changes with the seed and is roughly uniform', () => {
    let hits = 0;
    const N = 20000;
    for (let i = 0; i < N; i++) if (rollAt(i % 40, (i >> 3) % 40, i >> 6, 9) < 0.25) hits++;
    expect(hits / N).toBeGreaterThan(0.22);
    expect(hits / N).toBeLessThan(0.28);
    expect(rollAt(1, 2, 3, 1)).not.toBe(rollAt(1, 2, 3, 2));
  });
});

describe('scatterBlocks', () => {
  const cube = () => makeGrid([6, 6, 6], () => BRICK);

  it('changes about `chance` of the exposed blocks, never the buried ones', () => {
    const g = cube();
    const r = scatterBlocks(g, { from: BRICK, to: ['minecraft:mossy_stone_bricks'], chance: 0.5, seed: 3 });
    expect(r.count).toBeGreaterThan(0);
    const mossy = states(r.grid).filter((s) => s === 'minecraft:mossy_stone_bricks').length;
    expect(mossy).toBe(r.count);
    // the 4x4x4 core (voxels 1..4 on every axis) has no outside face
    for (let y = 1; y < 5; y++) for (let z = 1; z < 5; z++) for (let x = 1; x < 5; x++) expect(at(r.grid, x, y, z)).toBe(BRICK);
  });

  it('is repeatable and seed dependent', () => {
    const a = scatterBlocks(cube(), { from: BRICK, to: ['minecraft:cracked_stone_bricks'], chance: 0.4, seed: 7 });
    const b = scatterBlocks(cube(), { from: BRICK, to: ['minecraft:cracked_stone_bricks'], chance: 0.4, seed: 7 });
    const c = scatterBlocks(cube(), { from: BRICK, to: ['minecraft:cracked_stone_bricks'], chance: 0.4, seed: 8 });
    expect(states(a.grid)).toEqual(states(b.grid));
    expect(states(a.grid)).not.toEqual(states(c.grid));
  });

  it('chance 0 and 1 are exact, and an input grid is never mutated', () => {
    const g = cube();
    const before = states(g);
    expect(scatterBlocks(g, { from: BRICK, to: ['minecraft:stone'], chance: 0 }).count).toBe(0);
    const all = scatterBlocks(g, { from: BRICK, to: ['minecraft:stone'], chance: 1 });
    expect(all.count).toBe(6 * 6 * 6 - 4 * 4 * 4);
    expect(states(g)).toEqual(before);
  });

  it('splits hits across several targets', () => {
    const g = makeGrid([20, 1, 20], () => BRICK);
    const r = scatterBlocks(g, { from: BRICK, to: ['minecraft:mossy_stone_bricks', 'minecraft:cracked_stone_bricks'], chance: 0.6, seed: 2 });
    const s = states(r.grid);
    const mossy = s.filter((x) => x === 'minecraft:mossy_stone_bricks').length;
    const cracked = s.filter((x) => x === 'minecraft:cracked_stone_bricks').length;
    expect(mossy).toBeGreaterThan(40);
    expect(cracked).toBeGreaterThan(40);
    expect(mossy + cracked).toBe(r.count);
  });

  it('keeps facing when swapping like for like', () => {
    const g = makeGrid([3, 1, 3], () => 'minecraft:stone_brick_stairs[facing=east,half=bottom]');
    const r = scatterBlocks(g, { from: 'minecraft:stone_brick_stairs', to: ['minecraft:mossy_stone_brick_stairs'], chance: 1 });
    expect(at(r.grid, 0, 0, 0)).toBe('minecraft:mossy_stone_brick_stairs[facing=east,half=bottom]');
  });

  it('leaves other blocks alone and ignores an empty grid', () => {
    const g = makeGrid([4, 1, 4], (x) => (x < 2 ? BRICK : 'minecraft:oak_planks'));
    const r = scatterBlocks(g, { from: BRICK, to: ['minecraft:stone'], chance: 1 });
    expect(at(r.grid, 3, 0, 0)).toBe('minecraft:oak_planks');
    expect(scatterBlocks(makeGrid([0, 0, 0], () => null), { from: BRICK, to: ['minecraft:stone'], chance: 1 }).count).toBe(0);
  });
});

describe('trimEdges', () => {
  it('outlines the 12 edges of a cube (edges mode) and the 8 corners (corners mode)', () => {
    const g = makeGrid([4, 4, 4], () => BRICK);
    const edges = trimEdges(g, { trim: 'minecraft:polished_andesite', mode: 'edges' });
    // every voxel on the 12 edges: 8 corners + 12 edges * 2 inner voxels
    expect(edges.count).toBe(8 + 12 * 2);
    const corners = trimEdges(g, { trim: 'minecraft:polished_andesite', mode: 'corners' });
    expect(corners.count).toBe(8);
    expect(at(corners.grid, 0, 0, 0)).toBe('minecraft:polished_andesite');
    expect(at(corners.grid, 1, 0, 0)).toBe(BRICK);
  });

  it('does not treat a thin wall as an edge, but trims its rim', () => {
    const g = makeGrid([5, 4, 1], () => BRICK);
    const r = trimEdges(g, { trim: 'minecraft:stone', mode: 'edges' });
    // the wall is one block thick (z): the two big faces are the same axis. Edges are the rim of the 5x4 slab.
    expect(at(r.grid, 2, 1, 0)).toBe(BRICK);
    expect(at(r.grid, 0, 1, 0)).toBe('minecraft:stone');
    expect(at(r.grid, 2, 0, 0)).toBe('minecraft:stone');
  });

  it('only trims the block asked for', () => {
    const g = makeGrid([3, 3, 3], (x, y) => (y === 0 ? 'minecraft:stone' : BRICK));
    const r = trimEdges(g, { from: BRICK, trim: 'minecraft:gold_block', mode: 'corners' });
    expect(at(r.grid, 0, 0, 0)).toBe('minecraft:stone');
    expect(at(r.grid, 0, 2, 0)).toBe('minecraft:gold_block');
  });
});

describe('placeLights', () => {
  it('puts lights on a lattice over the walls, not on roof or floor', () => {
    const g = makeGrid([9, 9, 9], () => BRICK);
    const r = placeLights(g, { block: 'minecraft:sea_lantern', spacing: 4, faces: 'side' });
    expect(r.count).toBeGreaterThan(0);
    for (let y = 0; y < 9; y++) {
      for (let z = 0; z < 9; z++) {
        for (let x = 0; x < 9; x++) {
          if (at(r.grid, x, y, z) !== 'minecraft:sea_lantern') continue;
          const onWall = x === 0 || x === 8 || z === 0 || z === 8;
          expect(onWall).toBe(true);
        }
      }
    }
  });

  it('puts the same number of lights on a wall wherever the wall sits along its normal', () => {
    // two thin walls, one at x=0 and one at x=3 (not a multiple of the spacing)
    const wall = (xAt: number) => makeGrid([5, 9, 9], (x) => (x === xAt ? BRICK : null));
    const a = placeLights(wall(0), { block: 'minecraft:glowstone', spacing: 4 });
    const b = placeLights(wall(3), { block: 'minecraft:glowstone', spacing: 4 });
    expect(a.count).toBeGreaterThan(0);
    expect(b.count).toBe(a.count);
  });

  it('respects `from`, `offset` and a spacing floor of 2', () => {
    const g = makeGrid([6, 6, 1], (x) => (x < 3 ? BRICK : 'minecraft:oak_planks'));
    const r = placeLights(g, { block: 'minecraft:glowstone', spacing: 1, from: BRICK, faces: 'all' });
    expect(states(r.grid).filter((s) => s === 'minecraft:oak_planks').length).toBe(3 * 6);
    expect(r.count).toBeGreaterThan(0);
    const o = placeLights(g, { block: 'minecraft:glowstone', spacing: 3, faces: 'all', offset: [1, 1, 0] });
    expect(at(o.grid, 1, 1, 0)).toBe('minecraft:glowstone');
  });

  it('ignores closed interior surfaces when exteriorOnly is on', () => {
    // a box with a 2 thick shell around a sealed room: the inner layer only touches the room
    const d = (x: number) => Math.min(x, 8 - x);
    const g = makeGrid([9, 9, 9], (x, y, z) => (Math.min(d(x), d(y), d(z)) < 2 ? BRICK : null));
    const outer = placeLights(g, { block: 'minecraft:sea_lantern', spacing: 2, faces: 'all', exteriorOnly: true });
    const any = placeLights(g, { block: 'minecraft:sea_lantern', spacing: 2, faces: 'all', exteriorOnly: false });
    expect(any.count).toBeGreaterThan(outer.count);
    // (1,4,4) is on the room side of the wall: lit only when closed rooms count as open air
    expect(at(outer.grid, 1, 4, 4)).toBe(BRICK);
    expect(at(any.grid, 1, 4, 4)).toBe('minecraft:sea_lantern');
  });
});
