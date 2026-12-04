// Connection state machine: connect, load, poll /api/status every 5 s, reconnect on window focus.
// Pure apart from the injected client factory and timers, so tests drive it with a fake client and fake clock.

import { BridgeCache, cacheKey, type CacheEntry } from './cache';
import {
  BridgeError, HELP_NOT_REACHABLE, POLL_MS, type BridgeAtlas, type BridgeBlock, type BridgeStatus, type ConnectionState,
} from './types';

export interface BridgeApi {
  readonly baseUrl: string;
  status(signal?: AbortSignal): Promise<BridgeStatus>;
  blocks(opts?: { all?: boolean }, signal?: AbortSignal): Promise<BridgeBlock[]>;
  atlas(opts?: { all?: boolean }, signal?: AbortSignal): Promise<BridgeAtlas>;
}

export interface BridgeData {
  status: BridgeStatus;
  blocks: BridgeBlock[];
  /** PNG bytes or null (no textures) */
  atlas: Uint8Array | null;
  key: string;
  /** true when the game is not connected and this is the stored copy */
  cached: boolean;
  url: string;
  savedAt: number;
}

export interface Timers {
  set(fn: () => void, ms: number): unknown;
  clear(h: unknown): void;
}

export interface ConnectionDeps {
  makeClient(url: string): BridgeApi;
  cache?: BridgeCache | null;
  timers?: Timers;
  pollMs?: number;
  /** retry interval while the game is unreachable */
  retryMs?: number;
  now?: () => number;
  onState?: (s: ConnectionState) => void;
  onData?: (d: BridgeData) => void;
}

export function describeError(e: unknown): string {
  if (e instanceof BridgeError) {
    if (e.kind === 'network') return HELP_NOT_REACHABLE;
    if (e.kind === 'timeout') return 'Game did not answer in time. Is it still loading?';
    return e.message;
  }
  return e instanceof Error ? e.message : String(e);
}

const realTimers: Timers = { set: (fn, ms) => setTimeout(fn, ms), clear: (h) => clearTimeout(h as ReturnType<typeof setTimeout>) };

export class BridgeConnection {
  state: ConnectionState = { kind: 'idle' };
  /** the block data currently installed (live or cached) */
  data: BridgeData | null = null;
  private url = '';
  private wanted = false;
  private gen = 0;
  private timer: unknown = null;
  private ctl: AbortController | null = null;
  private readonly timers: Timers;
  private readonly pollMs: number;
  private readonly retryMs: number;
  private readonly now: () => number;

  constructor(private readonly deps: ConnectionDeps) {
    this.timers = deps.timers ?? realTimers;
    this.pollMs = deps.pollMs ?? POLL_MS;
    this.retryMs = deps.retryMs ?? 15000;
    this.now = deps.now ?? Date.now;
  }

  private set(s: ConnectionState): void { this.state = s; this.deps.onState?.(s); }
  private stopTimer(): void { if (this.timer !== null) { this.timers.clear(this.timer); this.timer = null; } }
  private schedule(ms: number, fn: () => void): void { this.stopTimer(); this.timer = this.timers.set(() => { this.timer = null; fn(); }, ms); }

  /** Load the stored copy, if any (no network). Call once at startup. */
  async restore(): Promise<BridgeData | null> {
    const e = await this.deps.cache?.load();
    if (!e || this.data) return null;
    const d: BridgeData = { status: e.status, blocks: e.blocks, atlas: e.atlas, key: e.key, cached: true, url: e.url, savedAt: e.savedAt };
    this.data = d;
    this.url = e.url || this.url;
    this.deps.onData?.(d);
    return d;
  }

  get wantsConnection(): boolean { return this.wanted; }

  /** Connect (or reconnect) to `url`. Resolves when the attempt has finished; failures end in the 'error' state. */
  async connect(url: string, opts: { force?: boolean } = {}): Promise<void> {
    this.wanted = true;
    this.url = url;
    const gen = ++this.gen;
    this.ctl?.abort();
    this.stopTimer();
    const ctl = (this.ctl = new AbortController());
    this.set({ kind: 'connecting' });
    try {
      const api = this.deps.makeClient(url);
      const status = await api.status(ctl.signal);
      if (gen !== this.gen) return;
      await this.load(api, status, ctl.signal, gen, opts.force === true);
      if (gen !== this.gen) return;
      this.set({ kind: 'connected', status, key: cacheKey(status) });
      this.schedule(this.pollMs, () => void this.poll(gen));
    } catch (e) {
      if (gen !== this.gen || (e instanceof BridgeError && e.kind === 'aborted')) return;
      this.fail(e, gen);
    }
  }

  private fail(e: unknown, gen: number): void {
    this.set({ kind: 'error', message: describeError(e) });
    if (this.wanted) this.schedule(this.retryMs, () => { if (gen === this.gen && this.wanted) void this.connect(this.url); });
  }

  private async load(api: BridgeApi, status: BridgeStatus, signal: AbortSignal, gen: number, force: boolean): Promise<void> {
    const key = cacheKey(status);
    if (!force && this.data && this.data.key === key && !this.data.cached) return;
    let entry: CacheEntry | null = null;
    if (!force) { entry = (await this.deps.cache?.load()) ?? null; if (entry && entry.key !== key) entry = null; }
    if (gen !== this.gen) return;
    let blocks: BridgeBlock[], atlas: Uint8Array | null, savedAt: number;
    if (entry) {
      blocks = entry.blocks; atlas = entry.atlas; savedAt = entry.savedAt;
    } else if (status.modded === 0) {
      blocks = []; atlas = null; savedAt = this.now();
    } else {
      blocks = await api.blocks({}, signal);
      let png: Uint8Array | null = null;
      if (blocks.some((b) => b.top >= 0 || b.side >= 0 || b.bottom >= 0)) png = (await api.atlas({}, signal)).png;
      atlas = png; savedAt = this.now();
      if (gen !== this.gen) return;
      await this.deps.cache?.save({ key, savedAt, url: api.baseUrl, status, blocks, atlas });
    }
    if (gen !== this.gen) return;
    const d: BridgeData = { status, blocks, atlas, key, cached: false, url: api.baseUrl, savedAt };
    this.data = d;
    this.deps.onData?.(d);
  }

  private async poll(gen: number): Promise<void> {
    if (gen !== this.gen || !this.wanted) return;
    const ctl = (this.ctl = new AbortController());
    try {
      const api = this.deps.makeClient(this.url);
      const status = await api.status(ctl.signal);
      if (gen !== this.gen) return;
      const key = cacheKey(status);
      if (this.data?.key !== key || this.data.cached) await this.load(api, status, ctl.signal, gen, false);
      if (gen !== this.gen) return;
      this.set({ kind: 'connected', status, key });
      this.schedule(this.pollMs, () => void this.poll(gen));
    } catch (e) {
      if (gen !== this.gen || (e instanceof BridgeError && e.kind === 'aborted')) return;
      this.fail(e, gen);
    }
  }

  /** Re-fetch everything (Refresh button). */
  refresh(): Promise<void> { return this.connect(this.url, { force: true }); }

  /** Window got focus again: try to reconnect when the game was lost. */
  handleFocus(): void {
    if (this.wanted && this.state.kind === 'error') void this.connect(this.url);
  }

  disconnect(): void {
    this.wanted = false;
    this.gen++;
    this.ctl?.abort();
    this.stopTimer();
    this.set({ kind: 'idle' });
  }

  /** Drop the loaded and stored block data ("Forget modded blocks"). Also disconnects. */
  async forget(): Promise<void> {
    this.disconnect();
    this.data = null;
    await this.deps.cache?.clear();
  }
}
