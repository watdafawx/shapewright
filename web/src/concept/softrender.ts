/**
 * A tiny software renderer for voxel meshes: orthographic views, z-buffer, flat per-face colour (shading is
 * already baked into the mesh colours). No DOM, no WebGL, so a script or a test can photograph a build.
 * Used to give a model (or a person reading a log) a contact sheet without a browser.
 */

import { deflateSync } from 'node:zlib';
import type { MeshData } from '../render/mesh';

export type SheetView = 'iso' | 'front' | 'right' | 'top' | 'back' | 'left';
type V3 = [number, number, number];

const DIRS: Record<SheetView, V3> = {
  iso: [1, 0.8, 1.2], front: [0, 0, 1], back: [0, 0, -1], right: [1, 0, 0], left: [-1, 0, 0], top: [0, 1, 0.0001],
};

const norm = (v: V3): V3 => { const l = Math.hypot(v[0], v[1], v[2]) || 1; return [v[0] / l, v[1] / l, v[2] / l]; };
const cross = (a: V3, b: V3): V3 => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
const dot = (a: V3, b: V3): number => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];

export interface Image { width: number; height: number; /** RGBA */ data: Uint8Array }

/** Render one view of a mesh into a size x size image on a dark background. */
export function renderView(mesh: MeshData, view: SheetView, size = 512, background = 0x14171c): Image {
  const data = new Uint8Array(size * size * 4);
  for (let i = 0; i < size * size; i++) {
    data[i * 4] = (background >> 16) & 255; data[i * 4 + 1] = (background >> 8) & 255; data[i * 4 + 2] = background & 255; data[i * 4 + 3] = 255;
  }
  const n = mesh.vertexCount;
  if (n === 0) return { width: size, height: size, data };
  const toCam = norm(DIRS[view]); // from the scene toward the camera
  const worldUp: V3 = view === 'top' ? [0, 0, -1] : [0, 1, 0];
  const right = norm(cross(worldUp, toCam));
  const up = cross(toCam, right);
  const ox = mesh.origin[0], oy = mesh.origin[1], oz = mesh.origin[2];
  // project every vertex once
  const sx = new Float32Array(n), sy = new Float32Array(n), sd = new Float32Array(n);
  let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
  for (let i = 0; i < n; i++) {
    const p: V3 = [mesh.positions[i * 3] + ox, mesh.positions[i * 3 + 1] + oy, mesh.positions[i * 3 + 2] + oz];
    const x = dot(p, right), y = dot(p, up);
    sx[i] = x; sy[i] = y; sd[i] = dot(p, toCam);
    if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y;
  }
  const margin = 0.06 * size;
  const scale = (size - 2 * margin) / Math.max(maxX - minX, maxY - minY, 1e-6);
  const offX = (size - (maxX - minX) * scale) / 2, offY = (size - (maxY - minY) * scale) / 2;
  for (let i = 0; i < n; i++) { sx[i] = (sx[i] - minX) * scale + offX; sy[i] = size - ((sy[i] - minY) * scale + offY); }
  const depth = new Float32Array(size * size).fill(-Infinity);
  const colors = mesh.colors, idx = mesh.indices;
  const tri = (a: number, b: number, c: number, r: number, g: number, bl: number): void => {
    const x0 = sx[a], y0 = sy[a], x1 = sx[b], y1 = sy[b], x2 = sx[c], y2 = sy[c];
    const area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
    if (Math.abs(area) < 1e-9) return;
    const lo = (v: number): number => Math.max(0, Math.floor(v)), hi = (v: number): number => Math.min(size - 1, Math.ceil(v));
    const bx0 = lo(Math.min(x0, x1, x2)), bx1 = hi(Math.max(x0, x1, x2)), by0 = lo(Math.min(y0, y1, y2)), by1 = hi(Math.max(y0, y1, y2));
    for (let py = by0; py <= by1; py++) {
      for (let px = bx0; px <= bx1; px++) {
        const cx = px + 0.5, cy = py + 0.5;
        const w0 = ((x1 - cx) * (y2 - cy) - (x2 - cx) * (y1 - cy)) / area;
        const w1 = ((x2 - cx) * (y0 - cy) - (x0 - cx) * (y2 - cy)) / area;
        const w2 = 1 - w0 - w1;
        if (w0 < -1e-4 || w1 < -1e-4 || w2 < -1e-4) continue;
        const d = w0 * sd[a] + w1 * sd[b] + w2 * sd[c]; // larger = closer to the camera
        const o = py * size + px;
        if (d <= depth[o]) continue;
        depth[o] = d;
        data[o * 4] = r; data[o * 4 + 1] = g; data[o * 4 + 2] = bl;
      }
    }
  };
  for (let q = 0; q + 5 < idx.length; q += 6) {
    const a = idx[q], c = a * 4;
    const r = colors[c], g = colors[c + 1], b = colors[c + 2];
    tri(idx[q], idx[q + 1], idx[q + 2], r, g, b);
    tri(idx[q + 3], idx[q + 4], idx[q + 5], r, g, b);
  }
  return { width: size, height: size, data };
}

/** Views side by side in a grid (2 columns), each labelled by position only (order = the `views` array). */
export function renderSheet(mesh: MeshData, views: readonly SheetView[] = ['iso', 'front', 'right', 'top'], cell = 512): Image {
  const cols = Math.min(2, views.length), rows = Math.ceil(views.length / cols);
  const w = cols * cell, h = rows * cell;
  const data = new Uint8Array(w * h * 4);
  views.forEach((v, i) => {
    const img = renderView(mesh, v, cell);
    const cx = (i % cols) * cell, cy = Math.floor(i / cols) * cell;
    for (let y = 0; y < cell; y++) data.set(img.data.subarray(y * cell * 4, (y + 1) * cell * 4), ((cy + y) * w + cx) * 4);
  });
  return { width: w, height: h, data };
}

// ---------------------------------------------------------------------------------------------- PNG

const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; }
  return t;
})();

function crc32(buf: Uint8Array): number {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 255] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function chunk(type: string, body: Uint8Array): Uint8Array {
  const out = new Uint8Array(12 + body.length);
  const dv = new DataView(out.buffer);
  dv.setUint32(0, body.length);
  for (let i = 0; i < 4; i++) out[4 + i] = type.charCodeAt(i);
  out.set(body, 8);
  dv.setUint32(8 + body.length, crc32(out.subarray(4, 8 + body.length)));
  return out;
}

/** Encode an RGBA image as PNG (RGB, alpha dropped: renders are opaque). */
export function encodePng(img: Image): Uint8Array {
  const { width, height, data } = img;
  const raw = new Uint8Array(height * (1 + width * 3));
  for (let y = 0; y < height; y++) {
    const row = y * (1 + width * 3);
    raw[row] = 0;
    for (let x = 0; x < width; x++) {
      const s = (y * width + x) * 4, d = row + 1 + x * 3;
      raw[d] = data[s]; raw[d + 1] = data[s + 1]; raw[d + 2] = data[s + 2];
    }
  }
  const ihdr = new Uint8Array(13);
  const dv = new DataView(ihdr.buffer);
  dv.setUint32(0, width); dv.setUint32(4, height);
  ihdr[8] = 8; ihdr[9] = 2; // 8-bit RGB
  const parts = [new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', deflateSync(raw)), chunk('IEND', new Uint8Array(0))];
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
}
