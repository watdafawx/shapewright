import { describe, expect, it } from 'vitest';
import type { MaterialEntry, SheetTile } from '../src/tools/index.js';
import { fileKind, filterEntries, materialsCsv, materialsText, percent, sheetTextOps, stackLabel, subsetFor, usedBlocks } from '../src/ui/toolsFormat.js';
import { makeGrid } from './tools-util.js';

const entry = (block: string, count: number, items = count, stackSize = 64): MaterialEntry => {
  const id = block.includes('[') ? block.slice(0, block.indexOf('[')) : block;
  return { block, id, count, items, stackSize, stacks: Math.floor(items / stackSize), remainder: items % stackSize };
};
const nameOf = (id: string): string => id.replace('minecraft:', '').replace(/_/g, ' ');

describe('stackLabel', () => {
  it('shows stacks plus remainder, or just the remainder', () => {
    expect(stackLabel(130, 64)).toBe('2 × 64 + 2');
    expect(stackLabel(128, 64)).toBe('2 × 64');
    expect(stackLabel(10, 64)).toBe('10');
    expect(stackLabel(33, 16)).toBe('2 × 16 + 1');
  });
});

describe('materials text and CSV', () => {
  const rows = [entry('minecraft:stone', 200), entry('minecraft:oak_stairs[facing=north]', 5), entry('minecraft:note,block', 1)];

  it('text lists counts, names, stacks and a total', () => {
    const t = materialsText(rows, nameOf);
    expect(t).toContain('200 × stone (3 × 64 + 8)');
    expect(t).toContain('5 × oak stairs');
    expect(t).toMatch(/Total: 206 blocks, 3 types/);
  });

  it('CSV has a header, one line per entry and quotes cells with commas', () => {
    const lines = materialsCsv(rows, nameOf).trim().split('\n');
    expect(lines[0]).toBe('block,name,count,items,stack_size,stacks,remainder');
    expect(lines).toHaveLength(4);
    expect(lines[1]).toBe('minecraft:stone,stone,200,200,64,3,8');
    expect(lines[3].startsWith('"minecraft:note,block"')).toBe(true);
  });
});

describe('filterEntries', () => {
  const rows = [entry('minecraft:stone_bricks', 3), entry('minecraft:oak_planks', 3), entry('minecraft:stone', 3)];
  it('matches every word in the name or id', () => {
    expect(filterEntries(rows, 'stone', nameOf).map((e) => e.block)).toEqual(['minecraft:stone_bricks', 'minecraft:stone']);
    expect(filterEntries(rows, 'stone brick', nameOf)).toHaveLength(1);
    expect(filterEntries(rows, 'MINECRAFT:OAK', nameOf)).toHaveLength(1);
  });
  it('an empty query returns everything', () => {
    expect(filterEntries(rows, '  ', nameOf)).toHaveLength(3);
    expect(filterEntries(rows, 'zzz', nameOf)).toHaveLength(0);
  });
});

describe('sheetTextOps', () => {
  it('puts the title left and the count right on the label of each tile', () => {
    const tile: SheetTile = { layer: 0, x: 12, y: 46, width: 100, height: 80, label: { x: 12, y: 12, width: 100, height: 22, title: 'Layer 1', subtitle: '40 blocks' }, count: 40 };
    const ops = sheetTextOps([tile, { ...tile, layer: 1, label: { ...tile.label, x: 130, title: 'Layer 2' } }]);
    expect(ops).toHaveLength(4);
    expect(ops[0]).toMatchObject({ text: 'Layer 1', align: 'left', bold: true, x: 14 });
    expect(ops[1]).toMatchObject({ text: '40 blocks', align: 'right', bold: false, x: 12 + 100 - 2 });
    expect(ops[2].x).toBe(132);
    expect(ops[0].y).toBeGreaterThan(12);
    expect(ops[0].y).toBeLessThan(12 + 22);
  });
});

describe('subsetFor', () => {
  const catalog = [
    { id: 'minecraft:white_concrete', shape: 'cube' }, { id: 'minecraft:red_wool', shape: 'cube' }, { id: 'minecraft:stone', shape: 'cube' },
    { id: 'minecraft:white_concrete_powder', shape: 'cube' }, { id: 'minecraft:oak_stairs', shape: 'stairs' },
  ];
  it('returns undefined for "all" and unknown names', () => {
    expect(subsetFor('all', catalog)).toBeUndefined();
    expect(subsetFor('nope', catalog)).toBeUndefined();
  });
  it('filters by pattern and keeps only full cubes', () => {
    expect(subsetFor('concrete', catalog)).toEqual(['minecraft:white_concrete']);
    expect(subsetFor('colourful', catalog)).toEqual(['minecraft:white_concrete', 'minecraft:red_wool']);
    expect(subsetFor('natural', catalog)).toEqual(['minecraft:stone']);
  });
});

describe('usedBlocks', () => {
  const g = makeGrid([4, 1, 1], (x) => (x === 0 ? 'minecraft:stone' : x === 1 ? 'minecraft:oak_stairs[facing=north]' : x === 2 ? 'minecraft:oak_stairs[facing=south]' : null));
  it('counts block ids, most used first, without air', () => {
    expect(usedBlocks(g, false)).toEqual([{ id: 'minecraft:oak_stairs', count: 2 }, { id: 'minecraft:stone', count: 1 }]);
  });
  it('can keep block states apart', () => {
    const u = usedBlocks(g, true);
    expect(u).toHaveLength(3);
    expect(u.map((x) => x.id)).toContain('minecraft:oak_stairs[facing=south]');
  });
  it('skips palette entries nothing uses', () => {
    const h = { ...g, palette: [...g.palette, 'minecraft:dirt'] };
    expect(usedBlocks(h, false).some((x) => x.id === 'minecraft:dirt')).toBe(false);
  });
});

describe('fileKind and percent', () => {
  it('sorts files by extension', () => {
    expect(fileKind('House.NBT')).toBe('schematic');
    expect(fileKind('a.litematic')).toBe('schematic');
    expect(fileKind('a.schem')).toBe('schematic');
    expect(fileKind('photo.JPG')).toBe('image');
    expect(fileKind('map.png')).toBe('image');
    expect(fileKind('model.obj')).toBe('obj');
    expect(fileKind('model.mtl')).toBe('mtl');
    expect(fileKind('preset.json')).toBe('text');
    expect(fileKind('archive.zip')).toBe('unknown');
  });
  it('formats fractions', () => {
    expect(percent(1)).toBe('100%');
    expect(percent(0)).toBe('0%');
    expect(percent(0.5)).toBe('50.0%');
    expect(percent(0.99996)).toBe('99.9%');
  });
});
