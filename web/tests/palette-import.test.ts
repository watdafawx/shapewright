// parseColorInput: every text format, plus the Lospec fetch path.
import { describe, expect, it } from 'vitest';
import { ColorImportError, importColors, parseColorInput } from '../src/palette/index.js';

const TEAL = ['#264653', '#2a9d8f', '#e9c46a', '#f4a261', '#e76f51'];

describe('parseColorInput', () => {
  it('reads space, comma, semicolon and newline separated hex with or without #', () => {
    expect(parseColorInput('#264653 #2a9d8f').colors).toEqual(['#264653', '#2a9d8f']);
    expect(parseColorInput('264653, 2a9d8f,e9c46a').colors).toEqual(['#264653', '#2a9d8f', '#e9c46a']);
    expect(parseColorInput('264653\n2A9D8F\r\nE9C46A\n').colors).toEqual(['#264653', '#2a9d8f', '#e9c46a']);
    expect(parseColorInput('#abc;#112233').colors).toEqual(['#aabbcc', '#112233']);
    expect(parseColorInput('#abc').format).toBe('hex-list');
  });
  it('dedupes and counts ignored tokens; bare 3-digit words are not colours', () => {
    const r = parseColorInput('#fff #ffffff hello #000 add');
    expect(r.colors).toEqual(['#ffffff', '#000000']);
    expect(r.ignored).toBe(2);
  });
  it('reads 8-digit hex without alpha', () => {
    expect(parseColorInput('#11223380').colors).toEqual(['#112233']);
  });
  it('reads Coolors URLs in all shapes', () => {
    for (const u of [
      'https://coolors.co/palette/264653-2a9d8f-e9c46a-f4a261-e76f51',
      'coolors.co/palette/264653-2a9d8f-e9c46a-f4a261-e76f51',
      'https://coolors.co/264653-2a9d8f-e9c46a-f4a261-e76f51',
      'https://coolors.co/264653-2a9d8f-e9c46a-f4a261-e76f51?utm=x',
      '264653-2a9d8f-e9c46a-f4a261-e76f51',
    ]) {
      const r = parseColorInput(u);
      expect(r.format).toBe('coolors');
      expect(r.colors).toEqual(TEAL);
    }
  });
  it('reads Lospec .hex file text', () => {
    const r = parseColorInput('1a1c2c\n5d275d\nb13e53\nef7d57\nffcd75\n');
    expect(r.format).toBe('hex-list');
    expect(r.colors).toEqual(['#1a1c2c', '#5d275d', '#b13e53', '#ef7d57', '#ffcd75']);
  });
  it('reads GIMP .gpl text', () => {
    const gpl = 'GIMP Palette\nName: Sweet\nColumns: 4\n#\n 26  28  44\tdark\n 93  39  93 purple\n255 205 117\n300 0 0 bad\n';
    const r = parseColorInput(gpl);
    expect(r.format).toBe('gpl');
    expect(r.name).toBe('Sweet');
    expect(r.colors).toEqual(['#1a1c2c', '#5d275d', '#ffcd75']);
  });
  it('recognises Lospec palette-list URLs and slugs', () => {
    for (const [t, slug] of [
      ['https://lospec.com/palette-list/sweetie-16', 'sweetie-16'],
      ['lospec.com/palette-list/pico-8.hex', 'pico-8'],
      ['https://lospec.com/palette-list/endesga-32.json', 'endesga-32'],
      ['sweetie-16', 'sweetie-16'],
    ] as const) {
      const r = parseColorInput(t);
      expect(r.format).toBe('lospec-slug');
      expect(r.lospecSlug).toBe(slug);
      expect(r.colors).toEqual([]);
    }
  });
  it('throws a readable error for junk and empty input', () => {
    expect(() => parseColorInput('')).toThrow(ColorImportError);
    expect(() => parseColorInput('not colours at all')).toThrow(/No colours found/);
    expect(() => parseColorInput('GIMP Palette\nName: x\n#\n')).toThrow(ColorImportError);
  });
});

describe('importColors (Lospec fetch)', () => {
  it('fetches <slug>.json through the injected fetcher', async () => {
    let asked = '';
    const r = await importColors('https://lospec.com/palette-list/pico-8', async (u) => {
      asked = u;
      return { ok: true, status: 200, json: async () => ({ name: 'PICO-8', colors: ['000000', '1D2B53', '7E2553'] }) };
    });
    expect(asked).toBe('https://lospec.com/palette-list/pico-8.json');
    expect(r.colors).toEqual(['#000000', '#1d2b53', '#7e2553']);
    expect(r.name).toBe('PICO-8');
  });
  it('explains how to paste the hex list when the network blocks it', async () => {
    await expect(importColors('sweetie-16', async () => { throw new TypeError('Failed to fetch'); })).rejects.toThrow(/paste/i);
    await expect(importColors('sweetie-16', async () => ({ ok: false, status: 500, json: async () => ({}) }))).rejects.toThrow(/copy its hex list/);
    await expect(importColors('nope-nope', async () => ({ ok: false, status: 404, json: async () => ({}) }))).rejects.toThrow(/no palette called/);
  });
  it('passes plain hex through without fetching', async () => {
    const r = await importColors('#112233 #445566', async () => { throw new Error('no fetch expected'); });
    expect(r.colors).toEqual(['#112233', '#445566']);
  });
});
