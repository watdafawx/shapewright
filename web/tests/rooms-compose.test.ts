import { describe, expect, it } from 'vitest';
import { composeRoom, validateSpec, wallFrame, roomGeo, wallSides } from '../src/rooms';
import type { RoomSpec } from '../src/rooms';
import { exportStructureNbt, importAny } from '../src/io';
import { at, plainSpec, solid } from './rooms-util';

const AIR = 'minecraft:air';

describe('composeRoom: dimensions and layout', () => {
  for (const wt of [1, 2, 3]) for (const [ft, ct] of [[1, 1], [2, 3]]) it(`size and origin exact (wall ${wt}, floor ${ft}, ceiling ${ct})`, () => {
    const spec = plainSpec({ wallThickness: wt, floorThickness: ft, ceilingThickness: ct });
    const { grid } = composeRoom(spec);
    expect(grid.size).toEqual([15 + 2 * wt, ft + 8 + ct, 11 + 2 * wt]);
    expect(grid.origin).toEqual([-wt, 1 - ft, -wt]);
  });
  it('open top has no ceiling rows', () => {
    const { grid } = composeRoom(plainSpec({ ceiling: null }));
    expect(grid.size).toEqual([17, 1 + 8, 13]);
    expect(solid(grid, 3, 9, 3)).toBe(false);
  });
  it('interior is air (no relief configs)', () => {
    for (const wt of [1, 2, 3]) {
      const { grid } = composeRoom(plainSpec({ wallThickness: wt }));
      for (let y = 1; y <= 8; y++) for (let z = 0; z < 11; z++) for (let x = 0; x < 15; x++)
        if (solid(grid, x, y, z)) throw new Error(`block at ${x},${y},${z}: ${at(grid, x, y, z)}`);
    }
  });
  it('relief only intrudes at the floor and ceiling edges of the interior', () => {
    const spec = plainSpec({ height: 12 });
    spec.floor = { ...spec.floor, relief: true }; spec.ceiling = { ...spec.ceiling!, style: 'RIBBED_VAULT', depthLayers: 3 };
    const { grid } = composeRoom(spec);
    for (let y = 2; y <= 12 - 3; y++) for (let z = 0; z < 11; z++) for (let x = 0; x < 15; x++) expect(at(grid, x, y, z)).toBe(AIR);
    let hang = 0, bump = 0;
    for (let z = 0; z < 11; z++) for (let x = 0; x < 15; x++) { hang += +solid(grid, x, 12, z); bump += +solid(grid, x, 1, z); }
    expect(hang).toBeGreaterThan(0); expect(bump).toBeGreaterThan(0);
  });
  it('floor and ceiling slabs are present and closed', () => {
    const spec = plainSpec({ floorThickness: 2, ceilingThickness: 2 });
    const { grid } = composeRoom(spec);
    for (let z = -1; z <= 11; z++) for (let x = -1; x <= 15; x++) {
      expect(solid(grid, x, 0, z)).toBe(true); expect(solid(grid, x, -1, z)).toBe(true);
      expect(solid(grid, x, 9, z)).toBe(true); expect(solid(grid, x, 10, z)).toBe(true);
    }
    expect(solid(grid, 0, -2, 0)).toBe(false);
    expect(solid(grid, 0, 11, 0)).toBe(false);
  });
  it('uses slot blocks: floor base under the pattern, ceiling base on top', () => {
    const spec = plainSpec();
    spec.floor = { ...spec.floor, slotBlocks: ['minecraft:red_concrete', 'minecraft:blue_concrete', 'minecraft:lime_concrete', 'minecraft:white_concrete', 'minecraft:black_concrete'] };
    const { grid } = composeRoom(spec);
    const used = new Set<string>();
    for (let z = 0; z < 11; z++) for (let x = 0; x < 15; x++) used.add(at(grid, x, 0, z));
    for (const b of used) expect(['minecraft:red_concrete', 'minecraft:blue_concrete', 'minecraft:lime_concrete', 'minecraft:white_concrete', 'minecraft:black_concrete']).toContain(b);
    expect(used.size).toBeGreaterThan(1);
    expect(at(grid, 5, 9, 5)).not.toContain('concrete');
  });
  it('theme id supplies the slot blocks', () => {
    const spec = plainSpec({ slotBlocks: undefined, themeId: 'tudor_manor' });
    const { grid } = composeRoom(spec);
    for (const b of grid.palette) if (b !== AIR) expect(['minecraft:white_terracotta', 'minecraft:dark_oak_log', 'minecraft:cobblestone', 'minecraft:stripped_spruce_log', 'minecraft:ochre_froglight']).toContain(b);
    expect(() => composeRoom(plainSpec({ slotBlocks: undefined, themeId: 'nope' }))).toThrow(RangeError);
  });
});

describe('composeRoom: walls', () => {
  it('every wall cell between floor top and ceiling is solid without openings (all thicknesses, styles)', () => {
    for (const style of ['MEDIEVAL_BAY', 'GOTHIC_ARCH', 'CLASSICAL', 'TIMBER_FRAME', 'CASTLE_WALL', 'RANDOM'] as const) for (const wt of [1, 2, 3]) for (const dl of [1, 3]) {
      const spec = plainSpec({ wallThickness: wt });
      for (const s of wallSides) spec.walls[s] = { ...spec.walls[s]!, style, depthLayers: dl };
      const { grid } = composeRoom(spec);
      const g = roomGeo(spec);
      for (const side of wallSides) {
        const fr = wallFrame(spec, g, side);
        for (let y = 1; y <= 8; y++) for (let u = 0; u < fr.len; u++) {
          let any = false;
          for (let d = 0; d < wt; d++) { const [x, z] = fr.at(u, d); any ||= solid(grid, x, y, z); }
          if (!any) throw new Error(`${style} wt${wt} dl${dl}: gap in ${side} wall at u=${u} y=${y}`);
        }
      }
    }
  });
  it('null wall leaves that side open and corners to the neighbours', () => {
    const spec = plainSpec({ wallThickness: 2 });
    spec.walls.north = null;
    const { grid, parts } = composeRoom(spec);
    for (let y = 1; y <= 8; y++) for (let x = 0; x < 15; x++) for (let z = -2; z < 0; z++) expect(solid(grid, x, y, z)).toBe(false);
    expect(parts.some(p => p.name === 'wall.north')).toBe(false);
    // east wall now reaches the open corner
    expect(solid(grid, 16, 4, -2)).toBe(true);
    expect(solid(grid, 16, 4, -1)).toBe(true);
  });
  it('wall tiling: design edges (pillars) stay at both ends of every wall', () => {
    const spec = plainSpec({ width: 24 });
    const { grid } = composeRoom(spec);
    // the first and last columns of the north wall are the same pillar column pattern
    for (let y = 1; y <= 8; y++) expect(at(grid, -1, y, -1)).toBe(at(grid, 24, y, -1));
  });
  it('wall relief protrudes outward only inside the footprint and keeps thickness exact', () => {
    const spec = plainSpec({ wallThickness: 3 });
    for (const s of wallSides) spec.walls[s] = { ...spec.walls[s]!, depthLayers: 3 };
    const { grid } = composeRoom(spec);
    expect(grid.size).toEqual([21, 10, 17]);
  });
});

describe('composeRoom: openings', () => {
  const door = { wall: 'south' as const, offset: 'center' as const, width: 3, height: 4, kind: 'door' as const };
  it('door is cut through all wall layers at the right place', () => {
    for (const wt of [1, 2, 3]) {
      const spec = plainSpec({ wallThickness: wt, openings: [door] });
      const { grid, parts } = composeRoom(spec);
      // width 15, door 3 wide -> x 6..8; south wall outer layer z = 11 + wt - 1
      for (let d = 0; d < wt; d++) {
        const z = 11 + wt - 1 - d;
        for (let x = 6; x <= 8; x++) for (let y = 1; y <= 4; y++) expect(at(grid, x, y, z)).toBe(AIR);
        for (const x of [5, 9]) for (let y = 1; y <= 4; y++) expect(solid(grid, x, y, z)).toBe(true);
        for (let x = 6; x <= 8; x++) expect(solid(grid, x, 5, z)).toBe(true);
        for (let x = 6; x <= 8; x++) expect(solid(grid, x, 0, z)).toBe(true);
      }
      const p = parts.find(q => q.name === 'opening.0.door')!;
      expect(p.bbox).toEqual({ min: [6, 1, 11], max: [8, 4, 11 + wt - 1] });
    }
  });
  it('opening offset is counted from the left as seen from outside, on every wall', () => {
    const o = (wall: 'north' | 'east' | 'south' | 'west', offset: number) => ({ wall, offset, width: 2, height: 2, kind: 'window' as const, sill: 1 });
    const spec = plainSpec({ openings: [o('north', 1), o('south', 1), o('east', 1), o('west', 1)] });
    const { grid } = composeRoom(spec);
    // north: left from outside = east -> x = 15-1-1 .. 15-1-2  => x 12,13 ; z=-1
    for (const x of [12, 13]) for (const y of [2, 3]) expect(at(grid, x, y, -1)).toBe(AIR);
    expect(solid(grid, 11, 2, -1)).toBe(true); expect(solid(grid, 14, 2, -1)).toBe(true);
    // south: left = west -> x 1,2 ; z = 11
    for (const x of [1, 2]) for (const y of [2, 3]) expect(at(grid, x, y, 11)).toBe(AIR);
    expect(solid(grid, 0, 2, 11)).toBe(true); expect(solid(grid, 3, 2, 11)).toBe(true);
    // east: left = south -> z = 11-1-1 .. -> 9, 8 ; x = 15
    for (const z of [8, 9]) for (const y of [2, 3]) expect(at(grid, 15, y, z)).toBe(AIR);
    expect(solid(grid, 15, 2, 10)).toBe(true); expect(solid(grid, 15, 2, 7)).toBe(true);
    // west: left = north -> z 1,2 ; x = -1
    for (const z of [1, 2]) for (const y of [2, 3]) expect(at(grid, -1, y, z)).toBe(AIR);
    expect(solid(grid, -1, 2, 0)).toBe(true); expect(solid(grid, -1, 2, 3)).toBe(true);
  });
  it('window default sill is 2, frame ring and glass fill', () => {
    const spec = plainSpec({ wallThickness: 3, openings: [{ wall: 'north', offset: 4, width: 3, height: 2, kind: 'window', frame: 'minecraft:gold_block', glass: 'minecraft:glass' }] });
    const { grid } = composeRoom(spec);
    // north: left from outside = east; interior x range of hole = 15-1-4 .. 15-1-6 => 8..10 ; wall z -3..-1 (outer layer z=-3)
    for (let x = 8; x <= 10; x++) {
      expect(at(grid, x, 3, -3)).toBe(AIR); expect(at(grid, x, 3, -1)).toBe(AIR);
      expect(at(grid, x, 3, -2)).toBe('minecraft:glass'); expect(at(grid, x, 4, -2)).toBe('minecraft:glass');
      expect(at(grid, x, 2, -3)).toBe('minecraft:gold_block'); expect(at(grid, x, 5, -1)).toBe('minecraft:gold_block');
    }
    expect(at(grid, 7, 3, -3)).toBe('minecraft:gold_block');
    expect(at(grid, 11, 4, -1)).toBe('minecraft:gold_block');
    expect(at(grid, 9, 1, -3)).not.toBe(AIR); // wall below the sill stays
  });
  it('arch rounds the top corners', () => {
    const spec = plainSpec({ height: 10, openings: [{ wall: 'south', offset: 'center', width: 5, height: 6, kind: 'arch' }] });
    const { grid } = composeRoom(spec);
    const z = 11;
    for (let y = 1; y <= 3; y++) for (let x = 5; x <= 9; x++) expect(solid(grid, x, y, z)).toBe(false);
    expect(solid(grid, 5, 6, z)).toBe(true); expect(solid(grid, 9, 6, z)).toBe(true);
    expect(solid(grid, 7, 6, z)).toBe(false);
  });
  it('door cut leaves a walkable, closed doorway: floor row stays, lintel stays', () => {
    const spec = plainSpec({ openings: [door] });
    const { grid } = composeRoom(spec);
    expect(solid(grid, 7, 0, 11)).toBe(true);
    expect(solid(grid, 7, 5, 11)).toBe(true);
  });
  it('validateSpec reports bad specs and composeRoom throws RangeError', () => {
    expect(validateSpec(plainSpec())).toEqual([]);
    expect(validateSpec(plainSpec({ width: 2 })).length).toBeGreaterThan(0);
    expect(validateSpec(plainSpec({ wallThickness: 4 })).length).toBeGreaterThan(0);
    const bad = plainSpec({ openings: [{ wall: 'south', offset: 14, width: 3, height: 3, kind: 'door' }] });
    expect(validateSpec(bad)[0]).toMatch(/outside wall span/);
    expect(() => composeRoom(bad)).toThrow(RangeError);
    expect(validateSpec(plainSpec({ openings: [{ wall: 'south', offset: 0, width: 3, height: 9, kind: 'door' }] }))[0]).toMatch(/exceeds room height/);
    const nul = plainSpec(); nul.walls.south = null; nul.openings = [{ wall: 'south', offset: 0, width: 2, height: 2, kind: 'door' }];
    expect(validateSpec(nul)[0]).toMatch(/is null/);
  });
});

describe('composeRoom: extras', () => {
  it('corner posts, base trim and cornice', () => {
    const spec = plainSpec({ wallThickness: 2, cornerPosts: { block: 'minecraft:oak_log', height: 5 }, baseTrim: { block: 'minecraft:cobblestone' }, cornice: { block: 'minecraft:quartz_block' } });
    const { grid, parts } = composeRoom(spec);
    for (const [x, z] of [[-2, -2], [-1, -1], [15, 11], [16, 12], [-2, 12], [16, -1]]) for (let y = 0; y <= 5; y++) expect(at(grid, x, y, z)).toBe('minecraft:oak_log');
    expect(solid(grid, -1, 6, -1)).toBe(true);
    expect(at(grid, -1, 6, -1)).not.toBe('minecraft:oak_log');
    expect(parts.some(p => p.name === 'cornerPosts')).toBe(true);
    // trim on both faces of the north wall away from the corners
    expect(at(grid, 7, 1, -2)).toBe('minecraft:cobblestone'); expect(at(grid, 7, 1, -1)).toBe('minecraft:cobblestone');
    // cornice: outer face on the wall top row, inner face just under the ceiling
    expect(at(grid, 7, 9, -2)).toBe('minecraft:quartz_block'); expect(at(grid, 7, 8, -1)).toBe('minecraft:quartz_block');
  });
  it('gable roof adds rows and stairs, flat roof does not', () => {
    const flat = composeRoom(plainSpec());
    const gabled = composeRoom(plainSpec({ roofFlat: false, roof: { block: 'minecraft:bricks', stairs: 'minecraft:brick_stairs' } }));
    const rows = Math.ceil(Math.min(17, 13) / 2);
    expect(gabled.grid.size[1]).toBe(flat.grid.size[1] + rows);
    expect(gabled.grid.palette.some(p => p.startsWith('minecraft:brick_stairs['))).toBe(true);
    expect(gabled.parts.some(p => p.name === 'roof')).toBe(true);
    // ridge: single block layer at the top, ridge along x (longer side)
    const top = gabled.grid.origin[1] + gabled.grid.size[1] - 1;
    expect(at(gabled.grid, 5, top, 5)).toBe('minecraft:bricks');
  });
  it('parts cover floor, walls, ceiling, interior', () => {
    const { parts } = composeRoom(plainSpec());
    const names = parts.map(p => p.name);
    for (const n of ['floor', 'ceiling', 'wall.north', 'wall.east', 'wall.south', 'wall.west', 'interior']) expect(names).toContain(n);
    expect(parts.find(p => p.name === 'interior')!.bbox).toEqual({ min: [0, 1, 0], max: [14, 8, 10] });
    expect(parts.find(p => p.name === 'wall.north')!.bbox).toEqual({ min: [-1, 0, -1], max: [15, 9, -1] });
  });
  it('NBT export / import round trip', () => {
    const spec = plainSpec({ wallThickness: 2, openings: [{ wall: 'south', offset: 'center', width: 3, height: 4, kind: 'arch', frame: 'minecraft:stone_bricks' }] });
    spec.ceiling = { ...spec.ceiling!, style: 'RIBBED_VAULT', depthLayers: 3 };
    const { grid } = composeRoom(spec);
    const back = importAny(exportStructureNbt(grid), 'room.nbt');
    expect(back.size).toEqual(grid.size);
    expect(back.origin).toEqual(grid.origin);
    expect(Array.from(back.voxels, v => back.palette[v])).toEqual(Array.from(grid.voxels, v => grid.palette[v]));
  });
  it('is deterministic', () => {
    const a = composeRoom(plainSpec()).grid, b = composeRoom(plainSpec()).grid;
    expect(a.palette).toEqual(b.palette); expect(a.voxels).toEqual(b.voxels);
  });
  it('large room 64x64x32 composes in under 500 ms', () => {
    composeRoom(plainSpec()); // warm the JIT like a worker would be
    const spec = plainSpec({ width: 64, depth: 64, height: 32, wallThickness: 2 });
    spec.floor = { ...spec.floor, width: 64, depth: 64 }; spec.ceiling = { ...spec.ceiling!, width: 64, depth: 64 };
    spec.openings = [{ wall: 'south', offset: 'center', width: 5, height: 8, kind: 'arch', frame: 'minecraft:stone_bricks' }];
    const t = performance.now();
    const { grid } = composeRoom(spec);
    const ms = performance.now() - t;
    expect(grid.size).toEqual([68, 34, 68]);
    expect(ms).toBeLessThan(500);
  });
});
export type { RoomSpec };
