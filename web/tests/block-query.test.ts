import { describe, expect, it } from 'vitest';
import { matchesBlockQuery } from '../src/ui/blocks';

const bricks = { id: 'minecraft:stone_bricks', name: 'Stone Bricks', category: 'stone', shape: 'cube' };
const has = (query: string): boolean => matchesBlockQuery(query, bricks);

describe('block picker search', () => {
  it('needs every word, anywhere in the name or id', () => {
    expect(has('')).toBe(true);
    expect(has('brick stone')).toBe(true);
    expect(has('stone_br')).toBe(true);
    expect(has('brick oak')).toBe(false);
    expect(has('"stone bricks"')).toBe(true);
    expect(has('"bricks stone"')).toBe(false);
  });

  it('reads |, - and the prefixes', () => {
    expect(has('oak | brick')).toBe(true);
    expect(has('stone -brick')).toBe(false);
    expect(has('@minecraft')).toBe(true);
    expect(has('@create')).toBe(false);
    expect(has('#cube')).toBe(true);
    expect(has('&stone_bricks')).toBe(true);
    expect(has('@')).toBe(true);
  });
});
