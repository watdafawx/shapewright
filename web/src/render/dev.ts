// Dev harness for the viewer: viewer-dev.html. Procedural test data only (no dependency on the generators).
// Query params (for headless runs): shape, size, hollow=1, greedy=0, ao=1, edges=1, worker=1, slice=<ymax>, view, bench=1.

import * as THREE from 'three';
import { VoxelView, MeshBuilder, type BlockStyle, type PickInfo } from './index';
import type { BlockGrid, GenResult } from '../gen/types';

const $ = <T extends HTMLElement>(id: string): T => document.getElementById(id) as T;
const q = new URLSearchParams(location.search);

const view = new VoxelView($('c') as HTMLCanvasElement);
let builder: MeshBuilder | null = null;

// ---------------------------------------------------------------- procedural data

function sphere(size: number, hollow: boolean): GenResult {
  const r = size / 2, ri = r - 1;
  const cells: number[] = [], labels: number[] = [];
  for (let y = 0; y < size; y++) for (let z = 0; z < size; z++) for (let x = 0; x < size; x++) {
    const dx = x + 0.5 - r, dy = y + 0.5 - r, dz = z + 0.5 - r;
    const d2 = dx * dx + dy * dy + dz * dz;
    if (d2 > r * r || (hollow && d2 < ri * ri)) continue;
    cells.push(x, y, z);
    labels.push(dx > 0 && dz > 0 && dy > 0 ? 0 : -1); // one octant is "part 0" to show label colours
  }
  return { cells: Int32Array.from(cells), labels: Int16Array.from(labels) };
}

function torus(size: number, hollow: boolean): GenResult {
  const c = size / 2, R = size * 0.34, r = size * 0.16;
  const cells: number[] = [], labels: number[] = [];
  const h = Math.ceil(r * 2 + 2);
  for (let y = 0; y < h; y++) for (let z = 0; z < size; z++) for (let x = 0; x < size; x++) {
    const dx = x + 0.5 - c, dz = z + 0.5 - c, dy = y + 0.5 - h / 2;
    const d = Math.hypot(Math.hypot(dx, dz) - R, dy);
    if (d > r || (hollow && d < r - 1)) continue;
    cells.push(x, y, z);
    labels.push(dx > 0 ? 1 : -1);
  }
  return { cells: Int32Array.from(cells), labels: Int16Array.from(labels) };
}

function cube(size: number, hollow: boolean): GenResult {
  const cells: number[] = [];
  for (let y = 0; y < size; y++) for (let z = 0; z < size; z++) for (let x = 0; x < size; x++) {
    if (hollow && x > 0 && y > 0 && z > 0 && x < size - 1 && y < size - 1 && z < size - 1) continue;
    cells.push(x, y, z);
  }
  return { cells: Int32Array.from(cells), labels: new Int16Array(cells.length / 3).fill(-1) };
}

function height(x: number, z: number): number {
  return Math.round(20 + 10 * Math.sin(x / 23) * Math.cos(z / 31) + 4 * Math.sin((x + z) / 7));
}

function terrain(size: number): GenResult {
  const cells = new Int32Array(size * size * 3);
  let k = 0;
  for (let z = 0; z < size; z++) for (let x = 0; x < size; x++) { cells[k++] = x; cells[k++] = height(x, z); cells[k++] = z; }
  return { cells, labels: new Int16Array(size * size).fill(-1) };
}

/** every other voxel: all 6 faces of every cell exposed (meshing worst case) */
function lattice(size: number): GenResult {
  const cells: number[] = [];
  for (let y = 0; y < size; y++) for (let z = 0; z < size; z++) for (let x = 0; x < size; x++) if (((x + y + z) & 1) === 0) cells.push(x, y, z);
  return { cells: Int32Array.from(cells), labels: new Int16Array(cells.length / 3).fill(-1) };
}

// ---- textured block demo: a procedural 4x4 atlas of 16px tiles

const TILE = 16, COLS = 4, ROWS = 4;
function makeAtlas(): THREE.CanvasTexture {
  const c = document.createElement('canvas');
  c.width = TILE * COLS; c.height = TILE * ROWS;
  const g = c.getContext('2d')!;
  let seed = 7;
  const rnd = () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 4294967296; };
  const noise = (tile: number, base: [number, number, number], amp: number, clear = 0) => {
    const ox = (tile % COLS) * TILE, oy = Math.floor(tile / COLS) * TILE;
    for (let y = 0; y < TILE; y++) for (let x = 0; x < TILE; x++) {
      if (rnd() < clear) continue;
      const n = (rnd() - 0.5) * amp;
      g.fillStyle = `rgb(${base.map((v) => Math.max(0, Math.min(255, v + n))).join(',')})`;
      g.fillRect(ox + x, oy + y, 1, 1);
    }
  };
  noise(0, [125, 125, 125], 40);          // stone
  noise(1, [134, 96, 67], 36);            // dirt
  noise(2, [95, 159, 53], 36);            // grass top
  noise(3, [134, 96, 67], 36);            // grass side: dirt + green fringe
  const sx = 3 * TILE;
  for (let y = 0; y < 4; y++) for (let x = 0; x < TILE; x++) { g.fillStyle = `rgb(95,${150 + ((x * 7 + y * 3) % 20)},53)`; g.fillRect(sx + x, y, 1, 1); }
  noise(4, [176, 142, 84], 24);           // planks
  for (let y = 0; y < TILE; y += 4) { g.fillStyle = 'rgba(60,40,15,.55)'; g.fillRect(4 * TILE % (TILE * COLS), Math.floor(4 / COLS) * TILE + y, TILE, 1); }
  noise(5, [190, 225, 240], 20, 0.35);    // glass-ish with holes
  const t = new THREE.CanvasTexture(c);
  return t;
}

const atlas = { texture: makeAtlas(), cols: COLS, rows: ROWS };
const blockStyle: BlockStyle = (s) => {
  if (s === 'minecraft:stone') return { color: 0x7d7d7d, tiles: [0, 0, 0] };
  if (s === 'minecraft:dirt') return { color: 0x866043, tiles: [1, 1, 1] };
  if (s === 'minecraft:grass_block') return { color: 0x5f9f35, tiles: [2, 3, 1] };
  if (s === 'minecraft:oak_planks') return { color: 0xb08e54, tiles: [4, 4, 4] };
  if (s === 'minecraft:glass') return { color: 0xbee1f0, tiles: [5, 5, 5] };
  return undefined; // default colour from the name (cobblestone etc.)
};

function blocks(size: number): BlockGrid {
  const sy = 48;
  const palette = ['minecraft:air', 'minecraft:stone', 'minecraft:grass_block', 'minecraft:dirt', 'minecraft:oak_planks', 'minecraft:glass', 'minecraft:cobblestone'];
  const voxels = new Uint16Array(size * sy * size);
  for (let z = 0; z < size; z++) for (let x = 0; x < size; x++) {
    const h = Math.min(sy - 14, Math.max(2, Math.round(height(x, z) * 0.6)));
    for (let y = 0; y <= h; y++) {
      voxels[x + size * (z + size * y)] = y === h ? 2 : y >= h - 2 ? 3 : 1;
    }
  }
  const c = Math.floor(size / 2);
  const base = Math.min(sy - 14, Math.max(2, Math.round(height(c, c) * 0.6))) + 1;
  for (let y = 0; y < 8; y++) for (let dz = -3; dz <= 3; dz++) for (let dx = -3; dx <= 3; dx++) {
    const edge = Math.abs(dx) === 3 || Math.abs(dz) === 3;
    if (!edge) continue;
    voxels[(c + dx) + size * ((c + dz) + size * (base + y))] = y % 3 === 1 && (dx + dz) % 2 === 0 ? 5 : y === 7 ? 6 : 4;
  }
  return { origin: [-c, 0, -c], size: [size, sy, size], palette, voxels };
}

// ---------------------------------------------------------------- UI wiring

let current: { kind: 'cells'; res: GenResult } | { kind: 'grid'; grid: BlockGrid } | null = null;
let genGen = 0;

function status(text: string): void { $('stats').textContent = text; }

async function generate(shape: string, size: number, hollow: boolean): Promise<void> {
  const my = ++genGen;
  const t0 = performance.now();
  let src: typeof current;
  if (shape === 'blocks') src = { kind: 'grid', grid: blocks(size) };
  else {
    const res = shape === 'torus' ? torus(size, hollow) : shape === 'cube' ? cube(size, hollow)
      : shape === 'terrain' ? terrain(size) : shape === 'lattice' ? lattice(size) : sphere(size, hollow);
    src = { kind: 'cells', res };
  }
  const genMs = performance.now() - t0;
  current = src;
  await show(my, genMs);
}

async function show(my = genGen, genMs = 0): Promise<void> {
  if (!current) return;
  const opts = { greedy: $<HTMLInputElement>('greedy').checked, ao: $<HTMLInputElement>('ao').checked, shade: $<HTMLInputElement>('shade').checked };
  const useWorker = $<HTMLInputElement>('worker').checked;
  const t0 = performance.now();
  view.setBlockStyle(blockStyle);
  view.setAtlas(atlas);
  if (useWorker) {
    builder ??= new MeshBuilder();
    const mesh = current.kind === 'cells'
      ? await builder.cells(current.res, opts)
      : await builder.grid(current.grid, blockStyle, atlas, opts);
    if (my !== genGen) return;
    view.setMesh(mesh, { palette: current.kind === 'grid' ? current.grid.palette : null });
  } else {
    // setMeshOptions rebuilds the previous source; switch source first so we only build once
    view.setMeshOptions(opts);
    if (current.kind === 'cells') view.setCells(current.res); else view.setGrid(current.grid);
  }
  const total = performance.now() - t0;
  updateSliders();
  report(genMs, total);
}

function report(genMs: number, totalMs: number): void {
  const s = view.getStats();
  const m = view.getMesh();
  const b = m?.bounds;
  status([
    `cells      ${s.cells.toLocaleString()}`,
    `quads      ${s.quads.toLocaleString()}`,
    `triangles  ${s.triangles.toLocaleString()}`,
    `vertices   ${s.vertices.toLocaleString()}`,
    `size       ${b ? b.max.map((v, i) => v - b.min[i]).join(' x ') : '-'}`,
    `gen data   ${genMs.toFixed(0)} ms`,
    `mesh       ${s.buildMs.toFixed(0)} ms${$<HTMLInputElement>('worker').checked ? ' (worker)' : ''}`,
    `upload     ${s.uploadMs.toFixed(0)} ms`,
    `show total ${totalMs.toFixed(0)} ms`,
  ].join('\n'));
}

function updateSliders(): void {
  const m = view.getMesh();
  if (!m || m.quadCount === 0) return;
  const set = (id: string, lo: number, hi: number) => {
    const el = $<HTMLInputElement>(id);
    el.min = String(lo); el.max = String(hi); el.value = String(hi);
    $(id + 'v').textContent = String(hi);
  };
  set('sx', m.bounds.min[0], m.bounds.max[0] - 1);
  set('sy', m.bounds.min[1], m.bounds.max[1] - 1);
  set('sz', m.bounds.min[2], m.bounds.max[2] - 1);
  view.clearSlice();
}

for (const id of ['greedy', 'ao', 'shade']) $(id).addEventListener('change', () => void show());
$('worker').addEventListener('change', () => void show());
$('gen').addEventListener('click', () => void generate($<HTMLSelectElement>('shape').value, +$<HTMLInputElement>('size').value, $<HTMLInputElement>('hollow').checked));
$('s256').addEventListener('click', () => { $<HTMLSelectElement>('shape').value = 'sphere'; $<HTMLInputElement>('size').value = '256'; $<HTMLInputElement>('hollow').checked = true; $('gen').click(); });
$('c100').addEventListener('click', () => { $<HTMLSelectElement>('shape').value = 'cube'; $<HTMLInputElement>('size').value = '100'; $<HTMLInputElement>('hollow').checked = false; $('gen').click(); });
$('edges').addEventListener('change', (e) => view.setEdges((e.target as HTMLInputElement).checked));
$('wire').addEventListener('change', (e) => view.setWireframe((e.target as HTMLInputElement).checked));
$('bounds').addEventListener('change', (e) => view.setBoundsVisible((e.target as HTMLInputElement).checked));
$('grid').addEventListener('change', (e) => view.setGridVisible((e.target as HTMLInputElement).checked));
$('axes').addEventListener('change', (e) => view.setAxesVisible((e.target as HTMLInputElement).checked));
for (const [id, axis] of [['sx', 'x'], ['sy', 'y'], ['sz', 'z']] as const) {
  $(id).addEventListener('input', () => {
    const el = $<HTMLInputElement>(id);
    const v = +el.value;
    $(id + 'v').textContent = String(v);
    view.setSlice(axis, null, v >= +el.max ? null : v);
  });
}
$('sclear').addEventListener('click', updateSliders);
$('fit').addEventListener('click', () => view.fitToContent());
document.querySelectorAll<HTMLButtonElement>('button[data-view]').forEach((b) => b.addEventListener('click', () => view.setViewPreset(b.dataset.view as 'iso')));
$('bench').addEventListener('click', async () => {
  const r = await view.benchmark(120);
  status($('stats').textContent + `\n--- bench\nfps ${r.fps.toFixed(1)}\nframe ${r.avgFrameMs.toFixed(2)} ms\ncpu submit ${r.avgCpuMs.toFixed(2)} ms\ntris ${view.renderer.info.render.triangles.toLocaleString()}`);
});

view.onHover = (p: PickInfo | null) => {
  $('hover').textContent = p
    ? `${p.x}, ${p.y}, ${p.z}  face ${p.nx},${p.ny},${p.nz}  ${p.state ?? `label ${p.label}`}`
    : '';
};
view.onPick = (p) => { console.log('pick', p); };

// ---------------------------------------------------------------- startup (query params for headless runs)

(async () => {
  const shape = q.get('shape') ?? 'sphere';
  $<HTMLSelectElement>('shape').value = shape;
  if (q.has('size')) $<HTMLInputElement>('size').value = q.get('size')!;
  $<HTMLInputElement>('hollow').checked = q.get('hollow') === '1';
  if (q.get('greedy') === '0') $<HTMLInputElement>('greedy').checked = false;
  $<HTMLInputElement>('ao').checked = q.get('ao') === '1';
  $<HTMLInputElement>('worker').checked = q.get('worker') === '1';
  $<HTMLInputElement>('edges').checked = q.get('edges') === '1';
  view.setEdges(q.get('edges') === '1');
  await generate(shape, +$<HTMLInputElement>('size').value, $<HTMLInputElement>('hollow').checked);
  if (q.has('slice')) { view.setSlice('y', null, +q.get('slice')!); }
  if (q.has('view')) view.setViewPreset(q.get('view') as 'iso');
  if (q.get('bench') === '1') $('bench').click();
  view.render();
  document.title = 'viewer-dev ready';
  (window as unknown as { __view: VoxelView }).__view = view;
})();
