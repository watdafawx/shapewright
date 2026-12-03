#!/usr/bin/env node
/**
 * Builds public/blocks/atlas.png and public/blocks/blocks.json from the
 * Minecraft 1.21.1 client jar's assets (blockstates, models, textures, lang, tags).
 *
 * Usage:
 *   node scripts/build-blocks.mjs [--jar <path-to-mc-1.21.1-client.jar>]
 *
 * Output is deterministic (sorted by block id / texture key).
 */

import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';
import { unzipSync, strFromU8 } from 'fflate';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const WEB_DIR = path.resolve(__dirname, '..');
const OUT_DIR = path.join(WEB_DIR, 'public', 'blocks');
const TILE_SIZE = 16;

// ---------------------------------------------------------------------------
// Jar discovery
// ---------------------------------------------------------------------------

function jarHasBlockTextures(jarPath) {
  try {
    if (!fs.existsSync(jarPath) || !fs.statSync(jarPath).isFile()) return false;
    // Quick check via central directory / unzipSync filter
    const data = fs.readFileSync(jarPath);
    let found = false;
    unzipSync(data, {
      filter(file) {
        if (file.name === 'assets/minecraft/textures/block/stone.png') {
          found = true;
        }
        return false;
      },
    });
    return found;
  } catch {
    return false;
  }
}

function searchDirForJar(rootDir, maxDepth = 5) {
  if (!rootDir || !fs.existsSync(rootDir)) return null;
  const queue = [{ dir: rootDir, depth: 0 }];
  const candidates = [];
  while (queue.length > 0) {
    const { dir, depth } = queue.shift();
    let entries;
    try {
      entries = fs.readdirSync(dir, { withFileTypes: true });
    } catch {
      continue;
    }
    for (const ent of entries) {
      const full = path.join(dir, ent.name);
      if (ent.isFile() && ent.name.endsWith('.jar')) {
        const lower = ent.name.toLowerCase();
        if (
          lower.includes('1.21.1') &&
          (lower.includes('minecraft') || lower.includes('client') || lower === '1.21.1.jar') &&
          !lower.includes('server') &&
          !lower.includes('sources') &&
          !lower.includes('javadoc') &&
          !lower.includes('effortless')
        ) {
          candidates.push(full);
        }
      } else if (ent.isDirectory() && depth < maxDepth) {
        queue.push({ dir: full, depth: depth + 1 });
      }
    }
  }
  candidates.sort();
  for (const c of candidates) {
    if (jarHasBlockTextures(c)) return c;
  }
  return null;
}

function findClientJar() {
  const argIdx = process.argv.indexOf('--jar');
  if (argIdx >= 0 && process.argv[argIdx + 1]) {
    const explicit = path.resolve(process.argv[argIdx + 1]);
    if (jarHasBlockTextures(explicit)) return explicit;
    throw new Error(`Specified jar does not contain assets/minecraft/textures/block/stone.png: ${explicit}`);
  }
  if (process.env.MC_CLIENT_JAR && jarHasBlockTextures(process.env.MC_CLIENT_JAR)) {
    return process.env.MC_CLIENT_JAR;
  }

  const home = os.homedir();
  const appData = process.env.APPDATA || path.join(home, 'AppData', 'Roaming');

  const directCandidates = [
    path.join(home, '.gradle', 'caches', 'neoformruntime', 'artifacts', 'minecraft_1.21.1_client.jar'),
    path.join(appData, '.minecraft', 'versions', '1.21.1', '1.21.1.jar'),
    path.join(home, '.minecraft', 'versions', '1.21.1', '1.21.1.jar'),
  ];
  for (const p of directCandidates) {
    if (jarHasBlockTextures(p)) return p;
  }

  const searchRoots = [
    path.join(home, '.gradle', 'caches', 'neoformruntime'),
    path.join(home, '.gradle', 'caches', 'fabric-loom'),
    path.resolve(WEB_DIR, '..', 'neoforge', 'build'),
    path.join(appData, '.minecraft', 'versions'),
    path.join(home, '.minecraft', 'versions'),
  ];
  for (const root of searchRoots) {
    const found = searchDirForJar(root);
    if (found) return found;
  }
  throw new Error(
    'Could not find Minecraft 1.21.1 client jar. Pass --jar <path> or set MC_CLIENT_JAR.'
  );
}

// ---------------------------------------------------------------------------
// Pure-JS PNG decoder & encoder (supports all non-interlaced PNG color types)
// ---------------------------------------------------------------------------

const PNG_SIG = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);

function paethPredictor(a, b, c) {
  const p = a + b - c;
  const pa = Math.abs(p - a);
  const pb = Math.abs(p - b);
  const pc = Math.abs(p - c);
  if (pa <= pb && pa <= pc) return a;
  if (pb <= pc) return b;
  return c;
}

function decodePng(bytes) {
  const buf = Buffer.from(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (buf.length < 8 || !buf.subarray(0, 8).equals(PNG_SIG)) {
    throw new Error('Invalid PNG signature');
  }
  let width = 0;
  let height = 0;
  let bitDepth = 0;
  let colorType = 0;
  let interlace = 0;
  let palette = null;
  let trns = null;
  const idatChunks = [];

  let offset = 8;
  while (offset + 8 <= buf.length) {
    const length = buf.readUInt32BE(offset);
    const type = buf.toString('ascii', offset + 4, offset + 8);
    const dataStart = offset + 8;
    const dataEnd = dataStart + length;
    if (type === 'IHDR') {
      width = buf.readUInt32BE(dataStart);
      height = buf.readUInt32BE(dataStart + 4);
      bitDepth = buf[dataStart + 8];
      colorType = buf[dataStart + 9];
      interlace = buf[dataStart + 12];
      if (interlace !== 0) throw new Error(`Interlaced PNG unsupported (interlace=${interlace})`);
    } else if (type === 'PLTE') {
      palette = buf.subarray(dataStart, dataEnd);
    } else if (type === 'tRNS') {
      trns = buf.subarray(dataStart, dataEnd);
    } else if (type === 'IDAT') {
      idatChunks.push(buf.subarray(dataStart, dataEnd));
    } else if (type === 'IEND') {
      break;
    }
    offset = dataEnd + 4; // skip CRC
  }

  const raw = zlib.inflateSync(Buffer.concat(idatChunks));
  const channels = colorType === 0 ? 1 : colorType === 2 ? 3 : colorType === 3 ? 1 : colorType === 4 ? 2 : 4;
  const bitsPerPixel = channels * bitDepth;
  const stride = Math.ceil((width * bitsPerPixel) / 8);
  const bpp = Math.max(1, Math.ceil(bitsPerPixel / 8));

  const recon = new Uint8Array(height * stride);
  let src = 0;
  for (let y = 0; y < height; y++) {
    const filter = raw[src++];
    const rowOff = y * stride;
    for (let x = 0; x < stride; x++) {
      const f = raw[src++];
      const a = x >= bpp ? recon[rowOff + x - bpp] : 0;
      const b = y > 0 ? recon[rowOff - stride + x] : 0;
      const c = x >= bpp && y > 0 ? recon[rowOff - stride + x - bpp] : 0;
      let val;
      switch (filter) {
        case 0: val = f; break;
        case 1: val = (f + a) & 0xff; break;
        case 2: val = (f + b) & 0xff; break;
        case 3: val = (f + ((a + b) >> 1)) & 0xff; break;
        case 4: val = (f + paethPredictor(a, b, c)) & 0xff; break;
        default: throw new Error(`Unknown PNG filter ${filter}`);
      }
      recon[rowOff + x] = val;
    }
  }

  const rgba = new Uint8Array(width * height * 4);
  for (let y = 0; y < height; y++) {
    const rowOff = y * stride;
    for (let x = 0; x < width; x++) {
      const dst = (y * width + x) * 4;
      if (colorType === 6 && bitDepth === 8) {
        const i = rowOff + x * 4;
        rgba[dst] = recon[i];
        rgba[dst + 1] = recon[i + 1];
        rgba[dst + 2] = recon[i + 2];
        rgba[dst + 3] = recon[i + 3];
      } else if (colorType === 2 && bitDepth === 8) {
        const i = rowOff + x * 3;
        const r = recon[i], g = recon[i + 1], b = recon[i + 2];
        let a = 255;
        if (trns && trns.length >= 6) {
          const tr = trns.readUInt16BE(0), tg = trns.readUInt16BE(2), tb = trns.readUInt16BE(4);
          if (r === tr && g === tg && b === tb) a = 0;
        }
        rgba[dst] = r; rgba[dst + 1] = g; rgba[dst + 2] = b; rgba[dst + 3] = a;
      } else if (colorType === 4 && bitDepth === 8) {
        const i = rowOff + x * 2;
        const g = recon[i];
        rgba[dst] = g; rgba[dst + 1] = g; rgba[dst + 2] = g; rgba[dst + 3] = recon[i + 1];
      } else if (colorType === 0) {
        let v;
        if (bitDepth === 8) {
          v = recon[rowOff + x];
        } else if (bitDepth < 8) {
          const perByte = 8 / bitDepth;
          const byte = recon[rowOff + Math.floor(x / perByte)];
          const shift = 8 - bitDepth * ((x % perByte) + 1);
          const mask = (1 << bitDepth) - 1;
          const rawVal = (byte >> shift) & mask;
          v = Math.round((rawVal * 255) / mask);
        } else {
          // 16-bit grayscale: take MSB
          v = recon[rowOff + x * 2];
        }
        let a = 255;
        if (trns && trns.length >= 2) {
          const tv = trns.readUInt16BE(0);
          if (v === tv) a = 0;
        }
        rgba[dst] = v; rgba[dst + 1] = v; rgba[dst + 2] = v; rgba[dst + 3] = a;
      } else if (colorType === 3) {
        let idx;
        if (bitDepth === 8) {
          idx = recon[rowOff + x];
        } else {
          const perByte = 8 / bitDepth;
          const byte = recon[rowOff + Math.floor(x / perByte)];
          const shift = 8 - bitDepth * ((x % perByte) + 1);
          const mask = (1 << bitDepth) - 1;
          idx = (byte >> shift) & mask;
        }
        rgba[dst] = palette[idx * 3];
        rgba[dst + 1] = palette[idx * 3 + 1];
        rgba[dst + 2] = palette[idx * 3 + 2];
        rgba[dst + 3] = trns && idx < trns.length ? trns[idx] : 255;
      } else if (bitDepth === 16 && colorType === 6) {
        const i = rowOff + x * 8;
        rgba[dst] = recon[i];
        rgba[dst + 1] = recon[i + 2];
        rgba[dst + 2] = recon[i + 4];
        rgba[dst + 3] = recon[i + 6];
      } else if (bitDepth === 16 && colorType === 2) {
        const i = rowOff + x * 6;
        rgba[dst] = recon[i];
        rgba[dst + 1] = recon[i + 2];
        rgba[dst + 2] = recon[i + 4];
        rgba[dst + 3] = 255;
      } else {
        throw new Error(`Unsupported PNG format: bitDepth=${bitDepth}, colorType=${colorType}`);
      }
    }
  }
  return { width, height, rgba };
}

// CRC32 table for PNG encoding
const CRC_TABLE = new Uint32Array(256);
for (let n = 0; n < 256; n++) {
  let c = n;
  for (let k = 0; k < 8; k++) {
    c = (c & 1) !== 0 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
  }
  CRC_TABLE[n] = c >>> 0;
}

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
  }
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const typeBuf = Buffer.from(type, 'ascii');
  const crcInput = Buffer.concat([typeBuf, data]);
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(crcInput), 0);
  return Buffer.concat([len, typeBuf, data, crcBuf]);
}

function encodePngRgba(width, height, rgba) {
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8; // bitDepth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0; // compression
  ihdr[11] = 0; // filter
  ihdr[12] = 0; // interlace

  const stride = width * 4;
  const raw = Buffer.alloc(height * (stride + 1));
  for (let y = 0; y < height; y++) {
    const outOff = y * (stride + 1);
    const inOff = y * stride;
    // Use Sub filter (type 1) for compact lossless compression on pixel-art tiles
    raw[outOff] = 1;
    for (let x = 0; x < stride; x++) {
      const a = x >= 4 ? rgba[inOff + x - 4] : 0;
      raw[outOff + 1 + x] = (rgba[inOff + x] - a) & 0xff;
    }
  }
  const compressed = zlib.deflateSync(raw, { level: 9 });
  return Buffer.concat([
    PNG_SIG,
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', compressed),
    pngChunk('IEND', Buffer.alloc(0)),
  ]);
}

// ---------------------------------------------------------------------------
// Tile extraction, tinting, and color averaging
// ---------------------------------------------------------------------------

/** Extract the first square frame and resize to 16x16 RGBA8. */
function extractTile16(decoded) {
  const { width, height, rgba } = decoded;
  const frameSize = Math.min(width, height);
  const out = new Uint8Array(TILE_SIZE * TILE_SIZE * 4);
  if (frameSize === TILE_SIZE && width === TILE_SIZE) {
    out.set(rgba.subarray(0, TILE_SIZE * TILE_SIZE * 4));
    return out;
  }
  // Nearest/box scale from frameSize x frameSize to 16x16
  const scale = frameSize / TILE_SIZE;
  for (let y = 0; y < TILE_SIZE; y++) {
    for (let x = 0; x < TILE_SIZE; x++) {
      const sx0 = Math.floor(x * scale);
      const sy0 = Math.floor(y * scale);
      const sx1 = Math.max(sx0 + 1, Math.floor((x + 1) * scale));
      const sy1 = Math.max(sy0 + 1, Math.floor((y + 1) * scale));
      let r = 0, g = 0, b = 0, a = 0, n = 0;
      for (let sy = sy0; sy < sy1; sy++) {
        for (let sx = sx0; sx < sx1; sx++) {
          const i = (sy * width + sx) * 4;
          r += rgba[i]; g += rgba[i + 1]; b += rgba[i + 2]; a += rgba[i + 3];
          n++;
        }
      }
      const d = (y * TILE_SIZE + x) * 4;
      out[d] = Math.round(r / n);
      out[d + 1] = Math.round(g / n);
      out[d + 2] = Math.round(b / n);
      out[d + 3] = Math.round(a / n);
    }
  }
  return out;
}

function applyTint(tile, rgbHex) {
  const tr = (rgbHex >> 16) & 0xff;
  const tg = (rgbHex >> 8) & 0xff;
  const tb = rgbHex & 0xff;
  const out = new Uint8Array(tile.length);
  for (let i = 0; i < tile.length; i += 4) {
    out[i] = Math.floor((tile[i] * tr) / 255);
    out[i + 1] = Math.floor((tile[i + 1] * tg) / 255);
    out[i + 2] = Math.floor((tile[i + 2] * tb) / 255);
    out[i + 3] = tile[i + 3];
  }
  return out;
}

function compositeOver(base, overlay) {
  const out = new Uint8Array(base.length);
  for (let i = 0; i < base.length; i += 4) {
    const oa = overlay[i + 3] / 255;
    const ba = 1 - oa;
    out[i] = Math.round(overlay[i] * oa + base[i] * ba);
    out[i + 1] = Math.round(overlay[i + 1] * oa + base[i + 1] * ba);
    out[i + 2] = Math.round(overlay[i + 2] * oa + base[i + 2] * ba);
    out[i + 3] = Math.min(255, Math.round(overlay[i + 3] + base[i + 3] * ba));
  }
  return out;
}

/** Alpha-weighted average RGB matching BlockColorCache.java (pixels with alpha >= 128). */
function averageTileColor(tile) {
  let r = 0, g = 0, b = 0, weight = 0;
  for (let i = 0; i < tile.length; i += 4) {
    const a = tile[i + 3];
    if (a < 128) continue;
    r += tile[i];
    g += tile[i + 1];
    b += tile[i + 2];
    weight++;
  }
  if (weight === 0) {
    // Translucent texture (e.g. stained glass, ice) — average over any alpha > 0
    for (let i = 0; i < tile.length; i += 4) {
      const a = tile[i + 3];
      if (a === 0) continue;
      r += tile[i] * a;
      g += tile[i + 1] * a;
      b += tile[i + 2] * a;
      weight += a;
    }
  }
  if (weight === 0) return [128, 128, 128];
  return [Math.floor(r / weight), Math.floor(g / weight), Math.floor(b / weight)];
}

function tileHasTransparency(tile) {
  for (let i = 3; i < tile.length; i += 4) {
    if (tile[i] < 255) return true;
  }
  return false;
}

// ---------------------------------------------------------------------------
// Minecraft block classification & tint rules
// ---------------------------------------------------------------------------

// Default Plains biome tints matching Vanilla BlockColors
const BLOCK_TINTS = {
  grass_block: { top: 0x7cbd6b, sideOverlay: { tex: 'minecraft:block/grass_block_side_overlay', tint: 0x7cbd6b } },
  oak_leaves: { all: 0x48b518 },
  jungle_leaves: { all: 0x48b518 },
  acacia_leaves: { all: 0x48b518 },
  dark_oak_leaves: { all: 0x48b518 },
  mangrove_leaves: { all: 0x92c648 },
  spruce_leaves: { all: 0x619961 },
  birch_leaves: { all: 0x80a755 },
};

// Technical / unobtainable / non-building full-cube blocks to omit
const EXCLUDED_BLOCKS = new Set([
  'command_block',
  'chain_command_block',
  'repeating_command_block',
  'jigsaw',
  'structure_block',
  'barrier',
  'frosted_ice',
  'cactus',
  'beacon',
  'piston',
  'sticky_piston',
  'moving_piston',
  'spawner',
  'trial_spawner',
  'vault',
  'suspicious_sand',
  'suspicious_gravel',
  'budding_amethyst',
  'reinforced_deepslate',
  'petrified_oak_slab',
  'bedrock',
]);

// Known transparent full-cube blocks (even if texture alpha looks nearly opaque)
const KNOWN_TRANSPARENT = new Set([
  'glass',
  'tinted_glass',
  'ice',
  'slime_block',
  'honey_block',
  'copper_grate',
  'exposed_copper_grate',
  'weathered_copper_grate',
  'oxidized_copper_grate',
  'waxed_copper_grate',
  'waxed_exposed_copper_grate',
  'waxed_weathered_copper_grate',
  'waxed_oxidized_copper_grate',
]);

const LIGHT_BLOCKS = new Set([
  'sea_lantern',
  'glowstone',
  'shroomlight',
  'ochre_froglight',
  'verdant_froglight',
  'pearlescent_froglight',
  'jack_o_lantern',
  'redstone_lamp',
  'copper_bulb',
  'exposed_copper_bulb',
  'weathered_copper_bulb',
  'oxidized_copper_bulb',
  'waxed_copper_bulb',
  'waxed_exposed_copper_bulb',
  'waxed_weathered_copper_bulb',
  'waxed_oxidized_copper_bulb',
  'magma_block',
  'crying_obsidian',
]);

function normId(id) {
  if (!id) return null;
  return id.includes(':') ? id : `minecraft:${id}`;
}

function titleCase(slug) {
  return slug
    .split('_')
    .map((w) => (w.length > 0 ? w[0].toUpperCase() + w.slice(1) : ''))
    .join(' ');
}

function classifyCategory(name, tags) {
  if (tags.includes('stained_glass') || name === 'glass' || name === 'tinted_glass') return 'glass';
  if (LIGHT_BLOCKS.has(name)) return 'light';
  if (tags.includes('wool') || tags.includes('concrete') || tags.includes('concrete_powder') || tags.includes('terracotta') || tags.includes('glazed_terracotta')) return 'color';
  if (name.includes('copper')) return 'copper';
  if (tags.includes('planks') || tags.includes('logs') || name.includes('wood') || name.includes('bamboo') || name.includes('oak') || name.includes('spruce') || name.includes('birch') || name.includes('jungle') || name.includes('acacia') || name.includes('cherry') || name.includes('mangrove') || name.includes('crimson') || name.includes('warped')) {
    if (tags.includes('leaves')) return 'nature';
    if (name.includes('nylium') || name.includes('wart')) return 'nether';
    return 'wood';
  }
  if (name.includes('prismarine')) return 'prismarine';
  if (name.includes('nether') || name.includes('blackstone') || name.includes('basalt') || name.includes('soul_') || name.includes('quartz') || name.includes('ancient_debris') || name.includes('crimson') || name.includes('warped')) return 'nether';
  if (name.includes('end_stone') || name.includes('purpur')) return 'end';
  if (name.endsWith('_ore') || name.startsWith('raw_')) return 'ore';
  if (name.endsWith('_block') && (name.startsWith('iron_') || name.startsWith('gold_') || name.startsWith('diamond_') || name.startsWith('emerald_') || name.startsWith('lapis_') || name.startsWith('redstone_') || name.startsWith('coal_') || name.startsWith('netherite_') || name.startsWith('amethyst_'))) return 'metal';
  if (tags.includes('leaves') || name.includes('dirt') || name.includes('grass') || name.includes('sand') && !name.includes('sandstone') || name.includes('gravel') || name.includes('clay') || name.includes('mud') && !name.includes('bricks') || name.includes('moss') && !name.includes('stone') && !name.includes('cobble') || name.includes('podzol') || name.includes('mycelium') || name.includes('snow') || name.includes('ice') || name.includes('coral') || name.includes('sponge') || name.includes('sculk') || name.includes('melon') || name.includes('pumpkin') || name.includes('hay') || name.includes('kelp') || name.includes('honey') || name.includes('slime') || name.includes('bone') || name.includes('dripstone')) return 'nature';
  if (name.includes('stone') || name.includes('deepslate') || name.includes('tuff') || name.includes('andesite') || name.includes('diorite') || name.includes('granite') || name.includes('calcite') || name.includes('brick') || name.includes('obsidian')) return 'stone';
  if (['furnace', 'smoker', 'blast_furnace', 'crafting_table', 'cartography_table', 'fletching_table', 'smithing_table', 'loom', 'barrel', 'bookshelf', 'chiseled_bookshelf', 'jukebox', 'note_block', 'dispenser', 'dropper', 'observer', 'crafter', 'target', 'lodestone', 'respawn_anchor', 'tnt', 'bee_nest', 'beehive'].includes(name)) return 'functional';
  return 'other';
}

// ---------------------------------------------------------------------------
// Main pipeline
// ---------------------------------------------------------------------------

function main() {
  const jarPath = findClientJar();
  console.log(`Reading Minecraft 1.21.1 assets from: ${jarPath}`);
  const jarBytes = fs.readFileSync(jarPath);

  const files = unzipSync(jarBytes, {
    filter(file) {
      return (
        file.name.startsWith('assets/minecraft/blockstates/') ||
        file.name.startsWith('assets/minecraft/models/block/') ||
        (file.name.startsWith('assets/minecraft/textures/block/') && file.name.endsWith('.png')) ||
        file.name === 'assets/minecraft/lang/en_us.json' ||
        file.name.startsWith('data/minecraft/tags/block/')
      );
    },
  });

  // 1. Parse lang
  const lang = files['assets/minecraft/lang/en_us.json']
    ? JSON.parse(strFromU8(files['assets/minecraft/lang/en_us.json']))
    : {};

  // 2. Parse vanilla block tags
  function loadTag(tagName, seen = new Set()) {
    if (seen.has(tagName)) return [];
    seen.add(tagName);
    const entry = files[`data/minecraft/tags/block/${tagName}.json`];
    if (!entry) return [];
    const data = JSON.parse(strFromU8(entry));
    const out = [];
    for (const v of data.values || []) {
      const s = typeof v === 'string' ? v : v.id;
      if (s.startsWith('#minecraft:')) out.push(...loadTag(s.slice('#minecraft:'.length), seen));
      else if (s.startsWith('#')) out.push(...loadTag(s.slice(1), seen));
      else out.push(normId(s));
    }
    return [...new Set(out)];
  }

  const tagSets = {
    stairs: new Set(loadTag('stairs')),
    slabs: new Set(loadTag('slabs')),
    walls: new Set(loadTag('walls')),
    fences: new Set(loadTag('fences')),
    leaves: new Set(loadTag('leaves')),
    planks: new Set(loadTag('planks')),
    logs: new Set(loadTag('logs')),
    wool: new Set(loadTag('wool')),
    terracotta: new Set(loadTag('terracotta')),
    concrete_powder: new Set(loadTag('concrete_powder')),
    impermeable: new Set(loadTag('impermeable')),
  };

  // 3. Parse all block models
  const models = new Map();
  for (const [k, v] of Object.entries(files)) {
    if (k.startsWith('assets/minecraft/models/block/') && k.endsWith('.json')) {
      const modelId = 'minecraft:block/' + k.slice('assets/minecraft/models/block/'.length, -5);
      models.set(modelId, JSON.parse(strFromU8(v)));
    }
  }

  function resolveModel(modelId) {
    const textures = {};
    let elements = null;
    let cur = normId(modelId);
    const seen = new Set();
    const chain = [];
    while (cur && !seen.has(cur)) {
      seen.add(cur);
      const m = models.get(cur);
      if (!m) break;
      chain.push(cur);
      cur = normId(m.parent);
    }
    for (let i = chain.length - 1; i >= 0; i--) {
      const m = models.get(chain[i]);
      if (m.textures) Object.assign(textures, m.textures);
      if (m.elements) elements = m.elements;
    }
    function deref(val, depth = 0) {
      if (!val || depth > 12) return null;
      if (val.startsWith('#')) return deref(textures[val.slice(1)], depth + 1);
      return normId(val);
    }
    const resolved = {};
    for (const key of Object.keys(textures)) {
      const r = deref(textures[key]);
      if (r) resolved[key] = r;
    }
    return { chain, textures: resolved, elements };
  }

  function isFullCubeElements(elements) {
    if (!elements || elements.length === 0) return false;
    return elements.some(
      (e) =>
        e.from &&
        e.to &&
        e.from[0] <= 0 &&
        e.from[1] <= 0 &&
        e.from[2] <= 0 &&
        e.to[0] >= 16 &&
        e.to[1] >= 16 &&
        e.to[2] >= 16
    );
  }

  function faceTexFromElements(resolved, face) {
    if (!resolved.elements) return null;
    for (const e of resolved.elements) {
      const f = e.faces?.[face];
      if (!f || !f.texture) continue;
      if (f.texture.startsWith('#')) {
        const v = resolved.textures[f.texture.slice(1)];
        if (v) return v;
      } else {
        return normId(f.texture);
      }
    }
    return null;
  }

  function pickVariantModel(bs, shapeHint) {
    if (bs.variants) {
      const keys = Object.keys(bs.variants).sort();
      const preferred =
        shapeHint === 'stairs'
          ? ['facing=north,half=bottom,shape=straight', 'facing=east,half=bottom,shape=straight']
          : shapeHint === 'slab'
            ? ['type=bottom', 'type=double']
            : [
                '',
                'axis=y',
                'snowy=false',
                'lit=false',
                'facing=north,lit=false',
                'facing=north',
                'facing=up',
                'powered=false',
                'facing=north,powered=false',
                'orientation=north_up',
                'charges=0',
              ];
      let pickKey = null;
      for (const p of preferred) {
        if (Object.prototype.hasOwnProperty.call(bs.variants, p)) {
          pickKey = p;
          break;
        }
      }
      if (pickKey === null) {
        // Fallback: prefer any key with axis=y, or lit=false, or type=bottom, else first sorted key
        pickKey =
          keys.find((k) => k.includes('axis=y')) ||
          keys.find((k) => k.includes('type=bottom')) ||
          keys.find((k) => k.includes('half=bottom') && k.includes('shape=straight')) ||
          keys.find((k) => k.includes('lit=false')) ||
          keys[0];
      }
      const entry = Array.isArray(bs.variants[pickKey]) ? bs.variants[pickKey][0] : bs.variants[pickKey];
      return entry?.model || null;
    }
    if (bs.multipart && bs.multipart.length > 0) {
      const first = bs.multipart[0]?.apply;
      const entry = Array.isArray(first) ? first[0] : first;
      return entry?.model || null;
    }
    return null;
  }

  // 4. Collect candidate building blocks in deterministic sorted order
  const blockstateFiles = Object.keys(files)
    .filter((k) => k.startsWith('assets/minecraft/blockstates/') && k.endsWith('.json'))
    .sort();

  const rawTileCache = new Map(); // texId -> Uint8Array(16*16*4)
  function loadRawTile(texId) {
    if (rawTileCache.has(texId)) return rawTileCache.get(texId);
    const rel = texId.startsWith('minecraft:') ? texId.slice('minecraft:'.length) : texId;
    const pngPath = `assets/minecraft/textures/${rel}.png`;
    const bytes = files[pngPath];
    if (!bytes) return null;
    const tile = extractTile16(decodePng(bytes));
    rawTileCache.set(texId, tile);
    return tile;
  }

  // Tile registry: tileKey -> { index, rgba }
  const tileMap = new Map();
  const tiles = [];

  function registerTile(tileKey, rgba) {
    const existing = tileMap.get(tileKey);
    if (existing) return existing.index;
    const index = tiles.length;
    const entry = { key: tileKey, index, rgba };
    tileMap.set(tileKey, entry);
    tiles.push(entry);
    return index;
  }

  function getOrRegisterTex(texId, tintRgb = null, overlay = null) {
    const base = loadRawTile(texId);
    if (!base) return null;
    let key = texId;
    let rgba = base;
    if (tintRgb !== null) {
      key += `#${tintRgb.toString(16).padStart(6, '0')}`;
      rgba = applyTint(rgba, tintRgb);
    }
    if (overlay) {
      const ovBase = loadRawTile(overlay.tex);
      if (ovBase) {
        const ovTinted = overlay.tint !== null ? applyTint(ovBase, overlay.tint) : ovBase;
        rgba = compositeOver(rgba, ovTinted);
        key += `+${overlay.tex}#${(overlay.tint ?? 0xffffff).toString(16).padStart(6, '0')}`;
      }
    }
    return { index: registerTile(key, rgba), rgba };
  }

  const blockEntries = [];

  for (const bsPath of blockstateFiles) {
    const name = bsPath.slice('assets/minecraft/blockstates/'.length, -5);
    const id = `minecraft:${name}`;
    if (name.startsWith('infested_') || EXCLUDED_BLOCKS.has(name)) continue;

    let shape = null;
    if (tagSets.stairs.has(id)) shape = 'stairs';
    else if (tagSets.slabs.has(id)) shape = 'slab';
    else if (tagSets.walls.has(id)) shape = 'wall';
    else if (tagSets.fences.has(id)) shape = 'fence';

    const bs = JSON.parse(strFromU8(files[bsPath]));
    const modelId = pickVariantModel(bs, shape);
    if (!modelId) continue;
    const resolved = resolveModel(modelId);

    if (!shape) {
      if (isFullCubeElements(resolved.elements)) {
        shape = 'cube';
      } else {
        continue;
      }
    }

    const t = resolved.textures;
    let topTex, sideTex, bottomTex;

    if (shape === 'cube') {
      topTex = t.top || t.end || faceTexFromElements(resolved, 'up') || t.all || t.side || t.particle;
      bottomTex = t.bottom || t.end || faceTexFromElements(resolved, 'down') || t.top || t.all || t.side || t.particle;
      // Prefer explicit `side` (cube_column, cube_bottom_top, orientable) or east face, then front/north/all
      sideTex =
        t.side ||
        faceTexFromElements(resolved, 'east') ||
        faceTexFromElements(resolved, 'north') ||
        t.front ||
        t.all ||
        t.particle;
    } else if (shape === 'stairs' || shape === 'slab') {
      topTex = t.top || t.all || t.side || t.particle;
      sideTex = t.side || t.all || t.top || t.particle;
      bottomTex = t.bottom || t.top || t.all || t.side || t.particle;
    } else if (shape === 'wall') {
      const base = t.wall || t.all || t.side || t.particle;
      topTex = sideTex = bottomTex = base;
    } else if (shape === 'fence') {
      // bamboo_fence uses a custom UV sheet in `texture`, while `particle` is a clean 16x16 bamboo tile
      const base =
        resolved.chain.includes('minecraft:block/custom_fence_post') && t.particle
          ? t.particle
          : t.texture || t.all || t.particle;
      topTex = sideTex = bottomTex = base;
    }

    if (!topTex || !sideTex || !bottomTex) continue;

    const tintCfg = BLOCK_TINTS[name] || null;
    const topTile = getOrRegisterTex(topTex, tintCfg?.top ?? tintCfg?.all ?? null);
    const sideTile = getOrRegisterTex(
      sideTex,
      tintCfg?.side ?? tintCfg?.all ?? null,
      tintCfg?.sideOverlay ?? null
    );
    const bottomTile = getOrRegisterTex(bottomTex, tintCfg?.bottom ?? tintCfg?.all ?? null);
    if (!topTile || !sideTile || !bottomTile) continue;

    const isLeaves = tagSets.leaves.has(id);
    const isStainedGlass = name.endsWith('_stained_glass');
    const transparent =
      KNOWN_TRANSPARENT.has(name) ||
      isLeaves ||
      isStainedGlass ||
      tileHasTransparency(sideTile.rgba) ||
      tileHasTransparency(topTile.rgba);
    const solid = shape === 'cube' && !transparent;

    // Color: average of side texture (for grass_block, side has grass overlay + dirt; matches visual look)
    const color = averageTileColor(sideTile.rgba);

    // Cheap, informative tags
    const tags = [];
    if (tagSets.planks.has(id)) tags.push('planks');
    if (tagSets.logs.has(id)) tags.push('logs');
    if (tagSets.wool.has(id)) tags.push('wool');
    if (tagSets.terracotta.has(id)) tags.push('terracotta');
    if (tagSets.concrete_powder.has(id)) tags.push('concrete_powder');
    else if (name.endsWith('_concrete')) tags.push('concrete');
    if (name.endsWith('_glazed_terracotta')) tags.push('glazed_terracotta');
    if (isStainedGlass) tags.push('stained_glass');
    if (isLeaves) tags.push('leaves');
    if (LIGHT_BLOCKS.has(name)) tags.push('light');
    if (name.includes('copper')) tags.push('copper');
    if (name.startsWith('waxed_')) tags.push('waxed');
    if (name.includes('deepslate')) tags.push('deepslate');
    if (name.includes('blackstone')) tags.push('blackstone');
    if (name.includes('sandstone')) tags.push('sandstone');
    if (name.includes('quartz')) tags.push('quartz');
    if (name.includes('prismarine')) tags.push('prismarine');
    if (name.endsWith('_ore')) tags.push('ore');
    if (shape !== 'cube') tags.push(shape);
    tags.sort();

    const category = classifyCategory(name, tags);
    const displayName = lang[`block.minecraft.${name}`] || titleCase(name);

    blockEntries.push({
      id,
      name: displayName,
      shape,
      color,
      tex: {
        top: topTile.index,
        side: sideTile.index,
        bottom: bottomTile.index,
      },
      solid,
      transparent,
      category,
      tags,
    });
  }

  // Deterministic sort by block id
  blockEntries.sort((a, b) => (a.id < b.id ? -1 : a.id > b.id ? 1 : 0));

  // Re-index tiles in deterministic order (sorted by tile key) so atlas layout is 100% deterministic
  const sortedTiles = [...tiles].sort((a, b) => (a.key < b.key ? -1 : a.key > b.key ? 1 : 0));
  const oldToNew = new Int32Array(tiles.length);
  for (let i = 0; i < sortedTiles.length; i++) {
    oldToNew[sortedTiles[i].index] = i;
  }
  for (const b of blockEntries) {
    b.tex.top = oldToNew[b.tex.top];
    b.tex.side = oldToNew[b.tex.side];
    b.tex.bottom = oldToNew[b.tex.bottom];
  }

  // 5. Pack tiles into a square power-of-two atlas (16x16 tiles, no padding needed with NearestFilter)
  const tileCount = sortedTiles.length;
  let cols = 1;
  while (cols * cols < tileCount) cols *= 2;
  const atlasWidth = cols * TILE_SIZE;
  const rows = Math.ceil(tileCount / cols);
  let potRows = 1;
  while (potRows < rows) potRows *= 2;
  const atlasHeight = potRows * TILE_SIZE;

  const atlasRgba = new Uint8Array(atlasWidth * atlasHeight * 4);
  for (let i = 0; i < sortedTiles.length; i++) {
    const tile = sortedTiles[i].rgba;
    const tx = (i % cols) * TILE_SIZE;
    const ty = Math.floor(i / cols) * TILE_SIZE;
    for (let y = 0; y < TILE_SIZE; y++) {
      const dstOff = ((ty + y) * atlasWidth + tx) * 4;
      const srcOff = y * TILE_SIZE * 4;
      atlasRgba.set(tile.subarray(srcOff, srcOff + TILE_SIZE * 4), dstOff);
    }
  }

  const pngBuf = encodePngRgba(atlasWidth, atlasHeight, atlasRgba);

  fs.mkdirSync(OUT_DIR, { recursive: true });
  const atlasPath = path.join(OUT_DIR, 'atlas.png');
  const jsonPath = path.join(OUT_DIR, 'blocks.json');
  fs.writeFileSync(atlasPath, pngBuf);
  fs.writeFileSync(jsonPath, JSON.stringify(blockEntries, null, 2) + '\n', 'utf8');

  const shapeCounts = {};
  for (const b of blockEntries) shapeCounts[b.shape] = (shapeCounts[b.shape] || 0) + 1;

  console.log(`Wrote ${atlasPath} (${atlasWidth}x${atlasHeight}, ${tileCount} tiles, ${(pngBuf.length / 1024).toFixed(1)} KB)`);
  console.log(`Wrote ${jsonPath} (${blockEntries.length} blocks: ${JSON.stringify(shapeCounts)})`);
}

main();
