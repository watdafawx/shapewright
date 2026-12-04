/**
 * Concept spec: what a model returns for "build me X". It is the Shapewright design format (a shape with parts,
 * the same JSON the mod loads from config/shapewright/designs/) plus a palette and a list of detail passes.
 *
 * Parsing is forgiving about what it can fix (clamps numbers, maps option names to indexes) and strict about
 * what it cannot. Everything it changed or refused comes back as an Issue, so a model can be shown the list
 * and asked to repair its answer.
 */

import { MAX_PARTS, MAX_REPEAT, MAX_SIZE, specOf } from '../gen/params';
import type { Operation, ParamSpec, ShapeParams } from '../gen/types';
import { paramsFromJson } from '../io/presets';
import { PALETTE_PATTERNS, type PalettePattern } from '../palette';
import { HIDDEN_SHAPES } from './catalog';

export interface Issue {
  /** where in the spec, e.g. "shape.parts[2].shape.values.radius" */
  path: string;
  message: string;
  /** the spec cannot be built (vs. fixed up automatically) */
  fatal: boolean;
}

export type PostOp =
  | { op: 'scatter'; from: string; to: string[]; chance: number; seed: number }
  | { op: 'trimEdges'; from?: string; trim: string; mode: 'edges' | 'corners' }
  | { op: 'lights'; block: string; spacing: number; faces: 'side' | 'all' | 'down'; from?: string };

export interface ConceptSpec {
  name: string;
  /** one line: what it is */
  note: string;
  shape: ShapeParams;
  palette: { entries: { block: string; weight: number }[]; pattern: PalettePattern; band: number };
  seed: number;
  post: PostOp[];
}

export interface ParseOptions {
  /** true when the id is a real block (default: any `namespace:path` id is accepted) */
  isBlock?: (id: string) => boolean;
}

export const MAX_POST = 8;
const MAX_PALETTE = 16;
const OPERATIONS: readonly Operation[] = ['UNITE', 'SUBTRACT', 'INTERSECT', 'EXCLUDE'];
const ORIENTATIONS = ['FLAT', 'UPRIGHT_NS', 'UPRIGHT_EW'];
type Obj = Record<string, unknown>;

function isObj(v: unknown): v is Obj {
  return typeof v === 'object' && v !== null && !Array.isArray(v);
}

function finite(v: unknown): number | null {
  if (typeof v === 'number' && Number.isFinite(v)) return v;
  if (typeof v === 'string' && v.trim() !== '' && Number.isFinite(Number(v))) return Number(v);
  return null;
}

function clamp(v: number, lo: number, hi: number): number {
  return Math.min(hi, Math.max(lo, v));
}

const BLOCK_ID = /^[a-z0-9_.-]+:[a-z0-9_./-]+(\[[^\]]*\])?$/;

class Ctx {
  readonly issues: Issue[] = [];
  constructor(readonly o: ParseOptions) {}
  warn(path: string, message: string): void { this.issues.push({ path, message, fatal: false }); }
  fail(path: string, message: string): void { this.issues.push({ path, message, fatal: true }); }

  /** A block id, with `minecraft:` added when the namespace is missing. Null (and an issue) when it is not a block. */
  block(v: unknown, path: string, fatal = false): string | null {
    if (typeof v !== 'string' || v.trim() === '') { (fatal ? this.fail : this.warn).call(this, path, 'expected a block id like "minecraft:stone_bricks"'); return null; }
    let id = v.trim().toLowerCase();
    if (id.indexOf(':') < 0) id = 'minecraft:' + id;
    const bare = id.indexOf('[') < 0 ? id : id.slice(0, id.indexOf('['));
    if (!BLOCK_ID.test(id) || (this.o.isBlock && !this.o.isBlock(bare))) {
      (fatal ? this.fail : this.warn).call(this, path, `"${v}" is not a known block id`);
      return null;
    }
    return id;
  }
}

function paramValue(c: Ctx, ps: ParamSpec, raw: unknown, path: string): number | null {
  let n: number | null = finite(raw);
  if (n === null && typeof raw === 'string' && ps.options.length > 0) {
    const i = ps.options.findIndex((o) => o.toLowerCase() === raw.trim().toLowerCase());
    if (i >= 0) n = i;
  }
  if (n === null && typeof raw === 'boolean') n = raw ? 1 : 0;
  if (n === null) { c.warn(path, `expected a number${ps.options.length ? ` or one of ${ps.options.join(', ')}` : ''}, got ${JSON.stringify(raw)} (using the default)`); return null; }
  const v = ps.integer ? Math.round(n) : n;
  const k = clamp(v, ps.min, ps.max);
  if (k !== v) c.warn(path, `${v} is outside ${ps.min}..${ps.max} (clamped to ${k})`);
  return k;
}

/** One shape (main or part) cleaned into the preset JSON form. */
function cleanShape(c: Ctx, raw: unknown, path: string, allowParts: boolean): Obj | null {
  if (!isObj(raw)) { c.fail(path, 'expected an object with a "type"'); return null; }
  const typeRaw = typeof raw.type === 'string' ? raw.type.trim().toUpperCase().replace(/[\s-]+/g, '_') : '';
  let spec;
  try { spec = typeRaw ? specOf(typeRaw) : null; } catch { spec = null; }
  if (!spec || HIDDEN_SHAPES.has(spec.name)) { c.fail(`${path}.type`, `unknown shape "${String(raw.type)}"`); return null; }

  const size = finite(raw.size);
  let sz = size === null ? spec.defaultSize : Math.round(size);
  if (size !== null && (sz < 1 || sz > MAX_SIZE)) { c.warn(`${path}.size`, `${sz} is outside 1..${MAX_SIZE} (clamped)`); }
  sz = clamp(sz, 1, MAX_SIZE);

  const values: Obj = {};
  if (raw.values !== undefined) {
    if (!isObj(raw.values)) c.warn(`${path}.values`, 'expected an object of parameter values (ignored)');
    else {
      for (const key of Object.keys(raw.values)) {
        const ps = spec.params.find((p) => p.key === key);
        if (!ps) { c.warn(`${path}.values.${key}`, `${spec.name} has no parameter "${key}" (ignored)`); continue; }
        const v = paramValue(c, ps, (raw.values as Obj)[key], `${path}.values.${key}`);
        if (v !== null) values[key] = v;
      }
    }
  }

  const out: Obj = { type: spec.name, size: sz, values, hollow: raw.hollow === true };
  if (typeof raw.orientation === 'string' && ORIENTATIONS.includes(raw.orientation.toUpperCase())) out.orientation = raw.orientation.toUpperCase();
  else if (raw.orientation !== undefined) c.warn(`${path}.orientation`, `expected one of ${ORIENTATIONS.join(', ')} (using the shape's default)`);
  if (raw.hollow === true && !spec.hollowable) c.warn(`${path}.hollow`, `${spec.name} cannot be hollow (ignored)`);
  // TEXT and EQUATION keep their text / formula in `schematic`
  if ((spec.name === 'TEXT' || spec.name === 'EQUATION') && typeof raw.schematic === 'string') out.schematic = raw.schematic;

  if (raw.parts !== undefined) {
    if (!allowParts) c.warn(`${path}.parts`, 'a part cannot have parts of its own (ignored)');
    else if (!Array.isArray(raw.parts)) c.warn(`${path}.parts`, 'expected an array (ignored)');
    else {
      if (raw.parts.length > MAX_PARTS) c.warn(`${path}.parts`, `at most ${MAX_PARTS} parts; ${raw.parts.length - MAX_PARTS} dropped`);
      const parts: Obj[] = [];
      raw.parts.slice(0, MAX_PARTS).forEach((pr: unknown, i: number) => {
        const pp = `${path}.parts[${i}]`;
        if (!isObj(pr)) { c.warn(pp, 'expected an object (dropped)'); return; }
        const shape = cleanShape(c, pr.shape, `${pp}.shape`, false);
        if (!shape) return; // fatal already recorded
        const part: Obj = { shape, operation: 'UNITE', x: 0, y: 0, z: 0 };
        if (pr.operation !== undefined) {
          const op = typeof pr.operation === 'string' ? pr.operation.toUpperCase() : '';
          if (OPERATIONS.includes(op as Operation)) part.operation = op;
          else c.warn(`${pp}.operation`, `expected one of ${OPERATIONS.join(', ')} (using UNITE)`);
        }
        for (const ax of ['x', 'y', 'z'] as const) {
          if (pr[ax] === undefined) continue;
          const n = finite(pr[ax]);
          if (n === null) c.warn(`${pp}.${ax}`, 'expected a number (using 0)');
          else part[ax] = Math.round(n);
        }
        if (pr.block !== undefined && pr.block !== '') {
          const b = c.block(pr.block, `${pp}.block`);
          if (b) part.block = b;
        }
        if (pr.repeat !== undefined) {
          const n = finite(pr.repeat);
          if (n === null) c.warn(`${pp}.repeat`, 'expected a number (using 1)');
          else part.repeat = clamp(Math.round(n), 1, MAX_REPEAT);
        }
        parts.push(part);
      });
      if (parts.length > 0) out.parts = parts;
    }
  }
  return out;
}

function cleanPost(c: Ctx, raw: unknown): PostOp[] {
  if (raw === undefined) return [];
  if (!Array.isArray(raw)) { c.warn('post', 'expected an array (ignored)'); return []; }
  if (raw.length > MAX_POST) c.warn('post', `at most ${MAX_POST} detail passes; ${raw.length - MAX_POST} dropped`);
  const out: PostOp[] = [];
  raw.slice(0, MAX_POST).forEach((r: unknown, i: number) => {
    const p = `post[${i}]`;
    if (!isObj(r)) { c.warn(p, 'expected an object (dropped)'); return; }
    const op = r.op;
    if (op === 'scatter') {
      const from = c.block(r.from, `${p}.from`);
      const toRaw = Array.isArray(r.to) ? r.to : r.to === undefined ? [] : [r.to];
      const to = toRaw.map((b: unknown, k: number) => c.block(b, `${p}.to[${k}]`)).filter((b): b is string => b !== null);
      const ch = finite(r.chance);
      if (!from || to.length === 0) { c.warn(p, 'scatter needs a known "from" block and at least one known "to" block (dropped)'); return; }
      if (ch === null) { c.warn(`${p}.chance`, 'expected a number 0..1 (dropped)'); return; }
      const sd = finite(r.seed);
      out.push({ op: 'scatter', from, to, chance: clamp(ch, 0, 1), seed: sd === null ? i + 1 : Math.round(sd) });
    } else if (op === 'trimEdges') {
      const trim = c.block(r.trim, `${p}.trim`);
      if (!trim) { c.warn(p, 'trimEdges needs a known "trim" block (dropped)'); return; }
      const from = r.from === undefined || r.from === '' ? undefined : c.block(r.from, `${p}.from`) ?? undefined;
      out.push({ op: 'trimEdges', trim, from, mode: r.mode === 'corners' ? 'corners' : 'edges' });
    } else if (op === 'lights') {
      const block = c.block(r.block, `${p}.block`);
      const sp = finite(r.spacing);
      if (!block) { c.warn(p, 'lights needs a known "block" (dropped)'); return; }
      const from = r.from === undefined || r.from === '' ? undefined : c.block(r.from, `${p}.from`) ?? undefined;
      const faces = r.faces === 'all' || r.faces === 'down' ? r.faces : 'side';
      out.push({ op: 'lights', block, spacing: clamp(Math.round(sp ?? 4), 2, 32), faces, from });
    } else {
      c.warn(p, `unknown detail pass ${JSON.stringify(op)}; use "scatter", "trimEdges" or "lights" (dropped)`);
    }
  });
  return out;
}

/** Parses a model's answer (an object, or JSON text, optionally inside a ```json fence). Never throws. */
export function parseConcept(input: unknown, options: ParseOptions = {}): { spec: ConceptSpec | null; issues: Issue[] } {
  const c = new Ctx(options);
  let root: unknown = input;
  if (typeof input === 'string') {
    let text = input.trim();
    const fence = /```(?:json)?\s*([\s\S]*?)```/i.exec(text);
    if (fence) text = fence[1].trim();
    else {
      const a = text.indexOf('{'), b = text.lastIndexOf('}');
      if (a >= 0 && b > a) text = text.slice(a, b + 1);
    }
    try { root = JSON.parse(text); } catch (e) {
      c.fail('', `not valid JSON: ${e instanceof Error ? e.message : String(e)}`);
      return { spec: null, issues: c.issues };
    }
  }
  if (!isObj(root)) { c.fail('', 'expected a JSON object'); return { spec: null, issues: c.issues }; }

  const shapeObj = cleanShape(c, root.shape, 'shape', true);

  const palRaw = root.palette;
  const entries: { block: string; weight: number }[] = [];
  let pattern: PalettePattern = 'RANDOM';
  let band = 4;
  if (!isObj(palRaw) || !Array.isArray(palRaw.entries) || palRaw.entries.length === 0) {
    c.fail('palette.entries', 'expected a non-empty array of { "block", "weight" }');
  } else {
    if (palRaw.entries.length > MAX_PALETTE) c.warn('palette.entries', `at most ${MAX_PALETTE} blocks; ${palRaw.entries.length - MAX_PALETTE} dropped`);
    palRaw.entries.slice(0, MAX_PALETTE).forEach((e: unknown, i: number) => {
      const p = `palette.entries[${i}]`;
      const raw = isObj(e) ? e : { block: e };
      const b = c.block(raw.block, `${p}.block`);
      if (!b) return;
      const w = finite(raw.weight);
      entries.push({ block: b, weight: w !== null && w > 0 ? w : 1 });
    });
    if (entries.length === 0) c.fail('palette.entries', 'none of the palette blocks are known');
    if (palRaw.pattern !== undefined) {
      const pat = typeof palRaw.pattern === 'string' ? palRaw.pattern.toUpperCase() : '';
      if ((PALETTE_PATTERNS as readonly string[]).includes(pat)) pattern = pat as PalettePattern;
      else c.warn('palette.pattern', `expected one of ${PALETTE_PATTERNS.join(', ')} (using RANDOM)`);
    }
    const bd = finite(palRaw.band);
    if (bd !== null) band = clamp(Math.round(bd), 1, 64);
  }

  const post = cleanPost(c, root.post);
  const sd = finite(root.seed);
  if (c.issues.some((i) => i.fatal) || !shapeObj) return { spec: null, issues: c.issues };

  let shape: ShapeParams;
  try { shape = paramsFromJson(JSON.stringify({ shape: shapeObj })); } catch (e) {
    c.fail('shape', `could not read the shape: ${e instanceof Error ? e.message : String(e)}`);
    return { spec: null, issues: c.issues };
  }
  const name = typeof root.name === 'string' && root.name.trim() ? root.name.trim().slice(0, 80) : shape.type;
  const note = typeof root.note === 'string' ? root.note.trim().slice(0, 300) : '';
  return { spec: { name, note, shape, palette: { entries, pattern, band }, seed: sd === null ? 0 : Math.round(sd), post }, issues: c.issues };
}

/** The issues as plain text lines, for a repair message to a model. */
export function issueText(issues: readonly Issue[]): string {
  return issues.map((i) => `- ${i.path || '(root)'}: ${i.message}${i.fatal ? ' [must fix]' : ''}`).join('\n');
}
