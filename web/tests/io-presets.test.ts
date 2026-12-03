import { expect, it } from 'vitest';
import { gzipSync, strToU8 } from 'fflate';
import { paramsFromJson, paramsToJson, paramsToShareCode } from '../src/io';

const javaShape = { type: 'GEAR', size: 12, orientation: 'UPRIGHT_NS', hollow: true, sizing: 'SCREEN', schematic: '', center_block: 'minecraft:oak_log', values: { teeth: 24 },
  parts: [{ shape: { type: 'BOX', size: 3, orientation: 'FLAT', hollow: false, sizing: 'SCREEN', values: {} }, operation: 'SUBTRACT', x: 1, y: -2, z: 3, block: 'minecraft:stone', repeat: 4, camo: 'minecraft:dirt' }] };

it('round-trips mod preset fields, parts, center_block and defaults', () => {
  const p = paramsFromJson(JSON.stringify(javaShape)), encoded = paramsToJson(p), parsed = JSON.parse(encoded);
  expect(parsed.shape.center_block).toBe('minecraft:oak_log'); expect(parsed.shape.centerBlock).toBeUndefined();
  expect(parsed.shape.parts[0].camo).toBe('minecraft:dirt'); expect(parsed.shape.path).toBeUndefined();
  expect(paramsFromJson(encoded)).toEqual(p); expect(p.values.teeth).toBe(24);
  expect(p.parts[0].shape.parts).toEqual([]);
});
it('reads raw shape, config active/templates and custom design collections', () => {
  const expected = paramsFromJson(JSON.stringify(javaShape));
  for (const wrapper of [{ active: javaShape, templates: [] }, { templates: [{ name: 'mine', shape: javaShape }] }, [{ id: 'gear', shape: javaShape }]]) {
    expect(paramsFromJson(JSON.stringify(wrapper))).toEqual(expected);
  }
});
it('reads Java-compatible gzip URL-safe Base64 shape codes', () => {
  const bytes = gzipSync(strToU8(JSON.stringify(javaShape))), code = 'EBS1:' + Buffer.from(bytes).toString('base64url');
  expect(paramsFromJson(`  ${code}\n`)).toEqual(paramsFromJson(JSON.stringify(javaShape)));
  const p = paramsFromJson(JSON.stringify(javaShape)), generated = paramsToShareCode(p);
  expect(generated).toMatch(/^EBS1:[A-Za-z0-9_-]+$/); expect(paramsFromJson(generated)).toEqual(p);
});
it('matches Java clamping and intentionally drops transient path', () => {
  const p = paramsFromJson(JSON.stringify({ ...javaShape, size: 999, values: { teeth: 3.5, tooth_width: -1 }, path: [1, 2, 3] }));
  expect(p.size).toBe(256); expect(p.values.teeth).toBe(4); expect(p.values.tooth_width).toBe(1); expect(p.path).toHaveLength(0);
});
it('rejects unknown shape types, invalid values and wrong share-code kind', () => {
  expect(() => paramsFromJson('{"type":"NO_SUCH_SHAPE"}')).toThrow(/Unknown shape/);
  expect(() => paramsFromJson(JSON.stringify({ ...javaShape, values: { teeth: 'oops' } }))).toThrow(/finite/);
  expect(() => paramsFromJson('EBP1:abc')).toThrow(); expect(() => paramsFromJson('EBS1:not-a-code')).toThrow();
});
