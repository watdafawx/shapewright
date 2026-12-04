/**
 * A compact text description of every shape the generators offer, for the model that writes concept specs.
 * Built from specs.json so it can never drift from the real parameters. Pure, no DOM.
 */

import { specs } from '../gen/params';
import type { ParamSpec, ShapeSpec } from '../gen/types';

/** Shapes a model should not pick: they need data we do not give it. */
export const HIDDEN_SHAPES = new Set(['SCHEMATIC']);

/** Parameters shared by (nearly) every shape: modifiers, anchoring, build flags. Listed once, not per shape. */
export function commonKeys(list: readonly ShapeSpec[] = specs): Set<string> {
  const n = new Map<string, number>();
  for (const s of list) for (const p of s.params) n.set(p.key, (n.get(p.key) ?? 0) + 1);
  const out = new Set<string>();
  for (const [k, c] of n) if (c >= list.length * 0.8) out.add(k);
  return out;
}

function num(v: number): string {
  return Number.isInteger(v) ? String(v) : String(+v.toFixed(3));
}

function paramText(p: ParamSpec): string {
  if (p.options.length > 0) return `${p.key}={${p.options.map((o, i) => `${i}:${o}`).join(',')}}=${num(p.default)}`;
  return `${p.key}[${num(p.min)}..${num(p.max)}]=${num(p.default)}`;
}

/** One line per shape: NAME (size N, orientation, hollowable) key[min..max]=default ... */
export function shapeLines(): string[] {
  const common = commonKeys();
  const lines: string[] = [];
  for (const s of specs) {
    if (HIDDEN_SHAPES.has(s.name)) continue;
    const own = s.params.filter((p) => !common.has(p.key));
    lines.push(`${s.name} (size ${s.defaultSize}, ${s.orientation.toLowerCase()}${s.hollowable ? ', hollowable' : ''}): ${own.map(paramText).join(' ')}`);
  }
  return lines;
}

/** The modifier / anchor parameters every shape accepts. */
export function commonLines(): string[] {
  const common = commonKeys();
  const first = specs.find((s) => s.name === 'BOX') ?? specs[0];
  return first.params.filter((p) => common.has(p.key)).map(paramText);
}

/** The whole catalog as one block of text (cache this in the prompt: it does not change per request). */
export function catalogText(): string {
  return ['SHAPES', ...shapeLines(), '', 'MODIFIERS (any shape)', commonLines().join(' ')].join('\n');
}
