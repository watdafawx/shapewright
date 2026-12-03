import { describe, expect, it } from 'vitest';
import { DocHistory } from '../src/ui/history.js';
import { makeGrid } from './tools-util.js';

const g = (n: number) => makeGrid([n, 1, 1], () => 'minecraft:stone');

describe('DocHistory', () => {
  it('starts empty', () => {
    const h = new DocHistory();
    expect(h.grid).toBeNull();
    expect(h.canUndo).toBe(false);
    expect(h.undo()).toBeNull();
  });

  it('push / undo / redo walk the document', () => {
    const h = new DocHistory();
    h.reset({ grid: g(1), label: 'Open' });
    h.push({ grid: g(2), label: 'Rotate' });
    h.push({ grid: g(3), label: 'Flip' });
    expect(h.grid!.size[0]).toBe(3);
    expect(h.undoLabel).toBe('Flip');
    expect(h.undo()!.grid.size[0]).toBe(2);
    expect(h.redoLabel).toBe('Flip');
    expect(h.undo()!.grid.size[0]).toBe(1);
    expect(h.canUndo).toBe(false);
    expect(h.redo()!.grid.size[0]).toBe(2);
    expect(h.redo()!.grid.size[0]).toBe(3);
    expect(h.canRedo).toBe(false);
  });

  it('a new push clears the redo stack', () => {
    const h = new DocHistory();
    h.reset({ grid: g(1), label: 'Open' });
    h.push({ grid: g(2), label: 'a' });
    h.undo();
    h.push({ grid: g(5), label: 'b' });
    expect(h.canRedo).toBe(false);
    expect(h.grid!.size[0]).toBe(5);
  });

  it('reset clears the history', () => {
    const h = new DocHistory();
    h.reset({ grid: g(1), label: 'Open' });
    h.push({ grid: g(2), label: 'a' });
    h.reset({ grid: g(9), label: 'Open' });
    expect(h.canUndo).toBe(false);
    expect(h.grid!.size[0]).toBe(9);
  });

  it('keeps at most maxSteps undo steps', () => {
    const h = new DocHistory({ maxSteps: 3 });
    h.reset({ grid: g(1), label: 'Open' });
    for (let i = 2; i <= 10; i++) h.push({ grid: g(i), label: `s${i}` });
    expect(h.steps).toBe(3);
    let n = 0;
    while (h.undo()) n++;
    expect(n).toBe(3);
    expect(h.grid!.size[0]).toBe(7);
  });

  it('drops the oldest steps when the voxel budget is exceeded, never the current document', () => {
    const h = new DocHistory({ maxVoxels: 25 });
    h.reset({ grid: g(10), label: 'Open' });
    h.push({ grid: g(10), label: 'a' });
    h.push({ grid: g(10), label: 'b' });
    expect(h.memory).toBeLessThanOrEqual(25);
    expect(h.steps).toBe(1);
    h.push({ grid: g(40), label: 'huge' });
    expect(h.grid!.size[0]).toBe(40);
    expect(h.steps).toBe(0);
  });

  it('notifies subscribers', () => {
    const h = new DocHistory();
    let n = 0;
    const off = h.subscribe(() => n++);
    h.reset({ grid: g(1), label: 'Open' });
    h.push({ grid: g(2), label: 'a' });
    h.undo();
    off();
    h.redo();
    expect(n).toBe(3);
  });
});
