// Keyboard navigation shared by listbox-style widgets (block picker, tool rail): pure index maths plus a tiny
// aria-activedescendant controller. The index maths has no DOM so it is unit tested in node.

/**
 * Next active index for a key in a list of `count` items laid out `columns` wide (1 = a plain vertical list).
 * `current` is -1 when nothing is active yet. Returns null when the key is not a navigation key.
 *  - ArrowDown / ArrowUp: one row down / up (one item in a vertical list); stops at the ends.
 *  - ArrowRight / ArrowLeft: one item, only in a multi-column grid.
 *  - Home / End: first / last item. PageDown / PageUp: four rows.
 */
export function listboxNext(count: number, current: number, key: string, columns = 1): number | null {
  if (count <= 0) return null;
  const cols = Math.max(1, Math.floor(columns));
  const last = count - 1;
  const from = current < 0 ? -1 : Math.min(current, last);
  const move = (d: number): number => (from < 0 ? (d > 0 ? 0 : last) : Math.max(0, Math.min(last, from + d)));
  switch (key) {
    case 'ArrowDown': return move(cols);
    case 'ArrowUp': return move(-cols);
    case 'ArrowRight': return cols > 1 ? move(1) : null;
    case 'ArrowLeft': return cols > 1 ? move(-1) : null;
    case 'PageDown': return move(cols * 4);
    case 'PageUp': return move(-cols * 4);
    case 'Home': return 0;
    case 'End': return last;
    default: return null;
  }
}

/**
 * Roving focus for a toolbar: the next focusable (not skipped) index for a key, wrapping around.
 * `skip[i]` true = item i cannot take focus. Returns null for other keys or when nothing can take focus.
 */
export function rovingNext(count: number, current: number, key: string, skip: readonly boolean[] = []): number | null {
  if (count <= 0) return null;
  const ok = (i: number): boolean => !skip[i];
  let dir = 0, start = current;
  if (key === 'ArrowDown' || key === 'ArrowRight') dir = 1;
  else if (key === 'ArrowUp' || key === 'ArrowLeft') dir = -1;
  else if (key === 'Home') { dir = 1; start = -1; }
  else if (key === 'End') { dir = -1; start = count; }
  else return null;
  for (let n = 1; n <= count; n++) {
    const i = (((start + dir * n) % count) + count) % count;
    if (ok(i)) return i;
  }
  return null;
}

/** Number of columns of a wrapped grid of equally sized items, from their top offsets (first row = items sharing the first top). */
export function columnsFromOffsets(tops: readonly number[]): number {
  if (tops.length === 0) return 1;
  let n = 0;
  while (n < tops.length && Math.abs(tops[n] - tops[0]) < 2) n++;
  return Math.max(1, n);
}

export interface ListboxControllerOpts {
  /** the element that keeps DOM focus and carries aria-activedescendant (a search box) */
  input: HTMLElement;
  /** the role=listbox element holding the options */
  list: HTMLElement;
  /** current option elements in order (re-read on every key, so filtering needs no bookkeeping) */
  options: () => HTMLElement[];
  /** Enter on an option; with no active option Enter picks the first one when `firstOnEnter` */
  onChoose: (option: HTMLElement) => void;
  firstOnEnter?: boolean;
}

/**
 * Listbox pattern with the focus kept in `input`: Up / Down / Home / End move the active option (aria-activedescendant,
 * `.active` class, scrolled into view), Enter chooses it. Escape is left to the surrounding popover.
 * `reset()` clears the active option (call after the list is rebuilt); `activate(i)` sets it directly.
 */
export class ListboxController {
  private index = -1;
  private static uid = 0;
  private readonly prefix = `lbx${++ListboxController.uid}`;

  constructor(private o: ListboxControllerOpts) {
    o.input.addEventListener('keydown', (e) => this.onKey(e as KeyboardEvent));
  }

  /** give every option an id and drop the stale active state; call after each rebuild. `start` = option to activate. */
  reset(start = -1): void {
    const opts = this.o.options();
    opts.forEach((el, i) => { el.id = `${this.prefix}-${i}`; el.tabIndex = -1; el.classList.remove('active'); });
    this.index = -1;
    this.o.input.removeAttribute('aria-activedescendant');
    if (start >= 0 && start < opts.length) this.activate(start, false);
  }

  get activeIndex(): number { return this.index; }

  activate(i: number, scroll = true): void {
    const opts = this.o.options();
    if (opts[this.index]) opts[this.index].classList.remove('active');
    this.index = i >= 0 && i < opts.length ? i : -1;
    const el = opts[this.index];
    if (!el) { this.o.input.removeAttribute('aria-activedescendant'); return; }
    el.classList.add('active');
    this.o.input.setAttribute('aria-activedescendant', el.id);
    if (scroll) el.scrollIntoView?.({ block: 'nearest' });
  }

  private columns(): number {
    return columnsFromOffsets(this.o.options().slice(0, 64).map((el) => el.offsetTop));
  }

  private onKey(e: KeyboardEvent): void {
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    const opts = this.o.options();
    if (e.key === 'Enter') {
      const el = opts[this.index] ?? (this.o.firstOnEnter ? opts[0] : undefined);
      if (el) { e.preventDefault(); this.o.onChoose(el); }
      return;
    }
    // Home / End stay text-cursor keys until the list has been entered with an arrow
    if ((e.key === 'Home' || e.key === 'End') && this.index < 0) return;
    // Left / Right move the text cursor in the search box unless an option is already active
    if ((e.key === 'ArrowLeft' || e.key === 'ArrowRight') && this.index < 0) return;
    const next = listboxNext(opts.length, this.index, e.key, this.columns());
    if (next === null) return;
    e.preventDefault();
    this.activate(next);
  }
}
