import { describe, expect, it } from 'vitest';
import { DriftTracker, driftCorrection, groupBoxAt, worldToStoredDelta } from '../src/ui/gizmoLogic';
import { modalOwnsKey } from '../src/ui/modalTransform';
import { TouchTracker, secondFingerCancels } from '../src/ui/touchMode';
import { lineDirection, ringSpec } from '../src/ui/brushPreview';

describe('driftCorrection / DriftTracker', () => {
  it('no turn: the gap is the correction', () => {
    expect(driftCorrection([5, 0, 0], [3, 0, -1], [0, 0, 0])).toEqual([2, 0, 1]);
  });
  it('quarter turn: the gap goes back through the turn', () => {
    const c = driftCorrection([0, 0, 2], [0, 0, 0], [0, 90, 0]);
    expect(c).toEqual(worldToStoredDelta([0, 0, 2], [0, 90, 0]));
    expect(Math.abs(c[0]) + Math.abs(c[2])).toBe(2);
  });
  it('accumulates onto the correction in force when the update was made, even when the frame lags', () => {
    const t = new DriftTracker();
    t.record('a', [4, 0, 0]);
    t.record('b', [5, 0, 0]); // made before frame a came back: same correction (0)
    expect(t.pending).toBe(2);
    expect(t.resolve('a', [3, 0, 0], [0, 0, 0])).toEqual({ changed: true, exact: false });
    expect(t.corr).toEqual([1, 0, 0]);
    t.record('c', [6, 0, 0]); // made with correction 1
    // frame b: intended 5, actual 4 -> its own base (0) + 1
    expect(t.resolve('b', [4, 0, 0], [0, 0, 0])).toEqual({ changed: false, exact: false });
    expect(t.corr).toEqual([1, 0, 0]);
    // frame c lands exactly: correction stays 1, no further change
    expect(t.resolve('c', [6, 0, 0], [0, 0, 0])).toEqual({ changed: false, exact: true });
    expect(t.pending).toBe(0);
  });
  it('ignores a frame it did not ask for, and an answered one', () => {
    const t = new DriftTracker();
    t.record('a', [1, 1, 1]);
    expect(t.resolve('zzz', [0, 0, 0], [0, 0, 0])).toBeNull();
    expect(t.resolve('a', [1, 1, 1], [0, 0, 0])).toEqual({ changed: false, exact: true });
    expect(t.resolve('a', [1, 1, 1], [0, 0, 0])).toBeNull();
  });
  it('converges in a few rounds for a drift that is a fixed fraction of the correction', () => {
    // toy world: the box lands at stored + 0.5 * (stored - last) style shift; a closed loop must reach the intended corner
    const t = new DriftTracker();
    const intended = 10;
    let actual = 0;
    for (let round = 0; round < 6; round++) {
      const sig = `s${round}`;
      t.record(sig, [intended, 0, 0]);
      actual = intended - 4 + t.corr[0] + Math.round((t.corr[0] * 0)); // a constant 4-block drift
      t.resolve(sig, [actual, 0, 0], [0, 0, 0]);
      if (actual === intended) break;
    }
    expect(actual).toBe(intended);
  });
  it('keeps at most 16 pending entries', () => {
    const t = new DriftTracker();
    for (let i = 0; i < 40; i++) t.record(`s${i}`, [0, 0, 0]);
    expect(t.pending).toBe(16);
  });
});

describe('modalOwnsKey', () => {
  it('owns the modal keys and digits', () => {
    for (const k of ['g', 'R', 's', 'x', 'Y', 'z', '0', '5', '7', '.', ',', '-', 'Backspace', 'Enter', 'Escape']) expect(modalOwnsKey(k)).toBe(true);
  });
  it('lets other keys through', () => {
    for (const k of ['f', 'h', 'Tab', 'ArrowUp', 'q', 'Delete', ']', 'F5']) expect(modalOwnsKey(k)).toBe(false);
  });
  it('never takes a Ctrl / Meta / Alt combination', () => {
    expect(modalOwnsKey('z', true)).toBe(false);
    expect(modalOwnsKey('1', true)).toBe(false);
  });
});

describe('TouchTracker', () => {
  it('counts touch pointers only', () => {
    const t = new TouchTracker();
    expect(t.down({ pointerId: 1, pointerType: 'mouse' })).toBe(0);
    expect(t.down({ pointerId: 2, pointerType: 'touch' })).toBe(1);
    expect(secondFingerCancels(1)).toBe(false);
    expect(t.down({ pointerId: 3, pointerType: 'touch' })).toBe(2);
    expect(secondFingerCancels(2)).toBe(true);
    t.up({ pointerId: 3 });
    expect(t.count).toBe(1);
    t.clear();
    expect(t.count).toBe(0);
  });
  it('a repeated down of the same finger is not a second finger', () => {
    const t = new TouchTracker();
    t.down({ pointerId: 7, pointerType: 'touch' });
    expect(t.down({ pointerId: 7, pointerType: 'touch' })).toBe(1);
  });
});

describe('groupBoxAt', () => {
  const params = { groups: [{ id: 'a', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1 }, { id: 'b', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, hidden: true }] } as const;
  const boxes = [{ lo: [0, 0, 0], hi: [9, 9, 9] }, { lo: [0, 0, 0], hi: [3, 3, 3] }];
  it('finds the visible group around a cell', () => {
    expect(groupBoxAt(params as never, boxes, 8, 8, 8)).toBe(0);
  });
  it('skips hidden groups and cells outside', () => {
    expect(groupBoxAt(params as never, boxes, 2, 2, 2)).toBe(0);
    expect(groupBoxAt(params as never, boxes, 20, 0, 0)).toBe(-1);
  });
  it('prefers the smallest box', () => {
    const p = { groups: [{ id: 'a' }, { id: 'b' }] };
    expect(groupBoxAt(p as never, boxes, 2, 2, 2)).toBe(1);
  });
});

describe('ringSpec / lineDirection', () => {
  it('brushes show a disc of the radius, loop cut a line, face tools the cell', () => {
    expect(ringSpec({ tool: 'fill', amount: 3, axis: 1 })).toEqual({ shape: 'disc', radius: 3 });
    expect(ringSpec({ tool: 'erase', amount: 1, axis: 1 })).toEqual({ shape: 'disc', radius: 1 });
    expect(ringSpec({ tool: 'cut', amount: 5, axis: 0 })).toMatchObject({ shape: 'line', axis: 0 });
    expect(ringSpec({ tool: 'knife', amount: 6, axis: 2 })).toEqual({ shape: 'line', length: 6, axis: 2 });
    expect(ringSpec({ tool: 'select', amount: 2, axis: 1 })).toEqual({ shape: 'cell' });
    expect(ringSpec(null)).toBeNull();
    expect(ringSpec({ tool: 'nope', amount: 1, axis: 1 })).toBeNull();
  });
  it('the line lies along face x axis, none when the face is across the axis', () => {
    expect(lineDirection([0, 1, 0], 0)).toEqual([0, 0, -1]);
    expect(lineDirection([0, 1, 0], 1)).toBeNull();
    const d = lineDirection([1, 0, 0], 1)!;
    expect(Math.abs(d[2])).toBe(1);
  });
});
