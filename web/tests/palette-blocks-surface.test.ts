import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { beforeAll, describe, expect, it } from 'vitest';
import {
  BlockColorCache,
  EXCLUDE_FRAGMENTS,
  LIGHT_BLOCKS,
  blocks,
  colorOf,
  distinctColors,
  generateSurfacePalette,
  getBlock,
  parsePresetsJson,
  presetToPalette,
  basePresets as presets,
  setBlocks,
  suggestFromBlocks,
  type BlockInfo,
} from '../src/palette/index.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const WEB_DIR = path.resolve(__dirname, '..');
const BLOCKS_JSON = path.join(WEB_DIR, 'public', 'blocks', 'blocks.json');
const ATLAS_PNG = path.join(WEB_DIR, 'public', 'blocks', 'atlas.png');

let loadedBlocks: BlockInfo[] = [];
let atlasWidth = 0;
let atlasHeight = 0;

beforeAll(() => {
  loadedBlocks = JSON.parse(fs.readFileSync(BLOCKS_JSON, 'utf8')) as BlockInfo[];
  setBlocks(loadedBlocks);

  const png = fs.readFileSync(ATLAS_PNG);
  atlasWidth = png.readUInt32BE(16);
  atlasHeight = png.readUInt32BE(20);
});

describe('generated blocks.json & atlas.png', () => {
  it('atlas.png is power-of-two, valid PNG, and under 1 MB', () => {
    const stat = fs.statSync(ATLAS_PNG);
    expect(stat.size).toBeGreaterThan(10_000);
    expect(stat.size).toBeLessThan(1_000_000);
    expect(atlasWidth & (atlasWidth - 1)).toBe(0);
    expect(atlasHeight & (atlasHeight - 1)).toBe(0);
    expect(atlasWidth % 16).toBe(0);
    expect(atlasHeight % 16).toBe(0);
  });

  it('blocks.json has valid schema, tile indices, and building shapes', () => {
    expect(blocks.length).toBeGreaterThan(450);
    const maxTiles = (atlasWidth / 16) * (atlasHeight / 16);
    const ids = new Set<string>();
    const shapes = new Set<string>();

    for (const b of blocks) {
      expect(b.id).toMatch(/^minecraft:[a-z0-9_]+$/);
      expect(ids.has(b.id)).toBe(false);
      ids.add(b.id);
      expect(b.name.length).toBeGreaterThan(0);
      shapes.add(b.shape);
      expect(b.color.length).toBe(3);
      for (const ch of b.color) {
        expect(ch).toBeGreaterThanOrEqual(0);
        expect(ch).toBeLessThanOrEqual(255);
      }
      expect(b.tex.top).toBeGreaterThanOrEqual(0);
      expect(b.tex.top).toBeLessThan(maxTiles);
      expect(b.tex.side).toBeGreaterThanOrEqual(0);
      expect(b.tex.side).toBeLessThan(maxTiles);
      expect(b.tex.bottom).toBeGreaterThanOrEqual(0);
      expect(b.tex.bottom).toBeLessThan(maxTiles);
      if (b.solid) {
        expect(b.shape).toBe('cube');
        expect(b.transparent).toBe(false);
      }
    }

    expect(shapes).toEqual(new Set(['cube', 'stairs', 'slab', 'wall', 'fence']));

    // Spot check iconic blocks
    const stone = getBlock('minecraft:stone')!;
    expect(stone.name).toBe('Stone');
    expect(stone.solid).toBe(true);
    expect(stone.transparent).toBe(false);

    const oakLog = getBlock('minecraft:oak_log')!;
    expect(oakLog.tex.top).toBe(oakLog.tex.bottom);
    expect(oakLog.tex.top).not.toBe(oakLog.tex.side);

    const grass = getBlock('minecraft:grass_block')!;
    expect(grass.tex.top).not.toBe(grass.tex.side);
    expect(grass.tex.bottom).not.toBe(grass.tex.side);

    const glass = getBlock('minecraft:glass')!;
    expect(glass.transparent).toBe(true);
    expect(glass.solid).toBe(false);

    // Infested & technical blocks excluded
    expect(getBlock('minecraft:infested_stone')).toBeUndefined();
    expect(getBlock('minecraft:command_block')).toBeUndefined();
  });

  it('BlockColorCache collapses duplicate textures and excludes non-cubes', () => {
    const all = BlockColorCache.colors();
    const distinct = distinctColors();
    expect(all.has('minecraft:stone')).toBe(true);
    expect(all.has('minecraft:oak_stairs')).toBe(false);
    expect(colorOf('minecraft:oak_stairs')).not.toBe(0x808080);
    expect(colorOf('minecraft:nonexistent_block')).toBe(0x808080);

    // Waxed copper shares texture with unwaxed copper -> distinct collapses to shorter id
    expect(all.has('minecraft:cut_copper')).toBe(true);
    expect(all.has('minecraft:waxed_cut_copper')).toBe(true);
    expect(distinct.has('minecraft:cut_copper')).toBe(true);
    expect(distinct.has('minecraft:waxed_cut_copper')).toBe(false);
    expect(distinct.size).toBeLessThan(all.size);
  });

  it('all 24 built-in presets exist in blocks.json and convert cleanly', () => {
    expect(presets.length).toBe(24);
    for (const p of presets) {
      expect(p.blocks.length).toBeGreaterThanOrEqual(2);
      for (const b of p.blocks) {
        expect(getBlock(b), `Missing block ${b} for preset ${p.name}`).toBeDefined();
      }
      const pal = presetToPalette(p, 3);
      expect(pal.entries).toEqual([...p.blocks]);
      expect(pal.pattern).toBe(p.pattern);
      expect(pal.band).toBe(3);
    }

    // parsePresetsJson skips unknown blocks, drops <2 block palettes, defaults unknown pattern
    const parsed = parsePresetsJson(
      {
        palettes: [
          { name: 'Valid', pattern: 'UNKNOWN_PAT', blocks: ['minecraft:stone', 'minecraft:missing', 'minecraft:tuff'] },
          { name: 'TooShort', pattern: 'RANDOM', blocks: ['minecraft:stone', 'minecraft:missing'] },
        ],
      },
      new Set(['minecraft:stone', 'minecraft:tuff'])
    );
    expect(parsed).toEqual([
      { name: 'Valid', pattern: 'RANDOM', blocks: ['minecraft:stone', 'minecraft:tuff'] },
    ]);
  });

  it('suggestFromBlocks works directly with loaded blocks.json', () => {
    const out = suggestFromBlocks('SHADES', ['minecraft:terracotta'], 5, 0);
    expect(out.length).toBe(5);
    expect(new Set(out.map((s) => s.id)).size).toBe(5);
  });
});

describe('SurfacePaletteGenerator', () => {
  it('generates deterministic 5-slot palettes respecting locks and exclusions', () => {
    const base = ['minecraft:deepslate_bricks', 'minecraft:stone', 'minecraft:andesite', 'minecraft:blackstone', 'minecraft:sea_lantern'];

    const a = generateSurfacePalette(base, [false, false, false, false, false], 12345);
    const b = generateSurfacePalette(base, [false, false, false, false, false], 12345);
    expect(a).toEqual(b);
    expect(a.length).toBe(5);
    expect(new Set(a).size).toBe(5);

    // Every unlocked architectural slot (0..3) avoids EXCLUDE_FRAGMENTS
    for (let i = 0; i < 4; i++) {
      const pathPart = a[i].slice('minecraft:'.length);
      for (const frag of EXCLUDE_FRAGMENTS) {
        expect(pathPart.includes(frag), `${a[i]} matched excluded fragment ${frag}`).toBe(false);
      }
    }

    // Locked slots preserved verbatim
    const locked = [true, false, false, true, false];
    const withLocks = generateSurfacePalette(base, locked, 999);
    expect(withLocks[0]).toBe(base[0]);
    expect(withLocks[3]).toBe(base[3]);
    expect(new Set(withLocks).size).toBe(5);

    // Across several seeds, accent slot often selects from LIGHT_BLOCKS
    let lightHits = 0;
    for (let s = 1; s <= 20; s++) {
      const p = generateSurfacePalette(base, undefined, s);
      if (LIGHT_BLOCKS.includes(p[4])) lightHits++;
    }
    expect(lightHits).toBeGreaterThan(5);
  });
});
