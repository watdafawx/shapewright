import { describe, expect, it } from 'vitest';
import { JobQueue } from '../src/ui/queue.js';

function make() {
  const sent: { id: number; job: string }[] = [];
  const busy: boolean[] = [];
  const q = new JobQueue<string, string>({ send: (id, job) => sent.push({ id, job }), onBusy: (b) => busy.push(b) });
  return { q, sent, busy };
}

describe('JobQueue', () => {
  it('sends one job at a time, in order', async () => {
    const { q, sent } = make();
    const a = q.run('a'), b = q.run('b');
    expect(sent.map((s) => s.job)).toEqual(['a']);
    q.complete(sent[0].id, 'A');
    expect(await a).toBe('A');
    expect(sent.map((s) => s.job)).toEqual(['a', 'b']);
    q.complete(sent[1].id, 'B');
    expect(await b).toBe('B');
  });

  it('a keyed job replaces an older queued job with the same key (which resolves to null)', async () => {
    const { q, sent } = make();
    const first = q.run('first', 'k');          // in flight
    const old = q.run('old', 'view');           // queued
    const next = q.run('new', 'view');          // replaces 'old'
    expect(await old).toBeNull();
    q.complete(sent[0].id, 'x');
    await first;
    expect(sent.map((s) => s.job)).toEqual(['first', 'new']);
    q.complete(sent[1].id, 'y');
    expect(await next).toBe('y');
  });

  it('never drops the job that is already running', async () => {
    const { q, sent } = make();
    const a = q.run('a', 'view');
    q.run('b', 'view');
    q.complete(sent[0].id, 'A');
    expect(await a).toBe('A');
  });

  it('reports busy transitions once each', () => {
    const { q, sent, busy } = make();
    void q.run('a'); void q.run('b');
    q.complete(sent[0].id, 'A');
    q.complete(sent[1].id, 'B');
    expect(busy).toEqual([true, false]);
    expect(q.busy).toBe(false);
  });

  it('fail rejects the running job and moves on', async () => {
    const { q, sent } = make();
    const a = q.run('a');
    const b = q.run('b');
    q.fail(sent[0].id, new Error('boom'));
    await expect(a).rejects.toThrow('boom');
    q.complete(sent[1].id, 'B');
    expect(await b).toBe('B');
  });

  it('ignores a result for an old id', async () => {
    const { q, sent } = make();
    const a = q.run('a');
    q.complete(999, 'stale');
    q.complete(sent[0].id, 'A');
    expect(await a).toBe('A');
  });

  it('failAll rejects everything and clears busy', async () => {
    const { q, busy } = make();
    const a = q.run('a'), b = q.run('b');
    q.failAll(new Error('crash'));
    await expect(a).rejects.toThrow('crash');
    await expect(b).rejects.toThrow('crash');
    expect(q.busy).toBe(false);
    expect(busy.at(-1)).toBe(false);
  });
});
