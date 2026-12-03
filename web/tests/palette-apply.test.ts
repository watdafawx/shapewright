import { describe, expect, it } from 'vitest';
import { MAIN, type GenResult } from '../src/gen/types.js';
import {
  PALETTE_PATTERNS,
  applyPalette,
  createPalette,
  packBlockPos,
  paletteFromJson,
  paletteToJson,
  patternIndex,
  type BlockPalette,
} from '../src/palette/index.js';

function makeBox(x0: number, y0: number, z0: number, sx: number, sy: number, sz: number): GenResult {
  const n = sx * sy * sz;
  const cells = new Int32Array(n * 3);
  const labels = new Int16Array(n);
  labels.fill(MAIN);
  let p = 0;
  for (let y = 0; y < sy; y++) {
    for (let z = 0; z < sz; z++) {
      for (let x = 0; x < sx; x++) {
        cells[p++] = x0 + x;
        cells[p++] = y0 + y;
        cells[p++] = z0 + z;
      }
    }
  }
  return { cells, labels };
}

describe('applyPalette', () => {
  it('handles empty GenResult cleanly', () => {
    const empty: GenResult = { cells: new Int32Array(0), labels: new Int16Array(0) };
    const grid = applyPalette(empty, createPalette(['minecraft:stone'], 'RANDOM', 1));
    expect(grid.origin).toEqual([0, 0, 0]);
    expect(grid.size).toEqual([0, 0, 0]);
    expect(grid.palette).toEqual(['minecraft:air']);
    expect(grid.voxels.length).toBe(0);
  });

  it.each(PALETTE_PATTERNS)('matches patternIndex cell-for-cell and is deterministic (%s)', (pattern) => {
    const res = makeBox(-5, -3, -4, 11, 8, 9);
    const entries = ['minecraft:stone', 'minecraft:cobblestone', 'minecraft:andesite', 'minecraft:tuff'];
    const palette: BlockPalette = { entries, pattern, band: 2 };

    const gridA = applyPalette(res, palette, 0);
    const gridB = applyPalette(res, palette, 0);
    expect(gridA.origin).toEqual([-5, -3, -4]);
    expect(gridA.size).toEqual([11, 8, 9]);
    expect(gridA.palette[0]).toBe('minecraft:air');
    expect(gridA.voxels).toEqual(gridB.voxels);

    // Check every single cell against patternIndex
    const [ox, oy, oz] = gridA.origin;
    const [sx, , sz] = gridA.size;
    const minY = -3;
    const maxY = -3 + 8 - 1;
    for (let i = 0; i < res.cells.length; i += 3) {
      const x = res.cells[i];
      const y = res.cells[i + 1];
      const z = res.cells[i + 2];
      const vIdx = (x - ox) + sx * ((z - oz) + sz * (y - oy));
      const got = gridA.palette[gridA.voxels[vIdx]];
      const expectedIdx = patternIndex(pattern, entries.length, 2, x, y, z, minY, maxY, packBlockPos(x, y, z), 0);
      expect(got).toBe(entries[expectedIdx]);
    }
  });

  it('respects seed for RANDOM, NOISE, and NOISY_GRADIENT', () => {
    const res = makeBox(0, 0, 0, 12, 12, 12);
    const entries = ['minecraft:stone', 'minecraft:cobblestone', 'minecraft:andesite', 'minecraft:tuff'];

    for (const pattern of ['RANDOM', 'NOISE', 'NOISY_GRADIENT'] as const) {
      const p: BlockPalette = { entries, pattern, band: 2 };
      const g0 = applyPalette(res, p, 0);
      const g42 = applyPalette(res, p, 42);
      const g42Again = applyPalette(res, p, 42);
      expect(g42.voxels).toEqual(g42Again.voxels);
      let diffs = 0;
      for (let i = 0; i < g0.voxels.length; i++) {
        if (g0.voxels[i] !== g42.voxels[i]) diffs++;
      }
      expect(diffs).toBeGreaterThan(100);
    }
  });

  it('weighted entries produce expected distribution and match repeated strings', () => {
    const res = makeBox(0, 0, 0, 40, 25, 40); // 40,000 cells
    const weighted: BlockPalette = {
      entries: [
        { block: 'minecraft:stone', weight: 3 },
        { block: 'minecraft:cobblestone', weight: 1 },
      ],
      pattern: 'RANDOM',
      band: 1,
    };
    const repeated: BlockPalette = {
      entries: ['minecraft:stone', 'minecraft:stone', 'minecraft:stone', 'minecraft:cobblestone'],
      pattern: 'RANDOM',
      band: 1,
    };

    const gWeighted = applyPalette(res, weighted, 0);
    const gRepeated = applyPalette(res, repeated, 0);

    // Identical cell-for-cell!
    expect(gWeighted.palette).toEqual(gRepeated.palette);
    expect(gWeighted.voxels).toEqual(gRepeated.voxels);

    // Distribution check: ~75% stone, ~25% cobblestone
    const counts = new Map<string, number>();
    for (let i = 0; i < gWeighted.voxels.length; i++) {
      const name = gWeighted.palette[gWeighted.voxels[i]];
      counts.set(name, (counts.get(name) ?? 0) + 1);
    }
    const stoneFrac = (counts.get('minecraft:stone') ?? 0) / 40_000;
    const cobbleFrac = (counts.get('minecraft:cobblestone') ?? 0) / 40_000;
    expect(stoneFrac).toBeGreaterThan(0.73);
    expect(stoneFrac).toBeLessThan(0.77);
    expect(cobbleFrac).toBeGreaterThan(0.23);
    expect(cobbleFrac).toBeLessThan(0.27);
  });

  it('leaves non-cell voxels as air (0) and honors partBlocks overrides', () => {
    // Two diagonal corners of a 3x3x3 box
    const cells = new Int32Array([0, 0, 0, 2, 2, 2, 1, 1, 1]);
    const labels = new Int16Array([MAIN, 0, 1]);
    const palette = createPalette(['minecraft:stone', 'minecraft:andesite'], 'CHECKER', 1);
    const grid = applyPalette({ cells, labels }, palette, 0, {
      partBlocks: ['minecraft:gold_block', ''],
    });
    expect(grid.size).toEqual([3, 3, 3]);
    expect(grid.voxels.length).toBe(27);

    let nonAir = 0;
    for (let i = 0; i < grid.voxels.length; i++) {
      if (grid.voxels[i] !== 0) nonAir++;
    }
    expect(nonAir).toBe(3);

    // (2,2,2) has label 0 -> overridden by gold_block
    const idx222 = 2 + 3 * (2 + 3 * 2);
    expect(grid.palette[grid.voxels[idx222]]).toBe('minecraft:gold_block');

    // (1,1,1) has label 1 with empty block -> uses main palette
    const idx111 = 1 + 3 * (1 + 3 * 1);
    expect(['minecraft:stone', 'minecraft:andesite']).toContain(grid.palette[grid.voxels[idx111]]);
  });

  it('serializes to and from Java PaletteClientState JSON format', () => {
    const p = createPalette(
      [
        { block: 'minecraft:stone_bricks', weight: 2 },
        { block: 'minecraft:cobblestone', weight: 1 },
      ],
      'NOISY_GRADIENT',
      4
    );
    const json = paletteToJson(p);
    expect(json).toEqual({
      source: 'CUSTOM',
      hotbar_slots: 0b1110,
      custom: ['minecraft:stone_bricks', 'minecraft:stone_bricks', 'minecraft:cobblestone'],
      pattern: 'NOISY_GRADIENT',
      band: 4,
    });
    const roundTrip = paletteFromJson(json);
    expect(roundTrip).toEqual({
      entries: ['minecraft:stone_bricks', 'minecraft:stone_bricks', 'minecraft:cobblestone'],
      pattern: 'NOISY_GRADIENT',
      band: 4,
    });
  });

  it('performance: applies palette to 1,000,000 cells within budget', () => {
    const res = makeBox(0, 0, 0, 100, 100, 100); // 1,000,000 cells
    const entries = [
      'minecraft:stone_bricks',
      'minecraft:cobblestone',
      'minecraft:andesite',
      'minecraft:tuff',
    ];

    // Warm up JIT slightly
    applyPalette(makeBox(0, 0, 0, 10, 10, 10), { entries, pattern: 'RANDOM', band: 2 });
    applyPalette(makeBox(0, 0, 0, 10, 10, 10), { entries, pattern: 'NOISE', band: 2 });

    const timings: Record<string, number> = {};
    for (const pattern of ['RANDOM', 'CHECKER', 'LAYERS', 'GRADIENT', 'RINGS', 'NOISE', 'NOISY_GRADIENT'] as const) {
      const t0 = performance.now();
      const grid = applyPalette(res, { entries, pattern, band: 2 }, 0);
      const dt = performance.now() - t0;
      timings[pattern] = Math.round(dt * 10) / 10;
      expect(grid.voxels.length).toBe(1_000_000);
      expect(grid.voxels[0]).toBeGreaterThan(0);
      expect(dt).toBeLessThan(250);
    }
    console.log('1M cell applyPalette timings (ms):', timings);
  });
});
