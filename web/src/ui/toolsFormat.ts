// Pure helpers for the Tools panels: material list text / CSV, filtering, blueprint label layout, block subsets.
// No DOM.

import type { BlockGrid } from '../gen/types';
import { formatState, paletteUsage, parseState, type MaterialEntry, type SheetTile } from '../tools';

export type NameOf = (id: string) => string;

/** "2 × 64 + 5" for a stack count, or just the remainder under one stack. */
export function stackLabel(items: number, stackSize: number): string {
  const s = Math.floor(items / stackSize), r = items % stackSize;
  return s > 0 ? `${s} × ${stackSize}${r ? ` + ${r}` : ''}` : `${r}`;
}

export function materialsText(entries: readonly MaterialEntry[], nameOf: NameOf): string {
  const lines = entries.map((e) => `${e.count.toLocaleString('en-US')} × ${nameOf(e.id)}${e.items !== e.count || e.items >= e.stackSize ? ` (${stackLabel(e.items, e.stackSize)})` : ''}`);
  const total = entries.reduce((t, e) => t + e.count, 0);
  return `${lines.join('\n')}\nTotal: ${total.toLocaleString('en-US')} blocks, ${entries.length} types\n`;
}

const csvCell = (s: string): string => (/[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s);

export function materialsCsv(entries: readonly MaterialEntry[], nameOf: NameOf): string {
  const lines = ['block,name,count,items,stack_size,stacks,remainder'];
  for (const e of entries) lines.push([csvCell(e.block), csvCell(nameOf(e.id)), e.count, e.items, e.stackSize, e.stacks, e.remainder].join(','));
  return lines.join('\n') + '\n';
}

/** Entries whose name or id contains every word of the query. */
export function filterEntries(entries: readonly MaterialEntry[], query: string, nameOf: NameOf): MaterialEntry[] {
  const words = query.trim().toLowerCase().split(/\s+/).filter(Boolean);
  if (words.length === 0) return [...entries];
  return entries.filter((e) => {
    const hay = `${nameOf(e.id)} ${e.block}`.toLowerCase();
    return words.every((w) => hay.includes(w));
  });
}

// ------------------------------------------------------------------------------------------------ blueprint labels

export interface TextOp { text: string; x: number; y: number; align: 'left' | 'right'; bold: boolean }

/** Where to draw "Layer N" and "<count> blocks" for every tile of a layer sheet (the sheet itself carries no text). */
export function sheetTextOps(tiles: readonly SheetTile[]): TextOp[] {
  const out: TextOp[] = [];
  for (const t of tiles) {
    const base = t.label.y + Math.round(t.label.height * 0.72);
    out.push({ text: t.label.title, x: t.label.x + 2, y: base, align: 'left', bold: true });
    out.push({ text: t.label.subtitle, x: t.label.x + t.width - 2, y: base, align: 'right', bold: false });
  }
  return out;
}

// ------------------------------------------------------------------------------------------------ block subsets

export const SUBSETS: { id: string; label: string; test?: (id: string) => boolean }[] = [
  { id: 'all', label: 'All full blocks' },
  { id: 'concrete', label: 'Concrete', test: (id) => /_concrete$/.test(id) },
  { id: 'wool', label: 'Wool', test: (id) => /_wool$/.test(id) },
  { id: 'terracotta', label: 'Terracotta', test: (id) => /_terracotta$/.test(id) || id === 'minecraft:terracotta' },
  { id: 'colourful', label: 'Concrete + wool + terracotta', test: (id) => /_(concrete|wool|terracotta)$/.test(id) || id === 'minecraft:terracotta' },
  { id: 'natural', label: 'Natural (stone, wood, ore)', test: (id) => /(stone|granite|diorite|andesite|deepslate|planks|log|sandstone|dirt|ore)$/.test(id) },
];

/** Block ids for a subset name, or undefined for "everything" (the converter then uses the whole catalog). */
export function subsetFor(name: string, catalog: readonly { id: string; shape: string }[]): string[] | undefined {
  const s = SUBSETS.find((x) => x.id === name);
  if (!s || !s.test) return undefined;
  return catalog.filter((b) => b.shape === 'cube' && s.test!(b.id)).map((b) => b.id);
}

// ------------------------------------------------------------------------------------------------ used blocks

/** Distinct blocks in a grid with counts, most used first: block ids, or full blockstates with `byState`. */
export function usedBlocks(grid: BlockGrid, byState: boolean): { id: string; count: number }[] {
  const usage = paletteUsage(grid);
  const m = new Map<string, number>();
  for (let p = 1; p < grid.palette.length; p++) {
    const n = usage[p];
    if (!n) continue;
    const ps = parseState(grid.palette[p]);
    if (/^(minecraft:)?(air|cave_air|void_air)$/.test(ps.id)) continue;
    const key = byState ? formatState(ps.id, ps.props) : ps.id;
    m.set(key, (m.get(key) ?? 0) + n);
  }
  return [...m].map(([id, count]) => ({ id, count })).sort((a, b) => b.count - a.count || (a.id < b.id ? -1 : 1));
}

export function percent(f: number): string {
  const p = f * 100;
  return `${p >= 99.95 && p < 100 ? '99.9' : p.toFixed(p === 100 || p === 0 ? 0 : 1)}%`;
}

/** Inputs accepted by the importers, by file name. */
export function fileKind(name: string): 'schematic' | 'image' | 'obj' | 'mtl' | 'text' | 'unknown' {
  const n = name.toLowerCase();
  if (/\.(nbt|litematic|schem|schematic)$/.test(n)) return 'schematic';
  if (/\.(png|jpe?g|webp|gif|bmp|avif)$/.test(n)) return 'image';
  if (/\.obj$/.test(n)) return 'obj';
  if (/\.mtl$/.test(n)) return 'mtl';
  if (/\.(json|txt)$/.test(n)) return 'text';
  return 'unknown';
}
