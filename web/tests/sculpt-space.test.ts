// Sculpt editing space (src/ui/sculptSpace.ts): where a sculpt's own cells land in the view, how a pick in the view maps back to its cells,
// and the "Edit source sculpt" fallback for placements that are more than a shift. Every mapping claim is checked against generate().

import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { Grid } from '../src/gen/grid';
import { allFaces, dirOf, DIRS, extrude } from '../src/gen/sculpt';
import { SCULPT, cubeSculpt, decodeSculpt, encodeSculpt } from '../src/gen/sculptCode';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import { buildMesh } from '../src/render/mesh';
import { raycastVoxels } from '../src/render/pick';
import { MAIN_SEL } from '../src/ui/gizmoLogic';
import { SCULPT_CARD_ROWS } from '../src/ui/sculptCard';
import { SOURCE_PLACE, localAxis, localCell, localFace, localPoint, localVec, moveLocal, moveView, pickGrid, scaleAxesIn, shiftPlace, sculptSpace, sourceBuffers, worldAxis, worldBox, worldCell, worldFaces, worldPoint, worldVec, type Placement } from '../src/ui/sculptSpace';

/** an L: 4 x 2 x 3 slab with a 2 x 2 x 3 tower on its left end. Not symmetric under any turn, so a wrong mapping shows. */
function lShape(): Grid {
  const g = new Grid(-2, 0, -1, 4, 4, 3);
  for (let x = -2; x < 2; x++) for (let y = 0; y < 2; y++) for (let z = -1; z < 2; z++) g.set(x, y, z, 1);
  for (let x = -2; x < 0; x++) for (let y = 2; y < 4; y++) for (let z = -1; z < 2; z++) g.set(x, y, z, 1);
  return g;
}
const L_CODE = encodeSculpt(lShape());

const sculpt = (code = L_CODE, values: Record<string, number> = {}): ShapeParams => normalize({ ...defaultParams(SCULPT), sculpt: code, values: { ...defaultParams(SCULPT).values, ...values } });
const partOf = (shape: ShapeParams, extra: Partial<Part> = {}): Part => ({ shape, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '', ...extra });
const groupOf = (extra: Partial<Group> = {}): Group => ({ id: 'g1', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...extra });
/** a build with a small BOX main shape far from the part, and one sculpt part (index 0) */
function build(part: Partial<Part> = {}, group: Partial<Group> | null = null, shape: ShapeParams = sculpt()): ShapeParams {
  const p = defaultParams('BOX');
  p.size = 2;
  p.parts = [partOf(shape, { ...part, ...(group ? { group: 'g1' } : {}) })];
  if (group) p.groups = [groupOf(group)];
  return normalize(p);
}

/** x,y,z keys of the cells that came from `label` in the generated build */
function worldCells(p: ShapeParams, label: number): Set<string> {
  const r = generate(p), out = new Set<string>();
  for (let i = 0; i < r.labels.length; i++) if (r.labels[i] === label) out.add(`${r.cells[i * 3]},${r.cells[i * 3 + 1]},${r.cells[i * 3 + 2]}`);
  return out;
}
function localCells(g: Grid, off: readonly number[] = [0, 0, 0]): Set<string> {
  const out = new Set<string>();
  for (let j = 0; j < g.sy; j++) for (let k = 0; k < g.sz; k++) for (let i = 0; i < g.sx; i++) if (g.d[(j * g.sz + k) * g.sx + i] !== 0) out.add(`${g.x0 + i + off[0]},${g.y0 + j + off[1]},${g.z0 + k + off[2]}`);
  return out;
}
/** the cells of `g` placed in the view by `pl` */
function placedCells(g: Grid, pl: Placement): Set<string> {
  const out = new Set<string>();
  for (let j = 0; j < g.sy; j++) for (let k = 0; k < g.sz; k++) for (let i = 0; i < g.sx; i++) if (g.d[(j * g.sz + k) * g.sx + i] !== 0) out.add(worldCell(pl, [g.x0 + i, g.y0 + j, g.z0 + k]).join(','));
  return out;
}
const placeOf = (sp: ReturnType<typeof sculptSpace>): Placement => { if (sp.mode !== 'world') throw new Error(`world expected, got ${sp.mode}`); return sp.place; };
const same = (a: Set<string>, b: Set<string>): boolean => a.size === b.size && [...a].every((k) => b.has(k));

describe('sculptSpace: a plain shift is edited in place and the offset is exact', () => {
  it('main sculpt: anchor offsets only shift', () => {
    const p = sculpt(L_CODE, { anchor_x: 3, anchor_y: -2, anchor_z: 5 });
    const sp = sculptSpace(p, MAIN_SEL);
    expect(sp).toEqual({ mode: 'world', place: shiftPlace([-3, 2, -5]) });
    expect(same(worldCells(p, -1), localCells(lShape(), [-3, 2, -5]))).toBe(true);
  });

  it('part with its own offset', () => {
    const p = build({ x: 6, y: 2, z: -4 });
    const sp = sculptSpace(p, 0);
    expect(sp).toEqual({ mode: 'world', place: shiftPlace([6, 2, -4]) });
    expect(same(worldCells(p, 0), localCells(lShape(), [6, 2, -4]))).toBe(true);
  });

  it('part in a translated (not turned) group: the group offset counts too', () => {
    const p = build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7 });
    const sp = sculptSpace(p, 0);
    expect(sp).toEqual({ mode: 'world', place: shiftPlace([15, 3, 3]) });
    expect(same(worldCells(p, 0), localCells(lShape(), [15, 3, 3]))).toBe(true);
  });

  it('a group with an anchor-0 main shape offset adds the anchor shift', () => {
    const base = build({ x: 5 }, { x: 10 });
    base.values.anchor_x = 2;
    const sp = sculptSpace(base, 0);
    expect(sp).toEqual({ mode: 'world', place: shiftPlace([13, 0, 0]) });
    expect(same(worldCells(base, 0), localCells(lShape(), [13, 0, 0]))).toBe(true);
  });
});

describe('sculptSpace: translated then rotated group is placed exactly', () => {
  const rotated = (ry: number): ShapeParams => build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7, ry });

  it('is world mode: the turn about the group pivot is part of the map', () => {
    const p = rotated(90);
    const pl = placeOf(sculptSpace(p, 0));
    expect(same(worldCells(p, 0), placedCells(lShape(), pl))).toBe(true);
  });

  it('the plain part + group offset really is wrong there: world cells are not the shifted sculpt', () => {
    const p = rotated(90);
    expect(same(worldCells(p, 0), localCells(lShape(), [15, 3, 3]))).toBe(false);
    // ...yet the build still holds the whole sculpt (a quarter turn is exact): same number of cells
    expect(worldCells(p, 0).size).toBe(lShape().count());
  });

  it('a pure x offset change of the group moves every cell by exactly that much, and the map with it', () => {
    const a = worldCells(rotated(90), 0);
    const p2 = rotated(90);
    p2.groups![0].x += 4;
    const b = worldCells(p2, 0);
    const shifted = new Set([...a].map((k) => { const [x, y, z] = k.split(',').map(Number); return `${x + 4},${y},${z}`; }));
    expect(same(b, shifted)).toBe(true);
    expect(same(b, placedCells(lShape(), placeOf(sculptSpace(normalize(p2), 0))))).toBe(true);
  });

  it('an angle that is not a quarter turn stays a labelled source fallback', () => {
    const sp = sculptSpace(rotated(45), 0);
    expect(sp.mode).toBe('source');
    expect((sp as { reason: string }).reason).toBe('Its group is turned by an angle that is not a quarter turn (90, 180, 270)');
  });
});

describe('sculptSpace: every placement that is more than a shift falls back to the source sculpt', () => {
  const reasonOf = (p: ShapeParams, sel = 0): string => {
    const sp = sculptSpace(p, sel);
    expect(sp.mode).toBe('source');
    return (sp as { reason: string }).reason;
  };

  it('a turn that is not a quarter turn: part, main shape', () => {
    const why = (w: string): string => `${w} is turned by an angle that is not a quarter turn (90, 180, 270)`;
    expect(reasonOf(build({}, null, sculpt(L_CODE, { rotate_y: 45 })))).toBe(why('The part'));
    const m = build();
    m.values.rotate_x = 45;
    expect(reasonOf(m)).toBe(why('The main shape'));
    const main = sculpt(L_CODE, { rotate_z: 30 });
    expect(reasonOf(main, MAIN_SEL)).toBe(why('The main shape'));
  });

  it('quarter turns and every anchor mode are placed exactly, not a fallback', () => {
    const p = build({ x: 4 }, null, sculpt(L_CODE, { rotate_y: 90 }));
    expect(same(worldCells(p, 0), localCells(lShape(), [4, 0, 0]))).toBe(false); // a plain shift would be wrong...
    expect(same(worldCells(p, 0), placedCells(lShape(), placeOf(sculptSpace(p, 0))))).toBe(true); // ...the map is exact
    for (const mode of [1, 2, 3]) {
      const q = sculpt(L_CODE, { anchor: mode, rotate_z: 90, anchor_y: 2 });
      expect(same(worldCells(q, -1), placedCells(lShape(), placeOf(sculptSpace(q, MAIN_SEL))))).toBe(true);
    }
  });

  it('an imported schematic in a build that needs the generator is a labelled fallback', () => {
    const p = build();
    p.parts.push(partOf(normalize({ ...defaultParams('SCHEMATIC'), schematic: 'house' }), { x: 9 }));
    p.values.rotate_y = 90;
    const sp = sculptSpace(normalize(p), 0);
    expect(sp.mode).toBe('source');
    expect((sp as { reason: string }).reason).toMatch(/imported schematic/);
    p.values.rotate_y = 0; // a plain shift needs no bounds: still in place
    expect(sculptSpace(normalize(p), 0).mode).toBe('world');
  });

  it('Path sizing', () => {
    const p = sculpt();
    p.sizing = 'PATH';
    p.path = new Int32Array([10, 0, 0]);
    expect(reasonOf(p, MAIN_SEL)).toBe('Path sizing repeats the shape along a curve');
  });

  it('repeat, mirror, modifiers, hidden, subtract', () => {
    expect(reasonOf(build({ repeat: 3 }))).toBe('The part repeats around the main shape');
    expect(reasonOf(build({}, null, { ...sculpt(), mirror: { x: 4 } }))).toBe('It is mirrored');
    expect(reasonOf(build({}, null, { ...sculpt(), mods: [{ kind: 'stretch', on: true, v: { x: 2, y: 1, z: 1 } }] }))).toBe('Modifiers reshape it');
    expect(reasonOf(build({}, null, { ...sculpt(), hidden: true }))).toBe('It is hidden');
    expect(reasonOf(build({ operation: 'SUBTRACT' }))).toBe('It carves out of the build instead of adding to it');
  });

  it('an off modifier does not matter', () => {
    const p = build({}, null, { ...sculpt(), mods: [{ kind: 'stretch', on: false, v: { x: 2, y: 1, z: 1 } }] });
    expect(sculptSpace(p, 0).mode).toBe('world');
  });

  it('group with modifiers, a mirror, a repeat, hidden', () => {
    expect(reasonOf(build({}, { mods: [{ kind: 'hollow', on: true, v: { thickness: 1 } }] }))).toBe('Its group has modifiers');
    expect(reasonOf(build({}, { mirror: { x: 0 } }))).toBe('Its group is mirrored');
    expect(reasonOf(build({}, { repeat: 3 }))).toBe('Its group repeats');
    expect(reasonOf(build({}, { hidden: true }))).toBe('It is hidden');
  });

  it('nothing to edit: instance, other shape type, bad selection', () => {
    const inst = build();
    inst.parts.push(partOf(sculpt(), { instanceOf: 'a' }));
    expect(sculptSpace(inst, 1).mode).toBe('none');
    expect(sculptSpace(defaultParams('BOX'), MAIN_SEL).mode).toBe('none');
    expect(sculptSpace(build(), 5).mode).toBe('none');
    expect(sculptSpace(build(), -1).mode).toBe('none');
  });
});

/** a PickInfo for the first world voxel of `label` that a ray from `from` hits going along `dir` (through the real mesh ray cast) */
function pickWorld(p: ShapeParams, from: number[], dir: number[]): { x: number; y: number; z: number; nx: number; ny: number; nz: number; label: number | null } | null {
  const r = generate(p);
  const m = buildMesh(r.cells, r.labels);
  const h = raycastVoxels(m, from[0], from[1], from[2], dir[0], dir[1], dir[2]);
  return h ? { x: h.x, y: h.y, z: h.z, nx: h.nx, ny: h.ny, nz: h.nz, label: h.id - 2 } : null;
}

describe('picking and editing a face where it stands', () => {
  it('a click on the top of the sculpt in a translated group extrudes exactly that face', () => {
    const p = build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7 });
    const pl = placeOf(sculptSpace(p, 0));
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    // straight down onto the top of the tower (local x -2..-1): world x = -2 + 15 = 13
    const pick = pickWorld(p, [13.5, 40, 3.5], [0, -1, 0])!;
    expect(pick.label).toBe(0);
    expect([pick.ny]).toEqual([1]);
    const face = localFace(g, pl, 0, pick)!;
    expect(face).not.toBeNull();
    expect(face.slice(0, 3)).toEqual([-2, 3, 0]); // the tower's top layer, in the sculpt's own cells
    expect(face[3]).toBe(2); // +y
    const r = extrude(g, Int32Array.of(...face), 3)!;
    const edited = structuredClone(p);
    edited.parts[0].shape.sculpt = encodeSculpt(r.grid);
    // the build holds the edited sculpt at the same place
    expect(same(worldCells(normalize(edited), 0), placedCells(r.grid, placeOf(sculptSpace(normalize(edited), 0))))).toBe(true);
    expect(worldCells(normalize(edited), 0).size).toBe(g.count() + 3);
  });

  it('with the old mapping (part offset only) the same click misses the sculpt: no face', () => {
    const p = build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7 });
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    const pick = pickWorld(p, [13.5, 40, 3.5], [0, -1, 0])!;
    expect(localFace(g, shiftPlace([5, 2, -4]), 0, pick)).toBeNull();
  });

  it('a pick of another object, or of a cell the sculpt does not have, is not a face of it', () => {
    const p = build({ x: 5 }, null);
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    const at5 = shiftPlace([5, 0, 0]);
    expect(localFace(g, at5, 0, { x: 5 - 2, y: 3, z: 0, nx: 0, ny: 1, nz: 0, label: -1 })).toBeNull();
    expect(localFace(g, at5, 0, { x: 60, y: 3, z: 0, nx: 0, ny: 1, nz: 0, label: 0 })).toBeNull();
    expect(localFace(g, at5, 0, { x: 3, y: 3, z: 0, nx: 0, ny: 0, nz: 0, label: 0 })).toBeNull();
    expect(localFace(g, at5, 0, { x: 3, y: 3, z: 0, nx: 0, ny: 1, nz: 0, label: null })).not.toBeNull();
  });
});

/**
 * Every exposed face of the sculpt, clicked through the real mesh ray cast (a ray from just outside the face, straight at it):
 * the pick must map back to exactly that face, and the overlay face (worldFaces) must be the voxel face that was hit.
 */
function expectEveryFacePicks(p: ShapeParams, sel: number): void {
  let clicked = 0;
  const label = sel === MAIN_SEL ? -1 : sel;
  const shape = sel === MAIN_SEL ? p : p.parts[sel].shape;
  const g = decodeSculpt(shape.sculpt);
  const sp = sculptSpace(p, sel);
  const pl = placeOf(sp);
  const r = generate(p);
  const m = buildMesh(r.cells, r.labels);
  const own = worldCells(p, label);
  const faces = allFaces(g);
  expect(faces.length).toBeGreaterThan(0);
  const overlay = worldFaces(pl, faces);
  for (let i = 0; i < faces.length; i += 4) {
    // the face on the view side: the cell, its normal, and that same face from the overlay mapping
    const q = worldCell(pl, [faces[i], faces[i + 1], faces[i + 2]]);
    const n = worldVec(pl, DIRS[faces[i + 3]]);
    expect([overlay[i], overlay[i + 1], overlay[i + 2]]).toEqual(q);
    expect(overlay[i + 3]).toBe(dirOf(n[0], n[1], n[2]));
    expect(own.has(q.join(','))).toBe(true);
    expect(own.has([q[0] + n[0], q[1] + n[1], q[2] + n[2]].join(','))).toBe(false); // exposed in the view, same as in the sculpt
    // from a quarter block outside the face, straight at it
    const from = [q[0] + 0.5 + n[0] * 1.25, q[1] + 0.5 + n[1] * 1.25, q[2] + 0.5 + n[2] * 1.25];
    const h = raycastVoxels(m, from[0], from[1], from[2], -n[0], -n[1], -n[2]);
    if (!h || h.id - 2 !== label) continue; // another part's cells cover the face: nothing to click there
    clicked++;
    expect([h.x, h.y, h.z, h.nx, h.ny, h.nz]).toEqual([q[0], q[1], q[2], n[0], n[1], n[2]]);
    const f = localFace(g, pl, label, { x: h.x, y: h.y, z: h.z, nx: h.nx, ny: h.ny, nz: h.nz, label: h.id - 2 });
    expect(f).toEqual([faces[i], faces[i + 1], faces[i + 2], faces[i + 3]]);
  }
  expect(clicked).toBe(faces.length / 4); // no face went unchecked: all of them are clickable in these builds
}

describe('picking a face of a turned, anchored or rotated-group sculpt, where it stands', () => {
  const rotatedGroup = (g: Partial<Group>, part: Partial<Part> = { x: 5, y: 2, z: -4 }, shape: ShapeParams = sculpt(), main: Record<string, number> = {}): ShapeParams => {
    const p = build(part, { x: 10, y: 1, z: 7, ...g }, shape);
    Object.assign(p.values, main);
    return normalize(p);
  };

  it('part turned on its own (every quarter turn) with an offset', () => {
    for (const ry of [90, 180, 270]) expectEveryFacePicks(build({ x: 14, y: 1, z: -3 }, null, sculpt(L_CODE, { rotate_y: ry })), 0);
    expectEveryFacePicks(build({ x: 14, y: 1, z: -3 }, null, sculpt(L_CODE, { rotate_x: 90, rotate_z: 180 })), 0);
  });

  it('translated + rotated group, every axis and pivot anchor', () => {
    for (const anchor of [0, 1, 2, 3] as const) for (const [rx, ry, rz] of [[0, 90, 0], [0, 270, 0], [90, 0, 0], [0, 0, 180], [90, 90, 0]]) {
      expectEveryFacePicks(rotatedGroup({ rx, ry, rz, pivot: { anchor, x: 0, y: 1, z: -1 } }), 0);
    }
  });

  it('the part inside a rotated group is itself turned too', () => {
    expectEveryFacePicks(rotatedGroup({ ry: 90 }, { x: 5, y: 2, z: -4 }, sculpt(L_CODE, { rotate_x: 90 })), 0);
  });

  it('a turned main shape with an anchor, over a rotated group', () => {
    for (const anchor of [0, 1, 2, 3]) {
      expectEveryFacePicks(rotatedGroup({ ry: 90, x: 3 }, { x: 5 }, sculpt(), { rotate_y: 90, rotate_z: 90, anchor, anchor_x: 2, anchor_y: -1 }), 0);
    }
  });

  it('main sculpt: turned, anchored (each mode)', () => {
    for (const anchor of [0, 1, 2, 3]) expectEveryFacePicks(sculpt(L_CODE, { rotate_y: 90, rotate_x: 270, anchor, anchor_z: 4 }), MAIN_SEL);
  });

  it('a rotated group edit: the picked face is the one that grew, the whole map is rebuilt for the new bounds', () => {
    const p = rotatedGroup({ ry: 90, rx: 90 }, { x: 5, y: 2, z: -4 }, sculpt(), { anchor: 1 });
    const before = placeOf(sculptSpace(p, 0));
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    const r = generate(p);
    const m = buildMesh(r.cells, r.labels);
    // click the face straight from above the highest cell of the sculpt, wherever the turn put it
    const own = [...worldCells(p, 0)].map((k) => k.split(',').map(Number)).sort((a, b) => b[1] - a[1] || a[0] - b[0] || a[2] - b[2]);
    const top = own[0];
    const h = raycastVoxels(m, top[0] + 0.5, top[1] + 30, top[2] + 0.5, 0, -1, 0)!;
    expect(h.id - 2).toBe(0);
    const face = localFace(g, before, 0, { x: h.x, y: h.y, z: h.z, nx: h.nx, ny: h.ny, nz: h.nz, label: 0 })!;
    expect(face).not.toBeNull();
    const out = extrude(g, Int32Array.of(...face), 2)!;
    const edited = structuredClone(p);
    edited.parts[0].shape.sculpt = encodeSculpt(out.grid);
    const en = normalize(edited);
    const after = placeOf(sculptSpace(en, 0));
    // the extruded layer sits above the old top (the pick's normal is +y in the view, kept by the new map), and the whole sculpt matches the new map
    expect(worldVec(after, DIRS[face[3]])).toEqual([0, 1, 0]);
    expect(same(worldCells(en, 0), placedCells(out.grid, after))).toBe(true);
    expect(worldCells(en, 0).size).toBe(g.count() + 2);
    const topAfter = Math.max(...[...worldCells(en, 0)].map((k) => Number(k.split(',')[1])));
    expect(topAfter).toBeGreaterThan(top[1]);
    // the old map would now be wrong for the same sculpt when the bounds moved the pivot or the anchor
    expect(JSON.stringify(after.t) === JSON.stringify(before.t) || !same(worldCells(en, 0), placedCells(out.grid, before))).toBe(true);
  });
});

describe('Edit source sculpt keeps the design', () => {
  const design = (p: ShapeParams): string => JSON.stringify(p, (k, v) => (k === 'sculpt' ? undefined : v instanceof Int32Array ? Array.from(v) : v));

  it('a face of the source sculpt under a translated group turned by 45 degrees: extrude it, nothing else changes', () => {
    const p = build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7, ry: 45 });
    const sp = sculptSpace(p, 0);
    expect(sp.mode).toBe('source');
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    // camera 30 blocks above the tower, looking straight down: the source sculpt is picked in its own coordinates
    const hit = pickGrid(g, [-1.5, 30, 0.5], [0, -1, 0])!;
    expect([hit.x, hit.y, hit.z]).toEqual([-2, 3, 0]);
    expect([hit.nx, hit.ny, hit.nz]).toEqual([0, 1, 0]);
    const face = localFace(g, SOURCE_PLACE, 0, { ...hit, label: 0 })!;
    const r = extrude(g, Int32Array.of(...face), 2)!;
    const edited = structuredClone(p);
    edited.parts[0].shape.sculpt = encodeSculpt(r.grid);
    expect(design(edited)).toBe(design(p)); // turn, offsets and group untouched
    expect(edited.groups![0].ry).toBe(45);
    expect(edited.groups![0].x).toBe(10);
    expect(sculptSpace(normalize(edited), 0).mode).toBe('source');
  });

  it('a main sculpt turned by 45 degrees with an anchor is edited at its source and keeps its turn and anchor', () => {
    const p = sculpt(L_CODE, { rotate_y: 45, anchor: 1, anchor_x: 2 });
    expect(sculptSpace(p, MAIN_SEL).mode).toBe('source');
    const g = decodeSculpt(p.sculpt);
    const hit = pickGrid(g, [0.5, 0.5, -30], [0, 0, 1])!;
    expect(hit.nz).toBe(-1);
    const r = extrude(g, Int32Array.of(hit.x, hit.y, hit.z, 5), 1)!;
    const edited = { ...p, sculpt: encodeSculpt(r.grid) };
    expect(edited.values.rotate_y).toBe(45);
    expect(edited.values.anchor).toBe(1);
  });

  it('Path sizing: the source sculpt is edited, the path stays', () => {
    const p = sculpt();
    p.sizing = 'PATH';
    p.path = new Int32Array([12, 0, 0]);
    expect(sculptSpace(p, MAIN_SEL).mode).toBe('source');
    const g = decodeSculpt(p.sculpt);
    const r = extrude(g, Int32Array.of(0, 3, 0, 2), 1)!;
    const edited = { ...p, sculpt: encodeSculpt(r.grid) };
    expect(Array.from(edited.path)).toEqual([12, 0, 0]);
    expect(edited.sizing).toBe('PATH');
  });
});

describe('pickGrid (the source sculpt as the pick target)', () => {
  const cube = decodeSculpt(cubeSculpt(4)); // x -2..1, y 0..3, z -2..1

  it('hits each face from outside, with the entry normal', () => {
    const cases: [number[], number[], number[], number[]][] = [
      [[20, 1.5, 0.5], [-1, 0, 0], [1, 1, 0], [1, 0, 0]],
      [[-20, 1.5, 0.5], [1, 0, 0], [-2, 1, 0], [-1, 0, 0]],
      [[0.5, 20, 0.5], [0, -1, 0], [0, 3, 0], [0, 1, 0]],
      [[0.5, -20, 0.5], [0, 1, 0], [0, 0, 0], [0, -1, 0]],
      [[0.5, 1.5, 20], [0, 0, -1], [0, 1, 1], [0, 0, 1]],
      [[0.5, 1.5, -20], [0, 0, 1], [0, 1, -2], [0, 0, -1]],
    ];
    for (const [o, d, cell, n] of cases) {
      const h = pickGrid(cube, o, d)!;
      expect([h.x, h.y, h.z]).toEqual(cell);
      expect([h.nx, h.ny, h.nz]).toEqual(n);
    }
  });

  it('reports the distance and misses outside the box', () => {
    expect(pickGrid(cube, [20, 1.5, 0.5], [-1, 0, 0])!.t).toBeCloseTo(18);
    expect(pickGrid(cube, [20, 1.5, 0.5], [1, 0, 0])).toBeNull();
    expect(pickGrid(cube, [20, 50, 0.5], [-1, 0, 0])).toBeNull();
    expect(pickGrid(Grid.empty(), [0, 0, 0], [1, 0, 0])).toBeNull();
  });

  it('a diagonal ray finds the near corner cell', () => {
    const h = pickGrid(cube, [10, 12, 10], [-1, -1, -1].map((v) => v / Math.sqrt(3)))!;
    expect(h).not.toBeNull();
    expect(h.nx + h.ny + h.nz).toBe(1);
  });

  it('a ray going through a hollow looks at the inner wall and skips its own start cell', () => {
    const shell = new Grid(0, 0, 0, 5, 5, 5);
    for (let x = 0; x < 5; x++) for (let y = 0; y < 5; y++) for (let z = 0; z < 5; z++) if (x === 0 || y === 0 || z === 0 || x === 4 || y === 4 || z === 4) shell.set(x, y, z, 1);
    const h = pickGrid(shell, [2.5, 2.5, 2.5], [1, 0, 0])!;
    expect([h.x, h.y, h.z]).toEqual([4, 2, 2]);
    expect(h.nx).toBe(-1);
  });

  it('skips holes: the ray passes through empty cells to the next filled one', () => {
    const g = new Grid(0, 0, 0, 6, 1, 1);
    g.set(1, 0, 0, 1); g.set(4, 0, 0, 1);
    const h = pickGrid(g, [-5, 0.5, 0.5], [1, 0, 0])!;
    expect(h.x).toBe(1);
    const g2 = new Grid(0, 0, 0, 6, 1, 1);
    g2.set(4, 0, 0, 1);
    expect(pickGrid(g2, [-5, 0.5, 0.5], [1, 0, 0])!.x).toBe(4);
  });
});

describe('sourceBuffers', () => {
  it('one quad per exposed face, inside the grid bounds', () => {
    const g = lShape();
    const b = sourceBuffers(g);
    expect(b.faces).toBe(allFaces(g).length / 4);
    expect(b.positions.length).toBe(b.faces * 18);
    expect(b.colors.length).toBe(b.positions.length);
    for (let i = 0; i < b.positions.length; i += 3) {
      expect(b.positions[i]).toBeGreaterThanOrEqual(-2); expect(b.positions[i]).toBeLessThanOrEqual(2);
      expect(b.positions[i + 1]).toBeGreaterThanOrEqual(0); expect(b.positions[i + 1]).toBeLessThanOrEqual(4);
    }
  });
  it('empty grid, no faces', () => { expect(sourceBuffers(Grid.empty()).faces).toBe(0); });
});

describe('Scale selection naming', () => {
  it('the toolbar button, the modal label and the tips card say Scale selection', () => {
    const src = readFileSync(new URL('../src/ui/sculptEdit.ts', import.meta.url), 'utf8');
    expect(src).toContain("tb('Scale selection', 'Scale selection (S)");
    expect(src).toContain("scale: 'Scale selection'");
    expect(src).not.toMatch(/tb\('Scale',/);
    expect(SCULPT_CARD_ROWS.map((r) => r.text).join('\n')).toContain('Scale selection / Move soft');
  });
});

describe('placement helpers (the editor routes every pick, overlay, brush and axis key through these)', () => {
  const turned = (): Placement => placeOf(sculptSpace(sculpt(L_CODE, { rotate_y: 90, rotate_x: 270, anchor: 1, anchor_y: 2 }), MAIN_SEL));

  it('cell, direction and point maps are inverses; cell centres stay centres', () => {
    const pl = turned();
    for (const s of [[0, 0, 0], [3, -2, 5], [-7, 4, 1]]) {
      expect(localCell(pl, worldCell(pl, s))).toEqual(s);
      const q = worldCell(pl, s), c = worldPoint(pl, [s[0] + 0.5, s[1] + 0.5, s[2] + 0.5]);
      expect(c).toEqual([q[0] + 0.5, q[1] + 0.5, q[2] + 0.5]);
      expect(localPoint(pl, c)).toEqual([s[0] + 0.5, s[1] + 0.5, s[2] + 0.5]);
    }
    for (const v of [[1, 0, 0], [0, -1, 0], [0, 0, 1]]) expect(localVec(pl, worldVec(pl, v))).toEqual(v);
    for (let a = 0; a < 3; a++) { expect(worldAxis(pl, localAxis(pl, a))).toBe(a); expect(localAxis(pl, worldAxis(pl, a))).toBe(a); }
  });

  it('worldFaces turns every face into the matching face of the view', () => {
    const pl = turned();
    const f = Int32Array.of(1, 2, 3, 2, -1, 0, 0, 5);
    const w = worldFaces(pl, f);
    for (let i = 0; i < f.length; i += 4) {
      expect(Array.from(w.subarray(i, i + 3))).toEqual(worldCell(pl, [f[i], f[i + 1], f[i + 2]]));
      expect(DIRS[w[i + 3]]).toEqual(worldVec(pl, DIRS[f[i + 3]]));
    }
  });

  it('worldBox is the view\'s axis-aligned box of an own box', () => {
    const pl = turned();
    const b = worldBox(pl, [0, 0, 0], [2, 3, 5]);
    const corners = [0, 1].flatMap((a) => [0, 1].flatMap((b2) => [0, 1].map((c) => worldPoint(pl, [a * 2, b2 * 3, c * 5]))));
    for (let k = 0; k < 3; k++) {
      expect(b.lo[k]).toBe(Math.min(...corners.map((c) => c[k])));
      expect(b.hi[k]).toBe(Math.max(...corners.map((c) => c[k])));
    }
  });

  it('X / Y / Z keys are view axes: Scale and Move soft act on the own axis that lies along them', () => {
    const pl = turned();
    for (let wa = 0; wa < 3; wa++) {
      const st = { axis: wa, exclude: false };
      const la = localAxis(pl, wa);
      expect(scaleAxesIn(pl, st, [true, true, true])).toEqual([0, 1, 2].map((k) => k === la));
      expect(scaleAxesIn(pl, { axis: wa, exclude: true }, [true, true, true])).toEqual([0, 1, 2].map((k) => k !== la));
      // moving 3 along view axis wa: the own vector, seen from the view again, is that view axis
      const own = moveLocal(pl, st, 0, 3);
      expect(worldVec(pl, own)).toEqual([0, 1, 2].map((k) => (k === wa ? 3 : 0)));
      expect(moveView(pl, st, 0, 3)).toEqual([0, 1, 2].map((k) => (k === wa ? 3 : 0)));
    }
    // no key: the own normal (what the edit uses) and the same direction in the view (what the screen arrow uses)
    const none = { axis: -1, exclude: false };
    expect(moveLocal(pl, none, 2, 2)).toEqual([0, 2, 0]);
    expect(moveView(pl, none, 2, 2)).toEqual(worldVec(pl, [0, 2, 0]));
    expect(scaleAxesIn(pl, none, [true, false, true])).toEqual([true, false, true]);
  });

  it('a plain shift keeps every helper a plain add', () => {
    const pl = shiftPlace([4, -2, 7]);
    expect(worldCell(pl, [1, 1, 1])).toEqual([5, -1, 8]);
    expect(localCell(pl, [5, -1, 8])).toEqual([1, 1, 1]);
    expect(worldPoint(pl, [1.5, 1.5, 1.5])).toEqual([5.5, -0.5, 8.5]);
    expect(localAxis(pl, 1)).toBe(1);
  });
});
