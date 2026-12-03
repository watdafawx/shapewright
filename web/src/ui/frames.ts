// Turn a document-worker view into the Frame the viewport shows.

import type { ViewData } from '../worker/docProtocol';
import type { Frame } from './client';

export function frameOf(v: ViewData, roundTrip = 0): Frame {
  return { stage: 'full', final: true, mode: 'full', mesh: v.mesh, gridPalette: v.gridPalette, stats: v.stats, roundTrip };
}
