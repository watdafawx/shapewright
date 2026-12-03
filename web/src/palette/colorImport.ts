/**
 * Colour palette text import: hex lists, Coolors URLs, Lospec .hex / palette-list URLs, GIMP .gpl.
 * Only colour values are read. Lospec slugs are resolved with a network fetch (`importColors`).
 */

import { hexToRgb, rgbToHex } from './fromColors.js';

export type ColorInputFormat = 'hex-list' | 'coolors' | 'gpl' | 'lospec-slug';

export interface ParsedColors {
  format: ColorInputFormat;
  /** '#rrggbb' lowercase, deduplicated, in input order. Empty for an unresolved Lospec slug. */
  colors: string[];
  name?: string;
  /** Set for Lospec palette-list URLs / slugs that still need `importColors` to fetch the colours. */
  lospecSlug?: string;
  /** Number of tokens that were not colours (ignored). */
  ignored: number;
}

export class ColorImportError extends Error {}

const HEX6 = /^[0-9a-fA-F]{6}$/;
const SLUG = /^[a-z0-9][a-z0-9._-]*$/i;

function uniq(list: string[]): string[] {
  return [...new Set(list)];
}

function tokenToHex(tok: string): string | null {
  let t = tok.trim().replace(/^0x/i, '#');
  if (!t) return null;
  if (t.startsWith('#')) {
    t = t.slice(1);
    if (/^[0-9a-fA-F]{8}$/.test(t)) t = t.slice(0, 6); // #rrggbbaa: drop alpha
    else if (!/^[0-9a-fA-F]{3}$|^[0-9a-fA-F]{6}$/.test(t)) return null;
  } else if (!HEX6.test(t)) return null; // bare colours need all six digits ("abc" is a word, "#abc" a colour)
  const rgb = hexToRgb(t);
  return rgb === null ? null : rgbToHex(rgb);
}

/** Lospec slug from a palette-list URL or a bare slug (strips .json/.hex/.gpl/.png ... extensions and queries). */
export function lospecSlugOf(text: string): string | null {
  const t = text.trim();
  const m = /lospec\.com\/palette-list\/([a-z0-9][a-z0-9._-]*)/i.exec(t);
  const raw = m ? m[1] : (!/\s/.test(t) && SLUG.test(t) ? t : null);
  if (!raw) return null;
  const slug = raw.replace(/\.(json|hex|gpl|png|txt|ase|aseprite|pal|ase)$/i, '').toLowerCase();
  return slug || null;
}

function parseCoolors(text: string): string[] | null {
  const m = /coolors\.co\/(?:palette\/|pal\/|palettes\/)?([0-9a-fA-F]{6}(?:-[0-9a-fA-F]{6})*)/i.exec(text);
  if (!m) return null;
  return m[1].split('-').map((h) => `#${h.toLowerCase()}`);
}

function parseGpl(text: string): { colors: string[]; name?: string } | null {
  if (!/^\s*GIMP Palette/i.test(text)) return null;
  const colors: string[] = [];
  let name: string | undefined;
  for (const line of text.split(/\r?\n/).slice(1)) {
    const l = line.trim();
    if (!l || l.startsWith('#')) continue;
    const nm = /^Name:\s*(.+)$/i.exec(l);
    if (nm) { name = nm[1].trim(); continue; }
    if (/^Columns:/i.test(l)) continue;
    const c = /^(\d{1,3})\s+(\d{1,3})\s+(\d{1,3})(?:\s|$)/.exec(l);
    if (!c) continue;
    const [r, g, b] = [Number(c[1]), Number(c[2]), Number(c[3])];
    if (r > 255 || g > 255 || b > 255) continue;
    colors.push(rgbToHex((r << 16) | (g << 8) | b));
  }
  return { colors, name };
}

/**
 * Parse colours from text. Accepts space / comma / semicolon / newline separated hex (#abc, #aabbcc, aabbcc,
 * Lospec .hex file text), Coolors URLs and dash lists ("264653-2a9d8f-..."), GIMP .gpl text, and Lospec
 * palette-list URLs or slugs (returned with `lospecSlug` and no colours: call `importColors` to fetch them).
 * Throws ColorImportError with a readable message when nothing usable is found.
 */
export function parseColorInput(text: string): ParsedColors {
  const src = text.trim();
  if (!src) throw new ColorImportError('Paste some colours first: a hex list, a Coolors link, a .hex or .gpl file.');

  const gpl = parseGpl(src);
  if (gpl) {
    const colors = uniq(gpl.colors);
    if (colors.length === 0) throw new ColorImportError('The GIMP palette has no colours.');
    return { format: 'gpl', colors, name: gpl.name, ignored: 0 };
  }

  const lospecUrl = /lospec\.com\/palette-list\//i.test(src);
  if (lospecUrl) {
    const slug = lospecSlugOf(src);
    if (!slug) throw new ColorImportError('Could not read the Lospec palette name from that link.');
    return { format: 'lospec-slug', colors: [], lospecSlug: slug, name: slug, ignored: 0 };
  }

  const coolors = parseCoolors(src);
  if (coolors) return { format: 'coolors', colors: uniq(coolors), ignored: 0 };

  // dash list without the domain: 264653-2a9d8f-e9c46a
  if (!/\s/.test(src) && /^[0-9a-fA-F]{6}(-[0-9a-fA-F]{6})+$/.test(src)) {
    return { format: 'coolors', colors: uniq(src.split('-').map((h) => `#${h.toLowerCase()}`)), ignored: 0 };
  }

  const tokens = src.split(/[\s,;]+/).filter(Boolean);
  const colors: string[] = [];
  let ignored = 0;
  for (const tok of tokens) {
    const hex = tokenToHex(tok);
    if (hex) colors.push(hex); else ignored++;
  }
  if (colors.length > 0) return { format: 'hex-list', colors: uniq(colors), ignored };

  // a single word that looks like a Lospec palette name ("sweetie-16")
  if (tokens.length === 1) {
    const slug = lospecSlugOf(src);
    if (slug) return { format: 'lospec-slug', colors: [], lospecSlug: slug, name: slug, ignored: 0 };
  }
  throw new ColorImportError('No colours found. Use hex values like #264653 aabbcc, a Coolors link, or a .hex / .gpl file.');
}

/** Message shown when the Lospec fetch fails. */
export function lospecFailMessage(slug: string): string {
  return `Could not load "${slug}" from Lospec (offline or blocked by the browser). Open https://lospec.com/palette-list/${slug}, copy its hex list and paste it here instead.`;
}

export type Fetcher = (url: string) => Promise<{ ok: boolean; status: number; json(): Promise<unknown> }>;

/** Fetch a Lospec palette by slug: https://lospec.com/palette-list/<slug>.json */
export async function fetchLospecPalette(slug: string, fetcher: Fetcher = (u) => fetch(u)): Promise<{ name: string; colors: string[] }> {
  let data: unknown;
  try {
    const res = await fetcher(`https://lospec.com/palette-list/${encodeURIComponent(slug)}.json`);
    if (!res.ok) {
      throw new ColorImportError(res.status === 404 ? `Lospec has no palette called "${slug}".` : lospecFailMessage(slug));
    }
    data = await res.json();
  } catch (e) {
    if (e instanceof ColorImportError) throw e;
    throw new ColorImportError(lospecFailMessage(slug));
  }
  const o = data as { name?: unknown; colors?: unknown };
  const cols = Array.isArray(o?.colors) ? o.colors : [];
  const colors = uniq(cols.map((c) => (typeof c === 'string' ? tokenToHex(c.startsWith('#') ? c : `#${c}`) : null)).filter((c): c is string => c !== null));
  if (colors.length === 0) throw new ColorImportError(lospecFailMessage(slug));
  return { name: typeof o.name === 'string' && o.name ? o.name : slug, colors };
}

/** parseColorInput plus the Lospec network step. */
export async function importColors(text: string, fetcher?: Fetcher): Promise<ParsedColors> {
  const p = parseColorInput(text);
  if (p.format !== 'lospec-slug' || !p.lospecSlug) return p;
  const r = await fetchLospecPalette(p.lospecSlug, fetcher);
  return { ...p, colors: r.colors, name: r.name };
}
