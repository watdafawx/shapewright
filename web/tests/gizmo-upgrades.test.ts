import { describe, expect, it } from 'vitest';
import { defaultParams, partBoxes } from '../src/gen';
import { rotationMatrix } from '../src/gen/transform';
import type { Group, Part, ShapeParams } from '../src/gen/types';
import {
  MAIN_SEL, mainTurn, moveLabel, movableIds, moveReadout, multiModeBlockReason, objectName, overlayItems, overlayItemsMulti, storedToWorldDelta,
  toggleInSet, unionBox, validMulti, worldToStoredDelta,
} from '../src/ui/gizmoLogic';
import { groupSel } from '../src/ui/groupSel';

const part = (x: number, y: number, z: number, extra: Partial<Part> = {}): Part => ({
  shape: { ...defaultParams('BOX'), size: 2 }, operation: 'UNITE', x, y, z, block: '', repeat: 1, camo: '', ...extra,
});
const group = (id: string, extra: Partial<Group> = {}): Group => ({ id, operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...extra });

describe('worldToStoredDelta (gizmo drags in world space, offsets in pre-rotation space)', () => {
  it('is the identity without a turn', () => {
    expect(worldToStoredDelta([3, -2, 5], [0, 0, 0])).toEqual([3, -2, 5]);
    expect(worldToStoredDelta([0, 0, 0], [360, 0, 0])).toEqual([0, 0, 0]);
  });
  it('quarter turns about y swap and flip x and z exactly', () => {
    // R_y(90) sends +z to +x: a stored +z offset shows up as world +x, so a world +x drag is stored as +z
    expect(worldToStoredDelta([4, 0, 0], [0, 90, 0])).toEqual([0, 0, 4]);
    expect(worldToStoredDelta([0, 0, 4], [0, 90, 0])).toEqual([-4, 0, 0]);
    expect(worldToStoredDelta([4, 2, 0], [0, 180, 0])).toEqual([-4, 2, 0]);
    expect(worldToStoredDelta([4, 0, 0], [0, 270, 0])).toEqual([0, 0, -4]);
    expect(worldToStoredDelta([0, 3, 0], [90, 0, 0])).toEqual([0, 0, -3]); // R_x(90) sends +z to -y... so a world +y drag is stored as -z
  });
  it('never returns -0', () => {
    const r = worldToStoredDelta([0, 0, 4], [0, 90, 0]);
    expect(Object.is(r[1], -0)).toBe(false);
    for (const v of worldToStoredDelta([0, 0, 0], [0, 90, 0])) expect(Object.is(v, -0)).toBe(false);
  });
  it('round-trips quarter turns for any whole move', () => {
    for (const turn of [[0, 90, 0], [90, 0, 0], [0, 0, 270], [90, 90, 0], [30 * 3, 180, 90]] as [number, number, number][]) {
      const w: [number, number, number] = [7, -3, 11];
      expect(storedToWorldDelta(worldToStoredDelta(w, turn), turn)).toEqual(w);
    }
  });
  it('arbitrary angles land within a block of the cursor', () => {
    for (const turn of [[0, 45, 0], [20, 33, 71], [0, -120, 15]] as [number, number, number][]) {
      for (const w of [[10, 0, 0], [0, 6, 0], [0, 0, -8], [5, 5, 5]] as [number, number, number][]) {
        const stored = worldToStoredDelta(w, turn);
        const back = storedToWorldDelta(stored, turn);
        // the world error of the stored offset is at most 0.5 * sqrt(3) (one rounding per component)
        expect(Math.hypot(back[0] - w[0], back[1] - w[1], back[2] - w[2])).toBeLessThanOrEqual(Math.sqrt(3) + 1e-6); // rounded twice
        // and equals the real matrix times the stored offset
        const m = rotationMatrix(...turn);
        const real = [0, 1, 2].map((i) => m[i * 3] * stored[0] + m[i * 3 + 1] * stored[1] + m[i * 3 + 2] * stored[2]);
        expect(Math.hypot(real[0] - w[0], real[1] - w[1], real[2] - w[2])).toBeLessThanOrEqual(Math.sqrt(3) * 0.5 + 1e-6);
      }
    }
  });
  it('a part dragged along a world axis moves along that axis in the generated model (quarter turns, exact)', () => {
    for (const ry of [0, 90, 180, -90]) { // rotate_y is limited to -180..180
      // the build turns about the middle of its whole bounding box: the part stays inside the main shape so that middle holds still
      const p = defaultParams('SPHERE');
      p.size = 30;
      p.values.rotate_y = ry;
      p.parts = [part(2, 0, 3)];
      const before = partBoxes(p)[0]!;
      for (const axis of [0, 2] as const) {
        const world = [0, 0, 0];
        world[axis] = 4;
        const st = worldToStoredDelta(world, mainTurn(p));
        const q: ShapeParams = structuredClone(p);
        q.parts[0].x += st[0]; q.parts[0].y += st[1]; q.parts[0].z += st[2];
        const after = partBoxes(q)[0]!;
        const d = [0, 1, 2].map((a) => after.lo[a] - before.lo[a]);
        expect(d, `ry ${ry} axis ${axis} stored ${st}`).toEqual(world);
        expect([0, 1, 2].map((a) => after.hi[a] - before.hi[a])).toEqual(world);
      }
    }
  });
  it('arbitrary angle: the part box follows the cursor to within the rounding', () => {
    const p = defaultParams('SPHERE');
    p.size = 30;
    p.values.rotate_y = 37;
    p.parts = [part(2, 0, 3, { shape: { ...defaultParams('BOX'), size: 4 } })];
    const before = partBoxes(p)[0]!;
    const st = worldToStoredDelta([10, 0, 0], mainTurn(p));
    const q: ShapeParams = structuredClone(p);
    q.parts[0].x += st[0]; q.parts[0].z += st[2];
    const after = partBoxes(q)[0]!;
    const centre = (b: { lo: number[]; hi: number[] }, a: number): number => (b.lo[a] + b.hi[a]) / 2;
    expect(Math.abs(centre(after, 0) - centre(before, 0) - 10)).toBeLessThanOrEqual(2);
    expect(Math.abs(centre(after, 2) - centre(before, 2))).toBeLessThanOrEqual(2);
  });
});

describe('multi-selection helpers', () => {
  const params = (): ShapeParams => {
    const p = defaultParams('CYLINDER');
    p.parts = [part(1, 0, 0), part(2, 0, 0, { group: 'g1' }), part(3, 0, 0, { group: 'g1' }), part(4, 0, 0)];
    p.groups = [group('g1')];
    return p;
  };
  it('movableIds drops the main shape, duplicates and parts that ride with their selected group', () => {
    const p = params();
    expect(movableIds(p, [0, MAIN_SEL, 3, 0])).toEqual([0, 3]);
    expect(movableIds(p, [1, groupSel(0), 2, 3])).toEqual([groupSel(0), 3]);
    expect(movableIds(p, [1, 3])).toEqual([1, 3]); // a member alone moves alone
    expect(movableIds(p, [99, groupSel(5), -1])).toEqual([]);
  });
  it('validMulti keeps only ids that exist', () => {
    const p = params();
    expect(validMulti(p, [0, 9, MAIN_SEL, groupSel(0), groupSel(1), 0])).toEqual([0, MAIN_SEL, groupSel(0)]);
  });
  it('toggleInSet adds and removes', () => {
    expect(toggleInSet([0], 2)).toEqual([0, 2]);
    expect(toggleInSet([0, 2], 0)).toEqual([2]);
    expect(toggleInSet([], 1)).toEqual([1]);
  });
  it('only moving works on a multi-selection', () => {
    expect(multiModeBlockReason('move')).toBeNull();
    expect(multiModeBlockReason('rotate')).toMatch(/single/);
    expect(multiModeBlockReason('scale')).toMatch(/single/);
  });
  it('unionBox joins boxes and skips nulls', () => {
    expect(unionBox([{ lo: [0, 0, 0], hi: [2, 2, 2] }, null, { lo: [-1, 1, 5], hi: [1, 4, 6] }])).toEqual({ lo: [-1, 0, 0], hi: [2, 4, 6] });
    expect(unionBox([null])).toBeNull();
  });
  it('overlayItemsMulti outlines every selected object once and keeps ghosts', () => {
    const p = params();
    p.parts[3].operation = 'SUBTRACT';
    const boxes = p.parts.map((_, i) => ({ lo: [i, 0, 0], hi: [i + 1, 1, 1] })).concat([{ lo: [0, 0, 0], hi: [9, 9, 9] }]);
    const items = overlayItemsMulti(p, boxes, [0, 3], []);
    const outlines = items.filter((it) => !it.ghost && it.selected);
    expect(outlines.map((it) => it.index).sort()).toEqual([0, 3]);
    const ghost = items.filter((it) => it.ghost);
    expect(ghost).toHaveLength(1);
    expect(ghost[0].selected).toBe(true);
    // one selected id: identical to overlayItems
    expect(overlayItemsMulti(p, boxes, [0], [])).toEqual(overlayItems(p, boxes, 0, []));
    expect(overlayItemsMulti(p, boxes, [], [])).toEqual(overlayItems(p, boxes, -1, []));
  });
});

describe('labels and readouts', () => {
  it('names objects', () => {
    const p = defaultParams('CYLINDER');
    p.parts = [part(0, 0, 0), part(0, 0, 0)];
    p.parts[1].shape.name = ' Wing ';
    p.groups = [group('g1', { name: 'Tail' }), group('g2')];
    expect(objectName(p, 0)).toBe('Part 1');
    expect(objectName(p, 1)).toBe('Wing');
    expect(objectName(p, groupSel(0))).toBe('Tail');
    expect(objectName(p, groupSel(1))).toBe('Group 2');
    expect(objectName(p, MAIN_SEL)).toBe('main shape');
  });
  it('move labels: one object by name, several by count', () => {
    const p = defaultParams('CYLINDER');
    p.parts = [part(0, 0, 0), part(0, 0, 0), part(0, 0, 0)];
    p.parts[0].shape.name = 'Wing';
    p.groups = [group('g1')];
    expect(moveLabel(p, [0], [0, 2])).toBe('Move Wing XZ');
    expect(moveLabel(p, [1], [1])).toBe('Move Part 2 Y');
    expect(moveLabel(p, [0, 1, 2], [0])).toBe('Move 3 parts X');
    expect(moveLabel(p, [0, groupSel(0)], [0, 1])).toBe('Move 2 objects XY');
  });
  it('planar readout shows both deltas, multi adds the count', () => {
    expect(moveReadout([3, 0, -2], [0, 2])).toBe('+3 X, -2 Z');
    expect(moveReadout([0, 0, 0], [0, 2])).toBe('0 X, 0 Z');
    expect(moveReadout([4, 0, 0], [0], 3)).toBe('+4 X (3)');
  });
});
