import { Gunzip, gzipSync, strFromU8, strToU8 } from 'fflate';
import { SCULPT_SPEC, normalize, specs } from '../gen/params';
import { MOD_KINDS, normalizeMods } from '../gen/mods';
import { expandInstances, instanceScale } from '../gen/instances';
import type { Group, ModKind, Modifier, Orientation, Part, ShapeParams, Sizing } from '../gen/types';

type Json = Record<string, unknown>;
function object(value: unknown): Json {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('Expected preset object');
  return value as Json;
}
function numeric(value: unknown, fallback?: number): number {
  if (value === undefined && fallback !== undefined) return fallback;
  if (typeof value !== 'number' || !Number.isFinite(value)) throw new Error('Expected finite preset number');
  return value;
}
function text(value: unknown, fallback = ''): string {
  if (value === undefined) return fallback;
  if (typeof value !== 'string') throw new Error('Expected preset string'); return value;
}
function choice<T extends string>(value: unknown, choices: readonly T[], fallback: T): T {
  if (value === undefined) return fallback;
  if (typeof value !== 'string' || !choices.includes(value as T)) throw new Error(`Invalid preset choice: ${String(value)}`);
  return value as T;
}
function decodeMods(value: unknown): Modifier[] | undefined {
  if (!Array.isArray(value)) return undefined;
  const list: Modifier[] = [];
  for (const m of value) {
    if (!m || typeof m !== 'object') continue;
    const o = m as Json;
    if (typeof o.kind !== 'string' || !MOD_KINDS.includes(o.kind as ModKind)) continue;
    const v: Record<string, number> = {};
    if (o.v && typeof o.v === 'object') for (const [k, x] of Object.entries(o.v as Json)) if (typeof x === 'number' && Number.isFinite(x)) v[k] = x;
    list.push({ kind: o.kind as ModKind, on: o.on !== false, v });
  }
  const out = normalizeMods(list);
  return out.length ? out : undefined;
}
export function decodeShape(value: unknown, part = false): ShapeParams {
  const o = object(value), spec = specs.find(s => s.name === o.type) ?? (o.type === SCULPT_SPEC.name ? SCULPT_SPEC : undefined);
  if (!spec) throw new Error(`Unknown shape type: ${String(o.type)}`);
  const supplied = o.values === undefined ? {} : object(o.values), values: Record<string, number> = {};
  for (const p of spec.params) {
    values[p.key] = numeric(supplied[p.key], p.default);
  }
  if (o.hollow !== undefined && typeof o.hollow !== 'boolean') throw new Error('Expected preset hollow boolean');
  const sizing = choice<Sizing>(o.sizing, ['SCREEN', 'CLICKS', 'PATH'], 'SCREEN');
  const parts: Part[] = [];
  if (!part && o.parts !== undefined) {
    if (!Array.isArray(o.parts)) throw new Error('Expected preset parts array');
    for (const value of o.parts.slice(0, 16)) {
      const p = object(value);
      parts.push({ shape: decodeShape(p.shape, true), operation: choice(p.operation, ['UNITE', 'SUBTRACT', 'INTERSECT', 'EXCLUDE'] as const, 'UNITE'),
        x: Math.trunc(numeric(p.x, 0)), y: Math.trunc(numeric(p.y, 0)), z: Math.trunc(numeric(p.z, 0)),
        block: text(p.block), repeat: Math.trunc(numeric(p.repeat, 1)), camo: text(p.camo),
        ...(typeof p.group === 'string' ? { group: p.group } : {}),
        ...(typeof p.id === 'string' ? { id: p.id } : {}), ...(typeof p.instanceOf === 'string' ? { instanceOf: p.instanceOf, instanceScale: instanceScale(p.instanceScale) } : {}) });
    }
  }
  const groups: Group[] = [];
  if (!part && Array.isArray(o.groups)) {
    for (const value of o.groups.slice(0, 8)) {
      const g = object(value);
      groups.push({ id: typeof g.id === 'string' ? g.id : '', ...(typeof g.name === 'string' ? { name: g.name } : {}),
        operation: choice(g.operation, ['UNITE', 'SUBTRACT', 'INTERSECT', 'EXCLUDE'] as const, 'UNITE'),
        x: Math.trunc(numeric(g.x, 0)), y: Math.trunc(numeric(g.y, 0)), z: Math.trunc(numeric(g.z, 0)),
        repeat: Math.trunc(numeric(g.repeat, 1)), ...(g.hidden === true ? { hidden: true } : {}),
        ...(g.mirror && typeof g.mirror === 'object' ? { mirror: g.mirror as Group['mirror'] } : {}),
        mods: decodeMods(g.mods),
        ...(typeof g.rx === 'number' ? { rx: g.rx } : {}), ...(typeof g.ry === 'number' ? { ry: g.ry } : {}), ...(typeof g.rz === 'number' ? { rz: g.rz } : {}),
        ...(g.pivot && typeof g.pivot === 'object' ? { pivot: g.pivot as Group['pivot'] } : {}),
        ...(typeof g.instanceOf === 'string' ? { instanceOf: g.instanceOf, instanceScale: instanceScale(g.instanceScale) } : {}) });
    }
  }
  return normalize({ type: spec.name, size: Math.trunc(numeric(o.size, spec.defaultSize)), values,
    orientation: choice<Orientation>(o.orientation, ['FLAT', 'UPRIGHT_NS', 'UPRIGHT_EW'], spec.orientation as Orientation),
    hollow: Boolean(o.hollow), sizing,
    schematic: text(o.schematic), centerBlock: text(o.center_block ?? o.centerBlock), parts, ...(groups.length ? { groups } : {}), path: new Int32Array(), mods: decodeMods(o.mods),
    ...(typeof o.sculpt === 'string' ? { sculpt: o.sculpt } : {}),
    ...(typeof o.name === 'string' ? { name: o.name } : {}),
    ...(o.hidden === true ? { hidden: true } : {}),
    ...(o.mirror && typeof o.mirror === 'object' ? { mirror: o.mirror as ShapeParams['mirror'] } : {}) });
}
/**
 * The Java-compatible shape object (what presets, EBS1 codes and project files carry). PATH control points are not part of it.
 * Instance links (part `id`, `instanceOf`) are written as given: the web project formats keep them; the mod outputs
 * (paramsToJson, paramsToShareCode) drop them first through expandInstances.
 */
export function encodeShape(p: ShapeParams, part = false): Json {
  const shape: Json = { type: p.type, size: p.size, orientation: p.orientation, hollow: p.hollow, sizing: p.sizing, schematic: p.schematic, values: p.values };
  if (p.centerBlock) shape.center_block = p.centerBlock;
  if (p.mods && p.mods.length) shape.mods = p.mods;
  if (p.sculpt !== undefined) shape.sculpt = p.sculpt;
  if (p.name) shape.name = p.name;
  if (p.hidden) shape.hidden = true;
  if (p.mirror && Object.keys(p.mirror).length) shape.mirror = p.mirror as Json;
  if (!part && p.parts.length) shape.parts = p.parts.slice(0, 16).map(p => {
    const out: Json = { shape: encodeShape(p.shape, true), operation: p.operation, x: p.x, y: p.y, z: p.z };
    if (p.block) out.block = p.block;
    if (p.repeat > 1) out.repeat = p.repeat;
    if (p.camo) out.camo = p.camo;
    if (p.group) out.group = p.group;
    if (p.id) out.id = p.id;
    if (p.instanceOf) out.instanceOf = p.instanceOf;
    if (p.instanceScale) out.instanceScale = p.instanceScale;
    return out;
  });
  if (!part && p.groups && p.groups.length) shape.groups = p.groups.map((g) => {
    const out: Json = { id: g.id, operation: g.operation, x: g.x, y: g.y, z: g.z };
    if (g.name) out.name = g.name;
    if (g.repeat > 1) out.repeat = g.repeat;
    if (g.hidden) out.hidden = true;
    if (g.mirror && Object.keys(g.mirror).length) out.mirror = g.mirror as Json;
    if (g.mods && g.mods.length) out.mods = g.mods;
    if (g.rx) out.rx = g.rx;
    if (g.ry) out.ry = g.ry;
    if (g.rz) out.rz = g.rz;
    if (g.pivot) out.pivot = { anchor: g.pivot.anchor, x: g.pivot.x, y: g.pivot.y, z: g.pivot.z };
    if (g.instanceOf) out.instanceOf = g.instanceOf;
    if (g.instanceScale) out.instanceScale = g.instanceScale;
    return out;
  });
  return shape;
}

/** A mod-compatible custom design file for config/shapewright/designs/. Path points are transient. Instances become plain copies (expandInstances). */
export function paramsToJson(p: ShapeParams): string {
  return JSON.stringify({ id: p.type.toLowerCase(), name: p.type, shape: encodeShape(expandInstances(p)) }, null, 2);
}
/** Java ShareCode.SHAPE: URL-safe Base64, gzip JSON, no padding. Instances become plain copies (expandInstances). */
export function paramsToShareCode(p: ShapeParams): string {
  const bytes = gzipSync(strToU8(JSON.stringify(encodeShape(expandInstances(p)))));
  let binary = ''; for (const b of bytes) binary += String.fromCharCode(b);
  return 'EBS1:' + btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
/** Most compressed bytes a share code may carry. */
export const GUNZIP_MAX_IN = 1 << 20;
/** Largest text a share code may expand to. */
export const GUNZIP_MAX_OUT = 1 << 20;

/**
 * gunzip with a hard cap on the output, enforced while inflating: the input is fed in small pieces (a piece cannot
 * expand past about 1 MB), and the first chunk that takes the total over maxOut aborts. Throws on corrupt input.
 */
export function gunzipCapped(bytes: Uint8Array, maxOut = GUNZIP_MAX_OUT, maxIn = GUNZIP_MAX_IN): Uint8Array {
  if (bytes.length === 0) throw new Error('Empty share code');
  if (bytes.length > maxIn) throw new Error('Share code too large');
  const parts: Uint8Array[] = [];
  let total = 0;
  const gz = new Gunzip((chunk) => {
    total += chunk.length;
    if (total > maxOut) throw new Error('Share code exceeds 1 MiB limit');
    parts.push(chunk);
  });
  const STEP = 256;
  for (let i = 0; i < bytes.length; i += STEP) gz.push(bytes.subarray(i, Math.min(bytes.length, i + STEP)), i + STEP >= bytes.length);
  if (parts.length === 1) return parts[0];
  const out = new Uint8Array(total);
  let at = 0;
  for (const c of parts) { out.set(c, at); at += c.length; }
  return out;
}

export function paramsFromJson(json: string): ShapeParams {
  let input = json.trim();
  if (input.startsWith('EBS1:')) {
    const encoded = input.slice(5);
    if (!/^[A-Za-z0-9_-]+={0,2}$/.test(encoded)) throw new Error('Invalid shape share code');
    const raw = atob(encoded.replace(/-/g, '+').replace(/_/g, '/'));
    const bytes = Uint8Array.from(raw, c => c.charCodeAt(0));
    if (bytes.length < 18 || new DataView(bytes.buffer).getUint32(bytes.length - 4, true) > 1 << 20) throw new Error('Shape share code exceeds 1 MiB limit');
    input = strFromU8(gunzipCapped(bytes));
  }
  let value: unknown = JSON.parse(input);
  if (Array.isArray(value)) { if (!value.length) throw new Error('Empty preset collection'); value = value[0]; }
  const root = object(value);
  if (root.active) value = root.active;
  else if (root.shape) value = root.shape;
  else if (Array.isArray(root.templates)) { if (!root.templates.length) throw new Error('Empty template collection'); value = object(root.templates[0]).shape; }
  return decodeShape(value);
}
