// ShapeParams handling: the shape table (specs.json), defaults and the clamping constructor of ShapeParams.java.

import specsJson from './specs.json';
import { LINK_ID, MAIN_LINK, instanceScale, resolveInstances } from './instances';
import { normalizeMods } from './mods';
import { SCULPT, normalizeSculpt } from './sculptCode';
import type { Group, Operation, Orientation, ParamSpec, Part, ShapeParams, ShapeSpec, Sizing } from './types';

export const specs: ShapeSpec[] = specsJson as ShapeSpec[];

const specByName = new Map<string, ShapeSpec>();
for (const s of specs) {
  specByName.set(s.name, s);
}

/** Keys of SCHEMATIC that make no sense for a sculpt. */
const NOT_SCULPT = new Set(['schematic_blocks', 'blend_terrain', 'blend_margin']);
/**
 * SCULPT (web only): a free voxel shape edited face by face. Not in `specs` (the shape picker, catalog and the mod's
 * table stay as they are); objects become sculpts through "Convert to sculpt". Shares SCHEMATIC's build params.
 */
export const SCULPT_SPEC: ShapeSpec = (() => {
  const base = specByName.get('SCHEMATIC')!;
  return { ...base, name: SCULPT, ordinal: specs.length, defaultSize: 1, hollowable: false, params: base.params.filter((q) => !NOT_SCULPT.has(q.key)) };
})();
specByName.set(SCULPT, SCULPT_SPEC);

export const MAX_SIZE = 256;
export const MAX_PARTS = 16;
export const MAX_REPEAT = 64;
export const MAX_NAME = 40;

/** Custom shape name: control characters become spaces, trimmed, cut to 40 chars; undefined when nothing is left. */
export function normalizeShapeName(v: unknown): string | undefined {
  if (typeof v !== 'string') return undefined;
  // eslint-disable-next-line no-control-regex
  const s = v.replace(/[\u0000-\u001f\u007f]+/g, " ").trim().slice(0, MAX_NAME).trim();
  return s || undefined;
}
export const MAX_PATH_POINTS = 64;

export function specOf(type: string): ShapeSpec {
  const s = specByName.get(type);
  if (!s) throw new Error(`unknown shape type ${type}`);
  return s;
}

/** ParamSpec.clamp */
export function clampParam(spec: ParamSpec, value: number): number {
  const v = Math.max(spec.min, Math.min(spec.max, value));
  return spec.integer ? Math.round(v) : v;
}

/** ShapeParams.defaults */
export function defaultParams(type: string): ShapeParams {
  const s = specOf(type);
  return normalize({
    type,
    size: Math.max(1, s.defaultSize),
    values: {},
    orientation: s.orientation,
    hollow: false,
    sizing: 'SCREEN',
    schematic: type === 'TEXT' ? 'Hello' : type === 'EQUATION' ? 'y = 2sin(x)' : '',
    parts: [],
    centerBlock: '',
    path: [],
  });
}

const ORIENTATIONS: Orientation[] = ['FLAT', 'UPRIGHT_NS', 'UPRIGHT_EW'];
const SIZINGS: Sizing[] = ['SCREEN', 'CLICKS', 'PATH'];
const OPERATIONS: Operation[] = ['UNITE', 'SUBTRACT', 'INTERSECT', 'EXCLUDE'];

function clampInt(v: number, lo: number, hi: number): number {
  return Math.max(lo, Math.min(hi, Math.round(v)));
}

/** The clamping constructor of ShapeParams (and Part): every value lands inside its spec, extras are cut. */
export function normalize(p: ShapeParams): ShapeParams {
  const s = specOf(p.type);
  const values: Record<string, number> = {};
  const given = p.values ?? {};
  for (const spec of s.params) {
    const v = given[spec.key];
    values[spec.key] = clampParam(spec, v === undefined || v === null || Number.isNaN(v) ? spec.default : v);
  }
  const resizable = p.type !== 'SCHEMATIC' && p.type !== 'TEXT' && p.type !== SCULPT;
  let sizing: Sizing = SIZINGS.includes(p.sizing) ? p.sizing : 'SCREEN';
  if (!resizable && sizing === 'CLICKS') sizing = 'SCREEN';
  const parts: Part[] = [];
  for (const part of (p.parts ?? []).slice(0, MAX_PARTS)) parts.push(normalizePart(part));
  // part ids are unique: a later duplicate (a copy of an original) loses its id
  const partIds = new Set<string>();
  for (const part of parts) { if (part.id === undefined) continue; if (partIds.has(part.id)) delete part.id; else partIds.add(part.id); }
  const pathIn = p.path ?? [];
  const pathLen = Math.min(pathIn.length - (pathIn.length % 3), MAX_PATH_POINTS * 3);
  const path = new Int32Array(pathLen);
  for (let i = 0; i < pathLen; i++) path[i] = Math.round(pathIn[i]);
  const mods = normalizeMods(p.mods);
  const groups = (p.parts ?? []).length === 0 ? [] : normalizeGroups(p.groups);
  const ids = new Set(groups.map((g) => g.id));
  for (const part of parts) if (part.group !== undefined && !ids.has(part.group)) delete part.group;
  // linked instances become concrete copies of their originals (gen/instances.ts); a no-op without links
  return resolveInstances({
    ...(groups.length ? { groups } : {}),
    ...(mods.length ? { mods } : {}),
    ...(normalizeShapeName(p.name) ? { name: normalizeShapeName(p.name) } : {}),
    ...(p.hidden ? { hidden: true } : {}),
    ...(normalizeMirror(p.mirror) ? { mirror: normalizeMirror(p.mirror) } : {}),
    ...(p.type === SCULPT ? { sculpt: normalizeSculpt(p.sculpt) } : {}),
    type: p.type,
    size: clampInt(p.size, 1, MAX_SIZE),
    values,
    orientation: ORIENTATIONS.includes(p.orientation) ? p.orientation : s.orientation,
    hollow: !!p.hollow && s.hollowable,
    sizing,
    schematic: p.schematic ?? '',
    parts,
    centerBlock: p.centerBlock ?? '',
    path,
  }, MAX_PARTS);
}

export const MAX_GROUPS = 8;
export const GROUP_ID = /^[A-Za-z0-9_-]{1,16}$/;

export function normalizeGroups(list: readonly Group[] | undefined): Group[] {
  const out: Group[] = [];
  const seen = new Set<string>();
  const limit = MAX_SIZE * 2;
  for (const g of (list ?? []).slice(0, MAX_GROUPS)) {
    if (!g || typeof g.id !== 'string' || !GROUP_ID.test(g.id) || seen.has(g.id)) continue;
    seen.add(g.id);
    const mods = normalizeMods(g.mods);
    const mirror = normalizeMirror(g.mirror);
    const name = normalizeShapeName(g.name);
    const pivot = normalizePivot(g.pivot);
    out.push({
      id: g.id,
      ...(name ? { name } : {}),
      operation: OPERATIONS.includes(g.operation) ? g.operation : 'UNITE',
      x: clampInt(g.x ?? 0, -limit, limit), y: clampInt(g.y ?? 0, -limit, limit), z: clampInt(g.z ?? 0, -limit, limit),
      repeat: clampInt(g.repeat ?? 1, 1, MAX_REPEAT),
      ...(g.hidden ? { hidden: true } : {}),
      ...(mirror ? { mirror } : {}),
      ...(mods.length ? { mods } : {}),
      ...(normalizeTurn(g.rx) ? { rx: normalizeTurn(g.rx) } : {}),
      ...(normalizeTurn(g.ry) ? { ry: normalizeTurn(g.ry) } : {}),
      ...(normalizeTurn(g.rz) ? { rz: normalizeTurn(g.rz) } : {}),
      ...(pivot ? { pivot } : {}),
      ...(typeof g.instanceOf === 'string' && LINK_ID.test(g.instanceOf) ? { instanceOf: g.instanceOf, ...(g.instanceScale ? { instanceScale: instanceScale(g.instanceScale) } : {}) } : {}),
    });
  }
  return out;
}

/** A group rotation in degrees: clamped to -180..180, 0 for anything that is not a finite number. */
function normalizeTurn(v: unknown): number {
  if (typeof v !== 'number' || !Number.isFinite(v)) return 0;
  return Math.round(Math.max(-180, Math.min(180, v)) * 100) / 100 || 0;
}

/** A group pivot: anchor 0..3 and whole-block offsets within +-512; undefined when it is the default. */
export function normalizePivot(p: Group['pivot'] | undefined): Group['pivot'] {
  if (!p || typeof p !== 'object') return undefined;
  const num = (v: unknown): number => (typeof v === 'number' && Number.isFinite(v) ? clampInt(v, -512, 512) : 0);
  const anchor = clampInt(typeof p.anchor === 'number' && Number.isFinite(p.anchor) ? p.anchor : 0, 0, 3) as 0 | 1 | 2 | 3;
  const out = { anchor, x: num(p.x) || 0, y: num(p.y) || 0, z: num(p.z) || 0 };
  return out.anchor === 0 && !out.x && !out.y && !out.z ? undefined : out;
}

function normalizeMirror(m: ShapeParams['mirror']): ShapeParams['mirror'] {
  if (!m) return undefined;
  const out: { x?: number; y?: number; z?: number } = {};
  for (const k of ['x', 'y', 'z'] as const) { const v = m[k]; if (typeof v === 'number' && Number.isFinite(v)) out[k] = clampInt(v, -2048, 2048); }
  return Object.keys(out).length ? out : undefined;
}

function normalizePart(part: Part): Part {
  const limit = MAX_SIZE * 2;
  const flat = part.shape.parts && part.shape.parts.length > 0 ? { ...part.shape, parts: [] } : part.shape;
  return {
    shape: normalize({ ...flat, parts: [] }),
    operation: OPERATIONS.includes(part.operation) ? part.operation : 'UNITE',
    x: clampInt(part.x ?? 0, -limit, limit),
    y: clampInt(part.y ?? 0, -limit, limit),
    z: clampInt(part.z ?? 0, -limit, limit),
    block: part.block ?? '',
    repeat: clampInt(part.repeat ?? 1, 1, MAX_REPEAT),
    camo: part.camo ?? '',
    ...(typeof part.group === 'string' && part.group ? { group: part.group } : {}),
    ...(typeof part.id === 'string' && LINK_ID.test(part.id) ? { id: part.id } : {}),
    ...(typeof part.instanceOf === 'string' && (part.instanceOf === MAIN_LINK || LINK_ID.test(part.instanceOf)) ? { instanceOf: part.instanceOf, ...(part.instanceScale ? { instanceScale: instanceScale(part.instanceScale) } : {}) } : {}),
  };
}

/** ShapeParams.getInt */
export function getInt(p: ShapeParams, key: string): number {
  return Math.round(p.values[key]);
}
