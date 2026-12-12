// Pure helpers for build-schematic-index.mjs (naming, grouping, previews). No file system access here, so vitest can cover it.

export const SCHEMATIC_EXTS = ['.schem', '.litematic', '.nbt', '.schematic'];
export const PREVIEW_EXTS = ['.png', '.jpg', '.jpeg', '.webp'];
/** Folder (at the library root) holding the rendered thumbnails; never walked as a build. */
export const THUMBS_DIR = 'thumbs';
export const MAX_BYTES = 128 * 1024 * 1024;
export const LOOSE_CREATOR = 'Loose files';

export const extOf = (file) => { const m = /\.[^./\\]+$/.exec(file); return m ? m[0].toLowerCase() : ''; };
export const isSchematic = (file) => SCHEMATIC_EXTS.includes(extOf(file));
export const isPreview = (file) => PREVIEW_EXTS.includes(extOf(file));
export const stripExt = (file) => file.replace(/\.[^./\\]+$/, '');

/** A file name that is only an id (uuid, with or without a trailing timestamp): useless as a title. */
export const looksLikeId = (s) => /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}(-\d+)?$/i.test(s.trim()) || /^[0-9a-f]{24,}$/i.test(s.trim());

/** '[DOWNLOAD]', '(Java Download + 2D Guide)', '[FREE]' style tags, underscores and doubled spaces removed. */
export function cleanName(raw) {
  let s = String(raw ?? '');
  s = s.replace(/[\[(][^\])]*\b(download|java|bedrock|schematic|schem|litematic|world ?edit|free)\b[^\])]*[\])]/gi, ' ');
  s = s.replace(/[_"]/g, ' ');
  s = s.replace(/\s+-\s+/g, ' - ').replace(/\s+/g, ' ').trim();
  s = s.replace(/^[-\s]+|[-\s]+$/g, '');
  return s;
}

/** Stable id from a relative path: lower-case, non-alphanumerics to '-', and a short hash so two similar paths never collide. */
export function makeId(rel) {
  let hsh = 5381;
  for (let i = 0; i < rel.length; i++) hsh = ((hsh * 33) ^ rel.charCodeAt(i)) >>> 0;
  const slug = rel.toLowerCase().replace(/\.[^./\\]+$/, '').replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60);
  return `${slug}-${hsh.toString(36)}`;
}

/** Lower-case words of a file name, for comparing a file name with a build name. */
const squash = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, '');

/**
 * Title of one schematic. `build` is the build name (_build.json or the folder), `siblings` how many schematic files share
 * the folder. A lone file takes the build name; several files get "Build - File"; an id-like or empty file name never shows.
 */
export function pickName({ build, fileBase, siblings }) {
  const b = cleanName(build ?? '');
  const f = looksLikeId(fileBase) ? '' : cleanName(fileBase.replace(/(litematica|worldedit)/gi, ' '));
  if (!b && !f) return cleanName(fileBase) || 'Schematic';
  if (!b) return f;
  if (!f || siblings <= 1) return b;
  const sb = squash(b), sf = squash(f);
  if (sf === sb) return b;
  if (sf.includes(sb)) return f;
  return `${b} - ${f}`;
}

/** Best preview of a build folder for one schematic: an image named like it, else the first image (sorted). */
export function pickPreview(images, fileBase) {
  if (!images.length) return null;
  const sorted = [...images].sort((a, b) => a.localeCompare(b, 'en', { numeric: true }));
  const want = squash(fileBase);
  const same = sorted.find((i) => want && squash(stripExt(i)) === want);
  return same ?? sorted.find((i) => /^(cover|preview|thumb|thumbnail|main|banner)/i.test(i)) ?? sorted[0];
}

/** Sort key: creator (Loose files last), then name, both natural and case-insensitive. */
export function compareItems(a, b) {
  const la = a.creator === LOOSE_CREATOR ? 1 : 0, lb = b.creator === LOOSE_CREATOR ? 1 : 0;
  if (la !== lb) return la - lb;
  return a.creator.localeCompare(b.creator, 'en', { numeric: true, sensitivity: 'base' })
    || a.name.localeCompare(b.name, 'en', { numeric: true, sensitivity: 'base' })
    || a.file.localeCompare(b.file);
}

/**
 * Items for one directory's listing. `dir` = path relative to the root ('' for the root), `files` = file names in it with sizes,
 * `meta` = parsed _build.json or null, `thumbs` = optional Set of ids that have a rendered thumbs/<id>.png (used when the build has no preview image). Skipped files (too big) come back in `skipped`.
 */
export function itemsForFolder({ dir, files, meta, thumbs }) {
  const parts = dir ? dir.split('/') : [];
  const creator = parts.length ? parts[0] : LOOSE_CREATOR;
  const schems = files.filter((f) => isSchematic(f.name));
  const images = files.filter((f) => isPreview(f.name)).map((f) => f.name);
  const build = (meta && typeof meta.build === 'string' && meta.build) || (parts.length > 1 ? parts[parts.length - 1] : '');
  const url = meta && typeof meta.post_url === 'string' && meta.post_url ? meta.post_url : null;
  const metaCreator = meta && typeof meta.creator === 'string' && meta.creator.trim() ? meta.creator.trim() : null;
  const items = [], skipped = [];
  for (const f of schems) {
    const rel = dir ? `${dir}/${f.name}` : f.name;
    if (f.bytes > MAX_BYTES) { skipped.push({ file: rel, bytes: f.bytes }); continue; }
    const base = stripExt(f.name);
    const loose = !parts.length;
    const prev = loose ? pickPreview(images.filter((i) => squash(stripExt(i)) === squash(base)), base) : pickPreview(images, base);
    const id = makeId(rel);
    items.push({
      id,
      name: pickName({ build: loose ? '' : build, fileBase: base, siblings: loose ? 1 : schems.length }),
      creator: parts.length ? (metaCreator ?? creator) : LOOSE_CREATOR,
      folder: dir,
      file: rel,
      ext: extOf(f.name).slice(1),
      bytes: f.bytes,
      preview: prev ? (dir ? `${dir}/${prev}` : prev) : (thumbs && thumbs.has(id) ? `${THUMBS_DIR}/${id}.png` : null),
      url,
    });
  }
  return { items: dedupeFormats(items), skipped };
}

/** Same build saved in several formats (Bloodmoon.schem + Bloodmoon.litematic): one item per build, preferred format first. */
export const FORMAT_PREFERENCE = ['schem', 'litematic', 'nbt', 'schematic'];
const formatRank = (ext) => { const i = FORMAT_PREFERENCE.indexOf(ext); return i < 0 ? FORMAT_PREFERENCE.length : i; };
export const dupeKey = (item) => item.folder + '/' + squash(stripExt(item.file.split('/').pop()).replace(/litematica|worldedit|schematic|schem|litematic/gi, ' '));

export function dedupeFormats(items) {
  const groups = new Map();
  for (const it of items) {
    const k = dupeKey(it);
    if (!groups.has(k)) groups.set(k, []);
    groups.get(k).push(it);
  }
  const out = [];
  for (const g of groups.values()) {
    if (g.length === 1) { out.push(g[0]); continue; }
    g.sort((a, b) => formatRank(a.ext) - formatRank(b.ext) || a.file.localeCompare(b.file));
    const [best, ...rest] = g;
    // a real preview image beats a rendered one if only a sibling has it
    const preview = best.preview ?? rest.find((r) => r.preview)?.preview ?? null;
    out.push({ ...best, preview, alts: rest.map((r) => ({ file: r.file, ext: r.ext, bytes: r.bytes })) });
  }
  return out;
}
