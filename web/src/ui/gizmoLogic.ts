// Pure logic behind the part gizmo (no DOM, no three): what to outline and ghost, which transform modes a shape allows,
// drag readout text, when part boxes need recomputing and the typing-target key gate. Tested in tests/gizmo-logic.test.ts.

import { defaultLabelColor } from '../render/mesh';
import type { GizmoMode } from '../render/gizmo';
import type { ShapeParams } from '../gen/types';

export type Box = { lo: number[]; hi: number[] } | null;

/** selection value for the main shape (-1 is nothing) */
export const MAIN_SEL = -2;

/** Shape types that have no size to scale (their extent comes from cells or text). */
const NO_SCALE = new Set(['SCULPT', 'SCHEMATIC', 'TEXT']);

/** Why `mode` cannot be used on the selected shape, or null when it can. */
export function modeBlockReason(mode: GizmoMode, shape: Pick<ShapeParams, 'type'> | null, isMain: boolean, partCount: number): string | null {
  if (!shape) return null;
  if (mode === 'scale' && NO_SCALE.has(shape.type)) return `${shape.type === 'TEXT' ? 'Text' : shape.type === 'SCULPT' ? 'Sculpts' : 'Schematics'} have no size to scale`;
  if (mode === 'move' && isMain && partCount === 0) return 'The main shape is the origin: add a part to move things around it';
  return null;
}

/** Skips fields that never change where a box sits (block names, camouflage), so palette and name edits do not recompute boxes. */
export function geometrySignature(params: ShapeParams): string {
  return JSON.stringify(params, (k, v) => (k === 'block' || k === 'camo' || k === 'centerBlock' ? undefined : v));
}

/** True for elements the user types into: hotkeys must not fire there. */
export function isTypingTarget(t: EventTarget | null): boolean {
  const el = t as { tagName?: string; isContentEditable?: boolean } | null;
  if (!el || typeof el.tagName !== 'string') return false;
  const tag = el.tagName.toLowerCase();
  return tag === 'input' || tag === 'textarea' || tag === 'select' || el.isContentEditable === true;
}

export interface OverlayItem {
  /** part index, or MAIN_SEL */
  index: number;
  lo: number[];
  /** inclusive cell box turned into the world box lo..hi+1 by the renderer */
  hi: number[];
  color: number;
  /** a cutter ghost: fill + edges, pickable */
  ghost: boolean;
  selected: boolean;
}

export const CUTTER_COLORS = { SUBTRACT: 0xff4d4f, INTERSECT: 0xffa940 } as const;

/**
 * What to draw over the model: a coloured box around the selection and a red / orange ghost box for every visible
 * SUBTRACT / INTERSECT part (they add no blocks, so nothing else shows them). Hidden objects show nothing, but a hidden main shape does not hide its visible parts.
 * `boxes` is partBoxes(): parts first, the main shape last.
 */
export function overlayItems(params: ShapeParams, boxes: Box[], selected: number): OverlayItem[] {
  const out: OverlayItem[] = [];
  const n = params.parts.length;
  params.parts.forEach((part, i) => {
    const b = boxes[i];
    if (!b || part.shape.hidden) return;
    const cutter = part.operation === 'SUBTRACT' ? CUTTER_COLORS.SUBTRACT : part.operation === 'INTERSECT' ? CUTTER_COLORS.INTERSECT : 0;
    const sel = selected === i;
    if (cutter) out.push({ index: i, lo: b.lo, hi: b.hi, color: cutter, ghost: true, selected: sel });
    if (sel) out.push({ index: i, lo: b.lo, hi: b.hi, color: defaultLabelColor(i), ghost: false, selected: true });
  });
  const mb = boxes[n];
  if (selected === MAIN_SEL && mb && !params.hidden) out.push({ index: MAIN_SEL, lo: mb.lo, hi: mb.hi, color: defaultLabelColor(-1), ghost: false, selected: true });
  return out;
}

/** Whether the voxel (x,y,z) lies inside an inclusive cell box. */
export function inBox(b: { lo: number[]; hi: number[] }, x: number, y: number, z: number): boolean {
  return x >= b.lo[0] && x <= b.hi[0] && y >= b.lo[1] && y <= b.hi[1] && z >= b.lo[2] && z <= b.hi[2];
}

const AXES = ['X', 'Y', 'Z'];
const signed = (v: number): string => (v > 0 ? `+${v}` : `${v}`);

/** Text next to the cursor while dragging: `+4 X`, `+30°`, `Size 18`. */
export function dragReadout(mode: GizmoMode, axis: number, applied: number, extra?: { total?: number }): string {
  if (mode === 'move') return `${signed(applied)} ${AXES[axis]}`;
  if (mode === 'rotate') return `${signed(applied)}°${extra?.total !== undefined ? ` (${extra.total}°)` : ''} ${AXES[axis]}`;
  return `Size ${applied} (uniform)`;
}

/**
 * Latest-wins runner for an async job: while one run is in flight, further requests only mark it dirty and run once
 * more (with whatever state is current) when it finishes.
 */
export class LatestWins {
  private busy = false;
  private dirty = false;
  constructor(private job: () => Promise<void>) {}
  request(): void {
    if (this.busy) { this.dirty = true; return; }
    this.busy = true;
    void this.job().catch(() => { /* the job reports its own failures */ }).finally(() => {
      this.busy = false;
      if (this.dirty) { this.dirty = false; this.request(); }
    });
  }
}
