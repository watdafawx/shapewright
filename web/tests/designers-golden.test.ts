import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { generateFloor, generateWall, generateCeiling, signedRelief } from '../src/designers';
import type { FloorConfig, WallConfig, CeilingConfig, Designed } from '../src/designers';

type Fixture = { config: FloorConfig | WallConfig | CeilingConfig; kind: Designed['kind']; width: number; height: number;
  depthLayers: number; slots: number[]; relief: number[] };
const cases = JSON.parse(readFileSync(new URL('../fixtures/designers.json', import.meta.url), 'utf8')) as Fixture[];

describe('designers match Java cell for cell', () => {
  it('covers every style, outline, clamping, seed, symmetry and relief combination', () => {
    expect(cases.length).toBeGreaterThan(500);
  });
  for (const [i, c] of cases.entries()) {
    it(`${i} ${c.kind} ${JSON.stringify(c.config)}`, () => {
      const result = c.kind === 'floor' ? generateFloor(c.config as FloorConfig)
        : c.kind === 'wall' ? generateWall(c.config as WallConfig) : generateCeiling(c.config as CeilingConfig);
      expect([result.width, result.height, result.depthLayers]).toEqual([c.width, c.height, c.depthLayers]);
      expect(result.slots).toEqual(Int8Array.from(c.slots));
      expect(Int8Array.from(result.relief!, signedRelief)).toEqual(Int8Array.from(c.relief));
    });
  }
});
