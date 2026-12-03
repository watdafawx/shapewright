import { describe, it, expect } from 'vitest';
import { buildMesh, buildGridMesh, buildEdgeIndices, FACE_CORNERS, type MeshData } from '../src/render/mesh';
import { makePaletteTable } from '../src/render/style';

function cellsOf(list: number[][]): Int32Array {
  return Int32Array.from(list.flat());
}

/** All unit faces of a mesh as strings "axis:sign:x:y:z:id" in world coords (voxel the face belongs to). */
function unitFaces(m: MeshData): Set<string> {
  const out = new Set<string>();
  const P = m.positions, C = m.colors, I = m.indices;
  for (let q = 0; q < I.length; q += 6) {
    const vs = new Set([I[q], I[q + 1], I[q + 2], I[q + 3], I[q + 4], I[q + 5]]);
    const pts = [...vs].map((i) => [P[i * 3] + m.origin[0], P[i * 3 + 1] + m.origin[1], P[i * 3 + 2] + m.origin[2]]);
    expect(pts.length).toBe(4);
    const mn = [0, 1, 2].map((k) => Math.min(...pts.map((p) => p[k])));
    const mx = [0, 1, 2].map((k) => Math.max(...pts.map((p) => p[k])));
    const flat = [0, 1, 2].filter((k) => mn[k] === mx[k]);
    expect(flat.length).toBe(1);
    const a = flat[0];
    // normal from the first triangle
    const A = [I[q], I[q + 1], I[q + 2]].map((i) => [P[i * 3], P[i * 3 + 1], P[i * 3 + 2]]);
    const e1 = [0, 1, 2].map((k) => A[1][k] - A[0][k]);
    const e2 = [0, 1, 2].map((k) => A[2][k] - A[0][k]);
    const cr = [e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0]];
    const sign = Math.sign(cr[a]);
    expect(sign).not.toBe(0);
    const u = (a + 1) % 3, v = (a + 2) % 3;
    const colorKey = `${C[I[q] * 4]},${C[I[q] * 4 + 1]},${C[I[q] * 4 + 2]}`;
    for (let i = mn[u]; i < mx[u]; i++) {
      for (let j = mn[v]; j < mx[v]; j++) {
        const c = [0, 0, 0];
        c[a] = mn[a] - (sign > 0 ? 1 : 0); c[u] = i; c[v] = j;
        out.add(`${a}:${sign}:${c.join(',')}:${colorKey}`);
      }
    }
  }
  return out;
}

function sphereCells(r: number, hollow: boolean): { cells: Int32Array; labels: Int16Array } {
  const list: number[] = [];
  const lab: number[] = [];
  for (let y = -r; y <= r; y++) for (let z = -r; z <= r; z++) for (let x = -r; x <= r; x++) {
    const d = Math.sqrt(x * x + y * y + z * z);
    if (d > r + 0.5) continue;
    if (hollow && d < r - 1) continue;
    list.push(x, y, z);
    lab.push(x > 0 && y > 0 ? 0 : -1);
  }
  return { cells: Int32Array.from(list), labels: Int16Array.from(lab) };
}

describe('buildMesh', () => {
  it('single cube = 6 faces, 24 verts, 36 indices', () => {
    for (const greedy of [false, true]) {
      const m = buildMesh(cellsOf([[3, 4, 5]]), null, { greedy });
      expect(m.quadCount).toBe(6);
      expect(m.vertexCount).toBe(24);
      expect(m.indices.length).toBe(36);
      expect(m.cellCount).toBe(1);
      expect(m.bounds.min).toEqual([3, 4, 5]);
      expect(m.bounds.max).toEqual([4, 5, 6]);
    }
  });

  it('two adjacent cubes = 10 faces (non-greedy), 6 merged quads (greedy)', () => {
    const c = cellsOf([[0, 0, 0], [1, 0, 0]]);
    expect(buildMesh(c, null).quadCount).toBe(10);
    expect(buildMesh(c, null, { greedy: true }).quadCount).toBe(6);
  });

  it('two cubes with different labels do not merge', () => {
    const c = cellsOf([[0, 0, 0], [1, 0, 0]]);
    const m = buildMesh(c, Int16Array.from([-1, 0]), { greedy: true });
    expect(m.quadCount).toBe(10);
  });

  it('triangle winding matches the face normal and quads are axis aligned', () => {
    const m = buildMesh(cellsOf([[0, 0, 0]]), null);
    const faces = unitFaces(m);
    expect(faces.size).toBe(6);
    const normals = new Set([...faces].map((s) => s.split(':').slice(0, 2).join(':')));
    expect(normals).toEqual(new Set(['0:1', '0:-1', '1:1', '1:-1', '2:1', '2:-1']));
  });

  it('face corner table is consistent: v0,v1 on one edge, CCW', () => {
    for (let f = 0; f < 6; f++) {
      const p = (c: number) => [0, 1, 2].map((k) => FACE_CORNERS[(f * 4 + c) * 3 + k]);
      const e1 = [0, 1, 2].map((k) => p(1)[k] - p(0)[k]);
      const e2 = [0, 1, 2].map((k) => p(2)[k] - p(0)[k]);
      const cr = [e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0]];
      const a = f >> 1, sign = f & 1 ? -1 : 1;
      expect(cr[a] * sign).toBeGreaterThan(0);
    }
  });

  it('greedy and non-greedy cover the same unit faces (sphere, multi-label)', () => {
    const { cells, labels } = sphereCells(9, false);
    const a = unitFaces(buildMesh(cells, labels));
    const b = unitFaces(buildMesh(cells, labels, { greedy: true }));
    expect(b).toEqual(a);
    const ga = buildMesh(cells, labels), gb = buildMesh(cells, labels, { greedy: true });
    expect(gb.quadCount).toBeLessThan(ga.quadCount);
  });

  it('greedy and non-greedy match with AO on, and with a hollow shape', () => {
    const { cells, labels } = sphereCells(8, true);
    for (const ao of [false, true]) {
      const a = unitFaces(buildMesh(cells, labels, { ao }));
      const b = unitFaces(buildMesh(cells, labels, { greedy: true, ao }));
      // with AO, faces with non-flat AO stay 1x1; colours of merged quads are flat so keys match per face only if
      // the vertex 0 colour is equal: compare without colour
      const strip = (s: Set<string>) => new Set([...s].map((x) => x.split(':').slice(0, 3).join(':')));
      expect(strip(b)).toEqual(strip(a));
    }
  });

  it('face count equals brute-force exposed faces', () => {
    const { cells } = sphereCells(7, true);
    const set = new Set<string>();
    for (let i = 0; i < cells.length; i += 3) set.add(`${cells[i]},${cells[i + 1]},${cells[i + 2]}`);
    let faces = 0;
    const D = [[1, 0, 0], [-1, 0, 0], [0, 1, 0], [0, -1, 0], [0, 0, 1], [0, 0, -1]];
    for (const s of set) {
      const [x, y, z] = s.split(',').map(Number);
      for (const d of D) if (!set.has(`${x + d[0]},${y + d[1]},${z + d[2]}`)) faces++;
    }
    expect(buildMesh(cells, null).quadCount).toBe(faces);
  });

  it('negative coordinates, duplicate cells and empty input', () => {
    const m = buildMesh(cellsOf([[-5, -2, -9], [-5, -2, -9]]), null);
    expect(m.cellCount).toBe(1);
    expect(m.quadCount).toBe(6);
    expect(m.origin).toEqual([-6, -3, -10]);
    const e = buildMesh(new Int32Array(0), new Int16Array(0));
    expect(e.quadCount).toBe(0);
    expect(e.indices.length).toBe(0);
  });

  it('bakes shading: top is brighter than bottom; AO darkens inner corners', () => {
    const m = buildMesh(cellsOf([[0, 0, 0]]), null);
    const top = faceColor(m, 2), bottom = faceColor(m, 3);
    expect(top).toBeGreaterThan(bottom);
    const flat = buildMesh(cellsOf([[0, 0, 0]]), null, { shade: false });
    expect(faceColor(flat, 2)).toBe(faceColor(flat, 3));
    // L shape: the floor next to a wall gets an occluded vertex
    const L = cellsOf([[0, 0, 0], [1, 0, 0], [1, 1, 0]]);
    const noAo = buildMesh(L, null), withAo = buildMesh(L, null, { ao: true });
    expect(withAo.quadCount).toBe(noAo.quadCount);
    let darker = 0;
    for (let i = 0; i < noAo.colors.length; i += 4) if (withAo.colors[i] < noAo.colors[i]) darker++;
    expect(darker).toBeGreaterThan(0);
  });

  it('edge indices cover every quad', () => {
    const m = buildMesh(cellsOf([[0, 0, 0]]), null);
    const e = buildEdgeIndices(m.vertexCount);
    expect(e.length).toBe(m.quadCount * 8);
    expect(Math.max(...e)).toBe(m.vertexCount - 1);
  });

  it('too big a volume throws instead of allocating', () => {
    expect(() => buildMesh(cellsOf([[0, 0, 0], [5000, 5000, 5000]]), null)).toThrow();
  });

  it('large coordinates fall back to Float32 positions', () => {
    const m = buildMesh(cellsOf([[0, 0, 0], [40000, 0, 0]]), null, { maxVolume: 1e9 });
    expect(m.positions).toBeInstanceOf(Float32Array);
    expect(m.quadCount).toBe(12);
  });
});

function faceColor(m: MeshData, face: number): number {
  // quads are emitted in face order for a single cube: +X,-X,+Y,-Y,+Z,-Z
  return m.colors[face * 4 * 4];
}

describe('buildGridMesh', () => {
  const palette = ['minecraft:air', 'minecraft:stone', 'minecraft:oak_planks', 'minecraft:cave_air'];

  it('culls against air, hides air-like palette entries, offsets by origin', () => {
    // 3x1x1: stone, cave_air, planks
    const voxels = Uint16Array.from([1, 3, 2]);
    const { table, visible } = makePaletteTable(palette);
    const m = buildGridMesh([10, 20, 30], [3, 1, 1], voxels, table, { visible });
    expect(m.cellCount).toBe(2);
    expect(m.quadCount).toBe(12);
    expect(m.bounds.min).toEqual([10, 20, 30]);
    expect(m.bounds.max).toEqual([13, 21, 31]);
    expect(m.idKind).toBe('palette');
  });

  it('adjacent different blocks cull the shared faces', () => {
    const voxels = Uint16Array.from([1, 2]);
    const { table, visible } = makePaletteTable(palette);
    const m = buildGridMesh([0, 0, 0], [2, 1, 1], voxels, table, { visible });
    expect(m.quadCount).toBe(10);
  });

  it('emits atlas UVs per face from tiles, -1 where there is none', () => {
    const voxels = Uint16Array.from([1]);
    const { table, visible } = makePaletteTable(palette, (s) => s.endsWith('stone') ? { color: 0x888888, tiles: [5, 6, 7] } : undefined, { cols: 4, rows: 4 });
    const m = buildGridMesh([0, 0, 0], [1, 1, 1], voxels, table, { visible });
    expect(m.uvs).not.toBeNull();
    // +Y face is quad index 2: tile 5 -> col 1,row 1 -> u in [0.25,0.5], v in [0.5,0.75]
    const u = m.uvs!;
    const q = 2 * 4;
    const us = [0, 1, 2, 3].map((i) => u[(q + i) * 2]);
    const vs = [0, 1, 2, 3].map((i) => u[(q + i) * 2 + 1]);
    expect(Math.min(...us)).toBeCloseTo(0.25); expect(Math.max(...us)).toBeCloseTo(0.5);
    expect(Math.min(...vs)).toBeCloseTo(0.5); expect(Math.max(...vs)).toBeCloseTo(0.75);
    // textured meshes never greedy-merge
    const g = buildGridMesh([0, 0, 0], [1, 1, 1], voxels, table, { visible, greedy: true });
    expect(g.quadCount).toBe(6);
  });

  it('faces without a tile in a textured mesh get u = -1', () => {
    const voxels = Uint16Array.from([2]);
    const { table, visible } = makePaletteTable(palette, (s) => s.endsWith('stone') ? { color: 0, tiles: [1, 1, 1] } : undefined, { cols: 2, rows: 2 });
    const m = buildGridMesh([0, 0, 0], [1, 1, 1], voxels, table, { visible });
    for (let i = 0; i < m.vertexCount; i++) expect(m.uvs![i * 2]).toBe(-1);
  });
});

describe('mesh performance', () => {
  function hollowSphere(size: number): Int32Array {
    const r = size / 2;
    const list: number[] = [];
    const ri = r - 1;
    for (let y = 0; y < size; y++) for (let z = 0; z < size; z++) for (let x = 0; x < size; x++) {
      const dx = x + 0.5 - r, dy = y + 0.5 - r, dz = z + 0.5 - r;
      const d2 = dx * dx + dy * dy + dz * dz;
      if (d2 <= r * r && d2 >= ri * ri) list.push(x, y, z);
    }
    return Int32Array.from(list);
  }

  it('size-256 hollow sphere', () => {
    const cells = hollowSphere(256);
    const t0 = performance.now();
    const flat = buildMesh(cells, null);
    const t1 = performance.now();
    const greedy = buildMesh(cells, null, { greedy: true });
    const t2 = performance.now();
    const ao = buildMesh(cells, null, { ao: true });
    const t3 = performance.now();
    const gao = buildMesh(cells, null, { greedy: true, ao: true });
    const t4 = performance.now();
    console.log(`hollow sphere 256: ${cells.length / 3} cells; plain ${flat.quadCount} quads ${(t1 - t0).toFixed(0)} ms; ` +
      `greedy ${greedy.quadCount} quads ${(t2 - t1).toFixed(0)} ms; ao ${ao.quadCount} ${(t3 - t2).toFixed(0)} ms; greedy+ao ${gao.quadCount} ${(t4 - t3).toFixed(0)} ms`);
    expect(t1 - t0).toBeLessThan(1500);
    expect(t2 - t1).toBeLessThan(1500);
    expect(greedy.quadCount).toBeLessThan(flat.quadCount);
  });

  it('solid 100^3 cube', () => {
    const n = 100;
    const cells = new Int32Array(n * n * n * 3);
    let k = 0;
    for (let y = 0; y < n; y++) for (let z = 0; z < n; z++) for (let x = 0; x < n; x++) { cells[k++] = x; cells[k++] = y; cells[k++] = z; }
    const t0 = performance.now();
    const m = buildMesh(cells, null);
    const t1 = performance.now();
    const g = buildMesh(cells, null, { greedy: true });
    const t2 = performance.now();
    console.log(`solid 100^3: ${n ** 3} cells; plain ${m.quadCount} quads ${(t1 - t0).toFixed(0)} ms; greedy ${g.quadCount} quads ${(t2 - t1).toFixed(0)} ms`);
    expect(m.quadCount).toBe(6 * n * n);
    expect(g.quadCount).toBe(6);
    expect(t1 - t0).toBeLessThan(1500);
  });

  it('1M visible-surface cells (heightfield terrain)', () => {
    const n = 1000;
    const cells = new Int32Array(n * n * 3);
    let k = 0;
    for (let z = 0; z < n; z++) for (let x = 0; x < n; x++) {
      cells[k++] = x; cells[k++] = Math.round(20 + 10 * Math.sin(x / 23) * Math.cos(z / 31) + 4 * Math.sin((x + z) / 7)); cells[k++] = z;
    }
    const t0 = performance.now();
    const m = buildMesh(cells, null);
    const t1 = performance.now();
    const g = buildMesh(cells, null, { greedy: true });
    const t2 = performance.now();
    console.log(`terrain 1000x1000: ${n * n} surface cells; plain ${m.quadCount} quads ${(t1 - t0).toFixed(0)} ms; greedy ${g.quadCount} quads ${(t2 - t1).toFixed(0)} ms`);
    expect(t1 - t0).toBeLessThan(2500);
  });
});
