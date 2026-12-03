export const floorStyles = ['PROCEDURAL', 'MANDALA', 'FLORAL', 'SUNBURST', 'CRESCENT', 'COMPASS', 'ORNATE_TILE', 'MEDALLION', 'LABYRINTH', 'ROSE_WINDOW', 'GRADIENT', 'HERRINGBONE', 'PARQUET', 'RUG_RUNNER'] as const;
export const floorOutlines = ['QUATREFOIL', 'CIRCLE', 'SQUARE', 'OCTAGON', 'DIAMOND', 'SCALLOPED'] as const;
export const wallStyles = ['RANDOM', 'MEDIEVAL_BAY', 'GOTHIC_ARCH', 'CASTLE_WALL', 'CLASSICAL', 'TIMBER_FRAME'] as const;
export const ceilingStyles = ['COFFERED', 'RIBBED_VAULT', 'DOME', 'CHANDELIER', 'TIMBER_BEAMS', 'SKYLIGHT'] as const;
export type FloorStyle = typeof floorStyles[number];
export type FloorOutline = typeof floorOutlines[number];
export type WallStyle = typeof wallStyles[number];
export type CeilingStyle = typeof ceilingStyles[number];
export interface FloorConfig {
  style: FloorStyle; outline: FloorOutline; width: number; depth: number;
  symmetry: number; complexity: number; seed: number; border: boolean;
  /** Java screen toggle: PRIMARY and TRIM gain a second block above the base. */
  relief?: boolean;
}
export interface WallConfig {
  style: WallStyle; width: number; height: number; openWindow: boolean;
  battlements: boolean; seed: number; bays: number; doorway: boolean; depthLayers: number;
}
export interface CeilingConfig {
  style: CeilingStyle; width: number; depth: number; complexity: number;
  depthLayers: number; seed: number; border: boolean;
}
export interface Designed {
  kind: 'floor' | 'wall' | 'ceiling'; width: number; height: number;
  slots: Int8Array;
  /** Signed Java offsets stored as two's-complement bytes (255 = -1, 254 = -2). */
  relief: Uint8Array | null;
  depthLayers: number;
}
