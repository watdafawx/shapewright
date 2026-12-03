import type { BlockGrid } from '../gen/types';
import type { FloorConfig, WallConfig, CeilingConfig } from '../designers';

/** Five designer slots: BASE, PRIMARY, SECONDARY, TRIM, ACCENT. */
export type SlotBlocks = string[];

export type WallSide = 'north' | 'east' | 'south' | 'west';
export const wallSides: readonly WallSide[] = ['north', 'east', 'south', 'west'];

export type FloorSpec = FloorConfig & { slotBlocks?: SlotBlocks };
export type CeilingSpec = CeilingConfig & { slotBlocks?: SlotBlocks };
export type WallSpec = WallConfig & { slotBlocks?: SlotBlocks };

export interface Opening {
  wall: WallSide;
  /**
   * First interior block of the hole, counted along the wall's interior span from the left as seen from
   * OUTSIDE the room (0 = first interior block). 'center' centres it.
   */
  offset: number | 'center';
  width: number;
  height: number;
  kind: 'door' | 'window' | 'arch';
  /** blocks of wall left under the hole, above the floor top. Doors and arches default to 0, windows to 2. */
  sill?: number;
  /** block ring around the hole (both faces of the wall) */
  frame?: string;
  /** pane block filling a window / arch (middle wall layer) */
  glass?: string;
}

export interface RoomSpec {
  /** interior size, blocks. width = x, depth = z, height = y */
  width: number;
  depth: number;
  height: number;
  /** 1..3 */
  wallThickness: number;
  /** floor slab rows under the interior, 1..4 (default 1). Floor top row is y = 0. */
  floorThickness?: number;
  /** ceiling slab rows over the interior, 1..4 (default 1). Ignored when ceiling is null. */
  ceilingThickness?: number;
  floor: FloorSpec;
  /** null = open top */
  ceiling: CeilingSpec | null;
  /** null = no wall on that side (open) */
  walls: { north: WallSpec | null; east: WallSpec | null; south: WallSpec | null; west: WallSpec | null };
  /** shared defaults when a part has no slotBlocks of its own */
  themeId?: string;
  slotBlocks?: SlotBlocks;
  openings: Opening[];
  /** vertical post in each outer corner. `height` = top y of the post counted from floor top (default: wall top) */
  cornerPosts?: { block: string; height?: number };
  /** one-block band at y = 1 on both wall faces */
  baseTrim?: { block: string };
  /** one-block band on the top row of the walls, both faces */
  cornice?: { block: string };
  /** true (default): flat top. false: gable roof on top (needs `roof`, or falls back to PRIMARY block + generic stairs) */
  roofFlat?: boolean;
  roof?: { block: string; stairs: string };
  /** block for EMPTY ceiling cells (skylights). Default glass; '' = leave open */
  ceilingHoleBlock?: string;
}

export interface Bbox { min: [number, number, number]; max: [number, number, number] }
export interface RoomPart { name: string; bbox: Bbox }
export interface RoomResult { grid: BlockGrid; parts: RoomPart[] }
