import { describe, expect, it } from 'vitest';
import { SCULPT_CARD_ROWS } from '../src/ui/sculptCard';
import { SCULPT_HINTS, SCULPT_HINTS_BLENDER, hintsText } from '../src/ui/statusbar';
import { NO_AXIS, axisOfKey, axisText, blocksFromMouse, clampFactor, factorFromMouse, moveVector, nextAxisState, parseTyped, scaleAxes, typedEdit, wheelRadius } from '../src/ui/sculptScale';

describe('sculpt scale modal helpers', () => {
  it('reads X / Y / Z keys in any case and toggles the same key off', () => {
    expect(axisOfKey('x')).toBe(0);
    expect(axisOfKey('Y')).toBe(1);
    expect(axisOfKey('z')).toBe(2);
    expect(axisOfKey('q')).toBe(-1);
    const x = nextAxisState(NO_AXIS, 'x', false)!;
    expect(x).toEqual({ axis: 0, exclude: false });
    expect(nextAxisState(x, 'x', false)).toEqual(NO_AXIS);
    expect(nextAxisState(x, 'X', true)).toEqual({ axis: 0, exclude: true });
    expect(nextAxisState(x, 'y', false)).toEqual({ axis: 1, exclude: false });
    expect(nextAxisState(x, 'a', false)).toBeNull();
    expect(axisText(NO_AXIS)).toBe('');
    expect(axisText({ axis: 2, exclude: true })).toBe('not Z');
  });

  it('turns the axis state into scale axes (default until a key was pressed)', () => {
    const auto = [true, false, true] as const;
    expect(scaleAxes(NO_AXIS, auto)).toEqual(auto);
    expect(scaleAxes({ axis: 1, exclude: false }, auto)).toEqual([false, true, false]);
    expect(scaleAxes({ axis: 1, exclude: true }, auto)).toEqual([true, false, true]);
    expect(scaleAxes({ axis: 0, exclude: true }, auto)).toEqual([false, true, true]);
  });

  it('moves along the normal by default and along the chosen world axis otherwise', () => {
    expect(moveVector(NO_AXIS, 2, 3)).toEqual([0, 3, 0]);
    expect(moveVector(NO_AXIS, 3, 3)).toEqual([0, -3, 0]);
    expect(moveVector({ axis: 0, exclude: false }, 2, -2)).toEqual([-2, 0, 0]);
    expect(moveVector(NO_AXIS, -1, 2)).toEqual([0, 0, 0]);
  });

  it('edits and parses a typed number', () => {
    let t = '';
    for (const k of ['1', '.', '5']) t = typedEdit(t, k)!;
    expect(t).toBe('1.5');
    expect(parseTyped(t)).toBe(1.5);
    expect(typedEdit(t, '.')).toBe('1.5'); // a second dot is ignored
    expect(typedEdit(t, 'Backspace')).toBe('1.');
    expect(parseTyped('1.')).toBe(1);
    expect(typedEdit('', '.')).toBe('0.');
    expect(typedEdit('', '-')).toBe('-');
    expect(typedEdit('-2', '-')).toBe('2');
    expect(parseTyped('-')).toBeNull();
    expect(parseTyped('')).toBeNull();
    expect(parseTyped('.')).toBeNull();
    expect(parseTyped('-0.5')).toBe(-0.5);
    expect(typedEdit('1', 'a')).toBeNull();
    expect(typedEdit('1', 'Enter')).toBeNull();
    expect(typedEdit('12345678', '9')).toBe('12345678');
  });

  it('maps the mouse to a factor and to whole blocks', () => {
    const pivot: [number, number] = [100, 100];
    expect(factorFromMouse(pivot, [200, 100], [200, 100])).toBe(1);
    expect(factorFromMouse(pivot, [200, 100], [300, 100])).toBe(2);
    expect(factorFromMouse(pivot, [200, 100], [150, 100])).toBe(0.5);
    expect(factorFromMouse(pivot, [200, 100], [100, 100])).toBe(0);
    expect(factorFromMouse(pivot, [200, 100], [100 + 100000, 100])).toBe(16);
    // a start on top of the pivot is measured against the minimum distance, never divides by zero
    expect(factorFromMouse(pivot, [100, 100], [180, 100])).toBe(2);
    expect(factorFromMouse(pivot, [NaN, 0], [1, 1])).toBe(1);
    expect(clampFactor(99)).toBe(16);
    expect(blocksFromMouse(48, 0, [24, 0])).toBe(2);
    expect(blocksFromMouse(0, -30, [0, -24])).toBe(1);
    expect(blocksFromMouse(0, 30, [0, -24])).toBe(-1);
    expect(blocksFromMouse(10, 10, [0, 0])).toBe(0);
  });

  it('steps the falloff radius with the wheel inside 0..64', () => {
    expect(wheelRadius(3, -100, false)).toBe(4);
    expect(wheelRadius(3, 100, false)).toBe(2);
    expect(wheelRadius(3, -100, true)).toBe(8);
    expect(wheelRadius(0, 100, false)).toBe(0);
    expect(wheelRadius(62, -100, true)).toBe(64);
    expect(wheelRadius(3, 0, false)).toBe(3);
  });
});

describe('sculpt scale hints', () => {
  it('the selection tips card and the status bar name Scale and Move soft', () => {
    const card = SCULPT_CARD_ROWS.map((r) => `${r.keys} ${r.text}`).join(' | ');
    expect(card).toMatch(/S \/ G/);
    expect(card).toContain('Scale');
    expect(card).toContain('wheel');
    for (const hints of [SCULPT_HINTS, SCULPT_HINTS_BLENDER]) {
      expect(hintsText(hints)).toContain('S scale');
      expect(hintsText(hints)).toContain('G move soft');
    }
  });
});
