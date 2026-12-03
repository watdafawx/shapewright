import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import type { BlockGrid } from '../src/gen/types.js';
import type { BlockInfo } from '../src/palette/index.js';
import {
  arrayRepeat, compact, countBlocks, diff, findBlocks, flip, hollowOut, imageToPixelArt, layerMaterialList, merge, objToVoxels, renderLayer,
  replaceBlocks, rotateX, rotateY, scale, stats, trim, pad, symmetrize, fillHollow, radialArray,
} from '../src/tools/index.js';
import { POOL } from './tools-util.js';

const N = 256;
const timings: Array<[string, number]> = [];
function time<T>(name: string, fn: () => T): T {
  const t0 = performance.now();
  const r = fn();
  timings.push([name, Math.round(performance.now() - t0)]);
  return r;
}

/** 256^3 hilly terrain-like solid with a mix of blocks (about 40% filled). */
function bigGrid(): BlockGrid {
  const palette = ['minecraft:air', ...POOL];
  const voxels = new Uint16Array(N * N * N);
  let i = 0;
  for (let y = 0; y < N; y++) {
    for (let z = 0; z < N; z++) {
      for (let x = 0; x < N; x++, i++) {
        const h = 100 + 40 * Math.sin(x / 23) * Math.cos(z / 17);
        if (y < h) voxels[i] = 1 + ((x * 7 + y * 3 + z * 5) % POOL.length);
      }
    }
  }
  return { origin: [0, 0, 0], size: [N, N, N], palette, voxels };
}

function sameVoxels(a: Uint16Array, b: Uint16Array): boolean {
  if (a.length !== b.length) return false;
  for (let i = 0; i < a.length; i++) if (a[i] !== b[i]) return false;
  return true;
}

describe('performance on a 256^3 grid', () => {
  const g = bigGrid();
  const solid = g.voxels.reduce((n, v) => n + (v ? 1 : 0), 0);

  it('transforms are well under a second', () => {
    const r = time('rotateY', () => rotateY(g, 1));
    expect(r.size).toEqual([N, N, N]);
    time('rotateX', () => rotateX(g, 1));
    time('flip x', () => flip(g, 'x'));
    time('symmetrize x', () => symmetrize(g, 'x'));
    time('compact', () => compact(g));
    time('trim', () => trim(g));
    time('pad 2', () => pad(g, 2));
    time('scale -2 majority', () => scale(g, -2));
    time('scale -2 nearest', () => scale(g, -2, 'nearest'));
    for (const [n, ms] of timings) {
      if (n === 'rotateY' || n === 'rotateX' || n === 'flip x' || n === 'compact' || n === 'trim' || n === 'pad 2') expect(ms, n).toBeLessThan(1000);
    }
    const back = rotateY(rotateY(rotateY(rotateY(r, 1), 1), 1), 1);
    expect(back.palette).toEqual(r.palette);
    expect(sameVoxels(back.voxels, r.voxels)).toBe(true);
  });

  it('edits, combine and analysis', () => {
    time('replaceBlocks', () => replaceBlocks(g, { 'minecraft:stone': 'minecraft:dirt' }));
    time('hollowOut (6)', () => hollowOut(g));
    time('hollowOut (26)', () => hollowOut(g, { connectivity: 26, thickness: 2 }));
    time('fillHollow', () => fillHollow(g, 'minecraft:water'));
    time('countBlocks', () => countBlocks(g));
    time('findBlocks', () => findBlocks(g, 'minecraft:stone'));
    time('merge overlay', () => merge(g, flip(g, 'z'), [0, 0, 0], 'overlay'));
    time('merge xor', () => merge(g, g, [10, 10, 10], 'xor'));
    time('arrayRepeat 2x1x2', () => arrayRepeat(trim(scale(g, -4)), { nx: 2, nz: 2 }));
    time('stats (+symmetry)', () => stats(g));
    time('diff', () => diff(g, flip(g, 'x')));
    time('layer image', () => renderLayer(g, 90, { cellPx: 4, showGrid: true }));
    time('layerMaterialList', () => layerMaterialList(g));
    time('radialArray 6', () => radialArray(trim(scale(g, -4)), { count: 6 }));
    expect(solid).toBeGreaterThan(1_000_000);
    expect(hollowOut(g).count).toBeGreaterThan(0);
  });

  it('prints the timing table', () => {
    // eslint-disable-next-line no-console
    console.log('tools perf (256^3, ' + solid + ' solid voxels):\n' + timings.map(([n, ms]) => `  ${n.padEnd(22)} ${String(ms).padStart(6)} ms`).join('\n'));
  });
});

describe('voxelizer speed', () => {
  it('UV sphere mesh (40k triangles) at resolution 128', () => {
    const seg = 200, rings = 100;
    const lines: string[] = [];
    for (let r = 0; r <= rings; r++) {
      const th = (r / rings) * Math.PI;
      for (let s = 0; s < seg; s++) {
        const ph = (s / seg) * 2 * Math.PI;
        lines.push(`v ${Math.sin(th) * Math.cos(ph)} ${Math.cos(th)} ${Math.sin(th) * Math.sin(ph)}`);
      }
    }
    for (let r = 0; r < rings; r++) {
      for (let s = 0; s < seg; s++) {
        const a = r * seg + s + 1, b = r * seg + ((s + 1) % seg) + 1, c = (r + 1) * seg + s + 1, d = (r + 1) * seg + ((s + 1) % seg) + 1;
        lines.push(`f ${a} ${c} ${b}`, `f ${b} ${c} ${d}`);
      }
    }
    const obj = lines.join('\n');
    const solidG = time('objToVoxels sphere fill', () => objToVoxels(obj, { resolution: 128 }));
    const shell = time('objToVoxels sphere hollow', () => objToVoxels(obj, { resolution: 128, hollow: true }));
    const n = solidG.voxels.filter((v) => v).length, m = shell.voxels.filter((v) => v).length;
    expect(solidG.size).toEqual([128, 128, 128]);
    // volume of the sphere: pi/6 * 128^3 ~ 1.10M
    expect(n).toBeGreaterThan(1_000_000);
    expect(n).toBeLessThan(1_300_000);
    expect(m).toBeLessThan(n / 4);
    expect(timings.find((t) => t[0] === 'objToVoxels sphere fill')![1]).toBeLessThan(5000);
    // eslint-disable-next-line no-console
    console.log(timings.filter((t) => t[0].startsWith('objToVoxels')).map(([k, ms]) => `${k}: ${ms} ms`).join('\n'));
  });

  it('512x512 image -> pixel art with the real block catalog', () => {
    const catalog = JSON.parse(readFileSync(new URL('../public/blocks/blocks.json', import.meta.url), 'utf8')) as BlockInfo[];
    const w = 512, h = 512;
    const data = new Uint8ClampedArray(w * h * 4);
    for (let y = 0; y < h; y++) {
      for (let x = 0; x < w; x++) {
        const o = (y * w + x) * 4;
        data[o] = (x * 255) / w;
        data[o + 1] = (y * 255) / h;
        data[o + 2] = 128 + 100 * Math.sin((x + y) / 30);
        data[o + 3] = 255;
      }
    }
    const plain = time('pixel art 512^2', () => imageToPixelArt(data, w, h, catalog));
    const dith = time('pixel art 512^2 floyd', () => imageToPixelArt(data, w, h, catalog, { dither: 'floyd' }));
    expect(plain.size).toEqual([512, 512, 1]);
    expect(dith.palette.length).toBeGreaterThan(20);
    expect(plain.palette.length).toBeGreaterThan(20);
    // eslint-disable-next-line no-console
    console.log(timings.filter((t) => t[0].startsWith('pixel art')).map(([k, ms]) => `${k}: ${ms} ms`).join('\n'));
  });
});
