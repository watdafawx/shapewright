// Pure helpers of the sculpt Scale (S) and Move soft (G) modals: typed numbers, X / Y / Z axis keys, the mouse mapping and
// the falloff radius wheel. No DOM, so the key handling is unit tested without a browser (tests/sculpt-scale.test.ts).

import { DIRS } from '../gen/sculpt';
import { FALLOFF_MAX, SCALE_MAX, SCALE_MIN, type AxisMask } from '../gen/sculptProportional';

export type PropKind = 'scale' | 'moveSoft';

/** the axis key state of a modal: `axis` 0 x, 1 y, 2 z or -1 for none; `exclude` (Shift) means every axis but that one */
export interface AxisState { axis: number; exclude: boolean }
export const NO_AXIS: AxisState = { axis: -1, exclude: false };

/** 0 / 1 / 2 for the x / y / z key (any case), else -1 */
export function axisOfKey(key: string): number {
  const k = key.toLowerCase();
  return k === 'x' ? 0 : k === 'y' ? 1 : k === 'z' ? 2 : -1;
}

/** The axis state after an X / Y / Z key. Pressing the same key again clears it, like Blender. Null for any other key. */
export function nextAxisState(cur: AxisState, key: string, shift: boolean): AxisState | null {
  const axis = axisOfKey(key);
  if (axis < 0) return null;
  return cur.axis === axis && cur.exclude === shift ? NO_AXIS : { axis, exclude: shift };
}

/** the axes a scale uses: the default (`auto`) until an axis key was pressed, then only that axis, or all but it with Shift */
export function scaleAxes(st: AxisState, auto: AxisMask): AxisMask {
  if (st.axis < 0) return auto;
  return st.exclude ? [st.axis !== 0, st.axis !== 1, st.axis !== 2] : [st.axis === 0, st.axis === 1, st.axis === 2];
}

/** The move offset for `n` blocks: along the chosen world axis, or along the selection's normal direction (0..5) by default. */
export function moveVector(st: AxisState, normalDir: number, n: number): [number, number, number] {
  const v = [0, 0, 0];
  if (st.axis >= 0) v[st.axis] = n;
  else if (DIRS[normalDir]) for (let a = 0; a < 3; a++) v[a] = DIRS[normalDir][a] * n;
  return [v[0], v[1], v[2]];
}

/** the text of the axis for the status line: "", "X", "not X" */
export function axisText(st: AxisState): string {
  return st.axis < 0 ? '' : `${st.exclude ? 'not ' : ''}${'XYZ'[st.axis]}`;
}

/**
 * The typed number after a key: digits and one '.', '-' flips the sign, Backspace deletes. Null when the key is not a typing
 * key (the caller then looks at it for other jobs). At most 8 characters.
 */
export function typedEdit(typed: string, key: string): string | null {
  if (key === 'Backspace') return typed.slice(0, -1);
  if (key === '-') return typed.startsWith('-') ? typed.slice(1) : `-${typed}`;
  if (key === '.' || key === ',') return typed.includes('.') || typed.length >= 8 ? typed : `${typed === '' || typed === '-' ? `${typed}0` : typed}.`;
  if (/^[0-9]$/.test(key)) return typed.length >= 8 ? typed : typed + key;
  return null;
}

/** the number a typed string means, or null while it is empty / just a sign / a trailing dot only */
export function parseTyped(typed: string): number | null {
  if (!/^-?\d*\.?\d*$/.test(typed) || typed === '' || typed === '-' || typed === '.' || typed === '-.') return null;
  const n = Number(typed);
  return Number.isFinite(n) ? n : null;
}

/** a typed scale factor limited to what a scale takes */
export function clampFactor(f: number): number { return Math.min(SCALE_MAX, Math.max(SCALE_MIN, f)); }

/** screen distance below which the start of a drag is too close to the pivot to measure against */
export const MIN_PIVOT_PX = 40;

/**
 * Scale factor from the mouse, like Blender: the distance of the pointer from the pivot (on screen) over the distance where
 * the drag started. Two decimals. 1 when the start cannot be measured.
 */
export function factorFromMouse(pivot: readonly [number, number], start: readonly [number, number], cur: readonly [number, number]): number {
  const d0 = Math.max(MIN_PIVOT_PX, Math.hypot(start[0] - pivot[0], start[1] - pivot[1]));
  const d1 = Math.hypot(cur[0] - pivot[0], cur[1] - pivot[1]);
  const f = d1 / d0;
  return Number.isFinite(f) ? Math.round(clampFactor(f) * 100) / 100 : 1;
}

/** Whole blocks of move from the mouse: the pointer's travel along the screen direction of one block (px), rounded. 0 when the direction is degenerate. */
export function blocksFromMouse(dx: number, dy: number, dir: readonly [number, number]): number {
  const len2 = dir[0] * dir[0] + dir[1] * dir[1];
  if (len2 < 1e-9) return 0;
  return Math.round((dx * dir[0] + dy * dir[1]) / len2);
}

/** The falloff radius after a wheel notch (up grows by one block, Shift by five), kept within 0..FALLOFF_MAX. */
export function wheelRadius(radius: number, deltaY: number, shift: boolean): number {
  if (!deltaY) return radius;
  const step = shift ? 5 : 1;
  return Math.min(FALLOFF_MAX, Math.max(0, Math.round(radius) + (deltaY < 0 ? step : -step)));
}
