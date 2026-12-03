import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { centeredOffset, generate, normalize } from '../src/gen';
import type { Operation, ShapeParams } from '../src/gen/types';

interface Case {
  case: string;
  type: string;
  size: number;
  orientation: ShapeParams['orientation'];
  hollow: boolean;
  values: Record<string, number>;
  text: string;
  cells: number[];
  labels?: number[];
  parts?: { shape: Case; operation: Operation; x: number; y: number; z: number; repeat: number }[];
  path?: number[];
  centerBlock?: string;
  sizing?: ShapeParams['sizing'];
}

const cases = JSON.parse(readFileSync(new URL('../fixtures/golden.json', import.meta.url), 'utf8')) as Case[];

function paramsOf(c: Case): ShapeParams {
  return normalize({
    type: c.type, size: c.size, values: c.values, orientation: c.orientation, hollow: c.hollow,
    sizing: c.sizing ?? 'SCREEN', schematic: c.text,
    parts: (c.parts ?? []).map(p => ({ ...p, shape: paramsOf(p.shape), block: '', camo: '' })),
    centerBlock: c.centerBlock ?? '', path: new Int32Array(c.path ?? []),
  });
}

const OFF = 4096;
const pack = (x: number, y: number, z: number) => ((x + OFF) * 8192 + (y + OFF)) * 8192 + (z + OFF);

function packedSorted(c: ArrayLike<number>): Float64Array {
  const n = c.length / 3;
  const a = new Float64Array(n);
  for (let i = 0; i < n; i++) a[i] = pack(c[i * 3], c[i * 3 + 1], c[i * 3 + 2]);
  return a.sort();
}

function unpack(k: number): string {
  const z = (k % 8192) - OFF;
  const r = Math.floor(k / 8192);
  return `${Math.floor(r / 8192) - OFF},${(r % 8192) - OFF},${z}`;
}

interface Outcome { ok: boolean; sameOrder: boolean; msg: string }

function run(c: Case): Outcome {
  const result = generate(paramsOf(c));
  const got = result.cells;
  const want = c.cells;
  const g = packedSorted(got), w = packedSorted(want);
  let same = g.length === w.length;
  for (let i = 0; same && i < g.length; i++) if (g[i] !== w[i]) same = false;
  if (!same) {
    // two-pointer diff
    let i = 0, j = 0, missing = 0, extra = 0, firstM = '', firstE = '';
    while (i < g.length || j < w.length) {
      if (j >= w.length || (i < g.length && g[i] < w[j])) { if (!extra++) firstE = unpack(g[i]); i++; }
      else if (i >= g.length || w[j] < g[i]) { if (!missing++) firstM = unpack(w[j]); j++; }
      else { i++; j++; }
    }
    return { ok: false, sameOrder: false, msg: `${c.case}: want ${w.length} got ${g.length}; missing ${missing} (first ${firstM}), extra ${extra} (first ${firstE})` };
  }
  let sameOrder = got.length === want.length;
  let at = -1;
  for (let i = 0; sameOrder && i < got.length; i++) if (got[i] !== want[i]) { sameOrder = false; at = i; }
  if (sameOrder && c.labels) {
    for (let i = 0; i < c.labels.length; i++) {
      if (result.labels[i] !== c.labels[i]) return { ok: false, sameOrder: true,
        msg: `${c.case}: label at cell ${i}: want ${c.labels[i]} got ${result.labels[i]}` };
    }
    if (result.labels.length !== c.labels.length) return { ok: false, sameOrder: true, msg: `${c.case}: label count differs` };
  }
  return { ok: true, sameOrder, msg: sameOrder ? '' : `${c.case}: order differs at index ${at}` };
}

describe('gen golden (Java fixtures)', () => {
  it('matches every case', () => {
    const perType = new Map<string, { pass: number; total: number }>();
    const fails: string[] = [];
    const orderFails: string[] = [];
    for (const c of cases) {
      const t = perType.get(c.type) ?? { pass: 0, total: 0 };
      perType.set(c.type, t);
      t.total++;
      let r: Outcome;
      try { r = run(c); } catch (e) { r = { ok: false, sameOrder: false, msg: `${c.case}: threw ${(e as Error).message}` }; }
      if (r.ok) t.pass++; else fails.push(r.msg);
      if (r.ok && !r.sameOrder) orderFails.push(r.msg);
    }
    const lines = [...perType].map(([t, v]) => `${t}: ${v.pass}/${v.total}`);
    console.log(`golden per type\n${lines.join('\n')}`);
    if (fails.length) console.log(`FAILS (${fails.length})\n${fails.slice(0, 60).join('\n')}`);
    if (orderFails.length) console.log(`ORDER FAILS (${orderFails.length})\n${orderFails.slice(0, 20).join('\n')}`);
    expect(fails).toEqual([]);
    expect(orderFails).toEqual([]);
  });
  it('matches centered offsets', () => {
    const offsets = JSON.parse(readFileSync(new URL('../fixtures/centeredOffsets.json', import.meta.url), 'utf8')) as
      { case: string; index: number; offset: [number, number, number] | null }[];
    const byName = new Map(cases.map(c => [c.case, c]));
    for (const entry of offsets) {
      const c = byName.get(entry.case);
      expect(c, entry.case).toBeDefined();
      expect(centeredOffset(paramsOf(c!), entry.index), `${entry.case} index ${entry.index}`).toEqual(entry.offset);
    }
  });
});
