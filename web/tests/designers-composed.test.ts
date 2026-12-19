// COMPOSED floors (FloorDesigner.Style.COMPOSED), the worn base (grid value WEAR = 5) and the Java size limits.
// The cell-for-cell comparison with Java is designers-golden.test.ts; this file covers what the golden fixtures cannot:
// defaults, saved documents, the block a worn cell becomes, and every consumer of the slot grid coping with 5.
import { afterEach, describe, expect, it } from 'vitest';
import {
  WEAR, defaultComposer, composerFromSeed, composerOf, defaultConfig, designedToGrid, fieldStyles, floorStyles, frameStyles, focalStyles,
  generateCeiling, generateFloor, generateWall, paint, wornFrom, wornBlockFor, familyBonus, materialTokens, extraStylesOf,
} from '../src/designers';
import type { ComposerConfig, FloorConfig } from '../src/designers';
import { floorSeedOrdinal } from '../src/designers/floor';
import { setBlocks } from '../src/palette';
import type { BlockInfo } from '../src/palette';
import { composeRoom } from '../src/rooms';
import { DesignerModel, loadComposer } from '../src/ui/designerState';
import { plainSpec } from './rooms-util';

const base: FloorConfig = { style: 'COMPOSED', outline: 'SQUARE', width: 25, depth: 25, symmetry: 8, complexity: 3, seed: 1, border: true, relief: false };
const blocks = ['minecraft:stone_bricks', 'minecraft:deepslate_bricks', 'minecraft:polished_andesite', 'minecraft:chiseled_stone_bricks', 'minecraft:sea_lantern'];
const weathered: ComposerConfig = { field: 'WEATHERED', frame: 'INSET_BORDER', focal: 'MEDALLION', hiddenLighting: true };
const count = (slots: Int8Array, v: number): number => slots.reduce((n, s) => n + Number(s === v), 0);

let texture = 0;
/** A full cube with a texture of its own (blocks sharing a texture collapse into one in the distinct colours). */
function block(id: string, rgb: [number, number, number]): BlockInfo {
  const t = ++texture;
  return { id, name: id, shape: 'cube', color: rgb, tex: { top: t, side: t, bottom: t }, solid: true, transparent: false, category: 'building', tags: [] };
}
afterEach(() => setBlocks([]));

describe('COMPOSED style', () => {
  it('is appended after the web-only styles but seeds like the Java ordinal', () => {
    expect(floorStyles.indexOf('COMPOSED')).toBe(floorStyles.length - 1);
    expect(floorStyles.indexOf('CHECKER_MARBLE')).toBe(14);
    expect(floorSeedOrdinal('COMPOSED')).toBe(14);
    expect(floorSeedOrdinal('PARQUET')).toBe(12);
    expect(floorSeedOrdinal('RUG_RUNNER')).toBe(13);
    expect(floorSeedOrdinal('COMPASS_INLAY')).toBe(19);
    expect(extraStylesOf('floor')).not.toContain('COMPOSED');
  });
  it('starts from the Java defaults', () => {
    expect(defaultComposer()).toEqual({ field: 'WEATHERED', frame: 'INSET_BORDER', focal: 'MEDALLION', hiddenLighting: true, lightSpacing: 0 });
    expect(defaultConfig('floor', 'COMPOSED').composer).toEqual(defaultComposer());
    expect(defaultConfig('floor', 'MANDALA').composer).toBeUndefined();
  });
  it('derives the layers from the seed when none are given, like Java', () => {
    for (const seed of [0, 1, 7, 99999, -987654321]) {
      const c = composerFromSeed(seed);
      expect(c.hiddenLighting).toBe(true);
      expect(fieldStyles).toContain(c.field); expect(frameStyles).toContain(c.frame); expect(focalStyles).toContain(c.focal);
      const a = generateFloor({ ...base, seed }), b = generateFloor({ ...base, seed, composer: c }), n = generateFloor({ ...base, seed, composer: null });
      expect(b.slots).toEqual(a.slots); expect(n.slots).toEqual(a.slots);
    }
  });
  it('normalises the light spacing like the Java constructor (0 or 4..8)', () => {
    const at = (lightSpacing: number): number | undefined => composerOf({ seed: 1, composer: { ...weathered, lightSpacing } }).lightSpacing;
    expect([-3, 0, 1, 4, 6, 8, 12].map(at)).toEqual([0, 0, 4, 4, 6, 8, 8]);
  });
  it('is the full room rectangle whatever the outline, with every size 5..81', () => {
    for (const outline of ['CIRCLE', 'QUATREFOIL'] as const) {
      const d = generateFloor({ ...base, outline, width: 14, depth: 9, composer: weathered });
      expect(d.slots.includes(-1)).toBe(false);
      expect([d.width, d.height]).toEqual([14, 9]);
    }
    expect([generateFloor({ ...base, width: 3, depth: 200 }).width, generateFloor({ ...base, width: 3, depth: 200 }).height]).toEqual([5, 81]);
  });
  it('rejects unknown layers', () => {
    expect(() => generateFloor({ ...base, composer: { ...weathered, field: 'LAVA' as never } })).toThrow(RangeError);
  });
});

describe('worn base (grid value 5)', () => {
  it('appears only on a WEATHERED field, in patches, never on the five slots', () => {
    for (const field of fieldStyles) {
      const d = generateFloor({ ...base, composer: { ...weathered, field } });
      expect(count(d.slots, WEAR) > 0).toBe(field === 'WEATHERED');
      expect(d.slots.every(s => s >= 0 && s <= WEAR)).toBe(true);
    }
    const d = generateFloor({ ...base, composer: weathered });
    expect(count(d.slots, WEAR)).toBeGreaterThanOrEqual(4);
  });
  it('is the same patches for the same seed and different for another', () => {
    const a = generateFloor({ ...base, composer: weathered }), b = generateFloor({ ...base, composer: weathered }), c = generateFloor({ ...base, seed: 2, composer: weathered });
    expect(b.slots).toEqual(a.slots);
    expect(c.slots).not.toEqual(a.slots);
  });
  it('gets no floor relief (only Primary and Trim do)', () => {
    const d = generateFloor({ ...base, relief: true, composer: weathered });
    for (let i = 0; i < d.slots.length; i++) expect(d.relief![i]).toBe(d.slots[i] === 1 || d.slots[i] === 3 ? 1 : 0);
  });
  it('is built from the base block when the catalog has no look-alike', () => {
    const d = generateFloor({ ...base, composer: weathered });
    const g = designedToGrid(d, blocks);
    const used = new Set(g.voxels);
    expect(g.palette).not.toContain('minecraft:cracked_stone_bricks');
    // five slot blocks at most (worn cells reuse the base block)
    expect(g.palette.length).toBeLessThanOrEqual(6);
    expect(used.size).toBeLessThanOrEqual(5);
  });
  it('takes the block of an explicit wearBlock, one voxel per worn cell', () => {
    const d = generateFloor({ ...base, composer: weathered });
    const g = designedToGrid(d, blocks, { wearBlock: 'minecraft:cracked_stone_bricks' });
    const i = g.palette.indexOf('minecraft:cracked_stone_bricks');
    expect(i).toBeGreaterThan(0);
    expect(g.voxels.reduce((n, v) => n + Number(v === i), 0)).toBe(count(d.slots, WEAR));
    // a design without worn cells never adds the block
    const plain = designedToGrid(generateFloor({ ...base, composer: { ...weathered, field: 'PLAIN' } }), blocks, { wearBlock: 'minecraft:cracked_stone_bricks' });
    expect(plain.palette).not.toContain('minecraft:cracked_stone_bricks');
  });
  it('resolves to a look-alike of the base block from the catalog colours', () => {
    setBlocks([block('minecraft:stone_bricks', [122, 121, 122]), block('minecraft:cracked_stone_bricks', [118, 118, 118]),
      block('minecraft:mossy_stone_bricks', [115, 121, 105]), block('minecraft:red_concrete', [142, 33, 33]), block('minecraft:deepslate_bricks', [70, 70, 71])]);
    const worn = wornBlockFor('minecraft:stone_bricks');
    expect(['minecraft:cracked_stone_bricks', 'minecraft:mossy_stone_bricks']).toContain(worn);
    const d = generateFloor({ ...base, composer: weathered });
    const g = designedToGrid(d, blocks);
    expect(g.palette).toContain(worn);
    expect(g.voxels.reduce((n, v) => n + Number(g.palette[v] === worn), 0)).toBe(count(d.slots, WEAR));
    // an unknown base falls back to itself
    expect(wornBlockFor('some_mod:odd_block')).toBe('some_mod:odd_block');
  });
  it('can be painted over and fills, and paints are checked against the six values', () => {
    const d = generateFloor({ ...base, composer: weathered });
    const at = d.slots.indexOf(WEAR);
    const x = at % d.width, y = (at - x) / d.width;
    paint(d, x, y, 1, 1, false);
    expect(d.slots[at]).toBe(1);
    paint(d, x, y, WEAR, 1, false);
    expect(d.slots[at]).toBe(WEAR);
    expect(() => paint(d, x, y, 6)).toThrow(RangeError);
    expect(() => designedToGrid({ ...d, slots: Int8Array.of(6) , width: 1, height: 1, relief: null }, blocks)).toThrow(RangeError);
  });
  it('wornFrom picks the same material a small step away, its cracked or mossy form first', () => {
    const rgbs: Record<string, number> = { 'minecraft:stone_bricks': 0x7a797a, 'minecraft:cracked_stone_bricks': 0x767676, 'minecraft:mossy_stone_bricks': 0x73796a,
      'minecraft:stone': 0x7d7d7d, 'minecraft:red_concrete': 0x8e2121, 'minecraft:black_concrete': 0x080a0f };
    const pool = Object.entries(rgbs).map(([id, rgb]) => ({ id, rgb }));
    const worn = wornFrom('minecraft:stone_bricks', pool, id => rgbs[id]);
    expect(['minecraft:cracked_stone_bricks', 'minecraft:mossy_stone_bricks']).toContain(worn);
    expect(wornFrom('minecraft:stone_bricks', pool.filter(p => p.id.includes('concrete')), id => rgbs[id])).toBeNull();
    expect(wornFrom('minecraft:stone_bricks', [{ id: 'minecraft:stone_bricks', rgb: 0x7a797a }], id => rgbs[id])).toBeNull();
  });
  it('family bonus and material words follow PaletteSuggester', () => {
    expect([...materialTokens('minecraft:cracked_stone_bricks')]).toEqual(['stone']);
    expect([...materialTokens('chipped:mossy_stone_bricks_3')]).toEqual(['stone']);
    expect([...materialTokens('create:cut_andesite_bricks')]).toEqual(['andesite']);
    expect(familyBonus('minecraft:stone_bricks', 'minecraft:cracked_stone_bricks')).toBe(4);
    expect(familyBonus('create:cut_andesite_bricks', 'create:andesite_casing')).toBe(6);
    expect(familyBonus('minecraft:stone', 'minecraft:stone')).toBe(0);
    expect(familyBonus(null, 'minecraft:stone')).toBe(0);
  });
});

describe('Java size limits', () => {
  it('floors keep any size 5..81, even or odd', () => {
    const w = (n: number): number => generateFloor({ ...base, style: 'MANDALA', width: n, depth: 9 }).width;
    expect([3, 4, 5, 6, 12, 80, 81, 82, 1000].map(w)).toEqual([5, 5, 5, 6, 12, 80, 81, 81, 81]);
  });
  it('wall bays are 5..35 wide, any parity, 7..35 high', () => {
    const cfg = { style: 'MEDIEVAL_BAY', width: 0, height: 0, openWindow: true, battlements: false, seed: 1, bays: 1, doorway: false, depthLayers: 1 } as const;
    expect([4, 5, 8, 35, 36].map(width => generateWall({ ...cfg, width, height: 12 }).width)).toEqual([5, 5, 8, 35, 35]);
    expect([3, 7, 8, 35, 99].map(height => generateWall({ ...cfg, width: 9, height }).height)).toEqual([7, 7, 8, 35, 35]);
    expect(generateWall({ ...cfg, width: 8, height: 12, bays: 3 }).width).toBe(22); // (8 - 1) * 3 + 1
  });
  it('ceilings are 5..81 any parity', () => {
    const d = (n: number): number => generateCeiling({ style: 'DOME', width: n, depth: 6, complexity: 3, depthLayers: 2, seed: 1, border: true }).width;
    expect([4, 5, 10, 61, 62, 81, 82].map(d)).toEqual([5, 5, 10, 61, 62, 81, 81]);
  });
  it('web-only styles keep their own limit (129)', () => {
    expect(generateFloor({ ...base, style: 'CHEVRON', width: 200, depth: 4 }).width).toBe(129);
    expect(generateFloor({ ...base, style: 'CHEVRON', width: 200, depth: 4 }).height).toBe(5);
  });
});

describe('designer model with composed floors', () => {
  it('switching to Composed Room starts from the defaults and edits the layers with undo', () => {
    const m = new DesignerModel();
    m.setStyle('COMPOSED');
    expect(m.cfgs.floor.style).toBe('COMPOSED');
    expect(m.cfgs.floor.composer).toEqual(defaultComposer());
    expect([m.design.width, m.design.height]).toEqual([25, 25]);
    const before = m.design.slots.slice();
    m.setComposer({ field: 'HERRINGBONE', frame: 'RUNNER' });
    expect(m.cfgs.floor.composer).toMatchObject({ field: 'HERRINGBONE', frame: 'RUNNER', focal: 'MEDALLION', hiddenLighting: true });
    expect(m.design.slots).not.toEqual(before);
    m.setComposer({ focal: 'NONE', hiddenLighting: false });
    expect(m.cfgs.floor.composer).toMatchObject({ focal: 'NONE', hiddenLighting: false });
    expect(m.undo()).toBe(true);
    expect(m.cfgs.floor.composer).toMatchObject({ focal: 'MEDALLION', hiddenLighting: true });
    expect(m.undo()).toBe(true);
    expect(m.design.slots).toEqual(before);
  });
  it('counts the worn cells apart from the five slots', () => {
    const m = new DesignerModel();
    m.setStyle('COMPOSED');
    const counts = m.slotCounts();
    expect(counts).toHaveLength(7);
    expect(counts[6]).toBe(count(m.design.slots, WEAR));
    expect(counts[6]).toBeGreaterThan(0);
    expect(counts.reduce((a, b) => a + b, 0)).toBe(m.design.slots.length);
  });
  it('exports a composed floor and keeps painting on worn cells', () => {
    const m = new DesignerModel();
    m.setStyle('COMPOSED');
    const at = m.design.slots.indexOf(WEAR);
    m.dab(at % m.design.width, Math.floor(at / m.design.width), 4, 1, 'none');
    expect(m.design.slots[at]).toBe(4);
    expect(m.grid().voxels.length).toBeGreaterThan(0);
    const flood = m.fill(0, 0, 2, 'none');
    expect(flood).toBeGreaterThan(0);
  });
  it('round-trips the layers through the saved state and loads documents saved before Composed Room existed', () => {
    const m = new DesignerModel();
    m.setStyle('COMPOSED');
    m.setComposer({ field: 'OCTAGON_DOT', frame: 'GREEK_KEY', focal: 'COMPASS', hiddenLighting: false });
    const saved = JSON.parse(JSON.stringify(m.saveState())) as unknown;
    const again = new DesignerModel(saved);
    expect(again.cfgs.floor.style).toBe('COMPOSED');
    expect(again.cfgs.floor.composer).toEqual(composerOf(m.cfgs.floor));
    expect(again.design.slots).toEqual(m.design.slots);
    // an old document: no composer, a style from before, sizes the old limits would have rounded
    const old = { v: 1, tab: 'floor', cfgs: { floor: { style: 'PARQUET', outline: 'SQUARE', width: 16, depth: 12, symmetry: 8, complexity: 3, seed: 5, border: true, relief: false } },
      slotBlocks: blocks, theme: null, locked: [false, false, false, false, false] };
    const loaded = new DesignerModel(old);
    expect(loaded.cfgs.floor.composer).toBeUndefined();
    expect([loaded.design.width, loaded.design.height]).toEqual([16, 12]);
    // a hand-damaged composer never breaks loading
    const bad = new DesignerModel({ ...old, cfgs: { floor: { ...old.cfgs.floor, style: 'COMPOSED', composer: { field: 'LAVA', frame: 7, hiddenLighting: 'x' } } } });
    expect(bad.cfgs.floor.composer).toEqual({ field: 'PLAIN', frame: 'NONE', focal: 'NONE', hiddenLighting: true, lightSpacing: 0 });
    expect(loadComposer(null)).toBeNull();
    expect(loadComposer('x')).toBeNull();
  });
});

describe('composed floors in rooms', () => {
  it('builds at the exact room size and gives worn cells a block of their own', () => {
    setBlocks([block('minecraft:stone', [125, 125, 125]), block('minecraft:cracked_stone_bricks', [118, 118, 118]), block('minecraft:mossy_cobblestone', [100, 118, 100]),
      block('minecraft:cobblestone', [127, 127, 127])]);
    const spec = plainSpec({ width: 21, depth: 17 });
    spec.floor = { ...spec.floor, style: 'COMPOSED', width: 31, depth: 31, composer: weathered };
    const { grid } = composeRoom(spec);
    const lastY = grid.origin[1] + grid.size[1];
    expect(lastY).toBeGreaterThan(0);
    const worn = wornBlockFor('minecraft:stone');
    expect(worn).not.toBe('minecraft:stone');
    expect(grid.palette).toContain(worn);
    // every floor cell of the 21 x 17 interior is a block
    const floorY = 0 - grid.origin[1];
    let solid = 0;
    for (let z = 0; z < 17; z++) for (let x = 0; x < 21; x++) {
      const i = (x - grid.origin[0]) + grid.size[0] * ((z - grid.origin[2]) + grid.size[2] * floorY);
      solid += Number(grid.voxels[i] !== 0);
    }
    expect(solid).toBe(21 * 17);
  });
  it('a room without worn cells adds no extra block', () => {
    const spec = plainSpec();
    spec.floor = { ...spec.floor, style: 'COMPOSED', composer: { ...weathered, field: 'PLAIN' } };
    const { grid } = composeRoom(spec);
    expect(grid.palette.length).toBeLessThanOrEqual(6);
  });
});
