import { gunzipSync, gzipSync } from 'fflate';

export enum TagType { End, Byte, Short, Int, Long, Float, Double, ByteArray, String, List, Compound, IntArray, LongArray }
export type Compound = Record<string, NbtTag>;
export type NbtTag =
  | { type: TagType.Byte | TagType.Short | TagType.Int | TagType.Float | TagType.Double; value: number }
  | { type: TagType.Long; value: bigint }
  | { type: TagType.String; value: string }
  | { type: TagType.ByteArray; value: Uint8Array }
  | { type: TagType.IntArray; value: Int32Array }
  | { type: TagType.LongArray; value: BigInt64Array }
  | { type: TagType.List; elementType: TagType; value: NbtTag[] }
  | { type: TagType.Compound; value: Compound };

export const int = (value: number): NbtTag => ({ type: TagType.Int, value });
export const string = (value: string): NbtTag => ({ type: TagType.String, value });
export const compound = (value: Compound): NbtTag => ({ type: TagType.Compound, value });
export const list = (elementType: TagType, value: NbtTag[]): NbtTag => ({ type: TagType.List, elementType, value });

/** Java NBT uses modified UTF-8: NUL and UTF-16 surrogate units have special encodings. */
function utf8(value: string): Uint8Array {
  const out = new Uint8Array(value.length * 3);
  let n = 0;
  for (let i = 0; i < value.length; i++) {
    const c = value.charCodeAt(i);
    if (c > 0 && c < 128) out[n++] = c;
    else if (c < 2048) { out[n++] = 192 | (c >> 6); out[n++] = 128 | (c & 63); }
    else { out[n++] = 224 | (c >> 12); out[n++] = 128 | ((c >> 6) & 63); out[n++] = 128 | (c & 63); }
  }
  return out.subarray(0, n);
}

export function decompressNbt(bytes: Uint8Array): Uint8Array {
  if (bytes[0] !== 31 || bytes[1] !== 139) return bytes;
  if (bytes.length < 18) throw new Error('Truncated gzip NBT');
  const size = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength).getUint32(bytes.length - 4, true);
  if (size > 1024 ** 3) throw new Error('NBT exceeds 1 GiB limit');
  const out = gunzipSync(bytes);
  if (out.length > 1024 ** 3) throw new Error('NBT exceeds 1 GiB limit');
  return out;
}

/** Growable big-endian writer. Direct primitives support large block lists without tag objects. */
export class NbtWriter {
  bytes: Uint8Array;
  view: DataView;
  offset = 0;
  constructor(capacity = 1024) { this.bytes = new Uint8Array(capacity); this.view = new DataView(this.bytes.buffer); }
  reserve(n: number): void {
    if (this.offset + n <= this.bytes.length) return;
    const next = new Uint8Array(Math.max(this.offset + n, this.bytes.length * 2));
    next.set(this.bytes); this.bytes = next; this.view = new DataView(next.buffer);
  }
  u8(v: number): void { this.reserve(1); this.view.setUint8(this.offset++, v); }
  i16(v: number): void { this.reserve(2); this.view.setInt16(this.offset, v); this.offset += 2; }
  i32(v: number): void { this.reserve(4); this.view.setInt32(this.offset, v); this.offset += 4; }
  i64(v: bigint): void { this.reserve(8); this.view.setBigInt64(this.offset, BigInt.asIntN(64, v)); this.offset += 8; }
  raw(v: Uint8Array): void { this.reserve(v.length); this.bytes.set(v, this.offset); this.offset += v.length; }
  text(v: string): void { const b = utf8(v); if (b.length > 65535) throw new Error('NBT string too long'); this.i16(b.length); this.raw(b); }
  header(type: TagType, name: string): void { this.u8(type); this.text(name); }
  tag(name: string, tag: NbtTag): void { this.header(tag.type, name); this.payload(tag); }
  payload(tag: NbtTag): void {
    switch (tag.type) {
      case TagType.Byte: this.u8(tag.value); break;
      case TagType.Short: this.i16(tag.value); break;
      case TagType.Int: this.i32(tag.value); break;
      case TagType.Long: this.i64(tag.value); break;
      case TagType.Float: this.reserve(4); this.view.setFloat32(this.offset, tag.value); this.offset += 4; break;
      case TagType.Double: this.reserve(8); this.view.setFloat64(this.offset, tag.value); this.offset += 8; break;
      case TagType.String: this.text(tag.value); break;
      case TagType.ByteArray: this.i32(tag.value.length); this.raw(tag.value); break;
      case TagType.IntArray: this.i32(tag.value.length); for (const v of tag.value) this.i32(v); break;
      case TagType.LongArray: this.i32(tag.value.length); for (const v of tag.value) this.i64(v); break;
      case TagType.List:
        this.u8(tag.elementType); this.i32(tag.value.length);
        for (const v of tag.value) { if (v.type !== tag.elementType) throw new Error('Mixed NBT list types'); this.payload(v); }
        break;
      case TagType.Compound: for (const [name, v] of Object.entries(tag.value)) this.tag(name, v); this.u8(0); break;
    }
  }
  finish(gzip = false): Uint8Array { const out = this.bytes.subarray(0, this.offset); return gzip ? gzipSync(out, { level: 1 }) : out; }
}

/** Optional list hook can consume large lists into typed buffers. */
export type ListReader = (name: string, type: TagType, count: number, reader: NbtReader) => NbtTag | undefined;
export class NbtReader {
  readonly view: DataView;
  offset = 0;
  constructor(readonly bytes: Uint8Array, private readonly listReader?: ListReader) { this.view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength); }
  need(n: number): void { if (n < 0 || this.offset + n > this.bytes.length) throw new Error('Truncated NBT'); }
  u8(): number { this.need(1); return this.view.getUint8(this.offset++); }
  i16(): number { this.need(2); const v = this.view.getInt16(this.offset); this.offset += 2; return v; }
  i32(): number { this.need(4); const v = this.view.getInt32(this.offset); this.offset += 4; return v; }
  i64(): bigint { this.need(8); const v = this.view.getBigInt64(this.offset); this.offset += 8; return v; }
  count(width = 1): number { const n = this.i32(); if (n < 0) throw new Error('Negative NBT length'); this.need(n * width); return n; }
  text(): string {
    const n = this.i16() & 65535; this.need(n); const end = this.offset + n;
    let out = '';
    while (this.offset < end) {
      const c = this.u8();
      if (c < 128) out += String.fromCharCode(c);
      else if ((c & 224) === 192 && this.offset < end) { const d = this.u8(); if ((d & 192) !== 128) throw new Error('Invalid NBT UTF-8'); out += String.fromCharCode(((c & 31) << 6) | (d & 63)); }
      else if ((c & 240) === 224 && this.offset + 1 < end) { const d = this.u8(), e = this.u8(); if ((d & 192) !== 128 || (e & 192) !== 128) throw new Error('Invalid NBT UTF-8'); out += String.fromCharCode(((c & 15) << 12) | ((d & 63) << 6) | (e & 63)); }
      else throw new Error('Invalid NBT UTF-8');
    }
    return out;
  }
  payload(type: TagType, name = '', depth = 0): NbtTag {
    if (depth > 64) throw new Error('NBT nesting exceeds 64 levels');
    switch (type) {
      case TagType.Byte: return { type, value: (this.u8() << 24) >> 24 };
      case TagType.Short: return { type, value: this.i16() };
      case TagType.Int: return { type, value: this.i32() };
      case TagType.Long: return { type, value: this.i64() };
      case TagType.Float: { this.need(4); const value = this.view.getFloat32(this.offset); this.offset += 4; return { type, value }; }
      case TagType.Double: { this.need(8); const value = this.view.getFloat64(this.offset); this.offset += 8; return { type, value }; }
      case TagType.String: return { type, value: this.text() };
      case TagType.ByteArray: { const n = this.count(); const value = this.bytes.subarray(this.offset, this.offset + n); this.offset += n; return { type, value }; }
      case TagType.IntArray: { const n = this.count(4), value = new Int32Array(n); for (let i = 0; i < n; i++) value[i] = this.i32(); return { type, value }; }
      case TagType.LongArray: { const n = this.count(8), value = new BigInt64Array(n); for (let i = 0; i < n; i++) value[i] = this.i64(); return { type, value }; }
      case TagType.List: {
        const elementType = this.u8(), n = this.count();
        if (elementType === 0 && n !== 0) throw new Error('Nonempty END list');
        const handled = this.listReader?.(name, elementType, n, this); if (handled) return handled;
        const value: NbtTag[] = new Array(n); for (let i = 0; i < n; i++) value[i] = this.payload(elementType, '', depth + 1);
        return { type, elementType, value };
      }
      case TagType.Compound: {
        const value: Compound = Object.create(null);
        for (let t = this.u8(); t !== 0; t = this.u8()) { const key = this.text(); value[key] = this.payload(t, key, depth + 1); }
        return { type, value };
      }
      default: throw new Error(`Unsupported NBT tag ${type}`);
    }
  }
}

export function readNbt(bytes: Uint8Array, listReader?: ListReader): { name: string; tag: NbtTag } {
  const r = new NbtReader(decompressNbt(bytes), listReader), type = r.u8();
  if (type !== TagType.Compound) throw new Error('NBT root must be a compound');
  const name = r.text(), tag = r.payload(type);
  // Some exporters pad the stream with zero bytes after the root compound; anything else is a real error.
  for (let i = r.offset; i < r.bytes.length; i++) if (r.bytes[i] !== 0) throw new Error('Trailing NBT bytes');
  return { name, tag };
}
export function writeNbt(tag: NbtTag, name = '', gzip = false): Uint8Array {
  if (tag.type !== TagType.Compound) throw new Error('NBT root must be a compound');
  const w = new NbtWriter(); w.tag(name, tag); return w.finish(gzip);
}
