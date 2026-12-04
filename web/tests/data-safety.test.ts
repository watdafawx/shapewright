import { gzipSync, strToU8 } from 'fflate';
import { describe, expect, it, vi } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { CELL_MAIN, Grid } from '../src/gen/grid';
import { MOD_MAX_VOXELS, applyMods, applyModsChecked, normalizeMods } from '../src/gen/mods';
import { promoteBlocker, promotePart } from '../src/gen/promote';
import { SCULPT_MAX, cubeSculpt, decodeSculpt, encodeSculpt, normalizeSculpt, parseSculpt, validSculpt } from '../src/gen/sculptCode';
import { DIRS, bevel, brush, brushCells, exposedOnly, extrude, faceKey, mirrorEdit, selectRegion, toSculpt } from '../src/gen/sculpt';
import type { Modifier, ShapeParams } from '../src/gen/types';
import { paramsToJson } from '../src/io';
import { GUNZIP_MAX_OUT, gunzipCapped } from '../src/io/presets';
import { AUTOSAVE_KEY, Store, decodeShare, defaultProject, deserialize, serialize, snapshot, type Project } from '../src/ui/store';

const mem = new Map<string, string>();
(globalThis as unknown as { localStorage: Storage }).localStorage = {
  getItem: (k: string) => mem.get(k) ?? null,
  setItem: (k: string, v: string) => { mem.set(k, String(v)); },
  removeItem: (k: string) => { mem.delete(k); },
  clear: () => mem.clear(), key: () => null, length: 0,
} as Storage;

const filled = (lo: number[], hi: number[]): Grid => { const g = Grid.box(lo, hi); g.d.fill(CELL_MAIN); return g; };
const cellSet = (cells: Int32Array): string[] => {
  const out: string[] = [];
  for (let i = 0; i < cells.length; i += 3) out.push(`${cells[i]},${cells[i + 1]},${cells[i + 2]}`);
  return out.sort();
};

// ------------------------------------------------------------------------------------------------ store

function pathProject(): Project {
  const p = defaultProject();
  p.params = normalize({
    ...p.params, sizing: 'PATH', path: [0, 0, 0, 10, 0, 0, 10, 5, 4],
    parts: [{ shape: { ...defaultParams('BOX'), path: [1, 2, 3, 4, 5, 6] }, operation: 'UNITE', x: 3, y: 0, z: 0, block: '', repeat: 1, camo: '' }],
  });
  return p;
}
const edit = (s: Store, size: number, key?: string, label?: string): void => s.update((p) => { p.params = { ...p.params, size }; }, { key, label });

describe('lossless snapshots', () => {
  it('snapshot keeps PATH control points of the main shape and of parts; serialize (Java-compatible) does not', () => {
    const p = pathProject();
    const back = deserialize(snapshot(p));
    expect(Array.from(back.params.path)).toEqual([0, 0, 0, 10, 0, 0, 10, 5, 4]);
    expect(Array.from(back.params.parts[0].shape.path)).toEqual([1, 2, 3, 4, 5, 6]);
    expect(deserialize(serialize(p)).params.path.length).toBe(0);
    expect(JSON.parse(serialize(p))).not.toHaveProperty('path');
    // the preset / share shape encoding is untouched
    expect(JSON.parse(serialize(p)).shape).toEqual(JSON.parse(paramsToJson(p.params)).shape);
  });
  it('a project without paths snapshots to exactly the interchange text', () => {
    const p = defaultProject();
    expect(snapshot(p)).toBe(serialize(p));
  });
  it('setDragging(true) + cancelDrag keeps the path', () => {
    const s = new Store(pathProject());
    s.setDragging(true);
    edit(s, 20, 'size');
    expect(s.cancelDrag()).toBe(true);
    expect(Array.from(s.state.params.path)).toEqual([0, 0, 0, 10, 0, 0, 10, 5, 4]);
    expect(Array.from(s.state.params.parts[0].shape.path)).toEqual([1, 2, 3, 4, 5, 6]);
  });
  it('undo / redo keep the path', () => {
    const s = new Store(pathProject());
    edit(s, 20, undefined, 'Resize');
    s.undo();
    expect(Array.from(s.state.params.path)).toEqual([0, 0, 0, 10, 0, 0, 10, 5, 4]);
    s.redo();
    expect(s.state.params.size).toBe(20);
    expect(Array.from(s.state.params.path)).toEqual([0, 0, 0, 10, 0, 0, 10, 5, 4]);
    s.undo();
    expect(s.state.params.path.length).toBe(9);
  });
  it('cancelTransaction keeps the path', () => {
    const s = new Store(pathProject());
    s.beginTransaction('x');
    edit(s, 30);
    s.cancelTransaction();
    expect(s.state.params.path.length).toBe(9);
  });
  it('autosave round trip keeps the path; an older shape-only autosave still loads', () => {
    mem.clear();
    const s = new Store(pathProject());
    s.saveNow();
    const r = Store.restore()!;
    expect(Array.from(r.params.path)).toEqual([0, 0, 0, 10, 0, 0, 10, 5, 4]);
    expect(Array.from(r.params.parts[0].shape.path)).toEqual([1, 2, 3, 4, 5, 6]);
    mem.set(AUTOSAVE_KEY, serialize(defaultProject()));
    expect(Store.restore()?.params.path.length).toBe(0);
  });
  it('named presets keep the path', () => {
    mem.clear();
    const s = new Store(pathProject());
    const e = s.savePreset('p');
    s.load(defaultProject());
    s.loadPreset(e.id);
    expect(s.state.params.path.length).toBe(9);
  });
});

describe('edit sessions', () => {
  it('two separate same-key drags are two undo steps', () => {
    const s = new Store(defaultProject());
    const start = s.state.params.size;
    s.setDragging(true); edit(s, start + 1, 'size'); s.setDragging(false);
    s.setDragging(true); edit(s, start + 2, 'size'); s.setDragging(false);
    expect(s.undoLabels()).toHaveLength(2);
    s.undo();
    expect(s.state.params.size).toBe(start + 1);
    s.undo();
    expect(s.state.params.size).toBe(start);
  });
  it('a drag does not merge into the keyed edit before it either', () => {
    const s = new Store(defaultProject());
    const start = s.state.params.size;
    edit(s, start + 1, 'size');
    s.setDragging(true); edit(s, start + 5, 'size'); s.setDragging(false);
    s.undo();
    expect(s.state.params.size).toBe(start + 1);
  });
  it('one drag is one step, named by its update label; a no-op drag adds none', () => {
    const s = new Store(defaultProject());
    const start = s.state.params.size;
    s.setDragging(true);
    for (let i = 1; i <= 5; i++) edit(s, start + i, 'size', 'Resize');
    expect(s.canUndo).toBe(false); // the step is made when the gesture ends
    s.setDragging(false);
    expect(s.undoLabels()).toEqual(['Resize']);
    s.setDragging(true); edit(s, start + 5); s.setDragging(false);
    expect(s.undoLabels()).toEqual(['Resize']);
  });
  it('cancelDrag restores redo exactly, labels and order', () => {
    const s = new Store(defaultProject());
    edit(s, 10, undefined, 'A'); edit(s, 11, undefined, 'B');
    s.undo(); s.undo();
    expect(s.redoLabels()).toEqual(['A', 'B']);
    s.setDragging(true);
    edit(s, 25, 'size');
    expect(s.canRedo).toBe(false);
    s.cancelDrag();
    expect(s.redoLabels()).toEqual(['A', 'B']);
    expect(s.undoLabels()).toEqual([]);
    s.redo(); s.redo();
    expect(s.state.params.size).toBe(11);
  });
  it('a drag that ends where it began keeps redo', () => {
    const s = new Store(defaultProject());
    edit(s, 10); s.undo();
    s.setDragging(true); edit(s, 12, 'k'); edit(s, defaultProject().params.size, 'k'); s.setDragging(false);
    expect(s.canRedo).toBe(true);
  });
  it('cancelTransaction restores redo', () => {
    const s = new Store(defaultProject());
    edit(s, 10, undefined, 'A'); s.undo();
    s.beginTransaction('T');
    edit(s, 40);
    expect(s.canRedo).toBe(false);
    expect(s.cancelTransaction()).toBe(true);
    expect(s.redoLabels()).toEqual(['A']);
  });
  it('commitTransaction notifies subscribers after the step exists', () => {
    const s = new Store(defaultProject());
    const seen: { kind: string; undo: number }[] = [];
    s.subscribe((kind) => seen.push({ kind, undo: s.undoLabels().length }));
    s.beginTransaction('T');
    edit(s, 40);
    s.commitTransaction();
    expect(seen.at(-1)).toEqual({ kind: 'settle', undo: 1 });
  });
  it('a transaction that ends where it began adds no step and keeps redo', () => {
    const s = new Store(defaultProject());
    edit(s, 10); s.undo();
    s.beginTransaction('T'); edit(s, 30); edit(s, defaultProject().params.size);
    expect(s.commitTransaction()).toBe(false);
    expect(s.canRedo).toBe(true);
  });
  it('load() during a drag abandons the drag; a late cancelDrag cannot restore the old project', () => {
    const s = new Store(defaultProject());
    s.setDragging(true);
    edit(s, 50, 'size');
    const other = defaultProject(); other.name = 'Other';
    s.load(other);
    expect(s.dragging).toBe(false);
    expect(s.state.name).toBe('Other');
    expect(s.cancelDrag()).toBe(false);
    s.setDragging(false);
    expect(s.state.name).toBe('Other');
    s.undo();
    expect(s.state.name).toBe('Untitled');
    expect(s.state.params.size).toBe(defaultProject().params.size); // the abandoned 50 is gone, not committed
  });
  it('undo / redo during a drag cancel it and do nothing else', () => {
    const s = new Store(defaultProject());
    edit(s, 10, undefined, 'A');
    s.setDragging(true);
    edit(s, 60, 'size');
    expect(s.undo()).toBe(false);
    expect(s.dragging).toBe(false);
    expect(s.state.params.size).toBe(10);
    expect(s.undoLabels()).toEqual(['A']);
    s.setDragging(true); edit(s, 61, 'size');
    expect(s.redo()).toBe(false);
    expect(s.state.params.size).toBe(10);
  });
  it('undo during a transaction commits it, as before', () => {
    const s = new Store(defaultProject());
    s.beginTransaction('Move'); edit(s, 5);
    s.undo();
    expect(s.state.params.size).toBe(defaultProject().params.size);
    expect(s.redoLabel).toBe('Move');
  });
  it('update serialises the project once per call', () => {
    const s = new Store(defaultProject());
    edit(s, 7);
    const spy = vi.spyOn(JSON, 'stringify');
    try {
      edit(s, 8);
      expect(spy).toHaveBeenCalledTimes(1);
    } finally { spy.mockRestore(); }
  });
  it('plain keyed edits still merge inside 700 ms', () => {
    const s = new Store(defaultProject());
    edit(s, 8, 'k'); edit(s, 9, 'k'); edit(s, 10, 'k');
    expect(s.undoLabels()).toHaveLength(1);
  });
});

describe('defaults', () => {
  it('the fresh project is at the spec default size, so nothing shows as modified', () => {
    const p = defaultProject().params;
    expect(p.size).toBe(defaultParams('SPHERE').size);
    expect(p).toEqual(normalize(defaultParams('SPHERE')));
  });
});

describe('share code limits', () => {
  it('rejects a small code that inflates past the cap before holding it', () => {
    const bomb = gzipSync(new Uint8Array(40 << 20), { level: 9 });
    expect(bomb.length).toBeLessThan(1 << 16);
    const b64 = Buffer.from(bomb).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    const t0 = performance.now();
    expect(() => decodeShare('P1.' + b64)).toThrow(/limit/);
    expect(performance.now() - t0).toBeLessThan(2000);
  });
  it('gunzipCapped caps the output while inflating and the input size', () => {
    const ok = gunzipCapped(gzipSync(strToU8('hello')));
    expect(new TextDecoder().decode(ok)).toBe('hello');
    expect(() => gunzipCapped(gzipSync(new Uint8Array(GUNZIP_MAX_OUT + 1)))).toThrow(/limit/);
    expect(() => gunzipCapped(new Uint8Array(2 << 20))).toThrow(/too large/);
    expect(() => gunzipCapped(new Uint8Array(0))).toThrow();
  });
  it('rejects an oversized code string', () => {
    expect(() => decodeShare('P1.' + 'A'.repeat(2 << 20))).toThrow(/too large/);
  });
  it('a normal project share still round-trips', async () => {
    const { encodeShare } = await import('../src/ui/store');
    const p = defaultProject(); p.name = 'Round';
    expect(decodeShare(encodeShare(p)).name).toBe('Round');
  });
});

// ------------------------------------------------------------------------------------------------ sculpt

describe('sculpt code strictness', () => {
  const good = encodeSculpt(filled([0, 0, 0], [3, 3, 3]));
  it('accepts what the encoder writes and the empty sculpt', () => {
    expect(validSculpt(good)).toBe(true);
    expect(validSculpt('0,0,0,0,0,0;')).toBe(true);
    expect(parseSculpt(good)?.sx).toBe(4);
  });
  it('rejects truncated varints, run overflow and underflow', () => {
    expect(validSculpt('0,0,0,2,1,1;gA')).toBe(false); // 0x80 0x00? continuation without end
    const h = '0,0,0,2,2,2;';
    const enc = (...runs: number[]): string => h + Buffer.from(Uint8Array.from(runs)).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    expect(validSculpt(enc(0, 8))).toBe(true);
    expect(validSculpt(enc(0, 7))).toBe(false); // under: 7 of 8
    expect(validSculpt(enc(0, 9))).toBe(false); // over
    expect(validSculpt(enc(0, 0x88))).toBe(false); // truncated varint at the end
    expect(validSculpt(enc(0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x01))).toBe(false); // over-long varint
    expect(decodeSculpt(enc(0, 7)).isEmpty()).toBe(true);
    expect(decodeSculpt(enc(0, 8)).count()).toBe(8);
  });
  it('rejects bad headers: zero span mixed with others, origin and span limits, no Base64 groups', () => {
    expect(validSculpt('0,0,0,0,1,1;')).toBe(false);
    expect(validSculpt('4097,0,0,1,1,1;AAE')).toBe(false);
    expect(validSculpt('0,-4097,0,1,1,1;AAE')).toBe(false);
    expect(validSculpt('0,0,0,257,1,1;AAE')).toBe(false);
    expect(validSculpt('0,0,0,1,1,1;A')).toBe(false);
    expect(validSculpt('4096,-4096,4096,1,1,1;AAE')).toBe(true);
  });
  it('normalizeSculpt swaps an invalid code for the default cube', () => {
    expect(normalizeSculpt('0,0,0,2,2,2;AAc')).toBe(cubeSculpt());
    expect(normalizeSculpt(good)).toBe(good);
  });
  it('encodeSculpt refuses what normalize would throw away', () => {
    expect(() => encodeSculpt(filled([5000, 0, 0], [5000, 0, 0]))).toThrow(RangeError);
    expect(() => encodeSculpt(filled([0, 0, 0], [SCULPT_MAX, 0, 0]))).toThrow(RangeError);
  });
});

describe('face keys cover every accepted origin', () => {
  it('a one-cell sculpt at (0,3000,0) keeps its exposed faces through exposedOnly', () => {
    const code = encodeSculpt(filled([0, 3000, 0], [0, 3000, 0]));
    expect(validSculpt(code)).toBe(true);
    const g = decodeSculpt(code);
    const faces = Int32Array.from([0, 3000, 0, 0, 0, 3000, 0, 1, 0, 3000, 0, 2, 0, 3000, 0, 3, 0, 3000, 0, 4, 0, 3000, 0, 5]);
    expect(Array.from(exposedOnly(g, faces)).sort()).toEqual(Array.from(faces).sort());
    expect(faceKey(0, 3000, 0, 0)).not.toBe(faceKey(1, -1096, 0, 0));
  });
  it('edits near the origin limit work and past it are refused', () => {
    const g = filled([4000, -4000, 3500], [4003, -3997, 3503]);
    const top = selectRegion(g, 4001, -3997, 3501, 2);
    expect(top.length / 4).toBe(16);
    const r = extrude(g, top, 2)!;
    expect(r.grid.count()).toBe(64 + 32);
    expect(r.faces.length / 4).toBe(16);
    const far = filled([-4096, 0, 0], [-4096, 0, 0]);
    expect(extrude(far, Int32Array.from([-4096, 0, 0, 1]), 1)).toBeNull(); // the new origin would be -4097
    expect(extrude(far, Int32Array.from([-4096, 0, 0, 0]), 1)).not.toBeNull();
  });
});

describe('sculpt edit preflight', () => {
  it('extrude past the cap returns null without allocating the grown cube', () => {
    const g = filled([0, 0, 0], [255, 255, 255]);
    const top = Int32Array.from([5, 255, 5, 2]);
    const spy = vi.spyOn(Grid, 'box');
    const t0 = performance.now();
    try {
      expect(extrude(g, top, 1)).toBeNull();
      expect(extrude(g, top, 256)).toBeNull();
      expect(extrude(g, top, 1e9)).toBeNull();
      expect(extrude(g, top, Infinity)).toEqual({ grid: g, faces: exposedOnly(g, top) });
      expect(spy).not.toHaveBeenCalled();
    } finally { spy.mockRestore(); }
    expect(performance.now() - t0).toBeLessThan(500);
  });
  it('only the needed direction grows', () => {
    const g = filled([0, 0, 0], [9, 9, 9]);
    const spy = vi.spyOn(Grid, 'box');
    try {
      const r = extrude(g, Int32Array.from([3, 9, 3, 2]), 5)!;
      expect(r.grid.count()).toBe(1000 + 5);
      const biggest = Math.max(...spy.mock.calls.map(([lo, hi]) => (hi[0] - lo[0] + 1) * (hi[1] - lo[1] + 1) * (hi[2] - lo[2] + 1)));
      expect(biggest).toBe(10 * 15 * 10);
    } finally { spy.mockRestore(); }
  });
  it('a huge carve depth is just a full carve', () => {
    const g = filled([0, 0, 0], [3, 3, 3]);
    const r = extrude(g, Int32Array.from([1, 3, 1, 2]), -1e9)!;
    expect(r.grid.count()).toBe(64 - 4);
  });
  it('brush / brushCells refuse past the cap early and return null (never throw)', () => {
    const g = filled([0, 0, 0], [255, 0, 0]);
    expect(brush(g, 255, 0, 0, 0, true)).toBeNull();
    expect(brushCells(g, [255, 0, 0], 0, true)).toBeNull();
    expect(brushCells(g, [255, 0, 0], 3, true)!.count()).toBe(257);
    expect(brush(g, 0, 0, 0, 1, true)).toBeNull();
    expect(brush(g, 10, 0, 0, 2, true)!.count()).toBe(257);
    expect(brush(g, 10, 0, 0, 2, false)!.count()).toBe(255);
    const edge = filled([-4096, 0, 0], [-4096, 0, 0]);
    expect(brushCells(edge, [-4096, 0, 0], 1, true)).toBeNull(); // the new origin would be -4097
  });
  it('mirrorEdit uses packed keys: an edit at (0,3000,0) mirrors', () => {
    const before = filled([0, 3000, 0], [4, 3000, 0]);
    const after = filled([0, 3000, 0], [4, 3001, 0]);
    for (let x = 1; x <= 4; x++) after.set(x, 3001, 0, 0);
    const m = mirrorEdit(before, after, [4, null, null])!;
    expect(m.get(0, 3001, 0)).not.toBe(0);
    expect(m.get(4, 3001, 0)).not.toBe(0); // the reflection of the added cell
    expect(m.get(2, 3001, 0)).toBe(0);
    expect(mirrorEdit(before, after, [100000, null, null])).toBeNull();
  });
});

describe('bevel keeps its old shape', () => {
  /** the original per-face square scan */
  function oracle(g: Grid, faces: Int32Array, n: number): Grid {
    const keys = new Set<number>();
    for (let i = 0; i < faces.length; i += 4) keys.add(faceKey(faces[i], faces[i + 1], faces[i + 2], faces[i + 3]));
    const out = filled([g.x0, g.y0, g.z0], [g.x0 + g.sx - 1, g.y0 + g.sy - 1, g.z0 + g.sz - 1]);
    out.d.set(g.d);
    for (let i = 0; i < faces.length; i += 4) {
      const x = faces[i], y = faces[i + 1], z = faces[i + 2], d = faces[i + 3], v = DIRS[d];
      const a = d >> 1, [ua, va] = [(a + 1) % 3, (a + 2) % 3];
      let t = 0;
      for (; t < n; t++) {
        const r = t + 1;
        let ok = true;
        for (let du = -r; du <= r && ok; du++) for (let dv = -r; dv <= r; dv++) {
          const c = [x, y, z]; c[ua] += du; c[va] += dv;
          if (!keys.has(faceKey(c[0], c[1], c[2], d))) { ok = false; break; }
        }
        if (!ok) break;
      }
      const cut = n - t;
      for (let k = 0; k < cut; k++) out.set(x - v[0] * k, y - v[1] * k, z - v[2] * k, 0);
    }
    return out;
  }
  it('matches the square-scan result on a plateau, an L shape and a ragged selection', () => {
    const g = filled([0, 0, 0], [11, 5, 11]);
    const plateau = selectRegion(g, 5, 5, 5, 2);
    const l: number[] = [];
    for (let x = 0; x < 12; x++) for (let z = 0; z < 12; z++) if (x < 4 || z < 4) l.push(x, 5, z, 2);
    const ragged: number[] = [];
    for (let x = 0; x < 12; x++) for (let z = 0; z < 12; z++) if ((x * 7 + z * 3) % 5 !== 0) ragged.push(x, 5, z, 2);
    for (const sel of [plateau, Int32Array.from(l), Int32Array.from(ragged)]) {
      for (const n of [1, 2, 3, 5]) {
        const got = bevel(g, sel, n)!.grid;
        const want = oracle(g, sel, n);
        for (let y = -1; y <= 6; y++) for (let z = -1; z <= 12; z++) for (let x = -1; x <= 12; x++) {
          expect(got.get(x, y, z) !== 0, `n=${n} ${x},${y},${z}`).toBe(want.get(x, y, z) !== 0);
        }
      }
    }
  });
  it('a full 256 x 256 plane with amount 32 is fast', () => {
    const g = filled([0, 0, 0], [255, 3, 255]);
    const sel = selectRegion(g, 100, 3, 100, 2);
    const t0 = performance.now();
    const r = bevel(g, sel, 32);
    expect(r).not.toBeNull();
    expect(performance.now() - t0).toBeLessThan(3000);
  });
});

describe('toSculpt keeps what the object is', () => {
  const cells = (p: ShapeParams): string[] => cellSet(generate(p).cells);
  it('hidden, mirror and name survive', () => {
    const p = normalize({ ...defaultParams('BOX'), size: 3, name: 'Wing', hidden: true, mirror: { x: 4 } });
    const s = toSculpt(p);
    expect(s.name).toBe('Wing');
    expect(s.hidden).toBe(true);
    expect(s.mirror).toEqual({ x: 4 });
  });
  it('a mirrored object converts to the same cells, a hidden one stays hidden', () => {
    const base = normalize({ ...defaultParams('BOX'), size: 3, mirror: { x: 12 } });
    expect(cells(toSculpt(base))).toEqual(cells(base));
    expect(cells(base).length).toBeGreaterThan(cells({ ...base, mirror: undefined }).length);
    const hid = normalize({ ...defaultParams('BOX'), size: 3, hidden: true });
    expect(cells(toSculpt(hid))).toEqual(cells(hid));
    const part = normalize({ ...defaultParams('BOX'), size: 3,
      parts: [{ shape: normalize({ ...defaultParams('BOX'), size: 2, hidden: true, mirror: { y: 3 } }), operation: 'UNITE', x: 5, y: 0, z: 0, block: '', repeat: 1, camo: '' }] });
    const conv = normalize({ ...part, parts: [{ ...part.parts[0], shape: toSculpt(part.parts[0].shape) }] });
    expect(cells(conv)).toEqual(cells(part));
  });
});

// ------------------------------------------------------------------------------------------------ modifiers

const arr = (v: Record<string, number>): Modifier => normalizeMods([{ kind: 'array', on: true, v }])[0];
/** the original expansion into a flat list of triples */
function oldArray(g: Grid, count: number, dx: number, dy: number, dz: number): string[] {
  const set = new Set<string>();
  for (let n = 0; n < count; n++) for (let j = 0; j < g.sy; j++) for (let k = 0; k < g.sz; k++) for (let i = 0; i < g.sx; i++) {
    if (g.d[(j * g.sz + k) * g.sx + i]) set.add(`${g.x0 + i + dx * n},${g.y0 + j + dy * n},${g.z0 + k + dz * n}`);
  }
  return [...set].sort();
}
const gridCells = (g: Grid): string[] => cellSet(g.toList());

describe('modifier work limits', () => {
  it('array output matches the plain expansion (also with negative steps and overlap)', () => {
    const s = defaultParams('SPHERE'); s.size = 4;
    const base = generate(s);
    const g0 = Grid.fromList(base.cells);
    for (const [count, dx, dy, dz] of [[3, 6, 0, 0], [4, -5, 2, 0], [5, 2, 2, 2], [2, 0, 0, -9]]) {
      const p = { ...s, mods: [arr({ count, dx, dy, dz })] };
      const out = applyMods(g0, p);
      expect(gridCells(out)).toEqual(oldArray(g0, count, dx, dy, dz));
    }
  });
  it('a huge array is skipped with a reason, no throw, no giant allocation', () => {
    const g = filled([0, 0, 0], [256, 256, 256]); // radius-128 sphere's box, all solid
    const p = { ...defaultParams('SPHERE'), mods: [arr({ count: 32, dx: 6, dy: 0, dz: 0 })] };
    const t0 = performance.now();
    const r = applyModsChecked(g, p);
    expect(performance.now() - t0).toBeLessThan(2000);
    expect(r.grid).toBe(g);
    expect(r.skipped).toHaveLength(1);
    expect(r.skipped[0]).toMatchObject({ index: 0, kind: 'array' });
    expect(r.skipped[0].reason).toMatch(/too much work/);
    expect(applyMods(g, p)).toBe(g);
  });
  it('an array whose span is too big for the output limit is skipped before painting', () => {
    const g = filled([0, 0, 0], [31, 31, 31]);
    const p = { ...defaultParams('SPHERE'), mods: [arr({ count: 32, dx: 128, dy: 128, dz: 128 })] };
    const r = applyModsChecked(g, p);
    expect(r.skipped[0]?.reason).toMatch(/would cover/);
    expect(r.grid).toBe(g);
    expect(MOD_MAX_VOXELS).toBeGreaterThan(0);
  });
  it('stretch x4 on a big shape is skipped, later modifiers still run', () => {
    const g = filled([0, 0, 0], [199, 199, 199]);
    const mods = normalizeMods([
      { kind: 'stretch', on: true, v: { x: 4, y: 4, z: 4 } },
      { kind: 'array', on: true, v: { count: 2, dx: 250, dy: 0, dz: 0 } },
    ]);
    const r = applyModsChecked(g, { ...defaultParams('SPHERE'), mods });
    expect(r.skipped.map((s) => s.kind)).toEqual(['stretch']);
    expect(r.grid.sx).toBeGreaterThan(g.sx);
  });
  it('the whole stack has a budget', () => {
    const g = filled([0, 0, 0], [63, 63, 63]);
    const mods = normalizeMods(Array.from({ length: 8 }, () => ({ kind: 'array' as const, on: true, v: { count: 2, dx: 0, dy: 0, dz: 1 } })));
    // 8 doublings of overlapping copies stay tiny; only a runaway sum trips the budget
    const r = applyModsChecked(g, { ...defaultParams('SPHERE'), mods });
    expect(r.skipped).toEqual([]);
  });
  it('mirror and extrude still match their old results on a small shape', () => {
    const s = defaultParams('SPHERE'); s.size = 3;
    const g0 = Grid.fromList(generate(s).cells);
    const m = applyMods(g0, { ...s, mods: normalizeMods([{ kind: 'mirror', on: true, v: { x: 1, y: 0, z: 1, mode: 0 } }]) });
    expect(m.count()).toBe(g0.count() * 4);
    const e = applyMods(g0, { ...s, mods: normalizeMods([{ kind: 'extrude', on: true, v: { axis: 1, side: 2, length: 3, depth: 1, taper: 0 } }]) });
    expect(e.count()).toBeGreaterThan(g0.count());
  });
});

// ------------------------------------------------------------------------------------------------ promote

describe('promotePart keeps materials and geometry', () => {
  /** per absolute cell: which block override applies */
  const materials = (p: ShapeParams): string[] => {
    const r = generate(p);
    const out: string[] = [];
    for (let i = 0; i < r.labels.length; i++) {
      const l = r.labels[i];
      out.push(`${r.cells[i * 3]},${r.cells[i * 3 + 1]},${r.cells[i * 3 + 2]}|${l < 0 ? '' : p.parts[l].block}`);
    }
    return out.sort();
  };
  const rel = (list: string[]): string[] => {
    const lo = [Infinity, Infinity, Infinity];
    const parsed = list.map((s) => { const [c, b] = s.split('|'); const v = c.split(',').map(Number); for (let a = 0; a < 3; a++) lo[a] = Math.min(lo[a], v[a]); return { v, b }; });
    return parsed.map(({ v, b }) => `${v[0] - lo[0]},${v[1] - lo[1]},${v[2] - lo[2]}|${b}`).sort();
  };
  const make = (): ShapeParams => normalize({
    ...defaultParams('SPHERE'), size: 6,
    parts: [
      { shape: { ...defaultParams('SPHERE'), size: 4 }, operation: 'UNITE', x: 7, y: 2, z: -3, block: '', repeat: 1, camo: '' },
      { shape: { ...defaultParams('BOX'), size: 3 }, operation: 'UNITE', x: -5, y: 4, z: 6, block: 'minecraft:gold_block', repeat: 1, camo: '' },
    ],
  });
  it('a swap keeps cells AND each cell\'s material', () => {
    const p = make();
    const q = promotePart(p, 0, true);
    expect(rel(materials(q))).toEqual(rel(materials(p)));
    expect(q.parts.find((x) => x.block === 'minecraft:gold_block')).toBeDefined();
  });
  it('refuses a part with its own block or camo (the main slot cannot hold one)', () => {
    const p = make();
    expect(promoteBlocker(p, 1)).toMatch(/own block/);
    expect(() => promotePart(p, 1, true)).toThrow(/own block/);
    const c = make(); c.parts[0].camo = 'minecraft:stone';
    expect(promoteBlocker(c, 0)).toMatch(/camouflage/);
    expect(promoteBlocker(make(), 0)).toBeNull();
  });
  it('keeps the chosen shape\'s own orientation and the build does not move', () => {
    const p = normalize({
      ...defaultParams('SPHERE'), size: 5,
      parts: [{ shape: { ...defaultParams('ARCH'), size: 5, orientation: 'UPRIGHT_EW' }, operation: 'UNITE', x: 8, y: 0, z: 0, block: '', repeat: 1, camo: '' }],
    });
    const q = promotePart(p, 0, true);
    expect(q.orientation).toBe('UPRIGHT_EW');
    expect(q.parts[0].shape.orientation).toBe(p.orientation);
    expect(rel(materials(q))).toEqual(rel(materials(p)));
  });
  it('refuses when re-basing would push another part past the +-512 limit', () => {
    const p = normalize({
      ...defaultParams('SPHERE'), size: 4,
      parts: [
        { shape: { ...defaultParams('SPHERE'), size: 2 }, operation: 'UNITE', x: 400, y: 0, z: 0, block: '', repeat: 1, camo: '' },
        { shape: { ...defaultParams('SPHERE'), size: 2 }, operation: 'UNITE', x: -400, y: 0, z: 0, block: '', repeat: 1, camo: '' },
      ],
    });
    expect(promoteBlocker(p, 0)).toMatch(/512/);
    expect(() => promotePart(p, 0, false)).toThrow(/512/);
    p.parts[1].x = -100;
    expect(promoteBlocker(p, 0)).toBeNull();
  });
});
