// Bottom status bar: one line under the 3D view with the live mouse / key hints of the active mode and tool.
//
// Tools push their own hints without touching the app shell:
//   statusBar.setContext({ mode: 'Object', hints: OBJECT_HINTS });   // the base hints of a mode (app.ts)
//   const off = statusBar.pushTool([{ keys: 'E', text: 'extrude: move, click applies' }]); // extra hints while a tool is busy
//   off();                                                           // remove them again
// Tool hints are shown before the mode hints and cleared by setContext.

import { h } from './dom';

export interface Hint { keys: string; text: string }
export interface StatusContext { mode: string; hints: readonly Hint[] }

export const OBJECT_HINTS: readonly Hint[] = [
  { keys: 'LMB', text: 'select / orbit' }, { keys: 'G', text: 'move' }, { keys: 'R', text: 'rotate' }, { keys: 'T', text: 'scale' },
  { keys: 'H', text: 'hide' }, { keys: 'M', text: 'modifier handles' }, { keys: 'Tab', text: 'sculpt edit (on a sculpt) / cycle' }, { keys: '[ ]', text: 'cycle' },
];
export const SCULPT_HINTS: readonly Hint[] = [
  { keys: 'Click', text: 'face' }, { keys: 'Alt+click', text: 'whole flat face' }, { keys: 'Shift+click', text: 'add' }, { keys: 'Drag', text: 'box' }, { keys: 'Ctrl+click', text: 'loop' },
  { keys: 'E', text: 'extrude' }, { keys: 'S', text: 'scale' }, { keys: 'G', text: 'move soft' }, { keys: 'RMB', text: 'orbit' }, { keys: 'Tab', text: 'leave' },
];
/** Same hints for the Blender navigation preset (middle mouse orbits, the left button only selects). */
export const OBJECT_HINTS_BLENDER: readonly Hint[] = [
  { keys: 'LMB', text: 'select' }, { keys: 'MMB', text: 'orbit' }, { keys: 'Shift+MMB', text: 'pan' }, { keys: 'G', text: 'grab' }, { keys: 'R', text: 'rotate' },
  { keys: 'S', text: 'scale (follow mouse, click to place)' }, { keys: 'H', text: 'hide' }, { keys: 'M', text: 'modifier handles' }, { keys: 'Tab', text: 'sculpt edit (on a sculpt) / cycle' }, { keys: '[ ]', text: 'cycle' },
];
export const SCULPT_HINTS_BLENDER: readonly Hint[] = [
  { keys: 'Click', text: 'face' }, { keys: 'Alt+click', text: 'whole flat face' }, { keys: 'Shift+click', text: 'add' }, { keys: 'Drag', text: 'box' }, { keys: 'Ctrl+click', text: 'loop' },
  { keys: 'E', text: 'extrude' }, { keys: 'S', text: 'scale' }, { keys: 'G', text: 'move soft' }, { keys: 'MMB', text: 'orbit' }, { keys: 'Tab', text: 'leave' },
];

/** Accessible name of the 3D canvas for the active navigation preset and mode. */
export function navAriaLabel(nav: 'classic' | 'blender', sculpting: boolean): string {
  const fly = 'W A S D to fly.';
  if (nav === 'blender') return sculpting
    ? `3D preview, sculpt editing. Left-click selects faces, middle-drag to orbit, Shift plus middle-drag to pan, scroll to zoom, ${fly}`
    : `3D preview. Left-click selects, middle-drag to orbit, Shift plus middle-drag to pan, scroll to zoom, ${fly}`;
  return sculpting
    ? `3D preview, sculpt editing. Left-drag box-selects faces, right-drag to orbit, middle-drag to pan, scroll to zoom, ${fly}`
    : `3D preview. Drag to orbit, right-drag to pan, scroll to zoom, ${fly}`;
}

/** One line of text for tests and the aria-label: "LMB select / orbit · G move". */
export function hintsText(hints: readonly Hint[]): string { return hints.map((x) => `${x.keys} ${x.text}`).join(' · '); }

export class StatusBar {
  readonly el = h('div', { class: 'statusbar', role: 'status', 'aria-live': 'off' });
  private modeEl = h('span', { class: 'sb-mode' });
  private listEl = h('span', { class: 'sb-hints' });
  private ctx: StatusContext = { mode: '', hints: [] };
  private tool: { hints: readonly Hint[] }[] = [];

  constructor() { this.el.append(this.modeEl, this.listEl); }

  setContext(c: StatusContext): void {
    this.ctx = c;
    this.tool = [];
    this.render();
  }

  /** Extra hints while a tool is busy. Returns the function that removes them. */
  pushTool(hints: readonly Hint[]): () => void {
    const entry = { hints };
    this.tool.push(entry);
    this.render();
    return () => { this.tool = this.tool.filter((t) => t !== entry); this.render(); };
  }

  get text(): string { return hintsText([...this.tool.flatMap((t) => t.hints), ...this.ctx.hints]); }

  private render(): void {
    this.modeEl.textContent = this.ctx.mode;
    this.modeEl.hidden = !this.ctx.mode;
    const frag = document.createDocumentFragment();
    const all = [...this.tool.flatMap((t) => t.hints), ...this.ctx.hints];
    all.forEach((x, i) => {
      if (i > 0) frag.append(h('span', { class: 'sb-sep', 'aria-hidden': 'true' }, '·'));
      frag.append(h('span', { class: 'sb-hint' }, h('kbd', null, x.keys), ' ', x.text));
    });
    this.listEl.replaceChildren(frag);
    this.el.setAttribute('aria-label', `${this.ctx.mode}: ${hintsText(all)}`);
  }
}
