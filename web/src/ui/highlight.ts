// One behaviour everywhere: hovering (or keyboard-focusing) a block in any list or picker row shows where that block
// is used in the 3D viewport. The app registers the viewport as the target; rows call bindBlockHover().
//
//   bindBlockHover(row, () => 'minecraft:oak_planks');            // one block
//   bindBlockHover(row, () => ['minecraft:stone', 'minecraft:dirt']);
//
// Touch does nothing. Keyboard focus only counts when the browser shows a focus ring (:focus-visible), so a tap or
// a mouse click on a button does not leave the highlight stuck.

import { matchPalette, type HighlightSpec } from '../render/highlight';

export { matchPalette } from '../render/highlight';

type Sink = (spec: HighlightSpec) => void;
let sink: Sink | null = null;
let current = '';

/** The viewer that shows the highlight (null detaches). */
export function setHighlightTarget(fn: Sink | null): void {
  sink = fn;
  current = '';
}

/** Normalise what a row hands over: drop empties, add the minecraft: namespace. */
export function normalizeQueries(v: string | readonly string[] | null | undefined): string[] {
  if (!v) return [];
  const list = typeof v === 'string' ? [v] : v;
  const out: string[] = [];
  for (const raw of list) {
    const s = raw.trim();
    if (!s) continue;
    const base = s.indexOf('[') >= 0 ? s.slice(0, s.indexOf('[')) : s;
    out.push(base.includes(':') ? s : `minecraft:${s}`);
  }
  return out;
}

/** Highlight these blocks now (null / empty clears). Same-value calls are ignored. */
export function highlightBlocks(v: string | readonly string[] | null | undefined): void {
  const q = normalizeQueries(v);
  const key = q.join('\n');
  if (key === current) return;
  current = key;
  sink?.(q.length ? q : null);
}

export function clearBlockHighlight(): void { highlightBlocks(null); }

/**
 * Highlight the block(s) `get()` returns while `el` is hovered or keyboard-focused. `get` runs on every enter, so it
 * always sees the row's current value. Safe to bind a row and an element inside it: the highlight follows the pointer.
 * Returns an unbind function.
 */
export function bindBlockHover(el: HTMLElement, get: () => string | readonly string[] | null | undefined): () => void {
  installSafetyNet();
  el.setAttribute('data-bhl', '');
  const on = (e: Event): void => {
    if ((e as PointerEvent).pointerType === 'touch') return;
    highlightBlocks(get());
  };
  const off = (e: Event): void => {
    const to = (e as MouseEvent).relatedTarget as Node | null;
    if (to && el.contains(to)) return;
    clearBlockHighlight();
  };
  const focusIn = (e: Event): void => {
    const t = e.target as HTMLElement | null;
    if (t && typeof t.matches === 'function' && !t.matches(':focus-visible')) return;
    highlightBlocks(get());
  };
  el.addEventListener('pointerover', on);
  el.addEventListener('pointerout', off);
  el.addEventListener('focusin', focusIn);
  el.addEventListener('focusout', off);
  return () => {
    el.removeAttribute('data-bhl');
    el.removeEventListener('pointerover', on);
    el.removeEventListener('pointerout', off);
    el.removeEventListener('focusin', focusIn);
    el.removeEventListener('focusout', off);
  };
}

let netInstalled = false;
/** A row that disappears under the pointer (list rebuilt) never fires pointerout: clear when the pointer is over anything unbound. */
function installSafetyNet(): void {
  if (netInstalled || typeof document === 'undefined') return;
  netInstalled = true;
  document.addEventListener('pointerover', (e) => {
    if (!current || (e as PointerEvent).pointerType === 'touch') return;
    const t = e.target as Element | null;
    if (!t || typeof t.closest !== 'function' || !t.closest('[data-bhl]')) clearBlockHighlight();
  }, true);
}
