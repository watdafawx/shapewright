import { describe, expect, it } from 'vitest';
import { defaultParams, normalize } from '../src/gen';
import { defaultMod } from '../src/gen/mods';
import { skippedForShape, skippedMods, estimateVoxels } from '../src/gen/modsSkipped';
import type { Modifier, ShapeParams } from '../src/gen/types';
import { SCHEMA_VERSION, checkProjectVersion } from '../src/io/schema';
import { webOnlyFeatures, webOnlyWarning } from '../src/io/webOnly';
import { evalMath, scrubDelta } from '../src/ui/mathExpr';
import { deserialize, serialize } from '../src/ui/store';

describe('evalMath', () => {
  it.each([
    ['10*2', 20], ['(3+4)/2', 3.5], ['-5', -5], ['+5', 5], ['2+3*4', 14], ['2^3^2', 512], ['-2^2', -4], ['2^-1', 0.5],
    ['  7 ', 7], ['1.5*2', 3], ['.5+.5', 1], ['10%3', 1], ['1e2', 100], ['((2))', 2], ['--3', 3], ['6 ÷ 3', 2], ['2 × 3', 6], ['3 − 1', 2],
  ])('%s = %s', (src, want) => { expect(evalMath(src)).toBe(want); });
  it.each(['', '  ', '1/0', '2+', '(1', '1)', 'abc', '1 2', '2**3', 'alert(1)', 'a+1', '1,5', '0x10', '1..2', '5 +* 3', '()'])('rejects %j', (src) => { expect(evalMath(src)).toBeNull(); });
  it('is not eval: identifiers and calls never run', () => {
    (globalThis as { __pwned?: boolean }).__pwned = false;
    expect(evalMath('globalThis.__pwned=true')).toBeNull();
    expect(evalMath('constructor')).toBeNull();
    expect((globalThis as { __pwned?: boolean }).__pwned).toBe(false);
  });
  it('caps length and nesting', () => {
    expect(evalMath('1+'.repeat(150) + '1')).toBeNull();
    expect(evalMath('('.repeat(100) + '1' + ')'.repeat(100))).toBeNull();
    expect(evalMath('-'.repeat(100) + '1')).toBeNull();
  });
  it('overflow is invalid', () => { expect(evalMath('9^9^9^9')).toBeNull(); });
});

describe('scrubDelta', () => {
  it('1 step per 4px, shift x10, alt x0.1 (decimals only)', () => {
    expect(scrubDelta(8, 1, { shift: false, alt: false }, false)).toBe(2);
    expect(scrubDelta(-4, 1, { shift: false, alt: false }, false)).toBe(-1);
    expect(scrubDelta(4, 1, { shift: true, alt: false }, false)).toBe(10);
    expect(scrubDelta(4, 1, { shift: false, alt: true }, false)).toBeCloseTo(0.1);
    expect(scrubDelta(4, 1, { shift: false, alt: true }, true)).toBe(1);
    expect(scrubDelta(4, 0.5, { shift: false, alt: false }, false)).toBe(0.5);
  });
});

const mod = (kind: Modifier['kind'], v: Record<string, number> = {}, on = true): Modifier => ({ ...defaultMod(kind), v: { ...defaultMod(kind).v, ...v }, on });
const shape = (mods: Modifier[], type = 'BOX', size = 4): ShapeParams => { const p = defaultParams(type); p.size = size; p.mods = mods; return p; };

describe('webOnlyFeatures', () => {
  it('plain shape: nothing', () => { expect(webOnlyFeatures(defaultParams('BOX'))).toEqual([]); expect(webOnlyWarning(defaultParams('BOX'))).toBe(''); });
  it('modifiers, extrude, mirror, hidden, sculpt, groups', () => {
    expect(webOnlyFeatures(shape([mod('hollow')]))).toEqual(['modifiers']);
    expect(webOnlyFeatures(shape([mod('extrude')]))).toEqual(['extrude']);
    expect(webOnlyFeatures(shape([mod('extrude'), mod('twist')]))).toEqual(['modifiers', 'extrude']);
    const m = defaultParams('BOX'); m.mirror = { x: 0 };
    expect(webOnlyFeatures(m)).toEqual(['mirror']);
    const hd = defaultParams('BOX'); hd.hidden = true;
    expect(webOnlyFeatures(hd)).toEqual(['hidden shapes']);
    expect(webOnlyFeatures(defaultParams('SCULPT'))).toEqual(['sculpt shapes']);
  });
  it('finds features inside parts and groups', () => {
    const p = defaultParams('BOX');
    p.parts = [{ shape: shape([mod('smooth')]), operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '', group: 'g1' }];
    p.groups = [{ id: 'g1', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, mods: [mod('array')] }];
    expect(webOnlyFeatures(p)).toEqual(['modifiers', 'groups']);
    expect(webOnlyWarning(p)).toBe('Needs Shapewright 5.14.0 or newer; older versions ignore: modifiers, groups.');
  });
  it('an empty mods array is not a feature', () => { expect(webOnlyFeatures(shape([]))).toEqual([]); });
});

describe('checkProjectVersion', () => {
  it('accepts missing and 1', () => {
    expect(checkProjectVersion(undefined)).toBe(1);
    expect(checkProjectVersion(1)).toBe(SCHEMA_VERSION);
  });
  it('rejects newer with a clear message', () => {
    expect(() => checkProjectVersion(2)).toThrow('This file was made by a newer Shapewright (version 2)');
    expect(() => checkProjectVersion(99)).toThrow(/version 99/);
  });
  it.each(['1', 0, -1, 1.5, NaN, {}])('rejects junk %j', (v) => { expect(() => checkProjectVersion(v)).toThrow(); });
  it('deserialize refuses a newer file and reads v1 and unversioned', () => {
    const ok = serialize({ name: 'x', params: defaultParams('BOX'), palette: { entries: [{ block: 'minecraft:stone', weight: 1 }], pattern: 'RANDOM', band: 4 } as never, seed: 1 });
    expect(deserialize(ok).name).toBe('x');
    const o = JSON.parse(ok) as Record<string, unknown>;
    delete o.v;
    expect(deserialize(JSON.stringify(o)).name).toBe('x');
    o.v = 5;
    expect(() => deserialize(JSON.stringify(o))).toThrow('newer Shapewright (version 5)');
  });
});

describe('skippedMods', () => {
  it('no mods / no active mods: nothing, no work', () => {
    expect(skippedForShape(shape([]))).toEqual([]);
    expect(skippedForShape(shape([mod('array', { count: 99, dx: 999 }, false)]))).toEqual([]);
  });
  it('a modest stack skips nothing', () => {
    expect(skippedForShape(shape([mod('hollow'), mod('array', { count: 3, dx: 6 })]))).toEqual([]);
  });
  it('too-big modifier is listed with its stack index and a reason, generation unchanged', () => {
    const p = shape([mod('hollow'), mod('array', { count: 32, dx: 128, dy: 128, dz: 128 })], 'SPHERE', 10);
    const r = skippedForShape(p);
    expect(r).not.toBeNull();
    expect(r!.length).toBe(1);
    expect(r![0].index).toBe(1);
    expect(r![0].kind).toBe('array');
    expect(r![0].reason).toMatch(/would cover/);
    expect(r![0].reason.length).toBeGreaterThan(3);
  });
  it('preflight: huge shapes are not computed (null)', () => {
    const p = shape([mod('hollow')], 'BOX', 256);
    expect(estimateVoxels(p)).toBeGreaterThan(20_000_000);
    expect(skippedForShape(p)).toBeNull();
    expect(skippedMods(p).checked).toBe(false);
  });
  it('report covers parts and groups', () => {
    const big = (): Modifier[] => [mod('array', { count: 32, dx: 128, dy: 128, dz: 128 })];
    const p = normalize({ ...defaultParams('BOX'), size: 30 });
    p.parts = [{ shape: shape(big(), 'SPHERE', 10), operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '', group: 'g1' }];
    p.groups = [{ id: 'g1', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, mods: big() }];
    const r = skippedMods(p);
    expect(r.main).toEqual([]);
    expect(r.parts[0].map((s) => s.kind)).toEqual(['array']);
    expect(r.groups).toHaveLength(1);
    expect(r.groups[0].map((x) => x.kind)).toEqual(['array']);
  });
});
