// Linked copies ("instances") of parts and groups. Web only: the Java mod never sees a link (see expandInstances).
//
// Model: an instance is an ordinary Part / Group with `instanceOf` = the id of its original (Part.id / Group.id). The params
// always hold the instance's CONCRETE content: resolveInstances() copies the original's definition into every instance and is
// run by normalize() (gen/params.ts), the one choke point every edit, load, undo step and generation passes through. So the
// generator, the worker, boxes, picking, export and every other reader see plain parts and groups and need no changes.
//
//  - Part instance: shape (type, values except rotate_x/y/z, orientation, hollow, sizing, schematic / text, sculpt, path, mods),
//    block and camo come from the original part. Own: offset, operation, repeat, group, name, hidden, mirror, size (the scale
//    the gizmo edits) and turn (rotate_x/y/z).
//  - Group instance: its member parts are copies of the original group's members (same relative offsets, operations, blocks),
//    kept in parts[] with `group` = the instance's id and regenerated here; its mods come from the original. Own: name,
//    operation, offset, repeat, hidden, mirror, rotation, pivot. Members of an instance group ("derived" parts) carry no links.
//  - Links always point at an original, never at another instance. Chains are shortened to the original; a link to a missing
//    id or a cycle is repaired by making the first such instance (in list order) the original and pointing the rest at it,
//    so deleting an original keeps every instance's geometry (the first instance takes over). Nothing here throws.
//  - Limits: copies never take parts[] past the part cap (the instance then lacks members, see instanceIssues).

import type { Group, Modifier, Part, ShapeParams } from './types';

/** Part / group id format (same as Group.id). */
export const LINK_ID = /^[A-Za-z0-9_-]{1,16}$/;
const TURN_KEYS = ['rotate_x', 'rotate_y', 'rotate_z'] as const;
const DEFAULT_MAX_PARTS = 16;

const clone = <T>(v: T): T => structuredClone(v);

/** Outside LINK_ID's alphabet so existing user part ids cannot collide. */
export const MAIN_LINK = '@main';

export function mainAsPart(params: ShapeParams): Part {
  const shape = clone({ ...params, parts: [], groups: undefined });
  delete shape.groups;
  shape.centerBlock = '';
  // The main slot applies these transforms to the entire assembly, including this copy.
  for (const k of [...TURN_KEYS, 'anchor', 'anchor_x', 'anchor_y', 'anchor_z']) {
    if (k in shape.values) shape.values[k] = 0;
  }
  return { shape, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '' };
}

function instanceScale(value: unknown): Part['instanceScale'] {
  if (!Array.isArray(value) || value.length !== 3 || !value.every(v => typeof v === 'number' && Number.isFinite(v))) return undefined;
  const scale = value.map(v => Math.min(4, Math.max(0.1, v))) as [number, number, number];
  return scale.every(v => v === 1) ? undefined : scale;
}

export function instanceFields(link: unknown, scale: unknown, allowMain = false): Pick<Part, 'instanceOf' | 'instanceScale'> {
  if (typeof link !== 'string' || !(LINK_ID.test(link) || (allowMain && link === MAIN_LINK))) return {};
  const factors = instanceScale(scale);
  return factors ? { instanceOf: link, instanceScale: factors } : { instanceOf: link };
}

function scaledMods(mods: Modifier[] | undefined, scale: Part['instanceScale']): Modifier[] | undefined {
  if (!scale) return mods && clone(mods);
  const [x, y, z] = scale;
  return [...clone(mods ?? []), { kind: 'stretch', on: true, v: { x, y, z } }];
}

/** true when anything in the shape is an instance */
export function hasInstances(p: Pick<ShapeParams, 'parts' | 'groups'>): boolean {
  return p.parts.some((q) => q.instanceOf !== undefined) || (p.groups ?? []).some((g) => g.instanceOf !== undefined);
}

/** ids of the groups that are instances */
export function instanceGroupIds(p: Pick<ShapeParams, 'groups'>): Set<string> {
  return new Set((p.groups ?? []).filter((g) => g.instanceOf !== undefined).map((g) => g.id));
}

/** true when part `i` is a member of an instance group: a copy this module keeps in step, never edited on its own */
export function isDerivedPart(p: Pick<ShapeParams, 'parts' | 'groups'>, i: number): boolean {
  const gid = p.parts[i]?.group;
  return gid !== undefined && (p.groups ?? []).some((g) => g.id === gid && g.instanceOf !== undefined);
}

/** next free part id: p1, p2, ... */
export function newPartId(parts: readonly Part[]): string {
  const used = new Set(parts.map((q) => q.id));
  for (let n = 1; ; n++) if (!used.has(`p${n}`)) return `p${n}`;
}

/**
 * Points every link of `items` at an original. Chains are shortened. Links to a missing key or into a cycle are "broken":
 * per broken root, the first item (list order) becomes the original (`giveKey` makes sure it has a key; `wanted` is the
 * missing key, so other links keep working) and the rest point at it.
 */
function fixLinks<T extends { instanceOf?: string; instanceScale?: Part['instanceScale'] }>(items: T[], keyOf: (t: T) => string | undefined, giveKey: (t: T, wanted: string | undefined) => string): void {
  const byKey = new Map<string, number>();
  items.forEach((t, i) => { const k = keyOf(t); if (k !== undefined && !byKey.has(k)) byKey.set(k, i); });
  const broken = new Map<string, number[]>();
  const add = (root: string, i: number): void => { const l = broken.get(root); if (l) l.push(i); else broken.set(root, [i]); };
  items.forEach((t, i) => {
    if (t.instanceOf === undefined) return;
    const path = [i];
    let cur = t.instanceOf;
    for (;;) {
      const j = byKey.get(cur);
      if (j === undefined) { add(`missing:${cur}`, i); return; }
      const next = items[j].instanceOf;
      if (next === undefined) { t.instanceOf = cur; return; }
      const at = path.indexOf(j);
      if (at >= 0) { add(`cycle:${Math.min(...path.slice(at))}`, i); return; }
      path.push(j);
      cur = next;
    }
  });
  for (const [root, list] of broken) {
    // Different local scales are already baked into the stored copies. Promoting a scaled
    // copy as their source would apply its scale to every sibling a second time.
    if (items[list[0]].instanceScale) {
      for (const i of list) { delete items[i].instanceOf; delete items[i].instanceScale; }
      continue;
    }
    const first = items[list[0]];
    delete first.instanceOf;
    const key = giveKey(first, root.startsWith('missing:') ? root.slice(8) : undefined);
    for (const k of list.slice(1)) items[k].instanceOf = key;
  }
}

/** a part instance takes the original's definition and keeps its own transform */
function syncPart(inst: Part, src: Part): void {
  const own = inst.shape;
  const shape = clone(src.shape);
  shape.size = own.size;
  for (const k of TURN_KEYS) if (k in shape.values) shape.values[k] = own.values[k] ?? 0;
  if (own.name) shape.name = own.name; else delete shape.name;
  if (own.hidden) shape.hidden = true; else delete shape.hidden;
  if (own.mirror) shape.mirror = clone(own.mirror); else delete shape.mirror;
  if (inst.instanceScale) shape.mods = scaledMods(shape.mods, inst.instanceScale);
  inst.shape = shape;
  inst.block = src.block;
  inst.camo = src.camo;
}

/** a member copy for instance group `gid` (links stripped: derived parts never carry one) */
function memberCopy(src: Part, gid: string): Part {
  const c = clone(src);
  delete c.id;
  delete c.instanceOf;
  delete c.instanceScale;
  c.group = gid;
  return c;
}

/**
 * Params with every instance made concrete from its original (see the file comment). Returns `p` itself when nothing is
 * linked; otherwise new params (the input is not touched). Idempotent. Expects normalised fields (normalize() calls it).
 */
export function resolveInstances(p: ShapeParams, maxParts = DEFAULT_MAX_PARTS): ShapeParams {
  if (!hasInstances(p)) return p;
  const groups: Group[] = (p.groups ?? []).map((g) => ({ ...g }));
  let parts: Part[] = p.parts.map((q) => ({ ...q }));

  // 1. group links (groups always have ids)
  fixLinks(groups, (g) => g.id, (g) => g.id);
  const instGroups = new Set(groups.filter((g) => g.instanceOf !== undefined).map((g) => g.id));
  const derived = (q: Part): boolean => q.group !== undefined && instGroups.has(q.group);

  // 2. part links, among the parts that are not group-instance copies
  for (const q of parts) if (derived(q)) { delete q.id; delete q.instanceOf; }
  const free = parts.filter((q) => !derived(q));
  const sources = free.some(q => q.instanceOf === MAIN_LINK) ? [{ ...mainAsPart(p), id: MAIN_LINK }, ...free] : free;
  fixLinks(sources, (q) => q.id, (q, wanted) => {
    if (q.id === undefined) q.id = wanted !== undefined && LINK_ID.test(wanted) && !parts.some((o) => o.id === wanted) ? wanted : newPartId(parts);
    return q.id;
  });

  // 3. part instances take their original's definition
  const byId = new Map<string, Part>();
  for (const q of sources) if (q.id !== undefined && q.instanceOf === undefined && !byId.has(q.id)) byId.set(q.id, q);
  for (const q of free) { const src = q.instanceOf === undefined ? undefined : byId.get(q.instanceOf); if (src) syncPart(q, src); }

  // 4. group instances: members are regenerated from the original's members (in place where they exist, extra copies
  //    appended at the end so no other part moves, surplus copies removed); mods follow the original
  const drop = new Set<Part>();
  for (const g of groups) {
    if (g.instanceOf === undefined) continue;
    const src = groups.find((s) => s.id === g.instanceOf);
    if (!src) continue;
    const mods = scaledMods(src.mods, g.instanceScale);
    if (mods?.length) g.mods = mods; else delete g.mods;
    const want = free.filter((q) => q.group === src.id);
    const have: number[] = [];
    parts.forEach((q, i) => { if (q.group === g.id) have.push(i); });
    want.forEach((m, k) => {
      if (k < have.length) parts[have[k]] = memberCopy(m, g.id);
      else if (parts.length - drop.size < maxParts) parts.push(memberCopy(m, g.id));
    });
    for (const i of have.slice(want.length)) drop.add(parts[i]);
  }
  if (drop.size) parts = parts.filter((q) => !drop.has(q));
  return { ...p, parts, ...(groups.length ? { groups } : {}) };
}

/** How many parts the shape needs once every group instance has all its members (the part cap is not applied). */
export function resolvedPartCount(p: Pick<ShapeParams, 'parts' | 'groups'>): number {
  const groups = p.groups ?? [];
  const inst = instanceGroupIds(p);
  let n = p.parts.filter((q) => q.group === undefined || !inst.has(q.group)).length;
  for (const g of groups) {
    if (g.instanceOf === undefined) continue;
    const src = groups.find((s) => s.id === g.instanceOf && s.instanceOf === undefined);
    n += src ? p.parts.filter((q) => q.group === src.id).length : p.parts.filter((q) => q.group === g.id).length;
  }
  return n;
}

/** Per instance group that lacks members because of the part cap: its id and how many are missing. */
export function instanceIssues(p: Pick<ShapeParams, 'parts' | 'groups'>): { group: string; missing: number }[] {
  const out: { group: string; missing: number }[] = [];
  const groups = p.groups ?? [];
  for (const g of groups) {
    if (g.instanceOf === undefined) continue;
    const want = p.parts.filter((q) => q.group === g.instanceOf).length;
    const have = p.parts.filter((q) => q.group === g.id).length;
    if (want > have) out.push({ group: g.id, missing: want - have });
  }
  return out;
}

/**
 * The shape as the Java mod gets it (design file, EBS1 code): every instance is already a real copy, so only the links
 * (`instanceOf`, part `id`) are dropped. The result is what the same copies made by hand would give.
 */
export function expandInstances(p: ShapeParams, maxParts = DEFAULT_MAX_PARTS): ShapeParams {
  const linked = hasInstances(p) || p.parts.some((q) => q.id !== undefined);
  if (!linked) return p;
  const r = resolveInstances(p, maxParts);
  return {
    ...r,
    parts: r.parts.map((q) => { const c = { ...q }; delete c.id; delete c.instanceOf; delete c.instanceScale; return c; }),
    ...(r.groups ? { groups: r.groups.map((g) => { const c = { ...g }; delete c.instanceOf; delete c.instanceScale; return c; }) } : {}),
  };
}
