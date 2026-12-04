import { expect, it } from 'vitest';
import { compound, int, list, readNbt, string, TagType, writeNbt } from '../src/io/nbt';

it('round-trips every NBT payload type, signed BigInt longs and Java modified UTF-8', () => {
  const root = compound({ byte: { type: TagType.Byte, value: -128 }, short: { type: TagType.Short, value: -1234 }, int: int(-123456789),
    long: { type: TagType.Long, value: -9223372036854775808n }, float: { type: TagType.Float, value: 1.5 }, double: { type: TagType.Double, value: Math.PI },
    string: string('NUL\0 emoji 🧱 العربية'), bytes: { type: TagType.ByteArray, value: Uint8Array.from([0, 128, 255]) },
    ints: { type: TagType.IntArray, value: Int32Array.from([-1, 0, 2147483647]) }, longs: { type: TagType.LongArray, value: BigInt64Array.from([-1n, 0n, 9223372036854775807n]) },
    list: list(TagType.Int, [int(1), int(2)]), compound: compound({ nested: string('yes') }), empty: list(TagType.End, []) });
  for (const compressed of [false, true]) expect(readNbt(writeNbt(root, 'root', compressed))).toEqual({ name: 'root', tag: root });
});
it('writes big-endian integer bytes independently of round-trip parser', () => {
  expect(Array.from(writeNbt(compound({ x: int(0x12345678) })))) .toEqual([10, 0, 0, 3, 0, 1, 120, 18, 52, 86, 120, 0]);
});
it('rejects mixed list types and non-zero trailing bytes, tolerates zero padding', () => {
  expect(() => writeNbt(compound({ invalid: list(TagType.Int, [string('wrong')]) }))).toThrow(/Mixed/);
  expect(() => readNbt(Uint8Array.from([10, 0, 0, 0, 1]))).toThrow(/Trailing/);
  // some exporters pad the stream with zero bytes after the root compound
  expect(readNbt(Uint8Array.from([10, 0, 0, 0, 0, 0, 0]))).toEqual({ name: '', tag: compound({}) });
});
