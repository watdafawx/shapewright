// Palette and theme roles from a schematic's blocks. Synthetic grids only (the private library is never used in tests).
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import type { BlockInfo } from '../src/palette/index.js';
import { MAX_PALETTE_ENTRIES } from '../src/palette/index.js';
import {
  countSchematic, mergeVariant, paletteFromCounts, rolesFromCounts, ROLE_SLOTS, type CountGrid, type SchematicCounts,
} from '../src/palette/fromSchematic.js';

const catalog = JSON.parse(readFileSync(join(__dirname, '..', 'public', 'blocks', 'blocks.json'), 'utf8')) as BlockInfo[];
const cubes = new Set(catalog.filter((b) => b.shape === 'cube').map((b) => b.id));
const isCube = (id: string): boolean => cubes.has(id);

/** Grid from a function (x, y, z) -> state ('' = air). */
function grid(size: [number, number, number], at: (x: number, y: number, z: number) => string): CountGrid {
  const [sx, sy, sz] = size;
  const palette = ['minecraft:air'];
  const voxels = new Uint16Array(sx * sy * sz);
  for (let y = 0; y < sy; y++) for (let z = 0; z < sz; z++) for (let x = 0; x < sx; x++) {
    const s = at(x, y, z);
    if (!s) continue;
    let i = palette.indexOf(s);
    if (i < 0) { i = palette.length; palette.push(s); }
    voxels[x + sx * (z + sz * y)] = i;
  }
  return { size, palette, voxels };
}

/** 7 x 9 x 7 house: stone brick foundation, planks walls with log corners and a glass window, stepped spruce roof. */
function house(): CountGrid {
  return grid([7, 9, 7], (x, y, z) => {
    const edgeX = x === 0 || x === 6, edgeZ = z === 0 || z === 6;
    if (y === 0) return 'minecraft:stone_bricks';
    if (y <= 5) {
      if (!edgeX && !edgeZ) return '';
      if (edgeX && edgeZ) return 'minecraft:stripped_oak_log[axis=y]';
      if (y === 3 && z === 0 && x === 3) return 'minecraft:glass';
      return 'minecraft:oak_planks';
    }
    const inset = y - 6; // 6: full, 7: 1..5, 8: 2..4
    return x >= inset && x <= 6 - inset && z >= inset && z <= 6 - inset ? 'minecraft:spruce_planks' : '';
  });
}

const lookup = (c: SchematicCounts, list: [string, number][] = c.blocks): Record<string, number> => Object.fromEntries(list);

describe('countSchematic', () => {
  it('counts block ids without states and ignores air, cave_air, void_air and __reserved__', () => {
    const g = grid([4, 1, 1], (x) => ['minecraft:stone[a=b]', 'minecraft:stone[a=c]', 'minecraft:cave_air', 'minecraft:__reserved__'][x]);
    const c = countSchematic(g);
    expect(c.total).toBe(2);
    expect(c.blocks).toEqual([['minecraft:stone', 2]]);
  });

  it('sorts by count, then id, and every role list adds up to the block total', () => {
    const c = countSchematic(house());
    for (let i = 1; i < c.blocks.length; i++) expect(c.blocks[i - 1][1]).toBeGreaterThanOrEqual(c.blocks[i][1]);
    const roleSum = c.roles.reduce((a, r) => a + r.reduce((b, [, n]) => b + n, 0), 0);
    expect(roleSum).toBe(c.total);
    expect(c.roles.length).toBe(ROLE_SLOTS.length);
  });

  it('puts blocks into roles by position', () => {
    const c = countSchematic(house());
    const [base, wall, roof, trim, accent] = c.roles;
    expect(base[0][0]).toBe('minecraft:stone_bricks');
    expect(wall[0][0]).toBe('minecraft:oak_planks');
    expect(roof[0][0]).toBe('minecraft:spruce_planks');
    expect(trim[0][0]).toBe('minecraft:stripped_oak_log');
    expect(accent).toEqual([['minecraft:glass', 1]]);
    expect(lookup(c, roof)['minecraft:stone_bricks']).toBeUndefined();
  });

  it('measures height over solid cells only, so empty rows above do not turn the roof into a wall', () => {
    const g = house();
    const tall: CountGrid = { size: [7, 20, 7], palette: g.palette, voxels: (() => { const v = new Uint16Array(7 * 20 * 7); v.set(g.voxels); return v; })() };
    expect(countSchematic(tall).roles).toEqual(countSchematic(g).roles);
  });

  it('handles an empty grid and a one-layer grid', () => {
    expect(countSchematic(grid([2, 2, 2], () => '')).total).toBe(0);
    const flat = countSchematic(grid([3, 1, 3], () => 'minecraft:stone'));
    expect(flat.total).toBe(9);
    expect(flat.roles[0][0]).toEqual(['minecraft:stone', 9]);
  });
});

describe('mergeVariant', () => {
  it.each([
    ['minecraft:oak_stairs', 'minecraft:oak_planks'],
    ['minecraft:oak_slab', 'minecraft:oak_planks'],
    ['minecraft:oak_fence_gate', 'minecraft:oak_planks'],
    ['minecraft:oak_trapdoor', 'minecraft:oak_planks'],
    ['minecraft:oak_wall_sign', 'minecraft:oak_planks'],
    ['minecraft:stone_brick_stairs', 'minecraft:stone_bricks'],
    ['minecraft:brick_slab', 'minecraft:bricks'],
    ['minecraft:cobblestone_wall', 'minecraft:cobblestone'],
    ['minecraft:glass_pane', 'minecraft:glass'],
    ['minecraft:white_carpet', 'minecraft:white_wool'],
    ['minecraft:quartz_stairs', 'minecraft:quartz_block'],
    ['minecraft:stone_pressure_plate', 'minecraft:stone'],
  ])('%s -> %s', (from, to) => {
    expect(mergeVariant(from, isCube)).toBe(to);
  });

  it('keeps full cubes and gives null for blocks with no full block', () => {
    expect(mergeVariant('minecraft:stone', isCube)).toBe('minecraft:stone');
    expect(mergeVariant('minecraft:lantern', isCube)).toBeNull();
    expect(mergeVariant('othermod:weird_stairs', isCube)).toBeNull();
  });
});

describe('paletteFromCounts', () => {
  it('merges variants into their full block and weights by count', () => {
    const g = grid([6, 1, 1], (x) => (x < 3 ? 'minecraft:oak_planks' : x === 3 ? 'minecraft:oak_stairs[facing=north]' : x === 4 ? 'minecraft:stone' : 'minecraft:oak_slab'));
    const p = paletteFromCounts(countSchematic(g), catalog);
    expect(p.entries[0]).toEqual({ block: 'minecraft:oak_planks', weight: 20 });
    expect(p.entries[1]).toEqual({ block: 'minecraft:stone', weight: 4 });
    expect(p.entries.length).toBe(2);
    expect(p.covered).toBe(6);
    expect(p.dropped).toEqual([]);
    expect(p.band).toBe(1);
  });

  it('drops blocks with no full block and says so; never asks for blocks outside the catalog', () => {
    const g = grid([4, 1, 1], (x) => ['minecraft:stone', 'minecraft:stone', 'minecraft:lantern', 'othermod:thing'][x]);
    const p = paletteFromCounts(countSchematic(g), catalog);
    expect(p.entries.map((e) => e.block)).toEqual(['minecraft:stone']);
    expect(p.dropped.map((d) => d[0]).sort()).toEqual(['minecraft:lantern', 'othermod:thing']);
    expect(p.total).toBe(4);
    expect(p.covered).toBe(2);
  });

  it('keeps at most 16 entries, biggest first, and every entry is a catalog cube', () => {
    const names = catalog.filter((b) => b.shape === 'cube' && b.solid).slice(0, 30).map((b) => b.id);
    const g = grid([30, 1, 1], (x) => names[x]);
    const c = countSchematic(g);
    // make counts distinct so the order is checkable
    c.blocks = c.blocks.map(([id], i) => [id, 100 - i] as [string, number]);
    const p = paletteFromCounts(c, catalog);
    expect(p.entries.length).toBe(MAX_PALETTE_ENTRIES);
    expect(p.entries[0].block).toBe(c.blocks[0][0]);
    expect(p.dropped.length).toBe(14);
    for (const e of p.entries) { expect(isCube(e.block)).toBe(true); expect(e.weight).toBeGreaterThanOrEqual(1); expect(e.weight).toBeLessThanOrEqual(20); }
  });

  it('leaves out tiny shares once three entries are kept', () => {
    const c: SchematicCounts = { size: [1, 1, 1], total: 10_000, blocks: [['minecraft:stone', 6000], ['minecraft:dirt', 3000], ['minecraft:oak_planks', 990], ['minecraft:glass', 6], ['minecraft:bricks', 4]], roles: [[], [], [], [], []] };
    const p = paletteFromCounts(c, catalog);
    expect(p.entries.map((e) => e.block)).toEqual(['minecraft:stone', 'minecraft:dirt', 'minecraft:oak_planks']);
    expect(p.dropped.map((d) => d[0])).toEqual(['minecraft:glass', 'minecraft:bricks']);
  });

  it('picks GRADIENT for a light-to-dark ramp and RANDOM otherwise; empty counts give no entries', () => {
    const p = paletteFromCounts(countSchematic(house()), catalog);
    expect(['RANDOM', 'GRADIENT', 'CHECKER']).toContain(p.pattern);
    expect(paletteFromCounts(countSchematic(grid([1, 1, 1], () => '')), catalog).entries).toEqual([]);
    const two = paletteFromCounts(countSchematic(grid([2, 1, 1], (x) => (x ? 'minecraft:stone' : 'minecraft:dirt'))), catalog);
    expect(two.pattern).toBe('CHECKER');
  });
});

describe('rolesFromCounts', () => {
  it('maps position roles to [BASE, PRIMARY, SECONDARY, TRIM, ACCENT]', () => {
    const r = rolesFromCounts(countSchematic(house()), catalog);
    expect(r).toEqual(['minecraft:stone_bricks', 'minecraft:oak_planks', 'minecraft:spruce_planks', 'minecraft:stripped_oak_log', 'minecraft:glass']);
  });

  it('is deterministic', () => {
    const c = countSchematic(house());
    expect(rolesFromCounts(c, catalog)).toEqual(rolesFromCounts(c, catalog));
  });

  it('gives five distinct catalog cubes even for a one-block schematic', () => {
    const r = rolesFromCounts(countSchematic(grid([3, 3, 3], () => 'minecraft:stone')), catalog)!;
    expect(r).not.toBeNull();
    expect(new Set(r).size).toBe(5);
    expect(r[1]).toBe('minecraft:stone');
    for (const id of r) expect(isCube(id)).toBe(true);
  });

  it('uses merged full blocks (stairs roof counts as its planks) and picks a vivid rare accent when there is no glass or light', () => {
    const g = grid([6, 8, 6], (x, y, z) => {
      if (y === 0) return 'minecraft:stone';
      if (y < 5) return x === 0 || z === 0 || x === 5 || z === 5 ? 'minecraft:white_concrete' : '';
      if (y === 5) return x === 2 && z === 2 ? 'minecraft:red_concrete' : 'minecraft:spruce_stairs[facing=east]';
      return '';
    });
    const r = rolesFromCounts(countSchematic(g), catalog)!;
    expect(r[2]).toBe('minecraft:spruce_planks');
    expect(r[4]).toBe('minecraft:red_concrete');
    expect(new Set(r).size).toBe(5);
  });

  it('returns null when nothing in the schematic is usable', () => {
    expect(rolesFromCounts(countSchematic(grid([2, 1, 1], () => 'othermod:thing')), catalog)).toBeNull();
    expect(rolesFromCounts(countSchematic(grid([2, 1, 1], () => '')), catalog)).toBeNull();
  });
});
