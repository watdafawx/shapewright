// Validation of untrusted bridge JSON. Never trust a field's type; clamp counts; drop bad entries.

import { BRIDGE_VERSION, BridgeError, type BridgeBlock, type BridgeStatus } from './types';

export const MAX_BLOCKS = 100_000;
const MAX_COUNT = 10_000_000;
const MAX_TILE = 1_000_000;
const MAX_NAMESPACES = 4096;
const MAX_PROPS = 32;
const MAX_PROP_VALUES = 64;

const ID_RE = /^[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}$/;
const NS_RE = /^[a-z0-9_.-]{1,64}$/;
const COLOR_RE = /^#?([0-9a-f]{6})$/i;

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);

function count(v: unknown): number {
  if (typeof v !== 'number' || !Number.isFinite(v)) return 0;
  return Math.max(0, Math.min(MAX_COUNT, Math.floor(v)));
}

function text(v: unknown, max: number, fallback = ''): string {
  if (typeof v !== 'string') return fallback;
  // control characters have no business in names
  // eslint-disable-next-line no-control-regex
  const s = v.replace(/[\u0000-\u001f\u007f]/g, '').trim();
  return s.length > max ? s.slice(0, max) : s;
}

function tile(v: unknown): number {
  if (typeof v !== 'number' || !Number.isInteger(v) || v < 0 || v > MAX_TILE) return -1;
  return v;
}

export function parseColor(v: unknown, fallback = 0x808080): number {
  if (typeof v !== 'string') return fallback;
  const m = COLOR_RE.exec(v.trim());
  return m ? parseInt(m[1], 16) : fallback;
}

export function parseStatus(raw: unknown): BridgeStatus {
  if (!isObj(raw)) throw new BridgeError('protocol', 'The game answered with something that is not a Shapewright bridge.');
  if (raw.bridge !== BRIDGE_VERSION) {
    throw new BridgeError('protocol', typeof raw.bridge === 'number'
      ? `Unsupported bridge version ${raw.bridge}: update the web app or the mod.` : 'The game answered with something that is not a Shapewright bridge.');
  }
  const namespaces: Record<string, number> = {};
  if (isObj(raw.namespaces)) {
    let n = 0;
    for (const [k, v] of Object.entries(raw.namespaces)) {
      if (!NS_RE.test(k) || n >= MAX_NAMESPACES) continue;
      namespaces[k] = count(v);
      n++;
    }
  }
  return {
    bridge: BRIDGE_VERSION,
    mod: text(raw.mod, 40, 'shapewright'),
    version: text(raw.version, 40, '?'),
    mc: text(raw.mc, 20, '?'),
    loader: text(raw.loader, 20, '?'),
    blocks: count(raw.blocks),
    modded: count(raw.modded),
    namespaces,
    inWorld: raw.inWorld === true,
  };
}

function parseProps(v: unknown): Record<string, string[]> {
  const out: Record<string, string[]> = {};
  if (!isObj(v)) return out;
  let n = 0;
  for (const [k, vals] of Object.entries(v)) {
    if (n >= MAX_PROPS) break;
    if (!/^[a-z0-9_]{1,40}$/.test(k) || !Array.isArray(vals)) continue;
    const list: string[] = [];
    for (const x of vals) {
      if (list.length >= MAX_PROP_VALUES) break;
      if (typeof x === 'string' && /^[a-z0-9_]{1,40}$/.test(x)) list.push(x);
    }
    if (list.length) { out[k] = list; n++; }
  }
  return out;
}

/** Validate one block entry. Returns null when the entry is unusable (bad id). */
export function parseBlock(raw: unknown): BridgeBlock | null {
  if (!isObj(raw)) return null;
  if (typeof raw.id !== 'string' || !ID_RE.test(raw.id)) return null;
  const id = raw.id;
  const path = id.slice(id.indexOf(':') + 1);
  const fallbackName = path.replace(/[_/]+/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase());
  const dflt = text(raw.default, 300);
  return {
    id,
    name: text(raw.name, 120) || fallbackName,
    color: parseColor(raw.color),
    cube: raw.cube === true,
    tint: raw.tint === true,
    solid: raw.solid === true,
    technical: raw.technical === true,
    top: tile(raw.top),
    side: tile(raw.side),
    bottom: tile(raw.bottom),
    props: parseProps(raw.props),
    default: dflt.startsWith(id) ? dflt : id,
  };
}

/** Validate the GET /api/blocks body. Bad entries and duplicates are dropped; the list is capped. */
export function parseBlocks(raw: unknown): BridgeBlock[] {
  if (!isObj(raw) || raw.bridge !== BRIDGE_VERSION || !Array.isArray(raw.blocks)) {
    throw new BridgeError('protocol', 'The game sent a block list in an unknown format.');
  }
  const seen = new Set<string>();
  const out: BridgeBlock[] = [];
  for (const e of raw.blocks) {
    if (out.length >= MAX_BLOCKS) break;
    const b = parseBlock(e);
    if (!b || seen.has(b.id)) continue;
    seen.add(b.id);
    out.push(b);
  }
  return out;
}

const PNG_MAGIC = [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a];

export function isPng(bytes: Uint8Array): boolean {
  if (bytes.length < 33) return false;
  for (let i = 0; i < 8; i++) if (bytes[i] !== PNG_MAGIC[i]) return false;
  return true;
}

/** Width and height from the IHDR chunk of a PNG, or null. */
export function pngSize(bytes: Uint8Array): { w: number; h: number } | null {
  if (!isPng(bytes)) return null;
  const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  return { w: dv.getUint32(16), h: dv.getUint32(20) };
}
