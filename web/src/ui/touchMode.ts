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
