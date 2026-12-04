// Touch mode of the 3D view: one finger either orbits the camera ("orbit") or is left to the gizmo / sculpt tools ("edit").
// Two fingers always pan and pinch-zoom. The toggle is only offered on coarse pointers (phones, tablets).

import * as THREE from 'three';

export type TouchMode = 'orbit' | 'edit';
export const TOUCH_KEY = 'shapewright.touchmode';
export const COARSE_QUERY = '(pointer: coarse)';

export function parseTouchMode(v: string | null | undefined): TouchMode { return v === 'edit' ? 'edit' : 'orbit'; }

/**
 * OrbitControls `touches` mapping for a mode. `-1` = finger unused (the pointer events then reach the gizmo / sculpt
 * tools). Edit only applies on coarse pointers, so a mouse-first device that once stored 'edit' still orbits normally.
 */
export function touchBindings(mode: TouchMode, coarse: boolean): { ONE: number; TWO: number } {
  const one = coarse && mode === 'edit' ? -1 : THREE.TOUCH.ROTATE;
  return { ONE: one, TWO: THREE.TOUCH.DOLLY_PAN };
}

export function touchModeLabel(mode: TouchMode): { text: string; aria: string; title: string } {
  return mode === 'edit'
    ? { text: 'Edit', aria: 'Touch mode: Edit. One finger works the gizmo and sculpt tools. Press to switch to Orbit.', title: 'Touch: one finger edits (gizmo, sculpt). Two fingers still pan and zoom. Tap to orbit with one finger instead.' }
    : { text: 'Orbit', aria: 'Touch mode: Orbit. One finger orbits the view. Press to switch to Edit.', title: 'Touch: one finger orbits. Two fingers pan and zoom. Tap to edit with one finger instead (gizmo, sculpt).' };
}

/**
 * Counts the fingers currently down on the view (touch pointers only; a mouse or pen never counts). A second finger landing
 * during a gizmo or sculpt drag in Edit touch mode means the user wants to pinch or pan: the drag is cancelled and the camera
 * gets the gesture.
 */
export class TouchTracker {
  private ids = new Set<number>();

  /** a pointer went down; returns how many fingers are down now */
  down(e: { pointerId: number; pointerType: string }): number {
    if (e.pointerType === 'touch') this.ids.add(e.pointerId);
    return this.ids.size;
  }

  up(e: { pointerId: number }): void { this.ids.delete(e.pointerId); }

  get count(): number { return this.ids.size; }

  clear(): void { this.ids.clear(); }
}

/** a drag must be cancelled when a second finger is down */
export const secondFingerCancels = (fingers: number): boolean => fingers >= 2;
