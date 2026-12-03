/**
 * Exact port of java.util.Random (48-bit LCG) so seeded suggestions and surface palettes
 * match the Java mod deterministically.
 */

const MULTIPLIER = 0x5deece66dn;
const ADDEND = 0xbn;
const MASK = (1n << 48n) - 1n;

export class JavaRandom {
  private seed: bigint;

  constructor(seed: number | bigint) {
    const s = typeof seed === 'bigint' ? seed : BigInt(Math.trunc(seed));
    this.seed = (s ^ MULTIPLIER) & MASK;
  }

  private next(bits: number): number {
    this.seed = (this.seed * MULTIPLIER + ADDEND) & MASK;
    return Number(this.seed >> BigInt(48 - bits));
  }

  nextInt(bound?: number): number {
    if (bound === undefined) {
      return this.next(32) | 0;
    }
    if (bound <= 0) throw new RangeError(`bound must be positive: ${bound}`);
    if ((bound & -bound) === bound) {
      // Power of two: (int)((bound * (long)next(31)) >> 31)
      return Number((BigInt(bound) * BigInt(this.next(31))) >> 31n) | 0;
    }
    let bits: number;
    let val: number;
    do {
      bits = this.next(31);
      val = bits % bound;
    } while (bits - val + (bound - 1) < 0);
    return val;
  }

  nextLong(): bigint {
    const hi = BigInt(this.next(32) | 0);
    const lo = BigInt(this.next(32) | 0);
    return BigInt.asIntN(64, (hi << 32n) + lo);
  }

  nextFloat(): number {
    return this.next(24) / (1 << 24);
  }

  nextDouble(): number {
    const hi = this.next(26);
    const lo = this.next(27);
    return (hi * 134217728 + lo) / 9007199254740992;
  }
}
