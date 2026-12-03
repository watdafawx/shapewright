// A serial job queue with "latest wins" coalescing. One job is in flight at a time; a job queued with a `key`
// replaces an older queued job with the same key (that older job resolves to null). Transport-agnostic so it can be
// tested without a worker.

export interface QueueTransport<J, R> {
  /** start a job; the owner calls queue.complete / queue.fail when it finishes */
  send(id: number, job: J): void;
  /** called when the number of open jobs goes between 0 and more */
  onBusy?(busy: boolean): void;
}

interface Pending<J, R> { id: number; job: J; key?: string; resolve: (v: R | null) => void; reject: (e: Error) => void }

export class JobQueue<J, R> {
  private seq = 0;
  private current: Pending<J, R> | null = null;
  private waiting: Pending<J, R>[] = [];
  private wasBusy = false;

  constructor(private transport: QueueTransport<J, R>) {}

  get busy(): boolean { return this.current !== null || this.waiting.length > 0; }
  get length(): number { return this.waiting.length + (this.current ? 1 : 0); }

  run(job: J, key?: string): Promise<R | null> {
    return new Promise<R | null>((resolve, reject) => {
      if (key !== undefined) {
        for (let i = this.waiting.length - 1; i >= 0; i--) {
          if (this.waiting[i].key === key) { this.waiting[i].resolve(null); this.waiting.splice(i, 1); }
        }
      }
      this.waiting.push({ id: ++this.seq, job, key, resolve, reject });
      this.pump();
    });
  }

  private pump(): void {
    if (!this.current) {
      const next = this.waiting.shift();
      if (next) { this.current = next; this.transport.send(next.id, next.job); }
    }
    this.update();
  }

  private update(): void {
    const b = this.busy;
    if (b !== this.wasBusy) { this.wasBusy = b; this.transport.onBusy?.(b); }
  }

  complete(id: number, value: R): void {
    const c = this.current;
    if (!c || c.id !== id) return;
    this.current = null;
    c.resolve(value);
    this.pump();
  }

  fail(id: number, error: Error): void {
    const c = this.current;
    if (!c || (id !== 0 && c.id !== id)) return;
    this.current = null;
    c.reject(error);
    this.pump();
  }

  /** the transport died: reject everything */
  failAll(error: Error): void {
    const all = [...(this.current ? [this.current] : []), ...this.waiting];
    this.current = null;
    this.waiting = [];
    for (const p of all) p.reject(error);
    this.update();
  }
}
