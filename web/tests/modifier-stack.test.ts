import { describe, expect, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { MOD_KINDS, defaultMod, normalizeMods } from '../src/gen/mods';
import type { Modifier, ShapeParams } from '../src/gen/types';
import { paramsFromJson, paramsToJson, paramsToShareCode } from '../src/io/presets';

const withMods = (mods: Modifier[], type = 'BOX', size = 3): ShapeParams => {
  const p = defaultParams(type);
  p.size = size;
  p.mods = mods;
  return p;
};
const extent = (p: ShapeParams, a: number): number => {
  const c = generate(p).cells;
  let lo = Infinity, hi = -Infinity;
  for (let i = a; i < c.length; i += 3) { lo = Math.min(lo, c[i]); hi = Math.max(hi, c[i]); }
  return hi - lo + 1;
};
const count = (p: ShapeParams): number => generate(p).cells.length / 3;
const mod = (kind: Modifier['kind'], v: Record<string, number> = {}): Modifier => ({ ...defaultMod(kind), v: { ...defaultMod(kind).v, ...v } });

describe('modifier stack', () => {
  it('every kind builds something and does not throw', () => {
    for (const kind of MOD_KINDS) {
      const p = withMods([defaultMod(kind)], 'CYLINDER', 5);
      expect(count(p), kind).toBeGreaterThan(0);
    }
  });
  it('no modifiers leaves the shape alone', () => {
    const a = defaultParams('BOX');
    a.size = 3;
    expect(count(withMods([]))).toBe(count(a));
  });
  it('disabled modifiers are skipped', () => {
    const off = { ...mod('array', { count: 4, dx: 10 }), on: false };
    expect(count(withMods([off]))).toBe(count(withMods([])));
  });
  it('array repeats along a line', () => {
    const base = extent(withMods([]), 0);
    expect(extent(withMods([mod('array', { count: 3, dx: 20, dy: 0, dz: 0 })]), 0)).toBe(base + 40);
  });
  it('mirror past the edge doubles the extent', () => {
    const base = extent(withMods([]), 0);
    expect(extent(withMods([mod('mirror', { x: 1, y: 0, z: 0, mode: 0 })]), 0)).toBe(base * 2);
  });
  it('mirror symmetric keeps the extent', () => {
    const base = extent(withMods([]), 0);
    expect(extent(withMods([mod('mirror', { x: 1, y: 0, z: 0, mode: 1 })]), 0)).toBe(base);
  });
  it('radial copies around a ring', () => {
    const one = count(withMods([]));
    expect(count(withMods([mod('radial', { count: 4, radius: 20 })]))).toBe(one * 4);
  });
  it('hollow removes the inside', () => {
    const solid = count(withMods([], 'BOX', 4));
    const shell = count(withMods([mod('hollow', { thickness: 1 })], 'BOX', 4));
    expect(shell).toBeLessThan(solid);
    expect(shell).toBeGreaterThan(0);
  });
  it('stretch scales an axis', () => {
    const base = extent(withMods([], 'BOX', 4), 1);
    expect(extent(withMods([mod('stretch', { x: 1, y: 2, z: 1 })], 'BOX', 4), 1)).toBe(base * 2);
  });
  it('order matters', () => {
    const a = count(withMods([mod('hollow', { thickness: 1 }), mod('array', { count: 2, dx: 20 })], 'BOX', 4));
    const b = count(withMods([mod('array', { count: 2, dx: 20 }), mod('hollow', { thickness: 1 })], 'BOX', 4));
    expect(a).toBe(b); // same here: two far-apart boxes either way
    const c = count(withMods([mod('array', { count: 2, dx: 1 }), mod('hollow', { thickness: 1 })], 'BOX', 4));
    const d = count(withMods([mod('hollow', { thickness: 1 }), mod('array', { count: 2, dx: 1 })], 'BOX', 4));
    expect(c).not.toBe(d);
  });
  it('works on a part too', () => {
    const p = defaultParams('BOX');
    p.size = 2;
    const q = defaultParams('BOX');
    q.size = 2;
    q.mods = [mod('array', { count: 3, dx: 10 })];
    p.parts = [{ shape: q, operation: 'UNITE', x: 20, y: 0, z: 0, block: '', repeat: 1, camo: '' }];
    const plain = defaultParams('BOX');
    plain.size = 2;
    plain.parts = [{ shape: { ...q, mods: undefined }, operation: 'UNITE', x: 20, y: 0, z: 0, block: '', repeat: 1, camo: '' }];
    expect(count(p)).toBeGreaterThan(count(plain));
  });
});

describe('modifier stack storage', () => {
  it('clamps values and drops unknown kinds', () => {
    const list = normalizeMods([{ kind: 'array', on: true, v: { count: 999, dx: 'x' as unknown as number } }, { kind: 'nope' as Modifier['kind'], on: true, v: {} }]);
    expect(list).toHaveLength(1);
    expect(list[0].v.count).toBe(32);
    expect(list[0].v.dx).toBe(6);
  });
  it('limits the stack to 8', () => {
    expect(normalizeMods(Array.from({ length: 12 }, () => defaultMod('smooth')))).toHaveLength(8);
  });
  it('survives json and share code round trips, on parts too', () => {
    const p = withMods([mod('twist', { degrees: 45 }), { ...mod('hollow'), on: false }]);
    const q = defaultParams('SPHERE');
    q.mods = [mod('mirror')];
    p.parts = [{ shape: q, operation: 'UNITE', x: 1, y: 2, z: 3, block: '', repeat: 1, camo: '' }];
    const n = normalize(p);
    const back = paramsFromJson(paramsToJson(n));
    expect(back.mods).toEqual(n.mods);
    expect(back.parts[0].shape.mods).toEqual(n.parts[0].shape.mods);
    expect(paramsFromJson(paramsToShareCode(n)).mods).toEqual(n.mods);
  });
  it('a shape without modifiers saves no mods key', () => {
    expect(paramsToJson(defaultParams('BOX'))).not.toMatch(/mods/);
  });
});

describe('extrude modifier', () => {
  const run = (v: Record<string, number>) => {
    const p = defaultParams('SPHERE');
    p.size = 3;
    p.mods = normalizeMods([{ kind: 'extrude', on: true, v }]);
    return generate(p);
  };
  const height = (r: ReturnType<typeof generate>): number => {
    let lo = Infinity, hi = -Infinity;
    for (let i = 1; i < r.cells.length; i += 3) { lo = Math.min(lo, r.cells[i]); hi = Math.max(hi, r.cells[i]); }
    return hi - lo + 1;
  };
  it('lengthens along the axis', () => {
    const base = run({ length: 1 });
    const long = run({ length: 6, axis: 1 });
    expect(height(long)).toBe(height(base) + 5);
  });
  it('both sides adds twice', () => {
    expect(height(run({ length: 3, side: 2, axis: 1 }))).toBe(height(run({ length: 3, side: 0, axis: 1 })) + 3);
  });
  it('taper shrinks the extruded cross-section', () => {
    expect(run({ length: 8, taper: 1 }).cells.length).toBeLessThan(run({ length: 8, taper: 0 }).cells.length);
  });
});

describe('hidden and mirrored shapes', () => {
  const base = () => {
    const p = defaultParams('SPHERE');
    p.size = 3;
    p.parts = [{ shape: { ...defaultParams('SPHERE'), size: 2 }, operation: 'UNITE', x: 10, y: 0, z: 0, block: '', repeat: 1, camo: '' }];
    return normalize(p);
  };
  it('a hidden part leaves the build', () => {
    const p = base();
    const full = generate(p).cells.length;
    p.parts[0].shape.hidden = true;
    expect(generate(normalize(p)).cells.length).toBeLessThan(full);
  });
  it('a hidden main shape leaves only the parts', () => {
    const p = base();
    p.hidden = true;
    const n = generate(normalize(p)).cells.length;
    p.parts[0].shape.hidden = true;
    expect(generate(normalize(p)).cells.length).toBe(0);
    expect(n).toBeGreaterThan(0);
  });
  it('a mirrored part is joined by its reflection', () => {
    const p = base();
    const one = generate(p).cells.length;
    p.parts[0].shape.mirror = { x: 0 };
    const two = generate(normalize(p)).cells.length;
    expect(two).toBeGreaterThan(one);
  });
  it('survives the preset JSON', () => {
    const p = base();
    p.hidden = true;
    p.parts[0].shape.mirror = { x: 3 };
    p.parts[0].shape.hidden = true;
    const q = paramsFromJson(paramsToJson(normalize(p)));
    expect(q.hidden).toBe(true);
    expect(q.parts[0].shape.mirror).toEqual({ x: 3 });
    expect(q.parts[0].shape.hidden).toBe(true);
  });
});
