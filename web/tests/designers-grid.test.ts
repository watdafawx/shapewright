import { describe, expect, it } from 'vitest';
import { designedToGrid, generateFloor, generateWall, generateCeiling, paint, reliefFor, themes, baseThemes } from '../src/designers';
import type { Designed } from '../src/designers';
import { exportStructureNbt, importAny } from '../src/io';
import type { BlockGrid } from '../src/gen/types';

const blocks = ['minecraft:stone', 'minecraft:quartz_block', 'minecraft:bricks', 'minecraft:oak_planks', 'minecraft:sea_lantern'];
function sample(kind: Designed['kind']): Designed {
  return { kind, width: 3, height: 2, depthLayers: 3, slots: Int8Array.of(1, 0, -1, 4, 3, 2), relief: Uint8Array.of(1, 0, 0, -1, 1, 0) };
}
function state(grid: BlockGrid, x: number, y: number, z: number): string {
  x -= grid.origin[0]; y -= grid.origin[1]; z -= grid.origin[2];
  if (x < 0 || y < 0 || z < 0 || x >= grid.size[0] || y >= grid.size[1] || z >= grid.size[2]) return 'minecraft:air';
  return grid.palette[grid.voxels[x + grid.size[0] * (z + grid.size[2] * y)]];
}

describe('designer 3D placement matches Java screen', () => {
  it('floors keep base and duplicate raised trim/primary upward', () => {
    const grid = designedToGrid(sample('floor'), blocks);
    expect(grid.size).toEqual([3, 2, 2]); expect(grid.origin).toEqual([-1, 0, -1]);
    expect(state(grid, -1, 0, -1)).toBe(blocks[1]); expect(state(grid, -1, 1, -1)).toBe(blocks[1]);
    expect(state(grid, 0, 1, -1)).toBe('minecraft:air'); expect(state(grid, 1, 0, -1)).toBe('minecraft:air');
    expect(designedToGrid(sample('floor'), blocks, { floorRelief: false }).size).toEqual([3, 1, 2]);
  });
  it('walls flip row order and back protrusions with BASE', () => {
    const grid = designedToGrid(sample('wall'), blocks);
    expect(grid.size).toEqual([3, 2, 3]); expect(grid.origin).toEqual([-1, 0, -1]);
    expect(state(grid, -1, 1, 1)).toBe(blocks[1]); expect(state(grid, -1, 1, 0)).toBe(blocks[0]);
    expect(state(grid, -1, 0, -1)).toBe(blocks[4]); expect(state(grid, -1, 0, 0)).toBe('minecraft:air');
  });
  it('ceilings hang down, fill stems, and recess upward', () => {
    const design = sample('ceiling'); design.relief![0] = 3;
    const grid = designedToGrid(design, blocks);
    expect(grid.size).toEqual([3, 5, 2]); expect(grid.origin).toEqual([-1, -3, -1]);
    for (let y = -3; y < 0; y++) expect(state(grid, -1, y, -1)).toBe(blocks[1]);
    expect(state(grid, -1, 0, -1)).toBe(blocks[0]); expect(state(grid, -1, 1, 0)).toBe(blocks[4]);
  });
  for (const kind of ['floor', 'wall', 'ceiling'] as const) it(`${kind} NBT round trip preserves volume and origin`, () => {
    const before = designedToGrid(sample(kind), blocks), after = importAny(exportStructureNbt(before), 'designer.nbt');
    expect(after).toEqual(before);
  });
  it('supports generated designer sizes and themes', () => {
    const floor = generateFloor({ style: 'MANDALA', outline: 'SQUARE', width: 16, depth: 12, symmetry: 8, complexity: 3, seed: 1, border: true });
    // Java keeps even sizes (the center is then between two blocks)
    expect(designedToGrid(floor, themes[0].blocks).size).toEqual([16, 1, 12]);
    const wall = generateWall({ style: 'CLASSICAL', width: 12, height: 16, openWindow: false, battlements: false, seed: 1, bays: 2, doorway: false, depthLayers: 3 });
    expect(designedToGrid(wall, blocks).size).toEqual([23, 16, 3]);
    const ceiling = generateCeiling({ style: 'CHANDELIER', width: 16, depth: 12, complexity: 3, depthLayers: 3, seed: 1, border: true });
    expect(designedToGrid(ceiling, blocks).size).toEqual([16, 4, 12]);
    expect(baseThemes).toHaveLength(10);
    expect(themes.slice(0, 10)).toEqual(baseThemes);
  });
  it('implements all wall relief slots', () => {
    expect([-1, 0, 1, 2, 3, 4].map(v => reliefFor(v, 1))).toEqual([0, 0, 0, 0, 0, 0]);
    expect([-1, 0, 1, 2, 3, 4].map(v => reliefFor(v, 2))).toEqual([0, 0, 1, 0, 0, -1]);
    expect([-1, 0, 1, 2, 3, 4].map(v => reliefFor(v, 3))).toEqual([0, 0, 1, 0, 1, -1]);
  });
  it('rejects invalid dimensions, slots, palette and numeric inputs', () => {
    expect(() => designedToGrid({ ...sample('wall'), width: -3 }, blocks)).toThrow();
    expect(() => designedToGrid(sample('wall'), blocks.slice(1))).toThrow();
    const d = sample('wall'); d.slots[0] = 6;
    expect(() => designedToGrid(d, blocks)).toThrow();
    expect(() => generateCeiling({ style: 'DOME', width: NaN, depth: 12, complexity: 3, depthLayers: 3, seed: 1, border: true })).toThrow();
  });
});

describe('painting mirrors like Java screen', () => {
  function canvas(kind: Designed['kind'], width: number, height = width): Designed {
    return { kind, width, height, slots: new Int8Array(width * height), relief: null, depthLayers: 1 };
  }
  it('mirrors walls horizontally only', () => {
    const d = canvas('wall', 7); paint(d, 1, 2, 4, 1, true);
    expect(Array.from(d.slots.entries()).filter(([, v]) => v === 4).map(([i]) => i)).toEqual([15, 19]);
  });
  it('mirrors rectangular surfaces four ways and square surfaces eight ways', () => {
    for (const kind of ['floor', 'ceiling'] as const) {
      const rectangle = canvas(kind, 7, 9); paint(rectangle, 1, 2, 4);
      expect(rectangle.slots.filter(v => v === 4)).toHaveLength(4);
      const square = canvas(kind, 9); paint(square, 1, 2, 4);
      expect(square.slots.filter(v => v === 4)).toHaveLength(8);
    }
  });
  it('keeps original floor outline, even after erasing and repainting', () => {
    const d = canvas('floor', 7); d.slots[0] = -1;
    paint(d, 0, 0, 4, 1, false); expect(d.slots[0]).toBe(-1);
    paint(d, 1, 1, -1, 1, false); paint(d, 1, 1, 4, 1, false); expect(d.slots[8]).toBe(4);
    paint(d, 6, 0, 3, 1, true); expect(d.slots[0]).toBe(-1);
  });
  it('clips square brush to boundaries and supports disabling symmetry', () => {
    const d = canvas('ceiling', 7); paint(d, 0, 0, 2, 3, false);
    expect(d.slots.filter(v => v === 2)).toHaveLength(4);
    expect(() => paint(d, 1, 1, 8)).toThrow(); expect(() => paint(d, 1, 1, 1, 0)).toThrow();
  });
});
