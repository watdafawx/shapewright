import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { defaultParams, normalize } from '../src/gen';
import type { Part, ShapeParams } from '../src/gen/types';
import type { BlockInfo } from '../src/palette';
import { Pipeline } from '../src/worker/pipeline';
import type { GenArgs, PaletteState, Req, Res } from '../src/worker/protocol';
import { GenClient, type GenFrame, type WorkerLike } from '../src/ui/client';
import { groupHoverName, boxesUsable, dragTargetKey, geometrySignature, groupModeBlockReason, overlayItems, resolveGroupPick } from '../src/ui/gizmoLogic';
import { groupSel } from '../src/ui/groupSel';

const blocks = JSON.parse(readFileSync(new URL('../public/blocks/blocks.json', import.meta.url), 'utf8')) as BlockInfo[];
const palette: PaletteState = { entries: [{ block: 'minecraft:stone', weight: 1 }], pattern: 'RANDOM', band: 1 };
const cube = (size: number): ShapeParams => ({ ...defaultParams('BOX'), size });
const part = (x: number, group?: string, name?: string): Part =>
  ({ shape: { ...cube(3), ...(name ? { name } : {}) }, operation: 'UNITE', x, y: 0, z: 0, block: '', repeat: 1, camo: '', ...(group ? { group } : {}) });
const grp = (over: object = {}) => ({ id: 'g1', operation: 'UNITE' as const, x: 0, y: 0, z: 0, repeat: 1, ...over });
const grouped = (): ShapeParams => normalize({ ...cube(3), parts: [part(5), part(10, 'g1', 'Fin'), part(14, 'g1')], groups: [grp({ name: 'Wing' }), grp({ id: 'g2' })] });
const argsOf = (params: ShapeParams, mode: 'fast' | 'full'): GenArgs => ({ params, palette, seed: 1, mode, progressive: false });

describe('groupBoxes through the pipeline', () => {
  it.each(['fast', 'full'] as const)('%s frames carry one box per group', (mode) => {
    const p = new Pipeline(); p.init(blocks, { cols: 32, rows: 16 });
    const out = p.run(argsOf(grouped(), mode), () => {});
    expect(out.boxes).toHaveLength(4);
    expect(out.groupBoxes).toHaveLength(2);
    expect(out.groupBoxes[0]).not.toBeNull();
    expect(out.groupBoxes[1]).toBeNull(); // g2 has no members
  });
  it('the fallback request matches the frame', () => {
    const p = new Pipeline(); p.init(blocks, { cols: 32, rows: 16 });
    const params = grouped();
    expect(p.groupBoxes(params)).toEqual(p.run(argsOf(params, 'fast'), () => {}).groupBoxes);
  });
  it('a group change changes the signature and the boxes', () => {
    const a = grouped(), b = grouped();
    b.groups![0].x = 6;
    expect(geometrySignature(a)).not.toBe(geometrySignature(b));
    const p = new Pipeline(); p.init(blocks, { cols: 32, rows: 16 });
    const ga = p.groupBoxes(a)[0]!, gb = p.groupBoxes(b)[0]!;
    expect(gb.lo[0] - ga.lo[0]).toBe(6);
  });
});

class FakeWorker implements WorkerLike {
  sent: Req[] = [];
  onmessage: ((e: { data: Res }) => void) | null = null;
  onerror: ((e: { message?: string }) => void) | null = null;
  postMessage(msg: unknown): void { this.sent.push(msg as Req); }
  terminate(): void { /* nothing */ }
}

describe('GenClient', () => {
  it('delivers groupBoxes on the frame', () => {
    const w = new FakeWorker(), c = new GenClient(w);
    const frames: GenFrame[] = [];
    c.onFrame = (f) => frames.push(f);
    c.submit(argsOf(grouped(), 'fast'));
    const g = w.sent.find((m) => m.t === 'gen') as Extract<Req, { t: 'gen' }>;
    w.onmessage!({ data: { t: 'frame', id: g.id, rev: g.rev, stage: 'full', final: true, mode: 'full', mesh: {} as never, gridPalette: null, stats: {} as never, boxes: [], groupBoxes: [{ lo: [1], hi: [2] }] } });
    expect(frames[0].groupBoxes).toEqual([{ lo: [1], hi: [2] }]);
  });
});

describe('group selection logic', () => {
  const p = grouped();
  it('boxesUsable also needs the group box count', () => {
    expect(boxesUsable('s', 's', 4, 3, 2, 2)).toBe(true);
    expect(boxesUsable('s', 's', 4, 3, 0, 2)).toBe(false);
  });
  it('overlay outlines the selected group box', () => {
    const items = overlayItems(p, [null, null, null, null], groupSel(0), [{ lo: [0, 0, 0], hi: [4, 4, 4] }, null]);
    expect(items).toHaveLength(1);
    expect(items[0]).toMatchObject({ index: groupSel(0), selected: true, ghost: false });
    expect(overlayItems(p, [], groupSel(1), [null, null])).toHaveLength(0);
    const hidden = { ...p, groups: [{ ...p.groups![0], hidden: true }, p.groups![1]] };
    expect(overlayItems(hidden, [], groupSel(0), [{ lo: [0, 0, 0], hi: [1, 1, 1] }, null])).toHaveLength(0);
  });
  it('groups take move, rotate and scale', () => {
    expect(groupModeBlockReason('move')).toBeNull();
    expect(groupModeBlockReason('rotate')).toBeNull();
    expect(groupModeBlockReason('scale')).toBeNull();
  });
  it('drag key ignores the offset but not the identity', () => {
    const k = dragTargetKey(p, groupSel(0));
    const moved = grouped(); moved.groups![0].x = 9;
    expect(dragTargetKey(moved, groupSel(0))).toBe(k);
    const turned = grouped(); turned.groups![0].ry = 45; turned.groups![0].mods = [{ kind: 'stretch', on: true, v: { x: 2, y: 2, z: 2 } }];
    expect(dragTargetKey(turned, groupSel(0))).toBe(k); // turn and stretch are what a drag writes
    const renamed = grouped(); renamed.groups![0].id = 'zz'; renamed.parts[1].group = 'zz'; renamed.parts[2].group = 'zz';
    expect(dragTargetKey(renamed, groupSel(0))).not.toBe(k);
    expect(dragTargetKey(p, groupSel(5))).toBeNull();
  });
  it('first click selects the group, a second click on the same cell the part', () => {
    const first = resolveGroupPick(p, 1, -2, '1,2,3', null);
    expect(first.sel).toBe(groupSel(0));
    const other = resolveGroupPick(p, 1, first.sel, '9,9,9', first.groupCell);
    expect(other.sel).toBe(groupSel(0)); // a different cell keeps the group
    expect(resolveGroupPick(p, 1, first.sel, '1,2,3', first.groupCell).sel).toBe(1);
    expect(resolveGroupPick(p, 2, 1, '4,4,4', null).sel).toBe(2); // already inside the group: pick the part
    expect(resolveGroupPick(p, 0, groupSel(0), '1,2,3', '1,2,3').sel).toBe(0); // ungrouped part
  });
  it('hover names grouped parts', () => {
    expect(groupHoverName(p, 1)).toBe('Wing > Fin');
    expect(groupHoverName(p, 2)).toBe('Wing > Part 3');
    expect(groupHoverName(p, 0)).toBeNull();
  });
});
