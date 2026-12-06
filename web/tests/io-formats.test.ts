import { describe, expect, it } from 'vitest';
import { compound, exportLitematic, exportSpongeSchem, exportStructureNbt, importAny, int, list, readNbt, string, TagType, writeNbt } from '../src/io';
import type { BlockGrid } from '../src/gen/types';
import type { Compound, NbtTag } from '../src/io/nbt';

const c = (t: NbtTag): Compound => { if (t.type !== TagType.Compound) throw new Error('compound'); return t.value; };
const l = (t: NbtTag): NbtTag[] => { if (t.type !== TagType.List) throw new Error('list'); return t.value; };
const grid = (): BlockGrid => ({ origin: [-7, 12, 3], size: [3, 2, 2], palette: ['minecraft:air', 'minecraft:stone', 'minecraft:oak_stairs[facing=north,half=bottom]'], voxels: Uint16Array.from([0, 1, 2, 2, 1, 0, 1, 0, 2, 0, 1, 2]) });
const states = (g: BlockGrid): string[] => Array.from(g.voxels, v => g.palette[v]);
const xyz = (x: number, y: number, z: number): NbtTag => compound({ x: int(x), y: int(y), z: int(z) });
const palette = (...names: string[]): NbtTag => list(TagType.Compound, names.map(name => compound({ Name: string(name) })));

describe('schematic exports', () => {
  for (const [name, exportGrid] of [['structure.nbt', exportStructureNbt], ['design.litematic', (g: BlockGrid) => exportLitematic(g, 'Test')]] as const) {
    it(`${name} round-trips states, size and origin`, () => {
      const source = grid(), bytes = exportGrid(source), actual = importAny(bytes, name);
      expect(Array.from(bytes.slice(0, 2))).toEqual([31, 139]);
      expect(actual.origin).toEqual(source.origin); expect(actual.size).toEqual(source.size); expect(states(actual)).toEqual(states(source));
    });
    it(`${name} handles an empty volume`, () => {
      const source: BlockGrid = { origin: [0, 0, 0], size: [0, 0, 0], palette: ['minecraft:air'], voxels: new Uint16Array() };
      expect(importAny(exportGrid(source), name)).toEqual(source);
    });
  }
  it('writes vanilla DataVersion, local positions, properties and skips air', () => {
    const root = c(readNbt(exportStructureNbt(grid())).tag);
    expect(root.DataVersion.value).toBe(3955);
    expect(l(root.size).map(t => t.value)).toEqual([3, 2, 2]);
    expect(l(root.blocks)).toHaveLength(8);
    expect(l(c(l(root.blocks)[0]).pos).map(t => t.value)).toEqual([1, 0, 0]);
    expect(c(l(root.palette)[2])).toEqual({ Name: string('minecraft:oak_stairs'), Properties: compound({ facing: string('north'), half: string('bottom') }) });
  });
  it('writes standard litematic v6 metadata and hand-calculated 2-bit states', () => {
    const source: BlockGrid = { origin: [0, 0, 0], size: [3, 1, 1], palette: ['minecraft:air', 'minecraft:stone', 'minecraft:dirt'], voxels: Uint16Array.from([1, 2, 0]) };
    const root = c(readNbt(exportLitematic(source, 'Three blocks')).tag), region = c(c(root.Regions).Main);
    expect(root.Version.value).toBe(6); expect(root.MinecraftDataVersion.value).toBe(3955);
    expect(c(root.Metadata).Name.value).toBe('Three blocks');
    expect(region.BlockStates.value).toEqual(BigInt64Array.from([9n])); // 01 | 10 << 2 | 00 << 4
    expect(l(region.BlockStatePalette)).toHaveLength(3);
  });
  it('packs 3-bit entries continuously across 64-bit boundaries', () => {
    const source: BlockGrid = { origin: [0, 0, 0], size: [43, 1, 1], palette: ['minecraft:air', ...Array.from({ length: 4 }, (_, i) => `test:block_${i}`)], voxels: Uint16Array.from({ length: 43 }, (_, i) => i % 5) };
    const root = c(readNbt(exportLitematic(source, 'Crossing')).tag), region = c(c(root.Regions).Main);
    let expected = 0n;
    for (let i = 0; i < source.voxels.length; i++) expected |= BigInt(source.voxels[i]) << BigInt(i * 3);
    expect(region.BlockStates.value).toEqual(BigInt64Array.from([BigInt.asIntN(64, expected), BigInt.asIntN(64, expected >> 64n), BigInt.asIntN(64, expected >> 128n)]));
    expect(states(importAny(exportLitematic(source, 'Crossing'), 'x'))).toEqual(states(source));
  });
  it('rejects invalid grid state references and dimensions', () => {
    expect(() => exportLitematic({ ...grid(), size: [2, 2, 2] }, 'bad')).toThrow(/count/);
    const source = grid(); source.voxels[0] = 999;
    expect(() => exportStructureNbt(source)).toThrow(/palette/);
  });
});

describe('external format fixtures', () => {
  it('merges litematic regions, palettes and negative sizes with minimum-corner storage', () => {
    const region = (position: NbtTag, size: NbtTag, pal: NbtTag, data: bigint): NbtTag => compound({ Position: position, Size: size, BlockStatePalette: pal, BlockStates: { type: TagType.LongArray, value: BigInt64Array.from([data]) } });
    const bytes = writeNbt(compound({ Version: int(6), Regions: compound({
      first: region(xyz(2, 0, 0), xyz(-3, 1, 1), palette('minecraft:air', 'minecraft:stone', 'minecraft:dirt'), 0x19n), // x=0 stone, 1 dirt, 2 stone
      second: region(xyz(4, 0, 0), xyz(1, 1, 1), palette('minecraft:gold_block'), 0n),
    }) }), '', true);
    const actual = importAny(bytes, 'real.litematic');
    expect(actual.origin).toEqual([0, 0, 0]); expect(actual.size).toEqual([5, 1, 1]);
    expect(states(actual)).toEqual(['minecraft:stone', 'minecraft:dirt', 'minecraft:stone', 'minecraft:air', 'minecraft:gold_block']);
  });
  for (const version of [2, 3]) it(`reads Sponge v${version}, sparse IDs and multi-byte varints`, () => {
    const blocks: Compound = { Palette: compound({ 'minecraft:stone': int(300), 'minecraft:air': int(7) }) };
    blocks[version === 2 ? 'BlockData' : 'Data'] = { type: TagType.ByteArray, value: Uint8Array.from([172, 2, 7]) };
    const shape: Compound = { Version: int(version), Width: { type: TagType.Short, value: 2 }, Height: { type: TagType.Short, value: 1 }, Length: { type: TagType.Short, value: 1 }, Offset: { type: TagType.IntArray, value: Int32Array.from([-1, 2, 3]) }, ...(version === 2 ? blocks : { Blocks: compound(blocks) }) };
    const bytes = writeNbt(version === 3 ? compound({ Schematic: compound(shape) }) : compound(shape), '', true);
    const actual = importAny(bytes, 'x.schem');
    expect(actual.origin).toEqual([-1, 2, 3]); expect(states(actual)).toEqual(['minecraft:stone', 'minecraft:air']);
  });
  it('reads vanilla structures with non-air palette index zero and no origin metadata', () => {
    const bytes = writeNbt(compound({ size: list(TagType.Int, [int(2), int(1), int(1)]), palette: palette('minecraft:stone'), blocks: list(TagType.Compound, [compound({ pos: list(TagType.Int, [int(1), int(0), int(0)]), state: int(0) })]) }));
    const actual = importAny(bytes, 'vanilla.nbt');
    expect(actual.origin).toEqual([0, 0, 0]); expect(states(actual)).toEqual(['minecraft:air', 'minecraft:stone']);
  });
  it('rejects truncated and unsupported data', () => {
    expect(() => importAny(Uint8Array.from([10, 0, 0, 3]), 'broken.nbt')).toThrow(/Truncated/);
    expect(() => importAny(writeNbt(compound({})), 'other.nbt')).toThrow(/Unsupported/);
    const bytes = exportLitematic(grid(), 'truncated'); expect(() => importAny(bytes.slice(0, -8), 'broken')).toThrow();
  });
});

it('imports the __reserved__ placeholder as air, whatever the format', () => {
  const source: BlockGrid = { origin: [0, 0, 0], size: [3, 1, 1], palette: ['minecraft:air', 'minecraft:__reserved__', 'minecraft:stone'], voxels: Uint16Array.from([1, 2, 1]) };
  for (const [bytes, name] of [[exportStructureNbt(source), 'a.nbt'], [exportLitematic(source, 'a'), 'a.litematic']] as const) {
    const g = importAny(bytes, name);
    expect(states(g), name).toEqual(['minecraft:air', 'minecraft:stone', 'minecraft:air']);
    expect(g.palette.some(p => p.includes('__reserved__')), name).toBe(false);
  }
});

it('exports one million occupied voxels without per-block tag objects', () => {
  const source: BlockGrid = { origin: [0, 0, 0], size: [100, 100, 100], palette: ['minecraft:air', 'minecraft:stone'], voxels: new Uint16Array(1_000_000).fill(1) };
  const start = performance.now(), structure = exportStructureNbt(source), structureMs = performance.now() - start;
  const next = performance.now(), litematic = exportLitematic(source, 'Million'), litematicMs = performance.now() - next;
  console.info(`IO 1M occupied voxels: structure ${structureMs.toFixed(0)}ms, litematic ${litematicMs.toFixed(0)}ms`);
  expect(importAny(litematic, 'million.litematic').voxels).toEqual(source.voxels);
  expect(importAny(structure, 'million.nbt').voxels).toEqual(source.voxels);
  // A generous regression guard; recorded timings above remain useful on busy CI hosts.
  expect(structureMs).toBeLessThan(5000); expect(litematicMs).toBeLessThan(5000);
});

it('round-trips Sponge .schem with block properties', () => {
  const source = grid();
  const bytes = exportSpongeSchem(source);
  const back = importAny(bytes, 'roundtrip.schem');
  expect(back.size).toEqual(source.size);
  expect(states(back)).toEqual(states(source));
});
