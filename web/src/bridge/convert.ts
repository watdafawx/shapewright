// Bridge blocks -> web catalog entries, catalog merging, namespace helpers. Pure.

import type { BlockInfo } from '../palette/blocks';
import type { BridgeBlock } from './types';

/** Tiles of the bundled vanilla atlas (32 x 16). Bridge tile t becomes catalog tile VANILLA_TILES + t. */
export const VANILLA_TILES = 32 * 16;
export const VANILLA_COLS = 32;
export const VANILLA_ROWS = 16;
/** the renderer's tile table is an Int16Array */
const MAX_COMBINED_TILE = 30000;
/** tallest combined atlas, in tile rows (8192 px) */
export const MAX_ATLAS_ROWS = 512;

export const namespaceOf = (id: string): string => id.slice(0, id.indexOf(':'));

/**
 * Catalog entry for a bridge block. Only solid full blocks that are not technical count as `cube` (those feed the palette
 * suggesters); everything else is shape `other` and still renders as a cube. Blocks without a texture get a unique negative
 * tile so the catalog's "same texture = same block" de-duplication does not collapse them; negative tiles render flat.
 */
export function toBlockInfo(b: BridgeBlock, index = 0, tileCount = Infinity): BlockInfo {
  const usable = (t: number): boolean => t >= 0 && t < tileCount && VANILLA_TILES + t <= MAX_COMBINED_TILE;
  const map = (t: number): number => (usable(t) ? VANILLA_TILES + t : -1);
  let top = map(b.top), side = map(b.side), bottom = map(b.bottom);
  // missing faces fall back to the side texture, then to the top
  const any = side >= 0 ? side : top >= 0 ? top : bottom;
  if (any < 0) { const u = index < 30000 ? -2 - index : -1; top = side = bottom = u; }
  else { if (side < 0) side = any; if (top < 0) top = any; if (bottom < 0) bottom = top; }
  const cube = b.cube && b.solid && !b.technical;
  return {
    id: b.id,
    name: b.name,
    shape: cube ? 'cube' : 'other',
    color: [(b.color >> 16) & 255, (b.color >> 8) & 255, b.color & 255],
    tex: { top, side, bottom },
    solid: b.solid,
    transparent: b.cube && !b.solid,
    category: 'modded',
    tags: b.technical ? ['modded', 'technical'] : ['modded'],
    modded: true,
    tint: b.tint,
  };
}

export function toBlockInfos(list: readonly BridgeBlock[], tileCount = Infinity): BlockInfo[] {
  return list.map((b, i) => toBlockInfo(b, i, tileCount));
}

/** vanilla first, then the modded blocks whose id is not already taken; modded entries of the same id keep the first. */
export function mergeCatalog(base: readonly BlockInfo[], modded: readonly BlockInfo[]): BlockInfo[] {
  const seen = new Set<string>();
  const out: BlockInfo[] = [];
  for (const b of base) { if (!seen.has(b.id)) { seen.add(b.id); out.push(b); } }
  for (const b of modded) { if (!seen.has(b.id)) { seen.add(b.id); out.push(b); } }
  return out;
}

export interface NamespaceGroup { namespace: string; count: number; blocks: BridgeBlock[] }

/** Group blocks by namespace, biggest group first (ties by name). */
export function groupByNamespace(list: readonly BridgeBlock[]): NamespaceGroup[] {
  const m = new Map<string, BridgeBlock[]>();
  for (const b of list) {
    const ns = namespaceOf(b.id);
    let g = m.get(ns);
    if (!g) { g = []; m.set(ns, g); }
    g.push(b);
  }
  return [...m].map(([namespace, blocks]) => ({ namespace, count: blocks.length, blocks }))
    .sort((a, b) => b.count - a.count || (a.namespace < b.namespace ? -1 : 1));
}

/** Rows (in 16 px tiles) of the combined atlas for a bridge atlas image of `heightPx`. */
export function combinedRows(heightPx: number, tile = 16): number {
  const extra = Math.min(MAX_ATLAS_ROWS - VANILLA_ROWS, Math.floor(heightPx / tile));
  return VANILLA_ROWS + Math.max(0, extra);
}

/** How many bridge tiles fit in the combined atlas. */
export function usableTileCount(widthPx: number, heightPx: number, tile = 16, cols = 32): number {
  const rows = Math.min(MAX_ATLAS_ROWS - VANILLA_ROWS, Math.floor(heightPx / tile));
  const c = Math.min(cols, Math.floor(widthPx / tile));
  return c === VANILLA_COLS ? Math.max(0, rows) * c : 0;
}
