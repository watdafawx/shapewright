import { beforeEach, describe, expect, it } from 'vitest';
import { factorsAfterEdit, loadLock, saveLock, typedFactor } from '../src/ui/transformPanel';

const mem = new Map<string, string>();
(globalThis as unknown as { localStorage: Storage }).localStorage = {
  getItem: (k: string) => mem.get(k) ?? null, setItem: (k: string, v: string) => { mem.set(k, String(v)); }, removeItem: (k: string) => { mem.delete(k); },
  clear: () => mem.clear(), key: () => null, get length() { return mem.size; },
} as Storage;
beforeEach(() => mem.clear());

describe('Transform panel helpers', () => {
  it('typedFactor clamps to 0.1..4 and rejects non-numbers', () => {
    expect(typedFactor(2.5)).toBe(2.5);
    expect(typedFactor(9)).toBe(4);
    expect(typedFactor(0)).toBe(0.1);
    expect(typedFactor(1.23456)).toBe(1.2346);
    expect(typedFactor(NaN)).toBeNull();
  });
  it('an unlocked edit changes one axis, a locked one keeps the ratios', () => {
    expect(factorsAfterEdit([1, 2, 1], 0, 3, false)).toEqual([3, 2, 1]);
    expect(factorsAfterEdit([1, 2, 1], 0, 2, true)).toEqual([2, 4, 2]);
    expect(factorsAfterEdit([1, 2, 1], 0, 3, true)).toEqual([2, 4, 2]); // y stops at 4, the shape is not bent
  });
  it('the lock choice is remembered', () => {
    expect(loadLock()).toBe(false);
    saveLock(true);
    expect(loadLock()).toBe(true);
    saveLock(false);
    expect(loadLock()).toBe(false);
  });
});
