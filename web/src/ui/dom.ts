// Tiny DOM toolkit: element factory, inline SVG icons, popovers, toasts, downloads. No framework.

type Child = Node | string | number | null | undefined | false | Child[];
// Props are loosely typed on purpose: attributes, `on*` handlers, `class`, `style` objects and dataset in one bag.
export type Props = Record<string, unknown>;

export function h<K extends keyof HTMLElementTagNameMap>(tag: K, props?: Props | null, ...children: Child[]): HTMLElementTagNameMap[K] {
  const el = document.createElement(tag);
  if (props) {
    for (const [k, v] of Object.entries(props)) {
      if (v === undefined || v === null || v === false) continue;
      if (k === 'class') el.className = String(v);
      else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
      else if (k === 'dataset') Object.assign(el.dataset, v);
      else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v as EventListener);
      else if (k === 'value' || k === 'checked' || k === 'disabled' || k === 'hidden' || k === 'indeterminate') (el as unknown as Record<string, unknown>)[k] = v;
      else el.setAttribute(k, v === true ? '' : String(v));
    }
  }
  append(el, children);
  return el;
}

export function append(el: Node, children: Child[]): void {
  for (const c of children) {
    if (c === null || c === undefined || c === false) continue;
    if (Array.isArray(c)) append(el, c);
    else el.appendChild(typeof c === 'object' ? c : document.createTextNode(String(c)));
  }
}

export function clear(el: Node): void { while (el.firstChild) el.removeChild(el.firstChild); }

// ------------------------------------------------------------------------------------------------ icons

const ICONS: Record<string, string> = {
  undo: '<path d="M3 7v6h6"/><path d="M21 17a9 9 0 0 0-9-9 9 9 0 0 0-6 2.3L3 13"/>',
  redo: '<path d="M21 7v6h-6"/><path d="M3 17a9 9 0 0 1 9-9 9 9 0 0 1 6 2.3L21 13"/>',
  sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"/>',
  moon: '<path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/>',
  download: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m7 10 5 5 5-5"/><path d="M12 15V3"/>',
  upload: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><path d="m17 8-5-5-5 5"/><path d="M12 3v12"/>',
  copy: '<rect x="9" y="9" width="13" height="13" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/>',
  link: '<path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71"/><path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71"/>',
  camera: '<path d="M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3z"/><circle cx="12" cy="13" r="3"/>',
  maximize: '<path d="M8 3H5a2 2 0 0 0-2 2v3"/><path d="M21 8V5a2 2 0 0 0-2-2h-3"/><path d="M3 16v3a2 2 0 0 0 2 2h3"/><path d="M16 21h3a2 2 0 0 0 2-2v-3"/>',
  fit: '<path d="M15 3h6v6"/><path d="M9 21H3v-6"/><path d="m21 3-7 7"/><path d="m3 21 7-7"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  trash: '<path d="M3 6h18"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6"/><path d="M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/>',
  chevron: '<path d="m6 9 6 6 6-6"/>',
  up: '<path d="M12 19V5"/><path d="m5 12 7-7 7 7"/>',
  down: '<path d="M12 5v14"/><path d="m19 12-7 7-7-7"/>',
  x: '<path d="M18 6 6 18M6 6l12 12"/>',
  search: '<circle cx="11" cy="11" r="7"/><path d="m21 21-4.3-4.3"/>',
  save: '<path d="M19 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11l5 5v11a2 2 0 0 1-2 2z"/><path d="M17 21v-8H7v8"/><path d="M7 3v5h8"/>',
  folder: '<path d="M4 20h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.93a2 2 0 0 1-1.66-.9l-.82-1.2A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13c0 1.1.9 2 2 2z"/>',
  panelLeft: '<rect x="3" y="3" width="18" height="18" rx="2"/><path d="M9 3v18"/>',
  panelRight: '<rect x="3" y="3" width="18" height="18" rx="2"/><path d="M15 3v18"/>',
  cube: '<path d="M21 8l-9-5-9 5v8l9 5 9-5z"/><path d="M3.3 7 12 12l8.7-5"/><path d="M12 22V12"/>',
  layers: '<path d="m12 2-10 5 10 5 10-5-10-5z"/><path d="m2 17 10 5 10-5"/><path d="m2 12 10 5 10-5"/>',
  help: '<circle cx="12" cy="12" r="10"/><path d="M9.1 9a3 3 0 0 1 5.8 1c0 2-3 3-3 3"/><path d="M12 17h.01"/>',
  wand: '<path d="m15 4-1-2M20 9l2-1M17.8 6.2 19 5M3 21l9-9"/><path d="M12.2 6.2 11 5"/><path d="m14 7 3 3"/>',
  target: '<circle cx="12" cy="12" r="10"/><path d="M22 12h-4M6 12H2M12 6V2M12 22v-4"/>',
  check: '<path d="M20 6 9 17l-5-5"/>',
  edit: '<path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z"/>',
  shuffle: '<path d="M16 3h5v5"/><path d="M4 20 21 3"/><path d="M21 16v5h-5"/><path d="m15 15 6 6"/><path d="m4 4 5 5"/>',
  slice: '<path d="M3 8h18"/><path d="M3 16h18"/><path d="M12 3v18" opacity=".35"/>',
  file: '<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6"/>',
  list: '<path d="M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01"/>',
  sliders: '<path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6"/>',
  info: '<circle cx="12" cy="12" r="10"/><path d="M12 16v-4M12 8h.01"/>',
  grid: '<rect x="3" y="3" width="18" height="18" rx="2"/><path d="M3 9h18M3 15h18M9 3v18M15 3v18"/>',
  bucket: '<path d="m19 11-8-8-8.6 8.6a2 2 0 0 0 0 2.8l5.2 5.2c.8.8 2 .8 2.8 0L19 11Z"/><path d="m5 2 5 5"/><path d="M2 13h15"/><path d="M22 20a2 2 0 1 1-4 0c0-1.6 1.7-2.4 2-4 .3 1.6 2 2.4 2 4Z"/>',
  eraser: '<path d="m7 21-4.3-4.3c-1-1-1-2.5 0-3.4l9.6-9.6c1-1 2.5-1 3.4 0l5.6 5.6c1 1 1 2.5 0 3.4L13 21"/><path d="M22 21H7"/><path d="m5 11 9 9"/>',
  pipette: '<path d="m2 22 1-1h3l9-9"/><path d="M3 21v-3l9-9"/><path d="m15 6 3.4-3.4a2.1 2.1 0 1 1 3 3L18 9l.4.4a2.1 2.1 0 1 1-3 3l-3.8-3.8a2.1 2.1 0 1 1 3-3l.4.4Z"/>',
  dice: '<rect x="3" y="3" width="18" height="18" rx="3"/><circle cx="8" cy="8" r="1"/><circle cx="16" cy="16" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="16" cy="8" r="1"/><circle cx="8" cy="16" r="1"/>',
  arrowRight: '<path d="M5 12h14"/><path d="m12 5 7 7-7 7"/>',
  wrench: '<path d="M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z"/>',
  image: '<rect x="3" y="3" width="18" height="18" rx="2"/><circle cx="9" cy="9" r="2"/><path d="m21 15-3.1-3.1a2 2 0 0 0-2.8 0L6 21"/>',
  chart: '<path d="M3 3v18h18"/><path d="M18 17V9M13 17V5M8 17v-3"/>',
  rotate: '<path d="M21 12a9 9 0 1 1-3-6.7L21 8"/><path d="M21 3v5h-5"/>',
  eye: '<path d="M2 12s3.6-7 10-7 10 7 10 7-3.6 7-10 7S2 12 2 12z"/><circle cx="12" cy="12" r="3"/>',
  mirror: '<path d="M12 3v18"/><path d="m8 7-5 5 5 5V7Z"/><path d="m16 7 5 5-5 5V7Z"/>',
  lock: '<rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/>',
  unlock: '<rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 7.5-2"/>',
  home: '<path d="m3 11 9-8 9 8"/><path d="M5 10v10h14V10"/>',
  door: '<path d="M6 21V3h12v18"/><path d="M3 21h18"/><circle cx="15" cy="12" r="1"/>',
  plug: '<path d="M9 2v6M15 2v6"/><path d="M6 8h12v4a6 6 0 0 1-12 0V8z"/><path d="M12 18v4"/>',
  send: '<path d="m22 2-7 20-4-9-9-4z"/><path d="M22 2 11 13"/>',
  hammer: '<path d="m15 12-8.4 8.4a2.1 2.1 0 0 1-3-3L12 9"/><path d="M17.6 15 22 10.6l-2.5-2.5-1.1 1.1-3.3-3.3 1.1-1.1-2.5-2.5L9.4 6.2"/>',
};

/** Add icons from another module (path markup in the 24x24 stroke style). */
export function registerIcons(more: Record<string, string>): void { Object.assign(ICONS, more); }

export function icon(name: string, size = 16): SVGSVGElement {
  const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  s.setAttribute('viewBox', '0 0 24 24');
  s.setAttribute('width', String(size));
  s.setAttribute('height', String(size));
  s.setAttribute('fill', 'none');
  s.setAttribute('stroke', 'currentColor');
  s.setAttribute('stroke-width', '2');
  s.setAttribute('stroke-linecap', 'round');
  s.setAttribute('stroke-linejoin', 'round');
  s.setAttribute('aria-hidden', 'true');
  s.setAttribute('focusable', 'false');
  s.innerHTML = ICONS[name] ?? '';
  return s;
}

/** Icon button with an accessible name. */
export function iconButton(name: string, label: string, onClick: (e: MouseEvent) => void, cls = ''): HTMLButtonElement {
  return h('button', { class: `btn icon ${cls}`, type: 'button', title: label, 'aria-label': label, onClick }, icon(name));
}

// ------------------------------------------------------------------------------------------------ misc helpers

export const clamp = (v: number, lo: number, hi: number): number => Math.max(lo, Math.min(hi, v));

export function humanize(key: string): string {
  const s = key.replace(/_/g, ' ').trim();
  return s.charAt(0).toUpperCase() + s.slice(1).toLowerCase();
}

export function fmt(v: number): string {
  if (Number.isInteger(v)) return String(v);
  return String(Math.round(v * 1000) / 1000);
}

/** Next value for one wheel notch on a range/number input: one step per notch, x5 with Shift, clamped, rounded to the step grid. */
export function wheelValue(value: number, step: number, min: number, max: number, deltaY: number, shift: boolean): number {
  const s = step > 0 && Number.isFinite(step) ? step : 1;
  const dir = deltaY < 0 ? 1 : -1;
  const decimals = Math.min(8, (String(s).split('.')[1] ?? '').length);
  const next = value + dir * s * (shift ? 5 : 1);
  const snapped = Number(next.toFixed(decimals));
  return clamp(snapped, Number.isFinite(min) ? min : -Infinity, Number.isFinite(max) ? max : Infinity);
}

/** Next enabled option index for one wheel notch on a dropdown: wheel down = next option, up = previous. -1 = no move. */
export function wheelIndex(cur: number, disabled: readonly boolean[], deltaY: number): number {
  const dir = deltaY > 0 ? 1 : -1;
  for (let i = cur + dir; i >= 0 && i < disabled.length; i += dir) if (!disabled[i]) return i;
  return -1;
}

/** Scrolling the mouse wheel over any range slider, number field or dropdown changes it (Shift = x5 on numbers). Installed once, delegated. */
export function installWheelAdjust(root: Document = document): void {
  root.addEventListener('wheel', (e) => {
    const el = e.target as HTMLElement | null;
    // sliders and number boxes adjust on hover; dropdowns and segmented controls only with focus (or with Alt held),
    // otherwise scrolling a panel past them would change them
    const numeric = el?.tagName === 'INPUT' && ((el as HTMLInputElement).type === 'range' || (el as HTMLInputElement).type === 'number');
    if (el && !numeric && !e.altKey && !el.matches(':focus') && !el.closest('.seg:focus-within')) return;
    if (el && el.tagName === 'SELECT' && !e.ctrlKey && e.deltaY !== 0) {
      const sel = el as HTMLSelectElement;
      if (sel.disabled || sel.multiple) return;
      e.preventDefault();
      const next = wheelIndex(sel.selectedIndex, Array.from(sel.options, (o) => o.disabled), e.deltaY);
      if (next < 0) return;
      sel.selectedIndex = next;
      sel.dispatchEvent(new Event('input', { bubbles: true }));
      sel.dispatchEvent(new Event('change', { bubbles: true }));
      return;
    }
    const seg = el && !e.ctrlKey && e.deltaY !== 0 ? el.closest<HTMLElement>('.seg[role="radiogroup"]') : null;
    if (seg) {
      const radios = Array.from(seg.querySelectorAll<HTMLButtonElement>('button[role="radio"]'));
      const cur = radios.findIndex((b) => b.getAttribute('aria-checked') === 'true');
      const next = wheelIndex(cur < 0 ? (e.deltaY > 0 ? -1 : radios.length) : cur, radios.map((b) => b.disabled), e.deltaY);
      e.preventDefault();
      if (next >= 0) radios[next].click();
      return;
    }
    if (!el || el.tagName !== 'INPUT' || e.ctrlKey || e.deltaY === 0) return;
    const input = el as HTMLInputElement;
    if ((input.type !== 'range' && input.type !== 'number') || input.disabled || input.readOnly) return;
    e.preventDefault();
    const cur = Number.parseFloat(input.value);
    const min = input.min === '' ? (input.type === 'range' ? 0 : -Infinity) : Number(input.min);
    const max = input.max === '' ? (input.type === 'range' ? 100 : Infinity) : Number(input.max);
    const step = input.step === 'any' || input.step === '' ? 1 : Number(input.step);
    const base = Number.isFinite(cur) ? cur : Number.isFinite(min) ? min : 0;
    const next = wheelValue(base, step, min, max, e.deltaY, e.shiftKey);
    if (next === base && input.value !== '') return;
    input.value = String(next);
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.dispatchEvent(new Event('change', { bubbles: true }));
  }, { passive: false });
}

export function debounce<A extends unknown[]>(fn: (...a: A) => void, ms: number): (...a: A) => void {
  let t = 0;
  return (...a) => { clearTimeout(t); t = window.setTimeout(() => fn(...a), ms); };
}

export function download(name: string, data: BlobPart, type = 'application/octet-stream'): void {
  const url = URL.createObjectURL(new Blob([data], { type }));
  const a = h('a', { href: url, download: name });
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

export async function copyText(text: string): Promise<boolean> {
  try { await navigator.clipboard.writeText(text); return true; } catch { /* fall through to the legacy path */ }
  const focused = document.activeElement;
  const ta = h('textarea', { style: { position: 'fixed', opacity: '0' } });
  ta.value = text;
  document.body.appendChild(ta);
  ta.select();
  let ok = false;
  try { ok = document.execCommand('copy'); } catch { ok = false; }
  ta.remove();
  if (focused instanceof HTMLElement) focused.focus({ preventScroll: true });
  return ok;
}

export function safeFileName(name: string): string {
  return (name.trim().replace(/[^\w.\- ]+/g, '').replace(/\s+/g, '_') || 'shape').slice(0, 60);
}

export function lsGet(key: string): string | null { try { return localStorage.getItem(key); } catch { return null; } }
export function lsSet(key: string, v: string): void { try { localStorage.setItem(key, v); } catch { /* ignore */ } }

// ------------------------------------------------------------------------------------------------ toast

let toastHost: HTMLElement | null = null;
export function toast(message: string, kind: 'info' | 'error' | 'ok' = 'info', ms = 3200): void {
  if (!toastHost) {
    toastHost = h('div', { class: 'toasts', role: 'status', 'aria-live': 'polite' });
    document.body.appendChild(toastHost);
  }
  const el = h('div', { class: `toast ${kind}` }, message);
  toastHost.appendChild(el);
  setTimeout(() => { el.classList.add('out'); setTimeout(() => el.remove(), 200); }, ms);
}

// ------------------------------------------------------------------------------------------------ popover

export interface Popover { el: HTMLElement; close: () => void }
let active: Popover | null = null;

export function closePopover(): void { active?.close(); }

/** A floating panel under `anchor`. Closes on outside click or Escape and gives focus back to the anchor. */
export function popover(anchor: HTMLElement, content: HTMLElement, opts: { align?: 'start' | 'end'; width?: number; onClose?: () => void; className?: string } = {}): Popover {
  closePopover();
  const el = h('div', { class: `popover ${opts.className ?? ''}`, role: 'dialog' }, content);
  if (opts.width) el.style.width = `${opts.width}px`;
  document.body.appendChild(el);
  anchor.setAttribute('aria-expanded', 'true');
  const place = (): void => {
    const r = anchor.getBoundingClientRect();
    const w = el.offsetWidth, hgt = el.offsetHeight;
    let left = opts.align === 'end' ? r.right - w : r.left;
    left = clamp(left, 8, window.innerWidth - w - 8);
    let top = r.bottom + 6;
    if (top + hgt > window.innerHeight - 8) top = Math.max(8, r.top - hgt - 6);
    el.style.left = `${left}px`;
    el.style.top = `${top}px`;
    el.style.maxHeight = `${window.innerHeight - 16}px`;
  };
  place();
  const onDown = (e: PointerEvent): void => {
    const t = e.target as Node;
    if (!el.contains(t) && !anchor.contains(t)) pop.close();
  };
  const onKey = (e: KeyboardEvent): void => { if (e.key === 'Escape') { e.stopPropagation(); pop.close(); anchor.focus(); } };
  const onResize = (): void => place();
  setTimeout(() => document.addEventListener('pointerdown', onDown, true), 0);
  document.addEventListener('keydown', onKey, true);
  window.addEventListener('resize', onResize);
  const pop: Popover = {
    el,
    close: () => {
      if (active !== pop) return;
      active = null;
      document.removeEventListener('pointerdown', onDown, true);
      document.removeEventListener('keydown', onKey, true);
      window.removeEventListener('resize', onResize);
      anchor.setAttribute('aria-expanded', 'false');
      el.remove();
      opts.onClose?.();
    },
  };
  active = pop;
  // re-place once content has laid out (images, lists)
  requestAnimationFrame(place);
  return pop;
}

/** Simple action menu. */
export function menu(anchor: HTMLElement, items: { label: string; icon?: string; onClick: () => void; disabled?: boolean }[], align: 'start' | 'end' = 'start'): Popover {
  const list = h('div', { class: 'menu', role: 'menu' });
  const pop = popover(anchor, list, { align });
  for (const it of items) {
    list.appendChild(h('button', { class: 'menu-item', role: 'menuitem', type: 'button', disabled: it.disabled, onClick: () => { pop.close(); it.onClick(); } },
      it.icon ? icon(it.icon, 14) : null, h('span', null, it.label)));
  }
  (list.querySelector('button') as HTMLElement | null)?.focus();
  return pop;
}
