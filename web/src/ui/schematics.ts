// Imported schematics: parsed in the worker, original bytes kept in IndexedDB so they survive a reload.

import type { SchematicInfo } from '../worker/protocol';
import type { GenClient } from './client';

interface Stored { name: string; fileName: string; bytes: Uint8Array }

const DB = 'shapewright-web';
const STORE = 'schematics';

function open(): Promise<IDBDatabase | null> {
  return new Promise((resolve) => {
    if (typeof indexedDB === 'undefined') { resolve(null); return; }
    try {
      const r = indexedDB.open(DB, 1);
      r.onupgradeneeded = () => { r.result.createObjectStore(STORE, { keyPath: 'name' }); };
      r.onsuccess = () => resolve(r.result);
      r.onerror = () => resolve(null);
    } catch { resolve(null); }
  });
}

async function tx<T>(mode: IDBTransactionMode, fn: (s: IDBObjectStore) => IDBRequest<T>): Promise<T | null> {
  const db = await open();
  if (!db) return null;
  return new Promise((resolve) => {
    try {
      const req = fn(db.transaction(STORE, mode).objectStore(STORE));
      req.onsuccess = () => { resolve(req.result); db.close(); };
      req.onerror = () => { resolve(null); db.close(); };
    } catch { resolve(null); db.close(); }
  });
}

export class SchematicRegistry {
  private items = new Map<string, SchematicInfo>();
  private listeners = new Set<() => void>();
  constructor(private client: GenClient) {}

  onChange(fn: () => void): void { this.listeners.add(fn); }
  private emit(): void { for (const l of this.listeners) l(); }
  list(): SchematicInfo[] { return [...this.items.values()]; }
  get(name: string): SchematicInfo | undefined { return this.items.get(name); }

  /** Import a file's bytes; the name is the file name without extension (made unique). */
  async add(bytes: Uint8Array, fileName: string): Promise<SchematicInfo> {
    let base = fileName.replace(/\.[^.]+$/, '').replace(/[^\w.\- ]+/g, '').trim() || 'schematic';
    base = base.slice(0, 40);
    let name = base, n = 2;
    while (this.items.has(name)) name = `${base} ${n++}`;
    const info = await this.client.importSchematic(bytes, fileName, name);
    this.items.set(name, info);
    void tx('readwrite', (s) => s.put({ name, fileName, bytes } satisfies Stored));
    this.emit();
    return info;
  }

  remove(name: string): void {
    this.items.delete(name);
    this.client.dropSchematic(name);
    void tx('readwrite', (s) => s.delete(name));
    this.emit();
  }

  /** Re-import everything stored from earlier sessions. Failures are skipped. */
  async restore(): Promise<void> {
    const all = await tx<Stored[]>('readonly', (s) => s.getAll());
    if (!all) return;
    for (const st of all) {
      try {
        const info = await this.client.importSchematic(st.bytes, st.fileName, st.name);
        this.items.set(st.name, info);
      } catch { void tx('readwrite', (s) => s.delete(st.name)); }
    }
    this.emit();
  }
}
