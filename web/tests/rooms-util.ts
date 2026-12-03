// Shared helpers for tests/rooms-*.test.ts (not a test file).
import type { BlockGrid } from '../src/gen/types';
import type { RoomSpec } from '../src/rooms';

/** Blockstate at room/world coordinates ('minecraft:air' outside the grid). */
export function at(g: BlockGrid, x: number, y: number, z: number): string {
  x -= g.origin[0]; y -= g.origin[1]; z -= g.origin[2];
  if (x < 0 || y < 0 || z < 0 || x >= g.size[0] || y >= g.size[1] || z >= g.size[2]) return 'minecraft:air';
  return g.palette[g.voxels[x + g.size[0] * (z + g.size[2] * y)]];
}
export const solid = (g: BlockGrid, x: number, y: number, z: number): boolean => at(g, x, y, z) !== 'minecraft:air';

const slots = ['minecraft:stone', 'minecraft:quartz_block', 'minecraft:bricks', 'minecraft:oak_planks', 'minecraft:sea_lantern'];

/** A plain, fully specified room with no relief so interior / wall closure checks are exact. */
export function plainSpec(over: Partial<RoomSpec> = {}): RoomSpec {
  const wall = { style: 'MEDIEVAL_BAY' as const, width: 11, height: 12, openWindow: false, battlements: false, seed: 1, bays: 1, doorway: false, depthLayers: 1 };
  return {
    width: 15, depth: 11, height: 8, wallThickness: 1,
    floor: { style: 'PARQUET', outline: 'SQUARE', width: 15, depth: 11, symmetry: 4, complexity: 2, seed: 1, border: true },
    ceiling: { style: 'COFFERED', width: 15, depth: 11, complexity: 2, depthLayers: 1, seed: 1, border: true },
    walls: { north: { ...wall }, east: { ...wall }, south: { ...wall }, west: { ...wall } },
    slotBlocks: slots, openings: [],
    ...over,
  };
}
