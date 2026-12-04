/**
 * Colour palette -> block palette mapping.
 *
 * Every colour is matched to the nearest distinct, solid, opaque block of the catalog in CIELAB (same colour maths
 * as designers/suggest.ts; shared-texture copies collapsed). Functional or odd-looking blocks (ores, crafting
 * stations, leaves, TNT, ...) are never picked; sand, concrete powder, snow and glazed terracotta are allowed.
 */

import { catalogVersion, rgbOf, type BlockInfo } from './blocks.js';
import type { PalettePattern } from './pattern.js';
import type { ColorPalette } from './colorPalettes.js';
import type { PalettePreset } from './presets.js';
import { distance, lab, lch } from './suggester.js';

type Vec3 = [number, number, number];

export interface BlocksFromColorsOptions {
  /** Number of blocks wanted (3..12 clamped); colours beyond it are thinned to the most distinct ones. Default: all colours up to 12. */
  count?: number;
  /** Only full cubes (default true). When false stairs, slabs, walls and fences are allowed too. */
  cubeOnly?: boolean;
  /** Blocks to skip: full ids ("minecraft:wool"), bare names ("glowstone") or fragments ("wool", "froglight"). */
  avoid?: readonly string[];
  /** 'given' keeps the colour order, 'light-dark' / 'dark-light' sorts by lightness. Default 'given'. */
  order?: 'given' | 'light-dark' | 'dark-light';
}

export interface ColorMatch {
  /** Block id (namespaced). */
  id: string;
  /** Target colour 0xRRGGBB. */
  target: number;
  /** Block colour 0xRRGGBB. */
  rgb: number;
  /** CIE76 distance between target and block colour. */
  delta: number;
}

// ------------------------------------------------------------------------------------------------ colour parsing

/** '#abc', '#aabbcc', 'aabbcc' or a 0xRRGGBB number -> 0xRRGGBB, or null. */
export function hexToRgb(input: string | number): number | null {
  if (typeof input === 'number') return Number.isFinite(input) ? input & 0xffffff : null;
  let s = input.trim();
  if (s.startsWith('#')) s = s.slice(1);
  if (/^[0-9a-fA-F]{3}$/.test(s)) s = s.split('').map((c) => c + c).join('');
  if (!/^[0-9a-fA-F]{6}$/.test(s)) return null;
  return parseInt(s, 16);
}

export function rgbToHex(rgb: number): string {
  return `#${(rgb & 0xffffff).toString(16).padStart(6, '0')}`;
}

// ------------------------------------------------------------------------------------------------ block pool

/** Blocks never picked: ores, machines, containers, plants and other blocks that look wrong as a building material. */
const MAP_EXCLUDE: readonly string[] = [
  'tnt', 'spawner', 'command', 'barrier', 'bedrock', 'sponge', 'slime', 'leaves', 'ore', 'egg', 'cake',
  'piston', 'observer', 'dropper', 'dispenser', 'furnace', 'smoker', 'blast_furnace', 'crafting', 'jukebox',
  'note_block', 'melon', 'pumpkin', 'jack_o', 'target', 'sculk', 'bee_nest', 'beehive', 'composter', 'barrel',
  'bookshelf', 'lectern', 'loom', 'cartography', 'fletching', 'smithing', 'crafter', 'vault', 'trial',
  'shulker', 'farmland', 'grass_block', 'dirt_path', 'mycelium', 'podzol', 'respawn', 'lodestone', 'mushroom',
  'ancient_debris', 'dried_kelp', 'wet_sponge',
];

interface Pool { ids: string[]; labs: Float64Array; rgbs: number[] }
const pools = new WeakMap<readonly BlockInfo[], { v: number; cube?: Pool; any?: Pool }>();

function preferredId(a: string, b: string): string {
  const va = a.startsWith('minecraft:'), vb = b.startsWith('minecraft:');
  if (va !== vb) return va ? a : b;
  const pa = a.slice(a.indexOf(':') + 1), pb = b.slice(b.indexOf(':') + 1);
  return pa.length < pb.length || (pa.length === pb.length && a <= b) ? a : b;
}

function poolOf(catalog: readonly BlockInfo[], cubeOnly: boolean): Pool {
  let entry = pools.get(catalog);
  if (!entry || entry.v !== catalogVersion()) { entry = { v: catalogVersion() }; pools.set(catalog, entry); }
  const key = cubeOnly ? 'cube' : 'any';
  const cached = entry[key];
  if (cached) return cached;
  const byTex = new Map<number, string>();
  const candidates: BlockInfo[] = [];
  for (const b of catalog) {
    if (cubeOnly ? b.shape !== 'cube' : false) continue;
    if (b.shape === 'other') continue;
    if (!b.solid && b.shape === 'cube') continue;
    if (b.transparent) continue;
    const path = b.id.slice(b.id.indexOf(':') + 1);
    if (MAP_EXCLUDE.some((f) => path.includes(f))) continue;
    candidates.push(b);
    const texKey = b.tex.side * 8 + ['cube', 'stairs', 'slab', 'wall', 'fence'].indexOf(b.shape);
    const cur = byTex.get(texKey);
    byTex.set(texKey, cur === undefined ? b.id : preferredId(cur, b.id));
  }
  const kept = candidates
    .filter((b) => byTex.get(b.tex.side * 8 + ['cube', 'stairs', 'slab', 'wall', 'fence'].indexOf(b.shape)) === b.id)
    .sort((x, y) => (x.id < y.id ? -1 : 1));
  const labs = new Float64Array(kept.length * 3);
  const ids: string[] = [], rgbs: number[] = [];
  kept.forEach((b, i) => {
    const rgb = rgbOf(b.color);
    const l = lab(rgb);
    labs[i * 3] = l[0]; labs[i * 3 + 1] = l[1]; labs[i * 3 + 2] = l[2];
    ids.push(b.id); rgbs.push(rgb);
  });
  const pool: Pool = { ids, labs, rgbs };
  entry[key] = pool;
  return pool;
}

function isAvoided(id: string, avoid: readonly string[]): boolean {
  if (avoid.length === 0) return false;
  const path = id.slice(id.indexOf(':') + 1);
  for (const raw of avoid) {
    const a = raw.trim().toLowerCase();
    if (!a) continue;
    if (id === a || path === a || id === `minecraft:${a}` || path.includes(a)) return true;
  }
  return false;
}

// ------------------------------------------------------------------------------------------------ matching

/** Nearest pool index not in `used` (and not avoided), or -1. */
function nearest(target: Vec3, pool: Pool, used: ReadonlySet<number>, skip: ReadonlySet<number>): { idx: number; d: number } {
  let best = -1, bestD = Infinity;
  for (let i = 0; i < pool.ids.length; i++) {
    if (used.has(i) || skip.has(i)) continue;
    const dl = target[0] - pool.labs[i * 3], da = target[1] - pool.labs[i * 3 + 1], db = target[2] - pool.labs[i * 3 + 2];
    const d = dl * dl + da * da + db * db;
    if (d < bestD) { bestD = d; best = i; }
  }
  return { idx: best, d: best < 0 ? Infinity : Math.sqrt(bestD) };
}

function avoidSet(pool: Pool, avoid: readonly string[]): Set<number> {
  const s = new Set<number>();
  if (avoid.length === 0) return s;
  for (let i = 0; i < pool.ids.length; i++) if (isAvoided(pool.ids[i], avoid)) s.add(i);
  return s;
}

/**
 * Maps each target colour to a distinct block. Closest matches are assigned first so a colour that has a good
 * block keeps it; a colour whose best block is taken falls back to its next nearest. Result is in target order.
 */
function assign(targets: readonly number[], pool: Pool, avoid: readonly string[]): ColorMatch[] {
  const skip = avoidSet(pool, avoid);
  const labs = targets.map((c) => lab(c));
  const used = new Set<number>();
  const result: (ColorMatch | null)[] = targets.map(() => null);
  const pending = new Set<number>(targets.map((_, i) => i));
  while (pending.size > 0) {
    let bestT = -1, bestIdx = -1, bestD = Infinity;
    for (const t of pending) {
      const n = nearest(labs[t], pool, used, skip);
      if (n.idx >= 0 && n.d < bestD) { bestD = n.d; bestT = t; bestIdx = n.idx; }
    }
    if (bestT < 0) break;
    used.add(bestIdx);
    pending.delete(bestT);
    result[bestT] = { id: pool.ids[bestIdx], target: targets[bestT], rgb: pool.rgbs[bestIdx], delta: bestD };
  }
  return result.filter((m): m is ColorMatch => m !== null);
}

/** Thin a colour list to `n` entries, keeping the most distinct ones (farthest-point sampling in Lab, deterministic). */
export function thinColors(colors: readonly number[], n: number): number[] {
  const uniq = [...new Set(colors.map((c) => c & 0xffffff))];
  if (uniq.length <= n) return uniq;
  const labs = uniq.map((c) => lab(c));
  // start with the colour closest to the mean (a "typical" one), then repeatedly add the farthest from the chosen set
  const mean: Vec3 = [0, 0, 0];
  for (const l of labs) { mean[0] += l[0]; mean[1] += l[1]; mean[2] += l[2]; }
  mean[0] /= labs.length; mean[1] /= labs.length; mean[2] /= labs.length;
  let first = 0, fd = Infinity;
  labs.forEach((l, i) => { const d = distance(l, mean); if (d < fd) { fd = d; first = i; } });
  const chosen = [first];
  const minD = labs.map((l) => distance(l, labs[first]));
  while (chosen.length < n) {
    let bi = -1, bd = -1;
    for (let i = 0; i < labs.length; i++) if (minD[i] > bd) { bd = minD[i]; bi = i; }
    chosen.push(bi);
    for (let i = 0; i < labs.length; i++) minD[i] = Math.min(minD[i], distance(labs[i], labs[bi]));
  }
  chosen.sort((a, b) => a - b); // keep the original colour order
  return chosen.map((i) => uniq[i]);
}

const lightness = (rgb: number): number => lab(rgb)[0];

/** Colour -> block matches, with per-colour detail (for previews). */
export function matchColors(colors: readonly (string | number)[], catalog: readonly BlockInfo[], opts: BlocksFromColorsOptions = {}): ColorMatch[] {
  const parsed: number[] = [];
  for (const c of colors) { const v = hexToRgb(c); if (v !== null) parsed.push(v); }
  if (parsed.length === 0) return [];
  const count = Math.max(3, Math.min(12, Math.round(opts.count ?? Math.min(12, parsed.length))));
  const pool = poolOf(catalog, opts.cubeOnly !== false);
  const targets = thinColors(parsed, count);
  let out = assign(targets, pool, opts.avoid ?? []);
  if (opts.order === 'light-dark') out = out.sort((a, b) => lightness(b.rgb) - lightness(a.rgb));
  else if (opts.order === 'dark-light') out = out.sort((a, b) => lightness(a.rgb) - lightness(b.rgb));
  return out;
}

/** Nearest distinct solid blocks for a list of hex colours. See BlocksFromColorsOptions. */
export function blocksFromColors(colors: readonly (string | number)[], catalog: readonly BlockInfo[], opts: BlocksFromColorsOptions = {}): string[] {
  return matchColors(colors, catalog, opts).map((m) => m.id);
}

// ------------------------------------------------------------------------------------------------ palettes

/** Sensible pattern for an ordered block list: ramps blend, two blocks check, everything else scatters. */
export function patternFor(rgbs: readonly number[]): PalettePattern {
  if (rgbs.length === 2) return 'CHECKER';
  if (rgbs.length < 3) return 'RANDOM';
  const ls = rgbs.map(lightness);
  let up = 0, down = 0;
  for (let i = 1; i < ls.length; i++) { if (ls[i] > ls[i - 1] + 1) up++; else if (ls[i] < ls[i - 1] - 1) down++; }
  const steps = ls.length - 1;
  return (up === steps || down === steps) ? 'GRADIENT' : 'RANDOM';
}

/** A block palette preset made from a colour palette. */
export function paletteFromColorPalette(cp: Pick<ColorPalette, 'name' | 'colors' | 'tags'>, catalog: readonly BlockInfo[], opts: BlocksFromColorsOptions = {}): PalettePreset {
  const m = matchColors(cp.colors, catalog, opts);
  return { name: cp.name, blocks: m.map((x) => x.id), pattern: patternFor(m.map((x) => x.rgb)), tags: cp.tags };
}

// ------------------------------------------------------------------------------------------------ themes

const chroma = (rgb: number): number => lch(lab(rgb))[1];

/** Blend two 0xRRGGBB colours in Lab-ish (plain RGB average is enough to pad small palettes). */
const mix = (a: number, b: number): number => {
  const ch = (s: number): number => Math.round((((a >> s) & 255) + ((b >> s) & 255)) / 2);
  return (ch(16) << 16) | (ch(8) << 8) | ch(0);
};

/** Five target colours [BASE, PRIMARY, SECONDARY, TRIM, ACCENT] chosen from a colour list by role. */
export function themeRoleColors(colors: readonly (string | number)[]): [number, number, number, number, number] {
  const parsed: number[] = [];
  for (const c of colors) { const v = hexToRgb(c); if (v !== null) parsed.push(v); }
  let five = thinColors(parsed.length ? parsed : [0x808080], 5);
  // pad small palettes with mixes of neighbours (lighter/darker steps), never beyond 5
  for (let i = 0; five.length < 5; i = (i + 1) % five.length) {
    const sorted = [...five].sort((a, b) => lightness(a) - lightness(b));
    five = [...five, five.length === 1 ? mix(sorted[0], 0xffffff) : mix(sorted[i % (sorted.length - 1)], sorted[(i % (sorted.length - 1)) + 1])];
  }
  const rest = [...five];
  const take = (pick: (a: number, b: number) => number): number => {
    let bi = 0;
    for (let i = 1; i < rest.length; i++) if (pick(rest[i], rest[bi]) < 0) bi = i;
    return rest.splice(bi, 1)[0];
  };
  const base = take((a, b) => chroma(a) - chroma(b));                               // calmest colour
  const baseL = lightness(base);
  const trim = take((a, b) => Math.abs(lightness(b) - baseL) - Math.abs(lightness(a) - baseL)); // contrasts the base
  const accent = take((a, b) => chroma(b) * (lightness(b) > 40 ? 1.2 : 1) - chroma(a) * (lightness(a) > 40 ? 1.2 : 1)); // loudest
  const mid = rest.sort((a, b) => lightness(a) - lightness(b));
  return [base, mid[1], mid[0], trim, accent];
}

/** Five slot blocks [BASE, PRIMARY, SECONDARY, TRIM, ACCENT] from a colour list; the five blocks are distinct. */
export function themeFromColors(colors: readonly (string | number)[], catalog: readonly BlockInfo[], opts: { avoid?: readonly string[] } = {}): [string, string, string, string, string] {
  const targets = themeRoleColors(colors);
  const pool = poolOf(catalog, true);
  // map in role priority so PRIMARY / BASE win contested blocks (assign() itself is closest-first, which also works)
  const m = assign(targets, pool, opts.avoid ?? []);
  const ids = m.map((x) => x.id);
  while (ids.length < 5) ids.push(pool.ids[ids.length] ?? 'minecraft:stone');
  return ids.slice(0, 5) as [string, string, string, string, string];
}

