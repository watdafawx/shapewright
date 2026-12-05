import { describe, expect, it } from 'vitest';
import { isModifierKey, isTypingTarget } from '../src/ui/keys';
import {
  modalHud, modalKey, modalMoveDelta, modalRotate, modalScale, modalScaleAxes, modalScaleFactors, modalStart, moveAxes, typedValue, type ModalState, type ScreenAxes,
} from '../src/ui/modalTransform';

/** a view from the front: x goes right, y goes up (screen y is down), z points at the camera (very short on screen) */
const FRONT: ScreenAxes = [[20, 0], [0, -20], [2, 1]];
/** a view from above: x right, z down the screen, y into the screen */
const TOP: ScreenAxes = [[20, 0], [0.5, 0.5], [0, 20]];

const press = (s: ModalState, ...keys: string[]): ModalState => {
  let cur = s;
  for (const k of keys) {
    const r = modalKey(cur, k.length === 1 && k !== k.toLowerCase() ? k.toLowerCase() : k, k.length === 1 && k !== k.toLowerCase());
    if (r && r.kind === 'state') cur = r.state;
  }
  return cur;
};

describe('modalKey', () => {
  it('Enter commits, Esc cancels', () => {
    expect(modalKey(modalStart('move'), 'Enter', false)).toEqual({ kind: 'commit' });
    expect(modalKey(modalStart('move'), 'Escape', false)).toEqual({ kind: 'cancel' });
  });
  it('X Y Z constrain, Shift makes the plane without the axis, the same key again clears', () => {
    let s = press(modalStart('move'), 'x');
    expect(s).toMatchObject({ axis: 0, plane: false });
    s = press(s, 'x');
    expect(s).toMatchObject({ axis: -1, plane: false });
    s = press(modalStart('move'), 'Y');
    expect(s).toMatchObject({ axis: 1, plane: true });
    s = press(s, 'z');
    expect(s).toMatchObject({ axis: 2, plane: false });
  });
  it('rotate ignores the plane, scale takes an axis (Shift = all but it)', () => {
    expect(press(modalStart('rotate'), 'Z')).toMatchObject({ axis: 2, plane: false });
    expect(press(modalStart('rotate'), 'Z', 'Z')).toMatchObject({ axis: -1 });
    const x = modalKey(modalStart('scale'), 'x', false);
    expect(x).toMatchObject({ kind: 'state', state: { axis: 0, plane: false } });
    const sy = modalKey(modalStart('scale'), 'y', true);
    expect(sy).toMatchObject({ kind: 'state', state: { axis: 1, plane: true } });
  });
  it('scale axes and factors', () => {
    const free = modalStart('scale');
    expect(modalScaleAxes(free)).toEqual([0, 1, 2]);
    expect(modalScaleFactors(free, 2)).toEqual([2, 2, 2]);
    const x: ModalState = { ...free, axis: 0 };
    expect(modalScaleFactors(x, 2)).toEqual([2, 1, 1]);
    expect(modalScaleFactors({ ...x, plane: true }, 3)).toEqual([1, 3, 3]);
  });
  it('types numbers with minus, point and backspace', () => {
    let s = press(modalStart('move'), '1', '2');
    expect(s.text).toBe('12');
    s = press(s, '-');
    expect(s.text).toBe('-12');
    s = press(s, '-');
    expect(s.text).toBe('12');
    s = press(modalStart('move'), '-', '.', '5');
    expect(s.text).toBe('-0.5');
    expect(typedValue(s.text)).toBe(-0.5);
    s = press(s, '.');
    expect(s.text).toBe('-0.5'); // a second point is ignored
    s = press(s, 'Backspace', 'Backspace', 'Backspace', 'Backspace');
    expect(s.text).toBe('');
    expect(modalKey(s, 'Backspace', false)).toBeNull();
    expect(press(modalStart('move'), '.').text).toBe('0.');
  });
  it('caps the length and ignores other keys', () => {
    const s = press(modalStart('move'), ...'12345678901234'.split(''));
    expect(s.text.length).toBe(9);
    expect(modalKey(modalStart('move'), 'q', false)).toBeNull();
    expect(modalKey(modalStart('move'), 'Tab', false)).toBeNull();
  });
});

describe('typedValue', () => {
  it('is null until there is a digit', () => {
    for (const t of ['', '-', '.', '-.']) expect(typedValue(t)).toBeNull();
    expect(typedValue('5.')).toBe(5);
    expect(typedValue('-12')).toBe(-12);
    expect(typedValue('0.')).toBe(0);
  });
});

describe('modalMoveDelta', () => {
  it('an axis follows the mouse along its screen direction, in whole blocks', () => {
    const s = press(modalStart('move'), 'x');
    expect(modalMoveDelta(s, [60, 5], FRONT, null)).toEqual({ delta: [3, 0, 0], axes: [0] });
    expect(modalMoveDelta(s, [-45, 0], FRONT, null).delta).toEqual([-2, 0, 0]); // -2.25 rounds to -2
    const y = press(modalStart('move'), 'y');
    expect(modalMoveDelta(y, [0, -40], FRONT, null).delta).toEqual([0, 2, 0]); // up the screen is +y
  });
  it('Shift+axis moves on the plane without it', () => {
    const s = press(modalStart('move'), 'Y'); // x and z
    const r = modalMoveDelta(s, [40, 60], TOP, null);
    expect(r.axes).toEqual([0, 2]);
    expect(r.delta).toEqual([2, 0, 3]);
  });
  it('no axis: the plane that faces the camera', () => {
    expect(moveAxes(modalStart('move'), FRONT)).toEqual([0, 1]); // z points into the screen
    expect(moveAxes(modalStart('move'), TOP)).toEqual([0, 2]); // y points into the screen
    const r = modalMoveDelta(modalStart('move'), [20, -20], FRONT, null);
    expect(r.delta).toEqual([1, 1, 0]);
  });
  it('typed values win: every free axis, or x when nothing was chosen', () => {
    expect(modalMoveDelta(press(modalStart('move'), 'z'), [999, 999], FRONT, -5)).toEqual({ delta: [0, 0, -5], axes: [2] });
    expect(modalMoveDelta(press(modalStart('move'), 'Y'), [0, 0], TOP, 4)).toEqual({ delta: [4, 0, 4], axes: [0, 2] });
    expect(modalMoveDelta(modalStart('move'), [0, 0], FRONT, 7)).toEqual({ delta: [7, 0, 0], axes: [0] });
    expect(modalMoveDelta(press(modalStart('move'), 'x'), [0, 0], FRONT, 2.6).delta).toEqual([3, 0, 0]);
  });
  it('an axis pointing at the camera (no screen length) does not blow up', () => {
    const s = press(modalStart('move'), 'z');
    expect(modalMoveDelta(s, [50, 50], [[20, 0], [0, -20], [0, 0]], null).delta).toEqual([0, 0, 0]);
  });
  it('a degenerate plane falls back to each axis alone', () => {
    const s = press(modalStart('move'), 'Y');
    const flat: ScreenAxes = [[10, 0], [0, 0], [20, 0]]; // x and z on top of each other
    const r = modalMoveDelta(s, [20, 0], flat, null);
    expect(r.delta.every(Number.isFinite)).toBe(true);
  });
  it('never returns -0', () => {
    const s = press(modalStart('move'), 'x');
    for (const v of modalMoveDelta(s, [-1, 0], FRONT, null).delta) expect(Object.is(v, -0)).toBe(false);
  });
});

describe('modalRotate / modalScale', () => {
  it('rotate: y by default, mouse snapped to 15 or 5 degrees, typed exact', () => {
    expect(modalRotate(modalStart('rotate'), 100, null, false)).toEqual({ axis: 1, degrees: 45 });
    expect(modalRotate(modalStart('rotate'), 100, null, true)).toEqual({ axis: 1, degrees: 50 });
    expect(modalRotate(modalStart('rotate'), -3, null, false)).toEqual({ axis: 1, degrees: 0 });
    expect(modalRotate(press(modalStart('rotate'), 'x'), 0, -90, false)).toEqual({ axis: 0, degrees: -90 });
    expect(Object.is(modalRotate(modalStart('rotate'), 0, null, false).degrees, -0)).toBe(false);
  });
  it('scale: grows with the mouse, typed is a factor, clamped', () => {
    expect(modalScale(0, null, 400)).toBe(1);
    expect(modalScale(100, null, 400)).toBeCloseTo(Math.E, 5);
    expect(modalScale(-100, null, 400)).toBeCloseTo(1 / Math.E, 5);
    expect(modalScale(0, 2, 400)).toBe(2);
    expect(modalScale(0, 500, 400)).toBe(20);
    expect(modalScale(0, 0, 400)).toBe(0.05);
  });
});

describe('modalHud', () => {
  it('shows mode, axis or plane and the typed value', () => {
    expect(modalHud(modalStart('move'))).toBe('Move');
    expect(modalHud(press(modalStart('move'), 'x', '-', '5'))).toBe('Move X  [-5]');
    expect(modalHud(press(modalStart('move'), 'Y'))).toBe('Move XZ');
    expect(modalHud(modalStart('move'), [0, 1])).toBe('Move (XY)');
    expect(modalHud(modalStart('rotate'), [1])).toBe('Rotate (Y)');
    expect(modalHud(press(modalStart('scale'), '2'))).toBe('Scale  [2]');
  });
});

describe('key gates', () => {
  it('modal keys never fire in text fields', () => {
    expect(isTypingTarget({ tagName: 'INPUT', type: 'text' } as unknown as EventTarget)).toBe(true);
    expect(isTypingTarget({ tagName: 'INPUT', type: 'number' } as unknown as EventTarget)).toBe(true);
    expect(isTypingTarget({ tagName: 'TEXTAREA' } as unknown as EventTarget)).toBe(true);
    expect(isTypingTarget({ tagName: 'CANVAS' } as unknown as EventTarget)).toBe(false);
  });
  it('bare modifier keys pass through the modal', () => {
    for (const k of ['Shift', 'Control', 'Alt', 'Meta']) expect(isModifierKey(k)).toBe(true);
    for (const k of ['x', 'Enter', 'Escape', '1']) expect(isModifierKey(k)).toBe(false);
  });
});
