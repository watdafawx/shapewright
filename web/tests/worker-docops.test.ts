import { readFileSync } from 'node:fs';
import { beforeAll, describe, expect, it } from 'vitest';
import type { BlockGrid } from '../src/gen/types.js';
import { exportStructureNbt } from '../src/io/index.js';
import { setBlocks, type BlockInfo } from '../src/palette/index.js';
import type { DocOp } from '../src/worker/docProtocol.js';
import { autoCellPx, runJob, runOp, setAtlas, viewOf } from '../src/worker/docops.js';
import { at, makeGrid } from './tools-util.js';

beforeAll(() => {
  setBlocks(JSON.parse(readFileSync(new URL('../public/blocks/blocks.json', import.meta.url), 'utf8')) as BlockInfo[]);
  setAtlas(null);
});

const house = (): BlockGrid => makeGrid([5, 4, 3], (x, y, z) => (y === 0 ? 'minecraft:stone' : x === 0 || x === 4 || z === 0 || z === 2 ? 'minecraft:oak_planks' : null));
const solid = (g: BlockGrid): number => g.voxels.reduce((n, v) => n + (g.palette[v] === 'minecraft:air' ? 0 : 1), 0);

describe('runOp', () => {
  it('rotate swaps the footprint and reports it', () => {
    const r = runOp({ k: 'rotate', axis: 'y', turns: 1 }, house());
    expect(r.grid.size).toEqual([3, 4, 5]);
    expect(r.count).toBe(solid(house()));
    expect(r.message).toMatch(/rotated 90° around Y/);
  });

  it('flip keeps the block count', () => {
    const r = runOp({ k: 'flip', axis: 'x' }, house());
    expect(r.count).toBe(solid(house()));
    expect(r.message).toMatch(/flipped along X/);
  });

  it('replace swaps a block and says how many', () => {
    const r = runOp({ k: 'replace', from: 'minecraft:stone', to: 'minecraft:gold_block', matchProperties: false }, house());
    expect(at(r.grid, 2, 0, 1)).toBe('minecraft:gold_block');
    expect(r.message).toMatch(/15 blocks replaced/);
  });

  it('remove makes air', () => {
    const r = runOp({ k: 'remove', block: 'minecraft:oak_planks', matchProperties: false }, house());
    expect(solid(r.grid)).toBe(15);
    expect(r.message).toMatch(/36 blocks removed/);
  });

  it('hollow removes the inside of a solid cube', () => {
    const cube = makeGrid([7, 7, 7], () => 'minecraft:stone');
    const r = runOp({ k: 'hollow', thickness: 1, connectivity: 6, exteriorOnly: false }, cube);
    expect(solid(r.grid)).toBe(7 ** 3 - 5 ** 3);
    expect(at(r.grid, 3, 3, 3)).toBe('minecraft:air');
  });

  it('merge overlays a second schematic at an offset', () => {
    const a = makeGrid([2, 1, 1], () => 'minecraft:stone');
    const b = makeGrid([1, 1, 1], () => 'minecraft:gold_block');
    const r = runOp({ k: 'merge', other: b, mode: 'overlay', offset: [1, 0, 0], keep: 'a' }, a);
    expect(at(r.grid, 0, 0, 0)).toBe('minecraft:stone');
    expect(at(r.grid, 1, 0, 0)).toBe('minecraft:gold_block');
  });

  it('array repeats the schematic', () => {
    const a = makeGrid([2, 1, 1], () => 'minecraft:stone');
    const r = runOp({ k: 'array', nx: 3, ny: 1, nz: 2, gapX: 1, gapY: 0, gapZ: 0 }, a);
    expect(r.count).toBe(12);
    expect(r.grid.size[0]).toBe(8);
  });

  it('compact drops unused palette entries', () => {
    const g = { ...house(), palette: [...house().palette, 'minecraft:dirt', 'minecraft:sand'] };
    const r = runOp({ k: 'compact' }, g);
    expect(r.grid.palette.length).toBeLessThan(g.palette.length);
    expect(r.count).toBe(solid(house()));
  });

  it('needs a document for editing ops, but not for converters', () => {
    expect(() => runOp({ k: 'rotate', axis: 'y', turns: 1 }, null)).toThrow(/Load a schematic/);
    const rgba = new Uint8ClampedArray(4 * 4 * 4).fill(255);
    const r = runOp({ k: 'pixelArt', rgba, w: 4, h: 4, width: 4, dither: 'none', plane: 'xy' }, null);
    expect(r.count).toBe(16);
    expect(r.grid.size[0]).toBe(4);
  });

  it('terrain makes columns as high as the heightmap says', () => {
    const rgba = new Uint8ClampedArray(2 * 2 * 4);
    for (let i = 0; i < 4; i++) { const v = i === 0 ? 255 : 0; rgba.set([v, v, v, 255], i * 4); }
    const op: DocOp = { k: 'terrain', rgba, w: 2, h: 2, width: 2, maxHeight: 10, minHeight: 1, invert: false, fractionOf: 'column' };
    const r = runOp(op, null);
    expect(r.grid.size[1]).toBe(10);
    expect(r.count).toBeGreaterThanOrEqual(10 + 3);
  });

  it('obj voxelizes a triangle soup and rejects an empty file', () => {
    const obj = 'v 0 0 0\nv 4 0 0\nv 0 4 0\nv 4 4 0\nf 1 2 3\nf 2 4 3\n';
    const r = runOp({ k: 'obj', text: obj, resolution: 8, hollow: false, block: 'minecraft:stone', zUp: false }, null);
    expect(r.count).toBeGreaterThan(0);
    expect(() => runOp({ k: 'obj', text: '# nothing', resolution: 8, hollow: false, block: 'minecraft:stone', zUp: false }, null)).toThrow();
  });
});

describe('runJob', () => {
  it('view meshes a grid and an empty one', () => {
    const v = runJob({ k: 'view', grid: house() }).value as { view: ReturnType<typeof viewOf> };
    expect(v.view.stats.cells).toBe(solid(house()));
    expect(v.view.mesh.quadCount).toBeGreaterThan(0);
    const empty = viewOf({ origin: [0, 0, 0], size: [0, 0, 0], palette: ['minecraft:air'], voxels: new Uint16Array(0) });
    expect(empty.stats.cells).toBe(0);
    expect(empty.mesh.quadCount).toBe(0);
  });

  it('op with view returns the mesh of the result', () => {
    const { value, transfer } = runJob({ k: 'op', op: { k: 'flip', axis: 'z' }, grid: house(), view: true });
    expect((value as { view?: unknown }).view).toBeTruthy();
    expect(transfer.length).toBeGreaterThan(0);
  });

  it('export then import round trips the blocks', () => {
    const g = house();
    for (const format of ['nbt', 'litematic'] as const) {
      const out = runJob({ k: 'export', format, name: 'test', grid: g }).value as { bytes: Uint8Array; blocks: number };
      expect(out.blocks).toBe(solid(g));
      const back = runJob({ k: 'import', bytes: out.bytes, fileName: `test.${format}`, view: false }).value as { grid: BlockGrid; count: number };
      expect(back.count).toBe(solid(g));
      expect(back.grid.size).toEqual(g.size);
    }
  });

  it('import rejects garbage', () => {
    expect(() => runJob({ k: 'import', bytes: new Uint8Array([1, 2, 3, 4]), fileName: 'x.nbt', view: false })).toThrow();
    void exportStructureNbt;
  });

  it('materials counts blocks and items', () => {
    const r = runJob({ k: 'materials', grid: house(), byState: false }).value as { entries: { id: string; count: number }[]; blocks: number };
    expect(r.blocks).toBe(solid(house()));
    expect(r.entries.find((e) => e.id === 'minecraft:stone')!.count).toBe(15);
  });

  it('sheet draws one tile per layer and carries pixel data', () => {
    const r = runJob({ k: 'sheet', grid: house(), args: { axis: 'y', cellPx: 4, gridEvery: 5, ghost: true } }).value as { width: number; height: number; data: Uint8ClampedArray; layers: number; tiles: unknown[] };
    expect(r.layers).toBe(4);
    expect(r.tiles).toHaveLength(4);
    expect(r.data.length).toBe(r.width * r.height * 4);
  });

  it('sheet with cell size 0 picks one automatically', () => {
    const r = runJob({ k: 'sheet', grid: house(), args: { axis: 'y', cellPx: 0, gridEvery: 0, ghost: false } }).value as { cellPx: number; width: number };
    expect(r.cellPx).toBe(autoCellPx([5, 4, 3], 'y'));
    expect(r.width).toBeGreaterThan(5 * 4);
  });

  it('layer materials list every layer', () => {
    const r = runJob({ k: 'layerMaterials', grid: house(), axis: 'y' }).value as { layers: { total: number }[] };
    expect(r.layers).toHaveLength(4);
    expect(r.layers[0].total).toBe(15);
  });

  it('analyze gives stats, symmetry and an optional diff', () => {
    const a = runJob({ k: 'analyze', grid: house(), other: null }).value as { stats: { blockCount: number; symmetry: { x: { symmetric: boolean } } }; diff: unknown };
    expect(a.stats.blockCount).toBe(solid(house()));
    expect(a.stats.symmetry.x.symmetric).toBe(true);
    expect(a.diff).toBeNull();
    const flipped = runOp({ k: 'remove', block: 'minecraft:stone', matchProperties: false }, house()).grid;
    const d = runJob({ k: 'analyze', grid: house(), other: flipped }).value as { diff: { removed: number } };
    expect(d.diff.removed).toBe(15);
  });
});

describe('autoCellPx', () => {
  it('uses big cells for small builds and shrinks for huge ones', () => {
    expect(autoCellPx([10, 10, 10], 'y')).toBe(16);
    expect(autoCellPx([256, 256, 256], 'y')).toBeLessThan(16);
    expect(autoCellPx([2000, 2000, 2000], 'y')).toBeGreaterThanOrEqual(1);
  });
});
