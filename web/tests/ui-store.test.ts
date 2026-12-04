import { beforeEach, describe, expect, it } from 'vitest';
import { defaultParams } from '../src/gen';
import { materialsCsv, materialsJson, mergeCounts, stacks } from '../src/ui/outputs';
import { Store, decodeShare, defaultProject, deserialize, encodeShare, parseAnyText, serialize } from '../src/ui/store';
import { paramsToShareCode } from '../src/io';

// minimal localStorage for node
const mem = new Map<string, string>();
(globalThis as unknown as { localStorage: Storage }).localStorage = {
  getItem: (k: string) => mem.get(k) ?? null,
  setItem: (k: string, v: string) => { mem.set(k, String(v)); },
  removeItem: (k: string) => { mem.delete(k); },
  clear: () => mem.clear(),
  key: () => null,
  get length() { return mem.size; },
} as Storage;

beforeEach(() => mem.clear());

describe('project serialization', () => {
  it('round-trips', () => {
    const p = defaultProject();
    p.name = 'Tower';
    p.seed = 42;
    p.params = { ...p.params, size: 9 };
    const back = deserialize(serialize(p));
    expect(back.name).toBe('Tower');
    expect(back.seed).toBe(42);
    expect(back.params.size).toBe(9);
    expect(back.palette.entries.length).toBe(p.palette.entries.length);
  });

  it('share code round-trips and is url safe', () => {
    const p = defaultProject();
    const code = encodeShare(p);
    expect(code.startsWith('P1.')).toBe(true);
    expect(code).toMatch(/^[A-Za-z0-9_.-]+$/);
    expect(serialize(decodeShare(code))).toBe(serialize(p));
  });

  it('rejects junk', () => {
    expect(() => decodeShare('nope')).toThrow();
    expect(() => deserialize('{}')).toThrow();
  });
});

describe('parseAnyText', () => {
  it('reads a #p= link', () => {
    const p = defaultProject();
    p.name = 'Linked';
    const out = parseAnyText(`https://x.test/app/#p=${encodeShare(p)}`, defaultProject());
    expect(out.name).toBe('Linked');
  });
  it('reads an EBS1 shape code and keeps the palette', () => {
    const base = defaultProject();
    const shape = { ...defaultParams('CONE'), size: 7 };
    const out = parseAnyText(paramsToShareCode(shape), base);
    expect(out.params.type).toBe('CONE');
    expect(out.params.size).toBe(7);
    expect(out.palette.entries.map((e) => e.block)).toEqual(base.palette.entries.map((e) => e.block));
  });
});

describe('Store', () => {
  it('undo / redo', () => {
    const s = new Store(defaultProject());
    const size0 = s.state.params.size;
    s.update((p) => { p.params.size = 20; });
    expect(s.state.params.size).toBe(20);
    expect(s.canUndo).toBe(true);
    s.undo();
    expect(s.state.params.size).toBe(size0);
    expect(s.canRedo).toBe(true);
    s.redo();
    expect(s.state.params.size).toBe(20);
  });

  it('coalesces keyed updates into one undo step', () => {
    const s = new Store(defaultProject());
    const size0 = s.state.params.size;
    for (let v = 13; v < 25; v++) s.update((p) => { p.params.size = v; }, { key: 'size' });
    expect(s.state.params.size).toBe(24);
    s.undo();
    expect(s.state.params.size).toBe(size0);
    expect(s.canUndo).toBe(false);
  });

  it('different keys do not coalesce', () => {
    const s = new Store(defaultProject());
    s.update((p) => { p.params.size = 20; }, { key: 'a' });
    s.update((p) => { p.seed = 5; }, { key: 'b' });
    s.undo();
    expect(s.state.seed).toBe(0);
    expect(s.state.params.size).toBe(20);
  });

  it('a new edit clears redo; no-op edits are not recorded', () => {
    const s = new Store(defaultProject());
    s.update((p) => { p.params.size = 20; });
    s.undo();
    s.update((p) => { p.params.size = 30; });
    expect(s.canRedo).toBe(false);
    const before = s.canUndo;
    s.update(() => { /* nothing */ });
    expect(s.canUndo).toBe(before);
  });

  it('clamps through normalize', () => {
    const s = new Store(defaultProject());
    s.update((p) => { p.params.size = 99999; });
    expect(s.state.params.size).toBeLessThan(99999);
  });

  it('emits settle when a drag ends', () => {
    const s = new Store(defaultProject());
    const kinds: string[] = [];
    s.subscribe((k) => kinds.push(k));
    s.setDragging(true);
    s.update((p) => { p.params.size = 14; }, { key: 'size' });
    s.setDragging(false);
    expect(kinds).toEqual(['edit', 'settle']);
  });

  it('autosaves and restores', () => {
    const s = new Store(defaultProject());
    s.update((p) => { p.name = 'Saved'; });
    s.saveNow();
    expect(Store.restore()?.name).toBe('Saved');
  });

  it('named presets: save, list, load, rename, delete', () => {
    const s = new Store(defaultProject());
    s.update((p) => { p.params.size = 17; });
    const e = s.savePreset('  My shape ');
    expect(e.name).toBe('My shape');
    expect(Store.listPresets().length).toBe(1);
    s.update((p) => { p.params.size = 5; });
    expect(s.loadPreset(e.id)).toBe(true);
    expect(s.state.params.size).toBe(17);
    Store.renamePreset(e.id, 'Renamed');
    expect(Store.listPresets()[0].name).toBe('Renamed');
    // same name overwrites instead of duplicating
    s.savePreset('Renamed');
    expect(Store.listPresets().length).toBe(1);
    Store.deletePreset(e.id);
    expect(Store.listPresets().length).toBe(0);
    expect(s.loadPreset('missing')).toBe(false);
  });
});

describe('materials helpers', () => {
  it('stacks', () => {
    expect(stacks(0)).toBe('0');
    expect(stacks(63)).toBe('63');
    expect(stacks(64)).toBe('1 × 64');
    expect(stacks(130)).toBe('2 × 64 + 2');
  });
  it('merges states of one block and sorts by count', () => {
    const rows = mergeCounts([['minecraft:oak_stairs[facing=north]', 3], ['minecraft:oak_stairs[facing=south]', 4], ['minecraft:stone', 10]]);
    expect(rows).toEqual([['minecraft:stone', 10], ['minecraft:oak_stairs', 7]]);
  });
  it('csv and json', () => {
    const rows: [string, number][] = [['minecraft:stone', 130]];
    expect(materialsCsv(rows).split('\n')[1]).toMatch(/^minecraft:stone,".*",130,2,2$/);
    const j = JSON.parse(materialsJson(rows));
    expect(j.total).toBe(130);
    expect(j.blocks[0]).toMatchObject({ block: 'minecraft:stone', count: 130, stacks: 2, remainder: 2 });
  });
});

describe('undo labels and history list', () => {
  const edit = (s: Store, size: number, label?: string, key?: string): void => s.update((p) => { p.params = { ...p.params, size }; }, { key, label });

  it('keeps a label per undo step and reports it for undo and redo', () => {
    const s = new Store(defaultProject());
    expect(s.undoLabel).toBeNull();
    edit(s, 5, 'Resize');
    edit(s, 6, 'Bigger');
    expect(s.undoLabel).toBe('Bigger');
    s.undo();
    expect(s.undoLabel).toBe('Resize');
    expect(s.redoLabel).toBe('Bigger');
    s.redo();
    expect(s.undoLabel).toBe('Bigger');
    expect(s.redoLabel).toBeNull();
  });

  it('defaults the label to Edit and keeps coalescing', () => {
    const s = new Store(defaultProject());
    edit(s, 5, undefined, 'zzz'); edit(s, 6, undefined, 'zzz'); edit(s, 7, undefined, 'zzz');
    expect(s.undoLabels()).toEqual(['Edit']);
    s.undo();
    expect(s.state.params.size).toBe(defaultProject().params.size);
  });

  it('a coalesced step takes the newest label', () => {
    const s = new Store(defaultProject());
    edit(s, 5, 'Size', 'k'); edit(s, 6, 'Size 6', 'k');
    expect(s.undoLabels()).toEqual(['Size 6']);
  });

  it('lists labels newest first and jumps with undoSteps / redoSteps', () => {
    const s = new Store(defaultProject());
    ['a', 'b', 'c', 'd'].forEach((l, i) => edit(s, 5 + i, l));
    expect(s.undoLabels()).toEqual(['d', 'c', 'b', 'a']);
    expect(s.undoLabels(2)).toEqual(['d', 'c']);
    expect(s.undoSteps(3)).toBe(3);
    expect(s.state.params.size).toBe(5);
    expect(s.redoLabels()).toEqual(['b', 'c', 'd']);
    expect(s.redoSteps(2)).toBe(2);
    expect(s.state.params.size).toBe(7);
    expect(s.undoSteps(99)).toBe(3);
  });

  it('load gets a label and is undoable', () => {
    const s = new Store(defaultProject());
    const next = defaultProject(); next.name = 'Other';
    s.load(next, true, 'Import tower');
    expect(s.undoLabel).toBe('Import tower');
    s.undo();
    expect(s.state.name).toBe('Untitled');
  });
});

describe('transactions', () => {
  const edit = (s: Store, size: number): void => s.update((p) => { p.params = { ...p.params, size }; });

  it('folds many updates into one labelled undo step', () => {
    const s = new Store(defaultProject());
    s.beginTransaction('Move Part 1');
    edit(s, 5); edit(s, 6); edit(s, 7);
    expect(s.canUndo).toBe(false);
    expect(s.commitTransaction()).toBe(true);
    expect(s.undoLabels()).toEqual(['Move Part 1']);
    s.undo();
    expect(s.state.params.size).toBe(defaultProject().params.size);
  });

  it('does not wall-clock split a long transaction', () => {
    const s = new Store(defaultProject());
    s.beginTransaction('Drag');
    edit(s, 15);
    const realNow = Date.now;
    Date.now = () => realNow() + 5000;
    try { edit(s, 16); } finally { Date.now = realNow; }
    s.commitTransaction();
    expect(s.undoLabels()).toEqual(['Drag']);
  });

  it('cancel restores the start and leaves no undo entry', () => {
    const s = new Store(defaultProject());
    s.beginTransaction('Extrude');
    edit(s, 5); edit(s, 9);
    expect(s.cancelTransaction()).toBe(true);
    expect(s.state.params.size).toBe(defaultProject().params.size);
    expect(s.canUndo).toBe(false);
    expect(s.inTransaction).toBe(false);
  });

  it('an unchanged transaction adds no step; commit without begin is a no-op', () => {
    const s = new Store(defaultProject());
    expect(s.commitTransaction()).toBe(false);
    s.beginTransaction('Nothing');
    expect(s.commitTransaction()).toBe(false);
    expect(s.canUndo).toBe(false);
  });

  it('undo while a transaction is open commits it first', () => {
    const s = new Store(defaultProject());
    s.beginTransaction('Move');
    edit(s, 5);
    s.undo();
    expect(s.state.params.size).toBe(defaultProject().params.size);
    expect(s.redoLabel).toBe('Move');
  });

  it('plain updates and setDragging behave as before outside a transaction', () => {
    const s = new Store(defaultProject());
    const kinds: string[] = [];
    s.subscribe((k) => kinds.push(k));
    s.setDragging(true); edit(s, 5); s.setDragging(false);
    expect(kinds).toEqual(['edit', 'settle']);
    expect(s.undoLabels()).toEqual(['Edit']);
  });
});

import { keyLabel } from '../src/ui/store';
describe('keyLabel', () => {
  it('turns update keys into readable undo labels', () => {
    expect(keyLabel('part1:gizmo:moveX')).toBe('Move part 2 X');
    expect(keyLabel('main:gizmo:rotateY')).toBe('Rotate main Y');
    expect(keyLabel('size')).toBe('Change size');
    expect(keyLabel('v:radius')).toBe('Change radius');
    expect(keyLabel('sculpt-2:extrude3')).toBe('Sculpt extrude');
    expect(keyLabel('part0:shape:v:height')).toBe('Change height of part 1');
    expect(keyLabel('name')).toBe('Rename project');
    expect(keyLabel(undefined)).toBeUndefined();
    expect(keyLabel('zzz')).toBeUndefined();
  });
});

describe('keyLabel groups', () => {
  it('names group gizmo moves, nudges and edits', () => {
    expect(keyLabel('group2:gizmo:moveX')).toBe('Move group 3 X');
    expect(keyLabel('group0:nudge1')).toBe('Nudge group 1');
    expect(keyLabel('group1:op')).toBe('Edit group 2');
  });
});
