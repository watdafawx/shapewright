// Generation pipeline: params -> generate() -> (palette | flat labels) -> mesh. Pure (no DOM, no three): runs inside the
// worker and in node tests.

import { centeredOffset, defaultParams, generate, generateWithBoxes, groupBoxes as groupBoxesOf, partBoxes } from '../gen';
import { toSculpt } from '../gen/sculpt';
import { mergeBoxes, splitParams } from '../gen/dragSplit';
import type { BlockGrid, GenOptions, GenResult, ShapeParams } from '../gen/types';
import { applyPalette, overlaySaved, rgbOf, setBlocks, type BlockInfo } from '../palette';
import { matIsIdentity, transformState } from '../tools/state';
import { defaultBlockStyle, guessBlockColor } from '../render/style';
import { buildGridMesh, buildMesh, defaultLabelColor, type MeshData } from '../render/mesh';
import { blockName, makePaletteTable, type BlockStyle } from '../render/style';
import { exportLitematic, exportSpongeSchem, exportStructureNbt, importAny } from '../io';
import { countSchematic, type SchematicCounts } from '../palette/fromSchematic';
import { blockFamily, fitGenerate } from '../fit';
import type { ExportResult, GenArgs, GenMode, GenStats, PaletteState, PartBox, SchematicInfo, SplitRest, ThumbCells } from './protocol';

const MAX_FLAT_VOLUME = 1 << 28;
const NO_CELLS = new Int32Array(0);
const FOLIAGE = 0x6fa43a;
/** blocks missing from the catalog (modded, renamed) with no colour to guess from the name */
export const NEUTRAL_BLOCK = 0x9a9a9a;
const now = (): number => performance.now();
const isAirState = (s: string): boolean => /^(minecraft:)?(air|cave_air|void_air)$/.test(s.split('[')[0]);

export interface GenOutput { stage: GenMode; final: boolean; mode: GenMode; mesh: MeshData; gridPalette: string[] | null; stats: GenStats; boxes: (PartBox | null)[]; groupBoxes: (PartBox | null)[]; split?: SplitRest }

export class Pipeline {
  private info = new Map<string, BlockInfo>();
  private atlas: { cols: number; rows: number } | null = null;
  private schem = new Map<string, Int32Array>();
  /** each schematic's own blocks, same coordinates as its cells in `schem` (for shapes set to use their saved blocks) */
  private schemBlocks = new Map<string, BlockGrid>();
  private cache: { key: string; grid: BlockGrid; res: GenResult } | null = null;
  /** the rest half of the current split drag (key of its args, its boxes); cleared by every whole build */
  private splitRest: { key: string; boxes: (PartBox | null)[]; groupBoxes: (PartBox | null)[] } | null = null;
  readonly style: BlockStyle = (state) => {
    const b = this.info.get(state.includes('[') ? state.slice(0, state.indexOf('[')) : state);
    if (!b) {
      // not in the block catalog (e.g. a modded block from a schematic): a colour guessed from the name, else neutral grey
      if (this.info.size === 0) return undefined;
      const d = defaultBlockStyle(state);
      return d === null ? null : { color: guessBlockColor(state) ?? NEUTRAL_BLOCK };
    }
    // grass tops and leaves ship grey in the atlas; Minecraft tints them by biome
    const tinted = b.tint === true || b.id.endsWith('grass_block') || b.id.endsWith('_leaves') || b.id.endsWith(':grass') || b.id.endsWith('fern') || b.id.endsWith('vine');
    return { color: rgbOf(b.color), tiles: [b.tex.top, b.tex.side, b.tex.bottom], tint: tinted ? FOLIAGE : undefined };
  };

  init(blocks: readonly BlockInfo[], atlas: { cols: number; rows: number } | null): void {
    this.info.clear();
    for (const b of blocks) this.info.set(b.id, b);
    this.atlas = atlas;
  }

  options(): GenOptions {
    return { schematics: (name) => this.schem.get(name) ?? NO_CELLS, schematicBlocks: (name) => this.schemBlocks.get(name) };
  }

  // ------------------------------------------------------------------------------------------ schematics

  importSchematic(bytes: Uint8Array, fileName: string, name: string): SchematicInfo {
    const g = importAny(bytes, fileName);
    const air = g.palette.map(isAirState);
    const [sx, sy, sz] = g.size;
    let n = 0;
    const used = new Set<number>();
    for (let i = 0; i < g.voxels.length; i++) { const v = g.voxels[i]; if (!air[v]) { n++; used.add(v); } }
    const cells = new Int32Array(n * 3);
    let o = 0, i = 0;
    for (let y = 0; y < sy; y++) for (let z = 0; z < sz; z++) for (let x = 0; x < sx; x++, i++) {
      if (air[g.voxels[i]]) continue;
      cells[o++] = x; cells[o++] = y; cells[o++] = z;
    }
    this.schem.set(name, cells);
    // cells start at 0,0,0 like the grid's voxels, so the grid itself is the saved-block lookup
    this.schemBlocks.set(name, { origin: [0, 0, 0], size: [sx, sy, sz], palette: g.palette, voxels: g.voxels });
    return { name, size: [sx, sy, sz], blocks: n, distinct: used.size };
  }

  /** Block counts per block and per role (see palette/fromSchematic.ts); null for a name that was never imported. */
  schematicCounts(name: string): SchematicCounts | null {
    const g = this.schemBlocks.get(name);
    return g ? countSchematic(g) : null;
  }

  dropSchematic(name: string): void { this.schem.delete(name); this.schemBlocks.delete(name); }

  // ------------------------------------------------------------------------------------------ generation

  private key(a: Pick<GenArgs, 'params' | 'palette' | 'seed' | 'fit'>): string {
    return JSON.stringify([a.params, Array.from(a.params.path), a.palette, a.seed, a.params.parts.map((p) => p.block), a.fit ?? null]);
  }

  /**
   * Flat label colours. Greedy merging pays off on dense shapes but is very slow on big sparse ones (a hollow sphere of
   * radius 256 takes 3 s greedy, 0.6 s plain), so it is only used when the bounding volume is small or well filled.
   */
  private flat(res: GenResult): { mesh: MeshData; ms: number } {
    const t = now();
    let max = -1;
    for (let i = 0; i < res.labels.length; i++) if (res.labels[i] > max) max = res.labels[i];
    const colors: number[] = [];
    for (let l = -1; l <= max; l++) colors.push(defaultLabelColor(l));
    const c = res.cells;
    let x0 = 1 << 30, y0 = x0, z0 = x0, x1 = -x0, y1 = x1, z1 = x1;
    for (let i = 0; i < c.length; i += 3) {
      if (c[i] < x0) x0 = c[i]; if (c[i] > x1) x1 = c[i];
      if (c[i + 1] < y0) y0 = c[i + 1]; if (c[i + 1] > y1) y1 = c[i + 1];
      if (c[i + 2] < z0) z0 = c[i + 2]; if (c[i + 2] > z1) z1 = c[i + 2];
    }
    const volume = (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1);
    const greedy = volume <= 4_000_000 || (c.length / 3) / volume > 0.15;
    const mesh = buildMesh(res.cells, res.labels, { greedy, shade: true, colors, maxVolume: MAX_FLAT_VOLUME });
    return { mesh, ms: now() - t };
  }

  private labelCounts(res: GenResult): number[] {
    const out: number[] = [0];
    for (let i = 0; i < res.labels.length; i++) {
      const k = res.labels[i] + 1;
      while (out.length <= k) out.push(0);
      out[k]++;
    }
    return out;
  }

  private stats(mesh: MeshData, res: GenResult, ms: GenStats['ms'], counts: GenStats['counts']): GenStats {
    const min = mesh.bounds.min, max = mesh.bounds.max;
    return {
      cells: res.cells.length / 3, min: [...min], max: [...max],
      size: [max[0] - min[0], max[1] - min[1], max[2] - min[2]], ms, counts,
      labelCounts: this.labelCounts(res), quads: mesh.quadCount,
    };
  }

  /** Runs the pipeline. `emit` receives an early flat preview (progressive) before the returned final result. */
  run(a: GenArgs, emit: (o: GenOutput) => void): GenOutput {
    if (a.split?.length && !a.fit) return this.runSplit(a, a.split);
    this.splitRest = null;
    const t0 = now();
    const { res, boxes, groupBoxes } = generateWithBoxes(a.params, this.options());
    const gen = now() - t0;
    if (a.mode === 'fast') {
      const f = this.flat(res);
      return { stage: 'fast', final: true, mode: 'fast', mesh: f.mesh, gridPalette: null, boxes, groupBoxes,
        stats: this.stats(f.mesh, res, { gen, palette: 0, mesh: f.ms, total: now() - t0 }, null) };
    }
    let meshMs = 0;
    if (a.progressive && res.cells.length > 90_000) {
      const f = this.flat(res);
      meshMs += f.ms;
      emit({ stage: 'fast', final: false, mode: 'full', mesh: f.mesh, gridPalette: null, boxes, groupBoxes,
        stats: this.stats(f.mesh, res, { gen, palette: 0, mesh: f.ms, total: now() - t0 }, null) });
    }
    const t1 = now();
    let grid: BlockGrid;
    try { grid = this.grid(res, a); } catch (err) { return this.tooBig(res, boxes, groupBoxes, gen, t0, err); }
    const palette = now() - t1;
    this.cache = { key: this.key(a), grid, res };
    const t2 = now();
    const { table, visible } = makePaletteTable(grid.palette, this.style, this.atlas);
    let mesh: MeshData;
    try { mesh = buildGridMesh(grid.origin, grid.size, grid.voxels, table, { greedy: true, shade: true, visible }); }
    catch (err) { return this.tooBig(res, boxes, groupBoxes, gen, t0, err, this.count(grid)); }
    meshMs = now() - t2;
    const counts = this.count(grid);
    const stats = this.stats(mesh, res, { gen, palette, mesh: meshMs, total: now() - t0 }, counts);
    if (a.fit) stats.cells = counts.reduce((n, c) => n + c[1], 0); // the fit adds and drops cells
    return { stage: 'full', final: true, mode: 'full', mesh, gridPalette: grid.palette, stats, boxes, groupBoxes };
  }

  /**
   * One drag step of a split preview: the rest of the build (built only when it changed since the last step) and the dragged
   * parts alone. Boxes come back in whole-build order. Neither half touches the export cache.
   */
  private runSplit(a: GenArgs, drag: number[]): GenOutput & { split: SplitRest } {
    const t0 = now();
    const { rest, moving } = splitParams(a.params, drag);
    const restArgs = { ...a, params: rest, split: undefined };
    const key = this.key(restArgs);
    let restOut: GenOutput | null = null;
    if (this.splitRest?.key !== key) {
      restOut = this.half(restArgs);
      this.splitRest = { key, boxes: restOut.boxes, groupBoxes: restOut.groupBoxes };
    }
    const mov = this.half({ ...a, params: moving, split: undefined });
    const merged = mergeBoxes(a.params, drag, this.splitRest!.boxes, mov.boxes, this.splitRest!.groupBoxes, mov.groupBoxes);
    mov.stats.ms.total = now() - t0;
    return { ...mov, ...merged, split: { rest: restOut?.mesh ?? null, restPalette: restOut?.gridPalette ?? null } };
  }

  /** a whole build of `a` (no progressive preview) without touching the export cache */
  private half(a: GenArgs): GenOutput {
    const keep = this.cache, keepSplit = this.splitRest;
    const out = this.run({ ...a, progressive: false }, () => {});
    this.cache = keep;
    this.splitRest = keepSplit;
    return out;
  }

  /** The textured grid does not fit in memory: show the flat preview instead (export still works). */
  private tooBig(res: GenResult, boxes: (PartBox | null)[], groupBoxes: (PartBox | null)[], gen: number, t0: number, err: unknown, counts: GenStats['counts'] = null): GenOutput {
    const f = this.flat(res);
    const stats = this.stats(f.mesh, res, { gen, palette: 0, mesh: f.ms, total: now() - t0 }, counts);
    stats.note = `Too large for a textured preview (${err instanceof Error ? err.message : String(err)}). Showing flat colours; export still works.`;
    return { stage: 'fast', final: true, mode: 'full', mesh: f.mesh, gridPalette: null, stats, boxes, groupBoxes };
  }

  private grid(res: GenResult, a: Pick<GenArgs, 'params' | 'palette' | 'seed' | 'fit'>): BlockGrid {
    // smooth fit: one block family, slabs and stairs follow the surface (the palette is bypassed)
    if (a.fit) {
      const family = blockFamily(a.fit.block);
      if (family) return fitGenerate(a.params, a.fit.mode, family);
    }
    const pal: PaletteState = a.palette;
    const partBlocks = a.params.parts.map((p) => p.block);
    const grid = applyPalette(res, { entries: pal.entries.map((e) => ({ block: e.block, weight: e.weight })), pattern: pal.pattern, band: pal.band },
      a.seed, { partBlocks });
    // schematics set to use their saved blocks: those cells take the file's block (turned / mirrored with the cell)
    if (res.saved && res.saved.states.length > 0) {
      const states = res.saved.states.map((st) => (matIsIdentity(st.m) ? st.state : transformState(st.state, st.m)));
      overlaySaved(grid, res, states, partBlocks);
    }
    return grid;
  }

  private count(grid: BlockGrid): [string, number][] {
    const n = new Int32Array(grid.palette.length);
    const v = grid.voxels;
    for (let i = 0; i < v.length; i++) n[v[i]]++;
    const out: [string, number][] = [];
    for (let i = 1; i < n.length; i++) if (n[i] > 0 && !isAirState(grid.palette[i])) out.push([grid.palette[i], n[i]]);
    // the same block can sit in the palette more than once with different states: merge by id
    return out.sort((x, y) => y[1] - x[1] || (x[0] < y[0] ? -1 : 1));
  }

  // ------------------------------------------------------------------------------------------ side requests

  export(format: 'nbt' | 'litematic' | 'schem', name: string, a: Omit<GenArgs, 'mode' | 'progressive'>): ExportResult {
    const key = this.key(a);
    let grid: BlockGrid;
    if (this.cache && this.cache.key === key) grid = this.cache.grid;
    else grid = this.grid(generate(a.params, this.options()), a);
    let blocks = 0;
    const air = grid.palette.map(isAirState);
    for (let i = 0; i < grid.voxels.length; i++) if (!air[grid.voxels[i]]) blocks++;
    const bytes = format === 'nbt' ? exportStructureNbt(grid) : format === 'schem' ? exportSpongeSchem(grid) : exportLitematic(grid, name);
    return { bytes, blocks, size: [grid.size[0], grid.size[1], grid.size[2]] };
  }

  /** The textured block grid of a build (cached result when the arguments match), for the Tools document. */
  gridOf(a: Omit<GenArgs, 'mode' | 'progressive'>): BlockGrid {
    if (this.cache && this.cache.key === this.key(a)) return this.cache.grid;
    return this.grid(generate(a.params, this.options()), a);
  }

  center(params: ShapeParams, index: number): [number, number, number] | null {
    return centeredOffset(params, index, this.options());
  }

  boxes(params: ShapeParams): ({ lo: number[]; hi: number[] } | null)[] {
    return partBoxes(params, this.options());
  }

  groupBoxes(params: ShapeParams): ({ lo: number[]; hi: number[] } | null)[] {
    return groupBoxesOf(params, this.options());
  }

  /** Bakes a shape (its deforms and modifiers) into a free-edit sculpt; throws when it is too large. Same as gen/sculpt toSculpt. */
  toSculpt(params: ShapeParams): ShapeParams {
    return toSculpt(params, this.options());
  }

  thumbs(types: string[]): ThumbCells[] {
    const out: ThumbCells[] = [];
    for (const type of types) {
      try { out.push({ type, cells: generate(defaultParams(type), this.options()).cells }); }
      catch { out.push({ type, cells: NO_CELLS }); }
    }
    return out;
  }
}

export { blockName };
