// UI-side handle on the generation worker. One generation in flight at a time; while it runs, newer requests replace
// each other (latest wins), so a slider drag never builds a queue. Results that are already stale are not uploaded.

import type { BlockGrid } from '../gen/types';
import type { MeshData } from '../render/mesh';
import type { BlockInfo } from '../palette';
import type { ExportResult, GenArgs, GenStats, Req, Res, SchematicInfo, ThumbCells } from '../worker/protocol';

export interface Frame {
  stage: 'fast' | 'full';
  final: boolean;
  mode: 'fast' | 'full';
  mesh: MeshData;
  gridPalette: string[] | null;
  stats: GenStats;
  /** wall time from submit to this frame, ms */
  roundTrip: number;
}

type Pending = { resolve: (v: never) => void; reject: (e: Error) => void };
type Distribute<T> = T extends unknown ? Omit<T, 'id'> : never;

export class GenClient {
  private worker: Worker;
  private seq = 0;
  private inflight: { id: number; at: number } | null = null;
  private queued: GenArgs | null = null;
  private calls = new Map<number, Pending>();
  private lastDeliver = 0;
  private readyResolve!: () => void;
  readonly ready = new Promise<void>((r) => { this.readyResolve = r; });

  onFrame: (f: Frame) => void = () => {};
  onBusy: (busy: boolean) => void = () => {};
  onError: (message: string) => void = () => {};

  constructor() {
    this.worker = new Worker(new URL('../worker/gen.worker.ts', import.meta.url), { type: 'module' });
    this.worker.onmessage = (e: MessageEvent<Res>) => this.receive(e.data);
    this.worker.onerror = (e) => {
      const err = new Error(e.message || 'generation worker crashed');
      for (const c of this.calls.values()) c.reject(err);
      this.calls.clear();
      this.inflight = null;
      this.onBusy(false);
      this.onError(err.message);
    };
  }

  init(blocks: BlockInfo[], atlas: { cols: number; rows: number }): Promise<void> {
    this.worker.postMessage({ t: 'init', blocks, atlas } satisfies Req);
    return this.ready;
  }

  /** Ask for a build. Replaces any request that has not been sent yet. */
  submit(args: GenArgs): void {
    this.queued = args;
    this.pump();
  }

  get busy(): boolean { return this.inflight !== null || this.queued !== null; }

  private pump(): void {
    if (this.inflight || !this.queued) return;
    const args = this.queued;
    this.queued = null;
    const id = ++this.seq;
    this.inflight = { id, at: performance.now() };
    this.onBusy(true);
    this.worker.postMessage({ t: 'gen', id, args } satisfies Req);
  }

  private receive(m: Res): void {
    switch (m.t) {
      case 'ready': this.readyResolve(); break;
      case 'frame': {
        const cur = this.inflight;
        if (!cur || cur.id !== m.id) return;
        const now = performance.now();
        if (m.final) { this.inflight = null; }
        // Skip uploading a result that a newer request has already outdated, unless nothing was shown for a while
        const stale = this.queued !== null && now - this.lastDeliver < 160;
        if (!stale) {
          this.lastDeliver = now;
          this.onFrame({ stage: m.stage, final: m.final, mode: m.mode, mesh: m.mesh, gridPalette: m.gridPalette, stats: m.stats, roundTrip: now - cur.at });
        }
        if (m.final) { this.onBusy(this.queued !== null); this.pump(); }
        break;
      }
      case 'result': {
        const c = this.calls.get(m.id);
        if (c) { this.calls.delete(m.id); c.resolve(m.value as never); }
        break;
      }
      case 'error': {
        const c = this.calls.get(m.id);
        if (c) { this.calls.delete(m.id); c.reject(new Error(m.message)); break; }
        if (this.inflight && this.inflight.id === m.id) { this.inflight = null; this.onBusy(this.queued !== null); this.onError(m.message); this.pump(); }
        break;
      }
    }
  }

  private call<T>(msg: Distribute<Req>, transfer: Transferable[] = []): Promise<T> {
    const id = ++this.seq;
    return new Promise<T>((resolve, reject) => {
      this.calls.set(id, { resolve: resolve as (v: never) => void, reject });
      this.worker.postMessage({ ...msg, id }, transfer);
    });
  }

  importSchematic(bytes: Uint8Array, fileName: string, name: string): Promise<SchematicInfo> {
    // copy so the caller keeps its bytes (they are also stored for the next session)
    const copy = bytes.slice();
    return this.call<SchematicInfo>({ t: 'import', bytes: copy, fileName, name }, [copy.buffer as ArrayBuffer]);
  }
  dropSchematic(name: string): void { this.worker.postMessage({ t: 'dropSchematic', name } satisfies Req); }
  centerOffset(params: GenArgs['params'], index: number): Promise<[number, number, number] | null> {
    return this.call({ t: 'center', params, index });
  }
  /** Placed bounds (inclusive) of each part's first copy; null for an empty part. */
  partBoxes(params: GenArgs['params']): Promise<({ lo: number[]; hi: number[] } | null)[]> {
    return this.call({ t: 'boxes', params });
  }
  export(format: 'nbt' | 'litematic', name: string, args: Omit<GenArgs, 'mode' | 'progressive'>): Promise<ExportResult> {
    return this.call({ t: 'export', format, name, args });
  }
  /** The block grid of a build, to use as a document in Tools mode. */
  grid(args: Omit<GenArgs, 'mode' | 'progressive'>): Promise<BlockGrid> { return this.call({ t: 'grid', args }); }
  thumbs(types: string[]): Promise<ThumbCells[]> { return this.call({ t: 'thumbs', types }); }

  dispose(): void { this.worker.terminate(); }
}
