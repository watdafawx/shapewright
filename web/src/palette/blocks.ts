/**
 * Block catalog & color cache (port of BlockColorCache.java, backed by public/blocks/blocks.json).
 */

/** 'other' = modded blocks that are not plain solid cubes (rendered as cubes in the preview, never suggested). */
export type BlockShape = 'cube' | 'stairs' | 'slab' | 'wall' | 'fence' | 'other';

export interface BlockTex {
  top: number;
  side: number;
  bottom: number;
}

export interface BlockInfo {
  id: string;
  name: string;
  shape: BlockShape;
  color: [number, number, number];
  tex: BlockTex;
  solid: boolean;
  transparent: boolean;
  category: string;
  tags: string[];
  /** from the game bridge (not in the bundled catalog) */
  modded?: boolean;
  /** biome-tinted texture (grass, leaves): multiplied with the foliage colour */
  tint?: boolean;
}

export interface Swatch {
  id: string;
  rgb: number;
}

/**
 * Loaded block definitions from /blocks/blocks.json.
 * Mutated in place on load/setBlocks so all live importers see the populated array.
 */
export const blocks: BlockInfo[] = [];

const byId = new Map<string, BlockInfo>();
const allBlockColors = new Map<string, number>();
const cubeColors = new Map<string, number>();
let distinctCubeColors = new Map<string, number>();
let distinctDirty = true;
let loaded = false;
let version = 0;
let loadPromise: Promise<BlockInfo[]> | null = null;

export function rgbOf(color: readonly [number, number, number]): number {
  return ((color[0] & 0xff) << 16) | ((color[1] & 0xff) << 8) | (color[2] & 0xff);
}

function rebuildIndices(): void {
  byId.clear();
  allBlockColors.clear();
  cubeColors.clear();
  for (let i = 0; i < blocks.length; i++) {
    const b = blocks[i];
    const rgb = rgbOf(b.color);
    byId.set(b.id, b);
    allBlockColors.set(b.id, rgb);
    if (b.shape === 'cube') {
      cubeColors.set(b.id, rgb);
    }
  }
  distinctDirty = true;
}

function preferredId(a: string, b: string): string {
  const va = a.startsWith('minecraft:');
  const vb = b.startsWith('minecraft:');
  if (va !== vb) return va ? a : b;
  const pa = a.includes(':') ? a.slice(a.indexOf(':') + 1) : a;
  const pb = b.includes(':') ? b.slice(b.indexOf(':') + 1) : b;
  return pa.length <= pb.length ? a : b;
}

/**
 * Synchronously populate the block list (intended for tests or preloaded bundles).
 */
export function setBlocks(list: readonly BlockInfo[]): void {
  blocks.length = 0;
  for (let i = 0; i < list.length; i++) {
    blocks.push(list[i]);
  }
  loaded = true;
  version++;
  loadPromise = Promise.resolve(blocks);
  rebuildIndices();
}

/**
 * Lazily load /blocks/blocks.json once (deduplicates concurrent calls).
 */
export function loadBlocks(url = '/blocks/blocks.json'): Promise<BlockInfo[]> {
  if (loaded) return Promise.resolve(blocks);
  if (loadPromise) return loadPromise;
  loadPromise = fetch(url)
    .then((res) => {
      if (!res.ok) throw new Error(`Failed to load blocks from ${url}: ${res.status}`);
      return res.json() as Promise<BlockInfo[]>;
    })
    .then((data) => {
      setBlocks(data);
      return blocks;
    })
    .catch((err) => {
      loadPromise = null;
      throw err;
    });
  return loadPromise;
}

/** Bumps on every setBlocks: caches keyed by the (in-place mutated) `blocks` array must check it. */
export function catalogVersion(): number {
  return version;
}

export function isBlocksLoaded(): boolean {
  return loaded;
}

export function getBlock(id: string): BlockInfo | undefined {
  return byId.get(id);
}

/**
 * BlockColorCache equivalent backed by blocks.json.
 */
export const BlockColorCache = {
  /** Full-cube block id -> 0xRRGGBB (matches Java BlockColorCache.colors()). */
  colors(): ReadonlyMap<string, number> {
    return cubeColors;
  },

  /**
   * Full-cube blocks with shared-texture copies collapsed (e.g. waxed_cut_copper -> cut_copper),
   * preferring minecraft: namespace and shortest path (matches BlockColorCache.distinctColors()).
   */
  distinctColors(): ReadonlyMap<string, number> {
    if (!distinctDirty) return distinctCubeColors;
    const byTex = new Map<number, string>();
    for (let i = 0; i < blocks.length; i++) {
      const b = blocks[i];
      if (b.shape !== 'cube') continue;
      const side = b.tex.side;
      const cur = byTex.get(side);
      if (cur === undefined) {
        byTex.set(side, b.id);
      } else {
        byTex.set(side, preferredId(cur, b.id));
      }
    }
    const out = new Map<string, number>();
    for (let i = 0; i < blocks.length; i++) {
      const b = blocks[i];
      if (b.shape !== 'cube') continue;
      if (byTex.get(b.tex.side) === b.id) {
        out.set(b.id, rgbOf(b.color));
      }
    }
    distinctCubeColors = out;
    distinctDirty = false;
    return distinctCubeColors;
  },

  /** Color for any known block id (0xRRGGBB), falling back to 0x808080 grey. */
  colorOf(id: string): number {
    return allBlockColors.get(id) ?? 0x808080;
  },

  /** All full-cube swatches for PaletteSuggester. */
  swatches(distinct = true): Swatch[] {
    const map = distinct ? this.distinctColors() : this.colors();
    const out: Swatch[] = [];
    for (const [id, rgb] of map) {
      out.push({ id, rgb });
    }
    return out;
  },
};

export function colors(): ReadonlyMap<string, number> {
  return BlockColorCache.colors();
}

export function distinctColors(): ReadonlyMap<string, number> {
  return BlockColorCache.distinctColors();
}

export function colorOf(id: string): number {
  return BlockColorCache.colorOf(id);
}

export function swatches(distinct = true): Swatch[] {
  return BlockColorCache.swatches(distinct);
}
