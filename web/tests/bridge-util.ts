// Helpers for the bridge tests: fake responses, a minimal PNG header, sample blocks.
import type { BridgeBlock, BridgeStatus } from '../src/bridge';

export function fakePng(w: number, h: number): Uint8Array {
  const b = new Uint8Array(33);
  b.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  const dv = new DataView(b.buffer);
  dv.setUint32(8, 13); b.set([0x49, 0x48, 0x44, 0x52], 12);
  dv.setUint32(16, w); dv.setUint32(20, h);
  return b;
}

export const json = (o: unknown, status = 200): Response => new Response(JSON.stringify(o), { status, headers: { 'Content-Type': 'application/json' } });
export const pngResponse = (w: number, h: number, headers: Record<string, string> = { 'X-Atlas-Tile': '16', 'X-Atlas-Cols': '32' }): Response =>
  new Response(fakePng(w, h) as unknown as BodyInit, { status: 200, headers: { 'Content-Type': 'image/png', ...headers } });

export const statusJson = (over: Partial<BridgeStatus> = {}): Record<string, unknown> => ({
  bridge: 1, mod: 'shapewright', version: '5.13.0', mc: '1.21.1', loader: 'neoforge', blocks: 1200, modded: 3, namespaces: { a: 2, b: 1 }, inWorld: true, ...over,
});

export const wireBlock = (id: string, over: Record<string, unknown> = {}): Record<string, unknown> => ({
  id, name: id.split(':')[1], color: '#336699', cube: true, tint: false, solid: true, top: 0, side: 1, bottom: 2, props: {}, default: id, ...over,
});

export const bridgeBlock = (id: string, over: Partial<BridgeBlock> = {}): BridgeBlock => ({
  id, name: id.split(':')[1], color: 0x336699, cube: true, tint: false, solid: true, technical: false, top: 0, side: 1, bottom: 2, props: {}, default: id, ...over,
});
