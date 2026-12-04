// Project state: the whole editable document (shape + parts, palette, seed, name), with undo/redo, autosave,
// named presets and share links. No DOM except localStorage (every access is guarded).

import { gunzipSync, gzipSync, strFromU8, strToU8 } from 'fflate';
import { defaultParams, normalize } from '../gen';
import type { ShapeParams } from '../gen/types';
import { paramsFromJson, paramsToJson } from '../io';
import { isPalettePattern, presets, presetToPalette, type PalettePattern } from '../palette';
import type { PaletteState } from '../worker/protocol';

export interface Project {
  name: string;
  params: ShapeParams;
  palette: PaletteState;
  seed: number;
}

export const AUTOSAVE_KEY = 'shapewright.project.v1';
export const PRESETS_KEY = 'shapewright.presets.v1';
const HISTORY_LIMIT = 200;
const COALESCE_MS = 700;

export function defaultPaletteState(): PaletteState {
  const castle = presets[0];
  const p = presetToPalette(castle);
  return { entries: p.entries.map((e) => (typeof e === 'string' ? { block: e, weight: 1 } : { block: e.block, weight: e.weight })), pattern: castle.pattern, band: p.band };
}

export function defaultProject(): Project {
  return { name: 'Untitled', params: normalize({ ...defaultParams('SPHERE'), size: 12 }), palette: defaultPaletteState(), seed: 0 };
}

export function cleanPalette(p: Partial<PaletteState> | undefined): PaletteState {
  const entries = (p?.entries ?? [])
    .filter((e) => e && typeof e.block === 'string' && e.block.length > 0)
    .map((e) => ({ block: e.block, weight: Math.max(1, Math.min(99, Math.round(Number(e.weight) || 1))) }))
    .slice(0, 64);
  const pattern: PalettePattern = p?.pattern && isPalettePattern(p.pattern) ? p.pattern : 'RANDOM';
  const band = Math.max(1, Math.min(64, Math.round(Number(p?.band) || 1)));
  return { entries, pattern, band };
}

// ------------------------------------------------------------------------------------------------ serialization

export function serialize(p: Project): string {
  const shape = (JSON.parse(paramsToJson(p.params)) as { shape: unknown }).shape;
  return JSON.stringify({ v: 1, name: p.name, seed: p.seed, palette: p.palette, shape });
}

export function deserialize(text: string): Project {
  const o = JSON.parse(text) as { v?: number; name?: unknown; seed?: unknown; palette?: Partial<PaletteState>; shape?: unknown };
  if (!o || typeof o !== 'object' || !o.shape) throw new Error('Not a Shapewright project');
  const params = paramsFromJson(JSON.stringify({ shape: o.shape }));
  return {
    name: typeof o.name === 'string' && o.name ? o.name.slice(0, 80) : 'Untitled',
    params,
    palette: cleanPalette(o.palette),
    seed: Math.max(0, Math.min(99999, Math.round(Number(o.seed) || 0))),
  };
}

const b64 = (bytes: Uint8Array): string => {
  let s = '';
  for (let i = 0; i < bytes.length; i += 0x8000) s += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
  return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
};
const unb64 = (s: string): Uint8Array => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), (c) => c.charCodeAt(0));

/** Whole project as a compact URL-safe code (used for `#p=`). */
export function encodeShare(p: Project): string {
  return 'P1.' + b64(gzipSync(strToU8(serialize(p)), { level: 9 }));
}
export function decodeShare(code: string): Project {
  const c = code.trim();
  if (!c.startsWith('P1.')) throw new Error('Not a project share code');
  const bytes = unb64(c.slice(3));
  const out = gunzipSync(bytes);
  if (out.length > 1 << 20) throw new Error('Share code too large');
  return deserialize(strFromU8(out));
}

/** Anything pasteable: project code, #p= link, EBS1 shape code, Shapewright/mod JSON. `base` keeps palette and seed for shape-only input. */
export function parseAnyText(text: string, base: Project): Project {
  const t = text.trim();
  const hash = /[#&?]p=([A-Za-z0-9_.-]+)/.exec(t);
  if (hash) return decodeShare(hash[1]);
  if (t.startsWith('P1.')) return decodeShare(t);
  if (t.startsWith('{') && /"v"\s*:\s*1/.test(t) && /"palette"/.test(t)) return deserialize(t);
  return { ...base, params: paramsFromJson(t), palette: { ...base.palette, entries: base.palette.entries.map((e) => ({ ...e })) } };
}

// ------------------------------------------------------------------------------------------------ store

export type ChangeKind = 'edit' | 'load' | 'history' | 'settle';
type Listener = (kind: ChangeKind) => void;

export interface UpdateOptions {
  /** consecutive updates with the same key within 700 ms share one undo step (slider drags) */
  key?: string;
  /** human-readable name of this edit, shown as "Undo <label>" and in the history list (default "Edit") */
  label?: string;
}

/** One undo / redo step: the serialized project on the other side of the step, and what the step did. */
export interface HistoryEntry { state: string; label: string }
export const DEFAULT_LABEL = 'Edit';
export const HISTORY_LIST_LIMIT = 20;

function storageGet(key: string): string | null { try { return localStorage.getItem(key); } catch { return null; } }
function storageSet(key: string, value: string): void { try { localStorage.setItem(key, value); } catch { /* quota or blocked */ } }

export interface SavedPreset { id: string; name: string; time: number; data: string }

export class Store {
  state: Project;
  /** true while a slider is being dragged: the app renders cheap previews */
  dragging = false;
  private undoStack: HistoryEntry[] = [];
  private redoStack: HistoryEntry[] = [];
  /** open transaction: every update until commit / cancel folds into one undo step */
  private tx: { base: string; label: string } | null = null;
  private listeners = new Set<Listener>();
  private lastKey = '';
  private lastTime = 0;
  /** state, undo and redo stacks as they were when the current drag began (cancelDrag restores them) */
  private dragBase: { state: string; undo: HistoryEntry[]; redo: HistoryEntry[] } | null = null;
  private saveTimer: ReturnType<typeof setTimeout> | 0 = 0;

  constructor(initial: Project) { this.state = initial; }

  subscribe(fn: Listener): () => void { this.listeners.add(fn); return () => this.listeners.delete(fn); }
  private emit(kind: ChangeKind): void { for (const l of this.listeners) l(kind); this.scheduleSave(); }

  get canUndo(): boolean { return this.undoStack.length > 0; }
  get canRedo(): boolean { return this.redoStack.length > 0; }
  /** label of the step Ctrl+Z would undo (null when nothing to undo) */
  get undoLabel(): string | null { return this.undoStack.at(-1)?.label ?? null; }
  /** label of the step Ctrl+Shift+Z would redo */
  get redoLabel(): string | null { return this.redoStack.at(-1)?.label ?? null; }
  /** Newest-first labels of the undo steps (index 0 = the next undo), at most `limit`. */
  undoLabels(limit = HISTORY_LIST_LIMIT): string[] { return this.undoStack.slice(-limit).reverse().map((e) => e.label); }
  /** Next-first labels of the redo steps (index 0 = the next redo), at most `limit`. */
  redoLabels(limit = HISTORY_LIST_LIMIT): string[] { return this.redoStack.slice(-limit).reverse().map((e) => e.label); }
  get inTransaction(): boolean { return this.tx !== null; }

  private pushUndo(e: HistoryEntry): void {
    this.undoStack.push(e);
    if (this.undoStack.length > HISTORY_LIMIT) this.undoStack.shift();
  }

  /** Mutate the project. The shape is re-normalised (clamped) afterwards. */
  update(fn: (p: Project) => void, opt: UpdateOptions = {}): void {
    const before = serialize(this.state);
    const now = Date.now();
    fn(this.state);
    this.state.params = normalize(this.state.params);
    this.state.palette = cleanPalette(this.state.palette);
    if (serialize(this.state) === before) return;
    if (this.tx) {
      // inside a transaction the undo entry is made at commit; redo is already invalid
      this.redoStack.length = 0;
      this.emit('edit');
      return;
    }
    const coalesce = opt.key !== undefined && opt.key === this.lastKey && (this.dragging || now - this.lastTime < COALESCE_MS) && this.undoStack.length > 0;
    if (!coalesce) this.pushUndo({ state: before, label: opt.label ?? DEFAULT_LABEL });
    else if (opt.label) this.undoStack[this.undoStack.length - 1].label = opt.label;
    this.redoStack.length = 0;
    this.lastKey = opt.key ?? '';
    this.lastTime = now;
    this.emit('edit');
  }

  /** Replace the whole project (import, preset load). Undoable. */
  load(next: Project, undoable = true, label = 'Load project'): void {
    this.tx = null;
    if (undoable) this.pushUndo({ state: serialize(this.state), label });
    else this.undoStack = [];
    this.redoStack.length = 0;
    this.state = { ...next, params: normalize(next.params), palette: cleanPalette(next.palette) };
    this.lastKey = '';
    this.emit('load');
  }

  undo(): boolean {
    this.commitTransaction();
    const prev = this.undoStack.pop();
    if (prev === undefined) return false;
    this.redoStack.push({ state: serialize(this.state), label: prev.label });
    this.state = deserialize(prev.state);
    this.lastKey = '';
    this.emit('history');
    return true;
  }

  redo(): boolean {
    this.commitTransaction();
    const next = this.redoStack.pop();
    if (next === undefined) return false;
    this.undoStack.push({ state: serialize(this.state), label: next.label });
    this.state = deserialize(next.state);
    this.lastKey = '';
    this.emit('history');
    return true;
  }

  /** Undo `steps` steps in one go (history list). Emits one change per step. Returns how many were undone. */
  undoSteps(steps: number): number {
    let n = 0;
    while (n < steps && this.undo()) n++;
    return n;
  }
  redoSteps(steps: number): number {
    let n = 0;
    while (n < steps && this.redo()) n++;
    return n;
  }

  // ---------------------------------------------------------------------------------------------- transactions

  /**
   * Group every update until commitTransaction into ONE undo step named `label` (no 700 ms timer involved), or throw
   * the lot away with cancelTransaction. Additive: plain update() callers and setDragging are unaffected. Starting a
   * second transaction while one is open commits the first.
   */
  beginTransaction(label = DEFAULT_LABEL): void {
    this.commitTransaction();
    this.tx = { base: serialize(this.state), label };
    this.lastKey = '';
  }

  /** Close the open transaction. Makes one undo entry if the project changed. Returns whether it did. */
  commitTransaction(): boolean {
    const tx = this.tx;
    if (!tx) return false;
    this.tx = null;
    this.lastKey = '';
    if (serialize(this.state) === tx.base) return false;
    this.pushUndo({ state: tx.base, label: tx.label });
    this.redoStack.length = 0;
    return true;
  }

  /** Roll the project back to where beginTransaction found it. No undo entry is left behind. */
  cancelTransaction(): boolean {
    const tx = this.tx;
    if (!tx) return false;
    this.tx = null;
    this.lastKey = '';
    if (serialize(this.state) === tx.base) return true;
    this.state = deserialize(tx.base);
    this.emit('history');
    return true;
  }

  /** Slider drag bookkeeping: dragging=true renders flat previews, release triggers a full build. */
  setDragging(on: boolean): void {
    if (this.dragging === on) return;
    this.dragging = on;
    if (on) this.dragBase = { state: serialize(this.state), undo: this.undoStack.slice(), redo: this.redoStack.slice() };
    else this.dragBase = null;
    if (!on) this.emit('settle');
  }

  /** Abort a drag started with setDragging(true): the project, undo and redo go back to how they were, with no undo entry. */
  cancelDrag(): boolean {
    const base = this.dragBase;
    this.dragBase = null;
    if (!this.dragging) return false;
    this.dragging = false;
    if (!base) { this.emit('settle'); return false; }
    this.state = deserialize(base.state);
    this.undoStack = base.undo;
    this.redoStack = base.redo;
    this.lastKey = '';
    this.emit('history');
    return true;
  }

  // ---------------------------------------------------------------------------------------------- persistence

  private scheduleSave(): void {
    if (this.saveTimer) clearTimeout(this.saveTimer);
    this.saveTimer = globalThis.setTimeout(() => { this.saveTimer = 0; this.saveNow(); }, 400);
  }
  saveNow(): void { try { storageSet(AUTOSAVE_KEY, serialize(this.state)); } catch { /* ignore */ } }

  static restore(): Project | null {
    const raw = storageGet(AUTOSAVE_KEY);
    if (!raw) return null;
    try { return deserialize(raw); } catch { return null; }
  }

  // ---------------------------------------------------------------------------------------------- named presets

  static listPresets(): SavedPreset[] {
    const raw = storageGet(PRESETS_KEY);
    if (!raw) return [];
    try {
      const v = JSON.parse(raw) as SavedPreset[];
      return Array.isArray(v) ? v.filter((p) => p && typeof p.id === 'string' && typeof p.data === 'string') : [];
    } catch { return []; }
  }
  private static writePresets(list: SavedPreset[]): void { storageSet(PRESETS_KEY, JSON.stringify(list)); }

  savePreset(name: string): SavedPreset {
    const list = Store.listPresets();
    const nm = name.trim().slice(0, 60) || 'Preset';
    const existing = list.find((p) => p.name === nm);
    const entry: SavedPreset = { id: existing?.id ?? Math.random().toString(36).slice(2, 10), name: nm, time: Date.now(), data: serialize(this.state) };
    Store.writePresets(existing ? list.map((p) => (p === existing ? entry : p)) : [...list, entry]);
    return entry;
  }
  loadPreset(id: string): boolean {
    const p = Store.listPresets().find((x) => x.id === id);
    if (!p) return false;
    this.load(deserialize(p.data));
    return true;
  }
  static deletePreset(id: string): void { Store.writePresets(Store.listPresets().filter((p) => p.id !== id)); }
  static renamePreset(id: string, name: string): void {
    Store.writePresets(Store.listPresets().map((p) => (p.id === id ? { ...p, name: name.trim().slice(0, 60) || p.name } : p)));
  }
}
