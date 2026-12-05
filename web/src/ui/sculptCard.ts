// Floating cheat-sheet in the 3D view while sculpt-editing: how to select faces, regions and loops.
// Collapsible; the collapsed state is remembered.

import { h, lsGet, lsSet } from './dom';

export interface CardRow { keys: string; text: string }

export const SCULPT_CARD_ROWS: readonly CardRow[] = [
  { keys: 'Click', text: 'Select one face' },
  { keys: 'Alt+click', text: 'Select the whole flat face (connected, same side)' },
  { keys: 'Shift+click', text: 'Add to / remove from the selection' },
  { keys: 'Drag', text: 'Box-select faces' },
  { keys: 'Ctrl+click', text: 'Select the loop round the part' },
  { keys: 'A', text: 'All faces / none' },
  { keys: 'E', text: 'Extrude (type a distance, Enter applies, - carves)' },
  { keys: 'I / B', text: 'Inset / Bevel the selection' },
  { keys: 'S / G', text: 'Scale selection / Move soft: the surface around follows (X Y Z axis, type a value, wheel = falloff radius)' },
];

const KEY = 'shapewright.sculptCard';

export class SculptCard {
  readonly el = h('div', { class: 'sculpt-card', role: 'region', 'aria-label': 'Sculpt selection tips', hidden: true });
  private body = h('div', { class: 'sc-body' });
  private toggle = h('button', { class: 'sc-head', type: 'button', 'aria-expanded': 'true', title: 'Show or hide the selection tips' });
  private collapsed = lsGet(KEY) === 'collapsed';

  constructor() {
    for (const r of SCULPT_CARD_ROWS) this.body.append(h('div', { class: 'sc-row' }, h('kbd', null, r.keys), h('span', null, r.text)));
    this.toggle.addEventListener('click', () => { this.collapsed = !this.collapsed; lsSet(KEY, this.collapsed ? 'collapsed' : 'open'); this.sync(); });
    this.el.append(this.toggle, this.body);
    this.sync();
  }

  show(on: boolean): void { this.el.hidden = !on; }

  private sync(): void {
    this.body.hidden = this.collapsed;
    this.toggle.setAttribute('aria-expanded', String(!this.collapsed));
    this.toggle.textContent = this.collapsed ? 'Selection tips ▸' : 'Selection tips ▾';
  }
}
