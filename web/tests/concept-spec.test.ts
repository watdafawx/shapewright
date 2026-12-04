import { describe, expect, it } from 'vitest';
import { buildConcept } from '../src/concept/build';
import { catalogText, commonKeys, shapeLines } from '../src/concept/catalog';
import { issueText, parseConcept } from '../src/concept/spec';
import { specs } from '../src/gen/params';

const PAL = { entries: [{ block: 'minecraft:stone_bricks', weight: 3 }, { block: 'minecraft:andesite', weight: 1 }], pattern: 'RANDOM' };

const station = {
  name: 'Ring station',
  note: 'a ring with a central tower',
  shape: {
    type: 'TORUS', size: 24, values: {},
    parts: [
      { shape: { type: 'CYLINDER', size: 5 }, operation: 'UNITE', x: 0, y: 0, z: 0, block: 'minecraft:light_gray_concrete' },
      { shape: { type: 'CONE', size: 3 }, x: 0, y: 6, z: 0 },
    ],
  },
  palette: PAL,
  post: [{ op: 'lights', block: 'minecraft:sea_lantern', spacing: 4 }],
};

describe('catalog', () => {
  it('lists every shape the model may pick, with its own parameters only', () => {
    const lines = shapeLines();
    expect(lines.length).toBe(specs.length - 1); // SCHEMATIC hidden
    expect(lines.some((l) => l.startsWith('TORUS '))).toBe(true);
    expect(lines.some((l) => l.startsWith('SCHEMATIC'))).toBe(false);
    const common = commonKeys();
    expect(common.has('twist')).toBe(true);
    expect(common.has('teeth')).toBe(false);
    // shared parameters appear once in the modifier section, not on every line
    expect(lines.every((l) => !l.includes(' twist['))).toBe(true);
    expect(catalogText()).toContain('MODIFIERS');
  });
  it('stays small enough to cache in a prompt', () => {
    expect(catalogText().length).toBeLessThan(24000);
  });
});

describe('parseConcept', () => {
  it('accepts a good spec as object, JSON text and fenced JSON', () => {
    const a = parseConcept(station);
    expect(a.issues.filter((i) => i.fatal)).toEqual([]);
    expect(a.spec?.shape.type).toBe('TORUS');
    expect(a.spec?.shape.parts).toHaveLength(2);
    const b = parseConcept(JSON.stringify(station));
    const c = parseConcept('Here you go:\n```json\n' + JSON.stringify(station) + '\n```\nEnjoy');
    expect(b.spec?.name).toBe('Ring station');
    expect(c.spec?.name).toBe('Ring station');
  });

  it('fixes what it can and reports it', () => {
    const r = parseConcept({ shape: { type: 'sphere', size: 9999, values: { nope: 1, twist: 'x' } }, palette: PAL });
    expect(r.spec?.shape.type).toBe('SPHERE');
    expect(r.spec?.shape.size).toBe(256);
    const text = issueText(r.issues);
    expect(text).toContain('clamped');
    expect(text).toContain('no parameter "nope"');
    expect(r.issues.every((i) => !i.fatal)).toBe(true);
  });

  it('maps option names to indexes and clamps numbers', () => {
    const r = parseConcept({ shape: { type: 'GEAR', size: 10, values: { align: 'center', teeth: 9999 } }, palette: PAL });
    expect(r.spec?.shape.values.align).toBe(1);
    expect(r.spec?.shape.values.teeth).toBe(128);
  });

  it('refuses what it cannot build', () => {
    expect(parseConcept('not json').spec).toBeNull();
    expect(parseConcept({ shape: { type: 'DRAGON' }, palette: PAL }).issues[0].fatal).toBe(true);
    expect(parseConcept({ shape: { type: 'BOX' }, palette: { entries: [] } }).spec).toBeNull();
    expect(parseConcept({ shape: { type: 'SCHEMATIC' }, palette: PAL }).spec).toBeNull();
    expect(parseConcept({ palette: PAL }).spec).toBeNull();
  });

  it('checks block ids when it is given a registry', () => {
    const isBlock = (id: string) => id === 'minecraft:stone';
    const r = parseConcept({ shape: { type: 'BOX' }, palette: { entries: [{ block: 'minecraft:stone' }, { block: 'minecraft:made_up' }] } }, { isBlock });
    expect(r.spec?.palette.entries).toHaveLength(1);
    expect(issueText(r.issues)).toContain('made_up');
    expect(parseConcept({ shape: { type: 'BOX' }, palette: { entries: [{ block: 'minecraft:made_up' }] } }, { isBlock }).spec).toBeNull();
  });

  it('adds the namespace and accepts bare block names', () => {
    const r = parseConcept({ shape: { type: 'BOX' }, palette: { entries: ['stone', { block: 'Oak_Planks', weight: 2 }] } });
    expect(r.spec?.palette.entries.map((e) => e.block)).toEqual(['minecraft:stone', 'minecraft:oak_planks']);
  });

  it('limits parts and detail passes and drops bad ones', () => {
    const parts = Array.from({ length: 20 }, (_, i) => ({ shape: { type: 'BOX', size: 2 }, x: i }));
    const post = [{ op: 'explode' }, { op: 'scatter', from: 'minecraft:stone' }, ...Array.from({ length: 12 }, () => ({ op: 'trimEdges', trim: 'minecraft:gold_block' }))];
    const r = parseConcept({ shape: { type: 'BOX', parts }, palette: PAL, post });
    expect(r.spec?.shape.parts).toHaveLength(16);
    expect(r.spec?.post.length).toBeLessThanOrEqual(8);
    expect(issueText(r.issues)).toContain('unknown detail pass');
  });

  it('does not let a part carry parts', () => {
    const r = parseConcept({ shape: { type: 'BOX', parts: [{ shape: { type: 'BOX', parts: [{ shape: { type: 'BOX' } }] } }] }, palette: PAL });
    expect(r.spec?.shape.parts[0].shape.parts).toHaveLength(0);
    expect(issueText(r.issues)).toContain('cannot have parts');
  });
});

describe('buildConcept', () => {
  it('builds the station spec: blocks come from the palette and part blocks, lights are placed', () => {
    const { spec } = parseConcept(station);
    const { grid, postCounts } = buildConcept(spec!);
    expect(grid.voxels.length).toBeGreaterThan(0);
    expect(grid.palette).toContain('minecraft:sea_lantern');
    expect(grid.palette).toContain('minecraft:light_gray_concrete');
    expect(postCounts[0]).toBeGreaterThan(0);
  });

  it('is deterministic', () => {
    const { spec } = parseConcept({ ...station, seed: 4, post: [{ op: 'scatter', from: 'minecraft:stone_bricks', to: ['minecraft:mossy_stone_bricks'], chance: 0.3 }] });
    const a = buildConcept(spec!).grid;
    const b = buildConcept(spec!).grid;
    expect(Array.from(a.voxels)).toEqual(Array.from(b.voxels));
    expect(a.palette).toEqual(b.palette);
    expect(a.palette).toContain('minecraft:mossy_stone_bricks');
  });

  it('builds every shape in the catalog with default parameters', () => {
    for (const s of specs) {
      if (s.name === 'SCHEMATIC') continue;
      const r = parseConcept({ shape: { type: s.name, size: Math.min(s.defaultSize, 12), ...(s.name === 'TEXT' ? { schematic: 'HI' } : {}), ...(s.name === 'EQUATION' ? { schematic: 'y = x' } : {}) }, palette: PAL });
      expect(r.spec, s.name).not.toBeNull();
      expect(() => buildConcept(r.spec!), s.name).not.toThrow();
    }
  });
});
