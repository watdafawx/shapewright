// Pure group edits on ShapeParams for the outliner. Every function returns NEW params (the input is never touched) and
// leaves them normalize-safe. No DOM. A part belongs to a group through Part.group (the group id); the group itself carries
// the shared offset / mods / mirror / repeat / operation (see gen/types.ts). Order in parts[] is the op order: nothing here reorders it.

import { MAX_GROUPS, MAX_PARTS, normalizeShapeName } from '../gen/params';
import type { Group, Operation, Part, ShapeParams } from '../gen/types';

export { MAX_GROUPS };

const clone = <T>(v: T): T => structuredClone(v);

/** Name shown for a group: its custom name, else `Group n` (n = position, 1-based). */
export const groupLabel = (g: Group, index: number): string => g.name || `Group ${index + 1}`;

export const groupIndexById = (p: ShapeParams, id: string | undefined): number => (id === undefined ? -1 : (p.groups ?? []).findIndex((g) => g.id === id));

/** Part indices that belong to group `id`, ascending. */
export const membersOf = (p: ShapeParams, id: string): number[] => p.parts.flatMap((q, i) => (q.group === id ? [i] : []));

/** Next free id: g1, g2, ... */
export function newGroupId(groups: readonly Group[] | undefined): string {
  const used = new Set((groups ?? []).map((g) => g.id));
  for (let n = 1; ; n++) if (!used.has(`g${n}`)) return `g${n}`;
}

/** Default name "Group n" that no other group uses. */
export function newGroupName(groups: readonly Group[] | undefined): string {
  const used = new Set((groups ?? []).map((g) => g.name));
  for (let n = (groups?.length ?? 0) + 1; ; n++) if (!used.has(`Group ${n}`)) return `Group ${n}`;
}

/** Why `partIndices` cannot become a new group, or '' when they can. */
export function groupBlocker(p: ShapeParams, partIndices: readonly number[]): string {
  if (!partIndices.some((i) => i >= 0 && i < p.parts.length)) return 'Select one or more parts to group.';
  if ((p.groups?.length ?? 0) >= MAX_GROUPS) return `Group limit reached (${MAX_GROUPS}).`;
  return '';
}

const offsetOf = (g: Group | undefined): [number, number, number] => (g ? [g.x, g.y, g.z] : [0, 0, 0]);

/** Moves a part from group `from` to group `to` (undefined = root) without changing where it ends up in the build. */
function rehome(part: Part, from: Group | undefined, to: Group | undefined): void {
  const a = offsetOf(from), b = offsetOf(to);
  part.x += a[0] - b[0]; part.y += a[1] - b[1]; part.z += a[2] - b[2];
  if (to) part.group = to.id; else delete part.group;
}

/** Removes groups no part belongs to any more. */
export function pruneEmptyGroups(p: ShapeParams): ShapeParams {
  if (!p.groups?.length) return p;
  const used = new Set(p.parts.map((q) => q.group));
  const keep = p.groups.filter((g) => used.has(g.id));
  if (keep.length === p.groups.length) return p;
  const out = clone(p);
  if (keep.length) out.groups = clone(keep); else delete out.groups;
  return out;
}

/** The parts become members of a new Unite group at offset 0. Null when there is nothing to group or the group limit is reached. */
export function groupParts(p: ShapeParams, partIndices: readonly number[]): { params: ShapeParams; groupId: string; name: string } | null {
  if (groupBlocker(p, partIndices)) return null;
  const out = clone(p);
  const g: Group = { id: newGroupId(p.groups), name: newGroupName(p.groups), operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1 };
  const old = new Map((p.groups ?? []).map((q) => [q.id, q]));
  out.groups = [...(out.groups ?? []), g];
  for (const i of new Set(partIndices)) {
    const q = out.parts[i];
    if (q) rehome(q, q.group === undefined ? undefined : old.get(q.group), g);
  }
  return { params: pruneEmptyGroups(out), groupId: g.id, name: g.name ?? '' };
}

/** Members leave the group in place (the group's offset is added to each); the group's mods, mirror and repeat are lost. */
export function ungroup(p: ShapeParams, groupId: string): ShapeParams {
  const g = p.groups?.find((q) => q.id === groupId);
  if (!g) return p;
  const out = clone(p);
  for (const q of out.parts) if (q.group === groupId) rehome(q, g, undefined);
  out.groups = (out.groups ?? []).filter((q) => q.id !== groupId);
  if (!out.groups.length) delete out.groups;
  return out;
}

/** Removes the group and every member part. */
export function deleteGroup(p: ShapeParams, groupId: string): ShapeParams {
  if (!p.groups?.some((q) => q.id === groupId)) return p;
  const out = clone(p);
  out.parts = out.parts.filter((q) => q.group !== groupId);
  out.groups = out.groups!.filter((q) => q.id !== groupId);
  if (!out.groups.length) delete out.groups;
  return out;
}

/** Copies the group and its members (as many as the 16-part cap allows) next to it: new id, name "X copy", offset +2 on x. Null at the group cap or when no part fits. */
export function duplicateGroup(p: ShapeParams, groupId: string): { params: ShapeParams; groupId: string; copied: number; total: number } | null {
  const idx = groupIndexById(p, groupId);
  if (idx < 0 || (p.groups?.length ?? 0) >= MAX_GROUPS) return null;
  const members = membersOf(p, groupId);
  const room = Math.max(0, MAX_PARTS - p.parts.length);
  const take = members.slice(0, room);
  if (members.length && !take.length) return null;
  const out = clone(p);
  const src = out.groups![idx];
  const id = newGroupId(p.groups);
  const base = groupLabel(src, idx);
  const copy: Group = { ...clone(src), id, name: normalizeShapeName(`${base} copy`) || `${base} copy`, x: src.x + 2 };
  out.groups!.push(copy);
  for (const i of take) out.parts.push({ ...clone(p.parts[i]), group: id });
  return { params: out, groupId: id, copied: take.length, total: members.length };
}

/** Parts join group `groupId` keeping their world position (the offset difference is folded into their x/y/z). */
export function moveToGroup(p: ShapeParams, partIndices: readonly number[], groupId: string): ShapeParams {
  const to = p.groups?.find((g) => g.id === groupId);
  if (!to) return p;
  const out = clone(p);
  const old = new Map((p.groups ?? []).map((g) => [g.id, g]));
  let changed = false;
  for (const i of new Set(partIndices)) {
    const q = out.parts[i];
    if (!q || q.group === groupId) continue;
    rehome(q, q.group === undefined ? undefined : old.get(q.group), to);
    changed = true;
  }
  return changed ? pruneEmptyGroups(out) : p;
}

/** Parts leave their group keeping their world position (the group offset is added to x/y/z). */
export function removeFromGroup(p: ShapeParams, partIndices: readonly number[]): ShapeParams {
  const old = new Map((p.groups ?? []).map((g) => [g.id, g]));
  const out = clone(p);
  let changed = false;
  for (const i of new Set(partIndices)) {
    const q = out.parts[i];
    if (!q || q.group === undefined) continue;
    rehome(q, old.get(q.group), undefined);
    changed = true;
  }
  return changed ? pruneEmptyGroups(out) : p;
}

export type GroupPatch = Partial<Omit<Group, 'id'>>;

/** Changes group fields; a key set to undefined is removed. */
export function setGroup(p: ShapeParams, groupId: string, patch: GroupPatch): ShapeParams {
  const idx = groupIndexById(p, groupId);
  if (idx < 0) return p;
  const out = clone(p);
  const g = out.groups![idx] as unknown as Record<string, unknown>;
  for (const [k, v] of Object.entries(patch)) { if (v === undefined) delete g[k]; else g[k] = clone(v); }
  return out;
}

/** Group operation labels used in the outliner badge. */
export const OP_BADGE: Record<Operation, string> = { UNITE: 'Unite', SUBTRACT: 'Subtract', INTERSECT: 'Intersect', EXCLUDE: 'Exclude' };

/**
 * Where a selection of groups ends up after `after` replaced `before` as the group list: groups are matched by id, so
 * deleting one shifts the indices of the ones behind it. Returns the new group indices (vanished groups are dropped).
 */
export function remapGroupIndices(indices: readonly number[], before: readonly Group[] | undefined, after: readonly Group[] | undefined): number[] {
  const out: number[] = [];
  for (const i of indices) {
    const id = before?.[i]?.id;
    const j = id === undefined ? -1 : (after ?? []).findIndex((g) => g.id === id);
    if (j >= 0) out.push(j);
  }
  return out;
}
