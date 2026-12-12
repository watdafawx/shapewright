import type { BlockGrid } from '../gen/types';
import { compound, int, list, NbtReader, NbtWriter, readNbt, string, TagType } from './nbt';
import type { Compound, NbtTag } from './nbt';
export { paramsFromJson, paramsToJson, paramsToShareCode } from './presets';
export { instanceNote, webOnlyFeatures, webOnlyWarning } from './webOnly';
export { SCHEMA_VERSION, checkProjectVersion } from './schema';
export * from './nbt';

const DATA_VERSION = 3955;
/** A memory bound (512 MB of voxels), not a build limit: viewing a schematic costs about this much. */
const MAX_VOXELS = 1 << 28;
/** Voxel cap in force; the offline thumbnail script raises it (withVoxelLimit) for huge builds. The app always uses MAX_VOXELS. */
let voxelLimit = MAX_VOXELS;
export function withVoxelLimit<T>(limit: number, fn: () => T): T {
  const old = voxelLimit; voxelLimit = limit;
  try { return fn(); } finally { voxelLimit = old; }
}
type Vec = [number, number, number];
function volume(size: Vec): number {
  if (size.some(v => !Number.isSafeInteger(v) || v < 0) || size.some(v => v > voxelLimit)) throw new Error('Invalid schematic dimensions');
  const n = size[0] * size[1] * size[2];
  if (!Number.isSafeInteger(n) || n > voxelLimit) throw new Error(`Schematic exceeds ${voxelLimit.toLocaleString('en-US')} voxels`);
  return n;
}
const air = (s: string): boolean => /^(minecraft:)?(air|cave_air|void_air)$/.test(s);
/** Filler some exporters write over the empty bounding box (e.g. `minecraft:__reserved__`); it is not a real block, so import treats it as air. */
const placeholder = (s: string): boolean => /^([\w.\-]+:)?__reserved__(\[.*\])?$/.test(s);
function validate(grid: BlockGrid): void {
  if (volume(grid.size) !== grid.voxels.length) throw new Error('Voxel count does not match dimensions');
  if (grid.origin.some(v => !Number.isInteger(v) || v < -2147483648 || v > 2147483647)) throw new Error('Invalid grid origin');
  if (!grid.palette.length || grid.palette.length > 65536 || !air(grid.palette[0])) throw new Error('Grid palette must start with air and fit Uint16');
  for (const v of grid.voxels) if (v >= grid.palette.length) throw new Error('Voxel references missing palette entry');
}
function fields(t: NbtTag | undefined): Compound {
  if (t?.type !== TagType.Compound) throw new Error('Expected NBT compound'); return t.value;
}
function number(t: NbtTag | undefined): number {
  if (!t || ![TagType.Byte, TagType.Short, TagType.Int].includes(t.type)) throw new Error('Expected NBT integer'); return t.value as number;
}
function text(t: NbtTag | undefined): string {
  if (t?.type !== TagType.String) throw new Error('Expected NBT string'); return t.value;
}
function items(t: NbtTag | undefined, elementType: TagType): NbtTag[] {
  if (t?.type !== TagType.List || t.elementType !== elementType) throw new Error('Unexpected NBT list'); return t.value;
}
function intVector(t: NbtTag | undefined): Vec {
  if (t?.type !== TagType.IntArray || t.value.length !== 3) throw new Error('Expected three-component IntArray'); return Array.from(t.value) as Vec;
}
function xyz(t: NbtTag | undefined): Vec { const c = fields(t); return [number(c.x), number(c.y), number(c.z)]; }
function vector(v: Vec): NbtTag { return compound({ x: int(v[0]), y: int(v[1]), z: int(v[2]) }); }
function stateTag(state: string): NbtTag {
  const match = /^([\w.\-]+:[\w./\-]+|[\w./\-]+)(?:\[([^\]]*)\])?$/.exec(state);
  if (!match) throw new Error(`Invalid block state: ${state}`);
  const value: Compound = { Name: string(match[1]) };
  if (match[2]) {
    const props: Compound = Object.create(null);
    for (const pair of match[2].split(',')) {
      const [key, val, extra] = pair.split('=');
      if (!key || !val || extra !== undefined || Object.hasOwn(props, key)) throw new Error(`Invalid block property: ${pair}`);
      props[key] = string(val);
    }
    value.Properties = compound(props);
  }
  return compound(value);
}
function stateString(t: NbtTag): string {
  const c = fields(t), name = text(c.Name);
  if (!c.Properties) return name;
  const pairs = Object.entries(fields(c.Properties)).map(([k, v]) => `${k}=${text(v)}`);
  return pairs.length ? `${name}[${pairs.join(',')}]` : name;
}
function paletteMap(source: string[], target: string[], known = new Map(target.map((s, i) => [s, i]))): Uint16Array {
  if (source.length > 65536) throw new Error('Palette exceeds Uint16 capacity');
  const mapping = new Uint16Array(source.length);
  for (let i = 0; i < source.length; i++) {
    const state = source[i];
    if (air(state) || placeholder(state)) { mapping[i] = 0; continue; }
    let id = known.get(state);
    if (id === undefined) { id = target.length; if (id > 65535) throw new Error('Merged palette exceeds Uint16 capacity'); known.set(state, id); target.push(state); }
    mapping[i] = id;
  }
  return mapping;
}

export function exportStructureNbt(grid: BlockGrid): Uint8Array {
  validate(grid);
  const isAir = grid.palette.map(air);
  let count = 0; for (const state of grid.voxels) if (!isAir[state]) count++;
  const w = new NbtWriter(count * 36 + 1024);
  w.header(TagType.Compound, '');
  w.tag('DataVersion', int(DATA_VERSION));
  w.tag('size', list(TagType.Int, grid.size.map(int)));
  // Vanilla structures have no origin field; this optional extension preserves web anchors.
  w.tag('ShapewrightOrigin', { type: TagType.IntArray, value: Int32Array.from(grid.origin) });
  w.tag('palette', list(TagType.Compound, grid.palette.map(stateTag)));
  w.header(TagType.List, 'blocks'); w.u8(TagType.Compound); w.i32(count);
  const entry = new NbtWriter(36);
  entry.header(TagType.List, 'pos'); entry.u8(TagType.Int); entry.i32(3); entry.i32(0); entry.i32(0); entry.i32(0);
  entry.tag('state', int(0)); entry.u8(0);
  const template = entry.finish(), [sx, sy, sz] = grid.size;
  let i = 0;
  for (let y = 0; y < sy; y++) for (let z = 0; z < sz; z++) for (let x = 0; x < sx; x++, i++) {
    const state = grid.voxels[i]; if (isAir[state]) continue;
    const p = w.offset; w.raw(template);
    w.view.setInt32(p + 11, x); w.view.setInt32(p + 15, y); w.view.setInt32(p + 19, z); w.view.setInt32(p + 31, state);
  }
  w.tag('entities', list(TagType.Compound, [])); w.u8(0);
  return w.finish(true);
}

export function exportLitematic(grid: BlockGrid, name: string): Uint8Array {
  validate(grid);
  const bits = Math.max(2, Math.ceil(Math.log2(grid.palette.length)));
  const words = new Uint32Array(Math.ceil(grid.voxels.length * bits / 64) * 2);
  let total = 0;
  const isAir = grid.palette.map(air);
  for (let i = 0; i < grid.voxels.length; i++) {
    const v = grid.voxels[i], bit = i * bits, word = Math.floor(bit / 32), shift = bit % 32;
    words[word] |= v << shift;
    if (shift + bits > 32) words[word + 1] |= v >>> (32 - shift);
    if (!isAir[v]) total++;
  }
  const now: NbtTag = { type: TagType.Long, value: BigInt(Date.now()) };
  const w = new NbtWriter(words.byteLength + 2048);
  w.header(TagType.Compound, ''); w.tag('Version', int(6)); w.tag('SubVersion', int(1)); w.tag('MinecraftDataVersion', int(DATA_VERSION));
  w.tag('Metadata', compound({ Name: string(name), Author: string(''), Description: string(''), TimeCreated: now, TimeModified: now,
    RegionCount: int(1), TotalBlocks: int(total), TotalVolume: int(grid.voxels.length), EnclosingSize: vector(grid.size) }));
  w.header(TagType.Compound, 'Regions'); w.header(TagType.Compound, 'Main');
  w.tag('Position', vector(grid.origin)); w.tag('Size', vector(grid.size));
  w.tag('BlockStatePalette', list(TagType.Compound, grid.palette.map(stateTag)));
  w.header(TagType.LongArray, 'BlockStates'); w.i32(words.length / 2);
  // Each NBT long is big-endian; its low-order bits hold the earliest cells.
  for (let i = 0; i < words.length; i += 2) { w.i32(words[i + 1]); w.i32(words[i]); }
  for (const key of ['Entities', 'TileEntities', 'PendingBlockTicks', 'PendingFluidTicks']) w.tag(key, list(TagType.Compound, []));
  w.u8(0); w.u8(0); w.u8(0); return w.finish(true);
}

/** Exports a Sponge v2 {@code .schem} (WorldEdit / Shapewright / Litematica importer). */
export function exportSpongeSchem(grid: BlockGrid): Uint8Array {
  validate(grid);
  const [sx, sy, sz] = grid.size;
  if (sx > 65535 || sy > 65535 || sz > 65535) throw new Error('Schematic dimensions exceed Sponge .schem 16-bit limit');
  // Varint-encode palette indices in y, z, x order (same as BlockGrid.voxels)
  const dataBytes: number[] = [];
  for (let i = 0; i < grid.voxels.length; i++) {
    let v = grid.voxels[i];
    while ((v & ~0x7f) !== 0) { dataBytes.push((v & 0x7f) | 0x80); v >>>= 7; }
    dataBytes.push(v);
  }
  const palette: Compound = Object.create(null);
  for (let i = 0; i < grid.palette.length; i++) palette[grid.palette[i]] = int(i);
  const w = new NbtWriter(dataBytes.length + grid.palette.length * 48 + 1024);
  w.header(TagType.Compound, '');
  w.tag('Version', int(2));
  w.tag('DataVersion', int(DATA_VERSION));
  w.tag('Width', { type: TagType.Short, value: sx });
  w.tag('Height', { type: TagType.Short, value: sy });
  w.tag('Length', { type: TagType.Short, value: sz });
  w.tag('Offset', { type: TagType.IntArray, value: new Int32Array([0, 0, 0]) });
  w.tag('PaletteMax', int(grid.palette.length));
  w.tag('Palette', compound(palette));
  w.header(TagType.ByteArray, 'BlockData');
  w.i32(dataBytes.length);
  for (let i = 0; i < dataBytes.length; i++) w.u8(dataBytes[i]);
  w.tag('BlockEntities', list(TagType.Compound, []));
  w.tag('Metadata', compound({
    WEOffsetX: int(grid.origin[0]),
    WEOffsetY: int(grid.origin[1]),
    WEOffsetZ: int(grid.origin[2]),
  }));
  w.u8(0);
  return w.finish(true);
}

/** Consume vanilla blocks into packed x,y,z,state tuples; no per-voxel objects. */
function readBlocks(name: string, type: TagType, n: number, r: NbtReader): NbtTag | undefined {
  if (name !== 'blocks' || type !== TagType.Compound) return undefined;
  if (n > voxelLimit) throw new Error('Too many structure blocks');
  const packed = new Int32Array(n * 4);
  for (let i = 0; i < n; i++) {
    let hasPos = false, hasState = false;
    for (let t = r.u8(); t !== 0; t = r.u8()) {
      const key = r.text();
      if (key === 'pos' && t === TagType.List) {
        if (r.u8() !== TagType.Int || r.i32() !== 3) throw new Error('Invalid structure block position');
        packed[i * 4] = r.i32(); packed[i * 4 + 1] = r.i32(); packed[i * 4 + 2] = r.i32(); hasPos = true;
      } else if (key === 'state' && t === TagType.Int) { packed[i * 4 + 3] = r.i32(); hasState = true; }
      else r.payload(t);
    }
    if (!hasPos || !hasState) throw new Error('Missing structure block position/state');
  }
  return { type: TagType.IntArray, value: packed };
}
function importStructure(root: Compound): BlockGrid {
  const size = items(root.size, TagType.Int).map(number) as Vec;
  if (size.length !== 3) throw new Error('Invalid structure size');
  const voxels = new Uint16Array(volume(size)), palette = ['minecraft:air'];
  const source = items(root.palette ?? items(root.palettes, TagType.List)[0], TagType.Compound).map(stateString);
  const mapping = paletteMap(source, palette);
  if (root.blocks?.type !== TagType.IntArray) throw new Error('Missing structure blocks');
  const packed = root.blocks.value;
  for (let i = 0; i < packed.length; i += 4) {
    const x = packed[i], y = packed[i + 1], z = packed[i + 2], state = packed[i + 3];
    if (x < 0 || x >= size[0] || y < 0 || y >= size[1] || z < 0 || z >= size[2] || state < 0 || state >= mapping.length) throw new Error('Invalid structure block index');
    voxels[x + size[0] * (z + size[2] * y)] = mapping[state];
  }
  return { size, origin: root.ShapewrightOrigin ? intVector(root.ShapewrightOrigin) : [0, 0, 0], palette, voxels };
}
function importLitematic(root: Compound): BlockGrid {
  const regions = Object.values(fields(root.Regions)).map(t => {
    const c = fields(t), pos = xyz(c.Position), signed = xyz(c.Size), size = signed.map(Math.abs) as Vec;
    const min = pos.map((p, axis) => p + Math.min(0, signed[axis] + 1)) as Vec;
    volume(size); return { c, size, min };
  });
  if (!regions.length) throw new Error('Litematic has no regions');
  const origin = [0, 1, 2].map(a => Math.min(...regions.map(r => r.min[a]))) as Vec;
  const size = [0, 1, 2].map(a => Math.max(...regions.map(r => r.min[a] + r.size[a])) - origin[a]) as Vec;
  const voxels = new Uint16Array(volume(size)), palette = ['minecraft:air'], known = new Map([['minecraft:air', 0]]);
  for (const r of regions) {
    const source = items(r.c.BlockStatePalette ?? r.c.Palette, TagType.Compound).map(stateString), mapping = paletteMap(source, palette, known);
    if (!source.length) throw new Error('Empty litematic palette');
    const bits = Math.max(2, Math.ceil(Math.log2(source.length))), count = volume(r.size), tag = r.c.BlockStates;
    if (tag?.type !== TagType.LongArray || tag.value.length < Math.ceil(count * bits / 64)) throw new Error('Truncated litematic block states');
    const words = new Uint32Array(tag.value.length * 2);
    for (let i = 0; i < tag.value.length; i++) { const v = BigInt.asUintN(64, tag.value[i]); words[i * 2] = Number(v & 0xffffffffn); words[i * 2 + 1] = Number(v >> 32n); }
    const mask = (1 << bits) - 1;
    let i = 0;
    for (let y = 0; y < r.size[1]; y++) for (let z = 0; z < r.size[2]; z++) for (let x = 0; x < r.size[0]; x++, i++) {
      const bit = i * bits, word = Math.floor(bit / 32), shift = bit % 32;
      let state = words[word] >>> shift;
      if (shift + bits > 32) state |= words[word + 1] << (32 - shift);
      state &= mask;
      if (state >= source.length) throw new Error('Invalid litematic palette index');
      const dest = (x + r.min[0] - origin[0]) + size[0] * ((z + r.min[2] - origin[2]) + size[2] * (y + r.min[1] - origin[1]));
      voxels[dest] = mapping[state];
    }
  }
  return { origin, size, palette, voxels };
}
function importSponge(root: Compound): BlockGrid {
  const version = number(root.Version);
  if (version !== 2 && version !== 3) throw new Error(`Unsupported Sponge schematic version ${version}`);
  const size: Vec = [number(root.Width) & 65535, number(root.Height) & 65535, number(root.Length) & 65535];
  const voxels = new Uint16Array(volume(size)), palette = ['minecraft:air'];
  const container = version === 3 ? fields(root.Blocks) : root;
  const mapping = new Map<number, number>(), known = new Map([['minecraft:air', 0]]);
  for (const [state, t] of Object.entries(fields(container.Palette))) {
    const id = number(t);
    if (id < 0 || mapping.has(id)) throw new Error('Invalid Sponge palette ID');
    mapping.set(id, paletteMap([state], palette, known)[0]);
  }
  const data = version === 3 ? container.Data : container.BlockData;
  if (data?.type !== TagType.ByteArray) throw new Error('Missing Sponge block data');
  let offset = 0;
  for (let i = 0; i < voxels.length; i++) {
    let id = 0, shift = 0, b: number;
    do {
      if (offset >= data.value.length || shift > 28) throw new Error('Truncated/invalid Sponge varint');
      b = data.value[offset++];
      if (shift === 28 && (b & 248)) throw new Error('Sponge varint overflow');
      id |= (b & 127) << shift; shift += 7;
    } while (b & 128);
    const mapped = mapping.get(id); if (mapped === undefined) throw new Error('Unknown Sponge palette ID'); voxels[i] = mapped;
  }
  if (offset !== data.value.length) throw new Error('Trailing Sponge block data');
  return { size, origin: root.Offset ? intVector(root.Offset) : [0, 0, 0], palette, voxels };
}

export function importAny(bytes: Uint8Array, fileName: string): BlockGrid {
  let root = fields(readNbt(bytes, readBlocks).tag);
  if (root.Schematic) root = fields(root.Schematic);
  if (root.Regions) return importLitematic(root);
  if (root.Width && root.Height && root.Length) return importSponge(root);
  if (root.size && (root.palette || root.palettes)) return importStructure(root);
  throw new Error(`Unsupported schematic format: ${fileName}`);
}
