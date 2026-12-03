// Off-thread meshing helper: a small worker that runs buildMesh / buildGridMesh and transfers the result back.
//
//   const mb = new MeshBuilder();
//   const mesh = await mb.cells(res, { greedy: true });   // UI stays responsive
//   view.setMesh(mesh);

import type { BlockGrid, GenResult } from '../gen/types';
import type { MeshData, MeshOptions } from './mesh';
import { defaultLabelColor } from './mesh';
import { makePaletteTable, type BlockStyle } from './style';
import type { MeshRequest, MeshResponse } from './meshWorker';

export class MeshBuilder {
  private worker: Worker | null;
  private nextId = 1;
  private pending = new Map<number, { resolve: (m: MeshData) => void; reject: (e: Error) => void }>();

  constructor() {
    this.worker = new Worker(new URL('./meshWorker.ts', import.meta.url), { type: 'module' });
    this.worker.onmessage = (e: MessageEvent<MeshResponse>) => {
      const p = this.pending.get(e.data.id);
      if (!p) return;
      this.pending.delete(e.data.id);
      if ('error' in e.data) p.reject(new Error(e.data.error)); else p.resolve(e.data.mesh);
    };
    this.worker.onerror = (e) => {
      const err = new Error(e.message || 'mesh worker failed');
      for (const p of this.pending.values()) p.reject(err);
      this.pending.clear();
    };
  }

  /** `color` maps label -> 0xRRGGBB (default palette otherwise). The input arrays are copied (not transferred). */
  cells(res: GenResult, opts: MeshOptions & { color?: (label: number) => number } = {}): Promise<MeshData> {
    let maxLabel = -1;
    for (let i = 0; i < res.labels.length; i++) if (res.labels[i] > maxLabel) maxLabel = res.labels[i];
    const colors: number[] = [];
    for (let l = -1; l <= maxLabel; l++) colors.push((opts.color ?? defaultLabelColor)(l));
    const { color: _c, ...rest } = opts;
    void _c;
    return this.send({ id: 0, kind: 'cells', cells: res.cells, labels: res.labels, opts: { ...rest, colors } });
  }

  grid(grid: BlockGrid, style?: BlockStyle | null, atlasGrid?: { cols: number; rows: number } | null, opts: MeshOptions = {}): Promise<MeshData> {
    const { table, visible } = makePaletteTable(grid.palette, style, atlasGrid);
    return this.send({ id: 0, kind: 'grid', origin: grid.origin, size: grid.size, voxels: grid.voxels, table, opts: { ...opts, visible } });
  }

  dispose(): void {
    this.worker?.terminate();
    this.worker = null;
    for (const p of this.pending.values()) p.reject(new Error('MeshBuilder disposed'));
    this.pending.clear();
  }

  private send(req: MeshRequest): Promise<MeshData> {
    const w = this.worker;
    if (!w) return Promise.reject(new Error('MeshBuilder disposed'));
    const id = this.nextId++;
    req.id = id;
    return new Promise<MeshData>((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      w.postMessage(req);
    });
  }
}
