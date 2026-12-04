// Project state: the whole editable document (shape + parts, palette, seed, name), with undo/redo, autosave,
// named presets and share links. No DOM except localStorage (every access is guarded).
//
// Two encodings of a project, on purpose:
//  - serialize()/deserialize(): the Java-compatible interchange form (presets, `#p=` share links). PATH control points are
//    not part of it.
//  - snapshot(): the same JSON plus the PATH control points (`path`, `partPaths`). History, edit sessions, autosave and
//    named presets use this one, so nothing the editor holds is lost by an undo or a cancelled drag. deserialize() reads both.

import { strFromU8, strToU8, gzipSync } from 'fflate';
import { defaultParams, normalize } from '../gen';
import type { ShapeParams } from '../gen/types';
import { paramsFromJson } from '../io';
import { checkProjectVersion } from '../io/schema';
import { GUNZIP_MAX_IN, encodeShape, gunzipCapped } from '../io/presets';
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

/** A fresh project: the Sphere at its spec default size, so no control shows a "modified" marker before the first edit. */
export function defaultProject(): Project {
  return { name: 'Untitled', params: normalize(defaultParams('SPHERE')), palette: defaultPaletteState(), seed: 0 };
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

/** Java-compatible interchange text of a project (no PATH control points). Used for presets files and share links. */
export function serialize(p: Project): string {
  return JSON.stringify({ v: 1, name: p.name, seed: p.seed, palette: p.palette, shape: encodeShape(p.params) });
}

/** Lossless internal text of a project: the interchange form plus the PATH control points of the main shape and of each part. */
export function snapshot(p: Project): string {
  const o: Record<string, unknown> = { v: 1, name: p.name, seed: p.seed, palette: p.palette, shape: encodeShape(p.params) };
  if (p.params.path.length) o.path = Array.from(p.params.path);
  const partPaths = p.params.parts.slice(0, 16).map((q) => Array.from(q.shape.path));
  if (partPaths.some((a) => a.length)) o.partPaths = partPaths;
  return JSON.stringify(o);
}

const numberList = (v: unknown): number[] => (Array.isArray(v) ? v.filter((x): x is number => typeof x === 'number' && Number.isFinite(x)) : []);

/** Reads serialize() and snapshot() text alike. */
export function deserialize(text: string): Project {
  const o = JSON.parse(text) as { v?: number; name?: unknown; seed?: unknown; palette?: Partial<PaletteState>; shape?: unknown; path?: unknown; partPaths?: unknown };
  if (!o || typeof o !== 'object' || !o.shape) throw new Error('Not a Shapewright project');
  checkProjectVersion(o.v);
  let params = paramsFromJson(JSON.stringify({ shape: o.shape }));
  const path = numberList(o.path);
  const partPaths = Array.isArray(o.partPaths) ? o.partPaths.map(numberList) : [];
  if (path.length || partPaths.some((a) => a.length)) {
    params = normalize({
      ...params, path,
      parts: params.parts.map((q, i) => (partPaths[i]?.length ? { ...q, shape: { ...q.shape, path: partPaths[i] } } : q)),
    });
  }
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
/** Reads a share code. The compressed size is capped up front and the output while inflating, so a small code cannot expand into a huge one. */
export function decodeShare(code: string): Project {
  const c = code.trim();
  if (!c.startsWith('P1.')) throw new Error('Not a project share code');
  if (c.length - 3 > Math.ceil((GUNZIP_MAX_IN * 4) / 3) + 4) throw new Error('Share code too large');
  const bytes = unb64(c.slice(3));
  return deserialize(strFromU8(gunzipCapped(bytes)));
}

/** Anything pasteable: project code, #p= link, EBS1 shape code, Shapewright/mod JSON. `base` keeps palette and seed for shape-only input. */
export function parseAnyText(text: string, base: Project): Project {
  const t = text.trim();
  const hash = /[#&?]p=([A-Za-z0-9_.-]+)/.exec(t);
  if (hash) return decodeShare(hash[1]);
  if (t.startsWith('P1.')) return decodeShare(t);
  if (t.startsWith('{') && /"v"\s*:\s*\d+/.test(t) && /"palette"/.test(t)) return deserialize(t);
  return { ...base, params: paramsFromJson(t), palette: { ...base.palette, entries: base.palette.entries.map((e) => ({ ...e })) } };
}

// ------------------------------------------------------------------------------------------------ store

export type ChangeKind = 'edit' | 'load' | 'history' | 'settle';
type Listener = (kind: ChangeKind) => void;

export interface UpdateOptions {
  /** consecutive updates with the same key within 700 ms share one undo step (keyboard / number-box bursts). A gesture (setDragging) never merges with anything before or after it. */
  key?: string;
  /** human-readable name of this edit, shown as "Undo <label>" and in the history list (default "Edit") */
  label?: string;
}

/** One undo / redo step: the snapshot on the other side of the step, and what the step did. */
export interface HistoryEntry { state: string; label: string }
export const DEFAULT_LABEL = 'Edit';

const cap = (t: string): string => t.charAt(0).toUpperCase() + t.slice(1);
const words = (t: string): string => t.replace(/([a-z])([A-Z])/g, '$1 $2').replace(/[_-]+/g, ' ').toLowerCase();

/** A readable undo label from an update key such as `part2:gizmo:moveX`, `sculpt-2:extrude3`, `v:radius` or `size`; undefined when it has no meaning. */
export function keyLabel(key: string | undefined): string | undefined {
  if (!key) return undefined;
  const sc = /^sculpt(?:-?\d+):([a-zA-Z]+)\d*/.exec(key);
  if (sc) return `Sculpt ${words(sc[1])}`;
  const grp = /^group(\d+):(.*)$/.exec(key);
  if (grp) {
    const gm = /^gizmo:(move|rotate|scale)(.*)$/.exec(grp[2]);
    const n = Number(grp[1]) + 1;
    if (gm) return `${cap(gm[1])} group ${n}${gm[2] ? ` ${String(gm[2]).toUpperCase()}` : ''}`;
    if (grp[2].startsWith('nudge')) return `Nudge group ${n}`;
    return `Edit group ${n}`;
  }
  let obj = '';
  let rest = key;
  const m = /^(main|part(\d+)):(.*)$/.exec(key);
  if (m) { obj = m[1] === 'main' ? 'main' : `part ${Number(m[2]) + 1}`; rest = m[3]; }
  const on = obj ? ` ${obj}` : '';
  const g = /^gizmo:(move|rotate|scale)(.*)$/.exec(rest);
  if (g) return `${cap(g[1])}${on}${g[2] ? ` ${String(g[2]).toUpperCase()}` : ''}`;
  if (rest.startsWith('nudge')) return `Nudge${on}`;
  if (rest.startsWith('shape:')) return keyLabel(`${m ? m[1] : ''}${m ? ':' : ''}${rest.slice(6)}`) ?? `Edit${on}`;
  if (rest.startsWith('mods:')) return `Edit modifiers${on ? ` of${on}` : ''}`;
  if (rest.startsWith('v:')) return `Change ${words(rest.slice(2))}${on ? ` of${on}` : ''}`;
  if (rest.startsWith('mirror')) return `Change mirror${on ? ` of${on}` : ''}`;
  const simple: Record<string, string> = { size: 'Change size', orientation: 'Change orientation', hollow: 'Toggle hollow', name: 'Rename project', band: 'Change band size', pseed: 'Change seed', op: 'Change operation', block: 'Change block', center: 'Center part', Repeat: 'Change repeat', X: 'Change X', Y: 'Change Y', Z: 'Change Z' };
  if (simple[rest]) return `${simple[rest]}${on && !/^(Rename|Change band|Change seed)/.test(simple[rest]) ? ` of${on}` : ''}`;
  if (/^w\d+$/.test(rest)) return 'Change block weight';
  return undefined;
}
export const HISTORY_LIST_LIMIT = 20;

function storageGet(key: string): string | null { try { return localStorage.getItem(key); } catch { return null; } }
function storageSet(key: string, value: string): void { try { localStorage.setItem(key, value); } catch { /* quota or blocked */ } }

export interface SavedPreset { id: string; name: string; time: number; data: string }

/**
 * An edit session: every update between begin and end is ONE undo step (no 700 ms timer), or none when cancelled. It is the
 * only gesture mechanism; setDragging/cancelDrag (`kind: 'drag'`, flat previews while it runs) and begin/commit/cancelTransaction
 * (`kind: 'tx'`) are two doors into it. The undo stack is not touched until commit; the redo stack is emptied by the first real
 * edit and handed back exactly by cancel (or by a commit that changed nothing).
 */
interface Session {
  kind: 'drag' | 'tx';
  /** the project as it was when the session began */
  base: string;
  redo: HistoryEntry[];
  label: string | undefined;
  /** a label given at begin wins over the labels of the updates inside */
  fixed: boolean;
}

export class Store {
  /**
   * The live project. Change it through update()/load(): the store keeps the last text it wrote, so a direct write to
   * `state` is not seen until the next update, and is not undoable.
   */
  state: Project;
  private undoStack: HistoryEntry[] = [];
  private redoStack: HistoryEntry[] = [];
  private session: Session | null = null;
  private listeners = new Set<Listener>();
  private lastKey = '';
  private lastTime = 0;
  /** snapshot() of `state` as of the last change made here (null = not computed) */
  private cache: string | null = null;
  private saveTimer: ReturnType<typeof setTimeout> | 0 = 0;

  constructor(initial: Project) { this.state = initial; }

  /** true while a drag session is open: the app renders cheap previews */
  get dragging(): boolean { return this.session?.kind === 'drag'; }
  get inTransaction(): boolean { return this.session?.kind === 'tx'; }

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

  private snap(): string { return this.cache ?? (this.cache = snapshot(this.state)); }

  private pushUndo(e: HistoryEntry): void {
    this.undoStack.push(e);
    if (this.undoStack.length > HISTORY_LIMIT) this.undoStack.shift();
  }

  /** Mutate the project. The shape is re-normalised (clamped) afterwards. */
  update(fn: (p: Project) => void, opt: UpdateOptions = {}): void {
    const before = this.snap();
    const now = Date.now();
    fn(this.state);
    this.state.params = normalize(this.state.params);
    this.state.palette = cleanPalette(this.state.palette);
    const after = snapshot(this.state);
    this.cache = after;
    if (after === before) return;
    const s = this.session;
    if (s) {
      // the undo entry is made when the session commits; redo is invalid from the first real edit on
      const lab = opt.label ?? keyLabel(opt.key);
      if (lab && !s.fixed) s.label = lab;
      this.redoStack = [];
      this.emit('edit');
      return;
    }
    const coalesce = opt.key !== undefined && opt.key === this.lastKey && now - this.lastTime < COALESCE_MS && this.undoStack.length > 0;
    const label = opt.label ?? keyLabel(opt.key);
    if (!coalesce) this.pushUndo({ state: before, label: label ?? DEFAULT_LABEL });
    else if (label) this.undoStack[this.undoStack.length - 1].label = label;
    this.redoStack = [];
    this.lastKey = opt.key ?? '';
    this.lastTime = now;
    this.emit('edit');
  }

  /** Replace the whole project (import, preset load). Undoable. An open edit session is cancelled first. */
  load(next: Project, undoable = true, label = 'Load project'): void {
    this.endSession(false);
    if (undoable) this.pushUndo({ state: this.snap(), label });
    else this.undoStack = [];
    this.redoStack = [];
    this.state = { ...next, params: normalize(next.params), palette: cleanPalette(next.palette) };
    this.cache = null;
    this.lastKey = '';
    this.emit('load');
  }

  /**
   * Undo one step. An open transaction is committed first (it becomes the step that is undone); an open drag is cancelled
   * instead and nothing else happens (Esc-like), so a drag can never leave a half-applied edit behind.
   */
  undo(): boolean {
    if (this.dragging) { this.cancelDrag(); return false; }
    this.endSession(true);
    const prev = this.undoStack.pop();
    if (prev === undefined) return false;
    this.redoStack.push({ state: this.snap(), label: prev.label });
    this.state = deserialize(prev.state);
    this.cache = null;
    this.lastKey = '';
    this.emit('history');
    return true;
  }

  redo(): boolean {
    if (this.dragging) { this.cancelDrag(); return false; }
    this.endSession(true);
    const next = this.redoStack.pop();
    if (next === undefined) return false;
    this.undoStack.push({ state: this.snap(), label: next.label });
    this.state = deserialize(next.state);
    this.cache = null;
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

  // ---------------------------------------------------------------------------------------------- edit sessions

  private beginSession(kind: Session['kind'], label?: string): void {
    this.endSession(true);
    this.lastKey = ''; // a gesture never merges with the edit before it
    this.session = { kind, base: this.snap(), redo: this.redoStack, label, fixed: label !== undefined };
  }

  /**
   * Close the open session. commit: make one undo entry if the project changed (the redo stack is cleared by that change; a
   * session that ended where it began gets its redo stack back). Otherwise roll the project back and restore both stacks
   * exactly. Emits nothing; callers do. Returns whether the session changed the project (commit) or was open (cancel).
   */
  private endSession(commit: boolean): boolean {
    const s = this.session;
    if (!s) return false;
    this.session = null;
    this.lastKey = '';
    if (commit) {
      if (this.snap() === s.base) { this.redoStack = s.redo; return false; }
      this.pushUndo({ state: s.base, label: s.label ?? DEFAULT_LABEL });
      this.redoStack = [];
      return true;
    }
    if (this.snap() !== s.base) { this.state = deserialize(s.base); this.cache = null; }
    this.redoStack = s.redo;
    return true;
  }

  /**
   * Gesture bookkeeping: setDragging(true) opens a session (flat previews while it runs), setDragging(false) commits it as ONE
   * undo step and emits 'settle' (full build). Two gestures are always two steps, however close in time or key.
   */
  setDragging(on: boolean): void {
    if (this.dragging === on) return;
    if (on) {
      const hadTx = this.inTransaction;
      this.beginSession('drag');
      if (hadTx) this.emit('settle');
      return;
    }
    this.endSession(true);
    this.emit('settle');
  }

  /** Abort a drag started with setDragging(true): the project, undo and redo go back to how they were, with no undo entry. */
  cancelDrag(): boolean {
    if (!this.dragging) return false;
    this.endSession(false);
    this.emit('history');
    return true;
  }

  // ---------------------------------------------------------------------------------------------- transactions

  /**
   * Group every update until commitTransaction into ONE undo step named `label` (no 700 ms timer involved), or throw
   * the lot away with cancelTransaction. A thin door into the same session setDragging uses (without the flat previews).
   * Starting a session while another is open commits the first.
   */
  beginTransaction(label = DEFAULT_LABEL): void {
    const wasDrag = this.dragging;
    this.beginSession('tx', label);
    if (wasDrag) this.emit('settle');
  }

  /** Close the open transaction. Makes one undo entry if the project changed and tells subscribers ('settle'). Returns whether it did. */
  commitTransaction(): boolean {
    if (!this.inTransaction) return false;
    const changed = this.endSession(true);
    if (changed) this.emit('settle');
    return changed;
  }

  /** Roll the project back to where beginTransaction found it. No undo entry is left behind and the redo stack is restored. */
  cancelTransaction(): boolean {
    if (!this.inTransaction) return false;
    this.endSession(false);
    this.emit('history');
    return true;
  }

  // ---------------------------------------------------------------------------------------------- persistence

  private scheduleSave(): void {
    if (this.saveTimer) clearTimeout(this.saveTimer);
    this.saveTimer = globalThis.setTimeout(() => { this.saveTimer = 0; this.saveNow(); }, 400);
  }
  saveNow(): void { try { storageSet(AUTOSAVE_KEY, snapshot(this.state)); } catch { /* ignore */ } }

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
    const entry: SavedPreset = { id: existing?.id ?? Math.random().toString(36).slice(2, 10), name: nm, time: Date.now(), data: snapshot(this.state) };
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
