/**
 * Shapewright schematic toolbox: pure logic over BlockGrid (no DOM, worker safe).
 *
 *   transforms   rotateY/X/Z, rotate, flip, symmetrize (mirrorComplete), translate, center, crop, trim, pad, resizeBox, scale
 *   block edits  replaceBlocks, replaceWithPalette, removeBlock, hollowOut, fillHollow, floodFill, floodRegion, countBlocks, findBlocks
 *   combine      merge, arrayRepeat (stack), radialArray
 *   blueprints   renderLayer(s), layoutSheet, layerMaterialList
 *   analysis     stats, symmetryOf, diff
 *   converters   imageToPixelArt, heightmapToTerrain, objToVoxels
 *   states       transformState (blockstate rotate / mirror), compact
 */

export {
  AIR,
  PaletteBuilder,
  baseId,
  canonicalState,
  cloneGrid,
  compact,
  contentBounds,
  emptyGrid,
  finalize,
  formatState,
  indexAt,
  isAirId,
  matchMask,
  normalizeId,
  paletteUsage,
  parseState,
  solidCount,
  stateAt,
  worldBox,
  type Axis,
  type BlockMatcher,
  type LocalBounds,
  type ParsedState,
  type Vec3,
} from './grid.js';

export {
  IDENTITY,
  matDet,
  matFlip,
  matMul,
  matRot,
  matRotX,
  matRotY,
  matRotZ,
  transformPalette,
  transformState,
  type Mat,
} from './state.js';

export {
  applyMatrix,
  center,
  crop,
  flip,
  mirrorComplete,
  pad,
  resizeBox,
  rotate,
  rotateX,
  rotateY,
  rotateZ,
  scale,
  symmetrize,
  translate,
  trim,
  type ScaleMode,
} from './transform.js';

export {
  countBlocks,
  exteriorAir,
  fillHollow,
  findBlocks,
  floodFill,
  floodRegion,
  hollow,
  hollowOut,
  itemIdOf,
  materialsFromUsage,
  removeBlock,
  replaceBlocks,
  replaceWithPalette,
  type CountOptions,
  type EditResult,
  type FindOptions,
  type FloodOptions,
  type HollowOptions,
  type MaterialEntry,
  type ReplaceMap,
  type ReplaceOptions,
} from './edit.js';

export {
  placeLights,
  rollAt,
  scatterBlocks,
  trimEdges,
  type LightOptions,
  type ScatterOptions,
  type TrimOptions,
} from './detail.js';

export {
  arrayRepeat,
  merge,
  radialArray,
  stack,
  type ArrayOptions,
  type MergeMode,
  type MergeOptions,
  type RadialOptions,
} from './combine.js';

export {
  defaultColorFor,
  hashColor,
  layerMaterialList,
  layoutSheet,
  renderLayer,
  renderLayers,
  type ColorFor,
  type LayerImage,
  type LayerMaterials,
  type LayerOptions,
  type Sheet,
  type SheetOptions,
  type SheetTile,
} from './layers.js';

export { diff, stats, symmetryOf, type AxisSymmetry, type DiffResult, type GridStats } from './analysis.js';

export {
  ColorMatcher,
  heightmapToTerrain,
  imageToPixelArt,
  objToVoxels,
  parseMtl,
  parseObj,
  rgbToLab,
  type MatcherOptions,
  type ObjOptions,
  type PixelArtOptions,
  type TerrainLayer,
  type TerrainOptions,
} from './voxelize.js';
