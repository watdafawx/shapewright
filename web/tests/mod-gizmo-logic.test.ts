import { describe, expect, it } from 'vitest';
import { defaultParams } from '../src/gen';
import { MOD_DEFS, MOD_KINDS, defaultMod } from '../src/gen/mods';
import { rotationMatrix } from '../src/gen/transform';
import type { ModKind, Modifier, ShapeParams } from '../src/gen/types';
import { groupSel } from '../src/ui/groupSel';
import {
  ActiveModState, HANDLE_KINDS, applyHandleDrag, boxCenter, depthAxisOf, deformAxis, dirToWorld, frameFromBox, handleReadout, handlesFor, localHalf, localToWorld, modsOf,
  ownerKey, ownerOfMods, ownerOfSelection, ownerRotation, paramSpec, resolveActive, setModAt, snapToSpec, type HandleFrame, type ModHandle, type ModOwner,
} from '../src/ui/modGizmoLogic';

/** a box 8 wide (x), 6 tall (y), 4 deep (z), the shape axis is Y (a flat shape) */
const F: HandleFrame = { half: [4, 3, 2], depthAxis: 1 };
const mod = (kind: ModKind, v: Record<string, number> = {}): Modifier => { const m = defaultMod(kind); return { ...m, v: { ...m.v, ...v } }; };
const handle = (m: Modifier, id: string, f: HandleFrame = F): ModHandle => {
  const hd = handlesFor(m, f).find((x) => x.id === id);
  if (!hd) throw new Error(`no handle ${id} on ${m.kind}: ${handlesFor(m, f).map((x) => x.id).join(', ')}`);
  return hd;
};
const drag = (m: Modifier, id: string, delta: number, f: HandleFrame = F, fine = false): Record<string, number> => applyHandleDrag(m, handle(m, id, f), delta, { fine }).v;
/** drops the sign of zero so toEqual compares direction vectors by value */
const nz = (v: readonly number[]): number[] => v.map((x) => x + 0);
const near = (a: readonly number[], b: readonly number[], digits = 3): void => { expect(a.length).toBe(b.length); a.forEach((x, i) => expect(x).toBeCloseTo(b[i], digits)); };

describe('which kinds have handles', () => {
  it('every kind answers, and the ones without a spatial handle say so with an empty list', () => {
    for (const kind of MOD_KINDS) {
      const hs = handlesFor(defaultMod(kind), F);
      if (kind === 'hollow' || kind === 'smooth' || kind === 'decimate') expect(hs, kind).toEqual([]);
      else expect(hs.length, kind).toBeGreaterThan(0);
    }
    expect(HANDLE_KINDS).not.toContain('hollow');
    expect(HANDLE_KINDS).not.toContain('smooth');
    expect(HANDLE_KINDS).not.toContain('decimate');
    expect(HANDLE_KINDS.length).toBe(MOD_KINDS.length - 3);
  });
  it('an unknown kind or a broken modifier gives no handles', () => {
    expect(handlesFor({ kind: 'nope' as ModKind, on: true, v: {} }, F)).toEqual([]);
    expect(handlesFor({ kind: 'bend', on: true } as unknown as Modifier, F)).toEqual([]);
    expect(handlesFor(undefined as unknown as Modifier, F)).toEqual([]);
  });
  it('handles have unique ids, unit directions and only edit values the modifier has (limits come from MOD_DEFS)', () => {
    for (const kind of MOD_KINDS) {
      const hs = handlesFor(defaultMod(kind), F);
      expect(new Set(hs.map((x) => x.id)).size, kind).toBe(hs.length);
      for (const hd of hs) {
        expect(hd.kind).toBe(kind);
        expect(Math.hypot(...hd.dir), hd.id).toBeCloseTo(1, 6);
        expect(hd.pos.every(Number.isFinite), hd.id).toBe(true);
        for (const key of hd.params) expect(MOD_DEFS[kind].params.some((p) => p.key === key), `${hd.id} ${key}`).toBe(true);
        expect(hd.params).toContain(hd.main);
      }
    }
  });
  it('a drag of nothing never changes a value, for every handle of every kind', () => {
    for (const kind of MOD_KINDS) {
      const m = defaultMod(kind);
      for (const hd of handlesFor(m, F)) {
        const out = applyHandleDrag(m, hd, 0);
        for (const key of hd.params) {
          // a snapped start value is itself; a handle may round a fractional start (mirror, array count) but not move it
          expect(out.v[key], `${hd.id} ${key}`).toBeCloseTo(m.v[key], 6);
        }
      }
    }
  });
});

describe('stretch', () => {
  const m = mod('stretch');
  it('has an x / y / z handle on the + faces and a uniform one in the corner', () => {
    expect(handle(m, 'stretch.x').pos).toEqual([4, 0, 0]);
    expect(handle(m, 'stretch.y').pos).toEqual([0, 3, 0]);
    expect(handle(m, 'stretch.z').pos).toEqual([0, 0, 2]);
    expect(handle(m, 'stretch.all').pos).toEqual([4, 3, 2]);
    expect(handle(m, 'stretch.x').dir).toEqual([1, 0, 0]);
  });
  it('dragging a face out by half its width doubles that axis (x and z grow about the middle, y up from the base)', () => {
    expect(drag(m, 'stretch.x', 4).x).toBe(2);
    expect(drag(m, 'stretch.z', 2).z).toBe(2);
    expect(drag(m, 'stretch.y', 6).y).toBe(2);
    expect(drag(m, 'stretch.x', 4).y).toBe(1);
  });
  it('multiplies the current factor, not 1', () => {
    expect(drag(mod('stretch', { x: 2 }), 'stretch.x', 4).x).toBe(4);
    expect(drag(mod('stretch', { x: 1.5 }), 'stretch.x', -2).x).toBeCloseTo(0.75, 6);
  });
  it('clamps to the modifier range (0.1 .. 4) and snaps to its step', () => {
    expect(drag(m, 'stretch.x', 100).x).toBe(4);
    expect(drag(m, 'stretch.x', -100).x).toBe(0.1);
    expect(drag(m, 'stretch.x', 0.43).x).toBe(1.1); // 1.1075 -> step 0.05
    expect(drag(m, 'stretch.x', 0.43, F, true).x).toBe(1.11); // Shift: a fifth of the step
  });
  it('the uniform handle scales all three axes together', () => {
    const v = drag(m, 'stretch.all', 4);
    expect([v.x, v.y, v.z]).toEqual([2, 2, 2]);
    expect(drag(mod('stretch', { x: 1, y: 2, z: 0.5 }), 'stretch.all', 4).y).toBe(4);
  });
});

describe('taper', () => {
  it('sits at the far end of the shape axis, at the width the taper leaves there', () => {
    const hd = handle(mod('taper'), 'taper.amount'); // amount 0.5 along the shape axis (y), origin start: top end, half the width
    near(hd.pos, [0, 3, 1]);
    expect(hd.dir).toEqual([0, 0, 1]); // the next axis after y
  });
  it('dragging in narrows less, dragging out widens; clamped to -3 .. 0.95 and stepped by 0.05', () => {
    const m = mod('taper');
    expect(drag(m, 'taper.amount', 0.5).amount).toBe(0.25);
    expect(drag(m, 'taper.amount', 1).amount).toBe(0);
    expect(drag(m, 'taper.amount', -1).amount).toBe(0.95);
    expect(drag(m, 'taper.amount', 100).amount).toBe(-3);
    expect(drag(m, 'taper.amount', 0.3).amount).toBe(0.35);
  });
  it('follows the Axis and Origin choices', () => {
    const x = mod('taper', { axis: 1 }); // along X: the next axis is Y
    near(handle(x, 'taper.amount').pos, [4, 1.5, 0]);
    expect(handle(x, 'taper.amount').dir).toEqual([0, 1, 0]);
    const end = mod('taper', { origin: 2 }); // origin at the end: the far end is the start, and it is the wide one
    near(handle(end, 'taper.amount').pos, [0, -3, 2]);
    // the far end is on the other side of the origin: the same drag does the opposite to the amount
    expect(drag(end, 'taper.amount', 0.5).amount).toBeGreaterThan(0.5);
  });
});

describe('twist', () => {
  it('sits at the far end, out to the shape edge, and slides around the axis', () => {
    const hd = handle(mod('twist'), 'twist.degrees');
    expect(hd.pos).toEqual([0, 3, 2]);
    expect(hd.dir).toEqual([1, 0, 0]);
  });
  it('turns by the arc dragged over the radius: 1 block at radius 2 is about 28.6 degrees, snapped to 15', () => {
    const m = mod('twist'); // 90
    expect(drag(m, 'twist.degrees', 0).degrees).toBe(90);
    expect(drag(m, 'twist.degrees', 1).degrees).toBe(120);
    expect(drag(m, 'twist.degrees', -1).degrees).toBe(60);
  });
  it('clamps to +-720 and flips with an origin at the end', () => {
    expect(drag(mod('twist'), 'twist.degrees', 1000).degrees).toBe(720);
    expect(drag(mod('twist'), 'twist.degrees', -1000).degrees).toBe(-720);
    expect(drag(mod('twist', { origin: 2 }), 'twist.degrees', 1).degrees).toBe(60);
  });
});

describe('bend', () => {
  it('sits where the end of the arc is: a flat shape has its handle at the end of the axis', () => {
    near(handle(mod('bend', { degrees: 0 }), 'bend.degrees').pos, [0, 3, 0]);
    // 45 degrees over length 6: radius 7.64, the tip is 2.4 along and 2.24 sideways of the start (-3)
    const hd = handle(mod('bend'), 'bend.degrees');
    near(hd.pos, [0, -3 + (6 / (Math.PI / 4)) * Math.sin(Math.PI / 4), (6 / (Math.PI / 4)) * (1 - Math.cos(Math.PI / 4))], 3);
    expect(hd.dir).toEqual([0, 0, 1]); // the bend curves toward the next axis
  });
  it('dragging the tip sideways bends more; snapped to 15, clamped to +-180', () => {
    const m = mod('bend');
    expect(drag(m, 'bend.degrees', 1).degrees).toBe(60); // 45 + 19.1
    expect(drag(m, 'bend.degrees', -1).degrees).toBe(30);
    expect(drag(m, 'bend.degrees', 1000).degrees).toBe(180);
    expect(drag(m, 'bend.degrees', -1000).degrees).toBe(-180);
  });
});

describe('shear', () => {
  it('the handle sits at the far end, as far sideways as the layers slide', () => {
    expect(handle(mod('shear'), 'shear.amount').pos).toEqual([0, 3, 4]);
    expect(handle(mod('shear', { origin: 2 }), 'shear.amount').pos).toEqual([0, -3, -4]);
  });
  it('one block dragged is one block of shear (whole blocks, +-64)', () => {
    expect(drag(mod('shear'), 'shear.amount', 2).amount).toBe(6);
    expect(drag(mod('shear'), 'shear.amount', 2.4).amount).toBe(6); // 6.4 rounds
    expect(drag(mod('shear'), 'shear.amount', 500).amount).toBe(64);
    expect(drag(mod('shear', { origin: 2 }), 'shear.amount', 2).amount).toBe(2);
  });
});

describe('wave', () => {
  it('has a height handle on the first crest and a length handle one wavelength from the origin', () => {
    const m = mod('wave'); // amount 3, length 12, along y from the start (-3)
    expect(handle(m, 'wave.amount').pos).toEqual([0, 0, 3]);
    expect(handle(m, 'wave.length').pos).toEqual([0, 9, 0]);
    expect(handle(m, 'wave.length').dir).toEqual([0, 1, 0]);
  });
  it('drags the height and the length, inside their ranges', () => {
    const m = mod('wave');
    expect(drag(m, 'wave.amount', 2).amount).toBe(5);
    expect(drag(m, 'wave.amount', 100).amount).toBe(32);
    expect(drag(m, 'wave.amount', -100).amount).toBe(-32);
    expect(drag(m, 'wave.length', 3).length).toBe(15);
    expect(drag(m, 'wave.length', -20).length).toBe(2);
    expect(drag(m, 'wave.length', 500).length).toBe(128);
  });
  it('an origin at the end runs the wave toward the start', () => {
    const m = mod('wave', { origin: 2 });
    expect(handle(m, 'wave.length').pos).toEqual([0, 3 - 12, 0]);
    expect(nz(handle(m, 'wave.length').dir)).toEqual([0, -1, 0]);
    expect(drag(m, 'wave.length', 3).length).toBe(15); // pulled along its own direction, away from the origin
  });
});

describe('grow, roughen and extrude', () => {
  it('grow: a handle on the + x face, one block per block', () => {
    const m = mod('grow');
    expect(handle(m, 'grow.amount').pos).toEqual([4, 0, 0]);
    expect(drag(m, 'grow.amount', 2).amount).toBe(3);
    expect(drag(m, 'grow.amount', -4).amount).toBe(-3);
    expect(drag(m, 'grow.amount', 50).amount).toBe(8);
    expect(drag(m, 'grow.amount', -50).amount).toBe(-8);
  });
  it('roughen: a handle on the top face, 0 .. 8', () => {
    const m = mod('noise');
    expect(handle(m, 'noise.amount').pos).toEqual([0, 3, 0]);
    expect(drag(m, 'noise.amount', 3).amount).toBe(4);
    expect(drag(m, 'noise.amount', -9).amount).toBe(0);
    expect(drag(m, 'noise.amount', 99).amount).toBe(8);
  });
  it('extrude: one handle per extruded side at the tip, dragging out lengthens (1 .. 64)', () => {
    expect(handlesFor(mod('extrude'), F).map((x) => x.id)).toEqual(['extrude.end']);
    expect(handlesFor(mod('extrude', { side: 1 }), F).map((x) => x.id)).toEqual(['extrude.start']);
    const both = mod('extrude', { side: 2 });
    expect(handlesFor(both, F).map((x) => x.id)).toEqual(['extrude.end', 'extrude.start']);
    expect(handle(both, 'extrude.start').pos).toEqual([0, -3, 0]);
    expect(nz(handle(both, 'extrude.start').dir)).toEqual([0, -1, 0]);
    expect(drag(both, 'extrude.end', 3).length).toBe(7);
    expect(drag(both, 'extrude.start', 2).length).toBe(6);
    expect(drag(both, 'extrude.end', -50).length).toBe(1);
    expect(drag(both, 'extrude.end', 500).length).toBe(64);
    // the axis choice moves the handle
    expect(handle(mod('extrude', { axis: 2 }), 'extrude.end').pos).toEqual([0, 0, 2]);
  });
});

describe('array', () => {
  // the box covers all three copies: 8 wide each, 6 apart -> 20 wide, half 10
  const W: HandleFrame = { half: [10, 3, 2], depthAxis: 1 };
  const m = mod('array'); // count 3, dx 6
  it('has a copies handle on the end copy and an offset handle per axis on its far face', () => {
    expect(handlesFor(m, W).map((x) => x.id)).toEqual(['array.count', 'array.dx', 'array.dy', 'array.dz']);
    expect(handle(m, 'array.count', W).pos).toEqual([6, 0, 0]);
    expect(handle(m, 'array.count', W).dir).toEqual([1, 0, 0]);
    expect(handle(m, 'array.dx', W).pos).toEqual([10, 0, 0]);
    expect(handle(m, 'array.dy', W).pos[1]).toBeCloseTo(3, 6);
  });
  it('the copies count follows the distance dragged in units of the offset', () => {
    expect(drag(m, 'array.count', 6, W).count).toBe(4);
    expect(drag(m, 'array.count', 7, W).count).toBe(4);
    expect(drag(m, 'array.count', -6, W).count).toBe(2);
    expect(drag(m, 'array.count', -100, W).count).toBe(1);
    expect(drag(m, 'array.count', 1000, W).count).toBe(32);
  });
  it('the offset moves by delta over (count - 1), keeping its sign', () => {
    expect(drag(m, 'array.dx', 2, W).dx).toBe(7);
    expect(drag(m, 'array.dx', 500, W).dx).toBe(128);
    expect(drag(m, 'array.dy', 4, W).dy).toBe(2);
    const neg = mod('array', { dx: -6 });
    expect(nz(handle(neg, 'array.dx', W).dir)).toEqual([-1, 0, 0]);
    expect(drag(neg, 'array.dx', 2, W).dx).toBe(-7);
  });
  it('no offset: no copies handle (nothing to measure by); a single copy: only the copies handle', () => {
    expect(handlesFor(mod('array', { dx: 0 }), W).map((x) => x.id)).toEqual(['array.dx', 'array.dy', 'array.dz']);
    expect(handlesFor(mod('array', { count: 1 }), W).map((x) => x.id)).toEqual(['array.count']);
    expect(handle(mod('array', { count: 1 }), 'array.count', W).pos).toEqual([6, 0, 0]);
  });
  it('a diagonal offset gives a diagonal copies handle', () => {
    const d = mod('array', { dx: 3, dy: 4, dz: 0 });
    const hd = handle(d, 'array.count', W);
    near(hd.dir, [0.6, 0.8, 0]);
    expect(applyHandleDrag(d, hd, 5).v.count).toBe(4); // 5 along the 5-block offset: one more copy
  });
});

describe('radial array', () => {
  const m = mod('radial'); // count 6, radius 8, around y: the ring is in the x / z plane, copies start along z
  it('has a radius handle on the first copy and a copies handle on the second', () => {
    expect(handle(m, 'radial.radius').pos).toEqual([0, 0, 8]);
    expect(handle(m, 'radial.radius').dir).toEqual([0, 0, 1]);
    const c = handle(m, 'radial.count');
    near(c.pos, [8 * Math.sin(Math.PI / 3), 0, 8 * Math.cos(Math.PI / 3)]);
    near(c.dir, [Math.cos(Math.PI / 3), 0, -Math.sin(Math.PI / 3)]); // along the ring
  });
  it('the radius is one block per block (0 .. 128)', () => {
    expect(drag(m, 'radial.radius', 2).radius).toBe(10);
    expect(drag(m, 'radial.radius', -50).radius).toBe(0);
    expect(drag(m, 'radial.radius', 500).radius).toBe(128);
  });
  it('the copies count follows the angle between neighbours (2 .. 32)', () => {
    expect(drag(m, 'radial.count', 0).count).toBe(6);
    expect(drag(m, 'radial.count', 1).count).toBe(5); // 60 + 7.2 degrees -> 5.4 copies
    expect(drag(m, 'radial.count', -1).count).toBe(7);
    expect(drag(m, 'radial.count', -1000).count).toBe(32);
    expect(drag(m, 'radial.count', 1000).count).toBe(2);
  });
  it('another axis turns the ring', () => {
    const x = mod('radial', { axis: 0 }); // copies start along y
    expect(handle(x, 'radial.radius').pos).toEqual([0, 8, 0]);
  });
});

describe('mirror', () => {
  const m = mod('mirror'); // x on, y and z off
  it('shows the plane of each axis: the middle when it mirrors, the low face before that', () => {
    expect(handle(m, 'mirror.x').pos).toEqual([0, 0, 0]);
    expect(handle(m, 'mirror.y').pos).toEqual([0, -3, 0]);
    expect(handle(m, 'mirror.z').pos).toEqual([0, 0, -2]);
    expect(handle(mod('mirror', { mode: 1 }), 'mirror.y').pos).toEqual([0, 0, 0]);
    expect(nz(handle(m, 'mirror.y').dir)).toEqual([0, -1, 0]);
  });
  it('pulling an off plane out of the box turns the axis on; dragging an on plane away turns it off', () => {
    expect(drag(m, 'mirror.y', 1).y).toBe(1);
    expect(drag(m, 'mirror.y', 0.2).y).toBe(0);
    expect(drag(m, 'mirror.y', -3).y).toBe(0);
    expect(drag(m, 'mirror.x', 1).x).toBe(0);
    expect(drag(m, 'mirror.x', -1).x).toBe(0);
    expect(drag(m, 'mirror.x', 0.2).x).toBe(1);
  });
  it('touches only its own axis', () => {
    const v = drag(m, 'mirror.z', 2);
    expect([v.x, v.y, v.z, v.mode]).toEqual([1, 0, 1, 0]);
  });
});

describe('applying a drag', () => {
  it('is measured from the start values every time (a second call with the same start gives the same result)', () => {
    const m = mod('grow');
    const hd = handle(m, 'grow.amount');
    const a = applyHandleDrag(m, hd, 3), b = applyHandleDrag(m, hd, 3), c = applyHandleDrag(m, hd, 1);
    expect(a).toEqual(b);
    expect(a.v.amount).toBe(4);
    expect(c.v.amount).toBe(2);
    expect(m.v.amount).toBe(1); // the start modifier is untouched
  });
  it('keeps the kind, the on flag and the values the handle does not edit', () => {
    const m: Modifier = { kind: 'wave', on: false, v: { amount: 3, length: 12, axis: 2, origin: 1 } };
    const out = applyHandleDrag(m, handle(m, 'wave.amount'), 1);
    expect(out).toEqual({ kind: 'wave', on: false, v: { amount: 4, length: 12, axis: 2, origin: 1 } });
  });
  it('ignores a non-finite delta', () => {
    expect(applyHandleDrag(mod('grow'), handle(mod('grow'), 'grow.amount'), NaN).v.amount).toBe(1);
    expect(applyHandleDrag(mod('grow'), handle(mod('grow'), 'grow.amount'), Infinity).v.amount).toBe(1);
  });
  it('snapToSpec clamps, rounds integers, snaps steps and never returns NaN or -0', () => {
    const grow = paramSpec('grow', 'amount')!;
    expect(snapToSpec(grow, 2.6)).toBe(3);
    expect(snapToSpec(grow, 99)).toBe(8);
    expect(snapToSpec(grow, -99)).toBe(-8);
    expect(snapToSpec(grow, NaN)).toBe(grow.default);
    expect(Object.is(snapToSpec(grow, -0.2), 0)).toBe(true);
    const twist = paramSpec('twist', 'degrees')!;
    expect(snapToSpec(twist, 22)).toBe(15);
    expect(snapToSpec(twist, 40)).toBe(45);
    expect(snapToSpec(twist, 40, true)).toBe(39); // fine = a fifth of the 15 step
    expect(paramSpec('grow', 'nope')).toBeNull();
    expect(paramSpec('nope' as ModKind, 'amount')).toBeNull();
  });
  it('the readout names the handle and the value', () => {
    const m = mod('bend', { degrees: 60 });
    expect(handleReadout(handle(m, 'bend.degrees'), m)).toBe('Bend 60°');
    expect(handleReadout(handle(mod('stretch'), 'stretch.x'), mod('stretch', { x: 1.25 }))).toBe('Stretch X 1.25×');
  });
});

describe('the deform axis', () => {
  it('"Shape axis" is the frame\'s depth axis, the others are X, Y, Z', () => {
    expect(deformAxis(mod('bend', { axis: 0 }), { depthAxis: 2 })).toBe(2);
    expect(deformAxis(mod('bend', { axis: 1 }), { depthAxis: 2 })).toBe(0);
    expect(deformAxis(mod('bend', { axis: 2 }), { depthAxis: 2 })).toBe(1);
    expect(deformAxis(mod('bend', { axis: 3 }), { depthAxis: 0 })).toBe(2);
  });
  it('a flat shape bends along y, an upright one along z or x', () => {
    const p = defaultParams('BOX');
    expect(depthAxisOf({ ...p, orientation: 'FLAT' }, { kind: 'main' })).toBe(1);
    expect(depthAxisOf({ ...p, orientation: 'UPRIGHT_NS' }, { kind: 'main' })).toBe(2);
    expect(depthAxisOf({ ...p, orientation: 'UPRIGHT_EW' }, { kind: 'main' })).toBe(0);
  });
});

describe('local space to world', () => {
  it('a box that is not turned: sizes and offsets are the same in both', () => {
    const f = frameFromBox({ lo: [0, 0, 0], hi: [7, 5, 3] }, null, 1);
    expect(f.half).toEqual([4, 3, 2]);
    expect(boxCenter({ lo: [0, 0, 0], hi: [7, 5, 3] })).toEqual([4, 3, 2]);
    expect(localToWorld([4, 3, 2], null, [1, 2, 3])).toEqual([5, 5, 5]);
  });
  it('a quarter-turned item: the world box has its x and z swapped, the local half sizes are recovered exactly', () => {
    const rot = rotationMatrix(0, 90, 0);
    expect(localHalf([2, 3, 4], rot).map((x) => Math.round(x * 1000) / 1000)).toEqual([4, 3, 2]);
    expect(frameFromBox({ lo: [0, 0, 0], hi: [3, 5, 7] }, rot, 1).half.map((x) => Math.round(x * 1000) / 1000)).toEqual([4, 3, 2]);
    // local +x (a face of the 8-wide side) points along world -z after a turn of 90 degrees about y
    near(dirToWorld(rot, [1, 0, 0]), [0, 0, -1]);
    near(localToWorld([10, 10, 10], rot, [4, 0, 0]), [10, 10, 6]);
  });
  it('another turn: every handle stays on the box of the item it belongs to', () => {
    const rot = rotationMatrix(0, 0, 90);
    const f = frameFromBox({ lo: [0, 0, 0], hi: [5, 7, 3] }, rot, 1); // world 6 x 8 x 4 -> local 8 x 6 x 4
    expect(f.half.map((x) => Math.round(x * 1000) / 1000)).toEqual([4, 3, 2]);
    const hd = handle(mod('stretch'), 'stretch.x', f);
    const w = localToWorld(boxCenter({ lo: [0, 0, 0], hi: [5, 7, 3] }), rot, hd.pos);
    // local +x face -> world +y face of the turned box
    near(w, [3, 8, 2]);
  });
  it('a turn that is not a quarter turn falls back to something finite and positive', () => {
    const rot = rotationMatrix(0, 33, 0);
    const half = localHalf([4, 3, 4], rot);
    expect(half.every((x) => Number.isFinite(x) && x > 0)).toBe(true);
    expect(localHalf([4, 3, 4], null)).toEqual([4, 3, 4]);
  });
});

describe('owners and their turns', () => {
  const build = (): ShapeParams => {
    const p = defaultParams('BOX');
    p.mods = [mod('grow')];
    p.parts = [
      { shape: { ...defaultParams('BOX'), mods: [mod('bend'), mod('twist')] }, operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '' },
      { shape: defaultParams('CYLINDER'), operation: 'UNITE', x: 0, y: 0, z: 0, block: '', repeat: 1, camo: '' },
    ];
    p.groups = [{ id: 'g1', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, mods: [mod('taper')], rx: 0, ry: 90, rz: 0 }];
    p.parts[0].shape.orientation = 'UPRIGHT_NS';
    return p;
  };
  it('turns a gizmo selection id into an owner (main, part, group) and rejects ids that point at nothing', () => {
    const p = build();
    expect(ownerOfSelection(p, -2)).toEqual({ kind: 'main' });
    expect(ownerOfSelection(p, 1)).toEqual({ kind: 'part', index: 1 });
    expect(ownerOfSelection(p, groupSel(0))).toEqual({ kind: 'group', id: 'g1' });
    expect(ownerOfSelection(p, groupSel(3))).toBeNull();
    expect(ownerOfSelection(p, 2)).toBeNull();
    expect(ownerOfSelection(p, -1)).toBeNull();
  });
  it('finds the stack by the live list a card edits, and reads and writes a modifier by owner and index', () => {
    const p = build();
    expect(ownerOfMods(p, p.mods)).toEqual({ kind: 'main' });
    expect(ownerOfMods(p, p.parts[0].shape.mods)).toEqual({ kind: 'part', index: 0 });
    expect(ownerOfMods(p, p.groups![0].mods)).toEqual({ kind: 'group', id: 'g1' });
    expect(ownerOfMods(p, [mod('grow')])).toBeNull();
    expect(ownerOfMods(p, undefined)).toBeNull();
    expect(modsOf(p, { kind: 'part', index: 0 })?.[1].kind).toBe('twist');
    expect(modsOf(p, { kind: 'part', index: 1 })).toBeUndefined();
    expect(setModAt(p, { kind: 'part', index: 0 }, 1, mod('twist', { degrees: 45 }))).toBe(true);
    expect(p.parts[0].shape.mods![1].v.degrees).toBe(45);
    expect(setModAt(p, { kind: 'part', index: 0 }, 1, mod('bend'))).toBe(false); // another kind sits there
    expect(setModAt(p, { kind: 'part', index: 0 }, 5, mod('twist'))).toBe(false);
    expect(setModAt(p, { kind: 'group', id: 'gone' }, 0, mod('taper'))).toBe(false);
    expect(setModAt(p, { kind: 'group', id: 'g1' }, 0, mod('taper', { amount: 0.1 }))).toBe(true);
    expect(p.groups![0].mods![0].v.amount).toBe(0.1);
  });
  it('a part follows its own orientation, the main shape and groups the main one', () => {
    const p = build();
    expect(depthAxisOf(p, { kind: 'part', index: 0 })).toBe(2);
    expect(depthAxisOf(p, { kind: 'part', index: 1 })).toBe(1);
    expect(depthAxisOf(p, { kind: 'group', id: 'g1' })).toBe(1);
    expect(depthAxisOf(p, { kind: 'main' })).toBe(1);
  });
  it('the turn of an item: none, its own, the main shape\'s, or the main shape\'s after its own', () => {
    const p = build();
    expect(ownerRotation(p, { kind: 'main' })).toBeNull();
    expect(ownerRotation(p, { kind: 'part', index: 0 })).toBeNull();
    near(ownerRotation(p, { kind: 'group', id: 'g1' })!, rotationMatrix(0, 90, 0));
    p.parts[0].shape.values.rotate_z = 90;
    near(ownerRotation(p, { kind: 'part', index: 0 })!, rotationMatrix(0, 0, 90));
    p.values.rotate_y = 90;
    near(ownerRotation(p, { kind: 'main' })!, rotationMatrix(0, 90, 0));
    near(ownerRotation(p, { kind: 'part', index: 1 })!, rotationMatrix(0, 90, 0)); // follows the main turn
    // part: the main turn applied to the part's own (R_main * R_part)
    const want = [0, 1, 2].flatMap((i) => [0, 1, 2].map((j) => [0, 1, 2].reduce((s, k) => s + rotationMatrix(0, 90, 0)[i * 3 + k] * rotationMatrix(0, 0, 90)[k * 3 + j], 0)));
    near(ownerRotation(p, { kind: 'part', index: 0 })!, want);
  });
  it('owner keys are distinct', () => {
    const keys = [{ kind: 'main' }, { kind: 'part', index: 0 }, { kind: 'part', index: 1 }, { kind: 'group', id: 'g1' }].map((o) => ownerKey(o as ModOwner));
    expect(new Set(keys).size).toBe(4);
  });
});

describe('the active modifier', () => {
  const part0: ModOwner = { kind: 'part', index: 0 };
  it('notifies on a change only, and unsubscribes', () => {
    const s = new ActiveModState();
    let n = 0;
    const off = s.subscribe(() => { n++; });
    s.set({ owner: part0, index: 1, kind: 'twist' });
    s.set({ owner: { kind: 'part', index: 0 }, index: 1, kind: 'twist' }); // same: no event
    expect(n).toBe(1);
    expect(s.get()?.kind).toBe('twist');
    s.set(null);
    expect(n).toBe(2);
    off();
    s.set({ owner: part0, index: 0, kind: 'bend' });
    expect(n).toBe(2);
  });
  it('follows its modifier when the list changes, and drops it when it is removed', () => {
    const s = new ActiveModState();
    s.set({ owner: part0, index: 2, kind: 'bend' });
    s.reindex({ kind: 'main' }, { removed: 0 }); // another stack: untouched
    expect(s.get()?.index).toBe(2);
    s.reindex(part0, { removed: 0 });
    expect(s.get()?.index).toBe(1);
    s.reindex(part0, { inserted: 0 });
    expect(s.get()?.index).toBe(2);
    s.reindex(part0, { inserted: 3 });
    expect(s.get()?.index).toBe(2);
    s.reindex(part0, { swapped: [2, 3] });
    expect(s.get()?.index).toBe(3);
    s.reindex(part0, { swapped: [0, 1] });
    expect(s.get()?.index).toBe(3);
    s.reindex(part0, { removed: 3 });
    expect(s.get()).toBeNull();
  });
  it('resolves only while the modifier is still the kind it was picked as', () => {
    const p = defaultParams('BOX');
    p.mods = [mod('bend'), mod('grow')];
    expect(resolveActive(p, null)).toBeNull();
    expect(resolveActive(p, { owner: { kind: 'main' }, index: 1, kind: 'grow' })?.mod.kind).toBe('grow');
    expect(resolveActive(p, { owner: { kind: 'main' }, index: 1, kind: 'bend' })).toBeNull();
    expect(resolveActive(p, { owner: { kind: 'main' }, index: 9, kind: 'bend' })).toBeNull();
    expect(resolveActive(p, { owner: { kind: 'part', index: 4 }, index: 0, kind: 'bend' })).toBeNull();
  });
});
