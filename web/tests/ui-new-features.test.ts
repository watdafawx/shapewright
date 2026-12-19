// Tests for the logic behind the new UI: designer state additions, worker jobs (smooth, variants, rooms), fit in the pipeline.
import { readFileSync } from 'node:fs';
import { beforeAll, describe, expect, it } from 'vitest';
import { defaultConfig, extraStylesOf, stylesOf } from '../src/designers/index.js';
import { defaultParams, normalize } from '../src/gen/index.js';
import type { BlockGrid } from '../src/gen/types.js';
import { setBlocks, type BlockInfo } from '../src/palette/index.js';
import { runJob, runOp, setAtlas } from '../src/worker/docops.js';
import { Pipeline } from '../src/worker/pipeline.js';
import type { GenArgs, PaletteState } from '../src/worker/protocol.js';
import type { RoomJobResult, VariantsResult } from '../src/worker/docProtocol.js';
import { MAX_DESIGN_CELLS, derive } from '../src/ui/designTiling.js';
import { DesignerModel, coerceValue, isNewStyle, sizeLimits } from '../src/ui/designerState.js';
import { fitArgsFor, readFitChoice } from '../src/ui/fitPanel.js';
import { buildJob, formFromPreset } from '../src/ui/roomsState.js';
import { makeGrid } from './tools-util.js';

const blocks = JSON.parse(readFileSync(new URL('../public/blocks/blocks.json', import.meta.url), 'utf8')) as BlockInfo[];
beforeAll(() => { setBlocks(blocks); setAtlas(null); });

const solid = (g: BlockGrid): number => { let n = 0; for (let i = 0; i < g.voxels.length; i++) if (!/(^|:)air$/.test(g.palette[g.voxels[i]])) n++; return n; };

describe('designer styles and limits', () => {
  it('new styles go to 129, classic ones follow the Java limits (any parity)', () => {
    const ex = extraStylesOf('floor')[0];
    expect(isNewStyle('floor', ex)).toBe(true);
    expect(coerceValue('floor', 'width', 12, ex)).toBe(12);
    expect(coerceValue('floor', 'width', 4, ex)).toBe(5);
    expect(coerceValue('floor', 'width', 500, ex)).toBe(129);
    expect(coerceValue('floor', 'width', 12, 'MANDALA')).toBe(12);
    expect(coerceValue('floor', 'width', 4, 'MANDALA')).toBe(5);
    expect(coerceValue('floor', 'width', 500, 'MANDALA')).toBe(81);
    expect(sizeLimits('wall', 'width', 'MEDIEVAL_BAY')).toEqual({ min: 5, max: 35, odd: false });
    expect(sizeLimits('floor', 'width', 'COMPOSED')).toEqual({ min: 5, max: 81, odd: false });
    expect(sizeLimits('floor', 'outline')).toBeNull();
  });

  it('setStyle takes the style defaults and keeps the seed', () => {
    const m = new DesignerModel();
    m.setConfig({ seed: 4242 });
    const style = extraStylesOf('floor')[0];
    m.setStyle(style);
    const cfg = m.cfgs.floor as unknown as Record<string, unknown>;
    expect(cfg.style).toBe(style);
    expect(cfg.seed).toBe(4242);
    expect(cfg.width).toBe((defaultConfig('floor', style) as unknown as Record<string, unknown>).width);
    expect(m.undo()).toBe(true);
    expect(String((m.cfgs.floor as unknown as Record<string, unknown>).style)).not.toBe(style);
  });

  it('every style of every tab generates through the model', () => {
    for (const tab of ['floor', 'wall', 'ceiling'] as const) {
      const m = new DesignerModel();
      m.setTab(tab);
      for (const s of stylesOf(tab)) { m.setStyle(s); expect(m.design.width, `${tab} ${s}`).toBeGreaterThan(0); }
    }
  });
});

describe('designer palette helpers', () => {
  it('locks survive suggest and are saved', () => {
    const m = new DesignerModel();
    const keep = m.slotBlocks[3];
    m.toggleLock(3);
    expect(m.locked[3]).toBe(true);
    for (const mode of ['harmony', 'monochrome', 'contrast'] as const) {
      m.suggest(mode, { blocks: [m.slotBlocks[1]] }, 7);
      expect(m.slotBlocks[3]).toBe(keep);
      expect(m.slotBlocks).toHaveLength(5);
    }
    const saved = JSON.parse(JSON.stringify(m.saveState()));
    const m2 = new DesignerModel(saved);
    expect(m2.slotBlocks).toEqual(m.slotBlocks);
    expect(m2.locked[3]).toBe(true);
  });

  it('suggest from image colours is one undo step', () => {
    const m = new DesignerModel();
    const before = [...m.slotBlocks];
    m.suggest('image', { colors: [0xb03030, 0x303030, 0xe0d0a0, 0x203060, 0xffcc00, 0x808080] }, 1);
    expect(m.slotBlocks).toHaveLength(5);
    m.undo();
    expect(m.slotBlocks).toEqual(before);
  });

  it('saved state round-trips and ignores junk', () => {
    const m = new DesignerModel();
    m.setTab('wall');
    m.setStyle(extraStylesOf('wall')[0]);
    const m2 = new DesignerModel(JSON.parse(JSON.stringify(m.saveState())));
    expect(m2.tab).toBe('wall');
    expect(m2.cfgs.wall).toEqual(m.cfgs.wall);
    for (const junk of [null, 'x', 5, { v: 2 }, { v: 1, tab: 'zz', cfgs: 7, slotBlocks: [1, 2] }]) expect(() => new DesignerModel(junk)).not.toThrow();
  });

  it('setDesign replaces the design in one undo step; oversize is refused', () => {
    const m = new DesignerModel();
    const w0 = m.design.width;
    const r = derive(() => ({ ...m.design, width: w0 * 2, slots: new Int8Array(w0 * 2 * m.design.height) }));
    expect(r.ok).toBe(true);
    if (r.ok) m.setDesign(r.design);
    expect(m.design.width).toBe(w0 * 2);
    m.undo();
    expect(m.design.width).toBe(w0);
    expect(derive(() => ({ ...m.design, width: MAX_DESIGN_CELLS, height: 2, slots: new Int8Array(0) })).ok).toBe(false);
    expect(derive(() => { throw new RangeError('nope'); })).toEqual({ ok: false, error: 'nope' });
  });
});

describe('worker jobs', () => {
  it('smooth op turns edge blocks of a sphere into slabs and stairs', () => {
    const r = 6;
    const g = makeGrid([2 * r + 1, 2 * r + 1, 2 * r + 1], (x, y, z) => ((x - r) ** 2 + (y - r) ** 2 + (z - r) ** 2 <= r * r ? 'minecraft:stone_bricks' : null));
    const slabs = runOp({ k: 'smooth', mode: 'slabs', family: 'auto' }, g);
    expect(slabs.message).toMatch(/smoothed to slabs/);
    expect(slabs.grid.palette.some((p) => p.includes('stone_brick_slab'))).toBe(true);
    const both = runOp({ k: 'smooth', mode: 'slabs+stairs', family: 'auto' }, g);
    expect(both.grid.palette.some((p) => p.includes('stone_brick_stairs'))).toBe(true);
    expect(() => runOp({ k: 'smooth', mode: 'off', family: 'auto' }, g)).toThrow();
    const dirt = makeGrid([3, 3, 3], () => 'minecraft:bedrock');
    expect(() => runOp({ k: 'smooth', mode: 'slabs', family: 'auto' }, dirt)).toThrow(/Nothing to smooth/);
  });

  it('variants job returns thumbnails that match the configs', () => {
    const cfg = defaultConfig('floor');
    const a = runJob({ k: 'variants', config: cfg, n: 12, seed: 5 }).value as VariantsResult;
    expect(a.configs.length).toBeGreaterThan(0);
    expect(a.designs).toHaveLength(a.configs.length);
    for (const d of a.designs) expect(d.slots.length).toBe(d.width * d.height);
    const b = runJob({ k: 'variants', config: cfg, n: 8, seed: 5, strength: 0.4 }).value as VariantsResult;
    expect(b.configs.length).toBeGreaterThan(0);
    expect(b.configs.length).toBeLessThanOrEqual(8);
  });

  it('room job composes room, building and layout, with a view on request', () => {
    const f = formFromPreset('medieval', 9, 9, 6);
    const room = runJob({ k: 'room', build: buildJob(f), view: true }).value as RoomJobResult;
    expect(solid(room.grid)).toBeGreaterThan(100);
    expect(room.view?.mesh).toBeTruthy();
    expect(room.message).toMatch(/^room:/);
    const noView = runJob({ k: 'room', build: buildJob(f), view: false }).value as RoomJobResult;
    expect(noView.view).toBeUndefined();
    const b = runJob({ k: 'room', build: buildJob({ ...f, build: 'building', levels: 3 }), view: false }).value as RoomJobResult;
    expect(b.message).toMatch(/3-level building/);
    const l = runJob({ k: 'room', build: buildJob({ ...f, build: 'layout', layoutCount: 3 }), view: false }).value as RoomJobResult;
    expect(l.message).toMatch(/3 rooms in a row/);
  });

  it('a room with a door and a window exports to nbt and imports back', () => {
    const f = { ...formFromPreset('timber', 11, 9, 6), openingsAuto: false, openings: [
      { wall: 'south' as const, offset: 'center' as const, width: 3, height: 3, kind: 'door' as const },
      { wall: 'east' as const, offset: 'center' as const, width: 3, height: 2, kind: 'window' as const }] };
    const room = runJob({ k: 'room', build: buildJob(f), view: false }).value as RoomJobResult;
    const exp = runJob({ k: 'export', grid: room.grid, format: 'nbt', name: 'room' }).value as { bytes: Uint8Array; blocks: number };
    expect(exp.blocks).toBe(solid(room.grid));
    const back = runJob({ k: 'import', bytes: exp.bytes, fileName: 'room.nbt', view: false }).value as { count: number };
    expect(back.count).toBe(exp.blocks);
  });
});

describe('smooth fit in the shapes pipeline', () => {
  const palette: PaletteState = { entries: [{ block: 'minecraft:stone_bricks', weight: 1 }, { block: 'minecraft:gold_block', weight: 1 }], pattern: 'RANDOM', band: 1 };
  const base = (): GenArgs => ({ params: normalize({ ...defaultParams('SPHERE'), size: 8 }), palette, seed: 3, mode: 'full', progressive: false });
  const pipe = (): Pipeline => { const p = new Pipeline(); p.init(blocks, { cols: 32, rows: 16 }); return p; };

  it('fit adds slab and stair states and ignores the other palette blocks', () => {
    const p = pipe();
    const plain = p.run(base(), () => {});
    const fit = p.run({ ...base(), fit: { mode: 'slabs+stairs', block: 'minecraft:stone_bricks' } }, () => {});
    expect(plain.stats.counts!.some(([b]) => b.includes('gold_block'))).toBe(true);
    const names = fit.stats.counts!.map(([b]) => b);
    expect(names.some((b) => b.includes('stone_brick_stairs'))).toBe(true);
    expect(names.some((b) => b.includes('gold_block'))).toBe(false);
    expect(fit.stats.cells).toBe(fit.stats.counts!.reduce((n, [, c]) => n + c, 0));
  });

  it('export carries the slab and stair blockstates', () => {
    const p = pipe();
    const g = p.gridOf({ ...base(), fit: { mode: 'slabs+stairs', block: 'minecraft:stone_bricks' } });
    expect(g.palette.some((s) => /stone_brick_slab\[/.test(s) && /type=/.test(s))).toBe(true);
    expect(g.palette.some((s) => /stone_brick_stairs\[/.test(s) && /facing=/.test(s))).toBe(true);
    const e = p.export('nbt', 'x', { ...base(), fit: { mode: 'slabs', block: 'minecraft:stone_bricks' } });
    expect(e.blocks).toBeGreaterThan(50);
  });

  it('fit args: off, no family and unknown choices fall back to plain cubes', () => {
    expect(fitArgsFor('off', palette)).toBeUndefined();
    expect(fitArgsFor('slabs', palette)).toEqual({ mode: 'slabs', block: 'minecraft:stone_bricks' });
    expect(fitArgsFor('slabs', { ...palette, entries: [{ block: 'minecraft:oak_planks', weight: 1 }] })).toBeDefined();
    expect(fitArgsFor('slabs', { ...palette, entries: [{ block: 'minecraft:gold_block', weight: 1 }] })).toBeUndefined();
    expect(fitArgsFor('slabs', { ...palette, entries: [{ block: 'minecraft:bedrock', weight: 1 }] })).toBeUndefined();
    expect(fitArgsFor('slabs', { ...palette, entries: [] })).toBeUndefined();
    expect(readFitChoice('slabs+stairs')).toBe('slabs+stairs');
    expect(readFitChoice('zzz')).toBe('off');
    expect(readFitChoice(null)).toBe('off');
  });
});
