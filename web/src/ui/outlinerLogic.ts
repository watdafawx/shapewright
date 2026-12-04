// Pure helpers of the outliner (parts.ts): selection ranges, reorder, naming, clipboard. No DOM.
//
// Objects are addressed like the gizmo does: MAIN_SEL for the main shape, 0..n-1 for parts. A "row" is the position in the
// list: row 0 is the main shape, row k is part k-1.

import { defaultParams, specs } from '../gen';
import { GROUP_ID, MAX_GROUPS, MAX_NAME, MAX_PARTS, normalize, normalizeShapeName } from '../gen/params';
import type { Group, Operation, Part, ShapeParams } from '../gen/types';
import { MAIN_SEL } from './gizmoLogic';
import { groupIndexById, membersOf, moveToGroup, newGroupId, remapGroupIndices, removeFromGroup } from './groupOps';
import { groupIndexOf, groupSel, isGroupSel } from './groupSel';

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
  if (isMain && old.groups) next.groups = old.groups;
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

// ------------------------------------------------------------------------------------------------ groups (tree rows, selection, drops, clipboard)

/** One line of the outliner tree. `id` is the selection id: MAIN_SEL, a part index, or groupSel(groupIndex). */
export interface OutRow { kind: 'main' | 'group' | 'part'; id: number; part?: number; group?: number; indent: 0 | 1 }

/**
 * The visible outliner rows: main first; then parts in parts[] order. A group's row sits where its first member is, with all its
 * members (in parts[] order) beneath it, indented, unless it is collapsed. Ungrouped parts stay where they are. Empty groups come last.
 */
export function buildRows(params: ShapeParams, collapsed: ReadonlySet<string> = new Set()): OutRow[] {
  const rows: OutRow[] = [{ kind: 'main', id: MAIN_SEL, indent: 0 }];
  const groups = params.groups ?? [];
  const done = new Set<number>();
  params.parts.forEach((part, i) => {
    const gi = groupIndexById(params, part.group);
    if (gi < 0) { rows.push({ kind: 'part', id: i, part: i, indent: 0 }); return; }
    if (done.has(gi)) return;
    done.add(gi);
    rows.push({ kind: 'group', id: groupSel(gi), group: gi, indent: 0 });
    if (collapsed.has(groups[gi].id)) return;
    params.parts.forEach((q, j) => { if (q.group === groups[gi].id) rows.push({ kind: 'part', id: j, part: j, indent: 1 }); });
  });
  groups.forEach((_, gi) => { if (!done.has(gi)) rows.push({ kind: 'group', id: groupSel(gi), group: gi, indent: 0 }); });
  return rows;
}

/** Row ids between two ids (inclusive, either order), in the visible row order. */
export function rangeSelectRows(rows: readonly OutRow[], anchor: number, target: number): number[] {
  const a = rows.findIndex((r) => r.id === anchor), b = rows.findIndex((r) => r.id === target);
  if (b < 0) return [];
  if (a < 0) return [target];
  return rows.slice(Math.min(a, b), Math.max(a, b) + 1).map((r) => r.id);
}

/** Selection in visible row order. */
export function inRowOrder(sel: readonly number[], rows: readonly OutRow[]): number[] {
  const pos = new Map(rows.map((r, k) => [r.id, k]));
  return [...sel].sort((a, b) => (pos.get(a) ?? 1e9) - (pos.get(b) ?? 1e9));
}

/** Selected group indices, ascending. */
export const groupsOf = (sel: readonly number[]): number[] => sel.filter(isGroupSel).map(groupIndexOf).sort((a, b) => a - b);

/** Drops ids that no longer exist (`partCount` parts, `groupCount` groups). */
export function pruneSelectionG(sel: readonly number[], partCount: number, groupCount: number): number[] {
  return sel.filter((x) => x === MAIN_SEL || (x >= 0 && x < partCount) || (isGroupSel(x) && groupIndexOf(x) < groupCount));
}

/** What identifies parts and groups across an undo: part type+name, group ids. */
export interface StructKeys { parts: string[]; groups: string[] }
export const structKeys = (p: ShapeParams): StructKeys => ({ parts: structureKeys(p.parts), groups: (p.groups ?? []).map((g) => g.id) });

/** Like selectionAfterHistory, for selections that include groups (matched by group id at the same index). */
export function selectionAfterHistoryG(sel: readonly number[], primary: number, before: StructKeys, after: StructKeys): { sel: number[]; primary: number } {
  const same = before.parts.length === after.parts.length && before.parts.every((k, i) => k === after.parts[i])
    && before.groups.length === after.groups.length && before.groups.every((k, i) => k === after.groups[i]);
  if (same) return { sel: [...sel], primary };
  const ok = (id: number): boolean => {
    if (isGroupSel(id)) { const g = groupIndexOf(id); return g < after.groups.length && before.groups[g] === after.groups[g]; }
    return id < 0 || (id < after.parts.length && before.parts[id] === after.parts[id]);
  };
  const kept = sel.filter(ok);
  if (!kept.length) return { sel: [MAIN_SEL], primary: MAIN_SEL };
  return { sel: kept, primary: ok(primary) ? primary : kept[kept.length - 1] };
}

/** Selection ids after the group list changed from `before` to `after`: group selections follow their group by id; vanished ones drop. */
export function remapGroupSel(sel: readonly number[], before: readonly Group[] | undefined, after: readonly Group[] | undefined): number[] {
  const out: number[] = [];
  for (const v of sel) {
    if (!isGroupSel(v)) { out.push(v); continue; }
    const [j] = remapGroupIndices([groupIndexOf(v)], before, after);
    if (j !== undefined) out.push(groupSel(j));
  }
  return out;
}

/**
 * Moves parts `ids` to the gap `gap` of parts[] (0 = first, n = after the last) and makes them members of `groupId` (undefined =
 * ungrouped), keeping their world position. Null when nothing would change. `created` = the moved parts' new indices, in order.
 */
export function dropParts(p: ShapeParams, ids: readonly number[], gap: number, groupId: string | undefined): { params: ShapeParams; created: number[] } | null {
  const n = p.parts.length;
  const moving = [...new Set(ids.filter((i) => i >= 0 && i < n))].sort((a, b) => a - b);
  if (!moving.length) return null;
  if (groupId !== undefined && groupIndexById(p, groupId) < 0) return null;
  const order = reorderOrder(n, moving, gap);
  const member = moving.every((i) => p.parts[i].group === groupId);
  if (isIdentity(order) && member) return null;
  const created = moving.map((i) => order.indexOf(i));
  let out: ShapeParams = { ...p, parts: applyOrder(p.parts, order) };
  if (!member) {
    const newIdx = moving.filter((i) => p.parts[i].group !== groupId).map((i) => order.indexOf(i));
    out = groupId === undefined ? removeFromGroup(out, newIdx) : moveToGroup(out, newIdx, groupId);
  } else out = { ...out, parts: out.parts.map((q) => structuredClone(q)) };
  return { params: out, created };
}

/** The parts (and groups) a copy of `sel` carries. A group travels when it is selected or every member is; other members leave it in place. */
export function clipboardPayload(p: ShapeParams, sel: readonly number[]): { parts: Part[]; groups: Group[] } {
  const take = new Set(partsOf(sel));
  const gids = new Set<string>();
  for (const gi of groupsOf(sel)) {
    const g = p.groups?.[gi];
    if (!g) continue;
    gids.add(g.id);
    membersOf(p, g.id).forEach((i) => take.add(i));
  }
  for (const g of p.groups ?? []) {
    const m = membersOf(p, g.id);
    if (m.length && m.every((i) => take.has(i))) gids.add(g.id);
  }
  const parts: Part[] = [];
  for (const i of [...take].sort((a, b) => a - b)) {
    const q = structuredClone(p.parts[i]);
    const g = q.group === undefined ? undefined : p.groups?.find((x) => x.id === q.group);
    if (g && !gids.has(g.id)) { q.x += g.x; q.y += g.y; q.z += g.z; delete q.group; }
    parts.push(q);
  }
  return { parts, groups: (p.groups ?? []).filter((g) => gids.has(g.id)).map((g) => structuredClone(g)) };
}

/**
 * What pasting adds: parts (up to the free room, shifted `d` blocks) and the groups they need, under fresh ids. Parts whose group
 * does not fit (group cap) are pasted ungrouped at their world position. `created` = where the parts land.
 */
export function pastePlan(p: ShapeParams, incoming: readonly Part[], groups: readonly Group[], d: number): { parts: Part[]; groups: Group[]; created: number[]; fit: number } {
  const fit = pasteCapacity(p.parts.length, incoming.length);
  const used = [...(p.groups ?? [])];
  const map = new Map<string, Group>();
  const addGroups: Group[] = [];
  const parts = offsetParts(incoming.slice(0, fit), d);
  for (const q of parts) {
    if (q.group === undefined) continue;
    const src = groups.find((g) => g.id === q.group);
    if (!src) { delete q.group; continue; }
    let g = map.get(src.id);
    if (!g && used.length < MAX_GROUPS) {
      g = { ...structuredClone(src), id: newGroupId(used) };
      map.set(src.id, g); used.push(g); addGroups.push(g);
    }
    if (g) q.group = g.id;
    else { q.x += src.x; q.y += src.y; q.z += src.z; delete q.group; }
  }
  const first = p.parts.length;
  return { parts, groups: addGroups, created: parts.map((_, k) => first + k), fit };
}

/** Clipboard text for parts and the groups they belong to. The old array form when no group travels, so older builds still paste it. */
export function encodeClipboardG(parts: readonly Part[], groups: readonly Group[]): string {
  if (!groups.length) return encodeClipboard(parts.map((q) => { const c = { ...q }; delete c.group; return c; }));
  return CLIP_PREFIX + JSON.stringify({ parts, groups }, (_k, v) => (ArrayBuffer.isView(v) ? Array.from(v as unknown as ArrayLike<number>) : v));
}

/** Parts and groups from clipboard text (old array form: no groups), or null. */
export function decodeClipboardG(text: string | null | undefined): { parts: Part[]; groups: Group[] } | null {
  if (typeof text !== 'string' || !text.startsWith(CLIP_PREFIX)) return null;
  try {
    const raw: unknown = JSON.parse(text.slice(CLIP_PREFIX.length));
    if (Array.isArray(raw)) { const parts = decodeClipboard(text); return parts ? { parts, groups: [] } : null; }
    const o = raw as { parts?: unknown; groups?: unknown } | null;
    if (!o || !Array.isArray(o.parts) || !o.parts.length) return null;
    const parts = decodeClipboard(CLIP_PREFIX + JSON.stringify(o.parts));
    if (!parts) return null;
    // decodeClipboard drops Part.group: put it back
    parts.forEach((q, i) => { const g = (o.parts as { group?: unknown }[])[i]?.group; if (typeof g === 'string' && GROUP_ID.test(g)) q.group = g; });
    const gs = normalize({ ...defaultParams('BOX'), parts: [{ ...parts[0] }], groups: Array.isArray(o.groups) ? (o.groups as Group[]) : [] }).groups ?? [];
    return { parts: parts.map((q) => { if (q.group !== undefined && !gs.some((g) => g.id === q.group)) { const c = { ...q }; delete c.group; return c; } return q; }), groups: gs };
  } catch { return null; }
}

// ------------------------------------------------------------------------------------------------ selection across undo / redo (index mapping)

/**
 * What the outliner remembers of a project to carry its selection across undo / redo. There is no stable part id in the
 * schema, so parts are matched by comparing before / after: `parts` = a fingerprint of the whole part, `keys` = type|name only.
 */
export interface HistorySnap { parts: string[]; keys: string[]; groups: string[] }

/** Long strings (sculpt codes, schematic names, formulas) are cut to head + tail + length: cheap, still tells edits apart. */
const brief = (_k: string, v: unknown): unknown => {
  if (ArrayBuffer.isView(v)) return Array.from(v as unknown as ArrayLike<number>);
  return typeof v === 'string' && v.length > 96 ? `${v.length}:${v.slice(0, 40)}:${v.slice(-40)}` : v;
};

export function historySnap(p: ShapeParams): HistorySnap {
  return { parts: p.parts.map((q) => JSON.stringify(q, brief)), keys: structureKeys(p.parts), groups: (p.groups ?? []).map((g) => g.id) };
}

/**
 * Which new index each old part index became (-1 = gone). Rules, in order:
 *  1. the common prefix and suffix of identical parts keep their index (the usual undo of an add / delete at one spot);
 *  2. in the middle, identical parts are paired, preferring the same index, then the nearest unused one (reorders, moves);
 *  3. what is left pairs by the same index when type and name still match (an in-place edit of the part).
 */
export function mapPartIndices(before: HistorySnap, after: HistorySnap): number[] {
  const n = before.parts.length, m = after.parts.length;
  const out = new Array<number>(n).fill(-1);
  const used = new Array<boolean>(m).fill(false);
  let pre = 0;
  while (pre < n && pre < m && before.parts[pre] === after.parts[pre]) { out[pre] = pre; used[pre] = true; pre++; }
  let suf = 0;
  while (suf < n - pre && suf < m - pre && before.parts[n - 1 - suf] === after.parts[m - 1 - suf]) { out[n - 1 - suf] = m - 1 - suf; used[m - 1 - suf] = true; suf++; }
  for (let i = pre; i < n - suf; i++) {
    let best = -1;
    for (let j = pre; j < m - suf; j++) {
      if (used[j] || after.parts[j] !== before.parts[i]) continue;
      if (best < 0 || Math.abs(j - i) < Math.abs(best - i)) best = j;
    }
    if (best >= 0) { out[i] = best; used[best] = true; }
  }
  for (let i = pre; i < n - suf; i++) {
    if (out[i] < 0 && i < m && !used[i] && before.keys[i] === after.keys[i]) { out[i] = i; used[i] = true; }
  }
  return out;
}

/** Selection after undo / redo replaced the project: parts follow mapPartIndices, groups follow their id. Falls back to main when nothing is left. */
export function selectionAfterHistoryMap(sel: readonly number[], primary: number, before: HistorySnap, after: HistorySnap): { sel: number[]; primary: number } {
  const map = mapPartIndices(before, after);
  const to = (id: number): number | undefined => {
    if (isGroupSel(id)) { const gid = before.groups[groupIndexOf(id)]; const j = gid === undefined ? -1 : after.groups.indexOf(gid); return j < 0 ? undefined : groupSel(j); }
    if (id < 0) return id;
    const j = map[id];
    return j === undefined || j < 0 ? undefined : j;
  };
  const kept: number[] = [];
  for (const id of sel) { const t = to(id); if (t !== undefined && !kept.includes(t)) kept.push(t); }
  if (!kept.length) return { sel: [MAIN_SEL], primary: MAIN_SEL };
  const pm = to(primary);
  return { sel: kept, primary: pm !== undefined ? pm : kept[kept.length - 1] };
}
