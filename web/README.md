# Shapewright Web

Browser version of the Shapewright generators, palette tools and designers, for working on schematics outside the game and importing them later. Hosted as a static site (nginx in Docker on rig). Emphasis: performance and features.

Source of truth for behaviour is the Java mod in `../common/src/main/java/io/github/watdafawx/shapewright/` (`shape/`, `palette/`). The web code is a port, checked cell for cell against the Java output.

## Rules for every module

1. **No objects per block.** Cells are `Int32Array` of x,y,z triples. Voxel grids are typed arrays. Never `Map<string, ...>` keyed by `"x,y,z"` in hot paths; use packed integer keys or flat arrays.
2. **Same results as Java.** Port the algorithm exactly (same rounding, same iteration order where it affects output). The golden fixtures decide.
3. TypeScript strict. No `any` unless commented. No runtime dependencies beyond `three` and `fflate`.
4. Generation runs in a Web Worker; the UI thread only renders and edits parameters.
5. Each module has tests in `tests/` (vitest). `npm test` and `npm run typecheck` must pass.
6. Do not edit files outside your own folders. Shared contract: `src/gen/types.ts` (ask before changing it; additive changes only).

## Layout

```
web/
  fixtures/specs.json        dumped from ShapeType.java (committed)
  fixtures/golden.json       generated, gitignored (~30 MB): cells for ~700 cases
  src/gen/                   shape generators, modifiers, parts (boolean ops), Expr
  src/palette/               block palettes, patterns, suggestions, surface palettes
  src/io/                    NBT, vanilla structure .nbt, .litematic, Shapewright JSON
  src/render/                three.js voxel viewer
  src/ui/                    app shell, panels
  src/worker/                generation worker
  public/blocks/             block atlas + blocks.json (built by scripts/build-blocks.mjs)
  tests/
```

Regenerate fixtures (from the repo root, Git Bash or PowerShell):
`WEB_FIXTURES_DIR=web/fixtures ./gradlew.bat :common:test --tests "*WebFixtures*"` (PowerShell: `$env:WEB_FIXTURES_DIR='web\fixtures'; .\gradlew.bat ...`).

`golden.json` is an array of `{case, type, size, orientation, hollow, values, text, cells:[x,y,z,...], error?}`. `cells` is the exact output order of `ShapeGenerator.generate(p, 10000)`. Compare as sets first; then order if it matters for downstream code (it is sorted bottom layer first).

## Module APIs (code to these; they are being built in parallel)

```ts
// src/gen/index.ts
export const specs: ShapeSpec[];                              // from specs.json
export function defaultParams(type: string): ShapeParams;      // ShapeParams.defaults
export function normalize(p: ShapeParams): ShapeParams;        // the clamping constructor of ShapeParams
export function generate(p: ShapeParams, o?: GenOptions): GenResult;

// src/palette/index.ts
export interface BlockPalette { /* port of BlockPalette.java: weighted block entries + pattern */ }
export function applyPalette(res: GenResult, palette: BlockPalette, seed?: number): BlockGrid;
export const blocks: BlockInfo[];                              // loaded from public/blocks/blocks.json

// src/io/index.ts
export function exportStructureNbt(grid: BlockGrid): Uint8Array;           // vanilla structure .nbt (gzip)
export function exportLitematic(grid: BlockGrid, name: string): Uint8Array;
export function importAny(bytes: Uint8Array, fileName: string): BlockGrid; // .nbt / .litematic / .schem
export function paramsToJson(p: ShapeParams): string;           // Shapewright JSON (shape presets, parts)
export function paramsFromJson(json: string): ShapeParams;

// src/render/index.ts
export class VoxelView {
  constructor(canvas: HTMLCanvasElement);
  setCells(res: GenResult, color?: (label: number) => number): void;  // fast preview: flat colours per label
  setGrid(grid: BlockGrid): void;                                      // textured blocks
  resize(): void; dispose(): void;
}
```

## Build and run

`npm install`, `npm run dev`, `npm test`, `npm run build` (output `dist/`). Docker/nginx deployment lives in `docker/` and is deployed to rig under `G:\Storage\shapewright-web` (never anywhere else on rig).
