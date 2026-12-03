// Size and tiling tools of the Designers: fit to a size, tile, runner, corner piece and quadrant mirror.
// Each one replaces the active design with a derived one (one undo step); settings changes regenerate it again.

import { cornerPiece, fitToSize, mirrorQuadrant, runner, tile, type Corner, type Designed } from '../designers';
import type { DesignerModel } from './designerState';
import { h, icon, toast } from './dom';
import { checkField, fieldRow, helpLine, numField, segField } from './form';

/** Derived designs stay under the grid limit the editor and the exporter accept. */
export const MAX_DESIGN_CELLS = 1 << 20;

/** A derived design, or the reason it cannot be made. Pure: no DOM. */
export function derive(make: () => Designed): { ok: true; design: Designed } | { ok: false; error: string } {
  try {
    const d = make();
    if (d.width * d.height > MAX_DESIGN_CELLS) { const side = Math.floor(Math.sqrt(MAX_DESIGN_CELLS)); return { ok: false, error: `That would be ${d.width} × ${d.height} cells; the limit is about ${side} × ${side}` }; }
    return { ok: true, design: d };
  } catch (e) { return { ok: false, error: (e as Error).message }; }
}

export function applyDerived(model: DesignerModel, label: string, make: () => Designed): boolean {
  const r = derive(make);
  if (!r.ok) { toast(`${label} failed: ${r.error}`, 'error', 5000); return false; }
  model.setDesign(r.design);
  toast(`${label}: ${r.design.width} × ${r.design.height}`, 'ok', 2600);
  return true;
}

export function sizeSection(model: DesignerModel): { el: HTMLElement; sync(): void } {
  const go = (label: string, ic: string, title: string, fn: () => void, primary = false): HTMLButtonElement =>
    h('button', { class: `btn${primary ? ' primary' : ''}`, type: 'button', title, onClick: fn }, icon(ic, 14), h('span', null, label));

  // fit to size: from the settings, any size
  const fitW = numField('Width', { value: 41, min: 5, max: 1000 });
  const fitH = numField('Height', { value: 41, min: 5, max: 1000 });
  const fitMirror = checkField('Mirror alternate tiles', true, 'Flip every second tile so the edges meet without seams');
  const fitBorder = checkField('Frame', true, 'One-cell trim frame around the result');
  const fit = go('Fit to size', 'fit', 'Build exactly this size from the current style and settings (whole tiles, stretched edge, frame)', () =>
    applyDerived(model, 'Fit to size', () => fitToSize(model.cfgs[model.tab], fitW.get(), fitH.get(), { mirrorAlternate: fitMirror.get(), border: fitBorder.get() })), true);

  // tile the current design
  const nx = numField('Across', { value: 2, min: 1, max: 32 });
  const ny = numField('Down', { value: 2, min: 1, max: 32 });
  const gap = numField('Gap', { value: 0, min: 0, max: 16, title: 'Cells of Trim between the tiles' });
  const tMirror = checkField('Mirror alternate tiles', true, 'Flip every second tile so the edges meet without seams');
  const tl = go('Tile', 'copy', 'Repeat the current design (painting included)', () =>
    applyDerived(model, 'Tile', () => tile(model.design, nx.get(), ny.get(), { mirrorAlternate: tMirror.get(), gap: gap.get() })));

  // runner
  const len = numField('Length', { value: 80, min: 5, max: 1024 });
  const rn = go('Make runner', 'arrowRight', 'Stretch a rug or hallway runner along its long side; the caps stay and the middle repeats', () =>
    applyDerived(model, 'Runner', () => runner(model.design, len.get())));

  // corner piece / quadrant
  const corner = segField<Corner>('Corner', [{ value: 'NW', label: 'NW' }, { value: 'NE', label: 'NE' }, { value: 'SW', label: 'SW' }, { value: 'SE', label: 'SE' }], 'NW');
  const pw = numField('Piece W', { value: 0, min: 0, max: 1000, title: '0 = half the width' });
  const ph = numField('Piece H', { value: 0, min: 0, max: 1000, title: '0 = half the height' });
  const piece = (): { w: number; h: number } | undefined => { const w = pw.get(), hh = ph.get(); return w > 0 && hh > 0 ? { w: Math.min(w, model.design.width), h: Math.min(hh, model.design.height) } : undefined; };
  const crop = go('Crop corner', 'slice', 'Keep only this corner piece', () => applyDerived(model, 'Corner piece', () => cornerPiece(model.design, corner.get(), piece())));
  const mirror = go('Mirror quadrant', 'mirror', 'Take the top-left piece and mirror it into a full symmetric design', () =>
    applyDerived(model, 'Mirror quadrant', () => mirrorQuadrant(cornerPiece(model.design, 'NW', piece()))));

  const el = h('div', { class: 'stack' },
    h('h4', { class: 'sub2 first' }, 'Fit to size'), fieldRow(fitW, fitH), fitMirror.el, fitBorder.el, fit,
    h('h4', { class: 'sub2' }, 'Tile'), fieldRow(nx, ny, gap), tMirror.el, tl,
    h('h4', { class: 'sub2' }, 'Runner'), len.el, rn,
    h('h4', { class: 'sub2' }, 'Corner piece'), corner.el, fieldRow(pw, ph), h('div', { class: 'btn-row' }, crop, mirror),
    helpLine('Fit to size builds from the settings (painting is dropped). Tile, runner and corner work on the design as it is now. Each is one undo step; changing a setting regenerates the design.'));
  return { el, sync(): void { /* the controls are independent of the design */ } };
}
