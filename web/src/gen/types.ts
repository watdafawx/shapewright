// Shared contract for the Shapewright web app. Every module codes against these types.
// Mirrors the Java mod (common/src/main/java/io/github/watdafawx/shapewright/shape/*).
// Performance rule: block positions are NEVER objects. A set of cells is an Int32Array of x,y,z triples.

export type Orientation = 'FLAT' | 'UPRIGHT_NS' | 'UPRIGHT_EW';
export type Sizing = 'SCREEN' | 'CLICKS' | 'PATH';
export type Operation = 'UNITE' | 'SUBTRACT' | 'INTERSECT' | 'EXCLUDE';

/** One entry of fixtures/specs.json (dumped from ShapeType.java by WebFixtures.java). */
export interface ParamSpec {
  key: string;
  default: number;
  min: number;
  max: number;
  /** a length that grows with the shape's size */
  scales: boolean;
  integer: boolean;
  step: number;
  /** choice names (value = chosen index); empty for numeric */
  options: string[];
}
export interface ShapeSpec {
  name: string;          // enum name, e.g. "GEAR"
  ordinal: number;
  defaultSize: number;
  hollowable: boolean;
  orientation: Orientation;
  params: ParamSpec[];   // shape params + shared modifier / build params
}

export interface Part {
  shape: ShapeParams;     // flat: shape.parts is always []
  operation: Operation;
  x: number; y: number; z: number;
  block: string;          // "" = use the main palette
  repeat: number;         // 1..64
  camo: string;
  /** editor only: id of the Group this part belongs to (see ShapeParams.groups); omitted when ungrouped */
  group?: string;
}

/**
 * Read by the Java mod since 5.14.0 (older versions ignore it). One level, no nesting. A group's member parts combine with each other by
 * their own operations into one grid; that grid then gets the group's mods, mirror, offset and repeat, and is combined
 * into the build with the group's operation. Members sit where they would without the group, shifted by x,y,z.
 */
export interface Group {
  id: string;             // 1..16 chars of A-Za-z0-9_-, unique within the shape
  name?: string;
  operation: Operation;
  x: number; y: number; z: number;
  repeat: number;         // 1..64
  hidden?: boolean;
  mirror?: { x?: number; y?: number; z?: number };
  mods?: Modifier[];
  /**
   * Web only. Group rotation in degrees (same range and step as a part's rotate_x/y/z: -180..180, step 15); omitted when 0.
   * Order: group mods -> mirror -> rotate about the pivot -> offset (x,y,z) -> repeat.
   */
  rx?: number; ry?: number; rz?: number;
  /**
   * Web only. The point the group rotates about, in the group's grid (after its mods and mirror): `anchor` 0 Center,
   * 1 Base center (centre x/z, lowest y), 2 Min corner, 3 Max corner of the grid's bounding box, plus x/y/z whole-block
   * offsets (-512..512). Omitted when default (anchor 0, offsets 0).
   */
  pivot?: { anchor: 0 | 1 | 2 | 3; x: number; y: number; z: number };
}

export type ModKind = 'extrude' | 'mirror' | 'array' | 'radial' | 'hollow' | 'smooth' | 'stretch' | 'taper' | 'twist' | 'bend' | 'shear' | 'wave' | 'grow' | 'noise' | 'decimate';

/** One entry of a shape's modifier stack (Java mod reads it since 5.14.0). */
export interface Modifier {
  kind: ModKind;
  on: boolean;
  v: Record<string, number>;
}

export interface ShapeParams {
  type: string;           // ShapeSpec.name
  size: number;           // 1..256
  values: Record<string, number>;  // every key of the spec (clamped); missing = default
  orientation: Orientation;
  hollow: boolean;
  sizing: Sizing;
  schematic: string;      // schematic name, or the text for TEXT / the formula for EQUATION
  parts: Part[];          // max 16
  /** editor only: part groups (max 8); omitted when none. Old code ignores it. */
  groups?: Group[];
  centerBlock: string;
  /** editor only: custom outliner name (max 40 chars, trimmed); omitted when unset. Old code ignores it. */
  name?: string;
  /** editor only: leave this shape out of the build (parts and the main shape) */
  hidden?: boolean;
  /** reflect this shape across planes in the build's coordinates; each value is twice the plane position (a cell c goes to value-1-c). Omitted when none. */
  mirror?: { x?: number; y?: number; z?: number };
  /** modifier stack, run in order after the built-in deform sliders (omitted when empty) */
  mods?: Modifier[];
  /** PATH sizing control points, x,y,z triples (max 64 points) */
  path: Int32Array | number[];
  /** SCULPT only: the filled cells, run-length encoded (see gen/sculptCode.ts); omitted for every other type */
  sculpt?: string;
}

/** Which part a cell came from: MAIN for the main shape, else the part index. */
export const MAIN = -1;

/** Output of the generators. cells: x,y,z triples, sorted bottom layer first like ShapeGenerator.generate(). */
export interface GenResult {
  cells: Int32Array;
  /** one per cell: MAIN or part index */
  labels: Int16Array;
  /**
   * Saved schematic blocks (see gen/savedBlocks.ts). Only present when GenOptions.schematicBlocks is given and a
   * schematic shape uses its saved blocks (`schematic_blocks` = 1). `ids[i]` is an index into `states` for cell i, or -1
   * where the palette (or the part's block override) decides.
   */
  saved?: { ids: Int32Array; states: SavedState[] };
}

/** A schematic's block as written in its file, and the turn / mirror the cell went through to get where it is. */
export interface SavedState {
  /** blockstate string from the schematic's palette, e.g. "minecraft:oak_stairs[facing=north,half=bottom]" */
  state: string;
  /** forward signed permutation matrix (row-major, x/y/z = east/up/south) to apply to the state's direction properties */
  m: number[];
}

export interface GenOptions {
  /** drop blocks further than this from the anchor along any axis (default 10_000) */
  maxAxis?: number;
  /** cells (x,y,z triples) of a named schematic, anchored like every other shape */
  schematics?: (name: string) => Int32Array;
  /**
   * The blocks of a named schematic (palette index per voxel, index 0 air) in the same coordinates as the cells of
   * `schematics(name)`: voxel (x - origin[0]) + sx * ((z - origin[2]) + sz * (y - origin[1])). With it, schematic shapes
   * set to use their saved blocks fill GenResult.saved. Omit it and generation output is unchanged.
   */
  schematicBlocks?: (name: string) => BlockGrid | undefined;
}

/** A block volume ready to render and export. */
export interface BlockGrid {
  /** inclusive min corner and size, in blocks */
  origin: [number, number, number];
  size: [number, number, number];
  /** blockstate strings, e.g. "minecraft:stone" or "minecraft:oak_stairs[facing=north,half=bottom]". Index 0 is air. */
  palette: string[];
  /** palette index per voxel, index = x + sx * (z + sz * y)  (x fastest, then z, then y), like vanilla .nbt order */
  voxels: Uint16Array;
}
