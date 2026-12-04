// Features the web editor has that Shapewright mod versions before 5.14.0 ignore (in an EBS1 share code or a design
// file). 5.14.0 and later read them all. Used to warn at export time. Pure.

import type { Modifier, ShapeParams } from '../gen/types';

const some = (mods: Modifier[] | undefined, f: (m: Modifier) => boolean): boolean => !!mods && mods.some(f);

/** Names of the web-only features this shape (main, parts, groups) uses, in a stable order. Empty = the mod reads it fully. */
export function webOnlyFeatures(p: ShapeParams): string[] {
  const shapes = [p, ...p.parts.map((q) => q.shape)];
  const groups = p.groups ?? [];
  const found = new Set<string>();
  for (const s of shapes) {
    if (some(s.mods, (m) => m.kind !== 'extrude')) found.add('modifiers');
    if (some(s.mods, (m) => m.kind === 'extrude')) found.add('extrude');
    if (s.type === 'SCULPT') found.add('sculpt shapes');
    if (s.mirror && Object.keys(s.mirror).length) found.add('mirror');
    if (s.hidden) found.add('hidden shapes');
  }
  if (groups.length) found.add('groups');
  for (const g of groups) {
    if (some(g.mods, (m) => m.kind !== 'extrude')) found.add('modifiers');
    if (some(g.mods, (m) => m.kind === 'extrude')) found.add('extrude');
    if (g.mirror && Object.keys(g.mirror).length) found.add('mirror');
    if (g.hidden) found.add('hidden shapes');
    if ((g.rx ?? 0) !== 0 || (g.ry ?? 0) !== 0 || (g.rz ?? 0) !== 0) found.add('group rotation');
    if (g.pivot) found.add('group pivots');
  }
  const order = ['modifiers', 'extrude', 'sculpt shapes', 'mirror', 'hidden shapes', 'groups', 'group rotation', 'group pivots'];
  return order.filter((k) => found.has(k));
}

/** One line for the export panel, or '' when nothing is lost. */
export function webOnlyWarning(p: ShapeParams): string {
  const f = webOnlyFeatures(p);
  return f.length ? `Needs Shapewright 5.14.0 or newer; older versions ignore: ${f.join(', ')}.` : '';
}
