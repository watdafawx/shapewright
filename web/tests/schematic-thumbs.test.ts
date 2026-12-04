import { describe, it, expect } from 'vitest';
import { inflateSync } from 'fflate';
// @ts-expect-error plain .mjs helper shared with the thumbs script (no type declarations)
import * as lib from '../scripts/schematicThumbLib.mjs';

const grid = (size: [number, number, number], palette: string[], fill: (x: number, y: number, z: number) => number) => {
  const voxels = new Uint16Array(size[0] * size[1] * size[2]);
  for (let y = 0; y < size[1]; y++) for (let z = 0; z < size[2]; z++) for (let x = 0; x < size[0]; x++) voxels[x + size[0] * (z + size[2] * y)] = fill(x, y, z);
  return { origin: [0, 0, 0], size, palette, voxels };
};
const alphaCount = (rgba: Uint8Array) => { let n = 0; for (let i = 3; i < rgba.length; i += 4) if (rgba[i] > 0) n++; return n; };

describe('blockColour', () => {
  it('maps by keyword, ignoring namespace and properties', () => {
    expect(lib.blockColour('minecraft:oak_planks').rgb).toBe(lib.blockColour('oak_planks[x=1]').rgb);
    expect(lib.blockColour('minecraft:grass_block[snowy=false]').rgb).toBe(0x5d9a3a);
    expect(lib.blockColour('minecraft:white_stained_glass').a).toBeLessThan(1);
  });
  it('unknown blocks get a stable, distinct hash colour', () => {
    const a = lib.blockColour('mod:weird_thing').rgb;
    expect(lib.blockColour('mod:weird_thing').rgb).toBe(a);
    expect(lib.blockColour('mod:other_thing').rgb).not.toBe(a);
  });
});

describe('isEmptyState', () => {
  it('air variants and reserved filler are empty', () => {
    for (const s of ['minecraft:air', 'minecraft:cave_air', 'void_air', 'minecraft:__reserved__']) expect(lib.isEmptyState(s)).toBe(true);
    expect(lib.isEmptyState('minecraft:stone')).toBe(false);
  });
});

describe('renderIso', () => {
  it('returns null for an empty grid', () => {
    expect(lib.renderIso(grid([3, 3, 3], ['minecraft:air', 'minecraft:__reserved__'], (x) => (x ? 1 : 0)))).toBeNull();
  });
  it('draws a block somewhere inside a transparent canvas of the default size', () => {
    const img = lib.renderIso(grid([4, 4, 4], ['minecraft:air', 'minecraft:stone'], (x, y, z) => (x < 2 && y < 2 && z < 2 ? 1 : 0)));
    expect(img.width).toBe(lib.THUMB_W); expect(img.height).toBe(lib.THUMB_H);
    expect(img.rgba.length).toBe(lib.THUMB_W * lib.THUMB_H * 4);
    expect(img.blocks).toBe(8);
    const n = alphaCount(img.rgba);
    expect(n).toBeGreaterThan(500); expect(n).toBeLessThan(img.width * img.height);
    expect(img.rgba[3]).toBe(0); // corner stays transparent
  });
  it('skips hidden interior faces: a solid cube draws only its 3 outer sides', () => {
    const solid = lib.renderIso(grid([6, 6, 6], ['minecraft:air', 'minecraft:stone'], () => 1));
    expect(solid.drawn).toBeLessThan(6 * 6 * 3 + 1); // exactly the outer faces: 3 * 36
    expect(solid.drawn).toBe(108);
  });
  it('is deterministic', () => {
    const g = grid([5, 5, 5], ['minecraft:air', 'minecraft:oak_planks', 'minecraft:glass'], (x, y, z) => ((x + y + z) % 3 === 0 ? 2 : 1));
    expect(Buffer.from(lib.renderIso(g).rgba).equals(Buffer.from(lib.renderIso(g).rgba))).toBe(true);
  });
  it('top face is brighter than the sides', () => {
    const img = lib.renderIso(grid([4, 4, 4], ['minecraft:air', 'minecraft:stone'], () => 1));
    const px = (x: number, y: number) => img.rgba[(y * img.width + x) * 4];
    let top = 0, left = 0, right = 0; // find the brightest (top), then compare with columns left / right of the centre line
    for (let y = 0; y < img.height; y++) for (let x = 0; x < img.width; x++) top = Math.max(top, px(x, y));
    const mid = Math.round(img.width / 2);
    for (let y = img.height - 60; y < img.height - 30; y++) { left = Math.max(left, px(mid - 15, y)); right = Math.max(right, px(mid + 15, y)); }
    expect(top).toBeGreaterThan(Math.max(left, right));
    expect(left).toBeGreaterThan(right);
  });
  it('handles a big grid without blowing up', () => {
    const t = Date.now();
    const img = lib.renderIso(grid([120, 60, 120], ['minecraft:air', 'minecraft:stone'], (x, y, z) => (y < 20 + 15 * Math.sin(x / 9) * Math.cos(z / 9) ? 1 : 0)));
    expect(img.drawn).toBeGreaterThan(1000);
    expect(Date.now() - t).toBeLessThan(10000);
  });
});

describe('encodePng', () => {
  it('writes a valid PNG that inflates back to the pixels', () => {
    const rgba = new Uint8Array([255, 0, 0, 255, 0, 255, 0, 128, 0, 0, 255, 0, 9, 9, 9, 255]);
    const png = lib.encodePng(rgba, 2, 2) as Uint8Array;
    expect(Array.from(png.subarray(0, 8))).toEqual([137, 80, 78, 71, 13, 10, 26, 10]);
    const dv = new DataView(png.buffer, png.byteOffset);
    expect(dv.getUint32(16)).toBe(2); expect(dv.getUint32(20)).toBe(2);
    // IDAT starts after signature (8) + IHDR chunk (25)
    const len = dv.getUint32(33);
    expect(String.fromCharCode(...png.subarray(37, 41))).toBe('IDAT');
    const raw = inflateSync(png.subarray(41, 41 + len).slice(2, -4)); // strip zlib header + adler
    expect(Array.from(raw.subarray(1, 9))).toEqual([255, 0, 0, 255, 0, 255, 0, 128]);
  });
  it('thumbPath', () => { expect(lib.thumbPath('a-1')).toBe('thumbs/a-1.png'); });
});
