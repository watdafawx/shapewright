/**
 * Exact port of SurfacePaletteGenerator.java.
 *
 * Generates harmonious 5-slot architectural palettes ([base, primary, secondary, trim, accent])
 * either randomly or matched to any locked anchor slots.
 */

import { BlockColorCache } from './blocks.js';
import { JavaRandom } from './javaRandom.js';

export type SurfacePalette = [string, string, string, string, string];

export const LIGHT_BLOCKS: readonly string[] = [
  'minecraft:sea_lantern',
  'minecraft:glowstone',
  'minecraft:shroomlight',
  'minecraft:ochre_froglight',
  'minecraft:verdant_froglight',
  'minecraft:pearlescent_froglight',
];

export const EXCLUDE_FRAGMENTS: readonly string[] = [
  'tnt', 'spawner', 'command', 'barrier', 'bedrock', 'sponge', 'slime', 'honey',
  'magma', 'ice', 'leaves', 'ore', 'coral', 'egg', 'cake', 'redstone', 'piston',
  'observer', 'dropper', 'dispenser', 'furnace', 'smoker', 'blast', 'crafting',
  'jukebox', 'note_block', 'melon', 'pumpkin', 'hay', 'target', 'sculk', 'mushroom',
  'bee', 'hive', 'composter', 'barrel', 'bookshelf', 'lectern', 'loom', 'cartography',
  'fletching', 'smithing', 'chiseled_bookshelf', 'crafter', 'vault', 'trial',
  'shulker', 'glazed', 'powder', 'sand', 'gravel', 'dirt', 'grass', 'podzol',
  'mycelium', 'farmland', 'path', 'snow', 'clay', 'soul_', 'netherrack', 'end_stone',
  'raw_', 'ancient_debris', 'netherite', 'diamond_block', 'emerald_block', 'lapis_block',
  'gold_block', 'iron_block', 'coal_block', 'dried_kelp', 'bone_block', 'wart_block',
];

interface HslEntry {
  id: string;
  h: number;
  s: number;
  l: number;
}

const HARMONY_SCHEMES = [28, -28, 180, 150, -150, 120, 0] as const;

/**
 * Generates a 5-slot architectural palette ([base, primary, secondary, trim, accent]).
 * Any slot with locked[i] === true is preserved verbatim; unlocked slots harmonize with locked anchors.
 */
export function generateSurfacePalette(
  current: readonly string[] = ['minecraft:stone', 'minecraft:stone', 'minecraft:stone', 'minecraft:stone', 'minecraft:sea_lantern'],
  locked?: readonly boolean[],
  seed: number | bigint = Date.now(),
  colorMap?: ReadonlyMap<string, number>
): SurfacePalette {
  const sourceColors = colorMap ?? BlockColorCache.distinctColors();
  const pool = buildPool(sourceColors);
  const out: SurfacePalette = [
    current[0] ?? 'minecraft:stone',
    current[1] ?? 'minecraft:stone',
    current[2] ?? 'minecraft:stone',
    current[3] ?? 'minecraft:stone',
    current[4] ?? 'minecraft:sea_lantern',
  ];
  if (pool.length === 0) return out;

  const rng = new JavaRandom(seed);
  const used = new Set<string>();
  const anchors: HslEntry[] = [];

  for (let i = 0; i < 5; i++) {
    if (isLocked(locked, i) && out[i].length > 0) {
      used.add(out[i]);
      anchors.push(entryOf(out[i], sourceColors));
    }
  }

  let anchorA: HslEntry;
  let anchorB: HslEntry | null = null;
  if (anchors.length === 0) {
    anchorA = pool[rng.nextInt(pool.length)];
  } else {
    anchorA = anchors[0];
    if (anchors.length >= 2) anchorB = anchors[1];
  }

  const harmonyShift = HARMONY_SCHEMES[rng.nextInt(HARMONY_SCHEMES.length)];
  const baseH = anchorA.h;
  const baseL = anchorA.l;
  const primaryH = anchorB !== null ? anchorB.h : wrapHue(baseH + harmonyShift);
  const primaryS = anchorB !== null ? anchorB.s : Math.max(0.28, Math.min(0.75, anchorA.s + 0.25));
  const primaryL = anchorB !== null ? anchorB.l : baseL > 0.55 ? 0.42 : 0.62;

  // Slot 0: Base (calm foundation)
  if (!isLocked(locked, 0)) {
    const targetL = primaryL > 0.52 ? 0.28 + rng.nextFloat() * 0.14 : 0.65 + rng.nextFloat() * 0.18;
    const targetS = Math.min(0.3, anchorA.s * 0.6);
    out[0] = pickClosest(pool, used, baseH, targetS, targetL, rng);
  }

  // Slot 1: Primary (bold pattern color)
  if (!isLocked(locked, 1)) {
    out[1] = pickClosest(pool, used, primaryH, primaryS, primaryL, rng);
  }

  // Slot 2: Secondary (supporting mid-tone between Base and Primary)
  if (!isLocked(locked, 2)) {
    const e0 = entryOf(out[0], sourceColors);
    const e1 = entryOf(out[1], sourceColors);
    const secH = lerpHue(e0.h, e1.h, 0.5);
    const secS = (e0.s + e1.s) * 0.5;
    const secL = (e0.l + e1.l) * 0.5;
    out[2] = pickClosest(pool, used, secH, secS, secL, rng);
  }

  // Slot 3: Trim (high-contrast architectural border/frame)
  if (!isLocked(locked, 3)) {
    const e0 = entryOf(out[0], sourceColors);
    const e1 = entryOf(out[1], sourceColors);
    const avgL = (e0.l + e1.l) * 0.5;
    const trimL = avgL > 0.48 ? 0.18 + rng.nextFloat() * 0.12 : 0.78 + rng.nextFloat() * 0.12;
    const trimS = Math.min(0.35, e1.s * 0.5);
    out[3] = pickClosest(pool, used, primaryH, trimS, trimL, rng);
  }

  // Slot 4: Accent (emissive light block matching the palette, or bright focal jewel)
  if (!isLocked(locked, 4)) {
    if (rng.nextFloat() < 0.75) {
      const lights: HslEntry[] = [];
      for (let i = 0; i < LIGHT_BLOCKS.length; i++) {
        const id = LIGHT_BLOCKS[i];
        if (!used.has(id)) lights.push(entryOf(id, sourceColors));
      }
      if (lights.length > 0) {
        out[4] = pickClosest(lights, used, primaryH, 0.55, 0.78, rng);
      } else {
        out[4] = pickClosest(pool, used, wrapHue(primaryH + 180), 0.75, 0.72, rng);
      }
    } else {
      out[4] = pickClosest(pool, used, wrapHue(primaryH + 180), 0.72, 0.72, rng);
    }
  }

  return out;
}

function isLocked(locked: readonly boolean[] | undefined, i: number): boolean {
  return locked !== undefined && i < locked.length && locked[i] === true;
}

function isExcluded(path: string): boolean {
  for (let i = 0; i < EXCLUDE_FRAGMENTS.length; i++) {
    if (path.includes(EXCLUDE_FRAGMENTS[i])) return true;
  }
  return false;
}

function buildPool(colorMap: ReadonlyMap<string, number>): HslEntry[] {
  const list: HslEntry[] = [];
  for (const [id, rgb] of colorMap) {
    const colon = id.indexOf(':');
    const path = colon >= 0 ? id.slice(colon + 1) : id;
    if (isExcluded(path)) continue;
    const [h, s, l] = rgbToHsl(rgb);
    list.push({ id, h, s, l });
  }
  return list;
}

function entryOf(id: string, colorMap: ReadonlyMap<string, number>): HslEntry {
  const rgb = colorMap.get(id) ?? BlockColorCache.colorOf(id);
  const [h, s, l] = rgbToHsl(rgb);
  return { id: id || 'minecraft:stone', h, s, l };
}

function pickClosest(
  pool: readonly HslEntry[],
  used: Set<string>,
  th: number,
  ts: number,
  tl: number,
  rng: JavaRandom
): string {
  const candidates: HslEntry[] = [];
  for (let i = 0; i < pool.length; i++) {
    if (!used.has(pool[i].id)) candidates.push(pool[i]);
  }
  if (candidates.length === 0) candidates.push(...pool);
  candidates.sort((a, b) => colorDist(a, th, ts, tl) - colorDist(b, th, ts, tl));
  const topK = Math.min(5, candidates.length);
  const chosen = candidates[rng.nextInt(topK)];
  used.add(chosen.id);
  return chosen.id;
}

function colorDist(e: HslEntry, th: number, ts: number, tl: number): number {
  let dh = Math.abs(e.h - th);
  if (dh > 180) dh = 360 - dh;
  const hNorm = (dh / 180.0) * Math.max(0.2, ts);
  const ds = e.s - ts;
  const dl = (e.l - tl) * 1.4;
  return hNorm * hNorm + ds * ds + dl * dl;
}

function wrapHue(h: number): number {
  const r = h % 360;
  return r < 0 ? r + 360 : r;
}

function lerpHue(a: number, b: number, t: number): number {
  let diff = b - a;
  if (diff > 180) diff -= 360;
  if (diff < -180) diff += 360;
  return wrapHue(a + diff * t);
}

export function rgbToHsl(rgb: number): [number, number, number] {
  const r = ((rgb >> 16) & 0xff) / 255;
  const g = ((rgb >> 8) & 0xff) / 255;
  const b = (rgb & 0xff) / 255;
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const l = (max + min) * 0.5;
  let s: number;
  let h: number;
  if (max === min) {
    h = 0;
    s = 0;
  } else {
    const d = max - min;
    s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
    if (max === r) h = ((g - b) / d + (g < b ? 6 : 0)) * 60;
    else if (max === g) h = ((b - r) / d + 2) * 60;
    else h = ((r - g) / d + 4) * 60;
  }
  return [h, s, l];
}
