// Pure helpers of the outliner (parts.ts): selection ranges, reorder, naming, clipboard. No DOM.
//
// Objects are addressed like the gizmo does: MAIN_SEL for the main shape, 0..n-1 for parts. A "row" is the position in the
// list: row 0 is the main shape, row k is part k-1.

import { defaultParams, specs } from '../gen';
import { MAX_NAME, MAX_PARTS, normalize, normalizeShapeName } from '../gen/params';
import type { Operation, Part, ShapeParams } from '../gen/types';
import { MAIN_SEL } from './gizmoLogic';

export { MAIN_SEL, MAX_NAME, MAX_PARTS, normalizeShapeName };

export const CLIP_PREFIX = 'shapewright-parts:';

export const rowOf = (id: number): number => (id === MAIN_SEL ? 0 : id + 1);
export const idOf = (row: number): number => (row === 0 ? MAIN_SEL : row - 1);

/** Objects between two list positions (inclusive, either order), in list order. */
export function rangeSelect(anchor: number, target: number, count: number): number[] {
  const a = Math.max(0, Math.min(count, rowOf(anchor))), b = Math.max(0, Math.min(count, rowOf(target)));
  const out: number[] = [];
  for (let r = Math.min(a, b); r <= Math.max(a, b); r++) out.push(idOf(r));
  return out;
}

/** Ctrl+click: the selection with `id` added or removed. */
export function toggleSelection(sel: readonly number[], id: number): number[] {
  return sel.includes(id) ? sel.filter((x) => x !== id) : [...sel, id];
}

/** Drops ids that no longer exist (`partCount` parts). */
export function pruneSelection(sel: readonly number[], partCount: number): number[] {
  return sel.filter((x) => x === MAIN_SEL || (x >= 0 && x < partCount));
}

/** Selection in list order (main first). */
export const inListOrder = (sel: readonly number[]): number[] => [...sel].sort((a, b) => rowOf(a) - rowOf(b));

/** Selected parts only, ascending. */
export const partsOf = (sel: readonly number[]): number[] => inListOrder(sel).filter((x) => x >= 0);

/**
 * New part order after moving `moving` (part indices) to the gap `gap` (0 = before the first part, n = after the last).
 * The moved parts keep their relative order. Returns `order[newIndex] = oldIndex`.
 */
export function reorderOrder(n: number, moving: readonly number[], gap: number): number[] {
  const set = new Set(moving.filter((i) => i >= 0 && i < n));
  const g = Math.max(0, Math.min(n, gap));
  const head: number[] = [], tail: number[] = [];
  for (let i = 0; i < n; i++) {
    if (set.has(i)) continue;
    (i < g ? head : tail).push(i);
  }
  return [...head, ...[...set].sort((a, b) => a - b), ...tail];
}

export const isIdentity = (order: readonly number[]): boolean => order.every((v, i) => v === i);
export const applyOrder = <T>(items: readonly T[], order: readonly number[]): T[] => order.map((i) => items[i]);

/** Where the given old part indices ended up after `order` was applied (main stays main). */
export function remapAfterOrder(ids: readonly number[], order: readonly number[]): number[] {
  return ids.map((id) => (id < 0 ? id : order.indexOf(id)));
}

/** How many of `incoming` pasted parts fit next to `existing` ones. */
export function pasteCapacity(existing: number, incoming: number, max = MAX_PARTS): number {
  return Math.max(0, Math.min(incoming, max - existing));
}

/** Duplicating several parts in place: copies go right after their source. `room` limits the count (first ones win). */
export function duplicatePlan(sorted: readonly number[], room: number): { sources: number[]; created: number[] } {
  const sources = sorted.slice(0, Math.max(0, room));
  // inserting from the highest source down: the copy of source j lands at source + 1 + (copies inserted before it)
  return { sources, created: sources.map((s, j) => s + 1 + j) };
}

/** Selection after deleting parts: the spot of the first deleted one, or main when nothing is left. */
export function afterDelete(deleted: readonly number[], remaining: number): number {
  if (!remaining) return MAIN_SEL;
  return Math.min(Math.min(...deleted), remaining - 1);
}

const plural = (n: number, word: string): string => `${n} ${word}${n === 1 ? '' : 's'}`;
/** Undo label: "Delete part" for one, "Delete 3 parts" for many. */
export const countLabel = (verb: string, n: number, word = 'part'): string => (n === 1 ? `${verb} ${word}` : `${verb} ${plural(n, word)}`);

/** What a row (and the properties title) show: the custom name, else `Main: Shape` / `n. Shape`. */
export function displayName(custom: string | undefined, row: number, shapeLabel: string): string {
  return custom || (row === 0 ? `Main: ${shapeLabel}` : `${row}. ${shapeLabel}`);
}

// ------------------------------------------------------------------------------------------------ shape change, placement, history

const FIXED_SIZE = (t: string): boolean => t === 'SCHEMATIC' || t === 'TEXT';

/**
 * `old` turned into another shape type. Keeps the name, hidden flag, modifiers, mirror, size (unless either side has no size),
 * hollow (when the new type can) and, for the main shape, its parts and centre block. One policy for the left picker and the part picker.
 */
export function reshape(old: ShapeParams, type: string, isMain: boolean): ShapeParams {
  const next = defaultParams(type);
  if (!FIXED_SIZE(old.type) && !FIXED_SIZE(type)) next.size = old.size;
  next.hollow = old.hollow && !!specs.find((s) => s.name === type)?.hollowable;
  next.parts = isMain ? old.parts : [];
  if (isMain) next.centerBlock = old.centerBlock;
  if (old.mods) next.mods = old.mods;
  if (old.mirror) next.mirror = old.mirror;
  if (old.hidden) next.hidden = true;
  if (old.name) next.name = old.name;
  return next;
}

/** Size and +X offset of a new part so it sits visibly beside the main shape instead of inside it. */
export function newPartPlacement(mainSize: number, limit = 512): { size: number; x: number } {
  const size = Math.max(2, Math.round(mainSize / 2));
  return { size, x: Math.max(-limit, Math.min(limit, Math.round(mainSize / 2 + size / 2))) };
}

/** What identifies a part across an undo (type and name only: edits to other fields keep the selection). */
export const structureKeys = (parts: readonly Part[]): string[] => parts.map((p) => `${p.shape.type}|${p.shape.name ?? ''}`);

/**
 * Selection after undo / redo replaced the project. Part ids whose key at the same index changed (or that vanished) are dropped
 * so the selection never silently lands on a different object. Falls back to the main shape when nothing is left.
 */
export function selectionAfterHistory(sel: readonly number[], primary: number, before: readonly string[], after: readonly string[]): { sel: number[]; primary: number } {
  if (before.length === after.length && before.every((k, i) => k === after[i])) return { sel: [...sel], primary };
  const ok = (id: number): boolean => id < 0 || (id < after.length && before[id] === after[id]);
  const kept = sel.filter(ok);
  if (!kept.length) return { sel: [MAIN_SEL], primary: MAIN_SEL };
  return { sel: kept, primary: ok(primary) ? primary : kept[kept.length - 1] };
}

// ------------------------------------------------------------------------------------------------ clipboard

/** Clipboard text for the copied parts (typed arrays become plain arrays). */
export function encodeClipboard(parts: readonly Part[]): string {
  return CLIP_PREFIX + JSON.stringify(parts, (_k, v) => (ArrayBuffer.isView(v) ? Array.from(v as unknown as ArrayLike<number>) : v));
}

const OPS: Operation[] = ['UNITE', 'SUBTRACT', 'INTERSECT', 'EXCLUDE'];

/** Parts from clipboard text, or null when it is not ours or is damaged. Every shape is normalised (so unknown types throw away the whole paste). */
export function decodeClipboard(text: string | null | undefined): Part[] | null {
  if (typeof text !== 'string' || !text.startsWith(CLIP_PREFIX)) return null;
  try {
    const raw: unknown = JSON.parse(text.slice(CLIP_PREFIX.length));
    if (!Array.isArray(raw) || !raw.length) return null;
    const out: Part[] = [];
    for (const item of raw.slice(0, MAX_PARTS)) {
      const o = item as Partial<Part> | null;
      if (!o || typeof o !== 'object' || !o.shape || typeof o.shape !== 'object' || typeof o.shape.type !== 'string') return null;
      const num = (v: unknown, d: number): number => (typeof v === 'number' && Number.isFinite(v) ? Math.round(v) : d);
      out.push({
        shape: normalize({ ...o.shape, parts: [] }),
        operation: OPS.includes(o.operation as Operation) ? (o.operation as Operation) : 'UNITE',
        x: num(o.x, 0), y: num(o.y, 0), z: num(o.z, 0),
        block: typeof o.block === 'string' ? o.block : '', repeat: num(o.repeat, 1), camo: typeof o.camo === 'string' ? o.camo : '',
      });
    }
    return out;
  } catch { return null; }
}

/** Copies of `parts` shifted by `d` blocks on every axis. */
export function offsetParts(parts: readonly Part[], d: number): Part[] {
  return parts.map((p) => ({ ...JSON.parse(JSON.stringify({ ...p, shape: { ...p.shape, path: Array.from(p.shape.path) } })) as Part, x: p.x + d, y: p.y + d, z: p.z + d }));
}
