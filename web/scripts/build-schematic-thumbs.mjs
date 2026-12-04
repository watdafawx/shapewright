#!/usr/bin/env node
// Renders an isometric PNG thumbnail for every schematic in the private library: <root>/thumbs/<id>.png.
//
//   npx vite-node scripts/build-schematic-thumbs.mjs -- [libraryRoot] [--force] [--shard i/n] [--only text]
//
// Needs <root>/index.json (run build-schematic-index.mjs first), reads the schematics with the app's own importer (src/io) and
// writes only into <root>/thumbs. Existing thumbs are kept unless --force. Files that fail to parse are listed at the end.
// Run build-schematic-index.mjs again afterwards so the index points at the thumbs. The library is private: never commit it.
// A shard (--shard 2/4) renders every 4th item, so several processes can share one run.

import { existsSync, mkdirSync, readFileSync, writeFileSync, renameSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { importAny, withVoxelLimit } from '../src/io/index';
import { encodePng, renderIso, thumbPath } from './schematicThumbLib.mjs';

const MAX_VOXELS = 400_000_000;
const args = process.argv.slice(2).filter((a) => a !== '--');
let root = 'G:/Storage/shapewright-schematics', force = false, shard = [0, 1], only = '';
for (let i = 0; i < args.length; i++) {
  if (args[i] === '--force') force = true;
  else if (args[i] === '--shard') { const m = /^(\d+)\/(\d+)$/.exec(args[++i] ?? ''); if (!m || +m[1] < 1 || +m[1] > +m[2]) { console.error('--shard i/n'); process.exit(2); } shard = [+m[1] - 1, +m[2]]; }
  else if (args[i] === '--only') only = (args[++i] ?? '').toLowerCase();
  else if (args[i] === '-h' || args[i] === '--help') { console.log('usage: vite-node scripts/build-schematic-thumbs.mjs -- [libraryRoot] [--force] [--shard i/n] [--only text]'); process.exit(0); }
  else root = args[i];
}
root = resolve(root);
const index = JSON.parse(readFileSync(join(root, 'index.json'), 'utf8'));
const dir = join(root, 'thumbs');
mkdirSync(dir, { recursive: true });

const all = index.items.filter((it) => !only || it.file.toLowerCase().includes(only));
const mine = all.filter((_, i) => i % shard[1] === shard[0]);
let made = 0, kept = 0;
const failed = [];
const t0 = Date.now();
for (let n = 0; n < mine.length; n++) {
  const it = mine[n];
  const out = join(dir, `${it.id}.png`);
  if (!force && existsSync(out)) { kept++; continue; }
  try {
    const bytes = readFileSync(join(root, it.file));
    // the app caps imports at 16.7M voxels; thumbnails allow whole map-size builds (Uint16 per voxel, so 400M = 800 MB)
    const grid = withVoxelLimit(MAX_VOXELS, () => importAny(new Uint8Array(bytes.buffer, bytes.byteOffset, bytes.byteLength), it.file));
    const img = renderIso(grid);
    if (!img) throw new Error('no blocks');
    const tmp = `${out}.tmp`;
    writeFileSync(tmp, encodePng(img.rgba, img.width, img.height));
    renameSync(tmp, out);
    made++;
  } catch (e) {
    failed.push({ file: it.file, error: String(e?.message ?? e) });
  }
  if ((n + 1) % 25 === 0 || n + 1 === mine.length) console.log(`[${shard[0] + 1}/${shard[1]}] ${n + 1}/${mine.length}  made ${made}  kept ${kept}  failed ${failed.length}  ${((Date.now() - t0) / 1000).toFixed(0)}s`);
}
console.log(`done: ${made} rendered, ${kept} kept, ${failed.length} failed of ${mine.length} -> ${dir}`);
for (const f of failed) console.log(`FAILED ${f.file}: ${f.error}`);
if (failed.length) writeFileSync(join(dir, `_failed-${shard[0] + 1}of${shard[1]}.json`), JSON.stringify(failed, null, 1));
