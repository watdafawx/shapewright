// One small line icon per modifier, so the picker and the stack read at a glance. Registered into the shared icon set as `mod-<kind>`.

import type { ModKind } from '../gen/types';
import { registerIcons } from './dom';

export const MOD_ICON_PATHS: Record<ModKind, string> = {
  mirror: '<path d="M12 3v18" stroke-dasharray="2 2"/><path d="m8 7-5 5 5 5V7Z"/><path d="m16 7 5 5-5 5V7Z"/>',
  array: '<rect x="2" y="8" width="5" height="8" rx="1"/><rect x="9.5" y="8" width="5" height="8" rx="1"/><rect x="17" y="8" width="5" height="8" rx="1"/>',
  radial: '<circle cx="12" cy="12" r="2"/><circle cx="12" cy="4" r="1.6"/><circle cx="20" cy="12" r="1.6"/><circle cx="12" cy="20" r="1.6"/><circle cx="4" cy="12" r="1.6"/>',
  extrude: '<rect x="5" y="12" width="14" height="9" rx="1"/><path d="M12 10V3M8.5 6.5 12 3l3.5 3.5"/>',
  hollow: '<rect x="3" y="3" width="18" height="18" rx="2"/><rect x="8" y="8" width="8" height="8" rx="1" stroke-dasharray="2 2"/>',
  smooth: '<path d="M3 19h4v-4h4v-4h4V7h6" opacity=".4"/><path d="M3 19c7 0 7-14 18-14"/>',
  stretch: '<path d="M3 12h18"/><path d="M7 8l-4 4 4 4M17 8l4 4-4 4"/>',
  taper: '<path d="M4 21h16L15 3H9z"/>',
  twist: '<path d="M7 3c0 6 10 6 10 12v6"/><path d="M17 3c0 6-10 6-10 12v6"/>',
  bend: '<path d="M4 20v-6a10 10 0 0 1 10-10h6"/><path d="M9 20v-4a6 6 0 0 1 6-6h5"/>',
  shear: '<path d="M8 5h14l-6 14H2z"/>',
  wave: '<path d="M2 12c2.5-7 5-7 7.5 0s5 7 7.5 0c1-3 3-5 5-3"/>',
  grow: '<rect x="8" y="8" width="8" height="8" rx="1"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3"/>',
  noise: '<path d="M3 15l3-4 3 5 3-8 3 7 3-3 3 2"/><path d="M5 20h.01M12 20h.01M19 20h.01"/>',
  decimate: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1" opacity=".3" stroke-dasharray="2 2"/><rect x="3" y="14" width="7" height="7" rx="1" opacity=".3" stroke-dasharray="2 2"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
};

registerIcons(Object.fromEntries(Object.entries(MOD_ICON_PATHS).map(([k, v]) => [`mod-${k}`, v])));

export const modIconName = (k: ModKind): string => `mod-${k}`;
