import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { defaultParams, normalize } from '../src/gen';
import { importAny } from '../src/io';
import type { BlockInfo } from '../src/palette';
import { Pipeline } from '../src/worker/pipeline';
import type { GenArgs, PaletteState } from '../src/worker/protocol';

const blocks = JSON.parse(readFileSync(new URL('../public/blocks/blocks.json', import.meta.url), 'utf8')) as BlockInfo[];
const palette: PaletteState = {
  entries: [{ block: 'minecraft:stone_bricks', weight: 3 }, { block: 'minecraft:mossy_stone_bricks', weight: 1 }],
  pattern: 'RANDOM', band: 1,
};
const args = (type: string, size: number, mode: 'fast' | 'full', hollow = false): GenArgs => ({
  params: normalize({ ...defaultParams(type), size, hollow }), palette, seed: 7, mode, progressive: false,
});
function pipeline(): Pipeline { const p = new Pipeline(); p.init(blocks, { cols: 32, rows: 16 }); return p; }

describe('worker pipeline', () => {
  it('full mode meshes a textured palette grid and counts blocks', () => {
    const out = pipeline().run(args('SPHERE', 16, 'full'), () => {});
    expect(out.stage).toBe('full');
    expect(out.mesh.uvs).not.toBeNull();
    expect(out.stats.cells).toBeGreaterThan(1000);
    const total = out.stats.counts!.reduce((s, [, n]) => s + n, 0);
    expect(total).toBe(out.stats.cells);
    expect(out.stats.counts!.map(([b]) => b).sort()).toEqual(['minecraft:mossy_stone_bricks', 'minecraft:stone_bricks']);
    expect(out.stats.size).toEqual([33, 33, 33]);
  });

  it('fast mode meshes flat label colours without a palette', () => {
    const out = pipeline().run(args('SPHERE', 16, 'fast'), () => {});
    expect(out.stage).toBe('fast');
    expect(out.mesh.uvs).toBeNull();
    expect(out.stats.counts).toBeNull();
    expect(out.mesh.idKind).toBe('label');
  });

  it('progressive full mode emits a flat preview first for big shapes', () => {
    const frames: string[] = [];
    const a = { ...args('SPHERE', 128, 'full', true), progressive: true };
    const out = pipeline().run(a, (e) => frames.push(e.stage + (e.final ? '!' : '')));
    expect(frames).toEqual(['fast']);
    expect(out.final).toBe(true);
  });

  it('exports nbt and litematic that import back to the same block counts', () => {
    const p = pipeline();
    const a = { ...args('CYLINDER', 12, 'full'), mode: undefined, progressive: undefined } as unknown as Omit<GenArgs, 'mode' | 'progressive'>;
    const full = p.run(args('CYLINDER', 12, 'full'), () => {});
    for (const fmt of ['nbt', 'litematic'] as const) {
      const r = p.export(fmt, 'cyl', a);
      expect(r.blocks).toBe(full.stats.cells);
      const g = importAny(r.bytes, `cyl.${fmt}`);
      let n = 0;
      for (const v of g.voxels) if (v !== 0) n++;
      expect(n).toBe(full.stats.cells);
    }
  });

  it('imports a schematic and generates it through the SCHEMATIC type', () => {
    const p = pipeline();
    const sphere = p.run(args('SPHERE', 8, 'full'), () => {});
    const { bytes } = p.export('nbt', 's', { params: args('SPHERE', 8, 'full').params, palette, seed: 7 });
    const info = p.importSchematic(bytes, 's.nbt', 'ball');
    expect(info.blocks).toBe(sphere.stats.cells);
    const params = normalize({ ...defaultParams('SCHEMATIC'), schematic: 'ball' });
    const out = p.run({ params, palette, seed: 1, mode: 'fast', progressive: false }, () => {});
    expect(out.stats.cells).toBe(sphere.stats.cells);
  });

  it('centers a part on the main shape', () => {
    const params = normalize({
      ...defaultParams('BOX'), size: 11,
      parts: [{ shape: defaultParams('SPHERE'), operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '' }],
    });
    const off = pipeline().center(params, 0);
    expect(off).not.toBeNull();
    expect(pipeline().center(params, 5)).toBeNull();
  });

  it('gridOf returns the textured grid that run() built, and builds one when nothing is cached', () => {
    const p = pipeline();
    const a = args('CYLINDER', 12, 'full');
    const fresh = p.gridOf(a);
    expect(fresh.palette[0]).toMatch(/air/);
    const out = p.run(a, () => {});
    const cached = p.gridOf(a);
    let n = 0;
    const air = cached.palette.map((x) => /air$/.test(x));
    for (const v of cached.voxels) if (!air[v]) n++;
    expect(n).toBe(out.stats.cells);
    expect(cached.palette.some((x) => x === 'minecraft:stone_bricks')).toBe(true);
  });
});
