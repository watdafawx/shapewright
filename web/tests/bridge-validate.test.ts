import { describe, expect, it } from 'vitest';
import { BridgeError, parseBlock, parseBlocks, parseColor, parseStatus, pngSize } from '../src/bridge';
import { fakePng, statusJson, wireBlock } from './bridge-util';

describe('parseStatus', () => {
  it('reads a good status', () => {
    const s = parseStatus(statusJson());
    expect(s).toMatchObject({ bridge: 1, version: '5.13.0', mc: '1.21.1', loader: 'neoforge', blocks: 1200, modded: 3, inWorld: true, namespaces: { a: 2, b: 1 } });
  });
  it('rejects non-objects and other bridge versions with a readable error', () => {
    for (const bad of [null, 5, 'x', [], undefined]) expect(() => parseStatus(bad)).toThrow(BridgeError);
    expect(() => parseStatus({ ...statusJson(), bridge: 2 })).toThrow(/Unsupported bridge version 2/);
    expect(() => parseStatus({ ...statusJson(), bridge: '1' })).toThrow(BridgeError);
  });
  it('never trusts field types and clamps counts', () => {
    const s = parseStatus({ bridge: 1, mod: 5, version: { x: 1 }, mc: null, loader: [], blocks: -4, modded: 'many', namespaces: { Bad_NS: 3, ok: 1e99, neg: -2, fine_ns: 'x', 'a b': 1 }, inWorld: 'yes' });
    expect(s.mod).toBe('shapewright');
    expect(s.version).toBe('?');
    expect(s.blocks).toBe(0);
    expect(s.modded).toBe(0);
    expect(s.inWorld).toBe(false);
    expect(s.namespaces).toEqual({ ok: 10_000_000, neg: 0, fine_ns: 0 });
  });
  it('drops control characters from strings', () => {
    expect(parseStatus({ ...statusJson(), version: '5.1\u0000\n3' }).version).toBe('5.13');
  });
});

describe('parseBlocks', () => {
  it('keeps good entries, drops bad ids and duplicates', () => {
    const r = parseBlocks({ bridge: 1, blocks: [wireBlock('a:x'), wireBlock('A:Y'), wireBlock('noNamespace'), wireBlock('a:x', { name: 'dup' }), 5, null, 'str', wireBlock('b:y/z')] });
    expect(r.map((b) => b.id)).toEqual(['a:x', 'b:y/z']);
    expect(r[0].name).toBe('x');
  });
  it('rejects a body without a block array or the wrong bridge version', () => {
    expect(() => parseBlocks({ bridge: 1 })).toThrow(BridgeError);
    expect(() => parseBlocks({ bridge: 1, blocks: 'no' })).toThrow(BridgeError);
    expect(() => parseBlocks({ bridge: 9, blocks: [] })).toThrow(BridgeError);
    expect(() => parseBlocks(null)).toThrow(BridgeError);
  });
  it('coerces garbage fields to safe defaults', () => {
    const b = parseBlock({ id: 'm:g', name: 42, color: 'red', cube: 'true', tint: 1, solid: null, technical: 'yes', top: 1.5, side: '3', bottom: -9, props: { facing: ['north', 5, 'BAD VALUE'], 'bad key': ['x'], ok: 'no' }, default: 'other:thing' })!;
    expect(b.name).toBe('G');
    expect(b.color).toBe(0x808080);
    expect([b.cube, b.tint, b.solid, b.technical]).toEqual([false, false, false, false]);
    expect([b.top, b.side, b.bottom]).toEqual([-1, -1, -1]);
    expect(b.props).toEqual({ facing: ['north'] });
    expect(b.default).toBe('m:g');
  });
  it('caps tiles and keeps technical only when exactly true', () => {
    const b = parseBlock(wireBlock('m:t', { technical: true, top: 5_000_000 }))!;
    expect(b.technical).toBe(true);
    expect(b.top).toBe(-1);
  });
  it('limits the list size', () => {
    const many = Array.from({ length: 100_050 }, (_, i) => wireBlock(`m:b${i}`));
    expect(parseBlocks({ bridge: 1, blocks: many }).length).toBe(100_000);
  });
});

describe('colour and png helpers', () => {
  it('parses colours', () => {
    expect(parseColor('#ff8000')).toBe(0xff8000);
    expect(parseColor('FF8000')).toBe(0xff8000);
    expect(parseColor('#fff')).toBe(0x808080);
    expect(parseColor(12)).toBe(0x808080);
  });
  it('reads png sizes', () => {
    expect(pngSize(fakePng(512, 64))).toEqual({ w: 512, h: 64 });
    expect(pngSize(new Uint8Array(40))).toBeNull();
  });
});
