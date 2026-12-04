// ONE place for the mirror plane convention. Every mirror UI (Properties Mirror row, group Mirror row, Sculpt symmetry) converts through here.
//
//   shape.mirror[axis] = VALUE = twice the plane position, in blocks from the origin. Half blocks are allowed, so it is an integer.
//   A cell c reflects to  VALUE - 1 - c  (see reflectPlanes in mods.ts): the plane sits on the cell EDGE at VALUE / 2.
//   Example: value 0 = plane at 0 (cell 0 <-> cell -1); value 2 = plane at 1 (cell 0 <-> cell 1).
//
// The sculpt editor (gen/sculpt.ts mirrorEdit) reflects with c -> SUM - c, so SUM = VALUE - 1. It stores SUM per axis.
// The Mirror MODIFIER (ModStack) derives its own sum from the shape bounds (lo + hi, or 2 * lo - 1) and has no stored plane.

/** UI plane position (blocks, half blocks allowed) -> the stored value (2x, an integer). */
export const planeToValue = (pos: number): number => Math.round(pos * 2);

/** Stored value -> the plane position shown in the UI (blocks). */
export const valueToPlane = (value: number): number => value / 2;

/** Stored value -> the reflection sum used by sculpt symmetry (c -> sum - c). */
export const valueToSum = (value: number): number => value - 1;

/** Reflection sum -> stored value. Inverse of valueToSum. */
export const sumToValue = (sum: number): number => sum + 1;

/** UI plane position -> sculpt reflection sum, through the shared value. */
export const planeToSum = (pos: number): number => valueToSum(planeToValue(pos));

/** Sculpt reflection sum -> UI plane position. */
export const sumToPlane = (sum: number): number => valueToPlane(sumToValue(sum));
