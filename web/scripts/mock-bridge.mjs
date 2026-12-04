// Mock of the Shapewright game bridge (the local HTTP API of the Minecraft mod), for tests and manual checks.
// No dependencies. Usage: node scripts/mock-bridge.mjs [--port 47863] [--out <dir>] [--token test-token]
// Implements GET /api/status, /api/blocks, /api/atlas.png and POST /api/schematic with CORS + Private Network Access headers.

import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';

const arg = (name, dflt) => { const i = process.argv.indexOf(`--${name}`); return i >= 0 && process.argv[i + 1] ? process.argv[i + 1] : dflt; };
const PORT = Number(arg('port', process.env.MOCK_BRIDGE_PORT ?? 47863));
const TOKEN = arg('token', 'test-token');
const OUT = arg('out', process.env.MOCK_BRIDGE_OUT ?? fs.mkdtempSync(path.join(os.tmpdir(), 'shapewright-mock-bridge-')));
const VERSION = '5.13.0';
const MAX_BODY = 32 * 1024 * 1024;

// ---------------------------------------------------------------------------------------------- tiny PNG encoder
const CRC = (() => { const t = new Uint32Array(256); for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; } return t; })();
const crc32 = (buf) => { let c = 0xffffffff; for (let i = 0; i < buf.length; i++) c = CRC[(c ^ buf[i]) & 255] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; };
function chunk(type, data) {
  const out = Buffer.alloc(12 + data.length);
  out.writeUInt32BE(data.length, 0);
  out.write(type, 4, 'ascii');
  data.copy(out, 8);
  out.writeUInt32BE(crc32(out.subarray(4, 8 + data.length)), 8 + data.length);
  return out;
}
function encodePng(w, h, rgba) {
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(w, 0); ihdr.writeUInt32BE(h, 4); ihdr[8] = 8; ihdr[9] = 6;
  const raw = Buffer.alloc((w * 4 + 1) * h);
  for (let y = 0; y < h; y++) { raw[y * (w * 4 + 1)] = 0; rgba.copy(raw, y * (w * 4 + 1) + 1, y * w * 4, (y + 1) * w * 4); }
  return Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

// ---------------------------------------------------------------------------------------------- fake blocks
const NAMESPACES = {
  mockmachines: ['Gear Casing', 'Steel Plate', 'Copper Coil', 'Circuit Panel', 'Reactor Shell', 'Battery Bank', 'Cooling Fin', 'Servo Housing', 'Pipe Block', 'Vent Grate', 'Warning Stripe', 'Hazard Panel', 'Control Console', 'Server Rack', 'Fusion Core'],
  mockdeco: ['Marble Tile', 'Terrazzo', 'Gilded Brick', 'Rose Quartz Wall', 'Velvet Block', 'Oak Parquet', 'Ceramic Tile', 'Lacquered Panel', 'Mosaic Block', 'Plaster', 'Striped Awning', 'Checker Floor', 'Bamboo Weave', 'Slate Shingle', 'Brass Trim', 'Stained Panel', 'Tapestry Block', 'Frosted Tile'],
  mockflora: ['Glow Moss', 'Fern Turf', 'Mushroom Cap', 'Vine Wall', 'Pollen Block', 'Root Mass', 'Lichen Stone', 'Spore Block', 'Bark Plank', 'Leaf Mass', 'Nectar Block', 'Petal Carpet', 'Swamp Mud', 'Coral Chunk', 'Seed Crate'],
};
const slug = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, '_');
const hsl = (h, s, l) => { const k = (n) => (n + h * 12) % 12; const a = s * Math.min(l, 1 - l); const f = (n) => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1))); return [f(0), f(8), f(4)].map((v) => Math.round(v * 255)); };
const hex = (rgb) => `#${rgb.map((v) => v.toString(16).padStart(2, '0')).join('')}`;

const blocks = [];
const tileColors = []; // tile index -> [r, g, b]
const tilePattern = [];
function newTile(rgb, pattern) { tileColors.push(rgb); tilePattern.push(pattern); return tileColors.length - 1; }
let seed = 7;
const rnd = () => { seed = (seed * 1664525 + 1013904223) >>> 0; return seed / 4294967296; };
let n = 0;
for (const [ns, names] of Object.entries(NAMESPACES)) {
  names.forEach((name, i) => {
    const hue = ((n * 0.137) + (ns === 'mockflora' ? 0.25 : ns === 'mockdeco' ? 0.05 : 0.55)) % 1;
    const rgb = hsl(hue, 0.45 + rnd() * 0.3, 0.38 + rnd() * 0.25);
    const pattern = n % 5;
    const side = newTile(rgb, pattern);
    const top = i % 3 === 0 ? newTile(hsl((hue + 0.08) % 1, 0.4, 0.55), (pattern + 2) % 5) : side;
    const technical = ns === 'mockmachines' && i === 14;
    const cube = i % 7 !== 6;
    const noTexture = ns === 'mockdeco' && i === 17; // exercises the flat-colour fallback
    const e = {
      id: `${ns}:${slug(name)}`, name, color: hex(rgb), cube, tint: ns === 'mockflora' && (i === 3 || i === 9 || i === 1), solid: cube || i % 2 === 0,
      ...(technical ? { technical: true } : {}),
      top: noTexture ? -1 : top, side: noTexture ? -1 : side, bottom: noTexture ? -1 : side,
      props: cube ? {} : { facing: ['north', 'east', 'south', 'west'] },
    };
    e.default = cube ? e.id : `${e.id}[facing=north]`;
    blocks.push(e);
    n++;
  });
}
const namespaces = Object.fromEntries(Object.keys(NAMESPACES).map((ns) => [ns, blocks.filter((b) => b.id.startsWith(`${ns}:`)).length]));

function atlasPng() {
  const cols = 32, tile = 16, rows = Math.max(1, Math.ceil(tileColors.length / cols));
  const w = cols * tile, h = rows * tile;
  const px = Buffer.alloc(w * h * 4);
  for (let t = 0; t < tileColors.length; t++) {
    const [r, g, b] = tileColors[t];
    const ox = (t % cols) * tile, oy = Math.floor(t / cols) * tile;
    for (let y = 0; y < tile; y++) for (let x = 0; x < tile; x++) {
      let k = 1;
      switch (tilePattern[t]) {
        case 0: k = (x + y) % 8 < 4 ? 1.12 : 0.88; break; // diagonal stripes
        case 1: k = y % 8 === 0 || (x + (y >> 3) * 4) % 8 === 0 ? 0.7 : 1; break; // bricks
        case 2: k = ((x >> 2) + (y >> 2)) % 2 ? 1.15 : 0.85; break; // checker
        case 3: k = x === 0 || y === 0 || x === 15 || y === 15 ? 0.6 : (x === 7 || y === 7 ? 1.25 : 1); break; // panel with cross
        default: k = 0.85 + ((x * 37 + y * 91 + t * 13) % 7) * 0.05; break; // noise
      }
      const o = ((oy + y) * w + ox + x) * 4;
      px[o] = Math.min(255, r * k); px[o + 1] = Math.min(255, g * k); px[o + 2] = Math.min(255, b * k); px[o + 3] = 255;
    }
  }
  return encodePng(w, h, px);
}
const ATLAS = atlasPng();

// ---------------------------------------------------------------------------------------------- server
fs.mkdirSync(path.join(OUT, 'schematics'), { recursive: true });
const cors = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, OPTIONS',
  'Access-Control-Allow-Headers': 'X-Shapewright-Token, Content-Type',
  'Access-Control-Allow-Private-Network': 'true',
  'Access-Control-Expose-Headers': 'X-Atlas-Tile, X-Atlas-Cols',
  'Access-Control-Max-Age': '600',
};
const send = (res, code, body, type = 'application/json', extra = {}) => {
  const buf = Buffer.isBuffer(body) ? body : Buffer.from(typeof body === 'string' ? body : JSON.stringify(body));
  res.writeHead(code, { ...cors, 'Content-Type': type, 'Content-Length': buf.length, 'Cache-Control': 'no-store', ...extra });
  res.end(buf);
};

const server = http.createServer((req, res) => {
  const url = new URL(req.url ?? '/', `http://${req.headers.host ?? 'localhost'}`);
  console.log(`${req.method} ${url.pathname}${url.search}`);
  if (req.method === 'OPTIONS') { res.writeHead(204, cors); res.end(); return; }
  if (req.method === 'GET' && url.pathname === '/api/status') {
    return send(res, 200, { bridge: 1, mod: 'shapewright', version: VERSION, mc: '1.21.1', loader: 'neoforge', blocks: 1100 + blocks.length, modded: blocks.length, namespaces, inWorld: true });
  }
  if (req.method === 'GET' && url.pathname === '/api/blocks') return send(res, 200, { bridge: 1, blocks });
  if (req.method === 'GET' && url.pathname === '/api/atlas.png') return send(res, 200, ATLAS, 'image/png', { 'X-Atlas-Tile': '16', 'X-Atlas-Cols': '32' });
  if (req.method === 'POST' && url.pathname === '/api/schematic') {
    if (req.headers['x-shapewright-token'] !== TOKEN) { req.resume(); return send(res, 401, { error: 'bad token' }); }
    const name = (url.searchParams.get('name') ?? '').replace(/[^\w.-]+/g, '_').slice(0, 64);
    if (!name) { req.resume(); return send(res, 400, { error: 'missing name' }); }
    const chunks = []; let size = 0; let aborted = false;
    req.on('data', (c) => { size += c.length; if (size > MAX_BODY) { aborted = true; send(res, 413, { error: 'too large' }); req.destroy(); } else chunks.push(c); });
    req.on('end', () => {
      if (aborted) return;
      const file = path.join(OUT, 'schematics', `${name}.nbt`);
      if (fs.existsSync(file) && url.searchParams.get('overwrite') !== '1') return send(res, 409, { error: 'exists' });
      fs.writeFileSync(file, Buffer.concat(chunks));
      send(res, 200, { saved: file, reloaded: true });
    });
    return;
  }
  send(res, 404, { error: 'not found' });
});

server.listen(PORT, '127.0.0.1', () => {
  console.log(`mock bridge on http://127.0.0.1:${PORT} (token "${TOKEN}")`);
  console.log(`${blocks.length} blocks, ${Object.keys(namespaces).length} namespaces, ${tileColors.length} tiles`);
  console.log(`schematics go to ${path.join(OUT, 'schematics')}`);
});
for (const sig of ['SIGINT', 'SIGTERM']) process.on(sig, () => { server.close(); process.exit(0); });
