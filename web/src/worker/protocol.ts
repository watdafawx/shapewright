// Messages between the UI thread and the generation worker. Types only (plus tiny helpers): safe to import anywhere.

import type { ShapeParams } from '../gen/types';
import type { BlockInfo, PalettePattern } from '../palette';
import type { MeshData } from '../render/mesh';
import type { SchematicCounts } from '../palette/fromSchematic';

export interface PaletteState {
  entries: { block: string; weight: number }[];
  pattern: PalettePattern;
  band: number;
}

export type GenMode = 'fast' | 'full';

/** Smooth fit of the main block: slabs / stairs follow the shape surface. The palette is bypassed (one block family). */
export interface FitArgs { mode: 'slabs' | 'slabs+stairs'; block: string }

export interface GenArgs {
  params: ShapeParams;
  palette: PaletteState;
  /** pattern seed for the palette (RANDOM / NOISE ...) */
  seed: number;
  mode: GenMode;
  /** full mode only: post a flat-colour preview first when the shape is big */
  progressive: boolean;
  /** smooth fit with slabs / stairs (omit for plain cubes) */
  fit?: FitArgs;
  /**
   * Drag preview (gen/dragSplit.ts): the part indices being dragged. The frame's mesh then holds only those parts; the rest of
   * the build comes as `split.rest`, built once per drag (null while the worker's copy is still current).
   */
  split?: number[];
}

/** The rest of the build during a split drag frame (see GenArgs.split). */
export interface SplitRest { rest: MeshData | null; restPalette: string[] | null }

export interface GenStats {
  cells: number;
  /** content size in blocks (W, H, D) */
  size: [number, number, number];
  min: [number, number, number];
  max: [number, number, number];
  ms: { gen: number; palette: number; mesh: number; total: number };
  /** [blockstate, count] sorted by count, descending. Null for flat previews (no palette applied). */
  counts: [string, number][] | null;
  /** cells per label, index = label + 1 (MAIN first) */
  labelCounts: number[];
  quads: number;
  /** shown in the HUD when set (e.g. a degraded preview) */
  note?: string;
}

export interface SchematicInfo {
  name: string;
  size: [number, number, number];
  blocks: number;
  distinct: number;
}

export interface ThumbCells { type: string; cells: Int32Array }

/** Placed inclusive cell box of a part (the main shape's last), in the coordinates of the generated cells. */
export type PartBox = { lo: number[]; hi: number[] };

export type Req =
  | { t: 'init'; blocks: BlockInfo[]; atlas: { cols: number; rows: number } }
  | { t: 'import'; id: number; bytes: Uint8Array; fileName: string; name: string }
  | { t: 'dropSchematic'; name: string }
  /** block counts (and counts per role) of an imported schematic; null when the name is unknown */
  | { t: 'schematicCounts'; id: number; name: string }
  /** `rev` is the document revision the request was made for; the worker echoes it on every frame */
  | { t: 'gen'; id: number; rev: number; args: GenArgs }
  | { t: 'center'; id: number; params: ShapeParams; index: number }
  | { t: 'boxes'; id: number; params: ShapeParams }
  | { t: 'groupBoxes'; id: number; params: ShapeParams }
  | { t: 'toSculpt'; id: number; params: ShapeParams }
  | { t: 'export'; id: number; format: 'nbt' | 'litematic' | 'schem'; name: string; args: Omit<GenArgs, 'mode' | 'progressive'> }
  | { t: 'grid'; id: number; args: Omit<GenArgs, 'mode' | 'progressive'> }
  | { t: 'thumbs'; id: number; types: string[] };

export type Res =
  | { t: 'ready' }
  | { t: 'frame'; id: number; rev: number; stage: GenMode; final: boolean; mode: GenMode; mesh: MeshData; gridPalette: string[] | null; stats: GenStats; boxes: (PartBox | null)[]; groupBoxes: (PartBox | null)[]; split?: SplitRest }
  | { t: 'result'; id: number; value: unknown }
  | { t: 'error'; id: number; message: string };

export type ExportResult = { bytes: Uint8Array; blocks: number; size: [number, number, number] };
