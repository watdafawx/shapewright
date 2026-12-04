// "Palette from schematic": count the blocks of an imported schematic in the worker, turn them into a weighted palette
// (applied like any palette change: one undo step) and into five theme slots (offered in the Designers / Rooms theme
// pickers as "From schematic: <name>"). The logic lives in palette/fromSchematic.ts; this file is the glue.

import { blocks } from '../palette';
import { paletteFromCounts, rolesFromCounts } from '../palette/fromSchematic';
import type { Ctx } from './ctx';
import { toast } from './dom';

export interface SchematicTheme { name: string; blocks: string[] }

/** Themes made from schematics this session, newest first (not saved: the schematic is the source of truth). */
const recent: SchematicTheme[] = [];
const MAX_RECENT = 6;

export function schematicThemes(): readonly SchematicTheme[] { return recent; }

function remember(t: SchematicTheme): void {
  const i = recent.findIndex((x) => x.name === t.name);
  if (i >= 0) recent.splice(i, 1);
  recent.unshift(t);
  if (recent.length > MAX_RECENT) recent.length = MAX_RECENT;
}

/**
 * Extract a palette and theme roles from the schematic registered in the worker under `name`, set the project palette and
 * remember the theme. `label` is the name shown to the user (defaults to `name`). Toasts its own errors; true on success.
 */
export async function paletteFromSchematic(ctx: Ctx, name: string, label: string = name): Promise<boolean> {
  try {
    if (blocks.length === 0) throw new Error('the block catalog is not loaded yet');
    const counts = await ctx.client.schematicCounts(name);
    if (!counts) throw new Error('schematic not found');
    if (counts.total === 0) throw new Error('it has no blocks');
    const pal = paletteFromCounts(counts, blocks);
    if (pal.entries.length === 0) throw new Error('none of its blocks are full blocks in the catalog');
    ctx.store.update((s) => {
      s.palette = { entries: pal.entries.map((e) => ({ block: e.block, weight: e.weight })), pattern: pal.pattern, band: s.palette.band };
    }, { label: `Palette from schematic: ${label}` });
    const roles = rolesFromCounts(counts, blocks);
    if (roles) remember({ name: label, blocks: [...roles] });
    const pct = counts.total ? Math.round((pal.covered / counts.total) * 100) : 0;
    const dropped = pal.dropped.length ? `, ${pal.dropped.length} other block type${pal.dropped.length === 1 ? '' : 's'} left out` : '';
    toast(`Palette from ${label}: ${pal.entries.length} blocks, ${pct}% of its blocks${dropped}.${roles ? ' Theme roles are in the Designers / Rooms theme list.' : ''}`, 'ok', 5000);
    return true;
  } catch (e) {
    toast(`Could not make a palette from ${label}: ${(e as Error).message}`, 'error', 6000);
    return false;
  }
}
