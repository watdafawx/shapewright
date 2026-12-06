// Messages between the UI thread and the document worker (schematic tools, designer meshing, import/export).
// Types only: safe to import anywhere.

import type { BlockGrid } from '../gen/types';
import type { ConceptSpec } from '../concept/spec';
import type { CeilingConfig, DesignerConfig, FloorConfig, WallConfig } from '../designers';
import type { BlockFamily, FitMode } from '../fit';
import type { BuildingOptions, RoomPart, RoomSpec } from '../rooms';
import type { BlockInfo } from '../palette';
import type { MeshData } from '../render/mesh';
import type { DiffResult, GridStats, LayerMaterials, MaterialEntry, MergeMode, ScaleMode, SheetTile } from '../tools';
import type { GenStats, PaletteState } from './protocol';

export type Axis = 'x' | 'y' | 'z';
export type V3 = [number, number, number];

/** What the viewport needs to show a grid (same pieces as a generation frame). */
export interface ViewData {
  mesh: MeshData;
  gridPalette: string[];
  stats: GenStats;
}

export interface TerrainLayerArg { block: string; maxFraction: number }

/** One edit of the document. Every op returns a new grid. */
export type DocOp =
  | { k: 'rotate'; axis: Axis; turns: number }
  | { k: 'flip'; axis: Axis }
  | { k: 'symmetrize'; axis: Axis; keep: 'low' | 'high' }
  | { k: 'center'; axes: string }
  | { k: 'translate'; d: V3 }
  | { k: 'crop'; min: V3; max: V3 }
  | { k: 'trim' }
  | { k: 'pad'; lo: V3; hi: V3 }
  | { k: 'scale'; factor: number; mode: ScaleMode }
  | { k: 'replace'; from: string; to: string; matchProperties: boolean; keepProperties?: boolean }
  | { k: 'replacePalette'; from: string; palette: PaletteState; seed: number; matchProperties: boolean }
  | { k: 'remove'; block: string; matchProperties: boolean }
  | { k: 'hollow'; thickness: number; connectivity: 6 | 26; exteriorOnly: boolean }
  | { k: 'fillHollow'; block: string }
  | { k: 'scatter'; from: string; to: string[]; chance: number; seed: number; matchProperties: boolean }
  | { k: 'trimEdges'; from?: string; trim: string; mode: 'edges' | 'corners'; matchProperties: boolean }
  | { k: 'lights'; block: string; spacing: number; faces: 'side' | 'all' | 'down'; from?: string; matchProperties: boolean }
  | { k: 'merge'; other: BlockGrid; mode: MergeMode; offset: V3; keep: 'a' | 'b' }
  | { k: 'array'; nx: number; ny: number; nz: number; gapX: number; gapY: number; gapZ: number }
  | { k: 'radial'; count: number; axis: Axis; startAngle: number; rotateStates: boolean }
  | { k: 'compact' }
  | { k: 'smooth'; mode: FitMode; family?: BlockFamily | 'auto' }
  | { k: 'pixelArt'; rgba: Uint8ClampedArray; w: number; h: number; width: number; dither: 'none' | 'floyd'; plane: 'xy' | 'xz'; subset?: string[]; allowTransparent?: boolean }
  | { k: 'terrain'; rgba: Uint8ClampedArray; w: number; h: number; width: number; maxHeight: number; minHeight: number; invert: boolean; fractionOf: 'maxHeight' | 'column'; layers?: TerrainLayerArg[] }
  | { k: 'obj'; text: string; mtl?: string; resolution: number; hollow: boolean; block: string; zUp: boolean; subset?: string[] };

export interface SheetArgs { axis: Axis; cellPx: number; gridEvery: number; ghost: boolean; columns?: number }

export type DocJob =
  | { k: 'op'; op: DocOp; grid: BlockGrid | null; view: boolean }
  | { k: 'view'; grid: BlockGrid }
  | { k: 'import'; bytes: Uint8Array; fileName: string; view: boolean }
  | { k: 'export'; format: 'nbt' | 'litematic' | 'schem'; name: string; grid: BlockGrid }
  | { k: 'materials'; grid: BlockGrid; byState: boolean }
  | { k: 'sheet'; grid: BlockGrid; args: SheetArgs }
  | { k: 'layerMaterials'; grid: BlockGrid; axis: Axis }
  | { k: 'analyze'; grid: BlockGrid; other: BlockGrid | null }
  | { k: 'variants'; config: DesignerConfig; n: number; seed: number; /** set: mutations of the config at this strength; unset: variants() */ strength?: number }
  | { k: 'room'; build: RoomBuild; view: boolean }
  | { k: 'concept'; spec: ConceptSpec; view: boolean };

/** What the Rooms mode asks the worker to compose. */
export type RoomBuild =
  | { kind: 'room'; spec: RoomSpec }
  | { kind: 'building'; floors: RoomSpec[]; opts: BuildingOptions }
  | { kind: 'layout'; specs: RoomSpec[]; axis: 'x' | 'z' };

export interface OpResult { grid: BlockGrid; count: number; message: string; view?: ViewData }
export interface ViewResult { view: ViewData }
export interface VariantsResult { configs: DesignerConfig[]; designs: { width: number; height: number; slots: Int8Array }[] }
export interface RoomJobResult { grid: BlockGrid; parts: RoomPart[]; message: string; view?: ViewData }
export interface ExportJobResult { bytes: Uint8Array; blocks: number; size: V3 }
export interface MaterialsResult { entries: MaterialEntry[]; blocks: number; items: number }
export interface SheetResult { width: number; height: number; tiles: SheetTile[]; data: Uint8ClampedArray | null; layers: number; cellPx: number }
export interface LayerMaterialsResult { layers: LayerMaterials[] }
export interface AnalyzeResult { stats: GridStats; diff: DiffResult | null }

export type JobResultMap = {
  op: OpResult;
  view: ViewResult;
  import: OpResult;
  export: ExportJobResult;
  materials: MaterialsResult;
  sheet: SheetResult;
  layerMaterials: LayerMaterialsResult;
  analyze: AnalyzeResult;
  variants: VariantsResult;
  room: RoomJobResult;
  concept: OpResult;
};
export type JobResult = JobResultMap[keyof JobResultMap];

export type DocReq =
  | { t: 'init'; blocks: BlockInfo[]; atlas: { cols: number; rows: number } | null }
  | { t: 'job'; id: number; job: DocJob };

export type DocRes =
  | { t: 'ready' }
  | { t: 'done'; id: number; value: JobResult }
  | { t: 'error'; id: number; message: string };

/** Designer configs keep their own module's types so the UI and tests share them. */
export type DesignerKind = 'floor' | 'wall' | 'ceiling';
export type DesignerConfigs = { floor: FloorConfig; wall: WallConfig; ceiling: CeilingConfig };
