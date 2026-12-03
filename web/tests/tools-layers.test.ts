import { describe, expect, it } from 'vitest';
import { countBlocks, diff, layerMaterialList, layoutSheet, renderLayer, renderLayers, stats, translate, rotateY, flip } from '../src/tools/index.js';
import { makeGrid, randomGrid, POOL } from './tools-util.js';

const RED = 0xff0000, BLUE = 0x0000ff;
const colorFor = (s: string): number => (s.includes('red') ? RED : BLUE);
const px = (img: { data: Uint8ClampedArray; width: number }, x: number, y: number): number[] => {
  const o = (y * img.width + x) * 4;
  return [img.data[o], img.data[o + 1], img.data[o + 2], img.data[o + 3]];
};

describe('renderLayer', () => {
  // 2 wide (x), 2 layers (y), 2 deep (z); red at (0,0,0); blue at (1,0,1); red at (1,1,0)
  const g = makeGrid([2, 2, 2], (x, y, z) =>
    x === 0 && y === 0 && z === 0 ? 'minecraft:red_wool' : x === 1 && y === 0 && z === 1 ? 'minecraft:blue_wool' : x === 1 && y === 1 && z === 0 ? 'minecraft:red_wool' : null);

  it('plan view: columns = x, rows = z, layer 0 = bottom', () => {
    const img = renderLayer(g, 0, { cellPx: 2, colorFor });
    expect([img.width, img.height, img.cols, img.rows, img.count]).toEqual([4, 4, 2, 2, 2]);
    expect(px(img, 0, 0)).toEqual([255, 0, 0, 255]); // (x0,z0) red
    expect(px(img, 1, 1)).toEqual([255, 0, 0, 255]);
    expect(px(img, 3, 3)).toEqual([0, 0, 255, 255]); // (x1,z1) blue
    expect(px(img, 3, 0)).toEqual([255, 255, 255, 255]); // air = white background
    expect(img.data).toBeInstanceOf(Uint8ClampedArray);
    expect(img.data.length).toBe(4 * 4 * 4);
  });
  it('transparent background and a custom one', () => {
    expect(px(renderLayer(g, 0, { cellPx: 1, colorFor, background: null }), 1, 0)).toEqual([0, 0, 0, 0]);
    expect(px(renderLayer(g, 0, { cellPx: 1, colorFor, background: 0x102030 }), 1, 0)).toEqual([16, 32, 48, 255]);
  });
  it('side views: top of the image is the top of the model', () => {
    // axis z, layer 0 (north-most): red at (x0,y0), blue never (z=1), red at (x1,y1)
    const img = renderLayer(g, 0, { axis: 'z', cellPx: 1, colorFor });
    expect([img.cols, img.rows]).toEqual([2, 2]);
    expect(px(img, 0, 1)).toEqual([255, 0, 0, 255]); // x0, y0 => bottom row
    expect(px(img, 1, 0)).toEqual([255, 0, 0, 255]); // x1, y1 => top row
    expect(px(img, 0, 0)).toEqual([255, 255, 255, 255]);
    const sx = renderLayer(g, 1, { axis: 'x', cellPx: 1, colorFor }); // x = 1: cols = z, rows = y
    expect(px(sx, 1, 1)).toEqual([0, 0, 255, 255]); // z1, y0
    expect(px(sx, 0, 0)).toEqual([255, 0, 0, 255]); // z0, y1
  });
  it('grid lines darken cell borders only', () => {
    const plain = renderLayer(g, 0, { cellPx: 4, colorFor });
    const lined = renderLayer(g, 0, { cellPx: 4, colorFor, showGrid: true });
    expect(px(lined, 4, 1)).not.toEqual(px(plain, 4, 1));
    expect(px(lined, 1, 1)).toEqual(px(plain, 1, 1));
    expect(px(lined, 2, 2)).toEqual(px(plain, 2, 2));
  });
  it('ghost of the previous layer shows faintly in air cells', () => {
    const img = renderLayer(g, 1, { cellPx: 1, colorFor, ghostPrevious: true });
    const ghost = px(img, 0, 0); // layer 0 has red at (x0,z0), layer 1 is air there
    expect(ghost).not.toEqual([255, 255, 255, 255]);
    expect(ghost[0]).toBeGreaterThan(200);
    expect(ghost[1]).toBeLessThan(255);
  });
  it('renderLayers renders all layers and a chosen subset, with counts', () => {
    const all = renderLayers(g, { cellPx: 1, colorFor });
    expect(all.map((l) => l.count)).toEqual([2, 1]);
    expect(all.map((l) => l.index)).toEqual([0, 1]);
    expect(renderLayers(g, { cellPx: 1, layers: [1, 7] }).map((l) => l.index)).toEqual([1]);
    expect(renderLayers(translate(g, 0, 40, 0), { cellPx: 1 })[0].world).toBe(40);
  });
  it('default colours are stable and opaque', () => {
    const a = renderLayer(g, 0, { cellPx: 1 });
    const b = renderLayer(g, 0, { cellPx: 1 });
    expect(a.data).toEqual(b.data);
    expect(px(a, 0, 0)[3]).toBe(255);
  });
});

describe('layoutSheet', () => {
  const g = randomGrid([6, 5, 4], 3, POOL, 0.5);
  const layers = renderLayers(g, { cellPx: 3, showGrid: true });

  it('places every layer without overlap inside the sheet with labels', () => {
    const sheet = layoutSheet(layers, { columns: 3, gap: 4, margin: 6, labelHeight: 10 });
    expect(sheet.tiles).toHaveLength(5);
    for (const t of sheet.tiles) {
      expect(t.x).toBeGreaterThanOrEqual(6);
      expect(t.x + t.width).toBeLessThanOrEqual(sheet.width - 6);
      expect(t.y + t.height).toBeLessThanOrEqual(sheet.height - 6);
      expect(t.label.y + t.label.height).toBe(t.y);
    }
    for (let i = 0; i < sheet.tiles.length; i++) {
      for (let j = i + 1; j < sheet.tiles.length; j++) {
        const a = sheet.tiles[i], b = sheet.tiles[j];
        const apart = a.x + a.width <= b.x || b.x + b.width <= a.x || a.y + a.height <= b.y || b.y + b.height <= a.y;
        expect(apart).toBe(true);
      }
    }
    expect(sheet.tiles[0].label.title).toBe('Layer 1');
    expect(sheet.tiles[4].label.title).toBe('Layer 5');
    expect(sheet.tiles[2].label.subtitle).toBe(`${layers[2].count} blocks`);
    expect(sheet.tiles.slice(0, 3).every((t) => t.y === sheet.tiles[0].y)).toBe(true);
    expect(sheet.tiles[3].y).toBeGreaterThan(sheet.tiles[0].y);
  });
  it('composes pixel data: a tile pixel appears on the sheet', () => {
    const sheet = layoutSheet(layers, { columns: 2 });
    expect(sheet.data).not.toBeNull();
    expect(sheet.data!.length).toBe(sheet.width * sheet.height * 4);
    const t = sheet.tiles[3], l = layers[3];
    const sp = (x: number, y: number): number[] => Array.from(sheet.data!.subarray((y * sheet.width + x) * 4, (y * sheet.width + x) * 4 + 4));
    expect(sp(t.x + 4, t.y + 5)).toEqual(px(l, 4, 5));
    expect(sp(0, 0)).toEqual([255, 255, 255, 255]); // margin
  });
  it('compose:false skips pixels, transparent background, empty input', () => {
    expect(layoutSheet(layers, { compose: false }).data).toBeNull();
    expect(Array.from(layoutSheet(layers, { background: null }).data!.subarray(0, 4))).toEqual([0, 0, 0, 0]);
    const empty = layoutSheet([]);
    expect(empty.tiles).toEqual([]);
    expect(layoutSheet(layers, { firstNumber: 0 }).tiles[0].label.title).toBe('Layer 0');
  });
});

describe('layerMaterialList', () => {
  const g = makeGrid([2, 3, 2], (x, y, z) => (y === 1 ? null : y === 0 ? (x === z ? 'minecraft:stone' : 'minecraft:dirt') : 'minecraft:stone'), [0, 10, 0]);
  it('lists blocks per layer; totals add up to the whole', () => {
    const per = layerMaterialList(g);
    expect(per.map((l) => l.total)).toEqual([4, 0, 4]);
    expect(per.map((l) => l.world)).toEqual([10, 11, 12]);
    expect(per[0].entries.map((e) => [e.id, e.count]).sort()).toEqual([['minecraft:dirt', 2], ['minecraft:stone', 2]]);
    expect(per[1].entries).toEqual([]);
    const whole = countBlocks(g);
    for (const e of whole) expect(per.reduce((n, l) => n + (l.entries.find((x) => x.id === e.id)?.count ?? 0), 0)).toBe(e.count);
  });
  it('other axes', () => {
    const per = layerMaterialList(g, { axis: 'x' });
    expect(per).toHaveLength(2);
    expect(per[0].total + per[1].total).toBe(8);
  });
});

describe('stats / diff', () => {
  it('stats of a symmetric shape', () => {
    const g = makeGrid([5, 3, 5], (x, y, z) => (y === 0 && Math.abs(x - 2) + Math.abs(z - 2) <= 2 ? 'minecraft:stone' : null), [10, 0, 20]);
    const s = stats(g);
    expect(s.dims).toEqual([5, 3, 5]);
    expect(s.volume).toBe(75);
    expect(s.blockCount).toBe(13);
    expect(s.bbox).toEqual({ min: [10, 0, 20], max: [14, 0, 24], size: [5, 1, 5] });
    expect(s.centerOfMass).toEqual([12, 0, 22]);
    expect(s.symmetry!.x.symmetric).toBe(true);
    expect(s.symmetry!.z.symmetric).toBe(true);
    expect(s.symmetry!.y.symmetric).toBe(true); // one layer
    expect(s.distinctBlocks).toBe(1);
    expect(s.paletteHasWaste).toBe(false);
  });
  it('detects asymmetry, ratios and mirrored-state asymmetry', () => {
    const l = makeGrid([4, 1, 1], (x) => (x < 3 ? 'minecraft:stone' : null)); // x: 0 1 2 .  content 0..2 -> symmetric
    expect(stats(l).symmetry!.x.symmetric).toBe(true);
    const asym = makeGrid([4, 1, 1], (x) => (x === 0 || x === 1 || x === 3 ? 'minecraft:stone' : null)); // 1 1 . 1
    const sym = stats(asym).symmetry!.x;
    expect(sym.shapeSymmetric).toBe(false);
    expect(sym.shape).toBeCloseTo(2 / 3);
    // same silhouette but stairs facing the same way on both ends => shape symmetric, blocks not
    const st = makeGrid([3, 1, 1], (x) => (x === 1 ? null : 'minecraft:oak_stairs[facing=east,half=bottom]'));
    const r = stats(st).symmetry!.x;
    expect(r.shapeSymmetric).toBe(true);
    expect(r.symmetric).toBe(false);
    const mirrored = makeGrid([3, 1, 1], (x) => (x === 0 ? 'minecraft:oak_stairs[facing=east,half=bottom]' : x === 2 ? 'minecraft:oak_stairs[facing=west,half=bottom]' : null));
    expect(stats(mirrored).symmetry!.x.symmetric).toBe(true);
  });
  it('empty grid and palette waste', () => {
    const e = stats(makeGrid([2, 2, 2], () => null));
    expect(e.blockCount).toBe(0);
    expect(e.bbox).toBeNull();
    expect(e.centerOfMass).toBeNull();
    expect(e.symmetry).toBeNull();
    const w = { origin: [0, 0, 0] as [number, number, number], size: [1, 1, 1] as [number, number, number], palette: ['minecraft:air', 'minecraft:a', 'minecraft:b'], voxels: Uint16Array.from([2]) };
    expect(stats(w).paletteHasWaste).toBe(true);
  });
  it('diff counts changed voxels by world position', () => {
    const a = makeGrid([3, 1, 1], (x) => ['minecraft:stone', 'minecraft:stone', null][x]);
    const b = makeGrid([3, 1, 1], (x) => ['minecraft:stone', 'minecraft:dirt', 'minecraft:stone'][x]);
    expect(diff(a, b)).toEqual({ changed: 2, added: 1, removed: 0, replaced: 1, same: 1, compared: 3 });
    expect(diff(a, a).changed).toBe(0);
    const shifted = translate(a, 1, 0, 0);
    const d = diff(a, shifted);
    expect(d.compared).toBe(4);
    expect(d.added).toBe(1);
    expect(d.removed).toBe(1);
    expect(d.same).toBe(1);
    expect(diff(a, makeGrid([0, 0, 0], () => null)).removed).toBe(2);
  });
  it('rotating then back leaves a zero diff', () => {
    const g = randomGrid([5, 4, 3], 21, POOL, 0.5, [3, 3, 3]);
    const back = rotateY(rotateY(rotateY(rotateY(g, 1), 1), 1), 1);
    expect(diff(g, back).changed).toBe(0);
    expect(diff(g, flip(g, 'x')).changed).toBeGreaterThan(0);
  });
});
