import { describe, expect, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { CELL_MAIN, Grid } from '../src/gen/grid';
import { specs } from '../src/gen/params';
import { allFaces, bevel, brush, dirOf, extrude, faceKey, faceKeys, inset, loopCut, selectRegion, toSculpt } from '../src/gen/sculpt';
import { SCULPT, SCULPT_MAX, cubeSculpt, decodeSculpt, encodeSculpt, normalizeSculpt } from '../src/gen/sculptCode';
import { paramsFromJson, paramsToJson, paramsToShareCode } from '../src/io/presets';
import { decodeShare, deserialize, encodeShare, serialize, defaultProject } from '../src/ui/store';
import type { ShapeParams } from '../src/gen/types';

/** a filled box lo..hi */
function box(lo: number[], hi: number[]): Grid {
  const g = Grid.box(lo, hi);
  g.d.fill(CELL_MAIN);
  return g;
}
const cellSet = (cells: Int32Array): string[] => {
  const out: string[] = [];
  for (let i = 0; i < cells.length; i += 3) out.push(`${cells[i]},${cells[i + 1]},${cells[i + 2]}`);
  return out.sort();
};
const UP = 2, DOWN = 3;

describe('sculpt code', () => {
  it('round-trips random cells', () => {
    const g = new Grid(-5, 2, 7, 13, 9, 11);
    let s = 12345;
    for (let i = 0; i < g.d.length; i++) { s = (s * 1103515245 + 12345) & 0x7fffffff; g.d[i] = s % 3 === 0 ? 1 : 0; }
    const back = decodeSculpt(encodeSculpt(g));
    expect(cellSet(back.toList())).toEqual(cellSet(g.toList()));
  });
  it('is compact for solid shapes and rejects bad codes', () => {
    const code = cubeSculpt(64);
    expect(code.length).toBeLessThan(40);
    expect(decodeSculpt(code).count()).toBe(64 ** 3);
    expect(decodeSculpt('garbage').count()).toBe(0);
    expect(decodeSculpt(`0,0,0,${SCULPT_MAX + 1},1,1;AQ`).count()).toBe(0);
    expect(normalizeSculpt('nope')).toBe(cubeSculpt());
    expect(decodeSculpt(encodeSculpt(Grid.empty())).count()).toBe(0);
  });
  it('survives normalize, preset JSON, EBS1 share codes and project links', () => {
    const g = box([0, 0, 0], [3, 2, 5]);
    g.set(1, 1, 1, 0);
    const code = encodeSculpt(g);
    const p = normalize({ ...defaultParams(SCULPT), sculpt: code });
    expect(p.sculpt).toBe(code);
    expect(paramsFromJson(paramsToJson(p)).sculpt).toBe(code);
    expect(paramsFromJson(paramsToShareCode(p)).sculpt).toBe(code);
    const proj = { ...defaultProject(), params: normalize({ ...defaultParams('BOX'), parts: [{ shape: p, operation: 'UNITE', x: 4, y: 0, z: 0, block: '', repeat: 1, camo: '' }] }) };
    expect(deserialize(serialize(proj)).params.parts[0].shape.sculpt).toBe(code);
    expect(decodeShare(encodeShare(proj)).params.parts[0].shape.sculpt).toBe(code);
    expect(cellSet(generate(p).cells)).toEqual(cellSet(g.toList()));
  });
  it('is omitted for other shapes and SCULPT stays out of the shape list', () => {
    const p = normalize({ ...defaultParams('SPHERE'), sculpt: cubeSculpt() } as ShapeParams);
    expect(p.sculpt).toBeUndefined();
    expect(JSON.parse(paramsToJson(p)).shape.sculpt).toBeUndefined();
    expect(specs.some((s) => s.name === SCULPT)).toBe(false);
    expect(generate(defaultParams(SCULPT)).cells.length / 3).toBe(512);
  });
});

describe('sculpt edits', () => {
  const cube = (): Grid => box([0, 0, 0], [3, 3, 3]);

  it('selects the connected coplanar region of a cube face', () => {
    const g = cube();
    const top = selectRegion(g, 1, 3, 2, UP);
    expect(top.length / 4).toBe(16);
    for (let i = 0; i < top.length; i += 4) { expect(top[i + 1]).toBe(3); expect(top[i + 3]).toBe(UP); }
    expect(selectRegion(g, 1, 2, 2, UP).length).toBe(0); // buried face
    expect(allFaces(g).length / 4).toBe(96);
    // a notch splits the region
    const n = cube();
    for (let z = 0; z <= 3; z++) n.set(2, 3, z, 0);
    expect(selectRegion(n, 0, 3, 0, UP).length / 4).toBe(8);
    expect(dirOf(0, -1, 0)).toBe(DOWN);
  });

  it('extrude adds the expected cells and carve removes', () => {
    const g = cube();
    const top = selectRegion(g, 0, 3, 0, UP);
    const up = extrude(g, top, 2)!;
    expect(up.grid.count()).toBe(64 + 32);
    expect(up.grid.get(1, 5, 1)).toBe(CELL_MAIN);
    expect(up.grid.get(1, 6, 1)).toBe(0);
    expect(up.faces.length / 4).toBe(16);
    expect(up.faces[1]).toBe(5);
    const carve = extrude(g, top, -1)!;
    expect(carve.grid.count()).toBe(48);
    expect(carve.grid.get(0, 3, 0)).toBe(0);
    expect(carve.faces.length / 4).toBe(16);
    expect(carve.faces[1]).toBe(2);
    // one face out by 3
    const one = extrude(g, Int32Array.of(0, 0, 0, 1), 3)!;
    expect(one.grid.count()).toBe(67);
    expect(one.grid.get(-3, 0, 0)).toBe(CELL_MAIN);
  });

  it('refuses edits past the size cap', () => {
    const g = box([0, 0, 0], [0, SCULPT_MAX - 2, 0]);
    expect(extrude(g, Int32Array.of(0, SCULPT_MAX - 2, 0, UP), 1)).not.toBeNull();
    expect(extrude(g, Int32Array.of(0, SCULPT_MAX - 2, 0, UP), 2)).toBeNull();
  });

  it('inset shrinks the selection and cuts the ring', () => {
    const g = cube();
    const top = selectRegion(g, 0, 3, 0, UP);
    const r = inset(g, top, 1)!;
    expect(r.ring.length / 4).toBe(12);
    expect(r.faces.length / 4).toBe(4);
    expect(r.grid.count()).toBe(64 - 12);
    const keys = faceKeys(r.faces);
    expect(keys.has(faceKey(1, 3, 1, UP))).toBe(true);
    expect(keys.has(faceKey(0, 3, 0, UP))).toBe(false);
    const only = inset(g, top, 1, 0)!;
    expect(only.grid.count()).toBe(64);
    expect(inset(g, top, 2)!.faces.length).toBe(0);
  });

  it('bevel chamfers the rim', () => {
    const g = box([0, 0, 0], [5, 5, 5]);
    const top = selectRegion(g, 0, 5, 0, UP);
    expect(bevel(g, top, 1)!.grid.count()).toBe(216 - 20);
    // n = 2: border ring (20) loses 2, next ring (12) loses 1
    const b2 = bevel(g, top, 2)!;
    expect(b2.grid.count()).toBe(216 - 40 - 12);
    expect(b2.grid.get(0, 4, 0)).toBe(0);
    expect(b2.grid.get(2, 5, 2)).toBe(CELL_MAIN);
  });

  it('loop cut duplicates a slice', () => {
    const g = cube();
    g.set(0, 1, 0, 0);
    const r = loopCut(g, 1, 1)!;
    expect(r.count()).toBe(63 + 15);
    expect(r.tight()!.hi[1]).toBe(4);
    expect(r.get(0, 1, 0)).toBe(0);
    expect(r.get(0, 2, 0)).toBe(0);
    expect(r.get(0, 3, 0)).toBe(CELL_MAIN);
  });

  it('brush adds and removes one cell', () => {
    const g = cube();
    expect(brush(g, 3, 3, 3, 0, true)!.count()).toBe(65);
    expect(brush(g, 3, 3, 3, 0, false)!.count()).toBe(63);
  });
});

describe('convert to sculpt', () => {
  const same = (p: ShapeParams): void => {
    const s = toSculpt(p);
    expect(s.type).toBe(SCULPT);
    expect(s.mods).toBeUndefined();
    expect(cellSet(generate(s).cells)).toEqual(cellSet(generate(p).cells));
  };
  it('keeps the cells of plain shapes', () => {
    same(normalize({ ...defaultParams('SPHERE'), size: 7 }));
    same(normalize({ ...defaultParams('GEAR'), size: 9 }));
    same(normalize({ ...defaultParams('ARCH'), size: 6, orientation: 'UPRIGHT_EW' }));
  });
  it('bakes modifiers but not the turn, and keeps parts', () => {
    const p = normalize({ ...defaultParams('BOX'), size: 5, values: { ...defaultParams('BOX').values, twist: 90, rotate_y: 45 },
      mods: [{ kind: 'mirror', on: true, v: {} }] });
    const s = toSculpt(p);
    expect(s.values.rotate_y).toBe(45);
    expect(s.values.twist).toBe(0);
    expect(cellSet(generate(s).cells)).toEqual(cellSet(generate(p).cells));
    const withPart = normalize({ ...defaultParams('BOX'), size: 4, parts: [{ shape: { ...defaultParams('SPHERE'), size: 3 }, operation: 'SUBTRACT', x: 2, y: 2, z: 0, block: '', repeat: 1, camo: '' }] });
    const t = toSculpt(withPart);
    expect(t.parts.length).toBe(1);
    expect(cellSet(generate(t).cells)).toEqual(cellSet(generate(withPart).cells));
    // a part converted in place
    const q = normalize({ ...withPart, parts: [{ ...withPart.parts[0], shape: toSculpt(withPart.parts[0].shape) }] });
    expect(cellSet(generate(q).cells)).toEqual(cellSet(generate(withPart).cells));
  });
  it('refuses shapes larger than the cap', () => {
    expect(() => toSculpt(normalize({ ...defaultParams('BOX'), size: 200 }))).toThrow(/Too large/);
  });
});

describe('mirrorEdit', () => {
  it('repeats an add and a carve on the other side', async () => {
    const { mirrorEdit } = await import('../src/gen/sculpt');
    const before = Grid.box([0, 0, 0], [8, 0, 0]);
    for (let x = 0; x <= 8; x++) before.set(x, 0, 0, 1);
    const added = Grid.box([0, 0, 0], [8, 1, 0]);
    for (let x = 0; x <= 8; x++) added.set(x, 0, 0, 1);
    added.set(1, 1, 0, 1);
    const m = mirrorEdit(before, added, [8, null, null])!;
    expect(m.get(1, 1, 0)).not.toBe(0);
    expect(m.get(7, 1, 0)).not.toBe(0);
    const carved = Grid.box([0, 0, 0], [8, 0, 0]);
    for (let x = 0; x <= 8; x++) if (x !== 2) carved.set(x, 0, 0, 1);
    const c = mirrorEdit(before, carved, [8, null, null])!;
    expect(c.get(2, 0, 0)).toBe(0);
    expect(c.get(6, 0, 0)).toBe(0);
    expect(c.get(4, 0, 0)).not.toBe(0);
  });
});

describe('knife', () => {
  it('runs a closed loop round a ring and cuts it in two', async () => {
    const { knifeLoop, knifeCut } = await import('../src/gen/sculpt');
    // flat ring, outer radius 12, inner 5, one layer thick
    const g = Grid.box([-12, 0, -12], [12, 0, 12]);
    for (let x = -12; x <= 12; x++) for (let z = -12; z <= 12; z++) { const r = Math.hypot(x, z); if (r <= 12 && r >= 5) g.set(x, 0, z, 1); }
    const f = knifeLoop(g, 8, 0, 0, 2); // top face, middle of the band
    expect(f.length / 4).toBeGreaterThan(30);
    // every loop cell sits at about the same radius
    for (let i = 0; i < f.length; i += 4) expect(Math.abs(Math.hypot(f[i], f[i + 2]) - 8.5)).toBeLessThan(2.5);
    const cut = knifeCut(g, f)!;
    expect(cut.get(8, 0, 0)).toBe(0);
    expect(cut.get(11, 0, 0)).not.toBe(0);
    expect(cut.get(6, 0, 0)).not.toBe(0);
  });
  it('follows the outline across steps', async () => {
    const { knifeLoop, knifeCut } = await import('../src/gen/sculpt');
    // a ring whose outer half stands one block higher
    const g = Grid.box([-12, 0, -12], [12, 1, 12]);
    for (let x = -12; x <= 12; x++) for (let z = -12; z <= 12; z++) {
      const r = Math.hypot(x, z);
      if (r > 12 || r < 5) continue;
      g.set(x, 0, z, 1);
      if (r > 9) g.set(x, 1, z, 1);
    }
    const f = knifeLoop(g, 7, 0, 0, 2);
    // the loop is closed: it reaches round to the far side, over the step
    let minX = 99, maxX = -99;
    for (let i = 0; i < f.length; i += 4) { minX = Math.min(minX, f[i]); maxX = Math.max(maxX, f[i]); }
    expect(minX).toBeLessThan(-5);
    expect(maxX).toBeGreaterThan(5);
    const cut = knifeCut(g, f)!;
    expect(cut.get(7, 0, 0)).toBe(0);
  });
});

describe('knife band', () => {
  it('runs round a ring wall at one level and cuts it through', async () => {
    const { knifeBand, knifeSliceCut } = await import('../src/gen/sculpt');
    const g = Grid.box([-12, 0, -12], [12, 3, 12]);
    for (let y = 0; y <= 3; y++) for (let x = -12; x <= 12; x++) for (let z = -12; z <= 12; z++) { const r = Math.hypot(x, z); if (r <= 12 && r >= 5) g.set(x, y, z, 1); }
    // an outer wall block at the +x side, level 2
    const f = knifeBand(g, 12, 2, 0, 1);
    expect(f.length / 4).toBeGreaterThan(40);
    for (let i = 0; i < f.length; i += 4) expect(f[i + 1]).toBe(2);
    // goes round to the far side
    expect(Array.from({ length: f.length / 4 }, (_, i) => f[i * 4]).some((x) => x < -9)).toBe(true);
    const cut = knifeSliceCut(g, 12, 2, 0, 1)!;
    expect(cut.get(8, 2, 0)).toBe(0);
    expect(cut.get(8, 1, 0)).not.toBe(0);
    expect(cut.get(8, 3, 0)).not.toBe(0);
  });
});

describe('sculpt ergonomics ops', () => {
  it('brushCells fills and erases many cells in one edit', async () => {
    const { brushCells } = await import('../src/gen/sculpt');
    const g = box([0, 0, 0], [3, 0, 3]);
    const cells = [0, 0, 0, 1, 0, 0, 2, 0, 0];
    const up = brushCells(g, cells, UP, true)!;
    expect(up.count()).toBe(16 + 3);
    for (const x of [0, 1, 2]) expect(up.get(x, 1, 0)).not.toBe(0);
    expect(up.get(3, 1, 0)).toBe(0);
    const dn = brushCells(g, cells, UP, false)!;
    expect(dn.count()).toBe(16 - 3);
    expect(dn.get(1, 0, 0)).toBe(0);
  });
  it('brushCells skips cells that are not exposed / not filled and returns the same grid when nothing changes', async () => {
    const { brushCells } = await import('../src/gen/sculpt');
    const g = box([0, 0, 0], [2, 1, 0]);
    expect(brushCells(g, [0, 0, 0], UP, true)).toBe(g); // covered by the cell above
    expect(brushCells(g, [5, 0, 0], UP, false)).toBe(g); // empty cell
  });
  it('brushCells refuses to outgrow SCULPT_MAX', async () => {
    const { brushCells } = await import('../src/gen/sculpt');
    const g = box([0, 0, 0], [SCULPT_MAX - 1, 0, 0]);
    expect(brushCells(g, [SCULPT_MAX - 1, 0, 0], 0, true)).toBeNull();
  });
  it('sliceFaces is the ring of exposed side faces of one slice', async () => {
    const { sliceFaces } = await import('../src/gen/sculpt');
    const g = box([0, 0, 0], [2, 2, 2]);
    const ring = sliceFaces(g, 1, 1); // the middle y layer: 8 outer cells, a 4-face ring on each side of the 3x3
    expect(ring.length / 4).toBe(12);
    for (let i = 0; i < ring.length; i += 4) { expect(ring[i + 1]).toBe(1); expect(ring[i + 3] >> 1).not.toBe(1); }
    expect(sliceFaces(g, 1, 5).length).toBe(0);
  });
  it('dominantDir picks the most common face direction', async () => {
    const { dominantDir } = await import('../src/gen/sculpt');
    expect(dominantDir(new Int32Array(0))).toBe(-1);
    expect(dominantDir(Int32Array.of(0, 0, 0, 2, 1, 0, 0, 2, 0, 0, 0, 4))).toBe(2);
    expect(dominantDir(Int32Array.of(0, 0, 0, 5, 1, 0, 0, 4))).toBe(4); // tie: lower index first
  });
});
