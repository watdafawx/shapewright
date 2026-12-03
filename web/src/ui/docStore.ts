// Keeps the Tools document across reloads: the structure .nbt bytes and a name in IndexedDB. Everything is wrapped:
// private windows and blocked storage just mean nothing is restored.

const DB = 'shapewright';
const STORE = 'tools-doc';
const KEY = 'current';
/** do not keep documents bigger than this many bytes (an .nbt of a huge build) */
export const MAX_DOC_BYTES = 48 * 1024 * 1024;

export interface SavedDoc { name: string; bytes: Uint8Array; savedAt: number }

function open(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB, 1);
    req.onupgradeneeded = () => { if (!req.result.objectStoreNames.contains(STORE)) req.result.createObjectStore(STORE); };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error ?? new Error('IndexedDB open failed'));
    req.onblocked = () => reject(new Error('IndexedDB blocked'));
  });
}

async function withStore<T>(mode: IDBTransactionMode, fn: (s: IDBObjectStore) => IDBRequest<T>): Promise<T> {
  const db = await open();
  try {
    return await new Promise<T>((resolve, reject) => {
      const tx = db.transaction(STORE, mode);
      const req = fn(tx.objectStore(STORE));
      tx.oncomplete = () => resolve(req.result);
      tx.onerror = () => reject(tx.error ?? new Error('IndexedDB transaction failed'));
      tx.onabort = () => reject(tx.error ?? new Error('IndexedDB transaction aborted'));
    });
  } finally { db.close(); }
}

/** Store the document. Never throws; returns false when it could not be kept. */
export async function saveDoc(name: string, bytes: Uint8Array): Promise<boolean> {
  try {
    if (bytes.length > MAX_DOC_BYTES) { await clearDoc(); return false; }
    const doc: SavedDoc = { name, bytes, savedAt: Date.now() };
    await withStore('readwrite', (s) => s.put(doc, KEY));
    return true;
  } catch { return false; }
}

/** The stored document, or null (nothing stored, storage unavailable, damaged entry). */
export async function loadDoc(): Promise<SavedDoc | null> {
  try {
    const v = (await withStore('readonly', (s) => s.get(KEY))) as Partial<SavedDoc> | undefined;
    if (!v || typeof v.name !== 'string' || !(v.bytes instanceof Uint8Array) || v.bytes.length === 0) return null;
    return { name: v.name, bytes: v.bytes, savedAt: Number(v.savedAt) || 0 };
  } catch { return null; }
}

export async function clearDoc(): Promise<void> {
  try { await withStore('readwrite', (s) => s.delete(KEY)); } catch { /* nothing to clear */ }
}
