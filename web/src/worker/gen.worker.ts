// Generation worker: all shape generation, palette application, meshing, import and export happen here.

import { meshTransferables } from '../render/mesh';
import { Pipeline } from './pipeline';
import type { Req, Res } from './protocol';

const ctx = self as unknown as {
  onmessage: ((e: MessageEvent<Req>) => void) | null;
  postMessage(msg: Res, transfer?: Transferable[]): void;
};
const pipe = new Pipeline();

ctx.onmessage = (e) => {
  const r = e.data;
  try {
    switch (r.t) {
      case 'init':
        pipe.init(r.blocks, r.atlas);
        ctx.postMessage({ t: 'ready' });
        break;
      case 'gen': {
        const out = pipe.run(r.args, (early) => {
          ctx.postMessage({ t: 'frame', id: r.id, rev: r.rev, ...early }, meshTransferables(early.mesh));
        });
        const transfer = meshTransferables(out.mesh);
        if (out.split?.rest) transfer.push(...meshTransferables(out.split.rest));
        ctx.postMessage({ t: 'frame', id: r.id, rev: r.rev, ...out }, transfer);
        break;
      }
      case 'import':
        ctx.postMessage({ t: 'result', id: r.id, value: pipe.importSchematic(r.bytes, r.fileName, r.name) });
        break;
      case 'schematicCounts':
        ctx.postMessage({ t: 'result', id: r.id, value: pipe.schematicCounts(r.name) });
        break;
      case 'dropSchematic':
        pipe.dropSchematic(r.name);
        break;
      case 'center':
        ctx.postMessage({ t: 'result', id: r.id, value: pipe.center(r.params, r.index) });
        break;
      case 'boxes':
        ctx.postMessage({ t: 'result', id: r.id, value: pipe.boxes(r.params) });
        break;
      case 'groupBoxes':
        ctx.postMessage({ t: 'result', id: r.id, value: pipe.groupBoxes(r.params) });
        break;
      case 'toSculpt':
        ctx.postMessage({ t: 'result', id: r.id, value: pipe.toSculpt(r.params) });
        break;
      case 'export': {
        const v = pipe.export(r.format, r.name, r.args);
        ctx.postMessage({ t: 'result', id: r.id, value: v }, [v.bytes.buffer as ArrayBuffer]);
        break;
      }
      case 'grid': {
        const g = pipe.gridOf(r.args);
        // copy: the cached grid stays valid for the next export
        const voxels = g.voxels.slice();
        ctx.postMessage({ t: 'result', id: r.id, value: { ...g, voxels } }, [voxels.buffer as ArrayBuffer]);
        break;
      }
      case 'thumbs': {
        const v = pipe.thumbs(r.types);
        ctx.postMessage({ t: 'result', id: r.id, value: v }, v.map((x) => x.cells.buffer as ArrayBuffer));
        break;
      }
    }
  } catch (err) {
    ctx.postMessage({ t: 'error', id: 'id' in r ? r.id : 0, message: err instanceof Error ? err.message : String(err) });
  }
};
