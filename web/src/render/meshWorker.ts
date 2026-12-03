// Web Worker entry: meshes cells / block grids off the UI thread.
// Use through MeshBuilder (async.ts). The generation worker may instead import buildMesh from './mesh' directly.

import { buildMesh, buildGridMesh, meshTransferables, type MeshData, type MeshOptions, type FaceTable, type Vec3 } from './mesh';

export type MeshRequest =
  | { id: number; kind: 'cells'; cells: Int32Array; labels: Int16Array | null; opts: MeshOptions & { colors?: number[] } }
  | { id: number; kind: 'grid'; origin: Vec3; size: Vec3; voxels: Uint16Array; table: FaceTable; opts: MeshOptions & { visible?: Uint8Array } };

export type MeshResponse = { id: number; mesh: MeshData } | { id: number; error: string };

const ctx = self as unknown as {
  onmessage: ((e: MessageEvent<MeshRequest>) => void) | null;
  postMessage(msg: MeshResponse, transfer?: Transferable[]): void;
};

ctx.onmessage = (e) => {
  const r = e.data;
  try {
    const mesh = r.kind === 'cells'
      ? buildMesh(r.cells, r.labels, r.opts)
      : buildGridMesh(r.origin, r.size, r.voxels, r.table, r.opts);
    ctx.postMessage({ id: r.id, mesh }, meshTransferables(mesh));
  } catch (err) {
    ctx.postMessage({ id: r.id, error: err instanceof Error ? err.message : String(err) });
  }
};
