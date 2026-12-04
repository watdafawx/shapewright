import { describe, expect, it } from 'vitest';
import { defaultParams } from '../src/gen';
import { normalize } from '../src/gen/params';
import type { Part } from '../src/gen/types';
import { paramsFromJson, paramsToJson, paramsToShareCode } from '../src/io/presets';
import {
  CLIP_PREFIX, MAIN_SEL, afterDelete, applyOrder, countLabel, decodeClipboard, displayName, duplicatePlan, encodeClipboard, isIdentity,
  normalizeShapeName, newPartPlacement, offsetParts, partsOf, pasteCapacity, pruneSelection, rangeSelect, remapAfterOrder, reorderOrder, reshape, selectionAfterHistory, structureKeys, toggleSelection,
} from '../src/ui/outlinerLogic';

const part = (type = 'SPHERE', x = 0): Part => ({ shape: { ...defaultParams(type), size: 4 }, operation: 'UNITE', x, y: 0, z: 0, block: '', repeat: 1, camo: '' });

describe('range selection', () => {
  it('runs main to part in list order, either direction', () => {
    expect(rangeSelect(MAIN_SEL, 1, 4)).toEqual([MAIN_SEL, 0, 1]);
    expect(rangeSelect(2, 0, 4)).toEqual([0, 1, 2]);
    expect(rangeSelect(1, 1, 4)).toEqual([1]);
  });
  it('clamps to the list', () => { expect(rangeSelect(0, 9, 2)).toEqual([0, 1]); });
  it('toggles and prunes', () => {
    expect(toggleSelection([0, 2], 2)).toEqual([0]);
    expect(toggleSelection([0], MAIN_SEL)).toEqual([0, MAIN_SEL]);
    expect(pruneSelection([MAIN_SEL, 0, 3, 5], 4)).toEqual([MAIN_SEL, 0, 3]);
    expect(partsOf([2, MAIN_SEL, 0])).toEqual([0, 2]);
  });
});

describe('reorder', () => {
  it('moves one part to a gap', () => {
    expect(reorderOrder(4, [0], 3)).toEqual([1, 2, 0, 3]);
    expect(reorderOrder(4, [3], 0)).toEqual([3, 0, 1, 2]);
    expect(reorderOrder(4, [1], 4)).toEqual([0, 2, 3, 1]);
  });
  it('moves several keeping their relative order', () => {
    expect(reorderOrder(5, [1, 3], 5)).toEqual([0, 2, 4, 1, 3]);
    expect(reorderOrder(5, [4, 0], 2)).toEqual([1, 0, 4, 2, 3]);
  });
  it('detects no-ops', () => {
    expect(isIdentity(reorderOrder(3, [1], 1))).toBe(true);
    expect(isIdentity(reorderOrder(3, [1], 2))).toBe(true);
    expect(isIdentity(reorderOrder(3, [1], 3))).toBe(false);
  });
  it('applies and remaps', () => {
    const order = reorderOrder(4, [0], 3);
    expect(applyOrder(['a', 'b', 'c', 'd'], order)).toEqual(['b', 'c', 'a', 'd']);
    expect(remapAfterOrder([MAIN_SEL, 0, 3], order)).toEqual([MAIN_SEL, 2, 3]);
  });
});

describe('duplicate, delete, labels', () => {
  it('plans copies right after their sources', () => {
    expect(duplicatePlan([0, 2], 10)).toEqual({ sources: [0, 2], created: [1, 4] });
    expect(duplicatePlan([0, 2, 3], 2)).toEqual({ sources: [0, 2], created: [1, 4] });
    expect(duplicatePlan([1], 0).sources).toEqual([]);
  });
  it('selects near the deleted spot', () => {
    expect(afterDelete([1, 2], 3)).toBe(1);
    expect(afterDelete([2], 2)).toBe(1);
    expect(afterDelete([0], 0)).toBe(MAIN_SEL);
  });
  it('labels counts', () => {
    expect(countLabel('Delete', 1)).toBe('Delete part');
    expect(countLabel('Delete', 3)).toBe('Delete 3 parts');
    expect(countLabel('Hide', 2, 'object')).toBe('Hide 2 objects');
  });
});

describe('names', () => {
  it('normalises', () => {
    expect(normalizeShapeName('  Roof  ')).toBe('Roof');
    expect(normalizeShapeName('   ')).toBeUndefined();
    expect(normalizeShapeName('')).toBeUndefined();
    expect(normalizeShapeName(5)).toBeUndefined();
    expect(normalizeShapeName('a\nb')).toBe('a b');
    expect(normalizeShapeName('x'.repeat(60))).toHaveLength(40);
  });
  it('falls back to the default label', () => {
    expect(displayName(undefined, 0, 'Sphere')).toBe('Main: Sphere');
    expect(displayName(undefined, 2, 'Box')).toBe('2. Box');
    expect(displayName('Tower', 2, 'Box')).toBe('Tower');
  });
  it('normalize keeps a clean name and drops an empty one, on main and parts', () => {
    const p = defaultParams('BOX');
    p.name = '  Walls ';
    p.parts = [{ ...part(), shape: { ...part().shape, name: ' ' } }, { ...part(), shape: { ...part().shape, name: 'Dome' } }];
    const n = normalize(p);
    expect(n.name).toBe('Walls');
    expect('name' in n.parts[0].shape).toBe(false);
    expect(n.parts[1].shape.name).toBe('Dome');
    expect('name' in normalize(defaultParams('BOX'))).toBe(false);
  });
  it('round-trips through presets and share codes; absent name adds no key', () => {
    const p = defaultParams('BOX');
    p.name = 'Keep';
    p.parts = [{ ...part(), shape: { ...part().shape, name: 'Dome' } }];
    for (const text of [paramsToJson(p), paramsToShareCode(p)]) {
      const back = paramsFromJson(text);
      expect(back.name).toBe('Keep');
      expect(back.parts[0].shape.name).toBe('Dome');
    }
    expect(JSON.parse(paramsToJson(defaultParams('BOX'))).shape).not.toHaveProperty('name');
  });
});

describe('clipboard', () => {
  it('round-trips parts', () => {
    const parts = [part('SPHERE', 3), part('BOX', -2)];
    const text = encodeClipboard(parts);
    expect(text.startsWith(CLIP_PREFIX)).toBe(true);
    const back = decodeClipboard(text)!;
    expect(back).toHaveLength(2);
    expect(back[0].x).toBe(3);
    expect(back[1].shape.type).toBe('BOX');
  });
  it('rejects foreign or damaged text', () => {
    expect(decodeClipboard('hello')).toBeNull();
    expect(decodeClipboard(null)).toBeNull();
    expect(decodeClipboard(`${CLIP_PREFIX}not json`)).toBeNull();
    expect(decodeClipboard(`${CLIP_PREFIX}[]`)).toBeNull();
    expect(decodeClipboard(`${CLIP_PREFIX}[{"shape":{"type":"NOPE"}}]`)).toBeNull();
  });
  it('clamps paste to the 16-part limit', () => {
    expect(pasteCapacity(14, 5)).toBe(2);
    expect(pasteCapacity(16, 1)).toBe(0);
    expect(pasteCapacity(0, 3)).toBe(3);
    expect(decodeClipboard(encodeClipboard(Array.from({ length: 20 }, () => part())))).toHaveLength(16);
  });
  it('offsets copies without touching the originals', () => {
    const src = [part('SPHERE', 5)];
    const moved = offsetParts(src, 2);
    expect([moved[0].x, moved[0].y, moved[0].z]).toEqual([7, 2, 2]);
    expect(src[0].x).toBe(5);
    expect(moved[0].shape).not.toBe(src[0].shape);
  });
});

describe('reshape (shape picker policy)', () => {
  it('keeps name, mods, mirror, hidden and size when a part changes shape', () => {
    const old = { ...defaultParams('SPHERE'), size: 9, name: 'Dome', hidden: true, mirror: { x: 0 }, mods: [{ type: 'NOISE' }] } as never;
    const next = reshape(old, 'BOX', false);
    expect(next.type).toBe('BOX');
    expect(next.size).toBe(9);
    expect(next.name).toBe('Dome');
    expect(next.hidden).toBe(true);
    expect(next.mirror).toEqual({ x: 0 });
    expect(next.mods).toEqual([{ type: 'NOISE' }]);
    expect(next.parts).toEqual([]);
  });
  it('main keeps its parts and centre block; fixed-size types reset the size', () => {
    const main = { ...defaultParams('SPHERE'), size: 9, centerBlock: 'minecraft:gold_block' };
    main.parts = [part()];
    const next = reshape(main, 'BOX', true);
    expect(next.parts).toBe(main.parts);
    expect(next.centerBlock).toBe('minecraft:gold_block');
    expect(reshape(main, 'TEXT', true).size).toBe(defaultParams('TEXT').size);
  });
});

describe('new part placement', () => {
  it('sits beside the main shape along +X, clear of it', () => {
    const { size, x } = newPartPlacement(12);
    expect(size).toBe(6);
    expect(x).toBe(9);
    expect(x - size / 2).toBeGreaterThanOrEqual(12 / 2);
  });
  it('clamps tiny and huge mains', () => {
    expect(newPartPlacement(1).size).toBe(2);
    expect(newPartPlacement(5000).x).toBe(512);
  });
});

describe('selection across undo / redo', () => {
  const keys = (...t: string[]) => structureKeys(t.map((x) => part(x)));
  it('structureKeys uses type and name', () => {
    const p = part('BOX'); p.shape.name = 'Wall';
    expect(structureKeys([p])).toEqual(['BOX|Wall']);
  });
  it('keeps the selection when the list did not change structurally', () => {
    const k = keys('SPHERE', 'BOX');
    expect(selectionAfterHistory([MAIN_SEL, 1], 1, k, k)).toEqual({ sel: [MAIN_SEL, 1], primary: 1 });
  });
  it('drops ids that now point at a different object (undo of a reorder)', () => {
    expect(selectionAfterHistory([0], 0, keys('SPHERE', 'BOX'), keys('BOX', 'SPHERE'))).toEqual({ sel: [MAIN_SEL], primary: MAIN_SEL });
  });
  it('drops ids that vanished (undo of a duplicate) and keeps the others', () => {
    expect(selectionAfterHistory([MAIN_SEL, 0, 2], 2, keys('BOX', 'BOX', 'BOX'), keys('BOX', 'BOX'))).toEqual({ sel: [MAIN_SEL, 0], primary: 0 });
    expect(selectionAfterHistory([2], 2, keys('BOX', 'BOX', 'BOX'), keys('BOX', 'BOX'))).toEqual({ sel: [MAIN_SEL], primary: MAIN_SEL });
  });
  it('keeps main selected and nothing-selected stays valid', () => {
    expect(selectionAfterHistory([MAIN_SEL], MAIN_SEL, keys('BOX'), keys('BOX', 'SPHERE'))).toEqual({ sel: [MAIN_SEL], primary: MAIN_SEL });
  });
});
