// mutate / variants / hashDesigned.
import { describe, expect, it } from 'vitest';
import { configKind, defaultConfig, generateAny, hashDesigned, mutate, stylesOf, variants } from '../src/designers';
import type { CeilingConfig, DesignerConfig, FloorConfig, WallConfig } from '../src/designers';

const kinds = ['floor', 'wall', 'ceiling'] as const;
const sizeOf = (c: DesignerConfig): [number, number] => ('height' in c && 'bays' in c ? [c.width, c.height] : [(c as FloorConfig).width, (c as FloorConfig).depth]);

function valid(c: DesignerConfig): void {
  expect(Number.isInteger(c.seed) && c.seed >= 0 && c.seed < 100000).toBe(true);
  const k = configKind(c);
  if (k === 'floor') { const f = c as FloorConfig; expect(f.complexity).toBeGreaterThanOrEqual(1); expect(f.complexity).toBeLessThanOrEqual(5); expect(f.symmetry).toBeGreaterThanOrEqual(4); expect(f.symmetry).toBeLessThanOrEqual(12); }
  if (k === 'wall') { const w = c as WallConfig; expect(w.depthLayers).toBeGreaterThanOrEqual(1); expect(w.depthLayers).toBeLessThanOrEqual(3); expect(w.bays).toBeGreaterThanOrEqual(1); expect(w.bays).toBeLessThanOrEqual(5); }
  if (k === 'ceiling') { const x = c as CeilingConfig; expect(x.complexity).toBeGreaterThanOrEqual(1); expect(x.complexity).toBeLessThanOrEqual(5); expect(x.depthLayers).toBeGreaterThanOrEqual(1); expect(x.depthLayers).toBeLessThanOrEqual(3); }
}

describe('hashDesigned', () => {
  it('is stable, 16 hex, and sensitive to every part', () => {
    const d = generateAny(defaultConfig('floor', 'CHEVRON'));
    const h = hashDesigned(d);
    expect(h).toMatch(/^[0-9a-f]{16}$/);
    expect(hashDesigned(generateAny(defaultConfig('floor', 'CHEVRON')))).toBe(h);
    const s = { ...d, slots: Int8Array.from(d.slots) }; s.slots[7] = (s.slots[7] + 1) % 5;
    expect(hashDesigned(s)).not.toBe(h);
    expect(hashDesigned({ ...d, relief: new Uint8Array(d.slots.length).fill(1) })).not.toBe(hashDesigned({ ...d, relief: null }));
    expect(hashDesigned({ ...d, kind: 'ceiling' })).not.toBe(h);
  });
});

describe('mutate', () => {
  for (const kind of kinds) it(`${kind}: valid, deterministic, keeps style and size, moves the seed`, () => {
    for (const style of stylesOf(kind)) {
      const base = defaultConfig(kind, style as never);
      for (const strength of [0.05, 0.4, 1]) for (const seed of [0, 1, 99, 123456]) {
        const m = mutate(base, strength, seed), m2 = mutate(base, strength, seed);
        expect(m).toEqual(m2);
        expect(m.style).toBe(base.style);
        expect(sizeOf(m)).toEqual(sizeOf(base));
        expect(m.seed).not.toBe(base.seed);
        valid(m);
        expect(generateAny(m).width).toBeGreaterThan(0);
      }
    }
  });
  it('strength 0 returns an equal copy; non-finite strength throws; input untouched', () => {
    const base = defaultConfig('wall', 'GOTHIC_ARCH'), snap = { ...base };
    const z = mutate(base, 0, 5);
    expect(z).toEqual(base); expect(z).not.toBe(base);
    expect(() => mutate(base, NaN)).toThrow();
    mutate(base, 1, 3);
    expect(base).toEqual(snap);
  });
  it('low strength stays close: complexity differs by at most one', () => {
    const base = defaultConfig('floor', 'MANDALA');
    for (let s = 0; s < 50; s++) expect(Math.abs(mutate(base, 0.5, s).complexity - base.complexity)).toBeLessThanOrEqual(1);
  });
  it('accepts bigint seeds', () => {
    expect(mutate(defaultConfig('ceiling'), 0.5, 12345678901234567890n).seed).toBeLessThan(100000);
  });
});

describe('variants', () => {
  for (const kind of kinds) it(`${kind}: n distinct outputs for every style, none equal to the original`, () => {
    for (const style of stylesOf(kind)) {
      const base = defaultConfig(kind, style as never), n = 5; // SKYLIGHT ignores seed: only 5 other outputs exist
      const vs = variants(base, n, 3);
      if (vs.length !== n) throw new Error(`${style}: only ${vs.length} of ${n}`);
      const hs = vs.map(v => hashDesigned(generateAny(v)));
      expect(new Set(hs).size).toBe(n);
      expect(hs).not.toContain(hashDesigned(generateAny(base)));
      for (const v of vs) { valid(v); expect(v.style).toBe(base.style); expect(sizeOf(v)).toEqual(sizeOf(base)); }
      expect(variants(base, n, 3)).toEqual(vs);
    }
  });
  it('n = 0 is empty, bad n throws', () => {
    expect(variants(defaultConfig('floor'), 0)).toEqual([]);
    expect(() => variants(defaultConfig('floor'), -1)).toThrow();
    expect(() => variants(defaultConfig('floor'), 1.5)).toThrow();
  });
});
