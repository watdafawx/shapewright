// UI-side handle on the document worker. Jobs run one at a time; views keyed 'view' coalesce (latest wins).

import type { BlockInfo } from '../palette';
import type { DocJob, DocReq, DocRes, ExportJobResult, JobResult, JobResultMap, OpResult, ViewResult } from '../worker/docProtocol';
import { JobQueue } from './queue';

type Kind = DocJob['k'];

export class DocClient {
  private worker: Worker;
  private queue: JobQueue<DocJob, JobResult>;
  private readyResolve!: () => void;
  readonly ready = new Promise<void>((r) => { this.readyResolve = r; });
  onBusy: (busy: boolean) => void = () => {};

  constructor() {
    this.worker = new Worker(new URL('../worker/doc.worker.ts', import.meta.url), { type: 'module' });
    this.queue = new JobQueue<DocJob, JobResult>({
      send: (id, job) => this.worker.postMessage({ t: 'job', id, job } satisfies DocReq),
      onBusy: (b) => this.onBusy(b),
    });
    this.worker.onmessage = (e: MessageEvent<DocRes>) => {
      const m = e.data;
      if (m.t === 'ready') this.readyResolve();
      else if (m.t === 'done') this.queue.complete(m.id, m.value);
      else this.queue.fail(m.id, new Error(m.message));
    };
    this.worker.onerror = (e) => this.queue.failAll(new Error(e.message || 'document worker crashed'));
  }

  init(blocks: BlockInfo[], atlas: { cols: number; rows: number } | null): Promise<void> {
    this.worker.postMessage({ t: 'init', blocks, atlas } satisfies DocReq);
    return this.ready;
  }

  get busy(): boolean { return this.queue.busy; }

  /** Run a job. A keyed job replaces an older queued job with the same key; the replaced one resolves to null. */
  async run<K extends Kind>(job: Extract<DocJob, { k: K }>, key?: string): Promise<JobResultMap[K] | null> {
    await this.ready;
    return (await this.queue.run(job, key)) as JobResultMap[K] | null;
  }

  /** mesh a grid for the viewport; superseded requests resolve to null */
  view(grid: Extract<DocJob, { k: 'view' }>['grid']): Promise<ViewResult | null> { return this.run({ k: 'view', grid }, 'view'); }

  async op(job: Extract<DocJob, { k: 'op' }>): Promise<OpResult> {
    const r = await this.run(job);
    if (!r) throw new Error('cancelled');
    return r;
  }

  async export(grid: Extract<DocJob, { k: 'export' }>['grid'], format: 'nbt' | 'litematic', name: string): Promise<ExportJobResult> {
    const r = await this.run({ k: 'export', grid, format, name });
    if (!r) throw new Error('cancelled');
    return r;
  }

  dispose(): void { this.worker.terminate(); }
}
