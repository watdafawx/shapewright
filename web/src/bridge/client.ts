// HTTP client for the game bridge. Pure (fetch is injectable for tests).

import { BridgeError, DEFAULT_BRIDGE_URL, type BridgeAtlas, type BridgeBlock, type BridgeStatus, type SendResult } from './types';
import { isPng, parseBlocks, parseStatus, pngSize } from './validate';

type FetchFn = (input: string, init?: RequestInit) => Promise<Response>;

export interface BridgeClientOptions {
  fetch?: FetchFn;
  /** per-request timeout, ms */
  timeoutMs?: number;
}

const MAX_JSON_BYTES = 64 * 1024 * 1024;
const MAX_PNG_BYTES = 64 * 1024 * 1024;
export const MAX_SCHEMATIC_BYTES = 32 * 1024 * 1024;

/** Normalise what the user typed: add the scheme, strip paths and trailing slashes. Returns null when it is not a usable http(s) URL. */
export function normalizeBaseUrl(input: string): string | null {
  let s = input.trim();
  if (!s) return DEFAULT_BRIDGE_URL;
  if (!/^[a-z][a-z0-9+.-]*:\/\//i.test(s)) s = `http://${s}`;
  let u: URL;
  try { u = new URL(s); } catch { return null; }
  if (u.protocol !== 'http:' && u.protocol !== 'https:') return null;
  if (!u.hostname) return null;
  return `${u.protocol}//${u.host}`;
}

/** Base name for the schematic file: no extension, only safe characters. */
export function schematicBaseName(name: string): string {
  const s = name.trim().replace(/\.(nbt|litematic|schem)$/i, '').replace(/[^\w.-]+/g, '_').replace(/^[._]+|[._]+$/g, '').slice(0, 64);
  return s || 'shapewright';
}

export class BridgeClient {
  readonly baseUrl: string;
  private readonly doFetch: FetchFn;
  private readonly timeoutMs: number;

  constructor(baseUrl: string, opts: BridgeClientOptions = {}) {
    const n = normalizeBaseUrl(baseUrl);
    if (!n) throw new BridgeError('address', `"${baseUrl}" is not a valid address. Use something like ${DEFAULT_BRIDGE_URL}`);
    this.baseUrl = n;
    this.doFetch = opts.fetch ?? ((i, init) => fetch(i, init));
    this.timeoutMs = opts.timeoutMs ?? 8000;
  }

  private async request(path: string, init: RequestInit = {}, signal?: AbortSignal, timeoutMs = this.timeoutMs): Promise<Response> {
    const ctl = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => { timedOut = true; ctl.abort(); }, timeoutMs);
    const onAbort = (): void => ctl.abort();
    if (signal) { if (signal.aborted) ctl.abort(); else signal.addEventListener('abort', onAbort, { once: true }); }
    try {
      return await this.doFetch(`${this.baseUrl}${path}`, { ...init, signal: ctl.signal, cache: 'no-store', mode: 'cors', credentials: 'omit' });
    } catch (e) {
      if (timedOut) throw new BridgeError('timeout', 'The game did not answer in time.');
      if (signal?.aborted || (e instanceof DOMException && e.name === 'AbortError')) throw new BridgeError('aborted', 'Cancelled.');
      throw new BridgeError('network', 'Could not reach the game.');
    } finally {
      clearTimeout(timer);
      signal?.removeEventListener('abort', onAbort);
    }
  }

  private async json(path: string, signal?: AbortSignal): Promise<unknown> {
    const res = await this.request(path, {}, signal);
    if (!res.ok) throw new BridgeError('http', `The game answered ${res.status} for ${path}.`, res.status);
    const len = Number(res.headers.get('content-length') ?? 0);
    if (len > MAX_JSON_BYTES) throw new BridgeError('protocol', 'The block list is too large.');
    try { return await res.json(); } catch { throw new BridgeError('protocol', 'The game sent invalid JSON.'); }
  }

  async status(signal?: AbortSignal): Promise<BridgeStatus> {
    return parseStatus(await this.json('/api/status', signal));
  }

  async blocks(opts: { all?: boolean } = {}, signal?: AbortSignal): Promise<BridgeBlock[]> {
    return parseBlocks(await this.json(`/api/blocks${opts.all ? '?all=1' : ''}`, signal));
  }

  async atlas(opts: { all?: boolean } = {}, signal?: AbortSignal): Promise<BridgeAtlas> {
    const res = await this.request(`/api/atlas.png${opts.all ? '?all=1' : ''}`, {}, signal, Math.max(this.timeoutMs, 30000));
    if (!res.ok) throw new BridgeError('http', `The game answered ${res.status} for the texture atlas.`, res.status);
    const tile = Number(res.headers.get('X-Atlas-Tile') ?? 16);
    const cols = Number(res.headers.get('X-Atlas-Cols') ?? 32);
    if (tile !== 16 || cols !== 32) throw new BridgeError('protocol', `Unsupported texture atlas layout (${tile}px tiles, ${cols} columns): expected 16px tiles, 32 columns.`);
    const buf = new Uint8Array(await res.arrayBuffer());
    if (buf.length > MAX_PNG_BYTES || !isPng(buf)) throw new BridgeError('protocol', 'The texture atlas is not a PNG image.');
    const size = pngSize(buf);
    if (!size || size.w < tile || size.h < tile || size.w > 16384 || size.h > 65536) throw new BridgeError('protocol', 'The texture atlas has an unusable size.');
    return { png: buf, tile, cols };
  }

  /** POST a schematic. Resolves with the saved path; throws BridgeError('token') on 401 and ('exists') on 409. */
  async sendSchematic(name: string, bytes: Uint8Array, token: string, overwrite = false, signal?: AbortSignal): Promise<SendResult> {
    if (bytes.length > MAX_SCHEMATIC_BYTES) throw new BridgeError('http', 'The schematic is too large to send.');
    const q = `name=${encodeURIComponent(schematicBaseName(name))}${overwrite ? '&overwrite=1' : ''}`;
    const res = await this.request(`/api/schematic?${q}`, {
      method: 'POST',
      headers: { 'X-Shapewright-Token': token, 'Content-Type': 'application/octet-stream' },
      body: bytes as unknown as BodyInit,
    }, signal, 60000);
    if (res.status === 401) throw new BridgeError('token', 'The game rejected the token. Copy it again from the Shapewright settings screen.', 401);
    if (res.status === 409) throw new BridgeError('exists', 'A schematic with that name already exists in the game.', 409);
    if (!res.ok) throw new BridgeError('http', `The game answered ${res.status}.`, res.status);
    let body: unknown;
    try { body = await res.json(); } catch { body = null; }
    const o = (typeof body === 'object' && body !== null ? body : {}) as Record<string, unknown>;
    return { saved: typeof o.saved === 'string' ? o.saved.slice(0, 300) : schematicBaseName(name), reloaded: o.reloaded === true };
  }
}
