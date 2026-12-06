// Document jobs: schematic tools, import/export, analysis and meshing. Pure (no DOM, no three): runs inside the
// document worker and in node tests.

import { buildConcept } from '../concept/build';
import { generateAny, hashDesigned, mutate, variants as designVariants, type DesignerConfig } from '../designers';
import { smoothGrid } from '../fit';
import type { BlockGrid } from '../gen/types';
import { exportLitematic, exportSpongeSchem, exportStructureNbt, importAny } from '../io';
import { blocks, createPalette, getBlock, rgbOf } from '../palette';
import { buildGridMesh, meshTransferables, type MeshData } from '../render/mesh';
import { makePaletteTable, type BlockStyle } from '../render/style';
import { composeBuilding, composeLayout, composeRoom, rowLayout } from '../rooms';
import * as tools from '../tools';
import type {
  AnalyzeResult, DocJob, DocOp, ExportJobResult, JobResult, JobResultMap, LayerMaterialsResult, MaterialsResult, OpResult,
  RoomBuild, RoomJobResult, SheetResult, V3, VariantsResult, ViewData, ViewResult,
} from './docProtocol';
import type { GenStats } from './protocol';

const now = (): number => performance.now();
const FOLIAGE = 0x6fa43a;
const isAir = (s: string): boolean => /^(minecraft:)?(air|cave_air|void_air)$/.test(s.split('[')[0]);

let atlas: { cols: number; rows: number } | null = null;
export function setAtlas(a: { cols: number; rows: number } | null): void { atlas = a; }

/** Block style from the loaded catalog (grass and leaves are tinted like in the shape pipeline). */
export const catalogStyle: BlockStyle = (state) => {
  const b = getBlock(state.includes('[') ? state.slice(0, state.indexOf('[')) : state);
  if (!b) return undefined;
  const tinted = b.tint === true || b.id.endsWith('grass_block') || b.id.endsWith('_leaves') || b.id.endsWith(':grass') || b.id.endsWith('fern') || b.id.endsWith('vine');
  return { color: rgbOf(b.color), tiles: [b.tex.top, b.tex.side, b.tex.bottom], tint: tinted ? FOLIAGE : undefined };
};

/** Non-air voxel count and the per-state counts, merged by state string, most used first. */
export function countStates(grid: BlockGrid): { blocks: number; counts: [string, number][] } {
  const n = new Int32Array(Math.max(grid.palette.length, 1));
  const v = grid.voxels;
  for (let i = 0; i < v.length; i++) n[v[i]]++;
  const counts: [string, number][] = [];
  let total = 0;
  for (let i = 1; i < n.length; i++) {
    if (n[i] > 0 && !isAir(grid.palette[i])) { counts.push([grid.palette[i], n[i]]); total += n[i]; }
  }
  counts.sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1));
  return { blocks: total, counts };
}

/** Mesh a grid (textured when the atlas was set) and describe it the way a generation frame does. */
export function viewOf(grid: BlockGrid): ViewData {
  const t0 = now();
  const { blocks: total, counts } = countStates(grid);
  const { table, visible } = makePaletteTable(grid.palette, catalogStyle, atlas);
  const mesh = total === 0
    ? emptyMesh(grid)
    : buildGridMesh(grid.origin, grid.size, grid.voxels, table, { greedy: true, shade: true, visible });
  const min = mesh.bounds.min, max = mesh.bounds.max;
  const ms = now() - t0;
  const stats: GenStats = {
    cells: total, min: [...min], max: [...max], size: [max[0] - min[0], max[1] - min[1], max[2] - min[2]],
    ms: { gen: 0, palette: 0, mesh: ms, total: ms }, counts, labelCounts: [total], quads: mesh.quadCount,
  };
  return { mesh, gridPalette: grid.palette, stats };
}

function emptyMesh(grid: BlockGrid): MeshData {
  const o = grid.origin;
  return {
    positions: new Int16Array(0), colors: new Uint8Array(0), uvs: null, indices: new Uint32Array(0), origin: [o[0] - 1, o[1] - 1, o[2] - 1],
    bounds: { min: [o[0], o[1], o[2]], max: [o[0], o[1], o[2]] }, dims: [1, 1, 1], ids: new Uint16Array(1), idKind: 'palette',
    cellCount: 0, quadCount: 0, vertexCount: 0, buildMs: 0,
  } as MeshData;
}

const plural = (n: number, w: string): string => `${n.toLocaleString('en-US')} ${w}${n === 1 ? '' : 's'}`;
const dims = (g: BlockGrid): string => `${g.size[0]}×${g.size[1]}×${g.size[2]}`;

function done(grid: BlockGrid, count: number, message: string): OpResult { return { grid, count, message }; }

/** Run one document op against `grid` (null only for the ops that make a grid from nothing). */
export function runOp(op: DocOp, grid: BlockGrid | null): OpResult {
  switch (op.k) {
    case 'pixelArt': {
      const g = tools.imageToPixelArt(op.rgba, op.w, op.h, blocks, { width: op.width, dither: op.dither, plane: op.plane, subset: op.subset, allowTransparent: op.allowTransparent });
      return done(g, tools.solidCount(g), `pixel art ${dims(g)}, ${plural(tools.solidCount(g), 'block')}`);
    }
    case 'terrain': {
      const g = tools.heightmapToTerrain(op.rgba, op.w, op.h, { maxHeight: op.maxHeight, width: op.width, minHeight: op.minHeight, invert: op.invert, fractionOf: op.fractionOf, layers: op.layers });
      return done(g, tools.solidCount(g), `terrain ${dims(g)}, ${plural(tools.solidCount(g), 'block')}`);
    }
    case 'obj': {
      const g = tools.objToVoxels(op.text, { resolution: op.resolution, hollow: op.hollow, block: op.block, zUp: op.zUp, mtlText: op.mtl, blocksPalette: op.mtl ? blocks : undefined, subset: op.subset });
      if (g.voxels.length === 0) throw new Error('The OBJ file has no faces');
      return done(g, tools.solidCount(g), `voxelized ${dims(g)}, ${plural(tools.solidCount(g), 'block')}`);
    }
    default: break;
  }
  if (!grid) throw new Error('Load a schematic first');
  const solid = (g: BlockGrid): number => tools.solidCount(g);
  switch (op.k) {
    case 'rotate': {
      const g = tools.rotate(grid, op.axis, op.turns);
      return done(g, solid(g), `rotated ${((op.turns % 4) + 4) % 4 * 90}° around ${op.axis.toUpperCase()}, now ${dims(g)}`);
    }
    case 'flip': { const g = tools.flip(grid, op.axis); return done(g, solid(g), `flipped along ${op.axis.toUpperCase()}`); }
    case 'symmetrize': {
      const g = tools.symmetrize(grid, op.axis, op.keep);
      return done(g, solid(g), `mirrored the ${op.keep} half along ${op.axis.toUpperCase()}, ${plural(solid(g) - solid(grid), 'block')} net change`);
    }
    case 'center': { const g = tools.center(grid, op.axes); return done(g, solid(g), `centred on ${op.axes.toUpperCase()}`); }
    case 'translate': { const g = tools.translate(grid, op.d[0], op.d[1], op.d[2]); return done(g, solid(g), `moved by ${op.d.join(', ')}`); }
    case 'crop': {
      const g = tools.crop(grid, op.min, op.max);
      return done(g, solid(g), `cropped to ${dims(g)}, ${plural(solid(grid) - solid(g), 'block')} cut`);
    }
    case 'trim': { const g = tools.trim(grid); return done(g, solid(g), `trimmed to ${dims(g)}`); }
    case 'pad': { const g = tools.pad(grid, op.lo, op.hi); return done(g, solid(g), `padded to ${dims(g)}`); }
    case 'scale': {
      const g = tools.scale(grid, op.factor, op.mode);
      return done(g, solid(g), `scaled ${op.factor > 0 ? '×' : '÷'}${Math.abs(op.factor)}: ${dims(g)}, ${plural(solid(g), 'block')}`);
    }
    case 'replace': {
      const r = tools.replaceBlocks(grid, [[op.from, op.to]], { matchProperties: op.matchProperties, keepProperties: op.keepProperties });
      return done(r.grid, r.count, `${plural(r.count, 'block')} replaced`);
    }
    case 'replacePalette': {
      if (op.palette.entries.length === 0) throw new Error('The palette is empty');
      const pal = createPalette(op.palette.entries.map((e) => ({ block: e.block, weight: e.weight })), op.palette.pattern, op.palette.band);
      const r = tools.replaceWithPalette(grid, op.from, pal, op.seed, { matchProperties: op.matchProperties });
      return done(r.grid, r.count, `${plural(r.count, 'block')} repainted with the palette`);
    }
    case 'remove': {
      const r = tools.removeBlock(grid, op.block, { matchProperties: op.matchProperties });
      return done(r.grid, r.count, `${plural(r.count, 'block')} removed`);
    }
    case 'hollow': {
      const r = tools.hollowOut(grid, { thickness: op.thickness, connectivity: op.connectivity, exteriorOnly: op.exteriorOnly });
      return done(r.grid, r.count, `${plural(r.count, 'block')} removed from the inside`);
    }
    case 'scatter': {
      const r = tools.scatterBlocks(grid, { from: op.from, to: op.to, chance: op.chance, seed: op.seed, matchProperties: op.matchProperties });
      return done(r.grid, r.count, `${plural(r.count, 'block')} varied`);
    }
    case 'trimEdges': {
      const r = tools.trimEdges(grid, { from: op.from, trim: op.trim, mode: op.mode, matchProperties: op.matchProperties });
      return done(r.grid, r.count, `${plural(r.count, 'edge block')} trimmed`);
    }
    case 'lights': {
      const r = tools.placeLights(grid, { block: op.block, spacing: op.spacing, faces: op.faces, from: op.from, matchProperties: op.matchProperties });
      return done(r.grid, r.count, `${plural(r.count, 'light')} placed`);
    }
    case 'fillHollow': {
      const r = tools.fillHollow(grid, op.block);
      return done(r.grid, r.count, `${plural(r.count, 'enclosed cavity block')} filled`);
    }
    case 'merge': {
      const g = tools.merge(grid, op.other, op.offset, op.mode, { keep: op.keep });
      return done(g, solid(g), `${op.mode} merge: ${dims(g)}, ${plural(solid(g), 'block')}`);
    }
    case 'array': {
      const g = tools.arrayRepeat(grid, op);
      return done(g, solid(g), `${op.nx}×${op.ny}×${op.nz} array: ${dims(g)}, ${plural(solid(g), 'block')}`);
    }
    case 'radial': {
      const g = tools.radialArray(grid, { count: op.count, axis: op.axis, startAngle: op.startAngle, rotateStates: op.rotateStates });
      return done(g, solid(g), `${op.count} copies around ${op.axis.toUpperCase()}: ${dims(g)}, ${plural(solid(g), 'block')}`);
    }
    case 'compact': {
      const g = tools.compact(grid);
      return done(g, solid(g), `palette ${grid.palette.length} → ${g.palette.length} entries`);
    }
    case 'smooth': {
      if (op.mode === 'off') throw new Error('Choose slabs or slabs + stairs');
      const g = smoothGrid(grid, op.mode, op.family ?? 'auto');
      let changed = 0;
      for (let i = 0; i < g.voxels.length; i++) if (g.voxels[i] !== grid.voxels[i]) changed++;
      if (changed === 0) throw new Error('Nothing to smooth: needs full blocks with a slab or stair variant (stone, planks, bricks...) and exposed steps');
      return done(g, changed, `${plural(changed, 'block')} smoothed to ${op.mode === 'slabs' ? 'slabs' : 'slabs and stairs'}`);
    }
  }
}

/** Up to n different configs near `config`: variants() or, with a strength, plain mutations (deduplicated by output). */
export function makeVariants(config: DesignerConfig, n: number, seed: number, strength?: number): VariantsResult {
  let configs: DesignerConfig[];
  if (strength === undefined) configs = designVariants(config, n, seed);
  else {
    const seen = new Set<string>([hashDesigned(generateAny(config))]);
    configs = [];
    for (let i = 0; configs.length < n && i < n * 30; i++) {
      const c = mutate(config, strength, seed * 7919 + i);
      const h = hashDesigned(generateAny(c));
      if (!seen.has(h)) { seen.add(h); configs.push(c); }
    }
  }
  const designs = configs.map((c) => { const d = generateAny(c); return { width: d.width, height: d.height, slots: d.slots }; });
  return { configs, designs };
}

/** Compose a room, a stacked building or a row of rooms. */
export function composeBuild(build: RoomBuild): { grid: BlockGrid; parts: RoomJobResult['parts']; message: string } {
  const r = build.kind === 'room' ? composeRoom(build.spec)
    : build.kind === 'building' ? composeBuilding(build.floors, build.opts)
      : composeLayout(rowLayout(build.specs, build.axis));
  const n = tools.solidCount(r.grid);
  const what = build.kind === 'room' ? 'room' : build.kind === 'building' ? `${build.floors.length}-level building` : `${build.specs.length} rooms in a row`;
  return { grid: r.grid, parts: r.parts, message: `${what}: ${dims(r.grid)}, ${plural(n, 'block')}` };
}

function materials(grid: BlockGrid, byState: boolean): MaterialsResult {
  const entries = tools.countBlocks(grid, { byState });
  let blocksN = 0, items = 0;
  for (const e of entries) { blocksN += e.count; items += e.items; }
  return { entries, blocks: blocksN, items };
}

/** Auto cell size: big enough to read, small enough that the whole sheet stays under ~24 megapixels. */
export function autoCellPx(size: V3, axis: 'x' | 'y' | 'z'): number {
  const cols = axis === 'z' ? size[0] : axis === 'x' ? size[2] : size[0];
  const rows = axis === 'y' ? size[2] : size[1];
  const layers = axis === 'y' ? size[1] : axis === 'x' ? size[0] : size[2];
  for (const px of [16, 12, 10, 8, 6, 4, 3, 2, 1]) {
    const tile = cols * px * rows * px;
    if (tile * Math.max(1, layers) <= 24_000_000) return px;
  }
  return 1;
}

function sheet(grid: BlockGrid, a: JobResultMapArgs['sheet']): SheetResult {
  // cellPx 0 = automatic
  const cellPx = a.cellPx > 0 ? a.cellPx : autoCellPx([grid.size[0], grid.size[1], grid.size[2]], a.axis);
  const layers = tools.renderLayers(grid, { axis: a.axis, cellPx, showGrid: a.gridEvery > 0 || cellPx >= 6, gridEvery: a.gridEvery, ghostPrevious: a.ghost });
  const s = tools.layoutSheet(layers, { columns: a.columns, labelHeight: 22, gap: 12, margin: 12 });
  return { width: s.width, height: s.height, tiles: s.tiles, data: s.data, layers: layers.length, cellPx };
}
type JobResultMapArgs = { sheet: Extract<DocJob, { k: 'sheet' }>['args'] };

/** Run a job. `transfer` lists buffers the caller may move instead of copy. */
export function runJob(job: DocJob): { value: JobResult; transfer: ArrayBuffer[] } {
  switch (job.k) {
    case 'op': {
      const r = runOp(job.op, job.grid);
      if (job.view) r.view = viewOf(r.grid);
      return { value: r, transfer: transferOf(r) };
    }
    case 'view': {
      const value: ViewResult = { view: viewOf(job.grid) };
      return { value, transfer: meshTransferables(value.view.mesh) };
    }
    case 'import': {
      const grid = importAny(job.bytes, job.fileName);
      const n = tools.solidCount(grid);
      const r: OpResult = { grid, count: n, message: `${plural(n, 'block')}, ${dims(grid)}` };
      if (job.view) r.view = viewOf(grid);
      return { value: r, transfer: transferOf(r) };
    }
    case 'export': {
      const bytes = job.format === 'nbt' ? exportStructureNbt(job.grid)
        : job.format === 'schem' ? exportSpongeSchem(job.grid)
        : exportLitematic(job.grid, job.name);
      const value: ExportJobResult = { bytes, blocks: tools.solidCount(job.grid), size: [job.grid.size[0], job.grid.size[1], job.grid.size[2]] };
      return { value, transfer: [bytes.buffer as ArrayBuffer] };
    }
    case 'variants': {
      const value = makeVariants(job.config, job.n, job.seed, job.strength);
      return { value, transfer: value.designs.map((d) => d.slots.buffer as ArrayBuffer) };
    }
    case 'room': {
      const r = composeBuild(job.build);
      const value: RoomJobResult = { grid: r.grid, parts: r.parts, message: r.message };
      if (job.view) value.view = viewOf(r.grid);
      return { value, transfer: [r.grid.voxels.buffer as ArrayBuffer, ...(value.view ? meshTransferables(value.view.mesh) : [])] };
    }
    case 'concept': {
      const b = buildConcept(job.spec);
      const n = tools.solidCount(b.grid);
      if (n === 0) throw new Error('The spec built nothing (check sizes and operations)');
      const r: OpResult = { grid: b.grid, count: n, message: `${job.spec.name || 'concept'}: ${dims(b.grid)}, ${plural(n, 'block')}` };
      if (job.view) r.view = viewOf(b.grid);
      return { value: r, transfer: transferOf(r) };
    }
    case 'materials': return { value: materials(job.grid, job.byState), transfer: [] };
    case 'sheet': {
      const value = sheet(job.grid, job.args);
      return { value, transfer: value.data ? [value.data.buffer as ArrayBuffer] : [] };
    }
    case 'layerMaterials': {
      const value: LayerMaterialsResult = { layers: tools.layerMaterialList(job.grid, { axis: job.axis }) };
      return { value, transfer: [] };
    }
    case 'analyze': {
      const value: AnalyzeResult = { stats: tools.stats(job.grid, { symmetry: true }), diff: job.other ? tools.diff(job.grid, job.other) : null };
      return { value, transfer: [] };
    }
  }
}

function transferOf(r: OpResult): ArrayBuffer[] {
  const out: ArrayBuffer[] = [r.grid.voxels.buffer as ArrayBuffer];
  if (r.view) out.push(...meshTransferables(r.view.mesh));
  return out;
}

export type { JobResultMap };
