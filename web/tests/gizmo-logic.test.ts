import { describe, expect, it } from 'vitest';
import { defaultParams } from '../src/gen';
import type { Part } from '../src/gen/types';
import { LatestWins, MAIN_SEL, dragReadout, geometrySignature, inBox, isTypingTarget, modeBlockReason, overlayItems } from '../src/ui/gizmoLogic';
import { Store, defaultProject } from '../src/ui/store';

const part = (op: Part['operation'], hidden = false): Part => ({
  shape: { ...defaultParams('BOX'), size: 2, hidden }, operation: op, x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '',
});
const box = { lo: [0, 0, 0], hi: [3, 3, 3] };

describe('modeBlockReason', () => {
  it('blocks scale on shapes without a size', () => {
    for (const type of ['SCULPT', 'SCHEMATIC', 'TEXT']) expect(modeBlockReason('scale', { type }, false, 1)).toBeTruthy();
    expect(modeBlockReason('scale', { type: 'BOX' }, false, 1)).toBeNull();
  });
  it('blocks move on the solo main shape only', () => {
    expect(modeBlockReason('move', { type: 'BOX' }, true, 0)).toBeTruthy();
    expect(modeBlockReason('move', { type: 'BOX' }, true, 2)).toBeNull();
    expect(modeBlockReason('move', { type: 'BOX' }, false, 0)).toBeNull();
    expect(modeBlockReason('rotate', { type: 'SCULPT' }, true, 0)).toBeNull();
  });
});

describe('geometrySignature', () => {
  it('ignores block names and camo, sees geometry', () => {
    const p = defaultParams('SPHERE');
    p.parts = [part('UNITE')];
    const a = geometrySignature(p);
    p.parts[0].block = 'minecraft:stone';
    p.parts[0].camo = 'minecraft:dirt';
    p.centerBlock = 'minecraft:glass';
    expect(geometrySignature(p)).toBe(a);
    p.parts[0].x = 3;
    expect(geometrySignature(p)).not.toBe(a);
  });
  it('is unchanged by palette and name edits in the store', () => {
    const s = new Store(defaultProject());
    const a = geometrySignature(s.state.params);
    s.update((pr) => { pr.name = 'Other'; pr.palette.entries[0].weight += 1; pr.seed = 7; });
    expect(geometrySignature(s.state.params)).toBe(a);
  });
});

describe('isTypingTarget', () => {
  it('is true for inputs only', () => {
    expect(isTypingTarget({ tagName: 'INPUT' } as unknown as EventTarget)).toBe(true);
    expect(isTypingTarget({ tagName: 'TEXTAREA' } as unknown as EventTarget)).toBe(true);
    expect(isTypingTarget({ tagName: 'SELECT' } as unknown as EventTarget)).toBe(true);
    expect(isTypingTarget({ tagName: 'DIV', isContentEditable: true } as unknown as EventTarget)).toBe(true);
    expect(isTypingTarget({ tagName: 'BUTTON' } as unknown as EventTarget)).toBe(false);
    expect(isTypingTarget({ tagName: 'DIV', isContentEditable: false } as unknown as EventTarget)).toBe(false);
    expect(isTypingTarget(null)).toBe(false);
  });
});

describe('overlayItems', () => {
  const params = () => { const p = defaultParams('SPHERE'); p.parts = [part('UNITE'), part('SUBTRACT'), part('INTERSECT'), part('SUBTRACT', true)]; return p; };
  const boxes = [box, box, box, box, box];
  it('ghosts visible cutters even when unselected, never hidden ones', () => {
    const items = overlayItems(params(), boxes, -1);
    expect(items.filter((i) => i.ghost).map((i) => i.index)).toEqual([1, 2]);
    expect(items.some((i) => !i.ghost)).toBe(false);
  });
  it('outlines the selected part and the main shape', () => {
    const p = params();
    expect(overlayItems(p, boxes, 0).filter((i) => !i.ghost).map((i) => i.index)).toEqual([0]);
    expect(overlayItems(p, boxes, MAIN_SEL).filter((i) => !i.ghost).map((i) => i.index)).toEqual([MAIN_SEL]);
    // a selected cutter has both its ghost (bright) and an outline
    const c = overlayItems(p, boxes, 1).filter((i) => i.index === 1);
    expect(c).toHaveLength(2);
    expect(c.find((i) => i.ghost)?.selected).toBe(true);
  });
  it('a hidden main shape has no outline of its own but keeps visible parts overlays', () => {
    const p = params();
    p.hidden = true;
    expect(overlayItems(p, boxes, MAIN_SEL).some((i) => i.index === MAIN_SEL)).toBe(false);
    expect(overlayItems(p, boxes, -1).filter((i) => i.ghost).map((i) => i.index)).toEqual([1, 2]);
    expect(overlayItems(p, boxes, 0).filter((i) => !i.ghost).map((i) => i.index)).toEqual([0]);
  });
  it('shows nothing for missing boxes', () => {
    expect(overlayItems(params(), [null, null, null, null, null], 1)).toEqual([]);
  });
});

describe('inBox and readout', () => {
  it('inBox is inclusive', () => {
    expect(inBox(box, 3, 0, 3)).toBe(true);
    expect(inBox(box, 4, 0, 0)).toBe(false);
  });
  it('formats the drag readout', () => {
    expect(dragReadout('move', 0, 4)).toBe('+4 X');
    expect(dragReadout('move', 2, -3)).toBe('-3 Z');
    expect(dragReadout('rotate', 1, 30)).toContain('+30°');
    expect(dragReadout('scale', 0, 18)).toContain('Size 18');
  });
});

describe('LatestWins', () => {
  it('runs one at a time and once more for any number of requests meanwhile', async () => {
    let running = 0, maxRunning = 0, runs = 0;
    let release: () => void = () => {};
    const lw = new LatestWins(async () => {
      runs++; running++; maxRunning = Math.max(maxRunning, running);
      await new Promise<void>((r) => { release = r; });
      running--;
    });
    lw.request(); lw.request(); lw.request(); lw.request();
    expect(runs).toBe(1);
    release();
    await new Promise((r) => setTimeout(r, 0));
    expect(runs).toBe(2);
    release();
    await new Promise((r) => setTimeout(r, 0));
    expect(runs).toBe(2);
    expect(maxRunning).toBe(1);
  });
});

describe('Store.cancelDrag', () => {
  it('restores the project and leaves no undo entry', () => {
    const s = new Store(defaultProject());
    s.update((p) => { p.params.size = 20; });
    const undoBefore = s.canUndo;
    const sizeBefore = s.state.params.size;
    s.setDragging(true);
    s.update((p) => { p.params.size = 30; }, { key: 'k' });
    s.update((p) => { p.params.size = 40; }, { key: 'k' });
    expect(s.cancelDrag()).toBe(true);
    expect(s.state.params.size).toBe(sizeBefore);
    expect(s.dragging).toBe(false);
    expect(s.canUndo).toBe(undoBefore);
    s.undo();
    expect(s.state.params.size).not.toBe(sizeBefore); // the next undo reverts the earlier edit, not the cancelled drag
    expect(s.state.params.size).not.toBe(30);
  });
  it('is a no-op outside a drag, and a normal drag still coalesces to one undo step', () => {
    const s = new Store(defaultProject());
    expect(s.cancelDrag()).toBe(false);
    const size = s.state.params.size;
    s.setDragging(true);
    for (let i = 1; i <= 5; i++) s.update((p) => { p.params.size = size + i; }, { key: 'drag' });
    s.setDragging(false);
    s.undo();
    expect(s.state.params.size).toBe(size);
  });
});
