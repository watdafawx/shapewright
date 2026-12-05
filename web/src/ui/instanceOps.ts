// Pure instance (linked copy) edits for the outliner and the properties. No DOM. Ids are outliner selection ids: a part
// index, or groupSel(i) for group i (see groupSel.ts). The links themselves are resolved by gen/instances.ts inside
// normalize(), so every function here only sets or clears links and returns NEW params (the input is never touched).

import { MAIN_LINK, mainAsPart, isDerivedPart, newPartId, resolvedPartCount } from '../gen/instances';
import { MAX_GROUPS, MAX_PARTS, normalizeShapeName } from '../gen/params';
import type { ShapeParams } from '../gen/types';
import { MAIN_SEL } from './gizmoLogic';
import { newGroupId } from './groupOps';
import { groupIndexOf, groupSel, isGroupSel } from './groupSel';

/** how far (blocks, +X) a new instance lands from the object it was made from, like Duplicate group */
export const INSTANCE_OFFSET = 2;

const clampOff = (v: number): number => Math.max(-512, Math.min(512, v));

/** default name of a new instance: "<original name> (instance)", cut to the 40-char name limit */
export const instanceName = (original: string): string => normalizeShapeName(`${original.trim() || 'Object'} (instance)`) ?? 'Instance';

/** true when object `id` (part index or groupSel) is an instance */
export function isInstance(p: ShapeParams, id: number): boolean {
  if (isGroupSel(id)) return p.groups?.[groupIndexOf(id)]?.instanceOf !== undefined;
  return id >= 0 && p.parts[id]?.instanceOf !== undefined;
}

/** The selection id of the original of instance `id`, or null when `id` is not an instance (or its original is gone). */
export function originalOf(p: ShapeParams, id: number): number | null {
  if (isGroupSel(id)) {
    const link = p.groups?.[groupIndexOf(id)]?.instanceOf;
    const gi = link === undefined ? -1 : (p.groups ?? []).findIndex((g) => g.id === link);
    return gi < 0 ? null : groupSel(gi);
  }
  const link = id >= 0 ? p.parts[id]?.instanceOf : undefined;
  if (link === MAIN_LINK) return MAIN_SEL;
  const k = link === undefined ? -1 : p.parts.findIndex((q) => q.id === link && q.instanceOf === undefined);
  return k < 0 ? null : k;
}

/** How many instances follow object `id` (0 for an instance itself, the main shape and anything without links). */
export function instanceCount(p: ShapeParams, id: number): number {
  if (isGroupSel(id)) {
    const g = p.groups?.[groupIndexOf(id)];
    return !g || g.instanceOf !== undefined ? 0 : (p.groups ?? []).filter((q) => q.instanceOf === g.id).length;
  }
  const key = id === MAIN_SEL ? MAIN_LINK : id >= 0 ? p.parts[id]?.id : undefined;
  return key === undefined ? 0 : p.parts.filter((q) => q.instanceOf === key).length;
}

/** Why object `id` cannot get an instance right now, or '' when it can (the part / group caps are checked by createInstance). */
export function instanceBlocker(p: ShapeParams, id: number): string {
  if (isGroupSel(id)) {
    const g = p.groups?.[groupIndexOf(id)];
    if (!g) return 'Nothing to instance.';
    if ((p.groups?.length ?? 0) >= MAX_GROUPS) return `Group limit reached (${MAX_GROUPS}).`;
    return '';
  }
  if (id === MAIN_SEL) return p.parts.length >= MAX_PARTS ? `Part limit reached (${MAX_PARTS}).` : '';
  if (id < 0 || !p.parts[id]) return 'Select the main shape, a part or a group to instance.';
  if (isDerivedPart(p, id)) return 'This part belongs to an instanced group: instance the group instead.';
  if (p.parts.length >= MAX_PARTS) return `Part limit reached (${MAX_PARTS}).`;
  return '';
}

/**
 * A linked instance of object `id` (an instance of an instance links to the same original), placed INSTANCE_OFFSET blocks
 * to +X of `id` with `id`'s own transform and the name `name`. A part instance lands right after `id` in parts[] (same group);
 * a group instance is appended to the groups (its member copies are added at the end of parts[] by normalize()). The
 * original part gets an id when it has none. Returns the new params and the new object's selection id, or why it cannot be
 * done (group cap, or not enough room under the part cap for the copies, counted the way normalize() will make them).
 */
export function createInstance(p: ShapeParams, id: number, name: string): { params: ShapeParams; id: number; label: string } | { error: string } {
  const why = instanceBlocker(p, id);
  if (why) return { error: why };
  const out = structuredClone(p);
  if (isGroupSel(id)) {
    const groups = out.groups!;
    const g = groups[groupIndexOf(id)];
    const src = (g.instanceOf !== undefined ? groups.find((q) => q.id === g.instanceOf) : undefined) ?? g;
    const members = out.parts.filter((q) => q.group === src.id).length;
    if (!members) return { error: 'This group has no parts to instance.' };
    const copy = { ...structuredClone(g), id: newGroupId(groups), name, instanceOf: src.id, x: clampOff(g.x + INSTANCE_OFFSET) };
    groups.push(copy);
    const need = resolvedPartCount(out);
    if (need > MAX_PARTS) return { error: `Not enough room: the instance needs ${members} more ${members === 1 ? 'part' : 'parts'}, ${Math.max(0, MAX_PARTS - p.parts.length)} free (limit ${MAX_PARTS}).` };
    return { params: out, id: groupSel(groups.length - 1), label: 'Duplicate group as instance' };
  }
  if (id === MAIN_SEL || out.parts[id].instanceOf === MAIN_LINK) {
    const inst = id === MAIN_SEL ? mainAsPart(p) : structuredClone(out.parts[id]);
    inst.instanceOf = MAIN_LINK;
    inst.x = clampOff(inst.x + INSTANCE_OFFSET);
    inst.shape.name = name;
    const index = id === MAIN_SEL ? 0 : id + 1;
    out.parts.splice(index, 0, inst);
    if (resolvedPartCount(out) > MAX_PARTS) return { error: `Part limit reached (${MAX_PARTS}).` };
    return { params: out, id: index, label: 'Duplicate as instance' };
  }
  const link = out.parts[id].instanceOf;
  let s = link === undefined ? id : out.parts.findIndex((q) => q.id === link && q.instanceOf === undefined);
  if (s < 0) s = id;
  const src = out.parts[s];
  if (src.id === undefined) src.id = newPartId(out.parts);
  const inst = structuredClone(out.parts[id]);
  delete inst.id;
  inst.instanceOf = src.id;
  inst.x = clampOff(inst.x + INSTANCE_OFFSET);
  inst.shape.name = name;
  out.parts.splice(id + 1, 0, inst);
  const need = resolvedPartCount(out);
  if (need > MAX_PARTS) return { error: `Not enough room: the copies of this part in instanced groups need ${need - MAX_PARTS} more ${need - MAX_PARTS === 1 ? 'part' : 'parts'} than the limit (${MAX_PARTS}).` };
  return { params: out, id: id + 1, label: 'Duplicate as instance' };
}

/** Object `id` stops being an instance and keeps its current (resolved) content as its own; null when it is not an instance. */
export function makeUnique(p: ShapeParams, id: number): ShapeParams | null {
  if (!isInstance(p, id)) return null;
  const out = structuredClone(p);
  const object = isGroupSel(id) ? out.groups![groupIndexOf(id)] : out.parts[id];
  delete object.instanceOf;
  delete object.instanceScale;
  return out;
}
