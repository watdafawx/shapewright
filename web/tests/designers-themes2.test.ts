// Extra designer themes: ids, order of the originals, catalog membership, distinct slots.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { themes } from '../src/designers';
import { baseThemes } from '../src/designers/themes';
import { extraThemes } from '../src/designers/themes2';
import { communityThemes } from '../src/designers/themes3';
import { sciFiThemes } from '../src/designers/themes4';
import type { BlockInfo } from '../src/palette/blocks';

const catalog = JSON.parse(readFileSync(join(__dirname, '..', 'public', 'blocks', 'blocks.json'), 'utf8')) as BlockInfo[];
const byId = new Map(catalog.map((b) => [b.id, b]));
const strip = (s: string): string => s.split('[')[0];

describe('themes', () => {
  it('keeps the original ten first, in order', () => {
    expect(baseThemes.map((t) => t.id)).toEqual(['pastel_lavender', 'royal_gold', 'emerald_oak', 'mossy_ruins', 'desert_sunburst', 'deepslate_quartz', 'gothic_cathedral', 'tudor_manor', 'nether_palace', 'prismarine_temple']);
    expect(themes.slice(0, 10)).toEqual(baseThemes);
    expect(themes[0].id).toBe('pastel_lavender');
    expect(extraThemes.length).toBeGreaterThanOrEqual(30);
    expect(communityThemes.length).toBeGreaterThanOrEqual(20);
    expect(themes).toHaveLength(baseThemes.length + extraThemes.length + communityThemes.length + sciFiThemes.length);
    expect(themes.slice(baseThemes.length, baseThemes.length + extraThemes.length)).toEqual(extraThemes);
  });
  it('has unique ids and names', () => {
    expect(new Set(themes.map((t) => t.id)).size).toBe(themes.length);
    const names = themes.map((t) => t.displayName).filter((n): n is string => !!n);
    expect(new Set(names).size).toBe(names.length);
    for (const t of [...extraThemes, ...communityThemes, ...sciFiThemes]) { expect(t.id).toMatch(/^[a-z][a-z0-9_]*$/); expect(t.displayName).toBeTruthy(); }
  });
  it('every theme has five distinct blocks that exist in the catalog (solid cubes for the extras)', () => {
    for (const t of themes) {
      expect(t.blocks).toHaveLength(5);
      expect(new Set(t.blocks.map(strip)).size).toBe(5);
      for (const b of t.blocks) if (!byId.has(strip(b))) throw new Error(`${t.id}: ${b} not in catalog`);
    }
    for (const t of [...extraThemes, ...communityThemes, ...sciFiThemes]) for (const b of t.blocks) {
      const info = byId.get(strip(b))!;
      expect(info.shape).toBe('cube'); expect(info.solid).toBe(true); expect(info.transparent).toBe(false);
    }
  });
  it('extra themes carry valid tags', () => {
    for (const t of [...extraThemes, ...communityThemes, ...sciFiThemes]) { expect(t.tags?.length ?? 0).toBeGreaterThan(0); for (const x of t.tags!) expect(x).toMatch(/^[a-z][a-z0-9-]*$/); }
  });
});

describe('sci-fi themes (themes4)', () => {
  it('are appended last, tagged scifi, with unique ids', () => {
    expect(sciFiThemes.length).toBeGreaterThanOrEqual(8);
    expect(themes.slice(themes.length - sciFiThemes.length)).toEqual(sciFiThemes);
    for (const t of sciFiThemes) expect(t.tags).toContain('scifi');
  });
});
