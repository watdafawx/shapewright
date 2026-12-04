// Cache of the last modded block list + atlas, so modded blocks keep rendering and picking after the game closes.
// Everything is best effort: storage may be missing, full or blocked (private windows), so every call is wrapped.

import type { BridgeBlock, BridgeStatus } from './types';
import { parseBlock, parseStatus } from './validate';

export interface KeyValueStore {
  get(key: string): Promise<unknown>;
  set(key: string, value: unknown): Promise<void>;
  delete(key: string): Promise<void>;
}

export function memoryStore(): KeyValueStore {
  const m = new Map<string, unknown>();
  return {
    get: async (k) => m.get(k),
    set: async (k, v) => { m.set(k, v); },
    delete: async (k) => { m.delete(k); },
  };
}

const DB = 'shapewright-bridge';
const STORE = 'kv';

/** IndexedDB key/value store; every method resolves (never rejects) so callers need no try/catch. */
export function idbStore(factory?: IDBFactory | null): KeyValueStore {
  let dbp: Promise<IDBDatabase | null> | null = null;
  const open = (): Promise<IDBDatabase | null> => {
    if (dbp) return dbp;
    dbp = new Promise((resolve) => {
      try {
        const f = factory ?? (typeof indexedDB !== 'undefined' ? indexedDB : null);
        if (!f) { resolve(null); return; }
        const req = f.open(DB, 1);
        req.onupgradeneeded = () => { try { req.result.createObjectStore(STORE); } catch { /* ignore */ } };
        req.onsuccess = () => resolve(req.result);
        req.onerror = () => resolve(null);
        req.onblocked = () => resolve(null);
      } catch { resolve(null); }
    });
    return dbp;
  };
  const run = async <T>(mode: IDBTransactionMode, fn: (s: IDBObjectStore) => IDBRequest | null, empty: T): Promise<T> => {
    try {
      const db = await open();
      if (!db) return empty;
      return await new Promise<T>((resolve) => {
        try {
          const tx = db.transaction(STORE, mode);
          const req = fn(tx.objectStore(STORE));
          tx.oncomplete = () => resolve((req ? (req.result as T) : empty) ?? empty);
          tx.onerror = () => resolve(empty);
          tx.onabort = () => resolve(empty);
        } catch { resolve(empty); }
      });
    } catch { return empty; }
  };
  return {
    get: (k) => run<unknown>('readonly', (s) => s.get(k), undefined),
    set: async (k, v) => { await run<unknown>('readwrite', (s) => s.put(v, k), undefined); },
    delete: async (k) => { await run<unknown>('readwrite', (s) => s.delete(k), undefined); },
  };
}

function fnv(s: string): string {
  let h = 2166136261;
  for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 16777619); }
  return (h >>> 0).toString(16).padStart(8, '0');
}

/** Identity of a block list: mod version, block counts and the namespace histogram. */
export function cacheKey(s: BridgeStatus): string {
  const ns = Object.keys(s.namespaces).sort().map((k) => `${k}=${s.namespaces[k]}`).join(',');
  return `${s.version}|${s.blocks}|${s.modded}|${fnv(ns)}`;
}

export interface CacheEntry {
  key: string;
  savedAt: number;
  url: string;
  status: BridgeStatus;
  blocks: BridgeBlock[];
  /** PNG bytes, or null when the game had no textures to send */
  atlas: Uint8Array | null;
}

const ENTRY = 'last';

export class BridgeCache {
  constructor(private readonly store: KeyValueStore = idbStore()) {}

  async save(e: CacheEntry): Promise<void> {
    try { await this.store.set(ENTRY, { ...e, atlas: e.atlas ? e.atlas.slice().buffer : null }); } catch { /* ignore */ }
  }

  /** The stored entry, re-validated (the store is as untrusted as the network), or null. */
  async load(): Promise<CacheEntry | null> {
    try {
      const raw = await this.store.get(ENTRY);
      if (typeof raw !== 'object' || raw === null) return null;
      const o = raw as Record<string, unknown>;
      if (typeof o.key !== 'string' || !Array.isArray(o.blocks)) return null;
      const status = parseStatus(o.status);
      const blocks: BridgeBlock[] = [];
      const seen = new Set<string>();
      for (const b of o.blocks) {
        const v = parseBlock(rebuild(b));
        if (v && !seen.has(v.id)) { seen.add(v.id); blocks.push(v); }
      }
      let atlas: Uint8Array | null = null;
      if (o.atlas instanceof ArrayBuffer) atlas = new Uint8Array(o.atlas);
      else if (o.atlas instanceof Uint8Array) atlas = o.atlas;
      return { key: o.key, savedAt: typeof o.savedAt === 'number' ? o.savedAt : 0, url: typeof o.url === 'string' ? o.url : '', status, blocks, atlas };
    } catch { return null; }
  }

  async clear(): Promise<void> {
    try { await this.store.delete(ENTRY); } catch { /* ignore */ }
  }
}

/** BridgeBlock back into the wire shape parseBlock expects (colour as #rrggbb). */
function rebuild(b: unknown): unknown {
  if (typeof b !== 'object' || b === null) return b;
  const o = b as Record<string, unknown>;
  return { ...o, color: typeof o.color === 'number' ? `#${(o.color & 0xffffff).toString(16).padStart(6, '0')}` : o.color };
}
