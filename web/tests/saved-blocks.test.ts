import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { defaultParams, generate, generateWithBoxes, normalize } from '../src/gen';
import type { BlockGrid, GenOptions, GenResult, Part, ShapeParams } from '../src/gen/types';
import { exportStructureNbt, importAny } from '../src/io';
import { applyPalette, type BlockInfo } from '../src/palette';
import { NEUTRAL_BLOCK, Pipeline } from '../src/worker/pipeline';
import type { GenArgs, PaletteState } from '../src/worker/protocol';

// An L of four different blocks: a line along x on the ground, one block on top of its first block.
const A = 'minecraft:stone', B = 'minecraft:dirt', C = 'minecraft:oak_stairs[facing=north,half=bottom,shape=straight]', D = 'minecraft:gold_block';
const L: BlockGrid = {
  origin: [0, 0, 0], size: [3, 2, 1],
  palette: ['minecraft:air', A, B, C, D],
  // index x + sx * (z + sz * y)
  voxels: Uint16Array.from([1, 2, 3, 4, 0, 0]),
};
const L_CELLS = Int32Array.from([0, 0, 0, 1, 0, 0, 2, 0, 0, 0, 1, 0]);
const opts: GenOptions = { schematics: (n) => (n === 'L' ? L_CELLS : new Int32Array(0)), schematicBlocks: (n) => (n === 'L' ? L : undefined) };
const cellsOnly: GenOptions = { schematics: opts.schematics };

const schem = (values: Record<string, number> = {}, extra: Partial<ShapeParams> = {}): ShapeParams =>
  normalize({ ...defaultParams('SCHEMATIC'), schematic: 'L', ...extra, values: { ...defaultParams('SCHEMATIC').values, ...values } });
const part = (shape: ShapeParams, x = 0, y = 0, z = 0, more: Partial<Part> = {}): Part =>
  ({ shape, operation: 'UNITE', x, y, z, block: '', repeat: 1, camo: '', ...more });

/** "x,y,z" -> saved state (null = palette) of every generated cell */
function blocksOf(res: GenResult): Map<string, string | null> {
  const out = new Map<string, string | null>();
  for (let i = 0, n = 0; i < res.cells.length; i += 3, n++) {
    const id = res.saved ? res.saved.ids[n] : -1;
    out.set(`${res.cells[i]},${res.cells[i + 1]},${res.cells[i + 2]}`, id < 0 ? null : res.saved!.states[id].state);
  }
  return out;
}
const at = (m: Map<string, string | null>, x: number, y: number, z: number): string | null | undefined => m.get(`${x},${y},${z}`);
const count = (m: Map<string, string | null>, s: string | null): number => [...m.values()].filter((v) => v === s).length;

describe('saved schematic blocks: generation', () => {
  it('Held and shapes without saved blocks generate exactly as before (no saved field)', () => {
    const held = schem({ schematic_blocks: 0 });
    const a = generate(held, opts), b = generate(held, cellsOnly);
    expect(a.saved).toBeUndefined();
    expect(Array.from(a.cells)).toEqual(Array.from(b.cells));
    expect(Array.from(a.labels)).toEqual(Array.from(b.labels));
    const box = normalize({ ...defaultParams('BOX'), size: 5 });
    expect(generate(box, opts).saved).toBeUndefined();
    // Saved without a block lookup: unchanged as well
    expect(generate(schem(), cellsOnly).saved).toBeUndefined();
  });

  it('Saved keeps the cells and labels and adds each cell\'s own block', () => {
    const a = generate(schem(), opts), b = generate(schem(), cellsOnly);
    expect(Array.from(a.cells)).toEqual(Array.from(b.cells));
    expect(Array.from(a.labels)).toEqual(Array.from(b.labels));
    const m = blocksOf(a);
    expect(at(m, 0, 0, 0)).toBe(A);
    expect(at(m, 1, 0, 0)).toBe(B);
    expect(at(m, 2, 0, 0)).toBe(C);
    expect(at(m, 0, 1, 0)).toBe(D);
    expect(a.saved!.states.every((s) => s.m.join() === '1,0,0,0,1,0,0,0,1')).toBe(true);
  });

  it('follows a quarter turn of the main shape (and records the turn for the block state)', () => {
    const res = generate(schem({ rotate_y: 90 }), opts);
    const m = blocksOf(res);
    expect(m.size).toBe(4);
    for (const s of [A, B, C, D]) expect(count(m, s)).toBe(1);
    const pos = (s: string): number[] => [...m.entries()].find(([, v]) => v === s)![0].split(',').map(Number);
    const a = pos(A), c = pos(C), d = pos(D);
    // the line now runs along z; the gold block still sits on the stone
    expect(a[0]).toBe(c[0]);
    expect(Math.abs(a[2] - c[2])).toBe(2);
    expect(d).toEqual([a[0], a[1] + 1, a[2]]);
    const st = res.saved!.states.find((s) => s.state === C)!;
    expect(st.m.join()).not.toBe('1,0,0,0,1,0,0,0,1');
  });

  it('follows a mirror plane: the reflection gets the reflected blocks', () => {
    const res = generate(schem({}, { mirror: { x: 0 } }), opts);
    const m = blocksOf(res);
    expect(m.size).toBe(8);
    expect(at(m, -1, 0, 0)).toBe(A);
    expect(at(m, -2, 0, 0)).toBe(B);
    expect(at(m, -3, 0, 0)).toBe(C);
    expect(at(m, -1, 1, 0)).toBe(D);
    const mirrored = res.saved!.ids[[...m.keys()].indexOf('-3,0,0')];
    expect(res.saved!.states[mirrored].m.join()).toBe('-1,0,0,0,1,0,0,0,1');
  });

  it('a schematic part inside a mirrored, offset group keeps its saved blocks in both copies', () => {
    const p = normalize({
      ...defaultParams('BOX'), size: 1,
      parts: [part(schem(), 2, 0, 0, { group: 'g' })],
      groups: [{ id: 'g', operation: 'UNITE', x: 3, y: 0, z: 0, repeat: 1, mirror: { z: 0 } }],
    });
    const res = generate(p, opts);
    const m = blocksOf(res);
    // part offset 2 + group offset 3
    expect(at(m, 5, 0, 0)).toBe(A);
    expect(at(m, 7, 0, 0)).toBe(C);
    expect(at(m, 5, 1, 0)).toBe(D);
    // the group's mirror across the plane between z -1 and 0
    expect(at(m, 5, 0, -1)).toBe(A);
    expect(at(m, 7, 0, -1)).toBe(C);
    expect(at(m, 5, 1, -1)).toBe(D);
    for (let n = 0; n < res.labels.length; n++) if (res.labels[n] === 0) expect(res.saved!.ids[n]).toBeGreaterThanOrEqual(0);
  });

  it('a quarter-turned group and a part turned on its own keep their blocks', () => {
    const turnedPart = normalize({ ...defaultParams('BOX'), size: 1, parts: [part(schem({ rotate_y: 180 }), 10, 0, 0)] });
    const m1 = blocksOf(generate(turnedPart, opts));
    for (const s of [A, B, C, D]) expect(count(m1, s)).toBe(1);
    // turns that tip the shape over move its lowest layer (rotateGrid puts it back): every block still found
    for (const v of [{ rotate_z: 90 }, { rotate_x: -90 }, { rotate_z: 180, rotate_y: 90 }] as Record<string, number>[]) {
      const tipped = normalize({ ...defaultParams('BOX'), size: 1, parts: [part(schem(v), 10, 4, 0)] });
      const mt = blocksOf(generate(tipped, opts));
      for (const s of [A, B, C, D]) expect(count(mt, s)).toBe(1);
      const mm = blocksOf(generate(schem(v), opts));
      for (const s of [A, B, C, D]) expect(count(mm, s)).toBe(1);
    }
    const turnedGroup = normalize({
      ...defaultParams('BOX'), size: 1, parts: [part(schem(), 10, 0, 0, { group: 'g' })],
      groups: [{ id: 'g', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, rz: 90 }],
    });
    const m2 = blocksOf(generate(turnedGroup, opts));
    for (const s of [A, B, C, D]) expect(count(m2, s)).toBe(1);
    const pos = (s: string): number[] => [...m2.entries()].find(([, v]) => v === s)![0].split(',').map(Number);
    // turned about z: the line stands up, D (on top of A) now sits beside it
    expect(pos(A)[0]).toBe(pos(C)[0]);
    expect(Math.abs(pos(A)[1] - pos(C)[1])).toBe(2);
  });

  it('repeat copies at quarter angles keep their blocks; other angles use the palette', () => {
    const four = normalize({ ...defaultParams('BOX'), size: 1, parts: [part(schem(), 6, 0, 0, { repeat: 4 })] });
    const r4 = generate(four, opts);
    const m4 = blocksOf(r4);
    for (const s of [A, B, C, D]) expect(count(m4, s)).toBe(4);
    const three = normalize({ ...defaultParams('BOX'), size: 1, parts: [part(schem(), 6, 0, 0, { repeat: 3 })] });
    const m3 = blocksOf(generate(three, opts));
    for (const s of [A, B, C, D]) expect(count(m3, s)).toBe(1);
    expect(count(m3, null)).toBeGreaterThan(1);
  });

  it('turns that are not quarter turns and modifiers that move cells use the palette', () => {
    const r = generate(schem({ rotate_y: 45 }), opts);
    expect(Array.from(r.saved!.ids).every((v) => v === -1)).toBe(true);
    const s = generate(schem({}, { mods: [{ kind: 'stretch', on: true, v: { x: 2, y: 1, z: 1 } }] }), opts);
    expect(Array.from(s.saved!.ids).every((v) => v === -1)).toBe(true);
  });

  it('in-place and copying modifiers: the array copies and the untouched cells keep their blocks', () => {
    const res = generate(schem({}, { mods: [{ kind: 'array', on: true, v: { count: 2, dx: 0, dy: 0, dz: 3 } }] }), opts);
    const m = blocksOf(res);
    expect(at(m, 0, 0, 0)).toBe(A);
    expect(at(m, 0, 0, 3)).toBe(A);
    expect(at(m, 2, 0, 3)).toBe(C);
  });

  it('overlap order: the part that owns a cell decides (later parts win, a part without saved blocks uses the palette)', () => {
    const p = normalize({
      ...schem(),
      parts: [part(schem(), 1, 0, 0), part(schem({ schematic_blocks: 0 }), 0, 1, 0)],
    });
    const m = blocksOf(generate(p, opts));
    expect(at(m, 0, 0, 0)).toBe(A);        // main only
    expect(at(m, 1, 0, 0)).toBe(A);        // part 0 covers it: its own first block
    expect(at(m, 2, 0, 0)).toBe(B);
    expect(at(m, 3, 0, 0)).toBe(C);
    expect(at(m, 0, 1, 0)).toBe(null);     // part 1 (held) covers the main shape's gold block
    expect(at(m, 1, 1, 0)).toBe(null);
  });

  it('generateWithBoxes and path sizing carry the saved blocks too', () => {
    const w = generateWithBoxes(schem(), opts).res;
    expect(blocksOf(w).get('2,0,0')).toBe(C);
    const path = normalize({ ...schem(), sizing: 'PATH', path: Int32Array.from([12, 0, 0]) });
    const r = generate(path, opts);
    expect(r.saved).toBeDefined();
    expect(Array.from(r.saved!.ids).every((v) => v >= 0)).toBe(true);
  });
});

// ------------------------------------------------------------------------------------------------ pipeline

const blocks = JSON.parse(readFileSync(new URL('../public/blocks/blocks.json', import.meta.url), 'utf8')) as BlockInfo[];
const palette: PaletteState = { entries: [{ block: 'minecraft:stone_bricks', weight: 1 }], pattern: 'RANDOM', band: 1 };
function pipe(): Pipeline {
  const p = new Pipeline();
  p.init(blocks, { cols: 32, rows: 16 });
  p.importSchematic(exportStructureNbt(L), 'L.nbt', 'L');
  return p;
}
const full = (params: ShapeParams): GenArgs => ({ params, palette, seed: 3, mode: 'full', progressive: false });

describe('saved schematic blocks: pipeline', () => {
  it('Held builds with the palette exactly as before', () => {
    const p = pipe();
    const params = schem({ schematic_blocks: 0 });
    const grid = p.gridOf(full(params));
    const before = applyPalette(generate(params, { schematics: p.options().schematics }), { entries: palette.entries, pattern: 'RANDOM', band: 1 }, 3,
      { partBlocks: [] });
    expect(grid.palette).toEqual(before.palette);
    expect(Array.from(grid.voxels)).toEqual(Array.from(before.voxels));
  });

  it('Saved: the materials count and the exported structure use the schematic\'s blocks', () => {
    const p = pipe();
    const out = p.run(full(schem()), () => {});
    const counts = new Map(out.stats.counts!);
    expect(counts.get(A)).toBe(1);
    expect(counts.get(B)).toBe(1);
    expect(counts.get(D)).toBe(1);
    expect([...counts.keys()].some((k) => k.startsWith('minecraft:oak_stairs'))).toBe(true);
    expect(counts.has('minecraft:stone_bricks')).toBe(false);
    const { bytes } = p.export('nbt', 'x', { params: schem(), palette, seed: 3 });
    const back = importAny(bytes, 'x.nbt');
    const used = new Set<string>();
    for (const v of back.voxels) if (v !== 0) used.add(back.palette[v]);
    expect(used.has(A) && used.has(B) && used.has(D)).toBe(true);
    expect(used.has('minecraft:stone_bricks')).toBe(false);
  });

  it('turns the block states with the shape (stairs facing) and a part block override wins', () => {
    const p = pipe();
    const turned = p.gridOf(full(schem({ rotate_y: 90 })));
    const stairs = turned.palette.filter((s) => s.startsWith('minecraft:oak_stairs'));
    expect(stairs.length).toBe(1);
    expect(stairs[0]).not.toContain('facing=north');
    const over = normalize({ ...defaultParams('BOX'), size: 1, parts: [part(schem(), 4, 0, 0, { block: 'minecraft:emerald_block' })] });
    const out = p.run(full(over), () => {});
    const counts = new Map(out.stats.counts!);
    expect(counts.get('minecraft:emerald_block')).toBe(4);
    expect(counts.has(A)).toBe(false);
  });

  it('blocks missing from the catalog get a colour from their name or a neutral grey, never hidden', () => {
    const p = pipe();
    expect(p.style('somemod:frobnicator')).toEqual({ color: NEUTRAL_BLOCK });
    const guessed = p.style('somemod:mossy_cobblestone_tile');
    expect(guessed).not.toBeNull();
    expect(guessed!.color).not.toBe(NEUTRAL_BLOCK);
    expect(p.style('minecraft:air')).toBeNull();
    expect(p.style('minecraft:stone')!.tiles).toBeDefined();
  });

  it('dropping a schematic drops its saved blocks too', () => {
    const p = pipe();
    p.dropSchematic('L');
    expect(p.options().schematicBlocks!('L')).toBeUndefined();
  });
});
