// Blender-style modal transforms (G move, R rotate, S scale): pure state machine and maths, no DOM, no three.
// Keys: X / Y / Z constrain to an axis (Shift+axis = the plane without it, or for scale every axis but it; the same key again clears it), digits, '.', '-'
// (flips the sign) and Backspace type an exact value, Enter commits, Esc cancels. The mouse (distance from where the
// transform began) drives the value until something is typed. PartGizmo owns the wiring. Tested in tests/modal-transform.test.ts.

export type ModalMode = 'move' | 'rotate' | 'scale';

export interface ModalState {
  mode: ModalMode;
  /** -1 free; 0 x, 1 y, 2 z */
  axis: -1 | 0 | 1 | 2;
  /** with an axis: the plane that leaves this axis out (move only) */
  plane: boolean;
  /** what was typed so far ('' none) */
  text: string;
}

export const modalStart = (mode: ModalMode): ModalState => ({ mode, axis: -1, plane: false, text: '' });

export type ModalKey = { kind: 'state'; state: ModalState } | { kind: 'commit' } | { kind: 'cancel' } | null;

const MAX_TEXT = 9;

/** One key press in the modal. null: the key means nothing here (the caller still swallows it). */
export function modalKey(s: ModalState, key: string, shift: boolean): ModalKey {
  if (key === 'Enter') return { kind: 'commit' };
  if (key === 'Escape') return { kind: 'cancel' };
  const next = (patch: Partial<ModalState>): ModalKey => ({ kind: 'state', state: { ...s, ...patch } });
  if (key === 'Backspace') return s.text ? next({ text: s.text.slice(0, -1) }) : null;
  if (/^[0-9]$/.test(key)) return s.text.replace('-', '').length >= MAX_TEXT ? null : next({ text: s.text + key });
  if (key === '.' || key === ',') return s.text.includes('.') ? null : next({ text: (s.text === '' || s.text === '-' ? s.text + '0' : s.text) + '.' });
  if (key === '-') return next({ text: s.text.startsWith('-') ? s.text.slice(1) : `-${s.text}` });
  const axis = key.length === 1 ? 'xyz'.indexOf(key.toLowerCase()) : -1;
  if (axis >= 0) {
    // move: the axis, or (Shift) the plane without it. scale: the axis alone, or (Shift) every axis but it; rotate: the axis it turns about
    const plane = shift && s.mode !== 'rotate';
    if (s.axis === axis && s.plane === plane) return next({ axis: -1, plane: false });
    return next({ axis: axis as 0 | 1 | 2, plane });
  }
  return null;
}

/** The number typed so far, or null while there is none (empty, '-', '.', '-.'). */
export function typedValue(text: string): number | null {
  if (!/\d/.test(text)) return null;
  const v = Number(text);
  return Number.isFinite(v) ? v : null;
}

/** Screen pixels one block along x, y and z covers at the gizmo (client pixels, y down). */
export type ScreenAxes = readonly [readonly [number, number], readonly [number, number], readonly [number, number]];

const len2 = (v: readonly [number, number]): number => v[0] * v[0] + v[1] * v[1];

/** the axes a move is free in: the constraint, else the plane that faces the camera most (leaves out the axis that points into the screen) */
export function moveAxes(s: ModalState, screen: ScreenAxes): number[] {
  if (s.axis >= 0) return s.plane ? [0, 1, 2].filter((a) => a !== s.axis) : [s.axis];
  let into = 0;
  for (let a = 1; a < 3; a++) if (len2(screen[a]) < len2(screen[into])) into = a;
  return [0, 1, 2].filter((a) => a !== into);
}

/**
 * World move in whole blocks for a mouse offset `mouse` (px from where the move began). Typed values win over the mouse:
 * the number is the move along every axis the move is free in, except when no axis was chosen (then x only).
 */
export function modalMoveDelta(s: ModalState, mouse: readonly [number, number], screen: ScreenAxes, typed: number | null): { delta: [number, number, number]; axes: number[] } {
  const axes = moveAxes(s, screen);
  const delta: [number, number, number] = [0, 0, 0];
  if (typed !== null) {
    const use = s.axis < 0 ? [0] : axes;
    for (const a of use) delta[a] = Math.round(typed);
    return { delta: delta.map((v) => v + 0) as [number, number, number], axes: s.axis < 0 ? [0] : axes };
  }
  if (axes.length === 1) {
    const v = screen[axes[0]];
    const d = len2(v);
    delta[axes[0]] = d > 1e-6 ? (mouse[0] * v[0] + mouse[1] * v[1]) / d : 0;
  } else {
    const [a, b] = axes;
    const sa = screen[a], sb = screen[b];
    const det = sa[0] * sb[1] - sa[1] * sb[0];
    if (Math.abs(det) > 1e-6) {
      delta[a] = (mouse[0] * sb[1] - mouse[1] * sb[0]) / det;
      delta[b] = (sa[0] * mouse[1] - sa[1] * mouse[0]) / det;
    } else {
      for (const k of [a, b]) { const d = len2(screen[k]); delta[k] = d > 1e-6 ? (mouse[0] * screen[k][0] + mouse[1] * screen[k][1]) / d : 0; }
    }
  }
  return { delta: delta.map((v) => Math.round(v) + 0) as [number, number, number], axes };
}

/** Degrees to turn (about the chosen axis, y when none): typed exactly, else half a degree per pixel to the right, snapped to 15° (5° with `fine`). */
export function modalRotate(s: ModalState, mouseDx: number, typed: number | null, fine: boolean): { axis: 0 | 1 | 2; degrees: number } {
  const axis = (s.axis < 0 ? 1 : s.axis) as 0 | 1 | 2;
  if (typed !== null) return { axis, degrees: Math.round(typed) + 0 };
  const step = fine ? 5 : 15;
  return { axis, degrees: Math.round((mouseDx * 0.5) / step) * step + 0 };
}

/** Scale factor: the typed number, else grows with the mouse moving right (a quarter of the view height per factor e). Clamped like the gizmo. */
export function modalScale(mouseDx: number, typed: number | null, viewHeight: number): number {
  const f = typed !== null ? typed : Math.exp(mouseDx / (0.25 * (viewHeight || 600)));
  return Math.min(20, Math.max(0.05, f));
}

/** Axes a scale gesture stretches: the chosen one, or (Shift) every axis but it, or all three (uniform) when none was chosen. */
export function modalScaleAxes(s: ModalState): number[] {
  if (s.axis < 0) return [0, 1, 2];
  return s.plane ? [0, 1, 2].filter((a) => a !== s.axis) : [s.axis];
}

/** Per-axis relative factors for a scale gesture: `f` on the axes it stretches, 1 on the rest. */
export function modalScaleFactors(s: ModalState, f: number): [number, number, number] {
  const ax = modalScaleAxes(s);
  return [0, 1, 2].map((a) => (ax.includes(a) ? f : 1)) as [number, number, number];
}

const NAMES: Record<ModalMode, string> = { move: 'Move', rotate: 'Rotate', scale: 'Scale' };

/** First part of the HUD line: mode, axis or plane and what was typed, e.g. `Move X  [-5]`, `Move XZ`, `Rotate Y`, `Scale [2]`. */
export function modalHud(s: ModalState, axes: readonly number[] = []): string {
  const ax = s.axis >= 0 ? (s.plane ? 'XYZ'.split('').filter((_, a) => a !== s.axis).join('') : 'XYZ'[s.axis]) : axes.length ? `(${axes.map((a) => 'XYZ'[a]).join('')})` : '';
  return `${NAMES[s.mode]}${ax ? ` ${ax}` : ''}${s.text ? `  [${s.text}]` : ''}`;
}

/**
 * Whether a key belongs to a running modal transform (the caller swallows only these; every other key, such as the view
 * presets' letters or F, goes on to its usual handler). The digits always belong to it: they type the value. Keys held with
 * Ctrl / Meta / Alt are never the modal's (undo, browser shortcuts).
 */
export function modalOwnsKey(key: string, ctrlOrMetaOrAlt = false): boolean {
  if (ctrlOrMetaOrAlt) return false;
  if (key === 'Enter' || key === 'Escape' || key === 'Backspace' || key === '.' || key === ',' || key === '-') return true;
  if (/^[0-9]$/.test(key)) return true;
  return key.length === 1 && 'grsxyz'.includes(key.toLowerCase());
}
