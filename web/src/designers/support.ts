import { JavaRandom } from '../palette/javaRandom';

export class Random extends JavaRandom {
  override nextInt(bound?: number): number {
    if (bound === undefined || (bound & -bound) === bound) return super.nextInt(bound);
    if (!Number.isInteger(bound) || bound < 1 || bound > 0x7fffffff) throw new RangeError('Invalid random bound');
    let bits: number, value: number;
    do { bits = super.nextInt() >>> 1; value = bits % bound; } while (((bits - value + bound - 1) | 0) < 0);
    return value;
  }
  nextBoolean(): boolean { return this.nextInt(2) !== 0; }
}

// One typed row per grid row; no per-cell objects.
export function rows(height: number, width: number): Int32Array[] {
  return Array.from({ length: height }, () => new Int32Array(width));
}
export const floorDiv = (a: number, b: number): number => Math.floor(a / b);
export const floorMod = (a: number, b: number): number => a - Math.floor(a / b) * b;
