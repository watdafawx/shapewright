import { describe, expect, it } from 'vitest';
import { wheelIndex, wheelValue } from '../src/ui/dom';

describe('wheelIndex', () => {
  it('wheel down = next, up = previous', () => {
    expect(wheelIndex(1, [false, false, false], 100)).toBe(2);
    expect(wheelIndex(1, [false, false, false], -100)).toBe(0);
  });
  it('stops at the ends', () => {
    expect(wheelIndex(2, [false, false, false], 1)).toBe(-1);
    expect(wheelIndex(0, [false, false, false], -1)).toBe(-1);
  });
  it('skips disabled options', () => {
    expect(wheelIndex(0, [false, true, false], 1)).toBe(2);
    expect(wheelIndex(2, [true, true, false], -1)).toBe(-1);
  });
});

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
