#!/usr/bin/env node
// Builds <root>/index.json for the web app's private Schematic library.
//
//   node scripts/build-schematic-index.mjs [libraryRoot] [--out <file>]
//
// libraryRoot defaults to G:/Storage/shapewright-schematics (the folder nginx serves at /schematics/). The index is written to
// <libraryRoot>/index.json unless --out says otherwise. The schematics themselves are never read, only listed. Builds without a preview image fall back to <root>/thumbs/<id>.png when
// build-schematic-thumbs.mjs has rendered one.
// The library is private: never commit it, never put it in the Docker image.

import { readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { THUMBS_DIR, compareItems, itemsForFolder } from './schematicIndexLib.mjs';

const args = process.argv.slice(2);
let root = 'G:/Storage/shapewright-schematics';
let out = null;
for (let i = 0; i < args.length; i++) {
  if (args[i] === '--out') out = args[++i];
  else if (args[i] === '-h' || args[i] === '--help') { console.log('usage: node scripts/build-schematic-index.mjs [libraryRoot] [--out <file>]'); process.exit(0); }
  else root = args[i];
}
root = resolve(root);
out = out ? resolve(out) : join(root, 'index.json');

// ids that have a rendered thumbnail (build-schematic-thumbs.mjs); used when a build has no preview image of its own
const thumbs = new Set();
try { for (const f of readdirSync(join(root, THUMBS_DIR))) if (f.endsWith('.png')) thumbs.add(f.slice(0, -4)); } catch { /* no thumbs yet */ }
const items = [];
const skipped = [];
function walk(dir, rel) {
  const files = [], dirs = [];
  for (const e of readdirSync(dir, { withFileTypes: true })) {
    if (e.isDirectory()) { if (rel || e.name !== THUMBS_DIR) dirs.push(e.name); }
    else if (e.isFile() && e.name !== 'index.json') files.push({ name: e.name, bytes: statSync(join(dir, e.name)).size });
  }
  let meta = null;
  if (files.some((f) => f.name === '_build.json')) {
    try { meta = JSON.parse(readFileSync(join(dir, '_build.json'), 'utf8')); } catch (e) { console.warn(`bad _build.json in ${rel || '.'}: ${e.message}`); }
  }
  const r = itemsForFolder({ dir: rel, files, meta, thumbs });
  items.push(...r.items);
  skipped.push(...r.skipped);
  for (const d of dirs.sort()) walk(join(dir, d), rel ? `${rel}/${d}` : d);
}
walk(root, '');
items.sort(compareItems);

writeFileSync(out, JSON.stringify({ version: 1, generated: new Date().toISOString(), items }, null, 1));
const creators = new Set(items.map((i) => i.creator));
console.log(`${items.length} schematics, ${creators.size} creators, ${items.filter((i) => i.preview).length} with preview (${items.filter((i) => i.preview?.startsWith(THUMBS_DIR + '/')).length} rendered) -> ${out}`);
for (const s of skipped) console.log(`skipped (> 128 MB): ${s.file} (${(s.bytes / 1048576).toFixed(1)} MB)`);
