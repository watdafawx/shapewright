import { describe, expect, it } from 'vitest';
import {
  CLAY_BASE, CLAY_MODES, CLAY_MODE_INDEX, DEFAULT_ENV, ENV_PRESETS, MAX_CLAY_BOXES, blockClayColor, clayBoxes, clayIdColors,
  clayShade, hexToRgb, isLightHex, mixHex, parseClayMode, parseClayOn, parseEnvSettings, partClayColor, pastel, presetInfo,
  serializeEnvSettings, skyLook, sunDirection, type EnvSettings,
} from '../src/render/envLogic';
import { defaultLabelColor, FACE_SHADE } from '../src/render/mesh';
import { CLAY_FRAGMENT_MAIN, injectClay } from '../src/render/clayShader';
import { SKY_FRAGMENT, SKY_VERTEX } from '../src/render/environment';

const DARK_BG = 0x12151a, LIGHT_BG = 0xe6eaf0;

describe('environment presets', () => {
  it('lists every preset once, None first', () => {
    const ids = ENV_PRESETS.map((p) => p.id);
    expect(ids[0]).toBe('none');
    expect(new Set(ids).size).toBe(ids.length);
    expect(ids).toEqual(['none', 'studio', 'day', 'sunset', 'night', 'space']);
  });
  it('only sky presets with clouds offer animation; the sun slider only where a sun or moon is drawn', () => {
    expect(ENV_PRESETS.filter((p) => p.clouds).map((p) => p.id)).toEqual(['day', 'sunset']);
    expect(presetInfo('day').body).toBe('sun');
    expect(presetInfo('night').body).toBe('moon');
    expect(presetInfo('studio').body).toBeNull();
  });
  it('None with no ground draws nothing (the flat clear colour shows)', () => {
    expect(skyLook(DEFAULT_ENV, DARK_BG).visible).toBe(false);
  });
  it('None with ground draws a flat sky in the theme colour', () => {
    const l = skyLook({ ...DEFAULT_ENV, ground: true }, DARK_BG);
    expect(l.visible).toBe(true);
    expect([l.zenith, l.horizon, l.nadir]).toEqual([DARK_BG, DARK_BG, DARK_BG]);
    expect(l.ground).toBe(true);
  });
  it('Studio follows the theme and the screen, with a vignette', () => {
    const d = skyLook({ ...DEFAULT_ENV, preset: 'studio' }, DARK_BG), l = skyLook({ ...DEFAULT_ENV, preset: 'studio' }, LIGHT_BG);
    expect(isLightHex(d.horizon)).toBe(false);
    expect(isLightHex(l.horizon)).toBe(true);
    expect(d.screen).toBe(1);
    expect(d.vignette).toBeGreaterThan(0);
    expect(d.sunSize).toBe(0);
  });
  it('Day has a sun and clouds and warms the horizon as the sun gets low', () => {
    const high = skyLook({ ...DEFAULT_ENV, preset: 'day', sun: 60 }, DARK_BG);
    const low = skyLook({ ...DEFAULT_ENV, preset: 'day', sun: 2 }, DARK_BG);
    expect(high.sunSize).toBeGreaterThan(0);
    expect(high.clouds).toBeGreaterThan(0);
    const warmth = (hex: number): number => ((hex >> 16) & 255) - (hex & 255);
    expect(warmth(low.horizon)).toBeGreaterThan(warmth(high.horizon));
    expect(low.sunDir[1]).toBeLessThan(high.sunDir[1]);
  });
  it('Night and Space have stars; Space has no sun', () => {
    expect(skyLook({ ...DEFAULT_ENV, preset: 'night' }, LIGHT_BG).stars).toBeGreaterThan(0);
    const sp = skyLook({ ...DEFAULT_ENV, preset: 'space' }, LIGHT_BG);
    expect(sp.stars).toBeGreaterThan(0);
    expect(sp.sunSize).toBe(0);
  });
  it('every preset has valid colours and a ground colour', () => {
    for (const p of ENV_PRESETS) for (const bg of [DARK_BG, LIGHT_BG]) {
      const l = skyLook({ ...DEFAULT_ENV, preset: p.id, ground: true }, bg);
      for (const c of [l.zenith, l.horizon, l.nadir, l.sunColor, l.cloudColor, l.groundColor]) {
        expect(Number.isInteger(c) && c >= 0 && c <= 0xffffff).toBe(true);
      }
      expect(l.fog).toBeGreaterThan(0);
    }
  });
});

describe('sunDirection', () => {
  const len = (v: number[]): number => Math.hypot(v[0], v[1], v[2]);
  it.each([0, 15, 45, 89, 90])('elevation %s gives a unit vector at that height', (e) => {
    const d = sunDirection(e);
    expect(len(d)).toBeCloseTo(1, 9);
    expect(Math.asin(d[1]) * 180 / Math.PI).toBeCloseTo(e, 6);
  });
  it('0 sits on the horizon, 90 straight up', () => {
    expect(sunDirection(0)[1]).toBeCloseTo(0, 9);
    const up = sunDirection(90);
    expect(up[1]).toBeCloseTo(1, 9);
    expect(Math.hypot(up[0], up[2])).toBeCloseTo(0, 9);
  });
  it('azimuth turns around Y', () => {
    const a = sunDirection(0, 0), b = sunDirection(0, 90);
    expect(a[0]).toBeCloseTo(1, 9); expect(a[2]).toBeCloseTo(0, 9);
    expect(b[0]).toBeCloseTo(0, 9); expect(b[2]).toBeCloseTo(1, 9);
  });
  it('clamps out-of-range elevations', () => {
    expect(sunDirection(400)[1]).toBeCloseTo(1, 9);
  });
});

describe('environment persistence', () => {
  it('round-trips', () => {
    const s: EnvSettings = { preset: 'sunset', ground: true, animate: true, sun: 12 };
    expect(parseEnvSettings(serializeEnvSettings(s))).toEqual(s);
  });
  it.each([null, undefined, '', 'nope', '42', 'null', '[]', '{"preset":"lava"}'])('falls back for %j', (raw) => {
    const s = parseEnvSettings(raw as string | null);
    expect(s).toEqual(DEFAULT_ENV);
  });
  it('keeps the valid fields of a partly broken value and clamps the sun', () => {
    expect(parseEnvSettings('{"preset":"night","ground":"yes","animate":true,"sun":200}')).toEqual({ preset: 'night', ground: false, animate: true, sun: 90 });
    expect(parseEnvSettings('{"preset":"day","sun":-5.4}').sun).toBe(0);
    expect(parseEnvSettings('{"preset":"day","sun":"high"}').sun).toBe(DEFAULT_ENV.sun);
  });
  it('a parsed default is a copy (callers may mutate it)', () => {
    const a = parseEnvSettings(null);
    a.ground = true;
    expect(DEFAULT_ENV.ground).toBe(false);
  });
});

describe('clay', () => {
  it('shades top lightest, bottom darkest, sides in between, matching the mesher', () => {
    expect(clayShade(0, 1, 0)).toBe(1);
    expect(clayShade(0, -1, 0)).toBe(0.5);
    expect(clayShade(1, 0, 0)).toBe(FACE_SHADE[0]);
    expect(clayShade(-1, 0, 0)).toBe(FACE_SHADE[1]);
    expect(clayShade(0, 0, 1)).toBe(FACE_SHADE[4]);
    expect(clayShade(0, 0, -1)).toBe(FACE_SHADE[5]);
    expect(clayShade(0, 1, 0)).toBe(FACE_SHADE[2]);
    expect(clayShade(0, -1, 0)).toBe(FACE_SHADE[3]);
  });
  it('the shader uses the same shade numbers as clayShade', () => {
    for (const n of ['1.0', '0.5', '0.72', '0.86']) expect(CLAY_FRAGMENT_MAIN).toContain(n);
  });
  it('mode indices match the shader branches', () => {
    expect(CLAY_MODE_INDEX).toEqual({ clay: 1, part: 2, normals: 3 });
    expect(CLAY_MODES.map((m) => m.id)).toEqual(['clay', 'part', 'normals']);
  });
  it('parses saved state', () => {
    expect(parseClayMode('part')).toBe('part');
    expect(parseClayMode('normals')).toBe('normals');
    expect(parseClayMode(null)).toBe('clay');
    expect(parseClayMode('rainbow')).toBe('clay');
    expect(parseClayOn('1')).toBe(true);
    expect(parseClayOn('true')).toBe(true);
    expect(parseClayOn('0')).toBe(false);
    expect(parseClayOn(null)).toBe(false);
  });
  it('base clay is a neutral light grey-beige', () => {
    const [r, g, b] = hexToRgb(CLAY_BASE);
    expect(Math.max(r, g, b) - Math.min(r, g, b)).toBeLessThan(0.1);
    expect(r).toBeGreaterThan(0.6);
  });
  it('part colours are the outliner dot colours, made pastel', () => {
    expect(partClayColor(-1)).toBe(pastel(defaultLabelColor(-1)));
    expect(partClayColor(3)).toBe(pastel(defaultLabelColor(3)));
    expect(partClayColor(0)).not.toBe(partClayColor(1));
  });
  it('label meshes colour id = label + 2 by part; palette meshes by block type', () => {
    const lab = clayIdColors('label', 5);
    expect(lab[0]).toBe(0);
    expect(lab[1]).toBe(partClayColor(-1));
    expect(lab[4]).toBe(partClayColor(2));
    const pal = clayIdColors('palette', 6);
    expect(pal[1]).toBe(blockClayColor(1));
    expect(new Set(Array.from(pal.slice(1))).size).toBe(5);
  });
  it('part boxes drop the main box (last), skip empty parts and cap the count', () => {
    const b = { lo: [0, 0, 0], hi: [3, 3, 3] };
    const out = clayBoxes([b, null, { lo: [5, 0, 5], hi: [6, 1, 6] }, { lo: [-9, -9, -9], hi: [9, 9, 9] }]);
    expect(out.map((x) => x.color)).toEqual([partClayColor(0), partClayColor(2)]);
    expect(out[1].lo).toEqual([5, 0, 5]);
    expect(clayBoxes(null)).toEqual([]);
    expect(clayBoxes([b])).toEqual([]);
    expect(clayBoxes(Array.from({ length: 50 }, () => b)).length).toBe(MAX_CLAY_BOXES);
  });
});

describe('colour helpers', () => {
  it('mixHex', () => {
    expect(mixHex(0x000000, 0xffffff, 0)).toBe(0x000000);
    expect(mixHex(0x000000, 0xffffff, 1)).toBe(0xffffff);
    expect(mixHex(0x000000, 0xfefefe, 0.5)).toBe(0x7f7f7f);
    expect(mixHex(0x102030, 0x102030, 0.3)).toBe(0x102030);
  });
  it('isLightHex', () => {
    expect(isLightHex(LIGHT_BG)).toBe(true);
    expect(isLightHex(DARK_BG)).toBe(false);
  });
});

describe('shader sources', () => {
  it('sky shader declares what it uses and writes a colour', () => {
    for (const u of ['uFwd', 'uRight', 'uUp', 'uSkyK']) expect(SKY_VERTEX).toContain(`uniform ${u.startsWith('uSkyK') ? 'float' : 'vec3'} ${u};`);
    expect(SKY_FRAGMENT).toContain('gl_FragColor = vec4(col, 1.0);');
    // GLSL ES only: no desktop-only built-ins or double precision
    expect(SKY_FRAGMENT).not.toMatch(/\bdouble\b|textureLod|#version/);
  });
  it('clay patch hooks into the basic material chunks and shares the uniforms', () => {
    const sh = {
      uniforms: {} as Record<string, { value: unknown }>,
      vertexShader: 'attribute float bid;\nvoid main() {\n#include <project_vertex>\n}',
      fragmentShader: 'void main() {\n#include <color_fragment>\n}',
    };
    const u = { uClayMode: { value: 2 } };
    injectClay(sh, u);
    expect(sh.uniforms.uClayMode).toBe(u.uClayMode);
    expect(sh.vertexShader).toContain('vClayPos = (modelMatrix * vec4(transformed, 1.0)).xyz;');
    expect(sh.fragmentShader.indexOf('uniform float uClayMode;')).toBeLessThan(sh.fragmentShader.indexOf('void main() {'));
    expect(sh.fragmentShader).toContain('diffuseColor.rgb = cc * sh;');
  });
});
