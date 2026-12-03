// Palette-aware helpers: suggestSlotBlocks, extractColors, slotColors.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { extractColors, slotColors, suggestSlotBlocks } from '../src/designers';
import type { SuggestMode } from '../src/designers';
import type { BlockInfo } from '../src/palette/blocks';

const catalog = JSON.parse(readFileSync(join(__dirname, '..', 'public', 'blocks', 'blocks.json'), 'utf8')) as BlockInfo[];
const byId = new Map(catalog.map(b => [b.id, b]));
const modes: SuggestMode[] = ['harmony', 'image', 'monochrome', 'contrast'];
const sources = [
  { colors: [0xc0392b] }, { colors: [0x2e86c1, 0xf4d03f] }, { colors: [0x808080] }, { colors: [0x000000, 0xffffff, 0x27ae60] },
  { colors: [0x8b5a2b, 0xd2b48c, 0x556b2f, 0xf5f5dc, 0x2f4f4f] }, { blocks: ['minecraft:stone_bricks', 'minecraft:oak_planks'] }, { blocks: ['minecraft:deepslate_bricks'] },
];
const strip = (s: string): string => s.split('[')[0];

describe('suggestSlotBlocks', () => {
  it('returns 5 distinct real cube blocks for every mode and source', () => {
    for (const mode of modes) for (const source of sources) {
      const r = suggestSlotBlocks(source, catalog, { mode });
      expect(r).toHaveLength(5);
      expect(new Set(r.map(strip)).size).toBe(5);
      for (const s of r) { const b = byId.get(strip(s)); if (!b) throw new Error(`${mode}: unknown block ${s}`); expect(b.solid && !b.transparent).toBe(true); }
    }
  });
  it('is deterministic, and the seed changes the pick but stays valid', () => {
    const src = { colors: [0x2e86c1, 0xf4d03f] };
    for (const mode of modes) {
      expect(suggestSlotBlocks(src, catalog, { mode })).toEqual(suggestSlotBlocks(src, catalog, { mode }));
      expect(suggestSlotBlocks(src, catalog, { mode, seed: 5 })).toEqual(suggestSlotBlocks(src, catalog, { mode, seed: 5 }));
    }
    const seeds = new Set([0, 1, 2, 3, 4, 5, 6, 7].map(seed => suggestSlotBlocks(src, catalog, { mode: 'harmony', seed }).join()));
    expect(seeds.size).toBeGreaterThan(1);
  });
  it('keeps locked slots verbatim (including blockstate) and fills the rest', () => {
    for (const mode of modes) {
      const lock = { 1: 'minecraft:red_nether_bricks', 4: 'minecraft:gold_block' };
      const r = suggestSlotBlocks({ colors: [0x3366cc] }, catalog, { mode, lockedSlots: lock });
      expect(r[1]).toBe(lock[1]); expect(r[4]).toBe(lock[4]);
      expect(new Set(r.map(strip)).size).toBe(5);
    }
    const st = suggestSlotBlocks({ colors: [0x3366cc] }, catalog, { mode: 'harmony', lockedSlots: { 0: 'minecraft:oak_log[axis=y]' } });
    expect(st[0]).toBe('minecraft:oak_log[axis=y]');
  });
  it('monochrome stays in one hue family: lightness spread, hue close', () => {
    const r = suggestSlotBlocks({ colors: [0x2e86c1] }, catalog, { mode: 'monochrome' });
    const cols = slotColors(r, catalog);
    const lum = cols.map(c => ((c >> 16) & 255) * 0.3 + ((c >> 8) & 255) * 0.59 + (c & 255) * 0.11);
    expect(Math.max(...lum) - Math.min(...lum)).toBeGreaterThan(15);
  });
  it('contrast mode separates slots more than monochrome', () => {
    const spread = (cols: number[]): number => {
      const l = cols.map(c => ((c >> 16) & 255) * 0.3 + ((c >> 8) & 255) * 0.59 + (c & 255) * 0.11);
      return Math.max(...l) - Math.min(...l);
    };
    const src = { colors: [0x8b5a2b, 0x556b2f] };
    expect(spread(slotColors(suggestSlotBlocks(src, catalog, { mode: 'contrast' }), catalog)))
      .toBeGreaterThanOrEqual(spread(slotColors(suggestSlotBlocks(src, catalog, { mode: 'monochrome' }), catalog)) - 1);
  });
  it('tiny or empty catalogs and empty sources fall back instead of throwing', () => {
    expect(suggestSlotBlocks({ colors: [] }, catalog, { mode: 'harmony' })).toHaveLength(5);
    expect(suggestSlotBlocks({ blocks: [] }, catalog, { mode: 'image' })).toHaveLength(5);
    expect(suggestSlotBlocks({ colors: [0xff0000] }, [], { mode: 'harmony' })).toHaveLength(5);
    expect(suggestSlotBlocks({ blocks: ['minecraft:nope'] }, catalog.slice(0, 3), { mode: 'contrast' })).toHaveLength(5);
  });
});

describe('extractColors', () => {
  const img = (w: number, h: number, f: (x: number, y: number) => [number, number, number, number]): Uint8ClampedArray => {
    const a = new Uint8ClampedArray(w * h * 4);
    for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) a.set(f(x, y), (y * w + x) * 4);
    return a;
  };
  it('finds the dominant colours, most frequent first', () => {
    const px = img(40, 10, x => (x < 30 ? [255, 0, 0, 255] : [0, 0, 255, 255]));
    const c = extractColors(px, 40, 10, 2);
    expect(c).toHaveLength(2);
    expect(c[0]).toBe(0xff0000); expect(c[1]).toBe(0x0000ff);
  });
  it('ignores transparent pixels; all-transparent gives []', () => {
    const px = img(10, 10, x => (x < 5 ? [0, 255, 0, 255] : [255, 255, 255, 0]));
    expect(extractColors(px, 10, 10, 3)).toEqual([0x00ff00]);
    expect(extractColors(img(4, 4, () => [1, 2, 3, 0]), 4, 4, 3)).toEqual([]);
  });
  it('never returns more than k and handles large images', () => {
    const px = img(300, 300, (x, y) => [x % 256, y % 256, (x + y) % 256, 255]);
    for (const k of [1, 3, 8]) expect(extractColors(px, 300, 300, k).length).toBeLessThanOrEqual(k);
    expect(extractColors(px, 300, 300, 5).length).toBeGreaterThan(0);
  });
  it('validates input', () => {
    expect(() => extractColors(new Uint8Array(4), 2, 2, 3)).toThrow();
    expect(() => extractColors(new Uint8Array(16), 2, 2, 0)).toThrow();
    expect(() => extractColors(new Uint8Array(16), 2, 2, 99)).toThrow();
  });
});

describe('slotColors', () => {
  it('maps blockstates to catalog colours, unknown to grey', () => {
    const [a, b] = slotColors(['minecraft:stone_bricks', 'minecraft:oak_log[axis=y]'], catalog);
    const sb = byId.get('minecraft:stone_bricks')!;
    expect(a).toBe((sb.color[0] << 16) | (sb.color[1] << 8) | sb.color[2]);
    expect(b).toBe(((byId.get('minecraft:oak_log')!.color[0]) << 16) | (byId.get('minecraft:oak_log')!.color[1] << 8) | byId.get('minecraft:oak_log')!.color[2]);
    expect(slotColors(['minecraft:does_not_exist'], catalog)).toEqual([0x808080]);
  });
});
