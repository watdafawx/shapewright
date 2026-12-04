import { describe, expect, it } from 'vitest';
import { isTextEntryTarget, isTypingTarget } from '../src/ui/keys';
import { brushFootprint, layerSliceFaces } from '../src/ui/sculptLayer';
import { Grid } from '../src/gen/grid';
import { sliceFaces } from '../src/gen/sculpt';

const el = (tagName: string, extra: Record<string, unknown> = {}): EventTarget => ({ tagName, ...extra }) as unknown as EventTarget;

describe('isTypingTarget (shared hotkey gate)', () => {
  it('is true for text-like inputs, textarea, select and contentEditable', () => {
    for (const type of ['text', 'number', 'search', 'email', 'url', 'password', 'tel']) expect(isTypingTarget(el('INPUT', { type }))).toBe(true);
    expect(isTypingTarget(el('INPUT'))).toBe(true); // no type = text
    expect(isTypingTarget(el('input', { type: 'TEXT' }))).toBe(true);
    expect(isTypingTarget(el('TEXTAREA'))).toBe(true);
    expect(isTypingTarget(el('SELECT'))).toBe(true);
    expect(isTypingTarget(el('DIV', { isContentEditable: true }))).toBe(true);
  });
  it('is false for sliders, checkboxes, radios, buttons, colour and file inputs', () => {
    for (const type of ['range', 'checkbox', 'radio', 'button', 'submit', 'color', 'file']) expect(isTypingTarget(el('INPUT', { type }))).toBe(false);
    expect(isTypingTarget(el('BUTTON'))).toBe(false);
    expect(isTypingTarget(el('DIV', { isContentEditable: false }))).toBe(false);
    expect(isTypingTarget(el('CANVAS'))).toBe(false);
    expect(isTypingTarget(null)).toBe(false);
    expect(isTypingTarget({} as EventTarget)).toBe(false);
  });
  it('isTextEntryTarget leaves select boxes alone (project undo still works there)', () => {
    expect(isTextEntryTarget(el('INPUT', { type: 'number' }))).toBe(true);
    expect(isTextEntryTarget(el('TEXTAREA'))).toBe(true);
    expect(isTextEntryTarget(el('SELECT'))).toBe(false);
    expect(isTextEntryTarget(el('INPUT', { type: 'range' }))).toBe(false);
  });
});

function cube(n: number): Grid {
  const g = new Grid(0, 0, 0, n, n, n);
  for (let x = 0; x < n; x++) for (let y = 0; y < n; y++) for (let z = 0; z < n; z++) g.set(x, y, z, 1);
  return g;
}
const norm = (f: Int32Array): string[] => { const o: string[] = []; for (let i = 0; i < f.length; i += 4) o.push(`${f[i]},${f[i + 1]},${f[i + 2]},${f[i + 3]}`); return o.sort(); };

describe('layerSliceFaces', () => {
  it('matches sliceFaces for every layer and axis, and is empty outside the grid', () => {
    const g = cube(4);
    g.set(1, 1, 1, 0); g.set(2, 3, 0, 0); // a hole and a notch
    for (let axis = 0; axis < 3; axis++) for (let at = -1; at <= 4; at++) expect(norm(layerSliceFaces(g, axis, at))).toEqual(norm(sliceFaces(g, axis, at)));
  });
});

describe('brushFootprint', () => {
  const triples = (c: number[]): Set<string> => { const o = new Set<string>(); for (let i = 0; i < c.length; i += 3) o.add(`${c[i]},${c[i + 1]},${c[i + 2]}`); return o; };
  it('radius 1 is the cell itself', () => { expect(brushFootprint([2, 3, 4], 2, 1)).toEqual([2, 3, 4]); });
  it('wider radii stay in the face plane, are symmetric and grow', () => {
    const r2 = triples(brushFootprint([5, 5, 5], 2, 2)); // +Y face: x and z widen, y stays
    for (const c of r2) expect(c.split(',')[1]).toBe('5');
    for (const c of ['5,5,5', '6,5,5', '4,5,5', '5,5,6', '5,5,4']) expect(r2.has(c)).toBe(true);
    const r3 = triples(brushFootprint([5, 5, 5], 2, 3));
    expect(r3.size).toBeGreaterThan(r2.size);
    for (const c of r2) expect(r3.has(c)).toBe(true);
  });
});
