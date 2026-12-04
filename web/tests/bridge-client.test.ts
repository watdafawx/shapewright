import { describe, expect, it } from 'vitest';
import { BridgeClient, BridgeError, normalizeBaseUrl, schematicBaseName } from '../src/bridge';
import { json, pngResponse, statusJson, wireBlock } from './bridge-util';

type Call = { url: string; init?: RequestInit };
function fake(handler: (url: string, init?: RequestInit) => Response | Promise<Response>): { fetch: (u: string, i?: RequestInit) => Promise<Response>; calls: Call[] } {
  const calls: Call[] = [];
  return { calls, fetch: async (url, init) => { calls.push({ url, init }); return handler(url, init); } };
}

describe('normalizeBaseUrl', () => {
  it('fills in scheme, drops paths, keeps ports', () => {
    expect(normalizeBaseUrl('')).toBe('http://127.0.0.1:47863');
    expect(normalizeBaseUrl('127.0.0.1:47864')).toBe('http://127.0.0.1:47864');
    expect(normalizeBaseUrl(' http://192.168.50.3:47863/api/status ')).toBe('http://192.168.50.3:47863');
    expect(normalizeBaseUrl('https://example.org')).toBe('https://example.org');
  });
  it('rejects other schemes and junk', () => {
    expect(normalizeBaseUrl('ftp://x')).toBeNull();
    expect(normalizeBaseUrl('javascript:alert(1)')).toBeNull();
    expect(normalizeBaseUrl('http://')).toBeNull();
  });
  it('constructor throws an address error', () => {
    expect(() => new BridgeClient('ftp://x')).toThrow(/valid address/);
  });
});

describe('BridgeClient', () => {
  it('reads status, blocks and atlas', async () => {
    const f = fake((u) => u.endsWith('/api/status') ? json(statusJson()) : u.includes('/api/blocks') ? json({ bridge: 1, blocks: [wireBlock('a:x')] }) : pngResponse(512, 32));
    const c = new BridgeClient('http://127.0.0.1:47863', { fetch: f.fetch });
    expect((await c.status()).version).toBe('5.13.0');
    expect((await c.blocks()).map((b) => b.id)).toEqual(['a:x']);
    const a = await c.atlas();
    expect([a.tile, a.cols, a.png.length]).toEqual([16, 32, 33]);
    expect(f.calls.map((x) => x.url)).toEqual(['http://127.0.0.1:47863/api/status', 'http://127.0.0.1:47863/api/blocks', 'http://127.0.0.1:47863/api/atlas.png']);
  });
  it('passes all=1', async () => {
    const f = fake((u) => (u.includes('blocks') ? json({ bridge: 1, blocks: [] }) : pngResponse(512, 16)));
    const c = new BridgeClient('127.0.0.1:47863', { fetch: f.fetch });
    await c.blocks({ all: true }); await c.atlas({ all: true });
    expect(f.calls.map((x) => x.url)).toEqual(['http://127.0.0.1:47863/api/blocks?all=1', 'http://127.0.0.1:47863/api/atlas.png?all=1']);
  });
  it('maps failures to typed errors', async () => {
    const down = new BridgeClient('127.0.0.1:1', { fetch: async () => { throw new TypeError('Failed to fetch'); } });
    await expect(down.status()).rejects.toMatchObject({ kind: 'network' });
    const http500 = new BridgeClient('127.0.0.1:1', { fetch: async () => json({}, 500) });
    await expect(http500.status()).rejects.toMatchObject({ kind: 'http', status: 500 });
    const html = new BridgeClient('127.0.0.1:1', { fetch: async () => new Response('<html>', { status: 200 }) });
    await expect(html.status()).rejects.toMatchObject({ kind: 'protocol' });
    const other = new BridgeClient('127.0.0.1:1', { fetch: async () => json({ hello: 'world' }) });
    await expect(other.status()).rejects.toBeInstanceOf(BridgeError);
  });
  it('times out and aborts', async () => {
    const hang = (_u: string, init?: RequestInit): Promise<Response> => new Promise((_, rej) => { init?.signal?.addEventListener('abort', () => rej(new DOMException('aborted', 'AbortError'))); });
    const c = new BridgeClient('127.0.0.1:1', { fetch: hang, timeoutMs: 20 });
    await expect(c.status()).rejects.toMatchObject({ kind: 'timeout' });
    const ctl = new AbortController();
    const c2 = new BridgeClient('127.0.0.1:1', { fetch: hang, timeoutMs: 5000 });
    const p = c2.status(ctl.signal);
    ctl.abort();
    await expect(p).rejects.toMatchObject({ kind: 'aborted' });
  });
  it('rejects bad atlases', async () => {
    const mk = (r: Response): BridgeClient => new BridgeClient('127.0.0.1:1', { fetch: async () => r });
    await expect(mk(pngResponse(512, 16, { 'X-Atlas-Tile': '32', 'X-Atlas-Cols': '32' })).atlas()).rejects.toMatchObject({ kind: 'protocol' });
    await expect(mk(new Response('not a png', { headers: { 'X-Atlas-Tile': '16', 'X-Atlas-Cols': '32' } })).atlas()).rejects.toMatchObject({ kind: 'protocol' });
    await expect(mk(new Response('', { status: 404 })).atlas()).rejects.toMatchObject({ kind: 'http', status: 404 });
  });
  it('sends schematics with token and overwrite flag, maps 401/409', async () => {
    const f = fake((u, init) => {
      const t = (init?.headers as Record<string, string>)['X-Shapewright-Token'];
      if (t !== 'good') return json({}, 401);
      if (!u.includes('overwrite=1') && u.includes('name=dup')) return json({}, 409);
      return json({ saved: 'schematics/x.nbt', reloaded: true });
    });
    const c = new BridgeClient('127.0.0.1:47863', { fetch: f.fetch });
    const bytes = new Uint8Array([1, 2, 3]);
    await expect(c.sendSchematic('x', bytes, 'bad')).rejects.toMatchObject({ kind: 'token', status: 401 });
    await expect(c.sendSchematic('dup', bytes, 'good')).rejects.toMatchObject({ kind: 'exists', status: 409 });
    expect(await c.sendSchematic('dup', bytes, 'good', true)).toEqual({ saved: 'schematics/x.nbt', reloaded: true });
    const last = f.calls[f.calls.length - 1];
    expect(last.url).toBe('http://127.0.0.1:47863/api/schematic?name=dup&overwrite=1');
    expect(last.init?.method).toBe('POST');
    expect(last.init?.body).toBe(bytes);
  });
  it('cleans schematic names', () => {
    expect(schematicBaseName('My Castle!.nbt')).toBe('My_Castle');
    expect(schematicBaseName('../../etc/passwd')).toBe('etc_passwd');
    expect(schematicBaseName('   ')).toBe('shapewright');
  });
});
