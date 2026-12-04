// Colour palette library: data checks, colour -> block mapping, new curated presets.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { communityPresets } from '../src/palette/presets3.js';
import { sciFiPresets } from '../src/palette/presets4.js';
import {
  basePresets, blocksFromColors, colorPalettes, hexToRgb, matchColors, paletteFromColorPalette, patternFor, presetTags, presets,
  rgbToHex, themeFromColors, thinColors, isPalettePattern, type BlockInfo,
} from '../src/palette/index.js';

const catalog = JSON.parse(readFileSync(join(__dirname, '..', 'public', 'blocks', 'blocks.json'), 'utf8')) as BlockInfo[];
const byId = new Map(catalog.map((b) => [b.id, b]));
const rgbOfBlock = (id: string): number => { const c = byId.get(id)!.color; return (c[0] << 16) | (c[1] << 8) | c[2]; };

describe('colour palette data', () => {
  it('has unique ids, valid hex colours, <= 64 colours and known tags', () => {
    expect(colorPalettes.length).toBeGreaterThanOrEqual(60);
    expect(colorPalettes.some((p) => (p.source as string) === 'coolors' || p.id.startsWith('coolors-'))).toBe(false);
    expect(new Set(colorPalettes.map((p) => p.id)).size).toBe(colorPalettes.length);
    for (const p of colorPalettes) {
      expect(['lospec', 'scheme', 'curated']).toContain(p.source);
      expect(p.colors.length).toBeGreaterThanOrEqual(2);
      expect(p.colors.length).toBeLessThanOrEqual(64);
      for (const c of p.colors) expect(c).toMatch(/^#[0-9a-f]{6}$/);
      expect(p.tags).toContain(p.source);
      for (const t of p.tags) expect(t).toMatch(/^[a-z][a-z0-9-]*$/);
      if (p.url) expect(p.url).toMatch(/^https:\/\/lospec\.com\//);
    }
  });
  it('contains the well-known sets', () => {
    const names = colorPalettes.map((p) => p.name);
    for (const n of ['PICO-8', 'Sweetie 16', 'Endesga 32', 'Endesga 64', 'Apollo', 'Resurrect 64', 'AAP-64', 'Nord', 'Gruvbox Dark', 'Tokyo Night', 'Catppuccin Mocha', 'Solarized'])
      expect(names).toContain(n);
    expect(colorPalettes.find((p) => p.name === 'PICO-8')!.colors).toHaveLength(16);
    expect(colorPalettes.find((p) => p.name === 'Sweetie 16')!.colors[0]).toBe('#1a1c2c');
  });
});

describe('hex helpers', () => {
  it('parses short and long hex', () => {
    expect(hexToRgb('#abc')).toBe(0xaabbcc);
    expect(hexToRgb('aabbcc')).toBe(0xaabbcc);
    expect(hexToRgb('#zzz')).toBeNull();
    expect(rgbToHex(0x0a0b0c)).toBe('#0a0b0c');
  });
});

describe('blocksFromColors', () => {
  const pool = catalog.filter((b) => b.shape === 'cube' && b.solid && !b.transparent);
  it('exact catalog colours return that block', () => {
    for (const id of ['minecraft:red_concrete', 'minecraft:lapis_block', 'minecraft:oak_planks', 'minecraft:snow_block', 'minecraft:blackstone', 'minecraft:emerald_block']) {
      const r = blocksFromColors([rgbOfBlock(id)], catalog, { count: 3 });
      expect(r).toHaveLength(1);
      expect(byId.get(r[0])!.color).toEqual(byId.get(id)!.color);
    }
  });
  it('is distinct and honours count', () => {
    const cols = ['#ff0000', '#fe0101', '#fd0202', '#00ff00', '#0000ff', '#ffff00', '#ff00ff', '#00ffff', '#ffffff', '#000000', '#808080', '#804020', '#208040', '#402080'];
    for (const count of [3, 5, 8, 12]) {
      const r = blocksFromColors(cols, catalog, { count });
      expect(r.length).toBeLessThanOrEqual(count);
      expect(r.length).toBeGreaterThanOrEqual(Math.min(3, count));
      expect(new Set(r).size).toBe(r.length);
    }
    expect(blocksFromColors(['#ff0000', '#ff0000', '#ff0001'], catalog, { count: 3 }).length).toBeLessThanOrEqual(2); // identical colours collapse
  });
  it('near-identical colours still get different blocks', () => {
    const r = blocksFromColors(['#b02e26', '#b12f27', '#b22e28', '#b02f26'], catalog, { count: 4 });
    expect(new Set(r).size).toBe(r.length);
    expect(r.length).toBe(4);
  });
  it('only returns solid opaque cubes by default', () => {
    for (const p of colorPalettes.slice(0, 20)) for (const id of blocksFromColors(p.colors, catalog, { count: 8 })) {
      const b = byId.get(id)!;
      expect(b.shape).toBe('cube'); expect(b.solid).toBe(true); expect(b.transparent).toBe(false);
    }
    expect(pool.length).toBeGreaterThan(100);
  });
  it('avoid skips blocks by id, name or fragment', () => {
    const red = rgbOfBlock('minecraft:red_concrete');
    expect(blocksFromColors([red], catalog, { count: 3 })).toEqual(['minecraft:red_concrete']);
    expect(blocksFromColors([red], catalog, { count: 3, avoid: ['minecraft:red_concrete'] })[0]).not.toBe('minecraft:red_concrete');
    for (const id of blocksFromColors(colorPalettes[0].colors, catalog, { count: 12, avoid: ['concrete', 'wool', 'glazed'] })) {
      expect(id).not.toMatch(/concrete|wool|glazed/);
    }
  });
  it('orders as given or by lightness', () => {
    const cols = ['#000000', '#ffffff', '#808080', '#c0392b'];
    const light = matchColors(cols, catalog, { count: 4, order: 'light-dark' });
    const ls = light.map((m) => m.rgb);
    const lum = (c: number): number => ((c >> 16) & 255) * 0.3 + ((c >> 8) & 255) * 0.59 + (c & 255) * 0.11;
    for (let i = 1; i < ls.length; i++) expect(lum(ls[i - 1])).toBeGreaterThanOrEqual(lum(ls[i]) - 6);
    const given = matchColors(cols, catalog, { count: 4 });
    expect(given.map((m) => m.target)).toEqual([0x000000, 0xffffff, 0x808080, 0xc0392b]);
  });
  it('thins big palettes to the most distinct colours', () => {
    const t = thinColors(colorPalettes.find((p) => p.name === 'Resurrect 64')!.colors.map((c) => hexToRgb(c)!), 8);
    expect(t).toHaveLength(8);
    expect(new Set(t).size).toBe(8);
  });
  it('maps every library palette without throwing', () => {
    for (const cp of colorPalettes) {
      const preset = paletteFromColorPalette(cp, catalog, { count: 6 });
      expect(preset.blocks.length).toBeGreaterThanOrEqual(Math.min(3, cp.colors.length === 2 ? 2 : 3));
      expect(isPalettePattern(preset.pattern)).toBe(true);
      for (const b of preset.blocks) expect(byId.has(b)).toBe(true);
    }
  });
});

describe('patternFor and themeFromColors', () => {
  it('uses CHECKER for two, GRADIENT for ramps, RANDOM otherwise', () => {
    expect(patternFor([0x000000, 0xffffff])).toBe('CHECKER');
    expect(patternFor([0x111111, 0x444444, 0x888888, 0xdddddd])).toBe('GRADIENT');
    expect(patternFor([0xdddddd, 0x111111, 0xdd1111, 0x1111dd])).toBe('RANDOM');
  });
  it('returns five distinct real blocks for any palette', () => {
    for (const cp of colorPalettes) {
      const t = themeFromColors(cp.colors, catalog);
      expect(t).toHaveLength(5);
      expect(new Set(t).size).toBe(5);
      for (const b of t) expect(byId.has(b)).toBe(true);
    }
  });
  it('pads tiny palettes and keeps roles sane (base calm, accent loud)', () => {
    const t = themeFromColors(['#264653', '#e9c46a'], catalog);
    expect(new Set(t).size).toBe(5);
    const g = themeFromColors(['#808080', '#808080', '#e63946', '#a8dadc', '#1d3557'], catalog);
    expect(g).toHaveLength(5);
  });
});

describe('block palette presets', () => {
  it('keeps the original 24 presets first and unchanged in order', () => {
    expect(basePresets).toHaveLength(24);
    expect(presets.slice(0, 24).map((p) => p.name)).toEqual(basePresets.map((p) => p.name));
    expect(presets[0].name).toBe('Castle Stone');
    expect(presets[23].name).toBe('Brick Kiln');
    expect(presets.length).toBeGreaterThanOrEqual(24 + 40);
  });
  it('has unique names, valid patterns, tags and blocks in the catalog', () => {
    expect(new Set(presets.map((p) => p.name)).size).toBe(presets.length);
    for (const p of presets) {
      expect(isPalettePattern(p.pattern)).toBe(true);
      expect(p.blocks.length).toBeGreaterThanOrEqual(2);
      expect(new Set(p.blocks).size).toBe(p.blocks.length);
      for (const b of p.blocks) if (!byId.has(b)) throw new Error(`${p.name}: ${b} not in catalog`);
      const tags = presetTags(p);
      expect(tags.length).toBeGreaterThan(0);
      for (const t of tags) expect(t).toMatch(/^[a-z][a-z0-9-]*$/);
    }
  });
});

describe('community block palettes (presets3)', () => {
  it('adds 80+ palettes after the earlier presets, in order', () => {
    expect(communityPresets.length).toBeGreaterThanOrEqual(80);
    const at = presets.length - sciFiPresets.length - communityPresets.length;
    expect(presets.slice(at, at + communityPresets.length)).toEqual([...communityPresets]);
  });
  it('has unique names (also against every other preset), valid patterns and 2+ distinct full-cube blocks', () => {
    const others = new Set(presets.filter((p) => !communityPresets.includes(p) && !sciFiPresets.includes(p)).map((p) => p.name));
    const own = new Set<string>();
    for (const p of communityPresets) {
      expect(others.has(p.name)).toBe(false);
      expect(own.has(p.name)).toBe(false);
      own.add(p.name);
      expect(isPalettePattern(p.pattern)).toBe(true);
      expect(p.blocks.length).toBeGreaterThanOrEqual(2);
      expect(new Set(p.blocks).size).toBe(p.blocks.length);
      for (const b of p.blocks) {
        const info = byId.get(b);
        if (!info) throw new Error(`${p.name}: ${b} not in catalog`);
        expect(info.shape).toBe('cube');
      }
    }
  });
  it('has valid tags, with Popular and Community filters and the requested style tags', () => {
    const seen = new Set<string>();
    for (const p of communityPresets) {
      const tags = presetTags(p);
      expect(tags.length).toBeGreaterThan(0);
      for (const t of tags) { expect(t).toMatch(/^[a-z][a-z0-9-]*$/); seen.add(t); }
    }
    for (const t of ['popular', 'community', 'medieval', 'modern', 'fantasy', 'nether', 'end', 'cozy', 'industrial', 'gothic', 'asian', 'biome-colour', 'roof', 'floor', 'gradient'])
      expect(seen.has(t), t).toBe(true);
    expect(communityPresets.filter((p) => presetTags(p).includes('popular')).length).toBeGreaterThanOrEqual(5);
    expect(communityPresets.filter((p) => presetTags(p).includes('community')).length).toBeGreaterThanOrEqual(20);
  });
});

describe('sci-fi block palettes (presets4)', () => {
  it('adds 14 palettes at the very end, all tagged scifi, opaque full cubes, unique names', () => {
    expect(sciFiPresets.length).toBeGreaterThanOrEqual(14);
    expect(presets.slice(presets.length - sciFiPresets.length)).toEqual([...sciFiPresets]);
    const others = new Set(presets.filter((p) => !sciFiPresets.includes(p)).map((p) => p.name));
    const own = new Set<string>();
    for (const p of sciFiPresets) {
      expect(others.has(p.name)).toBe(false);
      expect(own.has(p.name)).toBe(false);
      own.add(p.name);
      expect(presetTags(p)).toContain('scifi');
      for (const t of presetTags(p)) expect(t).toMatch(/^[a-z][a-z0-9-]*$/);
      expect(isPalettePattern(p.pattern)).toBe(true);
      expect(new Set(p.blocks).size).toBe(p.blocks.length);
      expect(p.blocks.length).toBeGreaterThanOrEqual(4);
      for (const b of p.blocks) {
        const info = byId.get(b);
        if (!info) throw new Error(`${p.name}: ${b} not in catalog`);
        expect(info.shape).toBe('cube'); expect(info.solid).toBe(true); expect(info.transparent).toBe(false);
      }
    }
    expect(sciFiPresets.filter((p) => presetTags(p).includes('popular')).length).toBeGreaterThanOrEqual(2);
  });
});
