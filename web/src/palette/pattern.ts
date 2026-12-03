/**
 * Exact port of PalettePattern.java.
 *
 * Uses exact two-32-bit-limb 64-bit SplitMix64 arithmetic (zero BigInt allocations)
 * so both single-call lookups and 1M-cell hot loops match Java bit-for-bit at native speed.
 */

export type PalettePattern =
  | 'RANDOM'
  | 'CHECKER'
  | 'LAYERS'
  | 'GRADIENT'
  | 'RINGS'
  | 'NOISE'
  | 'NOISY_GRADIENT';

export const PALETTE_PATTERNS: readonly PalettePattern[] = [
  'RANDOM',
  'CHECKER',
  'LAYERS',
  'GRADIENT',
  'RINGS',
  'NOISE',
  'NOISY_GRADIENT',
];

// SplitMix64 constants split into unsigned 32-bit halves (hi, lo)
const SM_ADD_HI = 0x9e3779b9;
const SM_ADD_LO = 0x7f4a7c15;

// 0xBF58476D1CE4E5B9
const SM_M1_HI = 0xbf58476d;
const SM_M1_LO = 0x1ce4e5b9;
const SM_M1_B1 = SM_M1_LO >>> 16;
const SM_M1_B0 = SM_M1_LO & 0xffff;

// 0x94D049BB133111EB
const SM_M2_HI = 0x94d049bb;
const SM_M2_LO = 0x133111eb;
const SM_M2_B1 = SM_M2_LO >>> 16;
const SM_M2_B0 = SM_M2_LO & 0xffff;

const INV_2POW53 = 1 / 9007199254740992; // 1 / 2^53
const TWO_POW_32 = 4294967296;

// Reusable 2-element scratch for allocation-free mix64 output
const mixOut = new Uint32Array(2);

/**
 * Exact 64-bit SplitMix64 finalizer (PalettePattern.mix(long)).
 * Writes unsigned [lo, hi] into mixOut[0], mixOut[1].
 */
export function mix64(hi: number, lo: number): void {
  // value += 0x9E3779B97F4A7C15L
  const sumLo = (lo >>> 0) + SM_ADD_LO;
  lo = sumLo >>> 0;
  hi = ((hi >>> 0) + SM_ADD_HI + (sumLo >= TWO_POW_32 ? 1 : 0)) >>> 0;

  // value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L
  const s30Lo = ((lo >>> 30) | (hi << 2)) >>> 0;
  const s30Hi = hi >>> 30;
  lo = (lo ^ s30Lo) >>> 0;
  hi = (hi ^ s30Hi) >>> 0;
  {
    const a1 = lo >>> 16;
    const a0 = lo & 0xffff;
    const p00 = a0 * SM_M1_B0;
    const p01 = a0 * SM_M1_B1;
    const p10 = a1 * SM_M1_B0;
    const p11 = a1 * SM_M1_B1;
    const mid = (p00 >>> 16) + (p01 & 0xffff) + (p10 & 0xffff);
    const carryHi = (p11 + (p01 >>> 16) + (p10 >>> 16) + (mid >>> 16)) >>> 0;
    const newHi = (carryHi + Math.imul(hi, SM_M1_LO) + Math.imul(lo, SM_M1_HI)) >>> 0;
    lo = Math.imul(lo, SM_M1_LO) >>> 0;
    hi = newHi;
  }

  // value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL
  const s27Lo = ((lo >>> 27) | (hi << 5)) >>> 0;
  const s27Hi = hi >>> 27;
  lo = (lo ^ s27Lo) >>> 0;
  hi = (hi ^ s27Hi) >>> 0;
  {
    const a1 = lo >>> 16;
    const a0 = lo & 0xffff;
    const p00 = a0 * SM_M2_B0;
    const p01 = a0 * SM_M2_B1;
    const p10 = a1 * SM_M2_B0;
    const p11 = a1 * SM_M2_B1;
    const mid = (p00 >>> 16) + (p01 & 0xffff) + (p10 & 0xffff);
    const carryHi = (p11 + (p01 >>> 16) + (p10 >>> 16) + (mid >>> 16)) >>> 0;
    const newHi = (carryHi + Math.imul(hi, SM_M2_LO) + Math.imul(lo, SM_M2_HI)) >>> 0;
    lo = Math.imul(lo, SM_M2_LO) >>> 0;
    hi = newHi;
  }

  // return value ^ (value >>> 31)
  const s31Lo = ((lo >>> 31) | (hi << 1)) >>> 0;
  const s31Hi = hi >>> 31;
  mixOut[0] = (lo ^ s31Lo) >>> 0;
  mixOut[1] = (hi ^ s31Hi) >>> 0;
}

/**
 * Signed Java Math.floorMod(mix(hi, lo), count) for 1 <= count <= 2^31 - 1.
 */
export function mixFloorMod(hi: number, lo: number, count: number): number {
  mix64(hi, lo);
  const mLo = mixOut[0];
  const mHi = mixOut[1];
  const rem32 = TWO_POW_32 % count;
  const unsignedMod = (((mHi % count) * rem32) + (mLo % count)) % count;
  if (mHi >= 0x80000000) {
    // Signed 64-bit value = unsigned - 2^64
    const pow64Mod = (rem32 * rem32) % count;
    const r = unsignedMod - pow64Mod;
    return r < 0 ? r + count : r;
  }
  return unsignedMod;
}

/**
 * Exact Java ((h >>> 11) / (double)(1L << 53)) from mix64(hi, lo).
 */
export function mixUnitDouble(hi: number, lo: number): number {
  mix64(hi, lo);
  const mLo = mixOut[0];
  const mHi = mixOut[1];
  const upper21 = mHi >>> 11;
  const lower32 = (((mHi & 0x7ff) << 21) | (mLo >>> 11)) >>> 0;
  return (upper21 * TWO_POW_32 + lower32) * INV_2POW53;
}

/**
 * Lattice hash for valueNoise: mix(cx * 73856093L ^ cy * 19349663L ^ cz * 83492791L) -> [0, 1).
 * Exact for all coordinates |c| <= 67_000_000 (full Minecraft world range is +-30_000_000).
 */
export function latticeHash(cx: number, cy: number, cz: number, seedHi = 0, seedLo = 0): number {
  const px = cx * 73856093;
  const py = cy * 19349663;
  const pz = cz * 83492791;
  const lo = ((px >>> 0) ^ (py >>> 0) ^ (pz >>> 0) ^ seedLo) >>> 0;
  const hi =
    ((Math.floor(px / TWO_POW_32) >>> 0) ^
      (Math.floor(py / TWO_POW_32) >>> 0) ^
      (Math.floor(pz / TWO_POW_32) >>> 0) ^
      seedHi) >>>
    0;
  return mixUnitDouble(hi, lo);
}

/**
 * Minecraft 1.21.1 BlockPos.asLong(x, y, z):
 * ((x & 0x3FFFFFF) << 38) | ((z & 0x3FFFFFF) << 12) | (y & 0xFFF)
 */
export function packBlockPos(x: number, y: number, z: number): bigint {
  const x26 = BigInt(x & 0x3ffffff);
  const z26 = BigInt(z & 0x3ffffff);
  const y12 = BigInt(y & 0xfff);
  return BigInt.asIntN(64, (x26 << 38n) | (z26 << 12n) | y12);
}

export function floorDiv(a: number, b: number): number {
  return Math.floor(a / b);
}

export function floorMod(a: number, b: number): number {
  const r = a % b;
  return (r < 0 ? r + b : r) | 0;
}

function smooth(t: number): number {
  return t * t * (3 - 2 * t);
}

/**
 * Smooth 3D value noise in [0, 1), exact port of PalettePattern.valueNoise.
 */
export function valueNoise(x: number, y: number, z: number, scale: number, seedHi = 0, seedLo = 0): number {
  const fx = x / scale;
  const fy = y / scale;
  const fz = z / scale;
  const x0 = Math.floor(fx);
  const y0 = Math.floor(fy);
  const z0 = Math.floor(fz);
  const tx = smooth(fx - x0);
  const ty = smooth(fy - y0);
  const tz = smooth(fz - z0);
  const otx = 1 - tx;
  const oty = 1 - ty;
  const otz = 1 - tz;

  const result =
    otx * oty * otz * latticeHash(x0, y0, z0, seedHi, seedLo) +
    tx * oty * otz * latticeHash(x0 + 1, y0, z0, seedHi, seedLo) +
    otx * ty * otz * latticeHash(x0, y0 + 1, z0, seedHi, seedLo) +
    tx * ty * otz * latticeHash(x0 + 1, y0 + 1, z0, seedHi, seedLo) +
    otx * oty * tz * latticeHash(x0, y0, z0 + 1, seedHi, seedLo) +
    tx * oty * tz * latticeHash(x0 + 1, y0, z0 + 1, seedHi, seedLo) +
    otx * ty * tz * latticeHash(x0, y0 + 1, z0 + 1, seedHi, seedLo) +
    tx * ty * tz * latticeHash(x0 + 1, y0 + 1, z0 + 1, seedHi, seedLo);

  return result < 0.999999 ? result : 0.999999;
}

/**
 * Exact port of PalettePattern.index(count, band, dx, dy, dz, minDy, maxDy, absolutePos).
 */
export function patternIndex(
  pattern: PalettePattern,
  count: number,
  band: number,
  dx: number,
  dy: number,
  dz: number,
  minDy: number,
  maxDy: number,
  absolutePos: bigint | number,
  seed = 0
): number {
  if (count <= 1) return 0;
  const b = band < 1 ? 1 : band | 0;

  switch (pattern) {
    case 'RANDOM': {
      let hi: number;
      let lo: number;
      if (typeof absolutePos === 'bigint') {
        const u = BigInt.asUintN(64, absolutePos);
        lo = Number(u & 0xffffffffn) >>> 0;
        hi = Number(u >> 32n) >>> 0;
      } else {
        lo = absolutePos >>> 0;
        hi = Math.floor(absolutePos / TWO_POW_32) >>> 0;
      }
      if (seed !== 0) {
        lo = (lo ^ (seed >>> 0)) >>> 0;
        hi = (hi ^ (Math.floor(seed / TWO_POW_32) >>> 0)) >>> 0;
      }
      return mixFloorMod(hi, lo, count);
    }
    case 'CHECKER':
      return floorMod(floorDiv(dx, b) + floorDiv(dy, b) + floorDiv(dz, b), count);
    case 'LAYERS':
      return floorMod(floorDiv(dy, b), count);
    case 'GRADIENT': {
      const height = maxDy - minDy + 1;
      const denom = height < 1 ? 1 : height;
      const idx = Math.trunc(((dy - minDy) * count) / denom);
      return idx >= count ? count - 1 : idx < 0 ? 0 : idx;
    }
    case 'RINGS':
      return floorMod(Math.floor(Math.hypot(dx, dz) / b), count);
    case 'NOISE': {
      const sLo = seed >>> 0;
      const sHi = Math.floor(seed / TWO_POW_32) >>> 0;
      const idx = Math.trunc(valueNoise(dx, dy, dz, b * 3.0, sHi, sLo) * count);
      return idx >= count ? count - 1 : idx;
    }
    case 'NOISY_GRADIENT': {
      const sLo = seed >>> 0;
      const sHi = Math.floor(seed / TWO_POW_32) >>> 0;
      const denom = maxDy - minDy + 1;
      const height = (dy - minDy + 0.5) / (denom < 1 ? 1 : denom);
      const wobble = (valueNoise(dx, dy, dz, b * 2.0, sHi, sLo) - 0.5) * 0.35;
      const idx = Math.floor((height + wobble) * count);
      return idx < 0 ? 0 : idx >= count ? count - 1 : idx;
    }
  }
}
