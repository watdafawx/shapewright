/**
 * BlockPalette type, helpers, weight expansion, and JSON serialization
 * (port of BlockPalette.java and PaletteClientState.toJson / fromJson).
 */

import { PALETTE_PATTERNS, type PalettePattern } from './pattern.js';

export const MAX_PALETTE_ENTRIES = 16;

export interface WeightedBlock {
  block: string;
  weight: number;
}

/** Either a block ID string (weight 1; repeats weigh more, as in Java) or an explicit weighted entry. */
export type PaletteEntry = string | WeightedBlock;

export interface BlockPalette {
  /** Weighted entries or repeated block IDs (as in Java BlockPalette.custom). */
  entries: PaletteEntry[];
  pattern: PalettePattern;
  /** Blocks per checker cell, layer, ring, or noise patch (clamped 1..64). */
  band: number;
}

export interface PaletteJson {
  source?: string;
  hotbar_slots?: number;
  custom: string[];
  pattern: string;
  band: number;
}

export function defaultPalette(): BlockPalette {
  return {
    entries: [],
    pattern: 'RANDOM',
    band: 1,
  };
}

export function createPalette(
  entries: readonly PaletteEntry[],
  pattern: PalettePattern = 'RANDOM',
  band = 1
): BlockPalette {
  return normalizePalette({
    entries: [...entries],
    pattern,
    band,
  });
}

export function clampBand(band: number): number {
  const b = Math.trunc(Number.isFinite(band) ? band : 1);
  return b < 1 ? 1 : b > 64 ? 64 : b;
}

export function isPalettePattern(value: string): value is PalettePattern {
  return (PALETTE_PATTERNS as readonly string[]).includes(value);
}

export function normalizePalette(palette: BlockPalette): BlockPalette {
  const clean: PaletteEntry[] = [];
  for (let i = 0; i < palette.entries.length; i++) {
    const e = palette.entries[i];
    if (typeof e === 'string') {
      if (e.length > 0) clean.push(e);
    } else if (e && typeof e.block === 'string' && e.block.length > 0) {
      const w = Math.max(0, Math.round(e.weight));
      if (w > 0) clean.push({ block: e.block, weight: w });
    }
  }
  return {
    entries: clean,
    pattern: isPalettePattern(palette.pattern) ? palette.pattern : 'RANDOM',
    band: clampBand(palette.band),
  };
}

function gcd(a: number, b: number): number {
  let x = Math.abs(a);
  let y = Math.abs(b);
  while (y !== 0) {
    const t = x % y;
    x = y;
    y = t;
  }
  return x;
}

/**
 * Expands weighted entries into an ordered flat list of block IDs.
 * Plain string lists (Java BlockPalette.custom format) pass through verbatim with identical indices.
 */
export function expandPalette(palette: BlockPalette): string[] {
  let hasWeighted = false;
  let totalWeight = 0;
  let weightGcd = 0;

  for (let i = 0; i < palette.entries.length; i++) {
    const e = palette.entries[i];
    if (typeof e === 'string') {
      if (e.length > 0) {
        totalWeight += 1;
        weightGcd = gcd(weightGcd, 1);
      }
    } else if (e && e.block.length > 0) {
      const w = Math.max(0, Math.round(e.weight));
      if (w > 0) {
        hasWeighted = true;
        totalWeight += w;
        weightGcd = gcd(weightGcd, w);
      }
    }
  }

  if (totalWeight === 0) return [];

  // Reduce only when large weighted totals would bloat the slot table
  const divisor = hasWeighted && totalWeight > 256 && weightGcd > 1 ? weightGcd : 1;
  const out: string[] = [];
  for (let i = 0; i < palette.entries.length; i++) {
    const e = palette.entries[i];
    if (typeof e === 'string') {
      if (e.length > 0) out.push(e);
    } else if (e && e.block.length > 0) {
      const count = Math.max(0, Math.round(e.weight) / divisor);
      for (let k = 0; k < count; k++) {
        out.push(e.block);
      }
    }
  }
  return out;
}

/**
 * Serialize in the Java PaletteClientState JSON format (source = "CUSTOM").
 */
export function paletteToJson(palette: BlockPalette): PaletteJson {
  const expanded = expandPalette(palette).slice(0, MAX_PALETTE_ENTRIES);
  return {
    source: 'CUSTOM',
    hotbar_slots: 0b1110,
    custom: expanded,
    pattern: palette.pattern,
    band: clampBand(palette.band),
  };
}

/**
 * Parse from the Java PaletteClientState JSON format.
 */
export function paletteFromJson(json: Partial<PaletteJson>): BlockPalette {
  const custom = Array.isArray(json.custom)
    ? json.custom.filter((x): x is string => typeof x === 'string' && x.length > 0).slice(0, MAX_PALETTE_ENTRIES)
    : [];
  const pattern = typeof json.pattern === 'string' && isPalettePattern(json.pattern) ? json.pattern : 'RANDOM';
  const band = typeof json.band === 'number' ? clampBand(json.band) : 1;
  return { entries: custom, pattern, band };
}
