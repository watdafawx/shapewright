// Document worker: schematic tools, import/export, analysis and meshing for the Designers and Tools modes.

import { setBlocks } from '../palette';
import { runJob, setAtlas } from './docops';
import type { DocReq, DocRes } from './docProtocol';

const ctx = self as unknown as {
  onmessage: ((e: MessageEvent<DocReq>) => void) | null;
  postMessage(msg: DocRes, transfer?: Transferable[]): void;
};

ctx.onmessage = (e) => {
  const r = e.data;
  try {
    if (r.t === 'init') {
      setBlocks(r.blocks);
      setAtlas(r.atlas);
      ctx.postMessage({ t: 'ready' });
      return;
    }
    const { value, transfer } = runJob(r.job);
    ctx.postMessage({ t: 'done', id: r.id, value }, transfer);
  } catch (err) {
    ctx.postMessage({ t: 'error', id: r.t === 'job' ? r.id : 0, message: err instanceof Error ? err.message : String(err) });
  }
};
