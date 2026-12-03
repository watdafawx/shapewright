// Undo / redo for a schematic document. Entries hold whole grids (every tool returns a new grid), so memory is
// bounded by a voxel budget: the oldest undo steps are dropped first. No DOM.

import type { BlockGrid } from '../gen/types';

export interface DocEntry { grid: BlockGrid; label: string }

export interface HistoryOptions {
  /** most undo steps kept */
  maxSteps?: number;
  /** total voxels (2 bytes each) across current + undo + redo */
  maxVoxels?: number;
}

const voxels = (g: BlockGrid): number => g.voxels.length;

export class DocHistory {
  private undoStack: DocEntry[] = [];
  private redoStack: DocEntry[] = [];
  private _current: DocEntry | null = null;
  private listeners = new Set<() => void>();
  private maxSteps: number;
  private maxVoxels: number;

  constructor(o: HistoryOptions = {}) { this.maxSteps = o.maxSteps ?? 40; this.maxVoxels = o.maxVoxels ?? 120_000_000; }

  get current(): DocEntry | null { return this._current; }
  get grid(): BlockGrid | null { return this._current?.grid ?? null; }
  get canUndo(): boolean { return this.undoStack.length > 0; }
  get canRedo(): boolean { return this.redoStack.length > 0; }
  get undoLabel(): string | null { return this._current && this.undoStack.length ? this._current.label : null; }
  get redoLabel(): string | null { return this.redoStack.length ? this.redoStack[this.redoStack.length - 1].label : null; }
  get steps(): number { return this.undoStack.length; }

  subscribe(fn: () => void): () => void { this.listeners.add(fn); return () => this.listeners.delete(fn); }
  private emit(): void { for (const l of this.listeners) l(); }

  /** Start over with a new document (clears the history). */
  reset(entry: DocEntry | null): void {
    this.undoStack = []; this.redoStack = []; this._current = entry;
    this.emit();
  }

  /** The document changed to `entry`; the previous state becomes an undo step. */
  push(entry: DocEntry): void {
    if (this._current) this.undoStack.push(this._current);
    this.redoStack = [];
    this._current = entry;
    this.trim();
    this.emit();
  }

  undo(): DocEntry | null {
    const prev = this.undoStack.pop();
    if (!prev || !this._current) return null;
    this.redoStack.push(this._current);
    this._current = prev;
    this.emit();
    return prev;
  }

  redo(): DocEntry | null {
    const next = this.redoStack.pop();
    if (!next || !this._current) return null;
    this.undoStack.push(this._current);
    this._current = next;
    this.emit();
    return next;
  }

  /** voxels held by every entry */
  get memory(): number {
    let n = this._current ? voxels(this._current.grid) : 0;
    for (const e of this.undoStack) n += voxels(e.grid);
    for (const e of this.redoStack) n += voxels(e.grid);
    return n;
  }

  private trim(): void {
    while (this.undoStack.length > this.maxSteps) this.undoStack.shift();
    while (this.undoStack.length > 0 && this.memory > this.maxVoxels) this.undoStack.shift();
  }
}
