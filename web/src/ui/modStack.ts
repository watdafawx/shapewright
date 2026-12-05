// Modifier stack panel (Blender style): add modifiers from a list, reorder, switch off, remove. They run top to bottom.

import { MAIN_LINK } from '../gen/instances';
import { MAX_MODS, MOD_DEFS, defaultMod } from '../gen/mods';
import { skipMessage, skippedForShape, type ModSkip } from '../gen/modsSkipped';
import type { ModKind, Modifier, ParamSpec, ShapeParams } from '../gen/types';
import { paramControl, type ParamCtl } from './controls';
import type { Ctx } from './ctx';
import type { EditorHost } from './editor';
import { h, icon, iconButton, popover, toast } from './dom';
import { modIconName } from './modIcons';
import { activeMod, ownerOfMods, sameOwner, type ModOwner } from './modGizmoLogic';

/** the modifier whose handles the viewport shows (the last card clicked or edited); shared state, see modGizmoLogic.ts */
export { activeMod };

const LABELS: Record<string, string> = { dx: 'Offset X', dy: 'Offset Y', dz: 'Offset Z', passes: 'Passes', percent: 'Amount %', degrees: 'Degrees', amount: 'Amount', count: 'Copies', radius: 'Radius', thickness: 'Thickness', axis: 'Axis', origin: 'Origin', mode: 'Mode', length: 'Wave length', seed: 'Seed', x: 'X', y: 'Y', z: 'Z', side: 'Side', depth: 'Profile depth', taper: 'Taper' };

const GROUPS: [string, ModKind[]][] = [
  ['Copies', ['mirror', 'array', 'radial']],
  ['Shape', ['extrude', 'hollow', 'smooth', 'stretch', 'grow', 'noise', 'decimate']],
  ['Deform', ['taper', 'twist', 'bend', 'shear', 'wave']],
];

interface Card { el: HTMLElement; sync(m: Modifier, size: number): void; skip(msg: string | null): void; active(on: boolean): void }

const SKIP_DEBOUNCE_MS = 400;

/** Where a stack gets its skipped-modifier notes from: the shape's own check by default; a group supplies one that runs on its members. */
export interface SkipSource {
  /** changes whenever the notes may change (cheap string) */
  key(s: ShapeParams): string;
  /** skipped modifiers (index = position in the stack), null = unknown */
  check(): ModSkip[] | null;
}

export class ModStack {
  readonly el: HTMLElement;
  private list = h('div', { class: 'mod-list' });
  private add = h('button', { class: 'btn mod-add', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false' }, icon('plus', 14), h('span', null, 'Add modifier…'), icon('chevron', 12)) as HTMLButtonElement;
  private count = h('span', { class: 'count' }, '0');
  private cards: Card[] = [];
  private sig = '';
  private open: boolean[] = [];
  private skips = new Map<number, ModSkip>();
  private skipKey = '';
  private skipTimer = 0;
  private unsubActive: () => void;

  constructor(private host: EditorHost, private ctx: Ctx, private skipSource?: SkipSource) {
    const addKind = (kind: ModKind): void => {
      if (!this.canAdd()) return;
      this.edit((m) => { m.push(defaultMod(kind)); }, 'add');
      this.open[(this.host.get().mods?.length ?? 1) - 1] = true;
      this.activate((this.host.get().mods?.length ?? 1) - 1); // the new modifier is the one the viewport shows handles for
    };
    this.add.addEventListener('click', () => {
      const list = h('div', { class: 'mod-picker-list', role: 'menu' });
      const pop = popover(this.add, list, { width: 280, className: 'mod-picker' });
      for (const [name, kinds] of GROUPS) {
        list.append(h('div', { class: 'mp-group' }, name));
        for (const k of kinds) {
          list.append(h('button', { class: 'menu-item mp-item', role: 'menuitem', type: 'button', onClick: () => { pop.close(); addKind(k); } },
            icon(modIconName(k), 18), h('span', { class: 'mp-text' }, h('span', { class: 'mp-name' }, MOD_DEFS[k].label), h('span', { class: 'mp-hint' }, MOD_DEFS[k].hint))));
        }
      }
      (list.querySelector('.mp-item') as HTMLElement | null)?.focus();
    });
    const body = h('div', { class: 'group-body' }, this.add, this.list,
      h('p', { class: 'muted small' }, 'Modifiers run top to bottom after the sliders above. Order matters. The game builds them too (Shapewright 5.14.0 or newer).'));
    this.el = h('details', { class: 'group mod-stack', open: true }, h('summary', null, icon('chevron', 12), 'Modifier stack', this.count), body);
    this.unsubActive = activeMod.subscribe(() => this.paintActive());
  }

  /** Stops following the active-modifier selection (call when a stack is thrown away). */
  dispose(): void { this.unsubActive(); }

  /** which item this stack belongs to, found by the live modifier list it edits (null while it has no modifiers) */
  private owner(): ModOwner | null {
    try { return ownerOfMods(this.ctx.store.state.params, this.host.get().mods); } catch { return null; }
  }

  private canAdd(): boolean {
    const owner = this.owner();
    const p = this.ctx.store.state.params;
    const source = owner?.kind === 'part' ? p.parts[owner.index]?.id : MAIN_LINK;
    const reserved = owner?.kind === 'group'
      ? p.groups?.some(g => g.instanceOf === owner.id && g.instanceScale)
      : source && p.parts.some(q => q.instanceOf === source && q.instanceScale);
    if ((this.host.get().mods?.length ?? 0) < MAX_MODS - (reserved ? 1 : 0)) return true;
    toast(reserved ? 'The last modifier slot is used by a linked copy’s local scale.' : `Modifier limit reached (${MAX_MODS}).`, 'info');
    return false;
  }

  /** makes modifier `i` of this stack the one the viewport shows handles for */
  private activate(i: number): void {
    const m = this.host.get().mods?.[i];
    const owner = this.owner();
    if (m && owner) activeMod.set({ owner, index: i, kind: m.kind });
  }

  /** the subtle highlight on the active card */
  private paintActive(): void {
    const a = activeMod.get();
    const owner = a ? this.owner() : null;
    const mods = this.host.get().mods ?? [];
    this.cards.forEach((c, i) => c.active(!!a && !!owner && sameOwner(a.owner, owner) && a.index === i && a.kind === mods[i]?.kind));
  }

  /** runs a list change `fn` and keeps the active selection on the same modifier across it */
  private reindexThen(change: { removed?: number; inserted?: number; swapped?: [number, number] }, fn: () => void): void {
    const owner = this.owner();
    fn();
    if (owner) activeMod.reindex(owner, change);
  }

  private edit(fn: (mods: Modifier[]) => void, key: string): void {
    this.host.edit((s) => { const m = (s.mods ??= []); fn(m); if (m.length === 0) delete s.mods; }, `mods:${key}`);
  }

  sync(s: ShapeParams): void {
    const mods = s.mods ?? [];
    this.count.textContent = String(mods.length);
    const sig = mods.map((m) => m.kind).join(',');
    if (sig !== this.sig) this.rebuild(mods);
    mods.forEach((m, i) => this.cards[i]?.sync(m, s.size));
    this.paintActive();
    this.scheduleSkipCheck(s);
  }

  /** Debounced, main-thread: which enabled modifiers the generator would skip. Only runs when something relevant changed. */
  private scheduleSkipCheck(s: ShapeParams): void {
    const active = (s.mods ?? []).some((m) => m.on);
    if (!active) { window.clearTimeout(this.skipTimer); this.skipKey = ''; if (this.skips.size) { this.skips.clear(); this.paintSkips(); } return; }
    const key = this.skipSource ? this.skipSource.key(s) : JSON.stringify([s.type, s.size, s.values, s.orientation, s.hollow, s.schematic, s.sculpt ?? '', Array.from(s.path), s.mods]);
    if (key === this.skipKey) return;
    this.skipKey = key;
    window.clearTimeout(this.skipTimer);
    this.skipTimer = window.setTimeout(() => {
      let list: ModSkip[] | null = null;
      try { list = this.skipSource ? this.skipSource.check() : skippedForShape(this.host.get()); } catch { list = null; }
      this.skips = new Map((list ?? []).map((x) => [x.index, x]));
      this.paintSkips();
    }, SKIP_DEBOUNCE_MS);
  }

  private paintSkips(): void {
    this.cards.forEach((c, i) => { const k = this.skips.get(i); c.skip(k ? skipMessage(k) : null); });
  }

  private rebuild(mods: Modifier[]): void {
    this.sig = mods.map((m) => m.kind).join(',');
    this.list.textContent = '';
    this.cards = mods.map((m, i) => this.card(m.kind, i, mods.length));
    for (const c of this.cards) this.list.append(c.el);
    this.skips.clear(); this.skipKey = '';
  }

  private card(kind: ModKind, i: number, n: number): Card {
    const def = MOD_DEFS[kind];
    const mod = (): Modifier => this.host.get().mods![i];
    const body = h('div', { class: 'mod-body', hidden: !(this.open[i] ?? true) });
    const title = h('span', { class: 'part-title' }, def.label);
    const toggle = h('button', { class: 'part-toggle', type: 'button', 'aria-expanded': String(!body.hidden), title: def.hint }, icon('chevron', 12), icon(modIconName(kind), 16), title);
    toggle.classList.toggle('open', !body.hidden);
    toggle.addEventListener('click', () => { this.activate(i); body.hidden = !body.hidden; this.open[i] = !body.hidden; toggle.setAttribute('aria-expanded', String(!body.hidden)); toggle.classList.toggle('open', !body.hidden); });
    const eye = h('button', { class: 'btn icon-btn', type: 'button', 'aria-pressed': 'true', title: 'Enable or disable this modifier', onClick: () => this.edit((m) => { m[i].on = !m[i].on; }, `on${i}`) }, icon('eye', 14));
    const actions = h('div', { class: 'part-actions' }, eye,
      iconButton('up', 'Move up', () => { if (i > 0) this.swap(i, i - 1); }),
      iconButton('down', 'Move down', () => { if (i < n - 1) this.swap(i, i + 1); }),
      iconButton('copy', 'Duplicate modifier', () => {
        if (this.canAdd()) this.reindexThen({ inserted: i + 1 }, () => this.edit((m) => { m.splice(i + 1, 0, structuredClone(m[i])); }, `dup${i}`));
      }),
      iconButton('trash', 'Remove modifier', () => this.reindexThen({ removed: i }, () => this.edit((m) => { m.splice(i, 1); }, `del${i}`)), 'danger'));
    const ctls: { spec: ParamSpec; ctl: ParamCtl }[] = def.params.map((spec) => {
      const ctl = paramControl(spec, this.ctx, (v) => this.edit((m) => { m[i].v[spec.key] = v; }, `v${i}:${spec.key}`));
      const label = ctl.el.querySelector('.plabel');
      if (label?.firstChild) label.firstChild.textContent = LABELS[spec.key] ?? spec.key;
      body.append(ctl.el);
      return { spec, ctl };
    });
    const warn = h('div', { class: 'mod-skip', role: 'status' });
    const el = h('section', { class: 'part mod' }, h('div', { class: 'part-head' }, toggle, actions), warn, body);
    // a click anywhere on the card (header, expand toggle, a control) or focus inside it makes it the active modifier
    el.addEventListener('pointerdown', () => this.activate(i));
    el.addEventListener('focusin', () => this.activate(i));
    return {
      el,
      sync: (m, size) => {
        el.classList.toggle('off', !m.on);
        eye.setAttribute('aria-pressed', String(m.on));
        for (const { spec, ctl } of ctls) ctl.sync(m.v[spec.key] ?? spec.default, size);
        void mod;
      },
      skip: (msg) => { warn.textContent = msg ?? ''; el.classList.toggle('skipped', !!msg); },
      active: (on) => { el.classList.toggle('mod-active', on); },
    };
  }

  private swap(a: number, b: number): void {
    this.reindexThen({ swapped: [a, b] }, () => this.edit((m) => { [m[a], m[b]] = [m[b], m[a]]; }, `swap${a}${b}`));
    [this.open[a], this.open[b]] = [this.open[b], this.open[a]];
  }
}
