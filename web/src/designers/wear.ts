// Worn base (grid value WEAR = 5): the block that shows wear on a floor's base block. Port of
// SurfaceSwaps.wornFrom (palette/SurfaceSwaps.java) with PaletteSuggester.familyBonus / materialTokens, over the
// web's block colour data. Falls back to the base block when nothing in the catalog is close enough.
import { BlockColorCache, catalogVersion, colorOf, getBlock } from '../palette/blocks';
import { distance, lab } from '../palette/suggester';

/** How far, in ΔE, a worn block is best off its base (seen, but not a second colour), and the most it may be. */
const WEAR_STEP = 9, WEAR_MAX = 24;
const STEM_BONUS = 4.0, NAMESPACE_BONUS = 2.0;

/** Words that name a block's form or finish, not its material. */
const FORM_WORDS = new Set(['polished', 'smooth', 'cut', 'chiseled', 'cracked', 'mossy', 'carved', 'stripped', 'waxed',
  'weathered', 'exposed', 'oxidized', 'block', 'blocks', 'brick', 'bricks', 'tile', 'tiles', 'tiled',
  'plank', 'planks', 'pillar', 'slab', 'stairs', 'wall', 'large', 'small', 'mini', 'paved', 'pattern',
  'patterned', 'layered', 'fancy', 'ornate', 'framed', 'glazed', 'log', 'wood', 'stem', 'hyphae',
  'top', 'side', 'of', 'the', 'and', 'casing', 'panel', 'panels', 'shingles', 'variant', 'solid',
  'raw', 'quilted', 'chipped', 'tiny', 'big', 'square', 'squares', 'slabs', 'column']);
/** Dye colors and shade words: shared colors are not a shared material. */
const COLOR_WORDS = new Set(['white', 'orange', 'magenta', 'light', 'blue', 'yellow', 'lime', 'pink', 'gray', 'grey', 'cyan',
  'purple', 'brown', 'green', 'red', 'black', 'dark', 'pale', 'bright']);

const namespaceOf = (id: string): string => { const i = id.indexOf(':'); return i < 0 ? 'minecraft' : id.slice(0, i); };
const pathOf = (id: string): string => { const i = id.indexOf(':'); return (i < 0 ? id : id.slice(i + 1)).toLowerCase(); };

/** The words of a block id that name its material (PaletteSuggester.materialTokens). */
export function materialTokens(id: string): Set<string> {
  const stem = pathOf(id).replace(/_\d+$/, '');
  const words = stem.split('_');
  while (words.length > 0 && words[words.length - 1] === '') words.pop(); // Java's split drops trailing empty strings
  const out = new Set<string>();
  for (const w of words) {
    if (w === '' || /^\d+$/.test(w)) continue;
    if (FORM_WORDS.has(w) || COLOR_WORDS.has(w)) continue;
    out.add(w);
  }
  if (out.size === 0 && words.length > 0) out.add(words[words.length - 1]);
  return out;
}

/** How much a candidate is preferred for belonging with the anchor (PaletteSuggester.familyBonus). */
export function familyBonus(anchorId: string | null, candidateId: string): number {
  if (anchorId == null || anchorId === candidateId) return 0;
  let bonus = 0;
  const a = materialTokens(anchorId);
  for (const t of materialTokens(candidateId)) {
    if (a.has(t)) { bonus += STEM_BONUS; break; }
  }
  const na = namespaceOf(anchorId);
  if (na !== 'minecraft' && na === namespaceOf(candidateId)) bonus += NAMESPACE_BONUS;
  return bonus;
}

export interface WearSwatch { id: string; rgb: number }

/**
 * The block that shows wear on `base`: one of the same material a small step away in colour, its cracked, mossy or
 * cobbled form before others. Null when the pool has nothing that close (SurfaceSwaps.wornFrom).
 */
export function wornFrom(base: string, pool: readonly WearSwatch[], rgbOf: (id: string) => number): string | null {
  const from = lab(rgbOf(base));
  let best: string | null = null;
  let bestCost = Number.MAX_VALUE;
  for (const w of pool) {
    if (w.id === base) continue;
    const l = lab(w.rgb);
    const far = distance(from, l);
    if (far > WEAR_MAX) continue;
    const path = w.id.slice(w.id.indexOf(':') + 1);
    const worn = path.includes('cracked') || path.includes('mossy') || path.includes('cobble') || path.includes('weathered');
    const bonus = familyBonus(base, w.id);
    // A change of hue stands out more than a change of lightness
    const cost = Math.abs(far - WEAR_STEP) + 0.7 * Math.hypot(l[1] - from[1], l[2] - from[2]) - bonus - (worn && bonus > 0 ? 4 : 0);
    if (cost < bestCost || (cost === bestCost && best !== null && w.id < best)) {
      best = w.id;
      bestCost = cost;
    }
  }
  return best;
}

/** Blocks that are no wall or floor material (falling, ore, leaves, redstone parts...), left out of the wear pool. */
const NOT_BUILDING = /(^|_)(ore|leaves|tnt|spawner|command|barrier|bedrock|sponge|slime|honey|magma|sand|gravel|powder|piston|observer|dispenser|dropper|furnace|crafter|jukebox|note|target|infested|budding|ice|glass)(_|$)/;

const stripState = (id: string): string => { const i = id.indexOf('['); return i < 0 ? id : id.slice(0, i); };
const withNs = (id: string): string => (id.includes(':') ? id : `minecraft:${id}`);

let poolVersion = -1;
let pool: WearSwatch[] = [];
const cache = new Map<string, string | null>();

/** The building blocks of the catalog with their colour (SurfaceSwaps.wornFrom(String): "every building block"). */
function catalogPool(): WearSwatch[] {
  if (poolVersion !== catalogVersion()) {
    poolVersion = catalogVersion();
    pool = [];
    for (const [id, rgb] of BlockColorCache.distinctColors()) {
      if (!NOT_BUILDING.test(pathOf(id))) pool.push({ id, rgb });
    }
    pool.sort((x, y) => (x.id < y.id ? -1 : x.id > y.id ? 1 : 0));
    cache.clear();
  }
  return pool;
}

/**
 * The worn look-alike of a floor's base block from the loaded block catalog, as a blockstate string (the base's own
 * block when the catalog is not loaded, the base is unknown or nothing is close). Pure per (catalog, base).
 */
export function wornBlockFor(base: string): string {
  const id = withNs(stripState(base));
  const p = catalogPool();
  if (p.length === 0 || !getBlock(id)) return base;
  let hit = cache.get(id);
  if (hit === undefined) {
    hit = wornFrom(id, p, (b) => colorOf(b));
    cache.set(id, hit);
  }
  return hit ?? base;
}
