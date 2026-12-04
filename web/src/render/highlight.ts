// Pure block matching for the viewer's "show where this block is used" highlight. No three, no DOM.
//
// A query is a block id ("oak_planks", "minecraft:oak_planks") or a full state ("minecraft:oak_stairs[facing=north]").
//   - plain id            -> every palette entry with that id, whatever its properties; when the id is a full block
//                            (planks, stone, bricks...) its family too: _stairs, _slab, _wall, _fence, _fence_gate,
//                            _button, _pressure_plate, _sign...
//   - id with properties  -> entries with that id whose properties include every listed one
// Palette entries are blockstate strings as in BlockGrid.palette. Index 0 (air) never matches.

/** Suffixes of the shaped variants that belong to a full block ("oak" + "_stairs"). */
export const FAMILY_SUFFIXES: readonly string[] = [
  '_stairs', '_slab', '_wall', '_fence', '_fence_gate', '_button', '_pressure_plate',
];

export interface ParsedState { ns: string; path: string; props: [string, string][] }

export function parseState(state: string): ParsedState {
  const br = state.indexOf('[');
  const id = (br >= 0 ? state.slice(0, br) : state).trim();
  const colon = id.indexOf(':');
  const ns = colon >= 0 ? id.slice(0, colon) : 'minecraft';
  const path = colon >= 0 ? id.slice(colon + 1) : id;
  const props: [string, string][] = [];
  if (br >= 0) {
    const end = state.lastIndexOf(']');
    const body = state.slice(br + 1, end > br ? end : undefined);
    for (const part of body.split(',')) {
      const eq = part.indexOf('=');
      if (eq > 0) props.push([part.slice(0, eq).trim(), part.slice(eq + 1).trim()]);
    }
  }
  return { ns, path, props };
}

/** Names that a full block's shaped variants are built on: oak_planks -> oak; stone_bricks -> stone_brick; quartz_block -> quartz. */
export function familyStems(path: string): string[] {
  const stems = new Set<string>([path]);
  if (path.endsWith('_planks')) stems.add(path.slice(0, -'_planks'.length));
  if (path.endsWith('_block')) stems.add(path.slice(0, -'_block'.length));
  if (path.endsWith('s') && !path.endsWith('ss')) stems.add(path.slice(0, -1));
  if (path.endsWith('_tiles')) stems.add(path.slice(0, -'_tiles'.length) + '_tile');
  return [...stems];
}

/** All paths in a full block's family (the block itself is not included). */
export function familyPaths(path: string): Set<string> {
  const out = new Set<string>();
  for (const stem of familyStems(path)) for (const suf of FAMILY_SUFFIXES) out.add(stem + suf);
  out.delete(path);
  return out;
}

/** Palette indices (as a Uint8Array flag per index) matched by any of the queries. Queries that are empty are ignored. */
export function matchPalette(palette: readonly string[], queries: Iterable<string>): Uint8Array {
  const flags = new Uint8Array(palette.length);
  const plain = new Map<string, Set<string>>(); // "ns:path" -> family paths (same ns)
  const withProps: ParsedState[] = [];
  for (const q of queries) {
    if (!q) continue;
    const p = parseState(q);
    if (p.props.length > 0) withProps.push(p);
    else plain.set(`${p.ns}:${p.path}`, familyPaths(p.path));
  }
  if (plain.size === 0 && withProps.length === 0) return flags;
  const wanted = new Set<string>();
  for (const [id, fam] of plain) {
    wanted.add(id);
    const ns = id.slice(0, id.indexOf(':'));
    for (const f of fam) wanted.add(`${ns}:${f}`);
  }
  for (let i = 1; i < palette.length; i++) {
    const st = palette[i];
    const e = parseState(st);
    if (wanted.has(`${e.ns}:${e.path}`)) { flags[i] = 1; continue; }
    for (const q of withProps) {
      if (q.ns !== e.ns || q.path !== e.path) continue;
      let ok = true;
      for (const [k, v] of q.props) { if (!e.props.some(([ek, ev]) => ek === k && ev === v)) { ok = false; break; } }
      if (ok) { flags[i] = 1; break; }
    }
  }
  return flags;
}

/** What highlightBlocks accepts: palette indices, or block ids / states to match against the palette. */
export type HighlightSpec = ReadonlySet<number> | readonly string[] | null;

/** Flags per palette index for a spec (null / empty array / empty set -> null = no highlight). */
export function flagsFor(palette: readonly string[], spec: HighlightSpec): Uint8Array | null {
  if (!spec) return null;
  if (Array.isArray(spec)) {
    if (spec.length === 0) return null;
    return matchPalette(palette, spec as readonly string[]);
  }
  const set = spec as ReadonlySet<number>;
  if (set.size === 0) return null;
  const flags = new Uint8Array(palette.length);
  for (const i of set) if (i > 0 && i < flags.length) flags[i] = 1;
  return flags;
}
