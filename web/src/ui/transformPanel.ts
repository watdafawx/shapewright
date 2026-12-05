// The Transform section of the Properties panel: exact Scale X / Y / Z (the object's Stretch, or a linked object's instance scale),
// Lock proportions, exact Dimensions in blocks, Reset, and for a multi-selection a typed Rotate / Scale about the shared pivot.
// The doing lives in PartGizmo (typed transforms) and ui/scaleLogic.ts / ui/multiTransform.ts; this file is only the controls.

import { clamp, h, toast } from './dom';
import { FACTOR_MAX, FACTOR_MIN, isNeutral, lockedFactors, type Factors } from './scaleLogic';
import type { ScaleInfo } from './partGizmo';

/** what the section calls on the gizmo (PartGizmo implements it) */
export interface TransformApi {
  scaleInfo(): ScaleInfo | null;
  setScale(factors: Factors, label?: string): string | null;
  resetScale(): boolean;
  setDimension(axis: 0 | 1 | 2, target: number, lock: boolean): Promise<string | null>;
  rotateSelection(axis: 0 | 1 | 2, degrees: number): Promise<string | null>;
  scaleSelection(rel: Factors): Promise<string | null>;
}

const LOCK_KEY = 'shapewright.lockProportions';
export function loadLock(): boolean { try { return localStorage.getItem(LOCK_KEY) === '1'; } catch { return false; } }
export function saveLock(on: boolean): void { try { localStorage.setItem(LOCK_KEY, on ? '1' : '0'); } catch { /* storage blocked: the choice lasts this session */ } }

/** a factor typed in a box as a clamped number (null: not a number) */
export function typedFactor(v: number): number | null { return Number.isFinite(v) ? Math.round(clamp(v, FACTOR_MIN, FACTOR_MAX) * 10000) / 10000 : null; }
/** the factors a Scale box edit asks for: that axis alone, or (lock) every axis keeping its ratio */
export function factorsAfterEdit(cur: readonly number[], axis: 0 | 1 | 2, value: number, lock: boolean): Factors {
  if (lock) return lockedFactors(cur, axis, value);
  const next = [...cur] as Factors;
  next[axis] = value;
  return next;
}

const numInput = (label: string, min: number, max: number, step: number): HTMLInputElement =>
  h('input', { class: 'input num', type: 'number', min, max, step, 'aria-label': label });
const field = (label: string, input: HTMLInputElement, title?: string): HTMLElement => h('label', { class: 'field', title: title ?? '' }, h('span', { class: 'plabel' }, label), input);

export class TransformSection {
  readonly el: HTMLElement;
  private scaleIn = [0, 1, 2].map((a) => numInput(`Scale ${'XYZ'[a]}`, FACTOR_MIN, FACTOR_MAX, 0.05));
  private dimIn = [0, 1, 2].map((a) => numInput(`Size ${'XYZ'[a]} in blocks`, 1, 4096, 1));
  private lock = h('input', { type: 'checkbox', 'aria-label': 'Lock proportions' });
  private note = h('p', { class: 'muted small', role: 'status' });
  private resetBtn = h('button', { class: 'btn', type: 'button', title: 'Back to the unscaled shape: removes this object\'s own Stretch (its Size slider is not touched)' }, 'Reset scale');
  private single = h('div', { class: 'tf-single' });
  private multi = h('div', { class: 'tf-multi', hidden: true });
  private multiNote = h('p', { class: 'muted small' });
  private rotAxis = h('select', { class: 'input', 'aria-label': 'Rotate about' }, ...['X', 'Y', 'Z'].map((n, i) => h('option', { value: String(i) }, n))) as HTMLSelectElement;
  private rotDeg = numInput('Degrees', -360, 360, 15);
  private mulIn = [0, 1, 2].map((a) => numInput(`Scale selection ${'XYZ'[a]}`, FACTOR_MIN, FACTOR_MAX, 0.05));
  private busy = false;
  /** the last message of an action (a refusal, a size it stopped short at); a new action clears it */
  private sticky = '';

  constructor(private api: () => TransformApi | null) {
    (this.lock as HTMLInputElement).checked = loadLock();
    this.rotDeg.value = '90';
    this.rotAxis.value = '1';
    for (const m of this.mulIn) m.value = '1';

    const lockRow = h('label', { class: 'row gap', title: 'On: changing one axis scales the other two by the same ratio, so the shape keeps its proportions' }, this.lock, h('span', null, 'Lock proportions'));
    this.lock.addEventListener('change', () => saveLock((this.lock as HTMLInputElement).checked));
    this.scaleIn.forEach((inp, a) => inp.addEventListener('change', () => this.onScale(a as 0 | 1 | 2)));
    this.dimIn.forEach((inp, a) => inp.addEventListener('change', () => void this.onDim(a as 0 | 1 | 2)));
    this.resetBtn.addEventListener('click', () => { const a = this.api(); if (a && !a.resetScale()) this.say('Already unscaled'); });
    this.single.append(
      h('div', { class: 'offsets' }, ...this.scaleIn.map((inp, a) => field(`Scale ${'XYZ'[a]}`, inp, 'Stretch along the object\'s own axis (0.1 to 4)')), h('div')),
      h('div', { class: 'offsets' }, ...this.dimIn.map((inp, a) => field(`${'WHD'[a]} (${'XYZ'[a]})`, inp, 'Exact size in blocks along the world axis; the shape is stretched to fit')), h('div')),
      h('div', { class: 'row gap' }, this.resetBtn),
    );

    const turnBtn = h('button', { class: 'btn', type: 'button', title: 'Turn the selected objects about the shared pivot (the middle of their joint box)' }, 'Turn');
    turnBtn.addEventListener('click', () => void this.run(() => this.api()?.rotateSelection(Number(this.rotAxis.value) as 0 | 1 | 2, Math.round(this.rotDeg.valueAsNumber)) ?? null, Number.isFinite(this.rotDeg.valueAsNumber)));
    const scaleBtn = h('button', { class: 'btn', type: 'button', title: 'Scale the selected objects about the shared pivot' }, 'Scale');
    this.mulIn.forEach((inp, a) => inp.addEventListener('change', () => {
      if (!(this.lock as HTMLInputElement).checked) return;
      const v = typedFactor(inp.valueAsNumber);
      if (v !== null) this.mulIn.forEach((o, k) => { if (k !== a) o.value = String(v); });
    }));
    scaleBtn.addEventListener('click', () => {
      const f = this.mulIn.map((i) => typedFactor(i.valueAsNumber));
      if (f.some((v) => v === null)) { this.say('Type a factor between 0.1 and 4'); return; }
      void this.run(() => this.api()?.scaleSelection(f as Factors) ?? null, true);
    });
    this.multi.append(
      this.multiNote,
      h('div', { class: 'row gap' }, h('span', { class: 'plabel' }, 'Rotate'), this.rotAxis, this.rotDeg, h('span', { class: 'muted' }, '°'), turnBtn),
      h('div', { class: 'offsets' }, ...this.mulIn.map((inp, a) => field(`× ${'XYZ'[a]}`, inp)), scaleBtn),
    );

    this.el = h('details', { class: 'group', open: true, title: 'Exact scale, size in blocks and (for several selected objects) turn / scale about their shared pivot' },
      h('summary', null, 'Transform'), h('div', { class: 'group-body' }, this.single, this.multi, lockRow, this.note));
  }

  private say(text: string): void { this.sticky = text; this.note.textContent = text; }

  private async run(fn: () => Promise<string | null> | null, ok: boolean): Promise<void> {
    if (!ok || this.busy) return;
    this.busy = true;
    this.sticky = '';
    this.el.setAttribute('aria-busy', 'true');
    try {
      const r = await fn();
      if (r) { this.say(r); toast(r, 'info', 2600); } else this.say('');
    } finally { this.busy = false; this.el.removeAttribute('aria-busy'); this.sync(); }
  }

  private onScale(axis: 0 | 1 | 2): void {
    const a = this.api(), info = a?.scaleInfo();
    if (!a || !info?.factors) return;
    const v = typedFactor(this.scaleIn[axis].valueAsNumber);
    if (v === null) { this.sync(); return; }
    const next = factorsAfterEdit(info.factors, axis, v, (this.lock as HTMLInputElement).checked);
    if (isNeutral(next.map((x, i) => x / info.factors![i]))) { this.sync(); return; }
    this.say(a.setScale(next, `Scale ${'XYZ'[axis]} ${v}`) ?? '');
    this.sync();
  }

  private async onDim(axis: 0 | 1 | 2): Promise<void> {
    const a = this.api();
    const v = this.dimIn[axis].valueAsNumber;
    if (!a || !Number.isFinite(v) || v < 1) { this.sync(); return; }
    await this.run(() => a.setDimension(axis, Math.round(v), (this.lock as HTMLInputElement).checked), true);
  }

  /** shows the selection's numbers (boxes arrive with each frame, so this is also called then); inputs being typed in are left alone */
  sync(): void {
    const info = this.api()?.scaleInfo() ?? null;
    this.el.hidden = !info;
    if (!info) return;
    const multi = info.count > 1;
    this.single.hidden = multi;
    this.multi.hidden = !multi;
    if (multi) { this.multiNote.textContent = `${info.count} objects: they turn and scale together about the middle of their joint box (the yellow cross).`; return; }
    const f = info.factors ?? [1, 1, 1];
    this.scaleIn.forEach((inp, a) => { if (document.activeElement !== inp) inp.value = String(Math.round(f[a] * 1000) / 1000); });
    this.dimIn.forEach((inp, a) => {
      if (document.activeElement === inp) return;
      inp.value = info.dims ? String(info.dims[a]) : '';
      inp.placeholder = info.dims ? '' : '…';
      inp.title = info.isGroup ? 'Estimated: the group\'s box times its scale' : '';
    });
    this.resetBtn.disabled = isNeutral(f);
    this.note.textContent = this.sticky || info.reason || '';
  }
}
