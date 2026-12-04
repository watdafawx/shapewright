import { describe, expect, it } from 'vitest';
import { IN_GAME_NOTE, inGameRowRelevant } from '../src/ui/editor';

describe('In-game only rows', () => {
  it('smooth and fit hide on shapes without a curved surface, while off', () => {
    for (const t of ['TEXT', 'FLOOR', 'SCHEMATIC', 'SCULPT']) {
      expect(inGameRowRelevant('smooth', t, 0)).toBe(false);
      expect(inGameRowRelevant('fit', t, 0)).toBe(false);
    }
    expect(inGameRowRelevant('smooth', 'SPHERE', 0)).toBe(true);
  });
  it('a row that is switched on always shows', () => {
    expect(inGameRowRelevant('smooth', 'TEXT', 2)).toBe(true);
  });
  it('other rows are never hidden', () => {
    for (const k of ['super_glue', 'bearing', 'follow_ground']) expect(inGameRowRelevant(k, 'TEXT', 0)).toBe(true);
    expect(IN_GAME_NOTE).toBe('Only used by the Shapewright mod in game');
  });
});
