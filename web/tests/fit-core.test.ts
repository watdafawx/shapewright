import { describe, expect, it } from 'vitest';
import { blockFamily, fitCells, fitGenerate, smoothGrid, type Sampler } from '../src/fit';
import { defaultParams } from '../src/gen';
import type { BlockGrid } from '../src/gen/types';

const family = { full: 'minecraft:stone_bricks', slab: 'minecraft:stone_brick_slab', stairs: 'minecraft:stone_brick_stairs' };
const one = new Int32Array([0, 0, 0]);
const atBlock = (f: Sampler): Sampler => (x, y, z) => Math.abs(x) < 0.5 && Math.abs(y) < 0.5 && Math.abs(z) < 0.5 && f(x, y, z);

describe('fitting masks and ties', () => {
  it('fits empty, full, both slabs, and all eight stairs', () => {
    expect(fitCells(one, () => false, 'slabs+stairs', family).cells.length).toBe(0);
    const fields: Sampler[] = [() => true, (_x, y) => y < 0, (_x, y) => y >= 0];
    for (let top = 0; top < 2; top++) for (let facing = 0; facing < 4; facing++) fields.push((x, y, z) =>
      Boolean(top) !== (y < 0) || (facing === 0 ? z < 0 : facing === 1 ? x >= 0 : facing === 2 ? z >= 0 : x < 0));
    fields.forEach((f, index) => {
      const result = fitCells(one, atBlock(f), 'slabs+stairs', family);
      expect(Array.from(result.cells)).toEqual([0, 0, 0]);
      expect(Array.from(result.states)).toEqual([index + 1]);
    });
  });
  it('empty wins an exact tie', () => {
    const result = fitCells(one, atBlock((x, y) => y < 0 && x < 0), 'slabs', family);
    expect(result.cells.length).toBe(0);
  });
  it('full wins a full/stair tie', () => {
    // Upper climbing half full; other upper octants half covered: errors tie at 64.
    const result = fitCells(one, atBlock((x, y, z) => y < 0 || z < 0 || x < 0), 'slabs+stairs', family);
    expect(result.states[0]).toBe(1);
  });
  it('off preserves cells and does not sample', () => {
    const result = fitCells(one, () => { throw new Error('sampled'); }, 'off', family);
    expect(result.cells).toEqual(one);
    expect(result.states[0]).toBe(1);
  });
  it('rejects malformed triples and huge sparse bounds', () => {
    expect(() => fitCells(new Int32Array([1]), () => true, 'off', family)).toThrow();
    expect(() => fitCells(new Int32Array([0, 0, 0, 100000, 100000, 100000]), () => true, 'slabs', family)).toThrow();
  });
  it('fits a million solid candidate cells within one second', () => {
    const cells = new Int32Array(3_000_000);
    let n = 0;
    for (let y = 0; y < 100; y++) for (let z = 0; z < 100; z++) for (let x = 0; x < 100; x++) {
      cells[n++] = x; cells[n++] = y; cells[n++] = z;
    }
    const start = performance.now();
    const result = fitCells(cells, (x, y, z) => x >= -0.5 && x <= 99.5 && y >= -0.5 && y <= 99.5 && z >= -0.5 && z <= 99.5, 'slabs+stairs', family);
    const elapsed = performance.now() - start;
    console.log(`fitCells 1M solid cells: ${Math.round(elapsed)}ms`);
    expect(elapsed).toBeLessThan(1000);
    expect(result.cells.length).toBe(3_000_000);
    expect(result.states.every(v => v === 1)).toBe(true);
  });
});

describe('block families', () => {
  it.each([
    ['oak_planks', 'oak'], ['stone_bricks', 'stone_brick'], ['cobblestone', 'cobblestone'],
    ['quartz_block', 'quartz'], ['bricks', 'brick'], ['deepslate_tiles', 'deepslate_tile'],
    ['waxed_oxidized_cut_copper', 'waxed_oxidized_cut_copper'],
  ])('resolves %s', (full, base) => {
    expect(blockFamily(full)).toEqual({ full: `minecraft:${full}`, slab: `minecraft:${base}_slab`, stairs: `minecraft:${base}_stairs` });
  });
  it('handles slab-only blocks and strips properties', () => {
    expect(blockFamily('minecraft:smooth_stone[foo=bar]')).toEqual({ full: 'minecraft:smooth_stone', slab: 'minecraft:smooth_stone_slab', stairs: '' });
  });
  it.each(['dirt', 'glass', 'oak_stairs', 'stone_slab', 'unknown:stone'])('rejects %s', state => expect(blockFamily(state)).toBeNull());
});

describe('conservative grid smoothing', () => {
  const occupied = (g: BlockGrid) => g.voxels.reduce((sum, p) => sum + Number(p !== 0), 0);
  it('smooths sphere stairs, preserves occupied cells, materials and interior', () => {
    const p = { ...defaultParams('SPHERE'), size: 8 };
    const original = fitGenerate(p, 'off', family);
    original.palette.push('minecraft:gold_block');
    const special = original.voxels.findIndex(v => v !== 0);
    original.voxels[special] = original.palette.length - 1;
    const result = smoothGrid(original, 'slabs+stairs', family);
    expect(occupied(result)).toBe(occupied(original));
    expect(result.voxels[special]).toBe(original.voxels[special]);
    expect(result.voxels.some((v, i) => v !== original.voxels[i])).toBe(true);
    const [sx, sy, sz] = original.size;
    for (let y = 1; y < sy - 1; y++) for (let z = 1; z < sz - 1; z++) for (let x = 1; x < sx - 1; x++) {
      const i = x + sx * (z + sz * y), d = original.voxels;
      if (d[i] && d[i - 1] && d[i + 1] && d[i - sx] && d[i + sx] && d[i - sx * sz] && d[i + sx * sz]) expect(result.voxels[i]).toBe(d[i]);
    }
    expect(original.palette).toHaveLength(13);
  });
  it('auto resolves each material independently, leaves unsupported blocks', () => {
    const p = { ...defaultParams('SPHERE'), size: 4 };
    const g = fitGenerate(p, 'off', family);
    g.palette[1] = 'minecraft:oak_planks';
    const result = smoothGrid(g, 'slabs', 'auto');
    expect(result.palette.some(p => p.startsWith('minecraft:oak_slab'))).toBe(true);
    expect(occupied(result)).toBe(occupied(g));
    g.palette[1] = 'minecraft:glass';
    expect(smoothGrid(g, 'slabs', 'auto').voxels).toEqual(g.voxels);
  });
  it('one million solid cells stay interior, within one second', () => {
    const grid: BlockGrid = { origin: [0, 0, 0], size: [100, 100, 100], palette: ['minecraft:air', family.full], voxels: new Uint16Array(1_000_000).fill(1) };
    const start = performance.now();
    const result = smoothGrid(grid, 'slabs+stairs', 'auto');
    const elapsed = performance.now() - start;
    console.log(`smoothGrid 1M solid cells: ${Math.round(elapsed)}ms`);
    expect(elapsed).toBeLessThan(1000);
    expect(result.voxels).toEqual(grid.voxels);
  });
});
