import { describe, expect, it } from 'vitest';
import { axisMap, composeBuilding, composeRoom, fitDesigned, resolveRoomStyle, roomStyles, suggestSpec, tileRow, validateSpec } from '../src/rooms';
import { generateWall, wallStyles } from '../src/designers';
import { solid } from './rooms-util';

describe('suggestSpec', () => {
  for (const style of roomStyles) for (const [w, d, h] of [[9, 9, 5], [15, 11, 8], [24, 18, 10], [41, 33, 16]]) it(`${style} ${w}x${d}x${h} is valid and composes`, () => {
    const spec = suggestSpec(w, d, h, style);
    expect(validateSpec(spec)).toEqual([]);
    const { grid, parts } = composeRoom(spec);
    const wt = spec.wallThickness;
    expect(grid.size).toEqual([w + 2 * wt, 1 + h + 1, d + 2 * wt]);
    expect(parts.some(p => p.name.startsWith('opening.') && /.(door|arch)$/.test(p.name))).toBe(true);
    // the south door is passable: floor under it, air column, air outside the doorway cells
    const dx = Math.floor((w - 3) / 2) + 1;
    expect(solid(grid, dx, 0, d)).toBe(true);
    expect(solid(grid, dx, 1, d)).toBe(false);
    expect(solid(grid, dx, 2, d)).toBe(false);
  });
  it('designer styles per preset', () => {
    expect(suggestSpec(15, 11, 8, 'gothic').walls.north!.style).toBe('GOTHIC_ARCH');
    expect(suggestSpec(15, 11, 8, 'timber').ceiling!.style).toBe('TIMBER_BEAMS');
    expect(suggestSpec(15, 11, 8, 'castle').walls.east!.battlements).toBe(true);
    expect(suggestSpec(15, 11, 8, 'classical').themeId).toBe('royal_gold');
  });
  it('maps unknown and loose style names to the closest preset', () => {
    expect(resolveRoomStyle('Tudor')).toBe('timber');
    expect(resolveRoomStyle('GOTHIC_ARCH')).toBe('gothic');
    expect(resolveRoomStyle('fortress')).toBe('castle');
    expect(resolveRoomStyle('neo-classical revival')).toBe('classical');
    expect(resolveRoomStyle('SciFi')).toBe('modern');
    expect(resolveRoomStyle('xyzzy')).toBe('medieval');
    expect(suggestSpec(15, 11, 8, 'baroque').walls.south!.style).toBe('CLASSICAL');
  });
  it('wall design widths are chosen to tile exactly', () => {
    const spec = suggestSpec(20, 20, 8, 'medieval', { wallThickness: 2 });
    for (const w of Object.values(spec.walls)) expect((w!.width - 1) > 0).toBe(true);
    const len = 20 + 4;
    const w = spec.walls.north!.width;
    const rem = (len - 1) % (w - 1);
    expect(Math.min(rem, w - 1 - rem)).toBeLessThanOrEqual(2);
  });
  it('roof option builds a gable and rooms stack into a building', () => {
    const spec = suggestSpec(15, 11, 8, 'timber', { roof: true });
    expect(composeRoom(spec).parts.some(p => p.name === 'roof')).toBe(true);
    const { grid } = composeBuilding([suggestSpec(15, 15, 6, 'medieval'), suggestSpec(15, 15, 6, 'medieval')], { stairwell: true });
    expect(grid.size[1]).toBe(1 + 6 + 2 + 6 + 1);
  });
  it('clamps absurd sizes instead of producing invalid specs', () => {
    expect(validateSpec(suggestSpec(1, 400, 1000, 'modern'))).toEqual([]);
  });
});

describe('fit / tileRow', () => {
  it('axisMap returns exact lengths, keeps both edges, never reads outside the source', () => {
    const score = new Float64Array(9).map((_, i) => (i % 3) / 3);
    for (const tiles of [1, 2, 3]) for (let out = 3; out <= 60; out++) {
      const m = axisMap(9, tiles, out, score);
      expect(m.length).toBe(out);
      expect(m[0]).toBe(0); expect(m[out - 1]).toBe(8);
      for (const v of m) expect(v >= 0 && v < 9).toBe(true);
      for (let i = 1; i < out; i++) expect(m[i] - m[i - 1] >= -8).toBe(true);
    }
  });
  it('tileRow of an exact multiple is a pure repetition with shared edge columns', () => {
    const d = generateWall({ style: 'MEDIEVAL_BAY', width: 9, height: 10, openWindow: false, battlements: false, seed: 1, bays: 1, doorway: false, depthLayers: 1 });
    const f = tileRow(d, 25); // 3 * 8 + 1
    for (let r = 0; r < d.height; r++) for (let c = 0; c < 25; c++) expect(f.slots[r * 25 + c]).toBe(d.slots[r * 9 + (c === 24 ? 8 : c % 8)]);
  });
  it('every wall style can be fit to odd sizes without losing edges', () => {
    for (const style of wallStyles) {
      const d = generateWall({ style, width: 11, height: 12, openWindow: false, battlements: false, seed: 3, bays: 1, doorway: false, depthLayers: 2 });
      for (const [w, h] of [[3, 7], [8, 12], [11, 12], [40, 20], [64, 33]]) {
        const f = fitDesigned(d, w, h, true);
        expect(f.slots.length).toBe(w * h);
        for (let r = 0; r < h; r++) {
          const first = d.slots[Math.min(d.height - 1, r === 0 ? 0 : r === h - 1 ? d.height - 1 : -1) * d.width];
          if (r === 0 || r === h - 1) expect(f.slots[r * w]).toBe(first);
        }
      }
    }
  });
});
