// Pure voxel meshing for the Shapewright viewer. No DOM, no three: safe to run inside the generation worker.
//
// Pipeline: cells (x,y,z triples) or a BlockGrid -> dense padded id grid (Uint16, 1 voxel of air border, so
// neighbour tests need no bounds checks) -> face-culled quads (optionally greedy-merged) -> typed arrays.
//
// Vertex layout (same for every quad): 4 vertices v0..v3, CCW seen from outside, triangles (0,1,2)+(0,2,3)
// (or (1,2,3)+(1,3,0) when the AO diagonal is flipped). Positions are in *grid* coordinates:
// world = position + MeshData.origin.

export type Vec3 = [number, number, number];

export interface MeshOptions {
  /** merge coplanar same-colour faces into big quads (flat colours only; ignored when tiles are used). Default false. */
  greedy?: boolean;
  /** bake per-vertex ambient occlusion. Default false. */
  ao?: boolean;
  /** bake a per-face brightness by normal (fake lighting). Default true. */
  shade?: boolean;
  /** refuse bounding volumes (padded voxels) bigger than this. Default 2^27 (a 256 MB id grid). */
  maxVolume?: number;
}

export interface MeshData {
  /** 3 per vertex, in grid coordinates (world = value + origin). Int16Array unless an extent exceeds 32767. */
  positions: Int16Array | Float32Array;
  /** RGBA, 4 per vertex, normalized bytes (alpha is always 255). Shading is already baked in. */
  colors: Uint8Array;
  /** block id per vertex (the quad's voxel id: label + 2 for cells, palette index for grids), for the viewer's highlight */
  vertexIds: Uint16Array;
  /** 2 per vertex (atlas UVs, u = -1 where a face has no tile), only when a tile table was given. */
  uvs: Float32Array | null;
  /** 6 per quad (2 triangles); vertices of quad q are 4q..4q+3. */
  indices: Uint32Array;
  /** world coordinate of grid index (0,0,0) = bounds.min - 1 */
  origin: Vec3;
  /** world bounds of the content: inclusive min, exclusive max */
  bounds: { min: Vec3; max: Vec3 };
  /** padded grid dimensions W,H,D; index = x + W * (z + D * y) */
  dims: Vec3;
  /** padded id grid (0 = empty). For cells: label + 2 (MAIN=-1 -> 1). For grids: palette index. Kept for picking. */
  ids: Uint16Array;
  idKind: 'label' | 'palette';
  /** distinct occupied voxels */
  cellCount: number;
  quadCount: number;
  vertexCount: number;
  buildMs: number;
}

/** Colour/tile lookup by voxel id. */
export interface FaceTable {
  /** 0xRRGGBB per id (flat colour; used where a face has no tile) */
  colors: Uint32Array;
  /** 0xRRGGBB multiplier per id for faces that do have a tile (default white) */
  tints?: Uint32Array;
  /** 3 per id: [top, side, bottom] tile index (row-major in the atlas grid), -1 = none */
  tiles?: Int16Array;
  /** atlas grid size in tiles (needed when `tiles` is given) */
  tileCols?: number;
  tileRows?: number;
}

export const MAX_VOLUME_DEFAULT = 1 << 27;

/** Fake lighting per face: +X, -X, +Y(top), -Y(bottom), +Z, -Z. */
export const FACE_SHADE = [0.72, 0.72, 1.0, 0.5, 0.86, 0.86];
/** Brightness for ambient occlusion levels 0 (fully occluded corner) .. 3 (open). */
export const AO_BRIGHTNESS = [0.5, 0.68, 0.84, 1.0];

/** Corner offsets (x,y,z in {0,1}) of the 4 vertices of each face, CCW from outside. Faces: +X,-X,+Y,-Y,+Z,-Z. */
export const FACE_CORNERS = new Int8Array([
  1, 0, 1, 1, 0, 0, 1, 1, 0, 1, 1, 1, // +X
  0, 0, 0, 0, 0, 1, 0, 1, 1, 0, 1, 0, // -X
  0, 1, 1, 1, 1, 1, 1, 1, 0, 0, 1, 0, // +Y
  0, 0, 0, 1, 0, 0, 1, 0, 1, 0, 0, 1, // -Y
  0, 0, 1, 1, 0, 1, 1, 1, 1, 0, 1, 1, // +Z
  1, 0, 0, 0, 0, 0, 0, 1, 0, 1, 1, 0, // -Z
]);

/** Default colours by label: index = label + 1 (MAIN first, then parts). 0xRRGGBB */
export const DEFAULT_LABEL_COLORS: readonly number[] = [
  0x8fb3d9, // MAIN
  0xe07a5f, 0x81b29a, 0xf2cc8f, 0xb57edc, 0x6fcf97, 0xf2994a, 0x56ccf2, 0xeb5757,
  0xc9ada7, 0xa3c4f3, 0xb5e48c, 0xffd166, 0xef476f, 0x06d6a0, 0x118ab2, 0xd4a373,
];

export function defaultLabelColor(label: number): number {
  const i = label + 1;
  return DEFAULT_LABEL_COLORS[i >= 0 && i < DEFAULT_LABEL_COLORS.length ? i : 1 + ((i - 1) % 16 + 16) % 16];
}

/** Face table for cell meshes: id = label + 2. `colors[i]` is the colour of label i - 1 (i.e. MAIN = index 0). */
export function labelFaceTable(maxLabel: number, colors?: ArrayLike<number>): FaceTable {
  const n = Math.max(2, maxLabel + 3);
  const c = new Uint32Array(n);
  for (let id = 1; id < n; id++) {
    const label = id - 2;
    c[id] = colors && label + 1 < colors.length ? (colors[label + 1] as number) : defaultLabelColor(label);
  }
  return { colors: c };
}

/** Quad edge list (4 lines per quad, 8 indices) over the mesh's vertices, for an outline overlay. */
export function buildEdgeIndices(vertexCount: number): Uint32Array {
  const quads = vertexCount >> 2;
  const e = new Uint32Array(quads * 8);
  for (let q = 0, o = 0; q < quads; q++) {
    const v = q << 2;
    e[o++] = v; e[o++] = v + 1;
    e[o++] = v + 1; e[o++] = v + 2;
    e[o++] = v + 2; e[o++] = v + 3;
    e[o++] = v + 3; e[o++] = v;
  }
  return e;
}

export function meshTransferables(m: MeshData): ArrayBuffer[] {
  const out: ArrayBuffer[] = [m.positions.buffer as ArrayBuffer, m.colors.buffer as ArrayBuffer,
    m.indices.buffer as ArrayBuffer, m.ids.buffer as ArrayBuffer];
  if (m.uvs) out.push(m.uvs.buffer as ArrayBuffer);
  if (m.vertexIds) out.push(m.vertexIds.buffer as ArrayBuffer);
  return out;
}

const EMPTY_VOLUME_ERR = 'voxel bounding volume too large to mesh';

/**
 * Mesh a set of cells. `labels` (MAIN=-1 or part index, one per cell) picks the colour; pass null for all MAIN.
 * `opts.colors` overrides the label colours, index = label + 1.
 */
export function buildMesh(
  cells: Int32Array,
  labels: Int16Array | null,
  opts: MeshOptions & { colors?: ArrayLike<number> } = {},
): MeshData {
  const t0 = now();
  const n = (cells.length / 3) | 0;
  if (n === 0) return emptyMesh(t0, 'label');
  let minX = cells[0], minY = cells[1], minZ = cells[2], maxX = minX, maxY = minY, maxZ = minZ;
  let maxLabel = -1;
  for (let i = 0, k = 0; i < n; i++, k += 3) {
    const x = cells[k], y = cells[k + 1], z = cells[k + 2];
    if (x < minX) minX = x; else if (x > maxX) maxX = x;
    if (y < minY) minY = y; else if (y > maxY) maxY = y;
    if (z < minZ) minZ = z; else if (z > maxZ) maxZ = z;
    if (labels && labels[i] > maxLabel) maxLabel = labels[i];
  }
  const W = maxX - minX + 3, H = maxY - minY + 3, D = maxZ - minZ + 3;
  if (W * H * D > (opts.maxVolume ?? MAX_VOLUME_DEFAULT)) throw new Error(EMPTY_VOLUME_ERR + ` (${W}x${H}x${D})`);
  const ids = new Uint16Array(W * H * D);
  const sy = W * D;
  let count = 0;
  for (let i = 0, k = 0; i < n; i++, k += 3) {
    const idx = (cells[k] - minX + 1) + W * (cells[k + 2] - minZ + 1) + sy * (cells[k + 1] - minY + 1);
    if (ids[idx] === 0) count++;
    const l = labels ? labels[i] : -1;
    ids[idx] = l < -1 ? 1 : l + 2;
  }
  const origin: Vec3 = [minX - 1, minY - 1, minZ - 1];
  const bounds = { min: [minX, minY, minZ] as Vec3, max: [maxX + 1, maxY + 1, maxZ + 1] as Vec3 };
  return meshFromIds(ids, W, H, D, origin, bounds, count, labelFaceTable(maxLabel, opts.colors), 'label', opts, t0);
}

/**
 * Mesh a BlockGrid (voxels = palette indices, x fastest, then z, then y). `table` is indexed by palette index;
 * `visible[i] = 0` hides a palette entry (air-like). Index 0 is always hidden.
 */
export function buildGridMesh(
  origin: Vec3,
  size: Vec3,
  voxels: Uint16Array,
  table: FaceTable,
  opts: MeshOptions & { visible?: Uint8Array } = {},
): MeshData {
  const t0 = now();
  const [sx, sy, sz] = size;
  // tight bounding box of visible voxels
  const vis = opts.visible;
  let minX = sx, minY = sy, minZ = sz, maxX = -1, maxY = -1, maxZ = -1;
  for (let y = 0, i = 0; y < sy; y++) {
    for (let z = 0; z < sz; z++) {
      for (let x = 0; x < sx; x++, i++) {
        const v = voxels[i];
        if (v === 0 || (vis && vis[v] === 0)) continue;
        if (x < minX) minX = x; if (x > maxX) maxX = x;
        if (y < minY) minY = y; if (y > maxY) maxY = y;
        if (z < minZ) minZ = z; if (z > maxZ) maxZ = z;
      }
    }
  }
  if (maxX < 0) return emptyMesh(t0, 'palette');
  const W = maxX - minX + 3, H = maxY - minY + 3, D = maxZ - minZ + 3;
  if (W * H * D > (opts.maxVolume ?? MAX_VOLUME_DEFAULT)) throw new Error(EMPTY_VOLUME_ERR + ` (${W}x${H}x${D})`);
  const ids = new Uint16Array(W * H * D);
  let count = 0;
  for (let y = minY; y <= maxY; y++) {
    for (let z = minZ; z <= maxZ; z++) {
      let src = minX + sx * (z + sz * y);
      let dst = 1 + W * (z - minZ + 1) + W * D * (y - minY + 1);
      for (let x = minX; x <= maxX; x++, src++, dst++) {
        const v = voxels[src];
        if (v === 0 || (vis && vis[v] === 0)) continue;
        ids[dst] = v;
        count++;
      }
    }
  }
  const o: Vec3 = [origin[0] + minX - 1, origin[1] + minY - 1, origin[2] + minZ - 1];
  const bounds = {
    min: [origin[0] + minX, origin[1] + minY, origin[2] + minZ] as Vec3,
    max: [origin[0] + maxX + 1, origin[1] + maxY + 1, origin[2] + maxZ + 1] as Vec3,
  };
  return meshFromIds(ids, W, H, D, o, bounds, count, table, 'palette', opts, t0);
}

function now(): number {
  return typeof performance !== 'undefined' ? performance.now() : Date.now();
}

function emptyMesh(t0: number, kind: 'label' | 'palette'): MeshData {
  return {
    positions: new Int16Array(0), colors: new Uint8Array(0), vertexIds: new Uint16Array(0), uvs: null, indices: new Uint32Array(0),
    origin: [0, 0, 0], bounds: { min: [0, 0, 0], max: [0, 0, 0] }, dims: [0, 0, 0], ids: new Uint16Array(0),
    idKind: kind, cellCount: 0, quadCount: 0, vertexCount: 0, buildMs: now() - t0,
  };
}

/** Core mesher over a padded id grid. */
export function meshFromIds(
  ids: Uint16Array, W: number, H: number, D: number,
  origin: Vec3, bounds: { min: Vec3; max: Vec3 }, cellCount: number,
  table: FaceTable, idKind: 'label' | 'palette', opts: MeshOptions, t0 = now(),
): MeshData {
  const tiles = table.tiles ?? null;
  const tileCols = table.tileCols ?? 1, tileRows = table.tileRows ?? 1;
  const colors = table.colors;
  const tints = table.tints ?? null;
  const greedy = !!opts.greedy && !tiles;
  const useAO = !!opts.ao;
  const shade = opts.shade !== false;

  const stY = W * D, stZ = W;
  const strides = [1, stY, stZ];
  const dims = [W, H, D];
  const nOff = [1, -1, stY, -stY, stZ, -stZ];

  // per face / vertex: offsets of [side1, side2, corner] neighbour voxels for ambient occlusion
  const aoOff = new Int32Array(6 * 4 * 3);
  for (let f = 0; f < 6; f++) {
    const a = f >> 1, sign = (f & 1) ? -1 : 1;
    const u = (a + 1) % 3, v = (a + 2) % 3;
    for (let c = 0; c < 4; c++) {
      const o = (f * 4 + c) * 3;
      const du = FACE_CORNERS[o + u] ? 1 : -1, dv = FACE_CORNERS[o + v] ? 1 : -1;
      const base = sign * strides[a];
      aoOff[o] = base + du * strides[u];
      aoOff[o + 1] = base + dv * strides[v];
      aoOff[o + 2] = base + du * strides[u] + dv * strides[v];
    }
  }

  const bigPos = Math.max(W, H, D) > 32000;
  const withUV = !!tiles;

  // ---- output buffers (growable) ----
  let capQ = 0;
  let P: Int16Array | Float32Array = bigPos ? new Float32Array(0) : new Int16Array(0);
  let C = new Uint8Array(0);
  let V = new Uint16Array(0);
  let U: Float32Array | null = withUV ? new Float32Array(0) : null;
  let I = new Uint32Array(0);
  let vc = 0, ic = 0;

  function reserve(quads: number): void {
    capQ = quads;
    const nv = quads * 4;
    const P2 = bigPos ? new Float32Array(nv * 3) : new Int16Array(nv * 3);
    P2.set(P.subarray(0, vc * 3)); P = P2;
    const C2 = new Uint8Array(nv * 4); C2.set(C.subarray(0, vc * 4)); C = C2;
    const V2 = new Uint16Array(nv); V2.set(V.subarray(0, vc)); V = V2;
    if (withUV) { const U2 = new Float32Array(nv * 2); U2.set(U!.subarray(0, vc * 2)); U = U2; }
    const I2 = new Uint32Array(quads * 6); I2.set(I.subarray(0, ic)); I = I2;
  }

  const co = new Int32Array(3);

  function emitQuad(f: number, plane: number, u0: number, w: number, v0: number, h: number, id: number, pack: number): void {
    if (vc + 4 > capQ * 4) reserve(Math.max(1024, capQ * 2));
    const a = f >> 1, u = (a + 1) % 3, v = (a + 2) % 3;
    let tile = -1;
    if (tiles) tile = tiles[id * 3 + (f === 2 ? 0 : f === 3 ? 2 : 1)];
    const col = tile >= 0 ? (tints ? tints[id] : 0xffffff) : colors[id];
    const sh = shade ? FACE_SHADE[f] : 1;
    const r0 = ((col >> 16) & 255) * sh, g0 = ((col >> 8) & 255) * sh, b0 = (col & 255) * sh;
    let tu0 = 0, tu1 = 0, tv0 = 0, tv1 = 0;
    if (tile >= 0) {
      const tc = tile % tileCols, tr = (tile / tileCols) | 0;
      tu0 = tc / tileCols; tu1 = (tc + 1) / tileCols;
      tv1 = 1 - tr / tileRows; tv0 = 1 - (tr + 1) / tileRows;
    }
    co[a] = plane;
    for (let c = 0; c < 4; c++) {
      const o = (f * 4 + c) * 3;
      co[u] = u0 + FACE_CORNERS[o + u] * w;
      co[v] = v0 + FACE_CORNERS[o + v] * h;
      const vi = vc + c;
      V[vi] = id;
      P[vi * 3] = co[0]; P[vi * 3 + 1] = co[1]; P[vi * 3 + 2] = co[2];
      const k = useAO ? AO_BRIGHTNESS[(pack >> (c << 1)) & 3] : 1;
      C[vi * 4] = (r0 * k + 0.5) | 0; C[vi * 4 + 1] = (g0 * k + 0.5) | 0; C[vi * 4 + 2] = (b0 * k + 0.5) | 0; C[vi * 4 + 3] = 255;
      if (U) {
        if (tile >= 0) {
          U[vi * 2] = (c === 0 || c === 3) ? tu0 : tu1;
          U[vi * 2 + 1] = c < 2 ? tv0 : tv1;
        } else { U[vi * 2] = -1; U[vi * 2 + 1] = -1; }
      }
    }
    const b = vc;
    if (useAO && ((pack & 3) + ((pack >> 4) & 3)) > (((pack >> 2) & 3) + ((pack >> 6) & 3))) {
      I[ic++] = b + 1; I[ic++] = b + 2; I[ic++] = b + 3; I[ic++] = b + 1; I[ic++] = b + 3; I[ic++] = b;
    } else {
      I[ic++] = b; I[ic++] = b + 1; I[ic++] = b + 2; I[ic++] = b; I[ic++] = b + 2; I[ic++] = b + 3;
    }
    vc += 4;
  }

  /** packed AO of the 4 vertices of face f of the voxel at idx (2 bits each) */
  function aoPack(idx: number, f: number): number {
    let pack = 0;
    for (let c = 0; c < 4; c++) {
      const o = (f * 4 + c) * 3;
      const s1 = ids[idx + aoOff[o]] !== 0 ? 1 : 0;
      const s2 = ids[idx + aoOff[o + 1]] !== 0 ? 1 : 0;
      const cc = ids[idx + aoOff[o + 2]] !== 0 ? 1 : 0;
      const ao = (s1 && s2) ? 0 : 3 - (s1 + s2 + cc);
      pack |= ao << (c << 1);
    }
    return pack;
  }

  if (!greedy) {
    // exact face count first, so buffers are allocated once
    let faces = 0;
    for (let y = 1; y < H - 1; y++) {
      for (let z = 1; z < D - 1; z++) {
        let idx = 1 + W * z + stY * y;
        for (let x = 1; x < W - 1; x++, idx++) {
          if (ids[idx] === 0) continue;
          if (ids[idx + 1] === 0) faces++;
          if (ids[idx - 1] === 0) faces++;
          if (ids[idx + stY] === 0) faces++;
          if (ids[idx - stY] === 0) faces++;
          if (ids[idx + stZ] === 0) faces++;
          if (ids[idx - stZ] === 0) faces++;
        }
      }
    }
    if (faces > 0) reserve(faces);
    for (let y = 1; y < H - 1; y++) {
      for (let z = 1; z < D - 1; z++) {
        let idx = 1 + W * z + stY * y;
        for (let x = 1; x < W - 1; x++, idx++) {
          const id = ids[idx];
          if (id === 0) continue;
          if (ids[idx + 1] === 0) emitQuad(0, x + 1, y, 1, z, 1, id, useAO ? aoPack(idx, 0) : 0);
          if (ids[idx - 1] === 0) emitQuad(1, x, y, 1, z, 1, id, useAO ? aoPack(idx, 1) : 0);
          if (ids[idx + stY] === 0) emitQuad(2, y + 1, z, 1, x, 1, id, useAO ? aoPack(idx, 2) : 0);
          if (ids[idx - stY] === 0) emitQuad(3, y, z, 1, x, 1, id, useAO ? aoPack(idx, 3) : 0);
          if (ids[idx + stZ] === 0) emitQuad(4, z + 1, x, 1, y, 1, id, useAO ? aoPack(idx, 4) : 0);
          if (ids[idx - stZ] === 0) emitQuad(5, z, x, 1, y, 1, id, useAO ? aoPack(idx, 5) : 0);
        }
      }
    }
  } else {
    let maskP = new Int32Array(0), maskN = new Int32Array(0);
    for (let a = 0; a < 3; a++) {
      const u = (a + 1) % 3, v = (a + 2) % 3;
      const da = dims[a], du = dims[u], dv = dims[v];
      const sa = strides[a], su = strides[u], sv = strides[v];
      if (maskP.length < du * dv) { maskP = new Int32Array(du * dv); maskN = new Int32Array(du * dv); }
      for (let s = 0; s < da - 1; s++) {
        let anyP = false, anyN = false;
        for (let vv = 1; vv < dv - 1; vv++) {
          let idx = s * sa + vv * sv + su;
          let m = vv * du + 1;
          for (let uu = 1; uu < du - 1; uu++, idx += su, m++) {
            const p = ids[idx], q = ids[idx + sa];
            if (p !== 0) {
              if (q === 0) { maskP[m] = useAO ? p | (aoPack(idx, a << 1) << 16) : p; anyP = true; }
            } else if (q !== 0) {
              maskN[m] = useAO ? q | (aoPack(idx + sa, (a << 1) | 1) << 16) : q; anyN = true;
            }
          }
        }
        if (anyP) greedyMerge(maskP, a << 1, s + 1, du, dv);
        if (anyN) greedyMerge(maskN, (a << 1) | 1, s + 1, du, dv);
      }
    }
  }

  function greedyMerge(mask: Int32Array, f: number, plane: number, du: number, dv: number): void {
    for (let vv = 1; vv < dv - 1; vv++) {
      for (let uu = 1; uu < du - 1; uu++) {
        const key = mask[vv * du + uu];
        if (key === 0) continue;
        const pack = key >>> 16;
        let w = 1, h = 1;
        // only merge faces whose 4 AO values are equal (flat); otherwise bilinear shading would change
        if (((pack & 3) * 0x55) === pack) {
          while (uu + w < du - 1 && mask[vv * du + uu + w] === key) w++;
          outer: while (vv + h < dv - 1) {
            const row = (vv + h) * du + uu;
            for (let k = 0; k < w; k++) if (mask[row + k] !== key) break outer;
            h++;
          }
        }
        for (let j = 0; j < h; j++) mask.fill(0, (vv + j) * du + uu, (vv + j) * du + uu + w);
        emitQuad(f, plane, uu, w, vv, h, key & 0xffff, pack);
      }
    }
  }

  // trim
  const quads = vc >> 2;
  if (capQ !== quads) {
    P = P.slice(0, vc * 3);
    C = C.slice(0, vc * 4);
    V = V.slice(0, vc);
    if (U) U = U.slice(0, vc * 2);
    I = I.slice(0, ic);
  }
  return {
    positions: P, colors: C, vertexIds: V, uvs: U, indices: I,
    origin, bounds, dims: [W, H, D], ids, idKind, cellCount,
    quadCount: quads, vertexCount: vc, buildMs: now() - t0,
  };
}
