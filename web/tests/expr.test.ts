import { readFileSync, existsSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { parse, ParseException, hash01, valueNoise } from '../src/gen/expr';
import { ALL, formatNum, match } from '../src/gen/equationPresets';
import type { ShapeParams } from '../src/gen/types';

const evalAt = (src: string, x = 0, y = 0, z = 0) => parse(src).rhs.eval(x, y, z);

describe('Expr (ported CurveShapesTest)', () => {
  it.each([
    ['1+2*3', 0, 0, 7], ['-3^2', 0, 0, -9], ['2^3^2', 0, 0, 512],
    ['2x', 3, 0, 6], ['xy', 3, 4, 12], ['2sin(x)', 1, 0, 2 * Math.sin(1)],
    ['pi', 0, 0, Math.PI], ['|x|', -5, 0, 5], ['sqrt 9', 0, 0, 3],
    ['2e', 0, 0, 2 * Math.E], ['1e-3', 0, 0, 0.001], ['2^-2', 0, 0, 0.25],
    ['(x)(y)', 3, 4, 12], ['2PI + [3×2] − 4÷2 + x² + y³', 2, 3, 35 + 2 * Math.PI],
    ['sin -pi/2', 0, 0, -Math.sin(Math.PI) / 2], ['atan2(1,0)', 0, 0, Math.PI / 2],
    ['min(7,2,-4,5)+max(1,2,3)', 0, 0, -1], ['mod(-5,3)', 0, 0, 1],
    ['mod(5,-3)', 0, 0, -1], ['round(-1.5)', 0, 0, -1], ['ln(e)+log(100)', 0, 0, 3],
    ['cbrt(-8)+pow(2,3)+sign(-2)', 0, 0, 5],
  ] as const)('%s', (src, x, y, expected) => expect(evalAt(src, x, y)).toBeCloseTo(expected, 14));

  it('splits relations and selects the dependent axis', () => {
    const circle = parse('x^2+y^2=16');
    expect(circle.relation).toBe('=');
    expect(circle.diff.eval(4, 0, 0)).toBe(0);
    expect(circle.diff(5, 0, 0)).toBeGreaterThan(0);
    expect(parse('x+1').diff(2, 3, 0)).toBe(0);
    expect(parse('x+1', true).diff(2, 0, 3)).toBe(0);
    expect(parse('z=x+1', true).rhs(2, 8, 0)).toBe(3);
    for (const relation of ['<', '<=', '≤', '>', '>=', '≥']) {
      expect(parse(`x${relation}2`).relation).toBe(['<', '<=', '≤'].includes(relation) ? '<' : '>');
    }
  });

  it.each([
    ['', 'empty'], ['2 +', 'unexpected end'], ['foo(x)', "unknown 'foo'"],
    ['.', 'bad number'], ['1.2.3', 'bad number'], ['(x', 'missing )'], ['|x', 'missing |'],
    ['x)', "unexpected ')'"], ['x<y<z', "unexpected '<'"], ['sin', 'sin needs a value'],
    ['sin()', "unexpected ')'"], ['sin(1,2)', 'sin has the wrong number of values'],
    ['mod(1)', 'mod has the wrong number of values'], ['noise(1,2,3,4)', 'noise has the wrong number of values'],
    ['x\ty', "unexpected '\t'"], ['x;globalThis', "unexpected ';'"],
  ])('reports Java error for %s', (src, message) => {
    expect(() => parse(src)).toThrowError(ParseException);
    try { parse(src); } catch (error) { expect((error as Error).message).toBe(message); }
  });

  it('preserves undefined values and signed zero', () => {
    expect(evalAt('sqrt(-1)')).toBeNaN();
    expect(evalAt('1/0')).toBe(Infinity);
    expect(evalAt('sign(-0)')).toBe(-0);
    expect(evalAt('round(-0.1)')).toBe(0);
    expect(valueNoise(Infinity, 0, 0)).toBeNaN();
  });

  // Printed by the original Expr.java using javac/java, without changing Java sources.
  it.each([
    [0, 0, 0, 0.044776976108551025, -0.910446047782898],
    [1.3, 2.7, 0.4, 0.9882040619850159, 0.268357603247376],
    [-1.3, -2.7, -0.4, 0.9036356210708618, -0.39243505940783696],
    [-17, 21, 300, 0.9242678284645081, -0.7103562355041504],
    [4294967297, -4294967297, 12345, 0.1153760552406311, 0.11277890205383301],
    [1e20, -1e20, 0, 0.5292852520942688, 0.0585705041885376],
  ])('matches Java hash/noise at (%s,%s,%s)', (x, y, z, hash, noise) => {
    expect(evalAt('hash(x)', x)).toBe(hash);
    expect(evalAt('noise(x,y,z)', x, y, z)).toBe(noise);
  });

  it('matches Java interpolated samples and optional noise axes', () => {
    const expected = [-0.910446047782898, -0.32650616835365953, -0.5092673915499121, 0.36128008075899243,
      0.7037099831483953, 0.2023948863953302, -0.4570828905337555, 0.394247307197388, 0.6617868911172693, -0.013521773756326572];
    const fn = parse('noise(x,y,z)').rhs;
    expected.forEach((n, i) => expect(fn(i * 0.37, i * 0.91, i * 0.13)).toBe(n));
    expect(evalAt('noise(1.3)')).toBe(valueNoise(1.3, 0, 0));
    expect(evalAt('noise(1.3,2.7)')).toBe(valueNoise(1.3, 2.7, 0));
    expect(hash01(NaN, 0, 0)).toBe(hash01(0, 0, 0));
    for (let i = 0; i < 200; i++) {
      expect(fn(i * 0.37, i * 0.91, i * 0.13)).toBeGreaterThanOrEqual(-1);
      expect(fn(i * 0.37, i * 0.91, i * 0.13)).toBeLessThanOrEqual(1);
      expect(hash01(i, 0, 0)).toBeGreaterThanOrEqual(0);
      expect(hash01(i, 0, 0)).toBeLessThan(1);
    }
  });

  it('matches 64-bit overflow with an independent BigInt oracle', () => {
    function oracle(x: number, y: number, z: number): number {
      const cast = (n: number) => Number.isNaN(n) ? 0n : n >= 2 ** 63 ? (1n << 63n) - 1n
        : n <= -(2 ** 63) ? -(1n << 63n) : BigInt(Math.trunc(n));
      let h = BigInt.asUintN(64, cast(x) * 374761393n + cast(y) * 668265263n + cast(z) * 2147483647n + 1274126177n);
      h = BigInt.asUintN(64, (h ^ h >> 13n) * 1274126177n);
      h ^= h >> 16n;
      return Number(h & 0xffffffn) / 0x1000000;
    }
    let seed = 123456789;
    for (let i = 0; i < 2000; i++) {
      seed = (Math.imul(seed, 1664525) + 1013904223) | 0;
      const x = seed * (i % 2 ? 1234567 : 0.003);
      const y = -seed * 432109, z = seed * 0.001;
      expect(hash01(x, y, z)).toBe(oracle(x, y, z));
    }
    for (const x of [NaN, Infinity, -Infinity, 2 ** 63, -(2 ** 63), 2 ** 63 - 1024])
      expect(hash01(x, x, x)).toBe(oracle(x, x, x));
  });
});

describe('EquationPresets', () => {
  const base: ShapeParams = { type: 'EQUATION', size: 10, values: { eq_mode: 0, anchor: 2 },
    orientation: 'UPRIGHT_NS', hollow: false, sizing: 'SCREEN', schematic: '', parts: [], centerBlock: '', path: [] };
  it('ports all 18 presets and slider endpoints', () => {
    expect(ALL).toHaveLength(18);
    for (const p of ALL) {
      expect(() => parse(p.formula(), p.isSurface())).not.toThrow();
      const applied = p.applyTo(base);
      expect(match(applied)).toBe(p);
      expect(applied.orientation).toBe(base.orientation);
      expect(applied.values.anchor).toBe(2);
      expect(applied.size).toBe(p.size);
      expect(applied.values.eq_scale).toBe(p.scale);
      expect(p.nameKey()).toBe(`shapewright.equation.preset.${p.id}`);
      for (const a of [p.paramA?.min ?? 1, p.paramA?.max ?? 1])
        for (const b of [p.paramB?.min ?? 1, p.paramB?.max ?? 1])
          expect(() => parse(p.formula(a, b), p.isSurface())).not.toThrow();
    }
    expect(base.schematic).toBe('');
    expect(match(base)).toBeUndefined();
  });
  it('formats sliders and tidies coefficient one', () => {
    expect(ALL[0].formula(1, 1)).toBe('y = sin(x)');
    expect(ALL[0].formula()).toBe('y = 2sin(x)');
    expect(ALL[2].formula()).toBe('(x^2 + y^2 - 1)^3 = x^2 y^3');
    for (const [n, text] of [[1, '1'], [1.234, '1.23'], [1.2, '1.2'], [-1.125, '-1.12'], [-0.001, '0']] as const)
      expect(formatNum(n)).toBe(text);
  });
});

interface Golden { case: string; type: string; size: number; text: string; values: Record<string, number>; cells: number[]; }
const goldenPath = new URL('../fixtures/golden.json', import.meta.url);
describe.skipIf(!existsSync(goldenPath))('Equation golden cells (expression distance predicate)', () => {
  it('matches unmodified curve cases cell for cell', () => {
    const fixtures = JSON.parse(readFileSync(goldenPath, 'utf8')) as Golden[];
    const cases = fixtures.filter(g => /^EQUATION\/(default|size[+-]\d+|param:(length|eq_scale|thickness|height)=)/.test(g.case));
    expect(cases.length).toBe(7);
    for (const g of cases) {
      const f = parse(g.text).diff, s = g.values.eq_scale, half = Math.max(0.5, g.values.thickness / 2);
      const expected = new Set<string>();
      for (let i = 0; i < g.cells.length; i += 3) expected.add(g.cells.slice(i, i + 3).join(','));
      let count = 0;
      for (let x = -g.size; x <= g.size; x++) for (let y = -g.values.length; y <= g.values.length; y++) {
        const d = f(x / s, y / s, 0);
        const gx = f((x + 0.5) / s, y / s, 0) - f((x - 0.5) / s, y / s, 0);
        const gy = f(x / s, (y + 0.5) / s, 0) - f(x / s, (y - 0.5) / s, 0);
        const slope = Math.hypot(gx, gy);
        const inside = slope < 1e-12 ? Math.abs(d) < 1e-9 : Math.abs(d) / slope <= half;
        for (let h = 0; h < g.values.height; h++) {
          expect(expected.has(`${x},${h},${y}`), g.case).toBe(inside);
          if (inside) count++;
        }
      }
      expect(count, g.case).toBe(expected.size);
    }
  });
  it('matches the volume fixture using the three-axis gradient', () => {
    const fixtures = JSON.parse(readFileSync(goldenPath, 'utf8')) as Golden[];
    const g = fixtures.find(g => g.case === 'EQUATION/param:eq_mode=5')!;
    const f = parse(g.text, true).diff, s = g.values.eq_scale;
    const expected = new Set<string>();
    for (let i = 0; i < g.cells.length; i += 3) expected.add(g.cells.slice(i, i + 3).join(','));
    let count = 0;
    for (let u = -g.size; u <= g.size; u++) for (let v = -g.values.length; v <= g.values.length; v++)
      for (let w = -g.values.height; w <= g.values.height; w++) {
        const x = u / s, y = v / s, z = w / s;
        const d = f(x, y, z);
        const gx = f((u + 0.5) / s, y, z) - f((u - 0.5) / s, y, z);
        const gy = f(x, (v + 0.5) / s, z) - f(x, (v - 0.5) / s, z);
        const gz = f(x, y, (w + 0.5) / s) - f(x, y, (w - 0.5) / s);
        const slope = Math.sqrt(gx * gx + gy * gy + gz * gz);
        const inside = slope < 1e-12 ? Math.abs(d) < 1e-9 : Math.abs(d) / slope <= Math.max(0.6, g.values.thickness / 2);
        expect(expected.has(`${u},${w + g.values.height},${v}`)).toBe(inside);
        if (inside) count++;
      }
    expect(count).toBe(expected.size);
  });
});
