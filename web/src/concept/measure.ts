/**
 * Numbers a model cannot guess: how big each shape really is once built, where it ends up, and whether a part
 * floats free of everything else. Each shape is built alone (single block, no parts) and its bounding box is
 * moved to where the spec places it. Bounding boxes are coarse (a ring's hole counts as filled), so "floating"
 * is only reported for a clear gap.
 */

import type { ShapeParams } from '../gen/types';
import { buildConcept } from './build';
import type { ConceptSpec } from './spec';

export interface Box { min: [number, number, number]; max: [number, number, number] }
export interface PartMeasure {
  /** "main" or "part 3" */
  label: string;
  type: string;
  operation: string;
  box: Box;
  /** UNITE parts that sit clear of everything built before them: blocks of empty space (null = touching) */
  gap: number | null;
  repeat: number;
  empty: boolean;
}

function alone(spec: ConceptSpec, shape: ShapeParams): Box | null {
  const lone: ConceptSpec = {
    ...spec, shape: { ...shape, parts: [] }, post: [],
    palette: { entries: [{ block: 'minecraft:stone', weight: 1 }], pattern: 'RANDOM', band: 4 },
  };
  const g = buildConcept(lone).grid;
  if (g.voxels.length === 0) return null;
  // the grid is cropped to its solid blocks; origin is in the shape's own coordinates
  return { min: [g.origin[0], g.origin[1], g.origin[2]], max: [g.origin[0] + g.size[0] - 1, g.origin[1] + g.size[1] - 1, g.origin[2] + g.size[2] - 1] };
}

function gapBetween(a: Box, b: Box): number {
  let worst = -Infinity;
  for (let i = 0; i < 3; i++) worst = Math.max(worst, b.min[i] - a.max[i] - 1, a.min[i] - b.max[i] - 1);
  return worst;
}

export function measureSpec(spec: ConceptSpec): PartMeasure[] {
  const out: PartMeasure[] = [];
  const main = alone(spec, spec.shape);
  const solids: Box[] = [];
  out.push({ label: 'main', type: spec.shape.type, operation: 'UNITE', box: main ?? { min: [0, 0, 0], max: [0, 0, 0] }, gap: null, repeat: 1, empty: !main });
  if (main) solids.push(main);
  spec.shape.parts.forEach((p, i) => {
    const b = alone(spec, p.shape);
    if (!b) { out.push({ label: `part ${i + 1}`, type: p.shape.type, operation: p.operation, box: { min: [p.x, p.y, p.z], max: [p.x, p.y, p.z] }, gap: null, repeat: p.repeat, empty: true }); return; }
    const placed: Box = { min: [b.min[0] + p.x, b.min[1] + p.y, b.min[2] + p.z], max: [b.max[0] + p.x, b.max[1] + p.y, b.max[2] + p.z] };
    let gap: number | null = null;
    if (p.operation === 'UNITE' && p.repeat <= 1 && solids.length) {
      const g = Math.min(...solids.map((s) => gapBetween(s, placed)));
      if (g > 0) gap = g;
    }
    out.push({ label: `part ${i + 1}`, type: p.shape.type, operation: p.operation, box: placed, gap, repeat: p.repeat, empty: false });
    if (p.operation === 'UNITE') solids.push(placed);
  });
  return out;
}

const range = (lo: number, hi: number): string => `${lo}..${hi}`;

/** The measurements as text for a model (one line per shape). */
export function measureText(spec: ConceptSpec): string {
  return measureSpec(spec).map((m) => {
    const where = `x ${range(m.box.min[0], m.box.max[0])}, y ${range(m.box.min[1], m.box.max[1])}, z ${range(m.box.min[2], m.box.max[2])}`;
    const note = m.empty ? ' EMPTY: builds nothing (check size and values)'
      : m.gap !== null ? ` FLOATING: ${m.gap} block${m.gap === 1 ? '' : 's'} of empty space from the rest; move it until it touches`
        : '';
    const rep = m.repeat > 1 ? ` (x${m.repeat} around the axis; box is the first copy)` : '';
    return `${m.label} ${m.type} ${m.operation}: ${where}${rep}${note}`;
  }).join('\n');
}
