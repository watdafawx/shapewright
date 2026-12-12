import { describe, it, expect } from 'vitest';
// @ts-expect-error plain .mjs helper shared with the index script (no type declarations)
import * as lib from '../scripts/schematicIndexLib.mjs';

describe('cleanName', () => {
  it('drops download tags and underscores', () => {
    expect(lib.cleanName('Ancient Ruined Nether Portal - Tutorial [DOWNLOAD]')).toBe('Ancient Ruined Nether Portal - Tutorial');
    expect(lib.cleanName('[FREE] Bloodmoon Abode (Java Download + 2D Guide)')).toBe('Bloodmoon Abode');
    expect(lib.cleanName('Azure_Tide_Dojo_-_jinbei')).toBe('Azure Tide Dojo - jinbei');
  });
  it('keeps meaningful brackets', () => {
    expect(lib.cleanName('Mob Switch Spire [End]')).toBe('Mob Switch Spire [End]');
  });
});

describe('pickName', () => {
  it('a lone file takes the build name', () => {
    expect(lib.pickName({ build: 'Self Reflection [Java Download]', fileBase: 'Self Reflection', siblings: 1 })).toBe('Self Reflection');
  });
  it('an id-like file name never shows', () => {
    expect(lib.pickName({ build: 'NYC Townhouses', fileBase: 'b60d4825-1649-4b32-8f84-74c363eeee79', siblings: 2 })).toBe('NYC Townhouses');
  });
  it('several files in a build get build - file', () => {
    expect(lib.pickName({ build: 'Linear City [DOWNLOAD]', fileBase: 'WorldEdit_1000Blocks', siblings: 4 })).toBe('Linear City - 1000Blocks');
  });
  it('same name collapses', () => {
    expect(lib.pickName({ build: 'Bloodmoon Abode', fileBase: 'Bloodmoon Abode', siblings: 2 })).toBe('Bloodmoon Abode');
  });
  it('loose file uses its own name', () => {
    expect(lib.pickName({ build: '', fileBase: 'Chest_House', siblings: 1 })).toBe('Chest House');
  });
});

describe('makeId', () => {
  it('is stable and distinct for similar paths', () => {
    expect(lib.makeId('A/B c.schem')).toBe(lib.makeId('A/B c.schem'));
    expect(lib.makeId('A/B c.schem')).not.toBe(lib.makeId('A/B-c.schem'));
    expect(lib.makeId('A/B c.schem')).toMatch(/^[a-z0-9-]+$/);
  });
});

describe('pickPreview', () => {
  it('prefers an image named like the file, then cover, then the first', () => {
    expect(lib.pickPreview(['b.png', 'Tower.png', 'cover.png'], 'Tower')).toBe('Tower.png');
    expect(lib.pickPreview(['b.png', 'cover.jpg'], 'Tower')).toBe('cover.jpg');
    expect(lib.pickPreview(['b 10.png', 'b 2.png'], 'Tower')).toBe('b 2.png');
    expect(lib.pickPreview([], 'Tower')).toBeNull();
  });
});

describe('format duplicates', () => {
  it('keeps one item per build, schem first, others as alts', () => {
    const files = [{ name: 'Litematica_5000Blocks.litematic', bytes: 9 }, { name: 'WorldEdit_5000Blocks.schem', bytes: 5 }, { name: 'Other.schem', bytes: 2 }];
    const { items } = lib.itemsForFolder({ dir: 'D/Build', files, meta: null });
    expect(items).toHaveLength(2);
    const a = items.find((i: any) => i.file.includes('5000'));
    expect(a.ext).toBe('schem');
    expect(a.alts).toEqual([{ file: 'D/Build/Litematica_5000Blocks.litematic', ext: 'litematic', bytes: 9 }]);
    expect(items.find((i: any) => i.file.endsWith('Other.schem')).alts).toBeUndefined();
  });
  it('different names in one folder stay separate', () => {
    const { items } = lib.itemsForFolder({ dir: 'D/B', files: [{ name: 'A_1000Blocks.schem', bytes: 1 }, { name: 'A_5000Blocks.schem', bytes: 1 }], meta: null });
    expect(items).toHaveLength(2);
  });
});

describe('itemsForFolder', () => {
  it('builds items for a creator build folder with meta', () => {
    const { items, skipped } = lib.itemsForFolder({
      dir: 'Benjimin/Self Reflection [Java Download]',
      files: [{ name: 'Self Reflection.schem', bytes: 100 }, { name: 'cover.png', bytes: 5 }, { name: '_build.json', bytes: 9 }, { name: 'big.schem', bytes: lib.MAX_BYTES + 1 }],
      meta: { creator: 'Benjimin', build: 'Self Reflection [Java Download]', post_url: 'https://x/y' },
    });
    expect(skipped.map((s: { file: string }) => s.file)).toEqual(['Benjimin/Self Reflection [Java Download]/big.schem']);
    expect(items).toHaveLength(1);
    expect(items[0]).toMatchObject({ name: 'Self Reflection', creator: 'Benjimin', ext: 'schem', bytes: 100, url: 'https://x/y', preview: 'Benjimin/Self Reflection [Java Download]/cover.png', folder: 'Benjimin/Self Reflection [Java Download]', file: 'Benjimin/Self Reflection [Java Download]/Self Reflection.schem' });
  });
  it('root files are Loose files with no preview unless named alike', () => {
    const { items } = lib.itemsForFolder({ dir: '', files: [{ name: 'Bunker.nbt', bytes: 3 }, { name: 'Bunker.png', bytes: 3 }, { name: 'other.png', bytes: 1 }], meta: null });
    expect(items[0]).toMatchObject({ creator: 'Loose files', name: 'Bunker', folder: '', preview: 'Bunker.png', url: null });
  });
});

describe('compareItems', () => {
  it('sorts creator, then name; loose files last', () => {
    const a = [{ creator: 'Loose files', name: 'A', file: 'a' }, { creator: 'Zed', name: 'b', file: 'b' }, { creator: 'Abe', name: 'Z', file: 'z' }, { creator: 'Abe', name: 'a10', file: 'c' }, { creator: 'Abe', name: 'a2', file: 'd' }];
    a.sort(lib.compareItems);
    expect(a.map((x) => x.file)).toEqual(['d', 'c', 'z', 'b', 'a']);
  });
});

describe('rendered thumbnail fallback', () => {
  const files = [{ name: 'a.schem', bytes: 10 }, { name: 'b.schem', bytes: 10 }];
  it('uses thumbs/<id>.png when the build has no image', () => {
    const id = lib.makeId('X/Build/a.schem');
    const r = lib.itemsForFolder({ dir: 'X/Build', files, meta: null, thumbs: new Set([id]) });
    expect(r.items.find((i: { file: string }) => i.file === 'X/Build/a.schem').preview).toBe(`thumbs/${id}.png`);
    expect(r.items.find((i: { file: string }) => i.file === 'X/Build/b.schem').preview).toBeNull();
  });
  it('keeps the real preview image over a rendered one', () => {
    const id = lib.makeId('X/Build/a.schem');
    const r = lib.itemsForFolder({ dir: 'X/Build', files: [files[0], { name: 'cover.png', bytes: 5 }], meta: null, thumbs: new Set([id]) });
    expect(r.items[0].preview).toBe('X/Build/cover.png');
  });
  it('works without a thumbs set', () => {
    expect(lib.itemsForFolder({ dir: '', files: [files[0]], meta: null }).items[0].preview).toBeNull();
  });
});
