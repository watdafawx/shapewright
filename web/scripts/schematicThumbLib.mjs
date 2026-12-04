// Pure helpers for build-schematic-thumbs.mjs: block colours, isometric voxel rendering, PNG encoding. No file system access,
// so vitest can cover it. Works on a BlockGrid ({ size:[sx,sy,sz], palette:string[], voxels:Uint16Array, index = x + sx*(z + sz*y) }).
import { zlibSync } from 'fflate';

export const THUMB_W = 256;
export const THUMB_H = 192;

const nameOf = (state) => String(state).replace(/\[.*$/, '').replace(/^[\w.\-]+:/, '').toLowerCase();

/** Air-like blocks, including the `minecraft:__reserved__` filler some exporters write. */
export const isEmptyState = (state) => /^(minecraft:)?(air|cave_air|void_air)(\[.*\])?$/.test(state) || /__reserved__/.test(state);

// First matching keyword wins, so specific words come before general ones. [regex, 0xRRGGBB]
const COLOURS = [
  [/glass_pane|glass/, 0xaed8e6], [/water/, 0x3a62d8], [/lava|magma/, 0xe0661c], [/ice/, 0x9cc4f2], [/snow/, 0xf4f8f8],
  [/cherry/, 0xe8b0c0], [/mangrove/, 0x8a3c3a], [/crimson/, 0x7a2c48], [/warped/, 0x2a7b78], [/bamboo/, 0xc8b040],
  [/dark_oak/, 0x45301a], [/spruce/, 0x6b4a2b], [/birch/, 0xd2c28a], [/jungle/, 0xa07048], [/acacia/, 0xb65f35], [/oak|wood|plank|log|barrel|chest|bookshelf|stem|hyphae/, 0xa57e4c],
  [/leaves|azalea|vine|moss|fern|bush/, 0x3d7a2c], [/grass|clover/, 0x5d9a3a], [/lily|cactus|melon|slime/, 0x59a24a],
  [/pumpkin|orange|copper|honey/, 0xd8812e], [/sand|smooth_sandstone|sandstone|end_stone/, 0xdccb8c],
  [/red_sand|terracotta|clay|brick/, 0xa4573d], [/mud/, 0x4e3d33], [/dirt|podzol|farmland|path|coarse/, 0x7a5535],
  [/deepslate|blackstone|obsidian|basalt|coal|netherite|black|soul|bedrock/, 0x2d2d33], [/nether|crimson_nylium|red_nether/, 0x6a2a2a],
  [/prismarine|cyan|diamond|lapis/, 0x2c9bb0], [/blue/, 0x3a56b8], [/purple|amethyst|magenta|violet/, 0x8a46b0], [/pink/, 0xe08bb5],
  [/lime/, 0x7acb2e], [/yellow|gold|glowstone|lantern|torch|shroomlight|sea_lantern/, 0xe8c840], [/green|emerald/, 0x3f7b30],
  [/red|redstone|tnt/, 0xb03030], [/brown|rooted|dripstone/, 0x6e4a2e], [/quartz|white|calcite|wool|concrete_powder|iron|bone|diorite/, 0xe6e6e6],
  [/light_gray|gray|grey|andesite|stone|cobble|tuff|gravel|smooth|polished|cut|chiseled|slab|stair|wall|fence|door|trapdoor|button|plate|rail|lever/, 0x8f8f8f],
];
const cache = new Map();
/** Colour of one blockstate as {rgb:0xRRGGBB, a:0..1}; hash fallback keeps unknown blocks stable and distinct. */
export function blockColour(state) {
  const n = nameOf(state);
  let c = cache.get(n);
  if (c) return c;
  let rgb = null;
  for (const [re, v] of COLOURS) if (re.test(n)) { rgb = v; break; }
  if (rgb === null) {
    let h = 2166136261;
    for (let i = 0; i < n.length; i++) h = Math.imul(h ^ n.charCodeAt(i), 16777619) >>> 0;
    const r = 90 + (h & 127), g = 90 + ((h >>> 8) & 127), b = 90 + ((h >>> 16) & 127);
    rgb = (r << 16) | (g << 8) | b;
  }
  const a = /glass|water|ice/.test(n) ? 0.5 : 1;
  c = { rgb, a };
  cache.set(n, c);
  return c;
}

/** Palette -> per-index flags: 0 empty, 1 opaque, 2 see-through (glass/water: neighbours stay visible). */
export function paletteKinds(palette) {
  const kinds = new Uint8Array(palette.length), rgb = new Uint32Array(palette.length), alpha = new Float32Array(palette.length);
  for (let i = 0; i < palette.length; i++) {
    if (i === 0 || isEmptyState(palette[i])) continue;
    const c = blockColour(palette[i]);
    kinds[i] = c.a < 1 ? 2 : 1; rgb[i] = c.rgb; alpha[i] = c.a;
  }
  return { kinds, rgb, alpha };
}

const SHADE = { top: 1, left: 0.74, right: 0.52 };

/** Fills one convex polygon (screen pixels) with a colour over an RGBA buffer, using 'over' alpha. */
function fillQuad(buf, W, H, px, py, r, g, b, a) {
  let minY = Infinity, maxY = -Infinity;
  for (let i = 0; i < 4; i++) { if (py[i] < minY) minY = py[i]; if (py[i] > maxY) maxY = py[i]; }
  const y0 = Math.max(0, Math.ceil(minY - 0.5)), y1 = Math.min(H - 1, Math.floor(maxY - 0.5));
  for (let y = y0; y <= y1; y++) {
    const yc = y + 0.5;
    let lo = Infinity, hi = -Infinity;
    for (let i = 0; i < 4; i++) {
      const j = (i + 1) & 3, ay = py[i], by = py[j];
      if ((ay <= yc && by > yc) || (by <= yc && ay > yc)) {
        const x = px[i] + ((yc - ay) / (by - ay)) * (px[j] - px[i]);
        if (x < lo) lo = x; if (x > hi) hi = x;
      }
    }
    if (lo > hi) continue;
    const x0 = Math.max(0, Math.round(lo)), x1 = Math.min(W - 1, Math.round(hi) - 1 < x0 ? x0 : Math.round(hi) - 1);
    for (let x = x0; x <= x1; x++) {
      const o = (y * W + x) * 4;
      if (a >= 1) { buf[o] = r; buf[o + 1] = g; buf[o + 2] = b; buf[o + 3] = 255; continue; }
      const da = buf[o + 3] / 255, oa = a + da * (1 - a);
      buf[o] = (r * a + buf[o] * da * (1 - a)) / oa; buf[o + 1] = (g * a + buf[o + 1] * da * (1 - a)) / oa; buf[o + 2] = (b * a + buf[o + 2] * da * (1 - a)) / oa;
      buf[o + 3] = oa * 255;
    }
  }
}

/** Box-filters a premultiplied-aware RGBA buffer down by an integer factor. */
function downscale(src, W, H, f) {
  const w = Math.floor(W / f), h = Math.floor(H / f), out = new Uint8Array(w * h * 4), n = f * f;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    let r = 0, g = 0, b = 0, a = 0;
    for (let j = 0; j < f; j++) for (let i = 0; i < f; i++) {
      const o = ((y * f + j) * W + (x * f + i)) * 4, al = src[o + 3];
      r += src[o] * al; g += src[o + 1] * al; b += src[o + 2] * al; a += al;
    }
    const o2 = (y * w + x) * 4;
    if (a > 0) { out[o2] = r / a; out[o2 + 1] = g / a; out[o2 + 2] = b / a; out[o2 + 3] = a / n; }
  }
  return out;
}

/**
 * Isometric render of a block grid, looking from +x/+z/+y: top, left (+z) and right (+x) faces shaded. Only exposed faces are
 * drawn. Voxels go in lexicographic y, z, x order (every voxel after the ones it can hide), so painter's order needs no z-buffer
 * and the grid is read sequentially even for millions of blocks. Renders 2x and filters down for clean edges.
 * Returns { width, height, rgba:Uint8Array, blocks, drawn } or null when the grid has no blocks.
 */
export function renderIso(grid, width = THUMB_W, height = THUMB_H) {
  const [sx, sy, sz] = grid.size, vox = grid.voxels;
  const { kinds, rgb, alpha } = paletteKinds(grid.palette);
  // bounding box of the blocks
  let x0 = sx, x1 = -1, y0 = sy, y1 = -1, z0 = sz, z1 = -1, blocks = 0;
  for (let y = 0, i = 0; y < sy; y++) for (let z = 0; z < sz; z++) for (let x = 0; x < sx; x++, i++) {
    if (kinds[vox[i]] === 0) continue;
    blocks++;
    if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y; if (z < z0) z0 = z; if (z > z1) z1 = z;
  }
  if (!blocks) return null;
  const bw = x1 - x0 + 1, bh = y1 - y0 + 1, bd = z1 - z0 + 1;
  const SS = 2, W = width * SS, H = height * SS, pad = 6 * SS;
  const K = 0.8660254;
  // projected extents in block units: sx=(x-z)*K, sy=(x+z)*0.5 - y
  const projW = (bw + bd) * K, projH = (bw + bd) * 0.5 + bh;
  const s = Math.min((W - 2 * pad) / projW, (H - 2 * pad) / projH);
  const ox = W / 2 + ((bd - bw) * K * s) / 2, // left edge is at -bd*K, right edge at bw*K
    oy = (H - projH * s) / 2 + bh * s;                 // y = 0 plane's top at screen y = bh*s below the top edge
  const buf = new Uint8Array(W * H * 4);
  const px = new Float64Array(4), py = new Float64Array(4);
  const stride = sx * sz;
  const kindAt = (x, y, z) => (x < 0 || y < 0 || z < 0 || x >= sx || y >= sy || z >= sz) ? 0 : kinds[vox[x + sx * z + stride * y]];
  // Screen position of a block corner (cx,cy,cz relative to the box origin).
  const X = (cx, cz) => ox + (cx - cz) * K * s;
  const Y = (cx, cy, cz) => oy + ((cx + cz) * 0.5 - cy) * s;
  let drawn = 0;
  for (let y = y0; y <= y1; y++) for (let z = z0; z <= z1; z++) for (let x = x0; x <= x1; x++) {
    const k = kinds[vox[x + sx * z + stride * y]];
    if (k === 0) continue;
    const id = vox[x + sx * z + stride * y];
    const top = kindAt(x, y + 1, z), left = kindAt(x, y, z + 1), right = kindAt(x + 1, y, z);
    // an opaque block hides a face against an opaque neighbour; a see-through block hides only against the same kind of block
    const hide = (n) => (k === 1 ? n === 1 : n !== 0);
    const dTop = !hide(top), dLeft = !hide(left), dRight = !hide(right);
    if (!dTop && !dLeft && !dRight) continue;
    const cx = x - x0, cy = y - y0, cz = z - z0, c = rgb[id], a = alpha[id];
    const r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
    // tiny deterministic variation so big flat walls don't read as one slab
    const j = 1 + (((x * 73856093) ^ (y * 19349663) ^ (z * 83492791)) & 7) / 100 - 0.035;
    if (dLeft) { // +z face: corners (x,y,z+1) (x+1,y,z+1) (x+1,y+1,z+1) (x,y+1,z+1)
      px[0] = X(cx, cz + 1); py[0] = Y(cx, cy, cz + 1); px[1] = X(cx + 1, cz + 1); py[1] = Y(cx + 1, cy, cz + 1);
      px[2] = px[1]; py[2] = Y(cx + 1, cy + 1, cz + 1); px[3] = px[0]; py[3] = Y(cx, cy + 1, cz + 1);
      const f = SHADE.left * j; fillQuad(buf, W, H, px, py, r * f, g * f, b * f, a); drawn++;
    }
    if (dRight) { // +x face: corners (x+1,y,z) (x+1,y,z+1) (x+1,y+1,z+1) (x+1,y+1,z)
      px[0] = X(cx + 1, cz); py[0] = Y(cx + 1, cy, cz); px[1] = X(cx + 1, cz + 1); py[1] = Y(cx + 1, cy, cz + 1);
      px[2] = px[1]; py[2] = Y(cx + 1, cy + 1, cz + 1); px[3] = px[0]; py[3] = Y(cx + 1, cy + 1, cz);
      const f = SHADE.right * j; fillQuad(buf, W, H, px, py, r * f, g * f, b * f, a); drawn++;
    }
    if (dTop) { // +y face: corners (x,y+1,z) (x+1,y+1,z) (x+1,y+1,z+1) (x,y+1,z+1)
      px[0] = X(cx, cz); py[0] = Y(cx, cy + 1, cz); px[1] = X(cx + 1, cz); py[1] = Y(cx + 1, cy + 1, cz);
      px[2] = X(cx + 1, cz + 1); py[2] = Y(cx + 1, cy + 1, cz + 1); px[3] = X(cx, cz + 1); py[3] = Y(cx, cy + 1, cz + 1);
      const f = SHADE.top * j; fillQuad(buf, W, H, px, py, Math.min(255, r * f), Math.min(255, g * f), Math.min(255, b * f), a); drawn++;
    }
  }
  return { width, height, rgba: downscale(buf, W, H, SS), blocks, drawn };
}

// ---- PNG ----
let crcTable = null;
function crc32(bytes, crc = 0xffffffff) {
  if (!crcTable) { crcTable = new Uint32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; crcTable[n] = c >>> 0; } }
  for (let i = 0; i < bytes.length; i++) crc = crcTable[(crc ^ bytes[i]) & 255] ^ (crc >>> 8);
  return crc;
}
function chunk(type, data) {
  const out = new Uint8Array(12 + data.length), dv = new DataView(out.buffer);
  dv.setUint32(0, data.length);
  for (let i = 0; i < 4; i++) out[4 + i] = type.charCodeAt(i);
  out.set(data, 8);
  dv.setUint32(8 + data.length, (crc32(out.subarray(4, 8 + data.length)) ^ 0xffffffff) >>> 0);
  return out;
}
/** Encodes 8-bit RGBA pixels as a PNG file. */
export function encodePng(rgba, width, height) {
  const raw = new Uint8Array((width * 4 + 1) * height);
  for (let y = 0; y < height; y++) { raw[y * (width * 4 + 1)] = 0; raw.set(rgba.subarray(y * width * 4, (y + 1) * width * 4), y * (width * 4 + 1) + 1); }
  const ihdr = new Uint8Array(13), dv = new DataView(ihdr.buffer);
  dv.setUint32(0, width); dv.setUint32(4, height); ihdr[8] = 8; ihdr[9] = 6;
  const parts = [new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlibSync(raw, { level: 6 })), chunk('IEND', new Uint8Array(0))];
  const out = new Uint8Array(parts.reduce((n, p) => n + p.length, 0));
  let o = 0; for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
}

/** Thumb path (relative to the library root) for an index item id. */
export const thumbPath = (id) => `thumbs/${id}.png`;
