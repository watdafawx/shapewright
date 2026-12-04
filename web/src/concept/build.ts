/**
 * Builds a ConceptSpec into a BlockGrid: generate the shape, paint it with the palette, run the detail passes.
 * Pure (no DOM, no worker): the same call works in a worker, in the UI thread and in tests.
 */

import { generate } from '../gen/index';
import type { BlockGrid, GenOptions } from '../gen/types';
import { applyPalette, createPalette } from '../palette';
import { placeLights, scatterBlocks, trimEdges } from '../tools';
import type { ConceptSpec } from './spec';

/** Blocks further than this from the anchor are dropped (keeps a bad spec from allocating a huge grid). */
export const MAX_AXIS = 300;

export interface BuildResult {
  grid: BlockGrid;
  /** blocks changed by each detail pass, in order */
  postCounts: number[];
}

export function buildConcept(spec: ConceptSpec, options: GenOptions = {}): BuildResult {
  const res = generate(spec.shape, { maxAxis: MAX_AXIS, ...options });
  const pal = createPalette(spec.palette.entries.map((e) => ({ block: e.block, weight: e.weight })), spec.palette.pattern, spec.palette.band);
  let grid = applyPalette(res, pal, spec.seed, { partBlocks: spec.shape.parts.map((p) => p.block) });
  const postCounts: number[] = [];
  for (const op of spec.post) {
    const r = op.op === 'scatter'
      ? scatterBlocks(grid, { from: op.from, to: op.to, chance: op.chance, seed: op.seed })
      : op.op === 'trimEdges'
        ? trimEdges(grid, { from: op.from, trim: op.trim, mode: op.mode })
        : placeLights(grid, { block: op.block, spacing: op.spacing, faces: op.faces, from: op.from });
    grid = r.grid;
    postCounts.push(r.count);
  }
  return { grid, postCounts };
}
