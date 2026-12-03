import { describe, expect, it } from 'vitest';
import {
  LIMITS, OPEN, RoomsModel, buildJob, buildSpec, formFromPreset, newOpening, problems, roomStyles, runBuild, sanitizeForm, withOpenings, withPreset, withSharedBlocks, withSize,
} from '../src/ui/roomsState.js';

describe('rooms form', () => {
  it('every preset gives a valid form and builds a room', () => {
    for (const p of roomStyles) {
      const f = formFromPreset(p);
      expect(problems(f), p).toEqual([]);
      const r = runBuild(buildJob(f));
      expect(r.grid.voxels.length).toBeGreaterThan(0);
      expect(r.parts.length).toBeGreaterThan(0);
    }
  });

  it('size edits regenerate automatic openings but keep custom ones', () => {
    const f = formFromPreset('medieval', 13, 11, 7);
    const wide = withSize(f, { width: 25 });
    expect(wide.width).toBe(25);
    expect(problems(wide)).toEqual([]);
    const custom = withOpenings(f, [{ wall: 'south', offset: 'center', width: 3, height: 3, kind: 'door' }]);
    expect(withSize(custom, { width: 25 }).openings).toEqual(custom.openings);
    expect(withSize(custom, { width: 25 }).openingsAuto).toBe(false);
  });

  it('reports bad sizes and openings inline instead of throwing', () => {
    const f = formFromPreset('medieval');
    expect(problems({ ...f, width: 2 }).join(' ')).toMatch(/Width/);
    expect(problems({ ...f, width: LIMITS.width.max + 1 }).length).toBeGreaterThan(0);
    const bad = withOpenings(f, [{ wall: 'north', offset: 0, width: 99, height: 3, kind: 'window' }]);
    expect(problems(bad).join(' ')).toMatch(/width 99 exceeds/);
    const noWall = { ...f, wallStyles: { ...f.wallStyles, north: OPEN }, openings: [{ wall: 'north' as const, offset: 'center' as const, width: 3, height: 3, kind: 'door' as const }], openingsAuto: false };
    expect(problems(noWall).join(' ')).toMatch(/north is null/);
  });

  it('preset change keeps the size, resets the rest', () => {
    const f = withSize(formFromPreset('medieval'), { width: 21 });
    const g = withPreset(f, 'gothic');
    expect(g.preset).toBe('gothic');
    expect(g.width).toBe(21);
    expect(g.wallStyles.north).toBe(formFromPreset('gothic', 21).wallStyles.north);
  });

  it('per-wall designs: open walls become null, "same as north" copies style and seed', () => {
    let f = formFromPreset('medieval');
    f = { ...f, wallStyles: { ...f.wallStyles, north: 'CASTLE_WALL', west: OPEN }, wallSeeds: { ...f.wallSeeds, north: 77 }, openings: f.openings.filter((o) => o.wall !== 'west'), openingsAuto: false };
    const s = buildSpec(f);
    expect(s.walls.west).toBeNull();
    expect(s.walls.north?.style).toBe('CASTLE_WALL');
    const same = buildSpec({ ...f, sameAsNorth: true, openings: f.openings });
    for (const w of ['north', 'east', 'south', 'west'] as const) { expect(same.walls[w]?.style).toBe('CASTLE_WALL'); expect(same.walls[w]?.seed).toBe(77); }
  });

  it('ceiling, roof, posts and shared blocks reach the spec', () => {
    const f = formFromPreset('timber');
    const s = buildSpec({ ...f, ceilingOn: false, roofGable: true, postsOn: true, postBlock: 'minecraft:oak_log' });
    expect(s.ceiling).toBeNull();
    expect(s.roofFlat).toBe(false);
    expect(s.cornerPosts?.block).toBe('minecraft:oak_log');
    const blocks = ['minecraft:stone', 'minecraft:cobblestone', 'minecraft:stone_bricks', 'minecraft:oak_planks', 'minecraft:gold_block'];
    const shared = buildSpec(withSharedBlocks(f, blocks, null));
    expect(shared.slotBlocks).toEqual(blocks);
    expect(shared.floor.slotBlocks).toBeUndefined();
    expect(runBuild(buildJob(withSharedBlocks(f, blocks, null))).grid.voxels.length).toBeGreaterThan(0);
  });

  it('building and layout builds', () => {
    const f = formFromPreset('classical', 9, 9, 6);
    const room = runBuild(buildJob(f));
    const b = runBuild(buildJob({ ...f, build: 'building', levels: 2, stairwell: true }));
    expect(b.grid.size[1]).toBeGreaterThan(room.grid.size[1]);
    expect(b.parts.some((p) => p.name.startsWith('level1.'))).toBe(true);
    const l = runBuild(buildJob({ ...f, build: 'layout', layoutCount: 2, layoutAxis: 'x' }));
    expect(l.grid.size[0]).toBeGreaterThan(room.grid.size[0]);
    expect(buildJob({ ...f, build: 'building', levels: 1 }).kind).toBe('room');
  });

  it('newOpening fits the room', () => {
    const f = formFromPreset('medieval', 5, 5, 4);
    for (const k of ['door', 'window', 'arch'] as const) {
      const o = newOpening(f, k, 'east');
      expect(problems(withOpenings(f, [o])), k).toEqual([]);
    }
  });

  it('save / load survives junk', () => {
    const f = withSize(formFromPreset('gothic'), { height: 9 });
    expect(sanitizeForm(JSON.parse(JSON.stringify(f)))).toEqual(f);
    expect(sanitizeForm(null)).toBeNull();
    expect(sanitizeForm({ v: 2 })).toBeNull();
    const junk = sanitizeForm({ v: 1, preset: 'zzz', width: 'x', wallStyles: { north: 42 }, openings: [{ wall: 'up' }, 7], slotBlocks: [1], levels: 99 })!;
    expect(junk.preset).toBe('medieval');
    expect(junk.levels).toBe(8);
    expect(problems(junk)).toEqual([]);
  });

  it('model undo / redo and coalescing', () => {
    const m = new RoomsModel();
    const start = m.form.width;
    m.patch({ width: 15 }, 'w'); m.patch({ width: 17 }, 'w'); m.patch({ width: 19 }, 'w');
    expect(m.canUndo).toBe(true);
    m.undo();
    expect(m.form.width).toBe(start);
    expect(m.canRedo).toBe(true);
    m.redo();
    expect(m.form.width).toBe(19);
    m.patch({ height: 9 });
    m.patch({ height: 11 });
    m.undo();
    expect(m.form.height).toBe(9);
    let n = 0; m.subscribe(() => { n++; });
    m.patch({ height: 9 }); // no change: no event
    expect(n).toBe(0);
  });
});
