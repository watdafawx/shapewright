import { describe, expect, it } from 'vitest';
import { defaultParams, generate, generateWithBoxes, partBoxes } from '../src/gen';
import { toSculpt } from '../src/gen/sculpt';
import type { Part, ShapeParams } from '../src/gen/types';
import { GenClient, type Frame, type GenFrame, type WorkerLike } from '../src/ui/client';
import { MAIN_SEL, boxesUsable, dragTargetKey, geometrySignature } from '../src/ui/gizmoLogic';
import { Pipeline } from '../src/worker/pipeline';
import type { GenArgs, Req, Res } from '../src/worker/protocol';

const part = (type: string, size: number, x: number, y: number, z: number, extra: Partial<Part> = {}): Part => ({
  shape: { ...defaultParams(type), size }, operation: 'UNITE', x, y, z, block: '', repeat: 1, camo: '', ...extra,
});

function cases(): [string, ShapeParams][] {
  const out: [string, ShapeParams][] = [];
  const plain = defaultParams('SPHERE'); plain.size = 5;
  out.push(['no parts', plain]);
  const turned = defaultParams('CYLINDER'); turned.size = 4; turned.values.rotate_y = 90; turned.parts = [part('BOX', 2, 12, 0, 3)];
  out.push(['quarter turn', turned]);
  const tilted = defaultParams('CYLINDER'); tilted.size = 4; tilted.values.rotate_x = 90; tilted.values.anchor = 1; tilted.parts = [part('BOX', 2, 0, 9, 4)];
  out.push(['turn about x + centre anchor', tilted]);
  const odd = defaultParams('BOX'); odd.size = 3; odd.values.rotate_y = 37; odd.values.anchor_x = 5; odd.parts = [part('BOX', 2, 10, 2, 0), part('SPHERE', 3, -6, 0, 4, { operation: 'SUBTRACT' })];
  out.push(['free turn, anchor offset, cutter', odd]);
  const hidden = defaultParams('BOX'); hidden.size = 3; hidden.parts = [part('BOX', 2, 8, 0, 0), part('BOX', 2, 0, 8, 0)];
  hidden.parts[0].shape.hidden = true;
  out.push(['hidden part', hidden]);
  const gone = defaultParams('BOX'); gone.size = 3; gone.hidden = true; gone.parts = [part('BOX', 2, 8, 0, 0)];
  out.push(['hidden main', gone]);
  const rep = defaultParams('CYLINDER'); rep.size = 3; rep.parts = [part('BOX', 2, 9, 0, 0, { repeat: 4 }), part('BOX', 3, 0, 0, 7, { operation: 'INTERSECT' })];
  out.push(['repeat + intersect', rep]);
  const mir = defaultParams('BOX'); mir.size = 3; mir.mirror = { x: 1 }; mir.parts = [part('BOX', 2, 7, 1, 0)];
  out.push(['mirror', mir]);
  return out;
}

describe('boxes from the same evaluation as the mesh', () => {
  for (const [name, p] of cases()) {
    it(`generateWithBoxes == generate + partBoxes: ${name}`, () => {
      const both = generateWithBoxes(p);
      const res = generate(p);
      expect(Array.from(both.res.cells)).toEqual(Array.from(res.cells));
      expect(Array.from(both.res.labels)).toEqual(Array.from(res.labels));
      expect(both.boxes).toEqual(partBoxes(p));
      expect(both.boxes).toHaveLength(p.parts.length + 1);
    });
  }

  it('frame boxes match the bounds of the cells each part really contributes (independent oracle)', () => {
    for (const idx of [1, 2]) {
      const [, p] = cases()[idx];
      const { res, boxes } = generateWithBoxes(p);
      for (const label of [0, -1]) {
        const lo = [1e9, 1e9, 1e9], hi = [-1e9, -1e9, -1e9];
        for (let i = 0; i < res.labels.length; i++) {
          if (res.labels[i] !== label) continue;
          for (let a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], res.cells[i * 3 + a]); hi[a] = Math.max(hi[a], res.cells[i * 3 + a]); }
        }
        expect(boxes[label === -1 ? boxes.length - 1 : label]).toEqual({ lo, hi });
      }
    }
  });

  it('Pipeline.run returns the boxes of partBoxes() on the frame', () => {
    const [, p] = cases()[3];
    const pipe = new Pipeline();
    const args: GenArgs = { params: p, palette: { entries: [], pattern: 'RANDOM' as never, band: 4 }, seed: 1, mode: 'fast', progressive: false };
    expect(pipe.run(args, () => {}).boxes).toEqual(partBoxes(p));
  });

  it('PATH sizing keeps the boxes of the single placement', () => {
    const p = defaultParams('BOX'); p.size = 2; p.sizing = 'PATH'; p.path = new Int32Array([10, 0, 0]);
    p.parts = [part('BOX', 2, 0, 5, 0)];
    expect(generateWithBoxes(p).boxes).toEqual(partBoxes(p));
  });
});

describe('Pipeline.toSculpt', () => {
  it('bakes the same sculpt as the synchronous function', () => {
    const p = defaultParams('SPHERE'); p.size = 4;
    expect(new Pipeline().toSculpt(p).sculpt).toBe(toSculpt(p).sculpt);
  });
  it('rejects a shape that is too large', () => {
    const p = defaultParams('BOX'); p.size = 200;
    expect(() => new Pipeline().toSculpt(p)).toThrow(/Too large/);
  });
});

// ---------------------------------------------------------------------------------------------- GenClient with a fake worker

class FakeWorker implements WorkerLike {
  sent: Req[] = [];
  onmessage: ((e: { data: Res }) => void) | null = null;
  onerror: ((e: { message?: string }) => void) | null = null;
  postMessage(msg: unknown): void { this.sent.push(msg as Req); }
  terminate(): void { /* nothing */ }
  reply(m: Res): void { this.onmessage?.({ data: m }); }
}

const emptyMesh = {} as never;
const frameMsg = (id: number, rev: number, final = true): Res => ({
  t: 'frame', id, rev, stage: 'full', final, mode: 'full', mesh: emptyMesh, gridPalette: null, stats: {} as never, boxes: [{ lo: [rev], hi: [rev] }], groupBoxes: [],
});
const argsOf = (size: number): GenArgs => {
  const params = defaultParams('BOX'); params.size = size;
  return { params, palette: { entries: [], pattern: 'RANDOM' as never, band: 4 }, seed: 1, mode: 'full', progressive: false };
};
const gens = (w: FakeWorker): Extract<Req, { t: 'gen' }>[] => w.sent.filter((m): m is Extract<Req, { t: 'gen' }> => m.t === 'gen');

describe('GenClient revisions', () => {
  it('numbers every submit and tags the request and its frame with it', () => {
    const w = new FakeWorker();
    const c = new GenClient(w);
    const frames: GenFrame[] = [];
    c.onFrame = (f) => frames.push(f);
    expect(c.revision).toBe(0);
    const a = argsOf(3);
    c.submit(a);
    expect(c.revision).toBe(1);
    const [g1] = gens(w);
    expect(g1.rev).toBe(1);
    w.reply(frameMsg(g1.id, 1));
    expect(frames).toHaveLength(1);
    expect(frames[0].revision).toBe(1);
    expect(frames[0].sig).toBe(geometrySignature(a.params));
    expect(frames[0].boxes).toEqual([{ lo: [1], hi: [1] }]);
    expect(c.isLatest(frames[0])).toBe(true);
  });

  it('a newer submit makes the older frame not latest, and the queue sends the newest only', () => {
    const w = new FakeWorker();
    const c = new GenClient(w);
    const frames: GenFrame[] = [];
    c.onFrame = (f) => frames.push(f);
    c.submit(argsOf(3)); // rev 1 in flight
    c.submit(argsOf(4)); // rev 2 queued
    c.submit(argsOf(5)); // rev 3 replaces it
    expect(c.revision).toBe(3);
    expect(gens(w)).toHaveLength(1);
    w.reply(frameMsg(gens(w)[0].id, 1));
    // delivered (nothing shown for a while) but already outdated
    expect(frames.every((f) => !c.isLatest(f))).toBe(true);
    expect(gens(w)).toHaveLength(2);
    expect(gens(w)[1].rev).toBe(3);
    w.reply(frameMsg(gens(w)[1].id, 3));
    expect(frames.at(-1)!.revision).toBe(3);
    expect(c.isLatest(frames.at(-1)!)).toBe(true);
  });

  it('discards a reply for another request id or a mismatching revision', () => {
    const w = new FakeWorker();
    const c = new GenClient(w);
    const frames: Frame[] = [];
    c.onFrame = (f) => frames.push(f);
    c.submit(argsOf(3));
    const id = gens(w)[0].id;
    w.reply(frameMsg(id + 7, 1));
    w.reply(frameMsg(id, 99));
    expect(frames).toHaveLength(0);
    expect(c.busy).toBe(true);
    w.reply(frameMsg(id, 1));
    expect(frames).toHaveLength(1);
  });

  it('frame listeners get the frame too and can unsubscribe', () => {
    const w = new FakeWorker();
    const c = new GenClient(w);
    let n = 0;
    const off = c.addFrameListener(() => { n++; });
    c.submit(argsOf(3));
    w.reply(frameMsg(gens(w)[0].id, 1));
    expect(n).toBe(1);
    off();
    c.submit(argsOf(4));
    w.reply(frameMsg(gens(w)[1].id, 2));
    expect(n).toBe(1);
  });

  it('toSculpt goes through the worker and resolves with its result', async () => {
    const w = new FakeWorker();
    const c = new GenClient(w);
    const p = defaultParams('BOX');
    const done = c.toSculpt(p);
    const req = w.sent.find((m) => m.t === 'toSculpt') as Extract<Req, { t: 'toSculpt' }>;
    expect(req.params).toBe(p);
    const baked = { ...p, type: 'SCULPT' } as ShapeParams;
    w.reply({ t: 'result', id: req.id, value: baked });
    await expect(done).resolves.toBe(baked);
    const bad = c.toSculpt(p);
    const req2 = w.sent.filter((m) => m.t === 'toSculpt')[1] as Extract<Req, { t: 'toSculpt' }>;
    w.reply({ t: 'error', id: req2.id, message: 'Too large' });
    await expect(bad).rejects.toThrow('Too large');
  });
});

describe('boxesUsable / dragTargetKey', () => {
  it('boxes only count for the signature they were made for', () => {
    expect(boxesUsable('a', 'a', 3, 2)).toBe(true);
    expect(boxesUsable('a', 'b', 3, 2)).toBe(false);
    expect(boxesUsable('', '', 3, 2)).toBe(false);
    expect(boxesUsable('a', 'a', 2, 2)).toBe(false); // an object was added or removed
  });

  it('keeps its key while the drag writes offset, turn and size, and changes when another object takes the index', () => {
    const p = defaultParams('BOX');
    p.parts = [part('BOX', 2, 5, 0, 0), part('SPHERE', 3, 0, 4, 0)];
    const k0 = dragTargetKey(p, 0);
    const kMain = dragTargetKey(p, MAIN_SEL);
    p.parts[0].x += 3; p.parts[0].shape.size = 9; p.parts[0].shape.values.rotate_y = 45; p.size = 7; p.values.rotate_x = 15;
    expect(dragTargetKey(p, 0)).toBe(k0);
    expect(dragTargetKey(p, MAIN_SEL)).toBe(kMain);
    const swapped = { ...p, parts: [p.parts[1], p.parts[0]] };
    expect(dragTargetKey(swapped, 0)).not.toBe(k0);
    expect(dragTargetKey({ ...p, parts: [p.parts[1]] }, 0)).not.toBe(k0); // deleted
    expect(dragTargetKey(p, 5)).toBeNull();
  });
});
