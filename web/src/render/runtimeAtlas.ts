// Runtime texture atlas: the bundled vanilla atlas (32 x 16 tiles of 16 px) with the game's extra tiles stacked below it.
// Bridge tile t lives at combined tile 512 + t, i.e. column t % 32, row 16 + floor(t / 32). Same uv maths as before, just taller.

export const TILE_PX = 16;
export const ATLAS_COLS = 32;
export const VANILLA_ATLAS_ROWS = 16;
/** tallest combined atlas in tile rows (8192 px, safe on every GPU) */
export const MAX_ATLAS_ROWS = 512;

/** Rows of the combined atlas for an extra image `extraHeightPx` tall. */
export function combinedAtlasRows(extraHeightPx: number): number {
  const extra = Math.min(MAX_ATLAS_ROWS - VANILLA_ATLAS_ROWS, Math.max(0, Math.floor(extraHeightPx / TILE_PX)));
  return VANILLA_ATLAS_ROWS + extra;
}

export interface ComposedAtlas { canvas: HTMLCanvasElement; cols: number; rows: number }

/** Draw the vanilla atlas on top and the extra atlas under it. Both are expected to be 512 px wide. */
export function composeAtlas(vanilla: CanvasImageSource, extra: CanvasImageSource | null, extraWidth = 0, extraHeight = 0): ComposedAtlas {
  const rows = extra ? combinedAtlasRows(extraHeight) : VANILLA_ATLAS_ROWS;
  const canvas = document.createElement('canvas');
  canvas.width = ATLAS_COLS * TILE_PX;
  canvas.height = rows * TILE_PX;
  const g = canvas.getContext('2d');
  if (!g) throw new Error('2D canvas is not available');
  g.imageSmoothingEnabled = false;
  g.drawImage(vanilla, 0, 0);
  if (extra) {
    const h = (rows - VANILLA_ATLAS_ROWS) * TILE_PX;
    const w = Math.min(extraWidth, canvas.width);
    g.drawImage(extra, 0, 0, w, h, 0, VANILLA_ATLAS_ROWS * TILE_PX, w, h);
  }
  return { canvas, cols: ATLAS_COLS, rows };
}
