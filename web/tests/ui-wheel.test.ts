import { describe, expect, it } from 'vitest';
import { wheelValue } from '../src/ui/dom';

describe('wheelValue', () => {
  it('steps up on wheel up, down on wheel down', () => {
    expect(wheelValue(5, 1, 0, 10, -100, false)).toBe(6);
    expect(wheelValue(5, 1, 0, 10, 100, false)).toBe(4);
  });
  it('clamps to min and max', () => {
    expect(wheelValue(10, 1, 0, 10, -1, false)).toBe(10);
    expect(wheelValue(0, 1, 0, 10, 1, false)).toBe(0);
    expect(wheelValue(8, 1, 0, 10, -1, true)).toBe(10);
  });
  it('shift is x5', () => {
    expect(wheelValue(10, 2, 0, 100, -1, true)).toBe(20);
  });
  it('keeps decimal steps exact', () => {
    expect(wheelValue(0.1, 0.1, 0, 1, -1, false)).toBe(0.2);
    expect(wheelValue(0.3, 0.05, 0, 1, 1, false)).toBe(0.25);
  });
  it('falls back to 1 for a bad step', () => {
    expect(wheelValue(3, NaN, 0, 10, -1, false)).toBe(4);
  });
});
