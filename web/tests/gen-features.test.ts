import { describe, expect, it } from 'vitest';
import { centeredOffset, defaultParams, generate, normalize, specs } from '../src/gen';
import { MAIN } from '../src/gen/types';
import type { GenResult, Operation, Part, ShapeParams } from '../src/gen/types';

function make(type: string, size: number, values: Record<string, number> = {}, extra: Partial<ShapeParams> = {}): ShapeParams {
  return normalize({ ...defaultParams(type), size, values: { ...defaultParams(type).values, ...values }, ...extra });
}

function part(shape: ShapeParams, operation: Operation, x = 0, y = 0, z = 0, repeat = 1): Part {
  return { shape, operation, x, y, z, block: '', repeat, camo: '' };
}

const keyOf = (r: GenResult): Set<string> => {
  const s = new Set<string>();
  for (let i = 0; i < r.cells.length; i += 3) s.add(`${r.cells[i]},${r.cells[i + 1]},${r.cells[i + 2]}`);
  return s;
};

function sortedYZX(r: GenResult): boolean {
  const c = r.cells;
  for (let i = 3; i < c.length; i += 3) {
    const a = [c[i - 2], c[i - 1], c[i - 3]], b = [c[i + 1], c[i + 2], c[i]];
    for (let k = 0; k < 3; k++) {
      if (a[k] < b[k]) break;
      if (a[k] > b[k]) return false;
    }
  }
  return true;
}

describe('params', () => {
  it('has all 34 shape specs and defaults generate (except schematic)', () => {
    expect(specs.length).toBe(34);
    for (const s of specs) {
      if (s.name === 'SCHEMATIC') continue;
      const r = generate(defaultParams(s.name));
      expect(r.cells.length % 3).toBe(0);
      expect(r.labels.length).toBe(r.cells.length / 3);
      expect(r.cells.length, s.name).toBeGreaterThan(0);
      expect(sortedYZX(r), s.name).toBe(true);
    }
  });

  it('normalize clamps', () => {
    const p = normalize({ ...defaultParams('BOX'), size: 9999, values: { rotate_x: 12345 } });
    expect(p.size).toBe(256);
    expect(p.values.rotate_x).toBeLessThanOrEqual(360);
  });

  it('SCHEMATIC uses the schematics callback', () => {
    const p = normalize({ ...defaultParams('BOX'), type: 'SCHEMATIC', schematic: 'x' });
    const r = generate(p, { schematics: () => Int32Array.from([0, 0, 0, 1, 0, 0, 1, 1, 0]) });
    expect(r.cells.length).toBe(9);
  });
});

describe('parts', () => {
  const a = make('BOX', 3), b = make('BOX', 3);
  const base = keyOf(generate(a));

  it('UNITE offset', () => {
    const r = generate({ ...a, parts: [part(b, 'UNITE', 10, 0, 0)] });
    const s = keyOf(r);
    expect(s.size).toBe(base.size * 2);
    expect(new Set(r.labels)).toEqual(new Set([MAIN, 0]));
  });

  it('SUBTRACT same shape empties', () => {
    expect(generate({ ...a, parts: [part(b, 'SUBTRACT')] }).cells.length).toBe(0);
  });

  it('INTERSECT same shape keeps all', () => {
    expect(keyOf(generate({ ...a, parts: [part(b, 'INTERSECT')] }))).toEqual(base);
  });

  it('EXCLUDE same shape empties; offset adds', () => {
    expect(generate({ ...a, parts: [part(b, 'EXCLUDE')] }).cells.length).toBe(0);
    expect(keyOf(generate({ ...a, parts: [part(b, 'EXCLUDE', 20, 0, 0)] })).size).toBe(base.size * 2);
  });

  it('repeatAround makes copies', () => {
    const r = generate({ ...a, parts: [part(b, 'UNITE', 12, 0, 0, 4)] });
    expect(keyOf(r).size).toBeGreaterThan(base.size);
    expect(sortedYZX(r)).toBe(true);
  });

  it('centeredOffset centers part in main', () => {
    const big = make('BOX', 9), small = make('BOX', 3);
    const p = { ...big, parts: [part(small, 'UNITE')] };
    const off = centeredOffset(p, 0);
    expect(off).not.toBeNull();
    expect(centeredOffset(p, 5)).toBeNull();
  });
});

describe('transforms', () => {
  it('rotate_y 90 on a sphere is identity set', () => {
    const a = keyOf(generate(make('SPHERE', 5)));
    const b = keyOf(generate(make('SPHERE', 5, { rotate_y: 90 })));
    expect(b).toEqual(a);
  });

  it('rotate 45 yields something non-empty and sorted', () => {
    const r = generate(make('BOX', 5, { rotate_y: 45 }));
    expect(r.cells.length).toBeGreaterThan(0);
    expect(sortedYZX(r)).toBe(true);
  });

  it('maxAxis clips', () => {
    const r = generate(make('BOX', 20), { maxAxis: 5 });
    let lo = 1e9, hi = -1e9;
    for (let i = 0; i < r.cells.length; i += 3) { lo = Math.min(lo, r.cells[i]); hi = Math.max(hi, r.cells[i]); }
    expect(hi - lo + 1).toBeLessThanOrEqual(5);
  });

  it('modifiers change output deterministically', () => {
    const p = make('SPHERE', 8, { noise: 30, seed: 7, twist: 40, taper: 20 });
    const a = generate(p), b = generate(p);
    expect(Array.from(a.cells)).toEqual(Array.from(b.cells));
    expect(a.cells.length).toBeGreaterThan(0);
  });
});

describe('PATH sizing', () => {
  it('places copies along the path', () => {
    const p = make('BOX', 2, { path_spacing: 6 }, { sizing: 'PATH', path: Int32Array.from([0, 0, 30]) });
    const r = generate(p);
    let zmax = -1e9;
    for (let i = 0; i < r.cells.length; i += 3) zmax = Math.max(zmax, r.cells[i + 2]);
    expect(zmax).toBeGreaterThanOrEqual(30);
    expect(r.cells.length).toBeGreaterThan(generate(make('BOX', 2)).cells.length);
    expect(sortedYZX(r)).toBe(true);
  });
});

describe('perf', () => {
  it('sphere 128 under a second', () => {
    const p = make('SPHERE', 128);
    const t0 = performance.now();
    const r = generate(p);
    const ms = performance.now() - t0;
    console.log(`sphere r=128: ${r.cells.length / 3} cells in ${ms.toFixed(0)} ms`);
    expect(r.cells.length).toBeGreaterThan(1_000_000);
    expect(ms).toBeLessThan(1000);
  });

  it('hollow sphere 96 under a second', () => {
    const p = make('SPHERE', 96, {}, { hollow: true });
    const t0 = performance.now();
    const r = generate(p);
    const ms = performance.now() - t0;
    console.log(`hollow sphere r=96: ${r.cells.length / 3} cells in ${ms.toFixed(0)} ms`);
    expect(ms).toBeLessThan(1000);
  });
});
