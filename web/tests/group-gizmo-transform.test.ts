import { describe, expect, it } from 'vitest';
import { MAX_MODS, defaultMod } from '../src/gen/mods';
import type { Group, Modifier } from '../src/gen/types';
import { applyGroupStretch, dragReadout, groupModeBlockReason, groupShortName, groupTurnValue, setGroupTurn, stretchAxisValue, stretchStart } from '../src/ui/gizmoLogic';

const grp = (extra: Partial<Group> = {}): Group => ({ id: 'a', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, ...extra });
const mod = (kind: Modifier['kind'], v?: Record<string, number>, on = true): Modifier => ({ ...defaultMod(kind), on, ...(v ? { v } : {}) });

describe('group rotate', () => {
  it('adds the delta to the start value', () => {
    expect(groupTurnValue(0, 30)).toBe(30);
    expect(groupTurnValue(45, -15)).toBe(30);
    expect(groupTurnValue(0, 0)).toBe(0);
  });
  it('wraps into -180..180', () => {
    expect(groupTurnValue(170, 30)).toBe(-160);
    expect(groupTurnValue(-170, -30)).toBe(160);
    expect(groupTurnValue(0, 360)).toBe(0);
    expect(groupTurnValue(90, 720)).toBe(90);
    expect(groupTurnValue(0, 180)).toBe(-180);
  });
  it('writes the key, and deletes it at 0', () => {
    const g = grp({ ry: 30 });
    setGroupTurn(g, 0, 15);
    expect(g.rx).toBe(15);
    setGroupTurn(g, 1, groupTurnValue(30, -30));
    expect('ry' in g).toBe(false);
    setGroupTurn(g, 2, 0);
    expect('rz' in g).toBe(false);
  });
  it('shift steps of 5 land on 5 multiples', () => {
    expect(groupTurnValue(10, Math.round(12 / 5) * 5)).toBe(20);
  });
});

describe('group scale (stretch modifier)', () => {
  it('rounds to 0.05 and clamps 0.1..4', () => {
    expect(stretchAxisValue(1, 1.52)).toBe(1.5);
    expect(stretchAxisValue(1, 0.01)).toBe(0.1);
    expect(stretchAxisValue(2, 5)).toBe(4);
    expect(stretchAxisValue(1.5, 1)).toBe(1.5);
  });
  it('creates a stretch at index 0 when there is none', () => {
    const g = grp({ mods: [mod('hollow')] });
    const st = stretchStart(g.mods)!;
    expect(st).toEqual({ index: -1, created: true, v: [1, 1, 1] });
    expect(applyGroupStretch(g, st, 1.5)).toEqual([1.5, 1.5, 1.5]);
    expect(g.mods!.map((m) => m.kind)).toEqual(['stretch', 'hollow']);
    expect(g.mods![0].v).toEqual({ x: 1.5, y: 1.5, z: 1.5 });
    applyGroupStretch(g, st, 2); // later steps edit the same one
    expect(g.mods).toHaveLength(2);
    expect(g.mods![0].v.x).toBe(2);
  });
  it('removes the created stretch again at 1, and the emptied mods', () => {
    const g = grp();
    const st = stretchStart(g.mods)!;
    applyGroupStretch(g, st, 2);
    expect(g.mods).toHaveLength(1);
    applyGroupStretch(g, st, 1);
    expect('mods' in g).toBe(false);
    applyGroupStretch(g, st, 0.5); // and back again
    expect(g.mods![0].v.x).toBe(0.5);
  });
  it('reuses the first existing stretch (on or off) and keeps it at 1', () => {
    const g = grp({ mods: [mod('smooth'), mod('stretch', { x: 2, y: 1, z: 0.5 }, false), mod('stretch', { x: 3, y: 3, z: 3 })] });
    const st = stretchStart(g.mods)!;
    expect(st).toEqual({ index: 1, created: false, v: [2, 1, 0.5] });
    expect(applyGroupStretch(g, st, 1.5)).toEqual([3, 1.5, 0.75]);
    expect(g.mods![1]).toMatchObject({ on: true, v: { x: 3, y: 1.5, z: 0.75 } });
    expect(g.mods![2].v.x).toBe(3);
    applyGroupStretch(g, st, 1);
    expect(g.mods![1].v).toEqual({ x: 2, y: 1, z: 0.5 }); // factor 1 is back to the start
    expect(g.mods).toHaveLength(3);
  });
  it('a full stack with no stretch has no room', () => {
    const full = Array.from({ length: MAX_MODS }, () => mod('hollow'));
    expect(stretchStart(full)).toBeNull();
    expect(stretchStart([...full.slice(1), mod('stretch')])).not.toBeNull(); // full but has one: edited in place
  });
});

describe('group transform text', () => {
  it('no mode is blocked', () => { for (const m of ['move', 'rotate', 'scale'] as const) expect(groupModeBlockReason(m)).toBeNull(); });
  it('readout and names', () => {
    expect(dragReadout('scale', 0, 0, { factor: 1.5 })).toBe('Scale 1.5x');
    expect(dragReadout('scale', 0, 18)).toContain('Size 18');
    expect(groupShortName({ name: 'Wing' }, 0)).toBe('Wing');
    expect(groupShortName({}, 1)).toBe('2');
  });
});
