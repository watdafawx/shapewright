import { describe, expect, it } from 'vitest';
import { heightmapToTerrain, imageToPixelArt, objToVoxels, countBlocks, ColorMatcher } from '../src/tools/index.js';
import type { BlockInfo } from '../src/palette/index.js';
import { at } from './tools-util.js';

const info = (id: string, color: [number, number, number], extra: Partial<BlockInfo> = {}): BlockInfo => ({
  id, name: id, shape: 'cube', color, tex: { top: 0, side: 0, bottom: 0 }, solid: true, transparent: false, category: 'test', tags: [], ...extra,
});
const CATALOG: BlockInfo[] = [
  info('minecraft:red_wool', [200, 30, 30]),
  info('minecraft:blue_wool', [30, 30, 200]),
  info('minecraft:white_wool', [235, 235, 235]),
  info('minecraft:black_wool', [20, 20, 20]),
  info('minecraft:red_stairs', [255, 0, 0], { shape: 'stairs' }),
  info('minecraft:red_glass', [255, 0, 0], { transparent: true }),
];
const rgba = (...px: Array<[number, number, number, number?]>): Uint8ClampedArray => Uint8ClampedArray.from(px.flatMap((p) => [p[0], p[1], p[2], p[3] ?? 255]));

describe('imageToPixelArt', () => {
  it('maps each pixel to the nearest cube colour; wall orientation puts the image top on top', () => {
    // 2x2: top-left reddish, top-right bluish, bottom-left near white, bottom-right near black
    const img = rgba([220, 40, 40], [20, 40, 220], [250, 250, 250], [5, 5, 5]);
    const g = imageToPixelArt(img, 2, 2, CATALOG);
    expect(g.size).toEqual([2, 2, 1]);
    expect(at(g, 0, 1, 0)).toBe('minecraft:red_wool');
    expect(at(g, 1, 1, 0)).toBe('minecraft:blue_wool');
    expect(at(g, 0, 0, 0)).toBe('minecraft:white_wool');
    expect(at(g, 1, 0, 0)).toBe('minecraft:black_wool');
  });
  it('ignores non-cube and transparent blocks (pure red picks red_wool, not red_stairs)', () => {
    const g = imageToPixelArt(rgba([255, 0, 0]), 1, 1, CATALOG);
    expect(at(g, 0, 0, 0)).toBe('minecraft:red_wool');
    const g2 = imageToPixelArt(rgba([255, 0, 0]), 1, 1, CATALOG, { allowTransparent: true });
    expect(at(g2, 0, 0, 0)).toBe('minecraft:red_glass'); // now the exact colour match wins
  });
  it('floor plane, subset, alpha and resizing', () => {
    const img = rgba([220, 40, 40], [20, 40, 220], [250, 250, 250], [5, 5, 5, 0]);
    const f = imageToPixelArt(img, 2, 2, CATALOG, { plane: 'xz' });
    expect(f.size).toEqual([2, 1, 2]);
    expect(at(f, 0, 0, 0)).toBe('minecraft:red_wool');
    expect(at(f, 0, 0, 1)).toBe('minecraft:white_wool');
    expect(at(f, 1, 0, 1)).toBe('minecraft:air'); // alpha 0
    const sub = imageToPixelArt(img, 2, 2, CATALOG, { subset: ['minecraft:white_wool', 'black_wool'] });
    expect(new Set(sub.palette)).toEqual(new Set(['minecraft:air', 'minecraft:white_wool', 'minecraft:black_wool']));
    const small = imageToPixelArt(rgba(...Array.from({ length: 16 }, () => [200, 30, 30] as [number, number, number])), 4, 4, CATALOG, { width: 2 });
    expect(small.size).toEqual([2, 2, 1]);
    expect(countBlocks(small)[0]).toMatchObject({ id: 'minecraft:red_wool', count: 4 });
  });
  it('floyd dithering mixes black and white for mid grey, plain does not', () => {
    const n = 16;
    const grey = rgba(...Array.from({ length: n * n }, () => [118, 118, 118] as [number, number, number]));
    const plain = imageToPixelArt(grey, n, n, CATALOG.slice(2, 4));
    expect(plain.palette).toHaveLength(2);
    const dith = imageToPixelArt(grey, n, n, CATALOG.slice(2, 4), { dither: 'floyd' });
    expect(dith.palette).toHaveLength(3);
    const white = dith.voxels.filter((v) => dith.palette[v] === 'minecraft:white_wool').length;
    expect(white / (n * n)).toBeGreaterThan(0.3);
    expect(white / (n * n)).toBeLessThan(0.7);
  });
  it('throws without candidates; ColorMatcher exposes distances in CIELAB', () => {
    expect(() => imageToPixelArt(rgba([1, 2, 3]), 1, 1, [info('minecraft:x', [1, 2, 3], { shape: 'stairs' })])).toThrow();
    const m = new ColorMatcher(CATALOG);
    expect(m.ids[m.nearest(10, 10, 10)]).toBe('minecraft:black_wool');
    expect(m.ids[m.nearest(255, 255, 255)]).toBe('minecraft:white_wool');
  });
});

describe('heightmapToTerrain', () => {
  const layers = [{ block: 'minecraft:stone', maxFraction: 0.6 }, { block: 'minecraft:grass_block', maxFraction: 1 }];
  it('column heights follow brightness; bands by altitude', () => {
    const g = heightmapToTerrain(Uint8Array.from([0, 128, 255]), 3, 1, { maxHeight: 10, layers, minHeight: 0 });
    expect(g.size).toEqual([3, 10, 1]);
    const colHeight = (x: number): number => { let h = 0; for (let y = 0; y < 10; y++) if (at(g, x, y, 0) !== 'minecraft:air') h = y + 1; return h; };
    expect([colHeight(0), colHeight(1), colHeight(2)]).toEqual([0, 5, 10]);
    for (let y = 0; y < 6; y++) expect(at(g, 2, y, 0)).toBe('minecraft:stone'); // (y+1)/10 <= 0.6
    for (let y = 6; y < 10; y++) expect(at(g, 2, y, 0)).toBe('minecraft:grass_block');
    expect(at(g, 1, 4, 0)).toBe('minecraft:stone');
  });
  it('RGBA input, minimum height, column fractions, invert, resize', () => {
    const data = Uint8ClampedArray.from([0, 0, 0, 255, 255, 255, 255, 255]);
    const g = heightmapToTerrain(data, 2, 1, { maxHeight: 4, layers: [{ block: 'minecraft:dirt', maxFraction: 0.5 }, { block: 'minecraft:grass_block', maxFraction: 1 }], fractionOf: 'column' });
    expect(g.size).toEqual([2, 4, 1]);
    expect(at(g, 0, 0, 0)).toBe('minecraft:grass_block'); // black pixel is 1 high (minHeight 1): fraction 1 => last layer
    expect(at(g, 1, 0, 0)).toBe('minecraft:dirt'); // white column: bottom half dirt
  });
  it('column fraction layering puts the cap on top', () => {
    const g = heightmapToTerrain(Uint8Array.from([255]), 1, 1, { maxHeight: 4, layers: [{ block: 'minecraft:dirt', maxFraction: 0.5 }, { block: 'minecraft:grass_block', maxFraction: 1 }], fractionOf: 'column' });
    expect([0, 1, 2, 3].map((y) => at(g, 0, y, 0))).toEqual(['minecraft:dirt', 'minecraft:dirt', 'minecraft:grass_block', 'minecraft:grass_block']);
    const inv = heightmapToTerrain(Uint8Array.from([255, 0]), 2, 1, { maxHeight: 4, invert: true, minHeight: 0 });
    expect(inv.size).toEqual([2, 4, 1]);
    expect(at(inv, 0, 0, 0)).toBe('minecraft:air');
    expect(at(inv, 1, 3, 0)).toBe('minecraft:stone');
    const big = heightmapToTerrain(new Uint8Array(8 * 4).fill(255), 8, 4, { maxHeight: 2, width: 4 });
    expect(big.size).toEqual([4, 2, 2]);
    expect(() => heightmapToTerrain(new Uint8Array(2), 3, 3, { maxHeight: 2 })).toThrow();
  });
});

const CUBE_OBJ = `# cube
v 0 0 0
v 1 0 0
v 1 1 0
v 0 1 0
v 0 0 1
v 1 0 1
v 1 1 1
v 0 1 1
f 1 3 2
f 1 4 3
f 5 6 7
f 5 7 8
f 1 2 6
f 1 6 5
f 4 7 3
f 4 8 7
f 1 5 8
f 1 8 4
f 2 3 7
f 2 7 6
`;

describe('objToVoxels', () => {
  const full = (g: { voxels: Uint16Array }) => g.voxels.every((v) => v !== 0);
  it('a cube voxelizes to a solid cube', () => {
    for (const res of [1, 2, 8, 10]) {
      const g = objToVoxels(CUBE_OBJ, { resolution: res });
      expect(g.size).toEqual([res, res, res]);
      expect(full(g)).toBe(true);
      expect(g.palette).toEqual(['minecraft:air', 'minecraft:stone']);
    }
  });
  it('hollow keeps only the shell; quads and negative indices parse', () => {
    const g = objToVoxels(CUBE_OBJ, { resolution: 8, hollow: true, block: 'minecraft:glass' });
    expect(g.voxels.filter((v) => v).length).toBe(512 - 216);
    expect(at(g, 4, 4, 4)).toBe('minecraft:air');
    expect(at(g, 0, 4, 4)).toBe('minecraft:glass');
    const quads = `v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nv 0 0 1\nv 1 0 1\nv 1 1 1\nv 0 1 1
f 4 3 2 1\nf 5 6 7 8\nf 1 2 6 5\nf -5 -1 -2 -6\nf 1 5 8 4\nf 2 3 7 6`;
    const q = objToVoxels(quads, { resolution: 6 });
    expect(q.size).toEqual([6, 6, 6]);
    expect(full(q)).toBe(true);
  });
  it('keeps proportions: a 2:1:1 box', () => {
    const box = CUBE_OBJ.replace(/^v 1 /gm, 'v 2 '); // x of 1 -> 2
    const g = objToVoxels(box, { resolution: 8 });
    expect(g.size).toEqual([8, 4, 4]);
    expect(full(g)).toBe(true);
  });
  it('diagonal triangles and a tetrahedron fill their interior', () => {
    const tet = `v 0 0 0\nv 10 0 0\nv 0 10 0\nv 0 0 10\nf 1 3 2\nf 1 2 4\nf 1 4 3\nf 2 3 4`;
    const g = objToVoxels(tet, { resolution: 10 });
    const n = g.voxels.filter((v) => v).length;
    expect(g.size).toEqual([10, 10, 10]);
    expect(at(g, 1, 1, 1)).toBe('minecraft:stone');
    expect(at(g, 9, 9, 9)).toBe('minecraft:air');
    expect(n).toBeGreaterThan(1000 / 6);
    expect(n).toBeLessThan(1000 / 2);
    const shell = objToVoxels(tet, { resolution: 10, hollow: true }).voxels.filter((v) => v).length;
    expect(shell).toBeLessThan(n);
  });
  it('z-up meshes are turned upright', () => {
    const slab = `v 0 0 0\nv 4 0 0\nv 4 4 0\nv 0 4 0\nf 1 2 3\nf 1 3 4`; // flat in XY (z up => horizontal plate)
    const up = objToVoxels(slab, { resolution: 4, zUp: true });
    expect(up.size[1]).toBe(1);
    const flat = objToVoxels(slab, { resolution: 4 });
    expect(flat.size[2]).toBe(1);
  });
  it('colours by mtl diffuse via nearest block', () => {
    const obj = `mtllib m.mtl\nv 0 0 0\nv 4 0 0\nv 4 0 4\nv 0 0 4\nv 4 0 8\nv 0 0 8\nusemtl red\nf 1 2 3\nf 1 3 4\nusemtl blue\nf 4 3 5\nf 4 5 6`;
    const mtl = `newmtl red\nKd 0.8 0.1 0.1\nnewmtl blue\nKd 0.1 0.1 0.8`;
    const g = objToVoxels(obj, { resolution: 8, mtlText: mtl, blocksPalette: CATALOG });
    expect(g.size).toEqual([4, 1, 8]);
    expect(at(g, 1, 0, 1)).toBe('minecraft:red_wool');
    expect(at(g, 1, 0, 6)).toBe('minecraft:blue_wool');
  });
  it('empty / degenerate input', () => {
    expect(objToVoxels('', {}).size).toEqual([0, 0, 0]);
    // zero-area triangle: nothing to voxelize
    expect(objToVoxels('v 1 1 1\nv 1 1 1\nv 1 1 1\nf 1 2 3').voxels.every((v) => v === 0)).toBe(true);
  });
});
