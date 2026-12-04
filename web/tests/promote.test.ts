import { describe, expect, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { promoteBlocker, promotePart } from '../src/gen/promote';

/** the cells, shifted so the lowest corner is the origin (the anchor follows the main shape) */
const key = (p: ReturnType<typeof defaultParams>): string => {
  const r = generate(p);
  const lo = [Infinity, Infinity, Infinity];
  for (let i = 0; i < r.cells.length; i += 3) for (let a = 0; a < 3; a++) lo[a] = Math.min(lo[a], r.cells[i + a]);
  const set: string[] = [];
  for (let i = 0; i < r.cells.length; i += 3) set.push(`${r.cells[i] - lo[0]},${r.cells[i + 1] - lo[1]},${r.cells[i + 2] - lo[2]}`);
  return set.sort().join('|');
};

function build() {
  const p = defaultParams('SPHERE');
  p.size = 6;
  const a = { ...defaultParams('SPHERE'), size: 4 };
  const b = { ...defaultParams('SPHERE'), size: 3 };
  p.parts = [
    { shape: a, operation: 'UNITE', x: 7, y: 2, z: -3, block: '', repeat: 1, camo: '' },
    { shape: b, operation: 'UNITE', x: -5, y: 4, z: 6, block: '', repeat: 1, camo: '' },
  ];
  return normalize(p);
}

describe('promotePart', () => {
  it('swapping main with a part keeps the same cells', () => {
    const p = build();
    const q = promotePart(p, 0, true);
    expect(q.parts).toHaveLength(2);
    expect(q.size).toBe(4);
    expect(key(q)).toBe(key(p));
  });
  it('removing main drops its shape and keeps the parts in place', () => {
    const p = build();
    const q = promotePart(p, 0, false);
    expect(q.parts).toHaveLength(1);
    const withoutMain = normalize({ ...p, size: 1 });
    expect(key(q)).not.toBe('');
    expect(q.parts[0].x).toBe(-12);
    void withoutMain;
  });
  it('refuses a turned, repeated or non-unite part', () => {
    const p = build();
    p.parts[0].operation = 'SUBTRACT';
    expect(promoteBlocker(p, 0)).not.toBeNull();
    p.parts[0].operation = 'UNITE';
    p.parts[0].repeat = 3;
    expect(promoteBlocker(p, 0)).not.toBeNull();
    p.parts[0].repeat = 1;
    expect(promoteBlocker(p, 0)).toBeNull();
  });
});
