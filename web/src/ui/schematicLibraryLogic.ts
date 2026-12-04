// Pure helpers for the private schematic library (index parsing, search, paging, URLs). No DOM; tested in tests/schematic-library.test.ts.

export interface LibItem {
  id: string;
  name: string;
  creator: string;
  folder: string;
  /** path relative to the library root, forward slashes */
  file: string;
  ext: string;
  bytes: number;
  preview: string | null;
  url: string | null;
}

export const PAGE_SIZE = 60;

/** Read index.json; throws when it is not the expected shape (a SPA fallback page or an old version). Bad rows are dropped. */
export function parseIndex(json: unknown): LibItem[] {
  const o = json as { version?: unknown; items?: unknown } | null;
  if (!o || typeof o !== 'object' || o.version !== 1 || !Array.isArray(o.items)) throw new Error('not a schematic index');
  const out: LibItem[] = [];
  for (const r of o.items as Record<string, unknown>[]) {
    if (!r || typeof r.file !== 'string' || typeof r.name !== 'string' || !r.file) continue;
    out.push({
      id: typeof r.id === 'string' ? r.id : r.file,
      name: r.name,
      creator: typeof r.creator === 'string' && r.creator ? r.creator : 'Loose files',
      folder: typeof r.folder === 'string' ? r.folder : '',
      file: r.file,
      ext: typeof r.ext === 'string' ? r.ext : (/\.([^./]+)$/.exec(r.file)?.[1] ?? '').toLowerCase(),
      bytes: typeof r.bytes === 'number' && r.bytes >= 0 ? r.bytes : 0,
      preview: typeof r.preview === 'string' && r.preview ? r.preview : null,
      url: typeof r.url === 'string' && /^https?:\/\//i.test(r.url) ? r.url : null,
    });
  }
  return out;
}

const fold = (s: string): string => s.toLowerCase().normalize('NFKD').replace(/[̀-ͯ]/g, '');

/** Items whose name, creator or extension contain every word of `query` (any order), limited to `creator` when given. Order is kept. */
export function filterItems(items: readonly LibItem[], query: string, creator = ''): LibItem[] {
  const words = fold(query).split(/[\s_]+/).filter(Boolean);
  if (!words.length && !creator) return items.slice();
  return items.filter((it) => {
    if (creator && it.creator !== creator) return false;
    if (!words.length) return true;
    const hay = fold(`${it.name} ${it.creator} ${it.ext}`);
    return words.every((w) => hay.includes(w));
  });
}

/** Creators with their item counts, in the order they first appear (the index is sorted, Loose files last). */
export function creatorCounts(items: readonly LibItem[]): { creator: string; count: number }[] {
  const m = new Map<string, number>();
  for (const it of items) m.set(it.creator, (m.get(it.creator) ?? 0) + 1);
  return [...m].map(([creator, count]) => ({ creator, count }));
}

/** How many to show after pressing "Show more". */
export const nextShown = (shown: number, total: number, page = PAGE_SIZE): number => Math.min(total, Math.max(page, shown + page));
/** How many to show for a fresh list. */
export const firstShown = (total: number, page = PAGE_SIZE): number => Math.min(total, page);

export function formatBytes(n: number): string {
  if (n < 1024) return `${n} B`;
  if (n < 1024 * 1024) return `${(n / 1024).toFixed(n < 10 * 1024 ? 1 : 0)} KB`;
  return `${(n / 1048576).toFixed(n < 10 * 1048576 ? 1 : 0)} MB`;
}

/** URL of a library file under `base` (e.g. '/schematics/'): every path segment encoded, slashes kept. */
export const libUrl = (base: string, rel: string): string => base.replace(/\/?$/, '/') + rel.split('/').map(encodeURIComponent).join('/');

/** File name handed to the schematic registry: a readable title plus the real extension, so the importer picks the right reader. */
export function libFileName(it: Pick<LibItem, 'name' | 'ext' | 'file'>): string {
  const base = it.name.replace(/[\\/:*?"<>|]+/g, ' ').replace(/\s+/g, ' ').trim() || 'schematic';
  return `${base}.${it.ext || /\.([^./]+)$/.exec(it.file)?.[1] || 'schem'}`;
}

/** True when a preview path is a rendered thumbnail (thumbs/<id>.png from build-schematic-thumbs) rather than a creator's own image. */
export const isRenderedThumb = (preview: string | null): boolean => !!preview && preview.startsWith('thumbs/');
