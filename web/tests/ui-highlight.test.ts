import { describe, expect, it } from 'vitest';
import { familyPaths, flagsFor, matchPalette, parseState } from '../src/render/highlight';
import { normalizeQueries } from '../src/ui/highlight';
import { buildGridMesh, meshTransferables } from '../src/render/mesh';
import { makePaletteTable } from '../src/render/style';

const PAL = [
  'minecraft:air',
  'minecraft:oak_planks',
  'minecraft:oak_stairs[facing=north,half=bottom,shape=straight]',
  'minecraft:oak_stairs[facing=south,half=top,shape=straight]',
  'minecraft:oak_slab[type=bottom]',
  'minecraft:oak_fence[north=true]',
  'minecraft:stone',
  'minecraft:stone_bricks',
  'minecraft:stone_brick_stairs[facing=east]',
  'minecraft:stone_stairs[facing=east]',
  'minecraft:spruce_planks',
  'minecraft:spruce_slab',
  'create:oak_planks',
  'minecraft:quartz_block',
  'minecraft:quartz_stairs[facing=west]',
  'minecraft:glass',
  'minecraft:glass_pane[east=true]',
];

const idx = (flags: Uint8Array): number[] => [...flags].flatMap((f, i) => (f ? [i] : []));

describe('parseState', () => {
  it('splits namespace, path and properties', () => {
    expect(parseState('minecraft:oak_stairs[facing=north,half=top]')).toEqual({ ns: 'minecraft', path: 'oak_stairs', props: [['facing', 'north'], ['half', 'top']] });
    expect(parseState('stone')).toEqual({ ns: 'minecraft', path: 'stone', props: [] });
  });
});

describe('matchPalette', () => {
  it('a plain full block matches its own states and its family, not other woods', () => {
    expect(idx(matchPalette(PAL, ['minecraft:oak_planks']))).toEqual([1, 2, 3, 4, 5]);
  });
  it('stone does not pull in stone bricks, but stone stairs', () => {
    expect(idx(matchPalette(PAL, ['minecraft:stone']))).toEqual([6, 9]);
  });
  it('bricks match brick_ stairs (plural stem)', () => {
    expect(idx(matchPalette(PAL, ['minecraft:stone_bricks']))).toEqual([7, 8]);
  });
  it('_block and _planks stems', () => {
    expect(idx(matchPalette(PAL, ['minecraft:quartz_block']))).toEqual([13, 14]);
    expect(idx(matchPalette(PAL, ['minecraft:spruce_planks']))).toEqual([10, 11]);
  });
  it('a row that is itself a variant matches that block id only (any properties)', () => {
    expect(idx(matchPalette(PAL, ['minecraft:oak_stairs']))).toEqual([2, 3]);
    expect(idx(matchPalette(PAL, ['minecraft:oak_slab']))).toEqual([4]);
  });
  it('an exact state only matches states that contain its properties', () => {
    expect(idx(matchPalette(PAL, ['minecraft:oak_stairs[facing=north]']))).toEqual([2]);
    expect(idx(matchPalette(PAL, ['minecraft:oak_stairs[facing=north,half=top]']))).toEqual([]);
    expect(idx(matchPalette(PAL, ['minecraft:oak_stairs[half=top,shape=straight]']))).toEqual([3]);
  });
  it('namespace is respected', () => {
    expect(idx(matchPalette(PAL, ['create:oak_planks']))).toEqual([12]);
  });
  it('glass does not match glass_pane via the s stem rule, but a plain glass family is only its own suffixes', () => {
    expect(idx(matchPalette(PAL, ['minecraft:glass']))).toEqual([15]);
  });
  it('several queries union; air and empty never match', () => {
    expect(idx(matchPalette(PAL, ['minecraft:stone', 'minecraft:glass']))).toEqual([6, 9, 15]);
    expect(idx(matchPalette(PAL, ['minecraft:air']))).toEqual([]);
    expect(idx(matchPalette(PAL, ['', '  ']))).toEqual([]);
    expect(idx(matchPalette(PAL, []))).toEqual([]);
  });
  it('family paths exclude the block itself', () => {
    const f = familyPaths('oak_planks');
    expect(f.has('oak_stairs')).toBe(true);
    expect(f.has('oak_planks')).toBe(false);
  });
});

describe('flagsFor', () => {
  it('index sets, strings, null', () => {
    expect(idx(flagsFor(PAL, new Set([1, 6, 99, 0]))!)).toEqual([1, 6]);
    expect(idx(flagsFor(PAL, ['minecraft:glass'])!)).toEqual([15]);
    expect(flagsFor(PAL, null)).toBeNull();
    expect(flagsFor(PAL, [])).toBeNull();
    expect(flagsFor(PAL, new Set())).toBeNull();
  });
});

describe('normalizeQueries', () => {
  it('adds the minecraft namespace, drops empties', () => {
    expect(normalizeQueries('oak_planks')).toEqual(['minecraft:oak_planks']);
    expect(normalizeQueries(['stone', '', 'create:cog'])).toEqual(['minecraft:stone', 'create:cog']);
    expect(normalizeQueries('oak_stairs[facing=north]')).toEqual(['minecraft:oak_stairs[facing=north]']);
    expect(normalizeQueries(null)).toEqual([]);
  });
});

describe('performance', () => {
  it('matching a 2000-entry palette is far below 50 ms (voxel count does not matter: nothing is rebuilt)', () => {
    const big = ['minecraft:air'];
    for (let i = 0; i < 2000; i++) big.push(`minecraft:block_${i}_${i % 3 === 0 ? 'stairs' : 'planks'}[facing=north,half=bottom,shape=straight]`);
    const t0 = performance.now();
    for (let k = 0; k < 20; k++) matchPalette(big, ['minecraft:block_5_planks', 'minecraft:block_9']);
    expect((performance.now() - t0) / 20).toBeLessThan(10);
  });
});

describe('mesh vertex ids (highlight attribute)', () => {
  it('tags every vertex with its palette id and ships the buffer', () => {
    const palette = ['minecraft:air', 'minecraft:stone', 'minecraft:oak_planks'];
    const { table, visible } = makePaletteTable(palette);
    const m = buildGridMesh([0, 0, 0], [2, 1, 1], Uint16Array.from([1, 2]), table, { visible });
    expect(m.vertexIds.length).toBe(m.vertexCount);
    const seen = new Set(m.vertexIds);
    expect([...seen].sort()).toEqual([1, 2]);
    expect(meshTransferables(m)).toContain(m.vertexIds.buffer);
  });
  it('highlight flags for a 1M-entry vertex id stream resolve in well under 50 ms', () => {
    const pal = PAL;
    const t0 = performance.now();
    const flags = flagsFor(pal, ['minecraft:oak_planks']);
    const ids = new Uint16Array(1_000_000);
    let hit = 0;
    for (let i = 0; i < ids.length; i++) hit += flags![ids[i] % pal.length];
    expect(hit).toBeGreaterThanOrEqual(0);
    expect(performance.now() - t0).toBeLessThan(50);
  });
});
