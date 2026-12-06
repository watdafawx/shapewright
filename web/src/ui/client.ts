// UI-side handle on the generation worker. One generation in flight at a time; while it runs, newer requests replace
// each other (latest wins), so a slider drag never builds a queue. Results that are already stale are not uploaded.

import type { BlockGrid, ShapeParams } from '../gen/types';
import type { MeshData } from '../render/mesh';
import type { BlockInfo } from '../palette';
import type { ExportResult, GenArgs, GenStats, PartBox, Req, Res, SchematicInfo, SplitRest, ThumbCells } from '../worker/protocol';
import type { SchematicCounts } from '../palette/fromSchematic';
import { geometrySignature } from './gizmoLogic';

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

/** A frame from the generation worker (other modes build plain Frames). */
export interface GenFrame extends Frame {
  /** document revision this frame was generated for (GenClient.revision numbers the submits; larger = newer) */
  revision: number;
  /** geometrySignature() of the params it was generated for: a box is only valid while the document still has this signature */
  sig: string;
  /** placed box of every part, then the main shape's last; same evaluation as the mesh */
  boxes: (PartBox | null)[];
  /** placed box of every group (in `groups` order; null when empty or hidden); same evaluation as the mesh */
  groupBoxes: (PartBox | null)[];
  /** drag preview: `mesh` holds only the dragged parts and this the rest of the build (GenArgs.split) */
  split?: SplitRest;
  /** the params this frame was generated for */
  params: GenArgs['params'];
  /** the dragged part indices of a split frame (GenArgs.split) */
  drag?: number[];
}

/** The slice of Worker the client uses (a fake in tests). */
export interface WorkerLike {
  postMessage(msg: unknown, transfer?: Transferable[]): void;
  terminate(): void;
  onmessage: ((e: { data: Res }) => void) | null;
  onerror: ((e: { message?: string }) => void) | null;
}

type Request = { args: GenArgs; revision: number; sig: string };
type Inflight = { id: number; at: number; revision: number; sig: string; params: GenArgs['params']; drag?: number[] };

type Pending = { resolve: (v: never) => void; reject: (e: Error) => void };
type Distribute<T> = T extends unknown ? Omit<T, 'id'> : never;

export class GenClient {
  private worker: WorkerLike;
  private seq = 0;
  private rev = 0;
  private inflight: Inflight | null = null;
  private queued: Request | null = null;
  private frameListeners = new Set<(f: GenFrame) => void>();
  private calls = new Map<number, Pending>();
  private lastDeliver = 0;
  private readyResolve!: () => void;
  readonly ready = new Promise<void>((r) => { this.readyResolve = r; });

  onFrame: (f: GenFrame) => void = () => {};
  onBusy: (busy: boolean) => void = () => {};
  onError: (message: string) => void = () => {};

  constructor(worker?: WorkerLike) {
    this.worker = worker ?? new Worker(new URL('../worker/gen.worker.ts', import.meta.url), { type: 'module' }) as unknown as WorkerLike;
    this.worker.onmessage = (e) => this.receive(e.data);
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

  /** Ask for a build. Replaces any request that has not been sent yet. Every submit bumps the document revision. */
  submit(args: GenArgs): void {
    this.queued = { args, revision: ++this.rev, sig: geometrySignature(args.params) };
    this.pump();
  }

  /** Revision of the newest submit (0 before the first). Frames carry the revision they were generated for. */
  get revision(): number { return this.rev; }

  /** True when no newer request than the one `f` answers has been made. */
  isLatest(f: Pick<GenFrame, 'revision'>): boolean { return f.revision === this.rev; }

  /** Listen to delivered frames besides `onFrame` (several panels may need them). Returns the unsubscribe function. */
  addFrameListener(fn: (f: GenFrame) => void): () => void {
    this.frameListeners.add(fn);
    return () => { this.frameListeners.delete(fn); };
  }

  get busy(): boolean { return this.inflight !== null || this.queued !== null; }

  private pump(): void {
    if (this.inflight || !this.queued) return;
    const { args, revision, sig } = this.queued;
    this.queued = null;
    const id = ++this.seq;
    this.inflight = { id, at: performance.now(), revision, sig, params: args.params, drag: args.split };
    this.onBusy(true);
    this.worker.postMessage({ t: 'gen', id, rev: revision, args } satisfies Req);
  }

  private receive(m: Res): void {
    switch (m.t) {
      case 'ready': this.readyResolve(); break;
      case 'frame': {
        const cur = this.inflight;
        // a reply for another request, or one the worker did not tag with this request's revision, is not this build
        if (!cur || cur.id !== m.id || cur.revision !== m.rev) return;
        const now = performance.now();
        if (m.final) { this.inflight = null; }
        // Skip uploading a result that a newer request has already outdated, unless nothing was shown for a while
        // (a frame that carries the rest of a split drag is always shown: it is sent only once per drag)
        const stale = this.queued !== null && now - this.lastDeliver < 160 && !m.split?.rest;
        if (!stale) {
          this.lastDeliver = now;
          const frame: GenFrame = { stage: m.stage, final: m.final, mode: m.mode, mesh: m.mesh, gridPalette: m.gridPalette, stats: m.stats, roundTrip: now - cur.at,
            revision: cur.revision, sig: cur.sig, boxes: m.boxes, groupBoxes: m.groupBoxes ?? [], split: m.split, params: cur.params, drag: cur.drag };
          this.onFrame(frame);
          for (const l of this.frameListeners) l(frame);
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
  /** Block counts of an imported schematic (null when unknown); see palette/fromSchematic.ts. */
  schematicCounts(name: string): Promise<SchematicCounts | null> { return this.call({ t: 'schematicCounts', name }); }
  dropSchematic(name: string): void { this.worker.postMessage({ t: 'dropSchematic', name } satisfies Req); }
  centerOffset(params: GenArgs['params'], index: number): Promise<[number, number, number] | null> {
    return this.call({ t: 'center', params, index });
  }
  /**
   * Placed bounds (inclusive) of each part's first copy; null for an empty part. Fallback only: every frame already carries
   * `boxes` from the same evaluation as the mesh.
   */
  partBoxes(params: GenArgs['params']): Promise<({ lo: number[]; hi: number[] } | null)[]> {
    return this.call({ t: 'boxes', params });
  }
  /** Fallback only, like partBoxes: the box of each group. */
  groupBoxes(params: GenArgs['params']): Promise<({ lo: number[]; hi: number[] } | null)[]> {
    return this.call({ t: 'groupBoxes', params });
  }
  /** Bakes a shape (its deforms and modifiers) into a SCULPT shape in the worker. Rejects when it is too large. */
  toSculpt(params: ShapeParams): Promise<ShapeParams> {
    return this.call({ t: 'toSculpt', params });
  }
  export(format: 'nbt' | 'litematic' | 'schem', name: string, args: Omit<GenArgs, 'mode' | 'progressive'>): Promise<ExportResult> {
    return this.call({ t: 'export', format, name, args });
  }
  /** The block grid of a build, to use as a document in Tools mode. */
  grid(args: Omit<GenArgs, 'mode' | 'progressive'>): Promise<BlockGrid> { return this.call({ t: 'grid', args }); }
  thumbs(types: string[]): Promise<ThumbCells[]> { return this.call({ t: 'thumbs', types }); }

  dispose(): void { this.worker.terminate(); }
}
