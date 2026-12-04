// Modded blocks flowing through the catalog: worker style (tiles, tint), suggester pools, colour mapping.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { VANILLA_TILES, mergeCatalog, toBlockInfos } from '../src/bridge';
import { blocksFromColors, catalogVersion, setBlocks, blocks, type BlockInfo } from '../src/palette';
import { makePaletteTable } from '../src/render/style';
import { slotColors } from '../src/designers/suggest';
import { Pipeline } from '../src/worker/pipeline';
import { bridgeBlock } from './bridge-util';

const vanilla = JSON.parse(readFileSync(join(__dirname, '..', 'public', 'blocks', 'blocks.json'), 'utf8')) as BlockInfo[];
afterEach(() => setBlocks(vanilla));

describe('modded blocks in the worker style', () => {
  it('textured through the combined atlas, tinted when flagged, flat when textureless', () => {
    const modded = toBlockInfos([
      bridgeBlock('m:plain', { top: 1, side: 2, bottom: 3 }),
      bridgeBlock('m:leafy', { top: 4, side: 4, bottom: 4, tint: true }),
      bridgeBlock('m:bare', { top: -1, side: -1, bottom: -1 }),
    ]);
    const pipe = new Pipeline();
    pipe.init(mergeCatalog(vanilla, modded), { cols: 32, rows: 18 });
    expect(pipe.style('m:plain[facing=north]')).toMatchObject({ tiles: [VANILLA_TILES + 1, VANILLA_TILES + 2, VANILLA_TILES + 3] });
    expect(pipe.style('m:leafy')?.tint).toBe(0x6fa43a);
    expect(pipe.style('m:plain')?.tint).toBeUndefined();
    const { table } = makePaletteTable(['minecraft:air', 'm:plain', 'm:bare', 'minecraft:stone'], pipe.style, { cols: 32, rows: 18 });
    expect(table.tileRows).toBe(18);
    expect(Array.from(table.tiles!.slice(3, 6))).toEqual([VANILLA_TILES + 1, VANILLA_TILES + 2, VANILLA_TILES + 3]);
    expect(table.tiles![6]).toBeLessThan(0); // flat colour path
    expect(table.tiles![9]).toBeGreaterThanOrEqual(0); // vanilla untouched
  });
});

describe('catalog consumers see modded blocks', () => {
  it('only plain solid cubes feed colour mapping and the suggester; setBlocks bumps the version', () => {
    setBlocks(vanilla);
    const v0 = catalogVersion();
    const modded = toBlockInfos([
      bridgeBlock('m:teal', { color: 0x00a0a0 }),
      bridgeBlock('m:machine', { color: 0x00a1a1, technical: true }),
      bridgeBlock('m:slabby', { color: 0x00a2a2, cube: false }),
      bridgeBlock('m:glassy', { color: 0x00a3a3, solid: false }),
    ]);
    const before = blocksFromColors([0x00a0a0], blocks, { count: 3 });
    expect(before).not.toContain('m:teal');
    setBlocks(mergeCatalog(vanilla, modded));
    expect(catalogVersion()).toBeGreaterThan(v0);
    const after = blocksFromColors([0x00a0a0], blocks, { count: 3 });
    expect(after).toContain('m:teal');
    for (const id of ['m:machine', 'm:slabby', 'm:glassy']) expect(after).not.toContain(id);
    expect(slotColors(['m:teal'], blocks)).toEqual([0x00a0a0]); // the suggester pool follows the catalog (same array, new contents)
    setBlocks(vanilla);
    expect(slotColors(['m:teal'], blocks)).toEqual([0x808080]);
  });
});
