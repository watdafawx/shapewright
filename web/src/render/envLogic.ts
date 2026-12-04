// Pure helpers for the viewport backdrop (environment presets) and the clay view. No three, no DOM: unit-tested.
//
// Colours are 0xRRGGBB and reach the shaders unconverted (the renderer outputs linear pass-through, so a hex colour
// appears as written).

import { DEFAULT_LABEL_COLORS, defaultLabelColor } from './mesh';

// ---------------------------------------------------------------------------------------------- environment

export type EnvPreset = 'none' | 'studio' | 'day' | 'sunset' | 'night' | 'space';

export interface EnvSettings {
  preset: EnvPreset;
  /** floor under the model (fades to the horizon, soft contact shadow) */
  ground: boolean;
  /** drift the clouds (only presets with clouds; never with reduced motion) */
  animate: boolean;
  /** sun (or moon) height above the horizon in degrees, 0..90 */
  sun: number;
}

export const ENV_KEY = 'shapewright.env';
export const DEFAULT_ENV: EnvSettings = { preset: 'none', ground: false, animate: false, sun: 35 };

export interface PresetInfo {
  id: EnvPreset;
  label: string;
  /** what the sun slider moves: the sun, the moon, or nothing */
  body: 'sun' | 'moon' | null;
  /** the preset draws clouds (so "Animate clouds" means something) */
  clouds: boolean;
}

export const ENV_PRESETS: readonly PresetInfo[] = [
  { id: 'none', label: 'None', body: null, clouds: false },
  { id: 'studio', label: 'Studio', body: null, clouds: false },
  { id: 'day', label: 'Day sky', body: 'sun', clouds: true },
  { id: 'sunset', label: 'Sunset', body: 'sun', clouds: true },
  { id: 'night', label: 'Night', body: 'moon', clouds: false },
  { id: 'space', label: 'Space', body: null, clouds: false },
];

export function presetInfo(id: EnvPreset): PresetInfo {
  return ENV_PRESETS.find((p) => p.id === id) ?? ENV_PRESETS[0];
}

const isPreset = (v: unknown): v is EnvPreset => typeof v === 'string' && ENV_PRESETS.some((p) => p.id === v);

/** Saved settings (JSON) -> valid settings. Anything missing or broken falls back to the default. */
export function parseEnvSettings(raw: string | null | undefined): EnvSettings {
  if (!raw) return { ...DEFAULT_ENV };
  let o: unknown;
  try { o = JSON.parse(raw); } catch { return { ...DEFAULT_ENV }; }
  if (!o || typeof o !== 'object') return { ...DEFAULT_ENV };
  const r = o as Record<string, unknown>;
  const sun = typeof r.sun === 'number' && Number.isFinite(r.sun) ? clamp(Math.round(r.sun), 0, 90) : DEFAULT_ENV.sun;
  return {
    preset: isPreset(r.preset) ? r.preset : DEFAULT_ENV.preset,
    ground: typeof r.ground === 'boolean' ? r.ground : DEFAULT_ENV.ground,
    animate: typeof r.animate === 'boolean' ? r.animate : DEFAULT_ENV.animate,
    sun,
  };
}

export function serializeEnvSettings(s: EnvSettings): string {
  return JSON.stringify({ preset: s.preset, ground: s.ground, animate: s.animate, sun: s.sun });
}

/** Sun azimuth (degrees, from +X towards +Z): behind-left of the default iso camera, so lit faces stay in view. */
export const SUN_AZIMUTH = 215;

/** Unit vector to the sun for an elevation in degrees (0 = horizon, 90 = straight up). */
export function sunDirection(elevationDeg: number, azimuthDeg = SUN_AZIMUTH): [number, number, number] {
  const e = (clamp(elevationDeg, -90, 90) * Math.PI) / 180, a = (azimuthDeg * Math.PI) / 180;
  const c = Math.cos(e);
  return [c * Math.cos(a), Math.sin(e), c * Math.sin(a)];
}

/** Everything the sky shader needs for one preset (colours 0xRRGGBB). */
export interface SkyLook {
  /** a backdrop is drawn at all (false = plain clear colour) */
  visible: boolean;
  zenith: number;
  horizon: number;
  nadir: number;
  /** 1 = gradient follows the screen (studio backdrop), 0 = follows the view direction (sky) */
  screen: number;
  vignette: number;
  sunDir: [number, number, number];
  sunColor: number;
  /** angular radius of the disc in degrees; 0 = no disc */
  sunSize: number;
  /** strength of the halo around the disc */
  glow: number;
  /** cloud cover 0..1 */
  clouds: number;
  cloudColor: number;
  /** star brightness 0..1 */
  stars: number;
  ground: boolean;
  groundColor: number;
  /** fog towards the horizon on the ground only (per world unit); the model is never fogged */
  fog: number;
}

/** Mix two 0xRRGGBB colours, t = 0 -> a, 1 -> b. */
export function mixHex(a: number, b: number, t: number): number {
  const k = clamp(t, 0, 1);
  const ch = (s: number): number => Math.round(((a >> s) & 255) * (1 - k) + ((b >> s) & 255) * k);
  return (ch(16) << 16) | (ch(8) << 8) | ch(0);
}

/** True when a background colour is light (the UI is in the light theme). */
export function isLightHex(hex: number): boolean {
  const r = (hex >> 16) & 255, g = (hex >> 8) & 255, b = hex & 255;
  return 0.299 * r + 0.587 * g + 0.114 * b > 140;
}

/**
 * The look of a preset. `bg` is the theme's flat background (used by None and to pick light/dark Studio).
 * Day warms the horizon as the sun gets low; Sunset is always warm.
 */
export function skyLook(s: EnvSettings, bg: number): SkyLook {
  const light = isLightHex(bg);
  const sun = sunDirection(s.sun);
  const base: SkyLook = {
    visible: s.preset !== 'none' || s.ground,
    zenith: bg, horizon: bg, nadir: bg, screen: 0, vignette: 0,
    sunDir: sun, sunColor: 0xffffff, sunSize: 0, glow: 0, clouds: 0, cloudColor: 0xffffff, stars: 0,
    ground: s.ground, groundColor: light ? 0xc9ccd2 : 0x2a2e35, fog: 0.012,
  };
  switch (s.preset) {
    case 'none':
      return base;
    case 'studio':
      return light
        ? { ...base, zenith: 0xd9dee6, horizon: 0xf3f5f8, nadir: 0xe9ecf0, screen: 1, vignette: 0.35, groundColor: 0xe4e7ec }
        : { ...base, zenith: 0x1b1f26, horizon: 0x343a45, nadir: 0x262b33, screen: 1, vignette: 0.55, groundColor: 0x2c313a };
    case 'day': {
      const low = 1 - smoothstep(4, 28, s.sun);
      return {
        ...base, zenith: mixHex(0x3d7fd6, 0x4f6fa8, low * 0.6), horizon: mixHex(0xbfdcf5, 0xf0c79a, low),
        nadir: 0x8fa7b8, sunColor: mixHex(0xfff6dc, 0xffb36b, low), sunSize: 1.4, glow: 1,
        clouds: 0.45, cloudColor: mixHex(0xffffff, 0xffe2c4, low), groundColor: 0x6d9a4a, fog: 0.012,
      };
    }
    case 'sunset':
      return {
        ...base, zenith: 0x2c3e74, horizon: 0xf29a5c, nadir: 0x5b4a5a, sunColor: 0xffb060, sunSize: 1.8, glow: 1.4,
        clouds: 0.35, cloudColor: 0xf7b08a, groundColor: 0x5d6b3e, fog: 0.016,
      };
    case 'night':
      return {
        ...base, zenith: 0x060a18, horizon: 0x1a2440, nadir: 0x0b0f1a, sunColor: 0xdfe6ff, sunSize: 1.6, glow: 0.35,
        stars: 0.9, groundColor: 0x1f2a22, fog: 0.02,
      };
    case 'space':
      return {
        ...base, zenith: 0x02030a, horizon: 0x0d1030, nadir: 0x02030a, stars: 1, groundColor: 0x1c1c24, fog: 0.02,
      };
  }
}

/** Convert 0xRRGGBB to [r, g, b] in 0..1 (no colour-space conversion). */
export function hexToRgb(hex: number): [number, number, number] {
  return [((hex >> 16) & 255) / 255, ((hex >> 8) & 255) / 255, (hex & 255) / 255];
}

// ---------------------------------------------------------------------------------------------- clay view

export type ClayMode = 'clay' | 'part' | 'normals';
export const CLAY_KEY = 'shapewright.clay';
export const CLAY_MODE_KEY = 'shapewright.clayMode';
export const CLAY_MODES: readonly { id: ClayMode; label: string; title: string }[] = [
  { id: 'clay', label: 'Clay', title: 'One neutral matte colour, shaded by face direction' },
  { id: 'part', label: 'By part', title: 'A pastel colour per part (the outliner dot colours); per block type where parts are unknown' },
  { id: 'normals', label: 'Normals', title: 'Face direction as colour (red X, green Y, blue Z)' },
];
/** neutral grey-beige */
export const CLAY_BASE = 0xcfc6b8;
/** Shader index of a clay mode (0 = off). */
export const CLAY_MODE_INDEX: Record<ClayMode, number> = { clay: 1, part: 2, normals: 3 };

export function parseClayMode(raw: string | null | undefined): ClayMode {
  return raw === 'part' || raw === 'normals' || raw === 'clay' ? raw : 'clay';
}

export function parseClayOn(raw: string | null | undefined): boolean {
  return raw === '1' || raw === 'true';
}

/**
 * Brightness of a face by its normal: top lightest, the two side pairs mid (X a bit darker than Z), bottom darkest.
 * Same numbers as the mesher's baked shading (mesh.ts FACE_SHADE), so clay reads like the textured view.
 */
export function clayShade(nx: number, ny: number, nz: number): number {
  const ax = Math.abs(nx), ay = Math.abs(ny), az = Math.abs(nz);
  if (ay >= ax && ay >= az) return ny >= 0 ? 1 : 0.5;
  return ax >= az ? 0.72 : 0.86;
}

/** Lighten a colour towards white (pastel). */
export function pastel(hex: number, k = 0.35): number {
  return mixHex(hex, 0xffffff, k);
}

/** Clay colour of a part (MAIN = -1): the outliner's dot colour, made pastel. */
export function partClayColor(label: number): number {
  return pastel(defaultLabelColor(label));
}

/** Clay colour of a block-palette index (no parts known): distinct pastel hues by golden angle. */
export function blockClayColor(index: number): number {
  if (index <= 0) return CLAY_BASE;
  const h = ((index * 137.508) % 360) / 360;
  return hslToHex(h, 0.5, 0.72);
}

/**
 * Colour per mesh id for "By part": cell meshes carry label + 2, so they get the part colours; block-grid meshes carry
 * palette indices and get one colour per block type.
 */
export function clayIdColors(kind: 'label' | 'palette', count: number): Uint32Array {
  const out = new Uint32Array(Math.max(0, count));
  for (let id = 1; id < out.length; id++) out[id] = kind === 'label' ? partClayColor(id - 2) : blockClayColor(id);
  return out;
}

export const MAX_CLAY_BOXES = 32;

/**
 * Part boxes (each part's box, then the main shape's last, hi inclusive) -> at most MAX_CLAY_BOXES part boxes with
 * their colours. Later parts win where boxes overlap; voxels outside every box are the main shape.
 */
export function clayBoxes(boxes: readonly ({ lo: readonly number[]; hi: readonly number[] } | null)[] | null):
  { lo: [number, number, number]; hi: [number, number, number]; color: number }[] {
  if (!boxes || boxes.length < 2) return [];
  const out: { lo: [number, number, number]; hi: [number, number, number]; color: number }[] = [];
  for (let i = 0; i < boxes.length - 1 && out.length < MAX_CLAY_BOXES; i++) {
    const b = boxes[i];
    if (!b || b.lo.length < 3 || b.hi.length < 3) continue;
    out.push({ lo: [b.lo[0], b.lo[1], b.lo[2]], hi: [b.hi[0], b.hi[1], b.hi[2]], color: partClayColor(i) });
  }
  return out;
}

/** Number of distinct part colours available (MAIN + 16 parts); exported for the legend. */
export const PART_COLOR_COUNT = DEFAULT_LABEL_COLORS.length;

// ---------------------------------------------------------------------------------------------- misc

function clamp(v: number, lo: number, hi: number): number { return v < lo ? lo : v > hi ? hi : v; }

function smoothstep(a: number, b: number, x: number): number {
  const t = clamp((x - a) / (b - a), 0, 1);
  return t * t * (3 - 2 * t);
}

function hslToHex(h: number, s: number, l: number): number {
  const k = (n: number): number => (n + h * 12) % 12;
  const a = s * Math.min(l, 1 - l);
  const f = (n: number): number => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1)));
  return (Math.round(f(0) * 255) << 16) | (Math.round(f(8) * 255) << 8) | Math.round(f(4) * 255);
}
