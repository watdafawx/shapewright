export const floorStyles = ['PROCEDURAL', 'MANDALA', 'FLORAL', 'SUNBURST', 'CRESCENT', 'COMPASS', 'ORNATE_TILE', 'MEDALLION', 'LABYRINTH', 'ROSE_WINDOW', 'GRADIENT', 'HERRINGBONE', 'PARQUET', 'RUG_RUNNER',
  // Added after the Java port (web-only): order is append-only, RNG seeds use the index.
  'CHECKER_MARBLE', 'GREEK_KEY', 'CHEVRON', 'BASKETWEAVE', 'STARBURST_TILE', 'COMPASS_INLAY',
  // Java's COMPOSED joined the Java enum after the web-only styles were added: its web index (20) is not its Java ordinal (14),
  // which is what the Java RNG seed uses, see floorSeedOrdinal. Keep it last (append-only).
  'COMPOSED'] as const;
/** The layers of a COMPOSED floor (FloorDesigner.FieldStyle / FrameStyle / FocalStyle; enum order matters for fromSeed). */
export const fieldStyles = ['PLAIN', 'WEATHERED', 'PARQUET', 'HERRINGBONE', 'DIAGONAL_TILE', 'GRADIENT', 'TUMBLING_BLOCK', 'OCTAGON_DOT'] as const;
export const frameStyles = ['NONE', 'INSET_BORDER', 'DOUBLE_PINSTRIPE', 'CORNER_BOSSES', 'RUNNER', 'GREEK_KEY'] as const;
export const focalStyles = ['NONE', 'MEDALLION', 'OCTAGON', 'DIAMOND', 'COMPASS'] as const;
export type FieldStyle = typeof fieldStyles[number];
export type FrameStyle = typeof frameStyles[number];
export type FocalStyle = typeof focalStyles[number];
/** FloorDesigner.ComposerConfig. `lightSpacing` 0 (or absent) picks 5 or 6 to suit the room, else 4..8. */
export interface ComposerConfig { field: FieldStyle; frame: FrameStyle; focal: FocalStyle; hiddenLighting: boolean; lightSpacing?: number }
export const floorOutlines = ['QUATREFOIL', 'CIRCLE', 'SQUARE', 'OCTAGON', 'DIAMOND', 'SCALLOPED'] as const;
export const wallStyles = ['RANDOM', 'MEDIEVAL_BAY', 'GOTHIC_ARCH', 'CASTLE_WALL', 'CLASSICAL', 'TIMBER_FRAME',
  'ARCHED_COLONNADE', 'BRICK_BOND', 'STAINED_WINDOW', 'TUDOR_HALF_TIMBER', 'SHOJI_SCREEN', 'ART_DECO', 'RUINED_WALL'] as const;
export const ceilingStyles = ['COFFERED', 'RIBBED_VAULT', 'DOME', 'CHANDELIER', 'TIMBER_BEAMS', 'SKYLIGHT',
  'GROIN_VAULT', 'STAR_VAULT', 'FAN_VAULT', 'OCTAGONAL_DOME', 'WAFFLE_GRID', 'SUNKEN_PANELS', 'STAINED_SKYLIGHT'] as const;
export type FloorStyle = typeof floorStyles[number];
export type FloorOutline = typeof floorOutlines[number];
export type WallStyle = typeof wallStyles[number];
export type CeilingStyle = typeof ceilingStyles[number];
export interface FloorConfig {
  style: FloorStyle; outline: FloorOutline; width: number; depth: number;
  symmetry: number; complexity: number; seed: number; border: boolean;
  /** Java screen toggle: PRIMARY and TRIM gain a second block above the base. */
  relief?: boolean;
  /** Layers of a COMPOSED floor; absent (or null) derives them from `seed` like Java (ComposerConfig.fromSeed). Other styles ignore it. */
  composer?: ComposerConfig | null;
}
export interface WallConfig {
  style: WallStyle; width: number; height: number; openWindow: boolean;
  battlements: boolean; seed: number; bays: number; doorway: boolean; depthLayers: number;
}
export interface CeilingConfig {
  style: CeilingStyle; width: number; depth: number; complexity: number;
  depthLayers: number; seed: number; border: boolean;
}
/** Grid value for a worn base (COMPOSED floor with a WEATHERED field only): not one of the five palette slots. */
export const WEAR = 5;
export interface Designed {
  kind: 'floor' | 'wall' | 'ceiling'; width: number; height: number;
  /** -1 empty, 0..4 the five palette slots, 5 (WEAR) worn base. */
  slots: Int8Array;
  /** Signed Java offsets stored as two's-complement bytes (255 = -1, 254 = -2). */
  relief: Uint8Array | null;
  depthLayers: number;
}

/** Styles added in the web port (no Java reference). They accept any width/height 5..129 (odd or even). */
export const extraFloorStyles = floorStyles.slice(14, 20) as readonly FloorStyle[];
export const extraWallStyles = wallStyles.slice(6) as readonly WallStyle[];
export const extraCeilingStyles = ceilingStyles.slice(6) as readonly CeilingStyle[];
export type DesignerConfig = FloorConfig | WallConfig | CeilingConfig;
