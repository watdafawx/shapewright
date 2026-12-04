import { describe, expect, it } from 'vitest';
import {
  BridgeCache, BridgeConnection, BridgeError, HELP_NOT_REACHABLE, cacheKey, idbStore, memoryStore, parseStatus,
  type BridgeApi, type BridgeData, type ConnectionState, type Timers,
} from '../src/bridge';
import { bridgeBlock, fakePng, statusJson } from './bridge-util';

class FakeTimers implements Timers {
  private next = 1;
  readonly pending = new Map<number, { fn: () => void; ms: number }>();
  set(fn: () => void, ms: number): number { const id = this.next++; this.pending.set(id, { fn, ms }); return id; }
  clear(h: unknown): void { this.pending.delete(h as number); }
  /** run every timer currently pending (not those scheduled by them) */
  async fire(): Promise<void> { const t = [...this.pending]; this.pending.clear(); for (const [, x] of t) x.fn(); await flush(); }
  get count(): number { return this.pending.size; }
}
const flush = async (): Promise<void> => { for (let i = 0; i < 20; i++) await Promise.resolve(); await new Promise((r) => setTimeout(r, 0)); };

class FakeApi implements BridgeApi {
  baseUrl = 'http://127.0.0.1:47863';
  up = true;
  statusObj: Record<string, unknown> = statusJson({ modded: 2, namespaces: { a: 2 } });
  list = [bridgeBlock('a:x'), bridgeBlock('a:y')];
  calls = { status: 0, blocks: 0, atlas: 0 };
  async status(): Promise<ReturnType<typeof parseStatus>> { this.calls.status++; if (!this.up) throw new BridgeError('network', 'down'); return parseStatus(this.statusObj); }
  async blocks(): Promise<typeof this.list> { this.calls.blocks++; if (!this.up) throw new BridgeError('network', 'down'); return this.list; }
  async atlas(): Promise<{ png: Uint8Array; tile: number; cols: number }> { this.calls.atlas++; return { png: fakePng(512, 32), tile: 16, cols: 32 }; }
}

function setup(over: { cache?: BridgeCache | null } = {}): { api: FakeApi; conn: BridgeConnection; timers: FakeTimers; states: ConnectionState[]; datas: BridgeData[] } {
  const api = new FakeApi();
  const timers = new FakeTimers();
  const states: ConnectionState[] = [];
  const datas: BridgeData[] = [];
  const cache = over.cache === undefined ? new BridgeCache(memoryStore()) : over.cache;
  const conn = new BridgeConnection({ makeClient: () => api, cache, timers, pollMs: 5000, retryMs: 15000, now: () => 1000, onState: (s) => states.push(s), onData: (d) => datas.push(d) });
  return { api, conn, timers, states, datas };
}

describe('BridgeConnection', () => {
  it('connects: connecting -> connected, loads blocks and atlas once, schedules a 5 s poll', async () => {
    const { api, conn, timers, states, datas } = setup();
    await conn.connect('http://127.0.0.1:47863');
    expect(states.map((s) => s.kind)).toEqual(['connecting', 'connected']);
    expect(api.calls).toEqual({ status: 1, blocks: 1, atlas: 1 });
    expect(datas).toHaveLength(1);
    expect(datas[0].cached).toBe(false);
    expect(datas[0].blocks.map((b) => b.id)).toEqual(['a:x', 'a:y']);
    expect(datas[0].atlas).not.toBeNull();
    expect([...timers.pending.values()].map((t) => t.ms)).toEqual([5000]);
  });
  it('polling with an unchanged status does not reload', async () => {
    const { api, conn, timers, datas } = setup();
    await conn.connect('u');
    await timers.fire();
    expect(api.calls).toEqual({ status: 2, blocks: 1, atlas: 1 });
    expect(datas).toHaveLength(1);
    expect(timers.count).toBe(1);
  });
  it('polling notices a changed block list and reloads', async () => {
    const { api, conn, timers, datas } = setup();
    await conn.connect('u');
    api.statusObj = statusJson({ modded: 3, namespaces: { a: 2, b: 1 } });
    api.list = [...api.list, bridgeBlock('b:z')];
    await timers.fire();
    expect(datas).toHaveLength(2);
    expect(datas[1].blocks).toHaveLength(3);
    expect(api.calls.blocks).toBe(2);
  });
  it('a lost game ends in error with the help text, retries later, and reconnects when it is back', async () => {
    const { api, conn, timers, states } = setup();
    await conn.connect('u');
    api.up = false;
    await timers.fire();
    const s = states[states.length - 1];
    expect(s).toEqual({ kind: 'error', message: HELP_NOT_REACHABLE });
    expect([...timers.pending.values()].map((t) => t.ms)).toEqual([15000]);
    api.up = true;
    await timers.fire();
    expect(conn.state.kind).toBe('connected');
  });
  it('reconnects on focus only when it wants a connection and is in error', async () => {
    const { api, conn, states } = setup();
    conn.handleFocus();
    expect(states).toHaveLength(0);
    api.up = false;
    await conn.connect('u');
    expect(conn.state.kind).toBe('error');
    api.up = true;
    conn.handleFocus();
    await flush();
    expect(conn.state.kind).toBe('connected');
    const n = api.calls.status;
    conn.handleFocus();
    await flush();
    expect(api.calls.status).toBe(n);
  });
  it('disconnect stops polling and keeps the loaded data', async () => {
    const { conn, timers } = setup();
    await conn.connect('u');
    conn.disconnect();
    expect(conn.state.kind).toBe('idle');
    expect(timers.count).toBe(0);
    expect(conn.data?.blocks).toHaveLength(2);
    expect(conn.wantsConnection).toBe(false);
    conn.handleFocus();
    expect(conn.state.kind).toBe('idle');
  });
  it('ignores a stale connect that finishes after a newer one', async () => {
    const { api, conn, datas } = setup();
    let release!: () => void;
    const gate = new Promise<void>((r) => { release = r; });
    const slow = api.status.bind(api);
    let first = true;
    api.status = async () => { if (first) { first = false; await gate; } return slow(); };
    const p1 = conn.connect('u');
    const p2 = conn.connect('u');
    release();
    await Promise.all([p1, p2]);
    expect(datas).toHaveLength(1);
    expect(conn.state.kind).toBe('connected');
  });
  it('uses the stored copy when the key matches, without downloading again', async () => {
    const store = memoryStore();
    const a = setup({ cache: new BridgeCache(store) });
    await a.conn.connect('u');
    const b = setup({ cache: new BridgeCache(store) });
    await b.conn.connect('u');
    expect(b.api.calls).toEqual({ status: 1, blocks: 0, atlas: 0 });
    expect(b.datas[0].blocks).toHaveLength(2);
    await b.conn.refresh();
    expect(b.api.calls.blocks).toBe(1);
  });
  it('restore() brings back the stored copy marked cached, no network', async () => {
    const store = memoryStore();
    const a = setup({ cache: new BridgeCache(store) });
    await a.conn.connect('u');
    const b = setup({ cache: new BridgeCache(store) });
    const d = await b.conn.restore();
    expect(d?.cached).toBe(true);
    expect(d?.blocks).toHaveLength(2);
    expect(b.api.calls).toEqual({ status: 0, blocks: 0, atlas: 0 });
    expect(b.conn.state.kind).toBe('idle');
    expect(b.datas).toHaveLength(1);
    // connecting to the same game replaces the cached copy with a live one (from the stored entry, key unchanged)
    await b.conn.connect('u');
    expect(b.conn.data?.cached).toBe(false);
  });
  it('forget clears memory and store', async () => {
    const store = memoryStore();
    const a = setup({ cache: new BridgeCache(store) });
    await a.conn.connect('u');
    await a.conn.forget();
    expect(a.conn.data).toBeNull();
    expect(a.conn.state.kind).toBe('idle');
    expect(await new BridgeCache(store).load()).toBeNull();
  });
  it('a game without modded blocks loads nothing', async () => {
    const { api, conn, datas } = setup();
    api.statusObj = statusJson({ modded: 0, namespaces: {} });
    await conn.connect('u');
    expect(api.calls.blocks).toBe(0);
    expect(datas[0].blocks).toEqual([]);
  });
  it('skips the atlas download when no block has a texture', async () => {
    const { api, conn } = setup();
    api.list = [bridgeBlock('a:x', { top: -1, side: -1, bottom: -1 })];
    await conn.connect('u');
    expect(api.calls.atlas).toBe(0);
  });
  it('works without a cache', async () => {
    const { conn, datas } = setup({ cache: null });
    await conn.connect('u');
    expect(datas).toHaveLength(1);
    expect(await conn.restore()).toBeNull();
  });
});

describe('cache', () => {
  it('keys change with version, counts and namespace histogram, not with namespace order', () => {
    const base = parseStatus(statusJson());
    const k = cacheKey(base);
    expect(cacheKey(parseStatus(statusJson({ version: '5.14.0' })))).not.toBe(k);
    expect(cacheKey(parseStatus(statusJson({ blocks: 1201 })))).not.toBe(k);
    expect(cacheKey(parseStatus(statusJson({ modded: 4 })))).not.toBe(k);
    expect(cacheKey(parseStatus(statusJson({ namespaces: { a: 1, b: 2 } })))).not.toBe(k);
    expect(cacheKey(parseStatus(statusJson({ namespaces: { b: 1, a: 2 } })))).toBe(k);
  });
  it('round-trips an entry and re-validates what it loads', async () => {
    const store = memoryStore();
    const c = new BridgeCache(store);
    const status = parseStatus(statusJson());
    await c.save({ key: 'k', savedAt: 5, url: 'u', status, blocks: [bridgeBlock('a:x', { color: 0x0a0b0c })], atlas: fakePng(512, 16) });
    const e = (await c.load())!;
    expect(e.key).toBe('k');
    expect(e.blocks[0].color).toBe(0x0a0b0c);
    expect(e.atlas?.length).toBe(33);
    await store.set('last', { key: 'k', status: statusJson(), blocks: [{ id: 'bad id' }, 7, bridgeBlock('a:ok', { color: 1 })], atlas: 'not bytes' });
    const bad = (await c.load())!;
    expect(bad.blocks.map((b) => b.id)).toEqual(['a:ok']);
    expect(bad.atlas).toBeNull();
    await store.set('last', 'garbage');
    expect(await c.load()).toBeNull();
    await store.set('last', { key: 'k', status: { bridge: 5 }, blocks: [] });
    expect(await c.load()).toBeNull();
  });
  it('a store that throws never throws out', async () => {
    const boom: ReturnType<typeof memoryStore> = { get: async () => { throw new Error('x'); }, set: async () => { throw new Error('x'); }, delete: async () => { throw new Error('x'); } };
    const c = new BridgeCache(boom);
    await expect(c.save({ key: 'k', savedAt: 0, url: '', status: parseStatus(statusJson()), blocks: [], atlas: null })).resolves.toBeUndefined();
    expect(await c.load()).toBeNull();
    await expect(c.clear()).resolves.toBeUndefined();
  });
  it('idbStore without IndexedDB resolves empty instead of throwing', async () => {
    const s = idbStore(null);
    await s.set('a', 1);
    expect(await s.get('a')).toBeUndefined();
    await s.delete('a');
  });
});
