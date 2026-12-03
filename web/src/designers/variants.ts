// Mutation, variants for a gallery, and a stable output hash.
import { Random } from './support';
import { floorOutlines } from './types';
import type { CeilingConfig, Designed, DesignerConfig, FloorConfig, WallConfig } from './types';
import { configKind, generateAny } from './defaults';

const KIND_CODE = { floor: 1, wall: 2, ceiling: 3 } as const;
const SEED_RANGE = 100000;

/** Stable 64-bit style hash (16 hex chars) of kind, size, depth, slots and relief. Equal output means equal hash. */
export function hashDesigned(d: Designed): string {
  let a = 0x811c9dc5 | 0, b = 0x9e3779b9 | 0;
  const feed = (v: number): void => {
    a = Math.imul(a ^ (v & 0xff), 0x01000193);
    b = Math.imul(b ^ (v & 0xff), 0x85ebca6b); b ^= b >>> 13;
  };
  const int = (v: number): void => { feed(v); feed(v >>> 8); feed(v >>> 16); feed(v >>> 24); };
  feed(KIND_CODE[d.kind]); int(d.width); int(d.height); int(d.depthLayers);
  for (let i = 0; i < d.slots.length; i++) feed(d.slots[i]);
  if (d.relief) { feed(0xa5); for (let i = 0; i < d.relief.length; i++) feed(d.relief[i]); } else feed(0x5a);
  a = Math.imul(a ^ (a >>> 16), 0x7feb352d); b = Math.imul(b ^ (b >>> 15), 0x846ca68b);
  return (a >>> 0).toString(16).padStart(8, '0') + (b >>> 0).toString(16).padStart(8, '0');
}

const big = (v: number | bigint): bigint => (typeof v === 'bigint' ? v : BigInt(Math.trunc(v)));
const clamp = (v: number, lo: number, hi: number): number => Math.max(lo, Math.min(hi, v));
/** Step v by +-1 (random direction, reversed at the limits). */
function nudge(v: number, lo: number, hi: number, rng: Random): number {
  const up = rng.nextBoolean();
  const r = clamp(v + (up ? 1 : -1), lo, hi);
  return r === v ? clamp(v + (up ? -1 : 1), lo, hi) : r;
}

/**
 * A new config close to the old one: the seed always moves (strength 0 returns a copy), complexity moves by
 * one with probability `strength`, and symmetry, outline, relief, window and depth toggles change occasionally.
 * Style and size never change. Deterministic for a given (config, strength, seed).
 */
export function mutate<T extends DesignerConfig>(config: T, strength: number, seed: number | bigint = 0): T {
  if (!Number.isFinite(strength)) throw new RangeError('strength must be finite');
  const s = clamp(strength, 0, 1);
  const out = { ...config } as T;
  if (s === 0) return out;
  const rng = new Random(big(seed) * 0x9e3779b97f4a7c15n + BigInt(Math.floor(s * 1000)) + 1n);
  // Fixed draw order so every field sees the same random stream regardless of earlier branches.
  const jump = 1 + rng.nextInt(1 + Math.floor(s * 999)), sign = rng.nextBoolean() ? 1 : -1;
  const roll = (): number => rng.nextDouble();
  const [pComplex, pSym, pOutline, pToggleA, pToggleB, pToggleC, pDepth, pBays] = [roll(), roll(), roll(), roll(), roll(), roll(), roll(), roll()];
  let ns = (((config.seed + sign * jump) % SEED_RANGE) + SEED_RANGE) % SEED_RANGE;
  if (ns === config.seed) ns = (ns + 1) % SEED_RANGE;
  out.seed = ns;
  const kind = configKind(config);
  if (kind === 'floor') {
    const f = out as FloorConfig;
    if (pComplex < s) f.complexity = nudge(f.complexity, 1, 5, rng);
    if (pSym < s * 0.5) f.symmetry = nudge(f.symmetry, 4, 12, rng);
    if (pOutline < s * 0.25) {
      const others = floorOutlines.filter(o => o !== f.outline);
      f.outline = others[rng.nextInt(others.length)];
    }
    if (pToggleA < s * 0.1) f.relief = !f.relief;
  } else if (kind === 'wall') {
    const wl = out as WallConfig;
    if (pToggleA < s * 0.35) wl.openWindow = !wl.openWindow;
    if (pToggleB < s * 0.2) wl.battlements = !wl.battlements;
    if (pToggleC < s * 0.2) wl.doorway = !wl.doorway;
    if (pDepth < s * 0.25) wl.depthLayers = nudge(wl.depthLayers, 1, 3, rng);
    if (pBays < s * 0.15) wl.bays = nudge(wl.bays, 1, 5, rng);
  } else {
    const c = out as CeilingConfig;
    if (pComplex < s) c.complexity = nudge(c.complexity, 1, 5, rng);
    if (pDepth < s * 0.3) c.depthLayers = nudge(c.depthLayers, 1, 3, rng);
    if (pToggleA < s * 0.1) c.border = !c.border;
  }
  return out;
}

/**
 * Up to n configs whose generated output differs from each other and from the input (deduplicated by
 * hashDesigned), for a gallery. Strength rises as attempts fail to find new outputs. Can return fewer than n
 * only when the style has fewer than n reachable outputs.
 */
export function variants<T extends DesignerConfig>(config: T, n: number, seed: number | bigint = 0): T[] {
  if (!Number.isInteger(n) || n < 0 || n > 4096) throw new RangeError('n must be an integer in 0..4096');
  const seen = new Set<string>([hashDesigned(generateAny(config))]), out: T[] = [];
  const maxAttempts = Math.max(60, n * 40);
  for (let attempt = 0; out.length < n && attempt < maxAttempts; attempt++) {
    const strength = Math.min(1, 0.3 + 0.7 * (attempt / maxAttempts) * 2);
    // Seed-blind styles (e.g. SKYLIGHT) only differ by small toggles: chain from accepted variants to reach more of them.
    const from = attempt < maxAttempts / 3 || out.length === 0 ? config : out[attempt % out.length];
    const cand = mutate(from, strength, big(seed) * 7919n + BigInt(attempt));
    const h = hashDesigned(generateAny(cand));
    if (seen.has(h)) continue;
    seen.add(h); out.push(cand);
  }
  return out;
}
