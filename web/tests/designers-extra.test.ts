// Property tests for the web-only designer styles (no Java reference exists for them).
import { describe, expect, it } from 'vitest';
import {
  defaultConfig, extraStylesOf, floorOutlines, generateAny, generateCeiling, generateFloor, generateWall, hashDesigned,
  isSymmetricStyle, signedRelief, stylesOf,
} from '../src/designers';
import type { CeilingConfig, Designed, FloorConfig, FloorOutline, WallConfig } from '../src/designers';

const SIZES: [number, number][] = [[5, 5], [5, 9], [6, 6], [7, 13], [10, 11], [16, 9], [11, 11], [31, 31], [32, 17], [64, 64], [129, 129], [129, 5], [5, 129]];
const SEEDS = [0, 1, 7, 12345, -3];
const at = (d: Designed, x: number, y: number): number => d.slots[y * d.width + x];
const relAt = (d: Designed, x: number, y: number): number => signedRelief(d.relief![y * d.width + x]);

function mirrorsX(d: Designed): boolean {
  for (let y = 0; y < d.height; y++) for (let x = 0; x < d.width >> 1; x++) {
    if (at(d, x, y) !== at(d, d.width - 1 - x, y)) return false;
    if (d.relief && d.relief[y * d.width + x] !== d.relief[y * d.width + d.width - 1 - x]) return false;
  }
  return true;
}
function mirrorsZ(d: Designed): boolean {
  for (let y = 0; y < d.height >> 1; y++) for (let x = 0; x < d.width; x++) {
    if (at(d, x, y) !== at(d, x, d.height - 1 - y)) return false;
    if (d.relief && d.relief[y * d.width + x] !== d.relief[(d.height - 1 - y) * d.width + x]) return false;
  }
  return true;
}
const distinct = (d: Designed): number => new Set(Array.from(d.slots).filter(v => v >= 0)).size;
function checkBasics(d: Designed, w: number, h: number, layers: number): void {
  expect([d.width, d.height]).toEqual([w, h]);
  expect(d.slots).toHaveLength(w * h);
  for (const v of d.slots) { if (v < -1 || v > 4) throw new Error(`slot ${v} out of range`); }
  expect(d.relief).not.toBeNull();
  const max = Math.max(0, layers - 1);
  for (let i = 0; i < d.slots.length; i++) {
    const r = signedRelief(d.relief![i]);
    if (Math.abs(r) > max) throw new Error(`relief ${r} exceeds ${max} at ${i}`);
  }
}

describe('web-only floor styles', () => {
  const outlines: FloorOutline[] = ['SQUARE', 'CIRCLE', 'SCALLOPED', 'QUATREFOIL', 'OCTAGON'];
  for (const style of extraStylesOf('floor')) describe(style, () => {
    it('is valid, deterministic and mirror symmetric at every size, seed and outline', () => {
      for (const [w, h] of SIZES) for (const seed of SEEDS) for (const complexity of [1, 3, 5]) {
        const outline = outlines[(seed + w) & 3 ? Math.abs(seed + w + h) % outlines.length : 0];
        const cfg: FloorConfig = { style, outline, width: w, depth: h, symmetry: [4, 5, 8, 12][Math.abs(seed) % 4], complexity, seed, border: seed !== 7, relief: seed === 1 };
        const a = generateFloor(cfg), b = generateFloor(cfg);
        checkBasics(a, w, h, cfg.relief ? 2 : 1);
        expect(hashDesigned(a)).toBe(hashDesigned(b));
        expect(mirrorsX(a)).toBe(true); expect(mirrorsZ(a)).toBe(true);
      }
    });
    it('uses at least three slots at complexity 5', () => {
      for (const [w, h] of SIZES.filter(([a, b]) => Math.min(a, b) >= 7)) {
        const d = generateFloor({ style, outline: 'SQUARE', width: w, depth: h, symmetry: 8, complexity: 5, seed: 3, border: true });
        if (distinct(d) < 3) throw new Error(`${style} ${w}x${h} uses ${distinct(d)} slots`);
      }
    });
    it('honours every outline without throwing', () => {
      for (const outline of floorOutlines) {
        const d = generateFloor({ style, outline, width: 25, depth: 19, symmetry: 7, complexity: 4, seed: 9, border: true });
        expect(mirrorsX(d) && mirrorsZ(d)).toBe(true);
        expect(d.slots.some(v => v === -1)).toBe(outline !== 'SQUARE');
      }
    });
    it('reacts to the config (complexity or seed or symmetry changes the output)', () => {
      const base = defaultConfig('floor', style);
      const hashes = new Set([base, { ...base, complexity: 1 }, { ...base, complexity: 5 }, { ...base, seed: 77 }, { ...base, symmetry: 12 }].map(c => hashDesigned(generateFloor(c))));
      expect(hashes.size).toBeGreaterThan(1);
    });
  });
  it('allows rectangular even sizes beyond the Java limits', () => {
    const d = generateFloor({ ...defaultConfig('floor', 'CHEVRON'), width: 100, depth: 36 });
    expect([d.width, d.height]).toEqual([100, 36]);
    expect(generateFloor({ ...defaultConfig('floor', 'CHEVRON'), width: 500, depth: 2 }).width).toBe(129);
  });
});

describe('web-only wall styles', () => {
  for (const style of extraStylesOf('wall')) describe(style, () => {
    it('is valid and deterministic at every size, seed and depth; mirror symmetric when claimed', () => {
      for (const [w, h] of SIZES) for (const seed of SEEDS) for (const depthLayers of [1, 2, 3]) {
        const cfg: WallConfig = { style, width: w, height: h, openWindow: seed !== 7, battlements: seed === 1, bays: 1, doorway: seed === 12345, seed, depthLayers };
        const a = generateWall(cfg), b = generateWall(cfg);
        checkBasics(a, w, h, depthLayers);
        expect(hashDesigned(a)).toBe(hashDesigned(b));
        if (isSymmetricStyle('wall', style)) expect(mirrorsX(a)).toBe(true);
      }
    });
    it('keeps doorway, battlements and multiple bays working (and symmetric)', () => {
      for (const [w, h] of [[15, 15], [16, 20], [31, 12]]) for (const bays of [1, 3, 5]) {
        const d = generateWall({ style, width: w, height: h, openWindow: false, battlements: true, bays, doorway: true, seed: 4, depthLayers: 3 });
        expect(d.width).toBe(bays <= 1 ? w : (w - 1) * bays + 1);
        checkBasics(d, d.width, h, 3);
        if (isSymmetricStyle('wall', style)) expect(mirrorsX(d)).toBe(true);
      }
    });
    it('uses at least three slots at normal sizes', () => {
      for (const [w, h] of SIZES.filter(([a, b]) => a >= 11 && b >= 11)) {
        const d = generateWall({ style, width: w, height: h, openWindow: true, battlements: false, bays: 1, doorway: false, seed: 5, depthLayers: 2 });
        if (distinct(d) < 3) throw new Error(`${style} ${w}x${h} uses ${distinct(d)} slots`);
      }
    });
    it('relief protrudes (PRIMARY) when depthLayers > 1', () => {
      const d = generateWall({ ...defaultConfig('wall', style), depthLayers: 2 });
      expect(Array.from(d.relief!).some(v => signedRelief(v) === 1)).toBe(true);
      expect(Array.from(generateWall({ ...defaultConfig('wall', style), depthLayers: 1 }).relief!).every(v => v === 0)).toBe(true);
    });
  });
  it('RUINED_WALL is seeded: seeds differ, same seed repeats, nothing floats above the broken edge', () => {
    const cfg = defaultConfig('wall', 'RUINED_WALL');
    const hs = new Set([1, 2, 3, 4, 5].map(seed => hashDesigned(generateWall({ ...cfg, seed }))));
    expect(hs.size).toBe(5);
    const d = generateWall(cfg);
    for (let x = 0; x < d.width; x++) {
      let seenSolid = false;
      for (let y = 0; y < d.height - 3; y++) { if (at(d, x, y) !== -1) seenSolid = true; }
      expect(seenSolid).toBe(true);
    }
    expect(isSymmetricStyle('wall', 'RUINED_WALL')).toBe(false);
  });
  it('BRICK_BOND bond type follows the seed (running, flemish, english)', () => {
    const cfg = defaultConfig('wall', 'BRICK_BOND');
    expect(new Set([0, 1, 2].map(seed => hashDesigned(generateWall({ ...cfg, seed })))).size).toBe(3);
  });
});

describe('web-only ceiling styles', () => {
  for (const style of extraStylesOf('ceiling')) describe(style, () => {
    it('is valid, deterministic and mirror symmetric at every size, seed and depth', () => {
      for (const [w, h] of SIZES) for (const seed of SEEDS) for (const depthLayers of [1, 2, 3]) {
        const cfg: CeilingConfig = { style, width: w, depth: h, complexity: [1, 3, 5][Math.abs(seed) % 3], depthLayers, seed, border: seed !== 7 };
        const a = generateCeiling(cfg), b = generateCeiling(cfg);
        checkBasics(a, w, h, depthLayers);
        expect(hashDesigned(a)).toBe(hashDesigned(b));
        expect(mirrorsX(a)).toBe(true); expect(mirrorsZ(a)).toBe(true);
      }
    });
    it('uses at least three slots at complexity 5 and relief grows with depthLayers', () => {
      for (const [w, h] of SIZES.filter(([a, b]) => Math.min(a, b) >= 7)) {
        const d = generateCeiling({ style, width: w, depth: h, complexity: 5, depthLayers: 3, seed: 3, border: true });
        if (distinct(d) < 3) throw new Error(`${style} ${w}x${h} uses ${distinct(d)} slots`);
      }
      const rel = (layers: number): number => Math.max(...Array.from(generateCeiling({ ...defaultConfig('ceiling', style), depthLayers: layers }).relief!, v => Math.abs(signedRelief(v))));
      expect(rel(1)).toBe(0);
      expect(rel(2)).toBeGreaterThanOrEqual(1);
      expect(rel(3)).toBeLessThanOrEqual(2);
      expect(rel(3)).toBeGreaterThanOrEqual(rel(2));
    });
    it('reacts to complexity', () => {
      const base = defaultConfig('ceiling', style);
      expect(new Set([1, 2, 3, 4, 5].map(complexity => hashDesigned(generateCeiling({ ...base, complexity })))).size).toBeGreaterThan(1);
    });
  });
});

describe('defaults and style lists', () => {
  it('Java styles keep their indices; web-only styles are appended', () => {
    expect(stylesOf('floor').slice(0, 14).join()).toBe('PROCEDURAL,MANDALA,FLORAL,SUNBURST,CRESCENT,COMPASS,ORNATE_TILE,MEDALLION,LABYRINTH,ROSE_WINDOW,GRADIENT,HERRINGBONE,PARQUET,RUG_RUNNER');
    expect(stylesOf('wall').slice(0, 6).join()).toBe('RANDOM,MEDIEVAL_BAY,GOTHIC_ARCH,CASTLE_WALL,CLASSICAL,TIMBER_FRAME');
    expect(stylesOf('ceiling').slice(0, 6).join()).toBe('COFFERED,RIBBED_VAULT,DOME,CHANDELIER,TIMBER_BEAMS,SKYLIGHT');
    expect(extraStylesOf('floor')).toHaveLength(6);
    expect(extraStylesOf('wall')).toHaveLength(7);
    expect(extraStylesOf('ceiling')).toHaveLength(7);
  });
  for (const kind of ['floor', 'wall', 'ceiling'] as const) it(`defaultConfig(${kind}, style) generates exactly its own size for every style`, () => {
    for (const style of stylesOf(kind)) {
      const cfg = defaultConfig(kind, style as never);
      const d = generateAny(cfg);
      const [w, h] = kind === 'wall' ? [(cfg as WallConfig).width, (cfg as WallConfig).height] : [(cfg as FloorConfig).width, (cfg as FloorConfig).depth];
      expect([d.kind, d.width, d.height]).toEqual([kind, w, h]);
      expect(distinct(d)).toBeGreaterThanOrEqual(3);
    }
    expect(defaultConfig(kind).style).toBeTruthy();
  });
  it('rejects unknown styles', () => {
    expect(() => defaultConfig('floor', 'NOPE' as never)).toThrow();
    expect(() => generateFloor({ ...defaultConfig('floor'), style: 'NOPE' as never })).toThrow();
  });
});
