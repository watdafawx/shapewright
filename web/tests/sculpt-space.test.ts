// Sculpt editing space (src/ui/sculptSpace.ts): where a sculpt's own cells land in the view, how a pick in the view maps back to its cells,
// and the "Edit source sculpt" fallback for placements that are more than a shift. Every mapping claim is checked against generate().

import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { Grid } from '../src/gen/grid';
import { allFaces, extrude } from '../src/gen/sculpt';
import { SCULPT, cubeSculpt, decodeSculpt, encodeSculpt } from '../src/gen/sculptCode';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import { buildMesh } from '../src/render/mesh';
import { raycastVoxels } from '../src/render/pick';
import { MAIN_SEL } from '../src/ui/gizmoLogic';
import { SCULPT_CARD_ROWS } from '../src/ui/sculptCard';
import { localFace, pickGrid, sculptSpace, sourceBuffers } from '../src/ui/sculptSpace';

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
const same = (a: Set<string>, b: Set<string>): boolean => a.size === b.size && [...a].every((k) => b.has(k));

describe('sculptSpace: a plain shift is edited in place and the offset is exact', () => {
  it('main sculpt: anchor offsets only shift', () => {
    const p = sculpt(L_CODE, { anchor_x: 3, anchor_y: -2, anchor_z: 5 });
    const sp = sculptSpace(p, MAIN_SEL);
    expect(sp).toEqual({ mode: 'world', offset: [-3, 2, -5] });
    expect(same(worldCells(p, -1), localCells(lShape(), (sp as { offset: number[] }).offset))).toBe(true);
  });

  it('part with its own offset', () => {
    const p = build({ x: 6, y: 2, z: -4 });
    const sp = sculptSpace(p, 0);
    expect(sp).toEqual({ mode: 'world', offset: [6, 2, -4] });
    expect(same(worldCells(p, 0), localCells(lShape(), [6, 2, -4]))).toBe(true);
  });

  it('part in a translated (not turned) group: the group offset counts too', () => {
    const p = build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7 });
    const sp = sculptSpace(p, 0);
    expect(sp).toEqual({ mode: 'world', offset: [15, 3, 3] });
    expect(same(worldCells(p, 0), localCells(lShape(), [15, 3, 3]))).toBe(true);
  });

  it('a group with an anchor-0 main shape offset adds the anchor shift', () => {
    const base = build({ x: 5 }, { x: 10 });
    base.values.anchor_x = 2;
    const sp = sculptSpace(base, 0);
    expect(sp).toEqual({ mode: 'world', offset: [13, 0, 0] });
    expect(same(worldCells(base, 0), localCells(lShape(), [13, 0, 0]))).toBe(true);
  });
});

describe('sculptSpace: translated then rotated group is not a shift', () => {
  const rotated = (ry: number): ShapeParams => build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7, ry });

  it('is source mode, naming the group turn', () => {
    const sp = sculptSpace(rotated(90), 0);
    expect(sp.mode).toBe('source');
    expect((sp as { reason: string }).reason).toBe('Its group is turned');
  });

  it('the old mapping (part + group offset) really is wrong there: world cells are not the shifted sculpt', () => {
    const p = rotated(90);
    expect(same(worldCells(p, 0), localCells(lShape(), [15, 3, 3]))).toBe(false);
    // ...yet the build still holds the whole sculpt (a quarter turn is exact): same number of cells
    expect(worldCells(p, 0).size).toBe(lShape().count());
  });

  it('turn is applied about the group pivot after the offset order: world = turned L, moved by the group offset', () => {
    // group order is mods -> mirror -> turn -> offset: turning must not move with the offset, so a pure x offset change moves every cell by exactly that much
    const a = worldCells(rotated(90), 0);
    const p2 = rotated(90);
    p2.groups![0].x += 4;
    const b = worldCells(p2, 0);
    const shifted = new Set([...a].map((k) => { const [x, y, z] = k.split(',').map(Number); return `${x + 4},${y},${z}`; }));
    expect(same(b, shifted)).toBe(true);
  });
});

describe('sculptSpace: every placement that is more than a shift falls back to the source sculpt', () => {
  const reasonOf = (p: ShapeParams, sel = 0): string => {
    const sp = sculptSpace(p, sel);
    expect(sp.mode).toBe('source');
    return (sp as { reason: string }).reason;
  };

  it('turned part, turned main shape', () => {
    expect(reasonOf(build({}, null, sculpt(L_CODE, { rotate_y: 90 })))).toBe('The part is turned');
    const m = build();
    m.values.rotate_x = 45;
    expect(reasonOf(m)).toBe('The main shape is turned');
    const main = sculpt(L_CODE, { rotate_z: 90 });
    expect(reasonOf(main, MAIN_SEL)).toBe('The main shape is turned');
  });

  it('the world result of a turned part is not the shifted sculpt (so a shift would be wrong)', () => {
    const p = build({ x: 4 }, null, sculpt(L_CODE, { rotate_y: 90 }));
    expect(same(worldCells(p, 0), localCells(lShape(), [4, 0, 0]))).toBe(false);
  });

  it('bounds-following anchors (Center, Top center, Lowest corner)', () => {
    for (const mode of [1, 2, 3]) {
      const p = sculpt(L_CODE, { anchor: mode });
      expect(reasonOf(p, MAIN_SEL)).toBe('The main shape\'s anchor follows the bounds of the build');
    }
  });

  it('Path sizing', () => {
    const p = sculpt();
    p.sizing = 'PATH';
    p.path = [10, 0, 0];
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
    const sp = sculptSpace(p, 0);
    if (sp.mode !== 'world') throw new Error('world expected');
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    // straight down onto the top of the tower (local x -2..-1): world x = -2 + 15 = 13
    const pick = pickWorld(p, [13.5, 40, 3.5], [0, -1, 0])!;
    expect(pick.label).toBe(0);
    expect([pick.ny]).toEqual([1]);
    const face = localFace(g, sp.offset, 0, pick)!;
    expect(face).not.toBeNull();
    expect(face.slice(0, 3)).toEqual([-2, 3, 0]); // the tower's top layer, in the sculpt's own cells
    expect(face[3]).toBe(2); // +y
    const r = extrude(g, Int32Array.of(...face), 3)!;
    const edited = structuredClone(p);
    edited.parts[0].shape.sculpt = encodeSculpt(r.grid);
    // the build holds the edited sculpt at the same place
    expect(same(worldCells(normalize(edited), 0), localCells(r.grid, sp.offset))).toBe(true);
    expect(worldCells(normalize(edited), 0).size).toBe(g.count() + 3);
  });

  it('with the old mapping (part offset only) the same click misses the sculpt: no face', () => {
    const p = build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7 });
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    const pick = pickWorld(p, [13.5, 40, 3.5], [0, -1, 0])!;
    expect(localFace(g, [5, 2, -4], 0, pick)).toBeNull();
  });

  it('a pick of another object, or of a cell the sculpt does not have, is not a face of it', () => {
    const p = build({ x: 5 }, null);
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    expect(localFace(g, [5, 0, 0], 0, { x: 5 - 2, y: 3, z: 0, nx: 0, ny: 1, nz: 0, label: -1 })).toBeNull();
    expect(localFace(g, [5, 0, 0], 0, { x: 60, y: 3, z: 0, nx: 0, ny: 1, nz: 0, label: 0 })).toBeNull();
    expect(localFace(g, [5, 0, 0], 0, { x: 3, y: 3, z: 0, nx: 0, ny: 0, nz: 0, label: 0 })).toBeNull();
    expect(localFace(g, [5, 0, 0], 0, { x: 3, y: 3, z: 0, nx: 0, ny: 1, nz: 0, label: null })).not.toBeNull();
  });
});

describe('Edit source sculpt keeps the design', () => {
  const design = (p: ShapeParams): string => JSON.stringify(p, (k, v) => (k === 'sculpt' ? undefined : v instanceof Int32Array ? Array.from(v) : v));

  it('a face of the source sculpt under a translated-then-rotated group: extrude it, the build follows and nothing else changes', () => {
    const p = build({ x: 5, y: 2, z: -4 }, { x: 10, y: 1, z: 7, ry: 90 });
    expect(sculptSpace(p, 0).mode).toBe('source');
    const g = decodeSculpt(p.parts[0].shape.sculpt);
    // camera 30 blocks above the tower, looking straight down: the source sculpt is picked in its own coordinates
    const hit = pickGrid(g, [-1.5, 30, 0.5], [0, -1, 0])!;
    expect([hit.x, hit.y, hit.z]).toEqual([-2, 3, 0]);
    expect([hit.nx, hit.ny, hit.nz]).toEqual([0, 1, 0]);
    const face = localFace(g, [0, 0, 0], 0, { ...hit, label: 0 })!;
    const r = extrude(g, Int32Array.of(...face), 2)!;
    const edited = structuredClone(p);
    edited.parts[0].shape.sculpt = encodeSculpt(r.grid);
    expect(design(edited)).toBe(design(p)); // turn, offsets and group untouched
    expect(edited.groups![0].ry).toBe(90);
    expect(edited.groups![0].x).toBe(10);
    // the build is the edited sculpt turned and moved: a quarter turn keeps every cell
    expect(worldCells(normalize(edited), 0).size).toBe(r.grid.count());
    expect(worldCells(normalize(edited), 0).size).toBe(worldCells(normalize(p), 0).size + 2);
  });

  it('a turned, anchored main sculpt (Path-free) is edited at its source and keeps its turn and anchor', () => {
    const p = sculpt(L_CODE, { rotate_y: 90, anchor: 1, anchor_x: 2 });
    expect(sculptSpace(p, MAIN_SEL).mode).toBe('source');
    const g = decodeSculpt(p.sculpt);
    const hit = pickGrid(g, [0.5, 0.5, -30], [0, 0, 1])!;
    expect(hit.nz).toBe(-1);
    const r = extrude(g, Int32Array.of(hit.x, hit.y, hit.z, 5), 1)!;
    const edited = { ...p, sculpt: encodeSculpt(r.grid) };
    expect(edited.values.rotate_y).toBe(90);
    expect(edited.values.anchor).toBe(1);
    expect(generate(normalize(edited)).cells.length / 3).toBe(r.grid.count());
  });

  it('Path sizing: the source sculpt is edited, the path stays', () => {
    const p = sculpt();
    p.sizing = 'PATH';
    p.path = [12, 0, 0];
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
