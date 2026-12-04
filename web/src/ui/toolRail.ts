// Vertical tool rail (Blender / Blockbench style) for the left edge of Shapes mode.
// A slim column of icon buttons with tooltips (name + shortcut), aria labels and roving keyboard focus
// (Up / Down / Home / End, one Tab stop). On narrow screens the same buttons show labels inside the left drawer.

import { h, icon } from './dom';
import { rovingNext } from './listboxNav';

export interface RailItem {
  id: string;
  label: string;
  /** shortcut shown in the tooltip and exposed as aria-keyshortcuts ("G", "Tab", "/") */
  key?: string;
  /** name of a dom.ts icon, or raw SVG inner markup (starts with '<') */
  icon: string;
  /** toggle tools show their state with aria-pressed; plain actions do not */
  toggle?: boolean;
  /** the button opens a popup (aria-haspopup / aria-expanded) */
  popup?: boolean;
  onClick: (btn: HTMLButtonElement) => void;
}

export interface RailGroup { label: string; items: RailItem[] }

const RAW_ICONS: Record<string, string> = {
  move: '<path d="M5 9l-3 3 3 3M9 5l3-3 3 3M15 19l-3 3-3-3M19 9l3 3-3 3M2 12h20M12 2v20"/>',
  scale: '<rect x="3" y="11" width="10" height="10" rx="1"/><path d="M15 3h6v6M21 3l-8 8"/>',
  sculpt: '<path d="M12 19l7-7 3 3-7 7-3-3z"/><path d="M18 13l-1.5-7.5L2 2l3.5 14.5L13 18l5-5z"/><path d="M2 2l7.6 7.6"/><circle cx="11" cy="11" r="2"/>',
};

function railIcon(name: string): SVGSVGElement {
  const raw = RAW_ICONS[name];
  if (!raw) return icon(name, 20);
  const s = icon('', 20);
  s.innerHTML = raw;
  return s;
}

export function tipText(label: string, key?: string): string { return key ? `${label} (${key})` : label; }

export class ToolRail {
  readonly el = h('div', { class: 'tool-rail', role: 'toolbar', 'aria-orientation': 'vertical', 'aria-label': 'Tools' });
  private buttons = new Map<string, HTMLButtonElement>();
  private order: HTMLButtonElement[] = [];
  private tips = new Map<string, string>();
  private tip = h('div', { class: 'rail-tip', role: 'presentation', hidden: true });
  private tipFor: HTMLButtonElement | null = null;

  constructor(groups: RailGroup[]) {
    groups.forEach((g, gi) => {
      if (gi > 0) this.el.append(h('span', { class: 'rail-sep', role: 'separator', 'aria-hidden': 'true' }));
      for (const it of g.items) this.add(it);
    });
    this.order[0]?.setAttribute('tabindex', '0');
    this.el.addEventListener('keydown', (e) => this.onKey(e));
    this.el.addEventListener('focusin', (e) => {
      const b = (e.target as HTMLElement).closest?.('button.rail-btn') as HTMLButtonElement | null;
      if (b) this.setStop(b);
    });
    document.body.appendChild(this.tip);
    window.addEventListener('scroll', () => this.hideTip(), true);
  }

  private add(it: RailItem): void {
    const b = h('button', {
      class: 'rail-btn', type: 'button', tabindex: -1, 'aria-label': it.label, 'aria-keyshortcuts': it.key,
      'aria-pressed': it.toggle ? 'false' : undefined, 'aria-haspopup': it.popup ? 'dialog' : undefined, 'aria-expanded': it.popup ? 'false' : undefined,
    }, railIcon(it.icon), h('span', { class: 'rail-lbl' }, it.label), it.key ? h('kbd', { class: 'rail-key', 'aria-hidden': 'true' }, it.key) : null);
    b.dataset.rail = it.id;
    this.tips.set(it.id, tipText(it.label, it.key));
    b.addEventListener('click', () => { this.hideTip(); it.onClick(b); });
    b.addEventListener('pointerenter', (e) => { if (e.pointerType !== 'touch') this.showTip(b); });
    b.addEventListener('pointerleave', () => this.hideTip());
    b.addEventListener('focus', () => { if (b.matches(':focus-visible')) this.showTip(b); });
    b.addEventListener('blur', () => this.hideTip());
    this.buttons.set(it.id, b);
    this.order.push(b);
    this.el.append(b);
  }

  button(id: string): HTMLButtonElement | undefined { return this.buttons.get(id); }

  /** active (pressed) look for a toggle tool */
  setPressed(id: string, on: boolean): void {
    const b = this.buttons.get(id);
    if (!b) return;
    b.setAttribute('aria-pressed', String(on));
    b.classList.toggle('on', on);
  }

  /** grey out a tool; the reason replaces the tooltip. Stays focusable so keyboard users can read why. */
  setDisabled(id: string, why: string | null): void {
    const b = this.buttons.get(id);
    if (!b) return;
    b.setAttribute('aria-disabled', String(!!why));
    b.classList.toggle('is-disabled', !!why);
    if (why) b.dataset.why = why; else delete b.dataset.why;
    if (this.tipFor === b) this.showTip(b);
  }

  /** rename a tool (e.g. "Shape: Sphere") without losing its shortcut */
  setLabel(id: string, label: string, key?: string): void {
    const b = this.buttons.get(id);
    if (!b) return;
    b.setAttribute('aria-label', label);
    b.querySelector('.rail-lbl')!.textContent = label;
    this.tips.set(id, tipText(label, key));
    if (this.tipFor === b) this.showTip(b);
  }

  setExpanded(id: string, on: boolean): void { this.buttons.get(id)?.setAttribute('aria-expanded', String(on)); this.buttons.get(id)?.classList.toggle('on', on); }

  /** the button that holds the single Tab stop */
  get tabStop(): HTMLButtonElement | undefined { return this.order.find((b) => b.tabIndex === 0); }

  private setStop(b: HTMLButtonElement): void {
    for (const o of this.order) o.tabIndex = o === b ? 0 : -1;
  }

  private onKey(e: KeyboardEvent): void {
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    const cur = this.order.findIndex((b) => b === document.activeElement);
    const next = rovingNext(this.order.length, cur < 0 ? 0 : cur, e.key, this.order.map((b) => b.hidden));
    if (next === null) return;
    e.preventDefault();
    this.setStop(this.order[next]);
    this.order[next].focus();
  }

  private showTip(b: HTMLButtonElement): void {
    if (b.querySelector('.rail-lbl')?.getBoundingClientRect().width) { this.hideTip(); return; } // labels visible: no tooltip needed
    const id = b.dataset.rail ?? '';
    const base = this.tips.get(id) ?? '';
    this.tip.textContent = b.dataset.why ? `${base}: ${b.dataset.why}` : base;
    this.tip.hidden = false;
    this.tipFor = b;
    const r = b.getBoundingClientRect();
    this.tip.style.left = `${Math.round(r.right + 8)}px`;
    this.tip.style.top = `${Math.round(r.top + r.height / 2)}px`;
  }

  private hideTip(): void { this.tip.hidden = true; this.tipFor = null; }
}
