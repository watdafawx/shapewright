/**
 * Shapewright palette module — public API.
 *
 * Ported from common/src/main/java/io/github/watdafawx/shapewright/palette/:
 * BlockPalette, PalettePattern, PalettePresets, PaletteSuggester,
 * SurfacePaletteGenerator, BlockColorCache, and PaletteSystem.
 */

export {
  blocks,
  loadBlocks,
  setBlocks,
  isBlocksLoaded,
  catalogVersion,
  getBlock,
  rgbOf,
  BlockColorCache,
  colors,
  distinctColors,
  colorOf,
  swatches,
  type BlockInfo,
  type BlockShape,
  type BlockTex,
  type Swatch,
} from './blocks.js';

export {
  PALETTE_PATTERNS,
  patternIndex,
  packBlockPos,
  valueNoise,
  type PalettePattern,
} from './pattern.js';

export {
  MAX_PALETTE_ENTRIES,
  defaultPalette,
  createPalette,
  normalizePalette,
  expandPalette,
  clampBand,
  isPalettePattern,
  paletteToJson,
  paletteFromJson,
  type BlockPalette,
  type WeightedBlock,
  type PaletteEntry,
  type PaletteJson,
} from './palette.js';

export {
  applyPalette,
  overlaySaved,
  type ApplyPaletteOptions,
} from './apply.js';

export {
  presets,
  basePresets,
  presetTags,
  presetToPalette,
  parsePresetsJson,
  type PalettePreset,
} from './presets.js';

export {
  SUGGEST_MODES,
  MIN_DIFFERENCE,
  suggest,
  suggestFromBlocks,
  lab,
  lch,
  distance,
  type SuggestMode,
} from './suggester.js';

export {
  LIGHT_BLOCKS,
  EXCLUDE_FRAGMENTS,
  generateSurfacePalette,
  rgbToHsl,
  type SurfacePalette,
} from './surface.js';

export {
  colorPalettes,
  colorPaletteById,
  type ColorPalette,
  type ColorPaletteSource,
} from './colorPalettes.js';

export {
  blocksFromColors,
  matchColors,
  thinColors,
  patternFor,
  paletteFromColorPalette,
  themeFromColors,
  themeRoleColors,
  hexToRgb,
  rgbToHex,
  type BlocksFromColorsOptions,
  type ColorMatch,
} from './fromColors.js';

export {
  parseColorInput,
  importColors,
  fetchLospecPalette,
  lospecSlugOf,
  lospecFailMessage,
  ColorImportError,
  type ParsedColors,
  type ColorInputFormat,
  type Fetcher,
} from './colorImport.js';
