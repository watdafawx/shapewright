// java.util.Random (48-bit LCG), so seeded shapes match the Java output exactly.

const MULT = 0x5DEECE66Dn;
const MASK = (1n << 48n) - 1n;

export class JavaRandom {
  private seed: bigint;
  constructor(seed: number) {
    this.seed = (BigInt(Math.trunc(seed)) ^ MULT) & MASK;
  }
  private next(bits: number): number {
    this.seed = (this.seed * MULT + 0xBn) & MASK;
    return Number(BigInt.asIntN(32, this.seed >> BigInt(48 - bits)));
  }
  nextDouble(): number {
    return (this.next(26) * 134217728 + this.next(27)) * 1.1102230246251565e-16; // 2^27, 2^-53
  }
  nextBoolean(): boolean {
    return this.next(1) !== 0;
  }
}
