import { describe, expect, it } from 'vitest';
import {
  MIN_DIFFERENCE,
  SUGGEST_MODES,
  distance,
  lab,
  packBlockPos,
  patternIndex,
  suggest,
  valueNoise,
  type SuggestMode,
  type Swatch,
} from '../src/palette/index.js';
import { latticeHash, mixFloorMod, mixUnitDouble } from '../src/palette/pattern.js';

// Port of common/src/test/java/io/github/watdafawx/shapewright/palette/PaletteTest.java

const BLOCKS: readonly Swatch[] = [
  { id: 'cobblestone', rgb: 0x7f7f7f },
  { id: 'modded_cobblestone', rgb: 0x7f7f80 },
  { id: 'stone', rgb: 0x7f7f7f + 0x010101 },
  { id: 'stone_bricks', rgb: 0x7a7a7a },
  { id: 'smooth_stone', rgb: 0x9e9e9e },
  { id: 'andesite', rgb: 0x888889 },
  { id: 'deepslate', rgb: 0x505053 },
  { id: 'blackstone', rgb: 0x2a2429 },
  { id: 'calcite', rgb: 0xdfe0dc },
  { id: 'red_wool', rgb: 0xa12722 },
  { id: 'orange_wool', rgb: 0xf07613 },
  { id: 'yellow_wool', rgb: 0xf8c527 },
  { id: 'lime_wool', rgb: 0x70b919 },
  { id: 'green_wool', rgb: 0x546d1b },
  { id: 'cyan_wool', rgb: 0x158991 },
  { id: 'blue_wool', rgb: 0x35399d },
  { id: 'purple_wool', rgb: 0x792aac },
  { id: 'terracotta', rgb: 0x985e43 },
  { id: 'red_terracotta', rgb: 0x8f3d2e },
  { id: 'brown_terracotta', rgb: 0x4d3323 },
  { id: 'orange_terracotta', rgb: 0xa15325 },
  { id: 'white_terracotta', rgb: 0xd1b2a1 },
];

function get(id: string): Swatch {
  const found = BLOCKS.find((s) => s.id === id);
  if (!found) throw new Error(`Missing swatch ${id}`);
  return found;
}

function suggestOne(mode: SuggestMode, first: string, count: number): Swatch[] {
  return suggest(mode, [get(first)], BLOCKS, count, 0);
}

// BigInt reference matching Java PalettePattern.mix(long) verbatim
function refMix64(v: bigint): bigint {
  let x = BigInt.asUintN(64, v + 0x9e3779b97f4a7c15n);
  x = BigInt.asUintN(64, (x ^ (x >> 30n)) * 0xbf58476d1ce4e5b9n);
  x = BigInt.asUintN(64, (x ^ (x >> 27n)) * 0x94d049bb133111ebn);
  return BigInt.asIntN(64, x ^ (x >> 31n));
}

function refFloorMod(a: bigint, b: bigint): number {
  let r = a % b;
  if (r < 0n) r += b;
  return Number(r);
}

describe('PaletteTest (Java port)', () => {
  it.each(SUGGEST_MODES)('noRepeatsAndNoLookalikes (%s)', (mode) => {
    for (const seed of [0, 1, 2, 3]) {
      const out = suggest(mode, [get('terracotta'), get('blue_wool')], BLOCKS, 5, seed);
      expect(out.length).toBeGreaterThan(0);
      expect(new Set(out.map((s) => s.id)).size).toBe(out.length);
      for (let i = 0; i < out.length; i++) {
        for (let j = i + 1; j < out.length; j++) {
          const d = distance(lab(out[i].rgb), lab(out[j].rgb));
          expect(d).toBeGreaterThanOrEqual(MIN_DIFFERENCE);
        }
      }
    }
  });

  it('similarToStoneIsGreyWithoutCopies', () => {
    const out = suggestOne('SIMILAR', 'cobblestone', 4);
    expect(out[0].id).toBe('cobblestone');
    for (const s of out) {
      expect(s.id).not.toContain('wool');
    }
    expect(out.some((s) => s.id === 'modded_cobblestone' || s.id === 'stone')).toBe(false);
  });

  it('shadesStayInTheHueFamilyAndGoDarkToLight', () => {
    const out = suggestOne('SHADES', 'terracotta', 4);
    expect(out.length).toBeGreaterThanOrEqual(3);
    for (const s of out) {
      expect(s.id.includes('terracotta') || s.id.includes('orange')).toBe(true);
    }
    for (let i = 1; i < out.length; i++) {
      expect(lab(out[i - 1].rgb)[0]).toBeLessThanOrEqual(lab(out[i].rgb)[0]);
    }
  });

  it('blendKeepsEnds', () => {
    const out = suggest('BLEND', [get('yellow_wool'), get('red_wool')], BLOCKS, 4, 0);
    expect(out[0].id).toBe('yellow_wool');
    expect(out[out.length - 1].id).toBe('red_wool');
    expect(out.some((s) => s.id === 'orange_wool')).toBe(true);
  });

  it('rerollChangesThePickButSeedZeroIsStable', () => {
    expect(suggestOne('SIMILAR', 'terracotta', 5)).toEqual(suggestOne('SIMILAR', 'terracotta', 5));
    const variants = new Set<string>();
    for (let seed = 1; seed <= 12; seed++) {
      const pick = suggest('SIMILAR', [get('terracotta')], BLOCKS, 5, seed);
      variants.add(pick.map((s) => s.id).join(','));
    }
    expect(variants.size).toBeGreaterThan(1);
  });

  it('complementReachesTheOppositeHue', () => {
    const out = suggestOne('COMPLEMENT', 'orange_wool', 3);
    expect(out.some((s) => s.id === 'blue_wool' || s.id === 'cyan_wool')).toBe(true);
  });

  it('noiseMakesPatchesUsingEveryBlock', () => {
    const seen = new Set<number>();
    let sameAsNeighbor = 0;
    let total = 0;
    for (let x = 0; x < 40; x++) {
      for (let z = 0; z < 40; z++) {
        const here = patternIndex('NOISE', 3, 2, x, 0, z, 0, 0, 0n);
        seen.add(here);
        if (x > 0) {
          total++;
          if (here === patternIndex('NOISE', 3, 2, x - 1, 0, z, 0, 0, 0n)) sameAsNeighbor++;
        }
      }
    }
    expect(seen).toEqual(new Set([0, 1, 2]));
    expect(sameAsNeighbor).toBeGreaterThan(total * 0.7);
  });

  it('noisyGradientGoesBottomToTop', () => {
    let lowFirst = 0;
    let highLast = 0;
    for (let x = 0; x < 50; x++) {
      if (patternIndex('NOISY_GRADIENT', 4, 1, x, 0, 0, 0, 19, 0n) === 0) lowFirst++;
      if (patternIndex('NOISY_GRADIENT', 4, 1, x, 19, 0, 0, 19, 0n) === 3) highLast++;
    }
    expect(lowFirst).toBeGreaterThan(40);
    expect(highLast).toBeGreaterThan(40);
  });

  it('patterns', () => {
    expect(patternIndex('CHECKER', 2, 1, 0, 0, 0, 0, 0, 0n)).toBe(0);
    expect(patternIndex('CHECKER', 2, 1, 1, 0, 0, 0, 0, 0n)).toBe(1);
    expect(patternIndex('CHECKER', 2, 2, 2, 0, 0, 0, 0, 0n)).toBe(1);
    expect(patternIndex('LAYERS', 3, 1, 5, 2, 7, 0, 0, 0n)).toBe(2);
    expect(patternIndex('LAYERS', 3, 1, 0, -3, 0, 0, 0, 0n)).toBe(0);
    expect(patternIndex('GRADIENT', 3, 1, 0, 0, 0, 0, 8, 0n)).toBe(0);
    expect(patternIndex('GRADIENT', 3, 1, 0, 8, 0, 0, 8, 0n)).toBe(2);
    expect(patternIndex('RINGS', 3, 2, 3, 0, 0, 0, 0, 0n)).toBe(1);

    const seen = new Set<number>();
    for (let p = 0; p < 200; p++) {
      seen.add(patternIndex('RANDOM', 4, 1, 0, 0, 0, 0, 0, BigInt(p) * 7919n));
    }
    expect(seen).toEqual(new Set([0, 1, 2, 3]));
  });

  it('32-bit-limb SplitMix64 matches exact 64-bit BigInt Java math', () => {
    const coords: [number, number, number][] = [
      [0, 0, 0],
      [1, 2, 3],
      [-1, -1, -1],
      [-512, 64, 1024],
      [12345, -200, -67890],
      [-100000, 319, 100000],
    ];
    for (const [x, y, z] of coords) {
      const packed = packBlockPos(x, y, z);
      const u = BigInt.asUintN(64, packed);
      const hi = Number(u >> 32n) >>> 0;
      const lo = Number(u & 0xffffffffn) >>> 0;
      const expectedMixed = refMix64(packed);
      for (const count of [2, 3, 4, 5, 7, 13, 16]) {
        expect(mixFloorMod(hi, lo, count)).toBe(refFloorMod(expectedMixed, BigInt(count)));
      }
      const expectedDouble = Number(BigInt.asUintN(64, expectedMixed) >> 11n) / 9007199254740992;
      expect(mixUnitDouble(hi, lo)).toBe(expectedDouble);

      // Lattice hash match for negative and positive lattice coordinates
      const expectedLatRaw =
        BigInt.asIntN(64, BigInt(x) * 73856093n) ^
        BigInt.asIntN(64, BigInt(y) * 19349663n) ^
        BigInt.asIntN(64, BigInt(z) * 83492791n);
      const expectedLat = Number(BigInt.asUintN(64, refMix64(expectedLatRaw)) >> 11n) / 9007199254740992;
      expect(latticeHash(x, y, z)).toBe(expectedLat);
    }

    // Sanity check valueNoise stays in [0, 1)
    for (let x = -5; x <= 5; x++) {
      for (let y = -2; y <= 2; y++) {
        const v = valueNoise(x, y, x * 2, 3.0);
        expect(v).toBeGreaterThanOrEqual(0);
        expect(v).toBeLessThan(1);
      }
    }
  });
});
