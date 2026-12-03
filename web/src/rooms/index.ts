/**
 * Room / building composer: assembles one schematic from floor, wall and ceiling designer output.
 *
 *   composeRoom(spec)              one room: floor, 4 walls, ceiling, openings, posts, trims, optional gable roof
 *   composeBuilding(rooms, opts)   rooms stacked vertically with shared slabs, optional stairwell
 *   composeLayout(placements)      rooms side by side with shared walls (rowLayout() computes positions)
 *   suggestSpec(w, d, h, style)    a ready RoomSpec per style
 *   validateSpec(spec)             readable problems, [] when valid
 *   tileRow / fitDesigned          wall tiling and stretch used internally
 */
export { composeRoom, validateSpec, roomGeo, wallFrame, cutOpenings, type RoomGeo, type WallFrame } from './compose';
export { composeBuilding, composeLayout, rowLayout, type BuildingOptions, type Placement } from './building';
export { suggestSpec, resolveRoomStyle, roomStyles, type RoomStyle } from './presets';
export { fitDesigned, tileRow, axisMap, type Fitted } from './fit';
export { Canvas } from './canvas';
export {
  wallSides,
  type Bbox, type CeilingSpec, type FloorSpec, type Opening, type RoomPart, type RoomResult, type RoomSpec,
  type SlotBlocks, type WallSide, type WallSpec,
} from './types';
