import { describe, expect, it } from 'vitest';
import type { BlockInfo } from '../src/palette/blocks';
import { VANILLA_TILES, groupByNamespace, mergeCatalog, toBlockInfo, toBlockInfos, usableTileCount } from '../src/bridge';
import { combinedAtlasRows } from '../src/render/runtimeAtlas';
import { bridgeBlock } from './bridge-util';

const vanilla = (id: string): BlockInfo => ({ id, name: id, shape: 'cube', color: [1, 2, 3], tex: { top: 0, side: 0, bottom: 0 }, solid: true, transparent: false, category: 'stone', tags: [] });

describe('toBlockInfo', () => {
  it('maps a solid cube: colour triple, tile offset into the combined atlas', () => {
    const i = toBlockInfo(bridgeBlock('m:a', { top: 3, side: 4, bottom: 5, color: 0x102030 }));
    expect(i).toMatchObject({ id: 'm:a', shape: 'cube', color: [0x10, 0x20, 0x30], solid: true, transparent: false, category: 'modded', modded: true, tint: false });
    expect(i.tex).toEqual({ top: VANILLA_TILES + 3, side: VANILLA_TILES + 4, bottom: VANILLA_TILES + 5 });
  });
  it('non-cubes, technical and non-solid blocks are shape "other" (still drawn as cubes)', () => {
    expect(toBlockInfo(bridgeBlock('m:s', { cube: false })).shape).toBe('other');
    expect(toBlockInfo(bridgeBlock('m:t', { technical: true })).shape).toBe('other');
    expect(toBlockInfo(bridgeBlock('m:t', { technical: true })).tags).toContain('technical');
    const glass = toBlockInfo(bridgeBlock('m:g', { solid: false }));
    expect(glass.shape).toBe('other');
    expect(glass.transparent).toBe(true);
  });
  it('fills missing faces from the side, then the top', () => {
    expect(toBlockInfo(bridgeBlock('m:a', { top: -1, side: 7, bottom: -1 })).tex).toEqual({ top: VANILLA_TILES + 7, side: VANILLA_TILES + 7, bottom: VANILLA_TILES + 7 });
    expect(toBlockInfo(bridgeBlock('m:a', { top: 9, side: -1, bottom: -1 })).tex.side).toBe(VANILLA_TILES + 9);
  });
  it('textureless blocks get unique negative tiles (so de-duplication keeps them apart) and flat rendering', () => {
    const [a, b] = toBlockInfos([bridgeBlock('m:a', { top: -1, side: -1, bottom: -1 }), bridgeBlock('m:b', { top: -1, side: -1, bottom: -1 })]);
    expect(a.tex.side).toBeLessThan(0);
    expect(b.tex.side).toBeLessThan(0);
    expect(a.tex.side).not.toBe(b.tex.side);
  });
  it('tiles beyond the atlas become missing', () => {
    expect(toBlockInfo(bridgeBlock('m:a', { top: 40, side: 40, bottom: 40 }), 0, 32).tex.side).toBeLessThan(0);
    expect(toBlockInfo(bridgeBlock('m:a', { top: 31, side: 31, bottom: 31 }), 0, 32).tex.side).toBe(VANILLA_TILES + 31);
  });
  it('keeps the tint flag', () => { expect(toBlockInfo(bridgeBlock('m:l', { tint: true })).tint).toBe(true); });
});

describe('mergeCatalog', () => {
  it('puts vanilla first and skips ids that already exist', () => {
    const merged = mergeCatalog([vanilla('minecraft:stone')], toBlockInfos([bridgeBlock('m:a'), bridgeBlock('minecraft:stone'), bridgeBlock('m:a')]));
    expect(merged.map((b) => b.id)).toEqual(['minecraft:stone', 'm:a']);
    expect(merged[0].modded).toBeUndefined();
  });
  it('does not touch its inputs', () => {
    const base = [vanilla('minecraft:stone')];
    mergeCatalog(base, toBlockInfos([bridgeBlock('m:a')]));
    expect(base).toHaveLength(1);
  });
});

describe('groupByNamespace', () => {
  it('groups, biggest first, ties by name', () => {
    const g = groupByNamespace([bridgeBlock('b:1'), bridgeBlock('a:1'), bridgeBlock('c:1'), bridgeBlock('c:2'), bridgeBlock('c:3'), bridgeBlock('a:2')]);
    expect(g.map((x) => [x.namespace, x.count])).toEqual([['c', 3], ['a', 2], ['b', 1]]);
  });
});

describe('atlas geometry', () => {
  it('counts rows and usable tiles', () => {
    expect(combinedAtlasRows(0)).toBe(16);
    expect(combinedAtlasRows(160)).toBe(26);
    expect(combinedAtlasRows(1e9)).toBe(512);
    expect(usableTileCount(512, 32)).toBe(64);
    expect(usableTileCount(256, 32)).toBe(0);
  });
});
