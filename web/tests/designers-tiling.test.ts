// tile / fitToSize / cornerPiece / mirrorQuadrant / runner.
import { describe, expect, it } from 'vitest';
import {
  cornerPiece, crop, defaultConfig, fitToSize, generateAny, generateFloor, generateWall, mirrorQuadrant, runner, stylesOf, tile,
} from '../src/designers';
import type { Designed } from '../src/designers';

const at = (d: Designed, x: number, y: number): number => d.slots[y * d.width + x];
// -1 empty, 0..4 the five slots, 5 the worn base of a composed floor
const inRange = (d: Designed): boolean => Array.from(d.slots).every(v => v >= -1 && v <= 5);
const kinds = ['floor', 'wall', 'ceiling'] as const;

describe('tile', () => {
  const base = (kind: (typeof kinds)[number]): Designed => generateAny(defaultConfig(kind, kind === 'floor' ? 'CHEVRON' : kind === 'wall' ? 'BRICK_BOND' : 'WAFFLE_GRID'));
  for (const kind of kinds) it(`${kind}: exact dimensions with and without gap`, () => {
    const d = base(kind);
    for (const [nx, ny, gap] of [[1, 1, 0], [2, 3, 0], [3, 2, 2], [4, 1, 1]]) {
      const t = tile(d, nx, ny, { gap });
      expect([t.width, t.height]).toEqual([nx * d.width + gap * (nx - 1), ny * d.height + gap * (ny - 1)]);
      expect(t.slots).toHaveLength(t.width * t.height);
      expect(inRange(t)).toBe(true);
      expect(t.kind).toBe(kind);
    }
  });
  it('plain tiling repeats, gap slot fills the gap', () => {
    const d = base('floor');
    const t = tile(d, 2, 2, { gap: 3, gapSlot: 4 });
    for (let y = 0; y < d.height; y++) for (let x = 0; x < d.width; x++) {
      expect(at(t, x + d.width + 3, y + d.height + 3)).toBe(at(d, x, y));
    }
    expect(at(t, d.width + 1, 0)).toBe(4);
    expect(at(t, 0, d.height + 2)).toBe(4);
  });
  it('mirrorAlternate joins edges; walls never flip vertically', () => {
    const f = base('floor'), tf = tile(f, 2, 2, { mirrorAlternate: true });
    for (let y = 0; y < f.height; y++) expect(at(tf, f.width - 1, y)).toBe(at(tf, f.width, y));
    for (let x = 0; x < f.width; x++) expect(at(tf, x, f.height - 1)).toBe(at(tf, x, f.height));
    const w = base('wall'), tw = tile(w, 1, 2, { mirrorAlternate: true });
    for (let y = 0; y < w.height; y++) for (let x = 0; x < w.width; x++) expect(at(tw, x, y + w.height)).toBe(at(w, x, y));
  });
  it('rejects bad counts', () => {
    expect(() => tile(base('floor'), 0, 1)).toThrow();
    expect(() => tile(base('floor'), 1.5, 1)).toThrow();
  });
});

describe('fitToSize', () => {
  const targets: [number, number][] = [[5, 5], [7, 9], [16, 16], [20, 31], [33, 12], [64, 64], [100, 37], [129, 129], [11, 129]];
  for (const kind of kinds) it(`${kind}: exact target size for every style`, () => {
    for (const style of stylesOf(kind)) {
      const cfg = defaultConfig(kind, style as never);
      for (const [w, h] of targets) for (const mirror of [true, false]) {
        const d = fitToSize(cfg, w, h, { mirrorAlternate: mirror });
        if ([d.width, d.height].join() !== [w, h].join()) throw new Error(`${kind} ${style} ${w}x${h} -> ${d.width}x${d.height}`);
        if (d.slots.length !== w * h || !inRange(d)) throw new Error(`${style} ${w}x${h} bad slots`);
        if (d.relief && d.relief.length !== w * h) throw new Error(`${style} relief length`);
      }
    }
  });
  it('is deterministic and fills the area (no EMPTY on floors with default outline override)', () => {
    const cfg = defaultConfig('floor', 'MANDALA');
    const a = fitToSize(cfg, 70, 45), b = fitToSize(cfg, 70, 45);
    expect(Array.from(a.slots)).toEqual(Array.from(b.slots));
    expect(a.slots.includes(-1)).toBe(false);
  });
  it('border option draws a frame', () => {
    const d = fitToSize(defaultConfig('ceiling', 'WAFFLE_GRID'), 50, 40, { border: true, borderSlot: 3 });
    for (let x = 0; x < 50; x++) { expect(at(d, x, 0)).toBe(3); expect(at(d, x, 39)).toBe(3); }
  });
  it('rejects bad sizes', () => {
    const cfg = defaultConfig('floor', 'CHEVRON');
    expect(() => fitToSize(cfg, 0, 10)).toThrow();
    expect(() => fitToSize(cfg, 10.5, 10)).toThrow();
  });
});

describe('corners', () => {
  it('cornerPiece crops each corner; four default pieces cover the design', () => {
    const d = generateFloor(defaultConfig('floor', 'GREEK_KEY'));
    const nw = cornerPiece(d, 'NW'), se = cornerPiece(d, 'SE');
    expect([nw.width, nw.height]).toEqual([Math.ceil(d.width / 2), Math.ceil(d.height / 2)]);
    expect(at(nw, 0, 0)).toBe(at(d, 0, 0));
    expect(at(se, se.width - 1, se.height - 1)).toBe(at(d, d.width - 1, d.height - 1));
    expect(at(cornerPiece(d, 'NE'), cornerPiece(d, 'NE').width - 1, 0)).toBe(at(d, d.width - 1, 0));
    expect(at(cornerPiece(d, 'SW'), 0, cornerPiece(d, 'SW').height - 1)).toBe(at(d, 0, d.height - 1));
  });
  it('mirrorQuadrant of a symmetric design reproduces it (odd sizes)', () => {
    for (const style of ['STARBURST_TILE', 'CHECKER_MARBLE', 'GREEK_KEY'] as const) {
      const d = generateFloor({ ...defaultConfig('floor', style), width: 31, depth: 31 });
      const m = mirrorQuadrant(cornerPiece(d, 'NW', { w: 16, h: 16 }));
      expect([m.width, m.height]).toEqual([31, 31]);
      expect(Array.from(m.slots)).toEqual(Array.from(d.slots));
    }
  });
  it('crop validates bounds', () => {
    const d = generateFloor(defaultConfig('floor', 'CHEVRON'));
    expect(() => crop(d, 20, 0, 10, 10)).toThrow();
    expect(() => cornerPiece(d, 'NW', { w: d.width + 1, h: 3 })).toThrow();
  });
});

describe('runner', () => {
  for (const style of ['RUG_RUNNER', 'GREEK_KEY', 'CHEVRON'] as const) it(`${style}: lengths 1..100, exact and symmetric along the length`, () => {
    const d = generateFloor({ ...defaultConfig('floor', style), outline: 'SQUARE' });
    const wide: Designed = { ...d, width: d.height, height: d.width, slots: new Int8Array(d.slots.length), relief: null };
    for (let y = 0; y < d.height; y++) for (let x = 0; x < d.width; x++) wide.slots[x * wide.width + y] = at(d, x, y);
    for (let len = 1; len <= 100; len++) {
      const r = runner(d, len), h = runner(wide, len);
      if (r.height !== len || r.width !== d.width) throw new Error(`${style} tall len ${len} -> ${r.width}x${r.height}`);
      if (d.width !== d.height && (h.width !== len || h.height !== wide.height)) throw new Error(`${style} wide len ${len} -> ${h.width}x${h.height}`);
      if (!inRange(r) || !inRange(h)) throw new Error('slot range');
      for (let y = 0; y < len >> 1; y++) for (let x = 0; x < r.width; x++) {
        if (len > 2 * Math.floor(d.height / 3) && at(r, x, y) !== at(r, x, len - 1 - y)) throw new Error(`${style} len ${len} asymmetric at ${x},${y}`);
      }
    }
  });
  it('wall runner keeps height; rejects length 0', () => {
    const w = generateWall(defaultConfig('wall', 'ART_DECO'));
    expect(runner(w, 70).height).toBe(w.height);
    expect(() => runner(w, 0)).toThrow();
  });
});
