import { describe, it, expect } from 'vitest';
import { parseIndex, filterItems, creatorCounts, nextShown, firstShown, formatBytes, isRenderedThumb, libUrl, libFileName, type LibItem } from '../src/ui/schematicLibraryLogic';

const item = (o: Partial<LibItem>): LibItem => ({ id: 'x', name: 'N', creator: 'C', folder: '', file: 'f.schem', ext: 'schem', bytes: 1, preview: null, url: null, ...o });

describe('parseIndex', () => {
  it('reads rows and drops bad ones', () => {
    const r = parseIndex({ version: 1, items: [{ id: 'a', name: 'A', creator: 'X', folder: 'X/a', file: 'X/a/a.schem', ext: 'schem', bytes: 5, preview: 'X/a/c.png', url: 'https://u' }, { name: 5 }, null, { name: 'B', file: 'b.nbt', url: 'javascript:1' }] });
    expect(r).toHaveLength(2);
    expect(r[0]).toMatchObject({ creator: 'X', preview: 'X/a/c.png', url: 'https://u' });
    expect(r[1]).toMatchObject({ creator: 'Loose files', ext: 'nbt', url: null, preview: null });
  });
  it('rejects non-indexes', () => {
    expect(() => parseIndex('<html>')).toThrow();
    expect(() => parseIndex({ version: 2, items: [] })).toThrow();
    expect(() => parseIndex(null)).toThrow();
  });
});

describe('filterItems', () => {
  const items = [item({ name: 'Gothic Cathedral', creator: 'Benjimin' }), item({ name: 'Cathedral Café', creator: 'Dio Rods', ext: 'litematic' }), item({ name: 'Farm', creator: 'Benjimin' })];
  it('all words, any order, accent and case blind', () => {
    expect(filterItems(items, 'cathedral gothic')).toHaveLength(1);
    expect(filterItems(items, 'CAFE')).toHaveLength(1);
    expect(filterItems(items, 'dio')).toHaveLength(1);
    expect(filterItems(items, 'litematic')).toHaveLength(1);
    expect(filterItems(items, 'zzz')).toHaveLength(0);
  });
  it('empty query keeps all; creator narrows', () => {
    expect(filterItems(items, '  ')).toHaveLength(3);
    expect(filterItems(items, '', 'Benjimin')).toHaveLength(2);
    expect(filterItems(items, 'cathedral', 'Benjimin').map((i) => i.name)).toEqual(['Gothic Cathedral']);
  });
});

describe('creatorCounts / paging', () => {
  it('counts in first-seen order', () => {
    expect(creatorCounts([item({ creator: 'B' }), item({ creator: 'A' }), item({ creator: 'B' })])).toEqual([{ creator: 'B', count: 2 }, { creator: 'A', count: 1 }]);
  });
  it('pages by 60, capped at the total', () => {
    expect(firstShown(10)).toBe(10);
    expect(firstShown(2000)).toBe(60);
    expect(nextShown(60, 2000)).toBe(120);
    expect(nextShown(1980, 2000)).toBe(2000);
    expect(nextShown(0, 0)).toBe(0);
  });
});

describe('formatting and urls', () => {
  it('formats bytes', () => {
    expect(formatBytes(500)).toBe('500 B');
    expect(formatBytes(2048)).toBe('2.0 KB');
    expect(formatBytes(300 * 1024)).toBe('300 KB');
    expect(formatBytes(5 * 1048576)).toBe('5.0 MB');
  });
  it('encodes each segment', () => {
    expect(libUrl('/schematics/', 'A b/[x] y#1.schem')).toBe('/schematics/A%20b/%5Bx%5D%20y%231.schem');
    expect(libUrl('/schematics', 'a.nbt')).toBe('/schematics/a.nbt');
  });
  it('file name keeps the real extension', () => {
    expect(libFileName(item({ name: 'Mob: Spire [End]', ext: 'litematic', file: 'a/b.litematic' }))).toBe('Mob Spire [End].litematic');
    expect(libFileName(item({ name: '', ext: '', file: 'a/b.nbt' }))).toBe('schematic.nbt');
  });
});

describe('isRenderedThumb', () => {
  it('tells rendered thumbs from creator images', () => {
    expect(isRenderedThumb('thumbs/a-1.png')).toBe(true);
    expect(isRenderedThumb('X/Build/cover.png')).toBe(false);
    expect(isRenderedThumb(null)).toBe(false);
  });
});
