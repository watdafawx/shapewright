import { describe, expect, it } from 'vitest';
import { callClaude, ClaudeError, type ChatMessage } from '../src/concept/claude';
import { buildConcept } from '../src/concept/build';
import { generateConcept, reviseConcept } from '../src/concept/generate';
import { repairMessage, requestMessage, systemPrompt } from '../src/concept/prompt';
import { parseConcept } from '../src/concept/spec';

const GOOD = {
  name: 'Tower', note: 'a tower',
  shape: { type: 'CYLINDER', size: 4, parts: [{ shape: { type: 'CONE', size: 4 }, operation: 'UNITE', x: 0, y: 10, z: 0 }] },
  palette: { entries: [{ block: 'minecraft:stone_bricks', weight: 3 }, { block: 'minecraft:andesite', weight: 1 }], pattern: 'RANDOM', band: 4 },
  seed: 1, post: [],
};

describe('prompt', () => {
  it('describes the limits and the output format', () => {
    const s = systemPrompt();
    expect(s).toMatch(/COORDINATES/);
    expect(s).toMatch(/repeat/);
    expect(s).toMatch(/TORUS/);
    expect(s.length).toBeGreaterThan(2000);
  });
  it('builds the request and repair messages', () => {
    expect(requestMessage(' a keep ', false)).toContain('a keep');
    expect(requestMessage('', true)).toMatch(/image/);
    expect(repairMessage('x: bad')).toContain('x: bad');
  });
  it('its own example parses and builds', () => {
    const m = /\{"plan".*\}$/s.exec(systemPrompt());
    expect(m).not.toBeNull();
    const { spec, issues } = parseConcept(JSON.parse(m![0]));
    expect(issues.filter((i) => i.fatal)).toEqual([]);
    expect(spec).not.toBeNull();
    expect(buildConcept(spec!).grid.voxels.some((v) => v !== 0)).toBe(true);
  });
});

describe('generateConcept', () => {
  it('returns the spec on the first good answer', async () => {
    const r = await generateConcept({ prompt: 'tower', ask: async () => JSON.stringify(GOOD) });
    expect(r.rounds).toBe(1);
    expect(r.spec?.name).toBe('Tower');
  });
  it('shows the model its problems and takes the fixed answer', async () => {
    const seen: ChatMessage[][] = [];
    const answers = ['not json at all', JSON.stringify(GOOD)];
    const r = await generateConcept({ prompt: 'tower', ask: async (m) => { seen.push(m.map((x) => ({ ...x }))); return answers[seen.length - 1]; } });
    expect(r.rounds).toBe(2);
    expect(r.spec).not.toBeNull();
    const second = seen[1];
    expect(second[second.length - 1].role).toBe('user');
    expect(String(second[second.length - 1].content)).toMatch(/could not be used/);
  });
  it('gives up after the repair limit', async () => {
    let calls = 0;
    const r = await generateConcept({ prompt: 'x', maxRepairs: 1, ask: async () => { calls++; return 'nope'; } });
    expect(calls).toBe(2);
    expect(r.spec).toBeNull();
  });
  it('sends the image first when there is one', async () => {
    let first: ChatMessage | null = null;
    await generateConcept({ prompt: '', image: { mediaType: 'image/jpeg', base64: 'AAAA' }, ask: async (m) => { first = m[0]; return JSON.stringify(GOOD); } });
    const c = (first as unknown as ChatMessage).content;
    expect(Array.isArray(c) && c[0].type).toBe('image');
  });
  it('revises with the earlier conversation', async () => {
    const a = await generateConcept({ prompt: 'tower', ask: async () => JSON.stringify(GOOD) });
    let len = 0;
    const b = await reviseConcept({ previous: a, instruction: 'taller', ask: async (m) => { len = m.length; return JSON.stringify({ ...GOOD, name: 'Taller' }); } });
    expect(len).toBe(3);
    expect(b.spec?.name).toBe('Taller');
  });
});

describe('spec JSON round trip', () => {
  it('a parsed spec printed as JSON parses to the same build', () => {
    const a = parseConcept(GOOD).spec!;
    const b = parseConcept(JSON.parse(JSON.stringify(a))).spec!;
    expect(b).toEqual(a);
    expect(Array.from(buildConcept(b).grid.voxels)).toEqual(Array.from(buildConcept(a).grid.voxels));
  });
});

describe('callClaude', () => {
  const reply = (status: number, body: unknown): typeof fetch => (async () => new Response(JSON.stringify(body), { status })) as typeof fetch;
  it('sends the browser-access headers and reads text and usage', async () => {
    let init: RequestInit | undefined;
    const f = (async (_u: string, i?: RequestInit) => { init = i; return new Response(JSON.stringify({ content: [{ type: 'text', text: 'hi' }], usage: { input_tokens: 5, output_tokens: 2, cache_read_input_tokens: 3 }, stop_reason: 'end_turn' })); }) as unknown as typeof fetch;
    const r = await callClaude({ apiKey: ' k ', model: 'm', system: 's', messages: [{ role: 'user', content: 'x' }], fetchImpl: f });
    expect(r).toMatchObject({ text: 'hi', inputTokens: 5, outputTokens: 2, cacheReadTokens: 3 });
    const h = init!.headers as Record<string, string>;
    expect(h['x-api-key']).toBe('k');
    expect(h['anthropic-dangerous-direct-browser-access']).toBe('true');
    expect(JSON.parse(init!.body as string).system[0].cache_control).toEqual({ type: 'ephemeral' });
  });
  it('turns failures into readable errors', async () => {
    await expect(callClaude({ apiKey: 'k', model: 'm', system: '', messages: [], fetchImpl: reply(401, { error: { message: 'bad' } }) })).rejects.toThrow(/key was rejected/);
    await expect(callClaude({ apiKey: 'k', model: 'm', system: '', messages: [], fetchImpl: reply(429, {}) })).rejects.toBeInstanceOf(ClaudeError);
    const down = (async () => { throw new TypeError('fail'); }) as unknown as typeof fetch;
    await expect(callClaude({ apiKey: 'k', model: 'm', system: '', messages: [], fetchImpl: down })).rejects.toThrow(/Could not reach/);
  });
});

import { measureSpec, measureText } from '../src/concept/measure';
import { refineConcept } from '../src/concept/generate';

describe('measure', () => {
  it('reports real extents and flags a floating part', () => {
    const spec = parseConcept({
      ...GOOD,
      shape: { type: 'CYLINDER', size: 4, parts: [
        { shape: { type: 'CONE', size: 4 }, operation: 'UNITE', x: 0, y: 10, z: 0 },
        { shape: { type: 'CONE', size: 2 }, operation: 'UNITE', x: 0, y: 40, z: 0 },
      ] },
    }).spec!;
    const m = measureSpec(spec);
    expect(m[0].box.max[1]).toBe(9);
    expect(m[1].box.min[1]).toBe(10);
    expect(m[1].gap).toBeNull();
    expect(m[2].gap).toBeGreaterThan(0);
    expect(measureText(spec)).toMatch(/FLOATING/);
  });
});

describe('refineConcept', () => {
  const ref = { mediaType: 'image/jpeg' as const, base64: 'AA' };
  const taller = JSON.stringify({ ...GOOD, name: 'Taller' });
  const run = async (verdicts: string[]) => {
    let i = 0;
    return refineConcept({
      request: 'tower', reference: ref, start: parseConcept(GOOD).spec!, rounds: 2,
      render: async () => ref,
      ask: async (m) => {
        const first = m[0].content;
        const isCompare = Array.isArray(first) && first.some((b) => b.type === 'text' && /Which build is closer/.test(b.text));
        return isCompare ? verdicts[i++] : taller;
      },
    });
  };
  it('keeps a candidate the judge prefers (round 1 candidate is B, round 2 is A)', async () => {
    const r = await run(['B', 'B']);
    expect(r.improved).toBe(1);
    expect(r.spec.name).toBe('Taller');
  });
  it('discards a candidate the judge rejects', async () => {
    const r = await run(['A', 'B']);
    expect(r.spec.name).toBe('Tower');
    expect(r.log[0]).toMatch(/discarded/);
  });
});

import { addUsage, costOf, emptyUsage, formatDollars } from '../src/concept/claude';

describe('cost', () => {
  const r = { text: '', stopReason: '', inputTokens: 1_000_000, outputTokens: 1_000_000, cacheReadTokens: 1_000_000, cacheWriteTokens: 1_000_000 };
  it('prices input, output, cache reads and cache writes', () => {
    // sonnet: 2 + 10 + 0.10 + 2.5
    expect(costOf('claude-sonnet-5-5', r)).toBeCloseTo(14.6, 6);
    expect(costOf('claude-haiku-5-5', r)).toBeCloseTo(0.1 + 0.5 + 0.005 + 0.125, 6);
    expect(costOf('unknown-model', r)).toBe(0);
  });
  it('accumulates and formats', () => {
    const u = emptyUsage();
    addUsage(u, 'claude-opus-5-5', { ...r, inputTokens: 1000, outputTokens: 500, cacheReadTokens: 0, cacheWriteTokens: 0 });
    addUsage(u, 'claude-opus-5-5', { ...r, inputTokens: 1000, outputTokens: 500, cacheReadTokens: 0, cacheWriteTokens: 0 });
    expect(u.calls).toBe(2);
    expect(u.dollars).toBeCloseTo(2 * (0.004 + 0.01), 9);
    expect(formatDollars(0.0281)).toBe('$0.028');
    expect(formatDollars(1.234)).toBe('$1.23');
    expect(formatDollars(0)).toBe('$0');
  });
});
