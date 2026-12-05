// App shell: wires the store, the generation worker, the panels and the viewport together.

import { defaultParams, specs } from '../gen';
import type { ShapeParams } from '../gen/types';
import { loadBlocks } from '../palette';
import type { GenArgs } from '../worker/protocol';
import { ATLAS } from './blocks';
import { DesignersMode } from './designers';
import { RoomsMode } from './rooms';
import { ConceptMode } from './concept';
import { DocClient } from './docClient';
import { ToolsMode } from './tools';
import { GenClient, type Frame, type GenFrame } from './client';
import { moveOnlyDelta, splitPlan } from '../gen/dragSplit';
import { shapeLabel, shapePicker } from './controls';
import type { Ctx } from './ctx';
import { ShapeEditor } from './editor';
import { clear, closePopover, download, h, icon, iconButton, installWheelAdjust, lsGet, lsSet, menu, popover, toast } from './dom';
import { ExportPanel, MaterialsPanel } from './outputs';
import { PalettePanel } from './palette';
import { FitSetting } from './fitPanel';
import { PartsPanel } from './parts';
import { displayName, reshape, rowOf } from './outlinerLogic';
import { MAIN_SEL, PartGizmo } from './partGizmo';
import { ringSpec } from './brushPreview';
import { isGroupSel } from './groupSel';
import { SculptEditor } from './sculptEdit';
import { SchematicRegistry } from './schematics';
import { Store, decodeShare, defaultProject, parseAnyText, type ChangeKind, type Project } from './store';
import { Thumbs } from './thumbs';
import { Viewport } from './viewport';
import { installBlurOnRelease, isTextEntryTarget, isTypingTarget } from './keys';
import { SculptCard } from './sculptCard';
import { OBJECT_HINTS, OBJECT_HINTS_BLENDER, SCULPT_HINTS, SCULPT_HINTS_BLENDER, StatusBar } from './statusbar';
import { setHighlightTarget } from './highlight';
import { game, gameButton } from './game';
import { ToolRail } from './toolRail';

type Mode = 'shapes' | 'designers' | 'rooms' | 'concept' | 'tools';
const MODES: { id: Mode; label: string; icon: string; hint: string }[] = [
  { id: 'shapes', label: 'Shapes', icon: 'cube', hint: 'Build solid shapes from presets and parts' },
  { id: 'designers', label: 'Designers', icon: 'grid', hint: 'Paint floor, wall and ceiling patterns' },
  { id: 'rooms', label: 'Rooms', icon: 'home', hint: 'Build rooms, buildings and layouts from the designers' },
  { id: 'concept', label: 'Concept', icon: 'wand', hint: 'Describe a build or paste a reference image and let a model design it' },
  { id: 'tools', label: 'Tools', icon: 'wrench', hint: 'Edit, combine, convert and measure any schematic' },
];

const THROTTLE_MS = 60;
/** a full (textured) build slower than this makes slider drags use flat previews */
const FAST_PREVIEW_ABOVE_MS = 45;
/** drag preview: flat colours for the halves when a whole build took longer than this */
const SPLIT_FLAT_ABOVE_MS = 400;
/** drag preview: while a move only shifts the dragged mesh, ask the worker for fresh boxes at most this often */
const SPLIT_BOXES_MS = 120;
/** drag preview: builds that rebuild faster than this keep the plain whole rebuild (the split only adds a round trip there) */
const SPLIT_ABOVE_MS = 50;

const $ = <T extends HTMLElement>(id: string): T => document.getElementById(id) as T;
const isTextField = isTextEntryTarget;

export async function startApp(): Promise<{ store: Store; client: GenClient; viewport: Viewport; ctx: Ctx }> {
  installWheelAdjust();
  installBlurOnRelease();
  // the block catalog is needed by every panel (thumbnails, names), so it loads before they are built
  const blocks = await loadBlocks(`${import.meta.env.BASE_URL}blocks/blocks.json`);

  // ---------------------------------------------------------------------------------------------- state
  const hashProject = ((): Project | null => {
    const m = /^#p=(.+)$/.exec(location.hash);
    if (!m) return null;
    try { return decodeShare(m[1]); } catch { return null; }
  })();
  if (location.hash.startsWith('#p=')) history.replaceState(null, '', location.pathname + location.search);
  const store = new Store(hashProject ?? Store.restore() ?? defaultProject());
  const client = new GenClient();
  const docs = new DocClient();
  let mode: Mode = 'shapes';
  const thumbs = new Thumbs();
  const schematics = new SchematicRegistry(client);
  const fit = new FitSetting(() => store.state.palette);
  const ctx: Ctx = { store, client, schematics, thumbs, fit, importFiles: (f) => importFiles(f) };

  // ---------------------------------------------------------------------------------------------- theme
  const media = window.matchMedia('(prefers-color-scheme: light)');
  const applyTheme = (t: 'light' | 'dark'): void => { document.documentElement.dataset.theme = t; viewport.setTheme(t === 'light'); };
  const savedTheme = lsGet('shapewright.theme');
  const viewport = new Viewport();
  $('stage').appendChild(viewport.el);
  // bottom status bar: mouse / key hints of the active mode (tools can add their own via statusBar.pushTool)
  const statusBar = new StatusBar();
  $('stage').appendChild(statusBar.el);
  let sculptEditing = false;
  function refreshHints(): void {
    const blender = viewport.navigation === 'blender';
    statusBar.setContext(sculptEditing
      ? { mode: 'Sculpt', hints: blender ? SCULPT_HINTS_BLENDER : SCULPT_HINTS }
      : { mode: 'Object', hints: blender ? OBJECT_HINTS_BLENDER : OBJECT_HINTS });
  }
  viewport.onNavigation(() => refreshHints());
  refreshHints();
  setHighlightTarget((spec) => viewport.highlightBlocks(spec));
  const themeBtn = iconButton('sun', 'Toggle light / dark theme', () => {
    const next = document.documentElement.dataset.theme === 'light' ? 'dark' : 'light';
    lsSet('shapewright.theme', next); applyTheme(next); themeBtn.replaceChildren(icon(next === 'light' ? 'moon' : 'sun'));
  });
  applyTheme(savedTheme === 'light' || savedTheme === 'dark' ? savedTheme : media.matches ? 'light' : 'dark');
  themeBtn.replaceChildren(icon(document.documentElement.dataset.theme === 'light' ? 'moon' : 'sun'));

  // ---------------------------------------------------------------------------------------------- left panel
  const editor = new ShapeEditor({
    get: () => store.state.params,
    edit: (fn, key) => store.update((p) => fn(p.params), { key }),
  }, ctx);
  const picker = shapePicker(ctx, (type) => { pickShape(type); closePopover(); });
  const shapeTitle = h('span', { class: 'current' });
  const left = $('left');
  // the shape list lives in a flyout opened from the rail's Shape button; the rail holds the other Shapes-mode tools
  const SHAPE_KEY = '/';
  let shapeFlyout: ReturnType<typeof popover> | null = null;
  const flyoutBody = h('div', { class: 'shape-flyout' },
    h('div', { class: 'flyout-head' }, h('span', { class: 'muted' }, 'Shape for:'), shapeTitle),
    picker.el,
    h('p', { class: 'muted left-help' }, 'Pick a shape. Changes the object named above: select a part in the Parts tab to change that part instead. Sizes and options are in the Parts tab on the right.'));
  function placeFlyout(): void {
    const pop = shapeFlyout, btn = rail.button('shape');
    if (!pop || !btn) return;
    if (window.matchMedia('(max-width: 1020px)').matches) return; // drawer: the popover's own placement (below the button) fits
    const r = btn.getBoundingClientRect();
    pop.el.style.left = `${Math.round(r.right + 8)}px`;
    pop.el.style.top = `${Math.round(Math.max(8, Math.min(r.top, window.innerHeight - pop.el.offsetHeight - 8)))}px`;
  }
  function openShapeFlyout(): void {
    const btn = rail.button('shape');
    if (!btn) return;
    if (shapeFlyout) { closePopover(); return; }
    const pop = popover(btn, flyoutBody, { width: 332, className: 'shape-flyout-pop', onClose: () => { shapeFlyout = null; window.removeEventListener('resize', placeFlyout); rail.setExpanded('shape', false); } });
    shapeFlyout = pop;
    rail.setExpanded('shape', true);
    placeFlyout();
    window.addEventListener('resize', placeFlyout);
    syncPicker();
    picker.focusSearch();
  }
  // gizmo and sculpt buttons stay the single source of truth: the rail clicks them and mirrors their state
  /** a greyed-out tool tells the reason instead of doing nothing */
  const act = (id: string, fn: () => void): void => { const why = rail.button(id)?.dataset.why; if (why) toast(why, 'info'); else fn(); };
  const rail: ToolRail = new ToolRail([
    { label: 'Transform', items: [
      { id: 'move', label: 'Move', key: 'G', icon: 'move', toggle: true, onClick: () => act('move', () => gizmoBtn(0)?.click()) },
      { id: 'rotate', label: 'Rotate', key: 'R', icon: 'rotate', toggle: true, onClick: () => act('rotate', () => gizmoBtn(1)?.click()) },
      { id: 'scale', label: 'Scale', key: 'T', icon: 'scale', toggle: true, onClick: () => act('scale', () => gizmoBtn(2)?.click()) },
    ] },
    { label: 'Edit', items: [
      { id: 'sculpt', label: 'Sculpt', key: 'Tab', icon: 'sculpt', toggle: true, onClick: () => act('sculpt', () => sculptBtn()?.click()) },
      { id: 'shape', label: 'Shape', key: SHAPE_KEY, icon: 'cube', popup: true, onClick: () => openShapeFlyout() },
    ] },
    { label: 'Actions', items: [
      { id: 'add', label: 'Add part', key: 'Insert', icon: 'plus', onClick: () => parts.add() },
      { id: 'fit', label: 'Fit view', key: 'F', icon: 'fit', onClick: () => viewport.view.fitToContent() },
    ] },
  ]);
  left.append(rail.el);
  const gizmoBtn = (i: number): HTMLButtonElement | undefined => partGizmo.bar.querySelectorAll('button')[i] as HTMLButtonElement | undefined;
  const sculptBtn = (): HTMLButtonElement | undefined => sculpt.bar.querySelector('button') as HTMLButtonElement | undefined;
  /** keep a rail button in step with the toolbar button it drives (pressed, greyed-out + reason, hidden) */
  function mirrorRail(id: string, src: HTMLButtonElement | undefined, hiddenBy?: HTMLElement, hiddenReason?: string): void {
    if (!src) return;
    const sync = (): void => {
      rail.setPressed(id, src.getAttribute('aria-pressed') === 'true');
      const blocked = src.disabled || src.getAttribute('aria-disabled') === 'true';
      rail.setDisabled(id, hiddenReason && hiddenBy?.hidden ? hiddenReason : blocked ? (src.title || 'Not available') : null);
    };
    new MutationObserver(sync).observe(src, { attributes: true, attributeFilter: ['aria-pressed', 'aria-disabled', 'disabled', 'title'] });
    const wrap = hiddenBy ?? src.parentElement;
    if (wrap) new MutationObserver(sync).observe(wrap, { attributes: true, attributeFilter: ['hidden'] });
    sync();
  }

  /** the object the left picker changes: the part shown in the Parts tab, else the main shape */
  function pickTarget(): { id: number; shape: ShapeParams } {
    const root = store.state.params, id = parts.targetId;
    const shape = id === MAIN_SEL ? root : root.parts[id]?.shape;
    return shape ? { id, shape } : { id: MAIN_SEL, shape: root };
  }
  /** header ("Shape for: 2. Sphere") and highlighted card follow the targeted object */
  function syncPicker(): void {
    const { id, shape } = pickTarget();
    const name = displayName(shape.name, rowOf(id), shapeLabel(shape.type));
    shapeTitle.textContent = name;
    rail.setLabel('shape', `Shape: ${name}`, SHAPE_KEY);
    picker.sync(shape.type);
  }
  function pickShape(type: string): void {
    const { id, shape } = pickTarget();
    // a linked instance takes its shape from its original (gen/instances.ts): changing it here would be undone at once
    if (id >= 0 && store.state.params.parts[id]?.instanceOf !== undefined) { toast('This part is a linked instance: change the shape of its original, or press Make unique.', 'info'); return; }
    if (shape.type === 'SCULPT' && type !== 'SCULPT' && !window.confirm('Replace the sculpt with a new shape? The edited blocks are lost (Undo brings them back).')) return;
    store.update((p) => {
      if (id === MAIN_SEL) p.params = reshape(p.params, type, true);
      else { const q = p.params.parts[id]; if (q) q.shape = reshape(q.shape, type, false); }
    }, { label: id === MAIN_SEL ? 'Change main shape' : 'Change part shape' });
  }

  // ---------------------------------------------------------------------------------------------- right panel
  const parts = new PartsPanel(ctx);
  parts.mountMain(editor.el);
  parts.onTarget = () => syncPicker();
  const partGizmo = new PartGizmo(viewport.view, ctx);
  viewport.extraBar.append(partGizmo.bar);
  const sculpt = new SculptEditor(viewport.view, ctx, partGizmo);
  viewport.extraBar.append(sculpt.bar);
  sculpt.statusBar = statusBar;
  partGizmo.modHandles.statusBar = statusBar;
  const sculptCard = new SculptCard();
  $('stage').appendChild(sculptCard.el);
  sculpt.onEditingChange((on) => { sculptEditing = on; viewport.setSculpting(on); sculptCard.show(on); refreshHints(); });
  // a group id (groupSel) drives the gizmo only; the sculpt editor knows parts and the main shape
  viewport.setSelectionCenter(() => partGizmo.selectionCenter());
  partGizmo.onSelect = (i) => { parts.setSelected(i); sculpt.select(isGroupSel(i) ? -1 : i); if (viewport.orbitsSelection) viewport.refocus(); };
  parts.boxSource = () => partGizmo.currentBoxes();
  ctx.client.addFrameListener(() => parts.syncAlign());
  parts.transformApi = partGizmo;
  partGizmo.onBoxes = () => parts.syncTransform();
  partGizmo.onMultiChange((ids) => parts.setMulti(ids));
  parts.onMulti = (ids) => partGizmo.setMulti(ids);
  parts.onSelect = (i) => { partGizmo.select(i, false); sculpt.select(isGroupSel(i) ? -1 : i); if (viewport.orbitsSelection) viewport.refocus(); };
  viewport.hoverInfo = (p) => partGizmo.hoverName(p);
  // start with the main shape selected everywhere so the Sculpt button and highlights match on first load
  partGizmo.select(MAIN_SEL, false); sculpt.select(MAIN_SEL);
  partGizmo.actions = { add: () => parts.add(), duplicate: (i) => parts.duplicate(i), remove: (i) => parts.remove(i), duplicateMain: () => parts.duplicateMain(), removeMain: () => parts.removeMain(), toggleHidden: (i) => parts.toggleHidden(i), showAll: () => parts.showAll(), instance: (i) => parts.instance(i) };
  ['move', 'rotate', 'scale'].forEach((id, i) => mirrorRail(id, gizmoBtn(i), partGizmo.bar));
  mirrorRail('sculpt', sculptBtn(), sculpt.bar, 'Select a sculpt object to edit it face by face');
  // tool ring: the sculpt amount box means the brush radius for Fill / Erase, the knife width for Knife; Loop cut and the face tools show a line / the face cell
  viewport.brush.spec = () => { const t = sculpt.toolInfo; return t.editing ? ringSpec(t) : null; };
  {
    const box = sculpt.bar.querySelector('#sculpt-amount');
    const refresh = (): void => viewport.brush.refresh();
    box?.addEventListener('input', refresh);
    box?.addEventListener('change', refresh);
    if (box) new MutationObserver(refresh).observe(box, { attributes: true, attributeFilter: ['aria-label'] });
    if (box?.parentElement) new MutationObserver(refresh).observe(box.parentElement, { attributes: true, attributeFilter: ['hidden'] });
    sculpt.bar.addEventListener('click', refresh);
    // tool switches by key (F / X / N / K) flip aria-pressed on the tool buttons
    new MutationObserver(refresh).observe(sculpt.bar, { attributes: true, attributeFilter: ['aria-pressed'], subtree: true });
  }
  const palette = new PalettePanel(ctx);
  const materials = new MaterialsPanel(ctx);
  const exportPanel = new ExportPanel(ctx, () => viewport.screenshot(`${store.state.name || 'shapewright'}`.replace(/[^\w.-]+/g, '_')));
  const tabs: { id: string; label: string; icon: string; panel: { el: HTMLElement; sync?: () => void } }[] = [
    { id: 'parts', label: 'Parts', icon: 'layers', panel: parts },
    { id: 'palette', label: 'Palette', icon: 'cube', panel: palette },
    { id: 'materials', label: 'Materials', icon: 'list', panel: { el: h('div', null, fit.el, materials.el) } },
    { id: 'export', label: 'Export', icon: 'download', panel: exportPanel },
  ];
  let activeTab = lsGet('shapewright.tab') ?? 'parts';
  if (!tabs.some((t) => t.id === activeTab)) activeTab = 'parts';
  const tabList = h('div', { class: 'tabs', role: 'tablist', 'aria-label': 'Project panels' });
  const tabButtons = new Map<string, HTMLButtonElement>();
  const panes = new Map<string, HTMLElement>();
  const partsBadge = h('span', { class: 'badge', hidden: true });
  for (const t of tabs) {
    const b = h('button', { class: 'tab', type: 'button', role: 'tab', id: `tab-${t.id}`, 'aria-controls': `pane-${t.id}`, onClick: () => selectTab(t.id) }, icon(t.icon, 14), h('span', null, t.label));
    if (t.id === 'parts') b.appendChild(partsBadge);
    tabButtons.set(t.id, b);
    tabList.appendChild(b);
    const pane = h('div', { class: 'pane', role: 'tabpanel', id: `pane-${t.id}`, 'aria-labelledby': `tab-${t.id}` }, t.panel.el);
    panes.set(t.id, pane);
  }
  tabList.addEventListener('keydown', (e) => {
    const i = tabs.findIndex((t) => t.id === activeTab);
    if (e.key === 'ArrowRight' || e.key === 'ArrowLeft') {
      const n = tabs[(i + (e.key === 'ArrowRight' ? 1 : tabs.length - 1)) % tabs.length].id;
      selectTab(n); tabButtons.get(n)!.focus(); e.preventDefault();
    }
  });
  function selectTab(id: string): void {
    activeTab = id;
    lsSet('shapewright.tab', id);
    for (const [k, b] of tabButtons) { const on = k === id; b.setAttribute('aria-selected', String(on)); b.tabIndex = on ? 0 : -1; panes.get(k)!.hidden = !on; }
    syncRight();
  }
  const right = $('right');
  right.append(tabList, ...panes.values());
  // the Shapes panels live in wrappers so the other modes can swap them out
  const shapesLeft = h('div', { class: 'mode-shapes' }); shapesLeft.append(...Array.from(left.childNodes)); left.append(shapesLeft);
  const shapesRight = h('div', { class: 'mode-shapes' }); shapesRight.append(...Array.from(right.childNodes)); right.append(shapesRight);
  function syncRight(): void {
    (tabs.find((t) => t.id === activeTab)!.panel as { sync?: () => void }).sync?.();
  }

  // ---------------------------------------------------------------------------------------------- top bar
  const nameInput = h('input', { class: 'input name only-shapes', type: 'text', 'aria-label': 'Project name', maxlength: 80, spellcheck: 'false' });
  nameInput.addEventListener('input', () => store.update((p) => { p.name = nameInput.value.slice(0, 80); }, { key: 'name' }));
  const undoBtn = iconButton('undo', 'Undo (Ctrl+Z)', () => undoCur());
  const redoBtn = iconButton('redo', 'Redo (Ctrl+Shift+Z)', () => redoCur());
  const historyBtn = iconButton('chevron', 'History: jump back or forward to any recent step', () => openHistory(historyBtn), 'only-shapes');
  historyBtn.setAttribute('aria-haspopup', 'dialog');
  function openHistory(anchor: HTMLElement): void {
    const redo = store.redoLabels(), undo = store.undoLabels();
    const list = h('div', { class: 'hist-list', role: 'list' });
    const item = (label: string, cls: string, fn: (() => void) | null): HTMLElement => fn
      ? h('button', { class: `menu-item ${cls}`, type: 'button', role: 'listitem', onClick: () => { pop.close(); fn(); } }, h('span', null, label))
      : h('div', { class: `menu-item ${cls}`, role: 'listitem', 'aria-current': 'step' }, h('span', null, label));
    for (let j = redo.length - 1; j >= 0; j--) list.append(item(redo[j], 'redo', () => store.redoSteps(j + 1)));
    list.append(item('Now', 'current', null));
    undo.forEach((l, i) => list.append(item(l, 'undo', () => store.undoSteps(i + 1))));
    if (!redo.length && !undo.length) list.append(h('p', { class: 'muted pad' }, 'No history yet.'));
    const pop = popover(anchor, h('div', { class: 'hist-pop' }, list), { width: 240, align: 'end' });
  }
  const modeButtons = new Map<Mode, HTMLButtonElement>();
  const modeSwitch = h('div', { class: 'mode-switch', role: 'radiogroup', 'aria-label': 'Mode' }, MODES.map((m) => {
    const b = h('button', { class: 'mode-btn', type: 'button', role: 'radio', 'aria-checked': 'false', title: m.hint, onClick: () => setMode(m.id) }, icon(m.icon, 14), h('span', { class: 'lbl' }, m.label));
    modeButtons.set(m.id, b);
    return b;
  }));
  const presetsBtn = h('button', { class: 'btn only-shapes', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false', onClick: () => openPresets(presetsBtn) }, icon('folder', 14), h('span', { class: 'lbl' }, 'Presets'));
  const fileInput = h('input', { type: 'file', multiple: true, hidden: true, 'aria-hidden': 'true', tabindex: -1, accept: '.nbt,.litematic,.schem,.schematic,.json,.txt' });
  fileInput.addEventListener('change', () => { if (fileInput.files?.length) void importFiles(fileInput.files); fileInput.value = ''; });
  const importBtn = h('button', { class: 'btn hide-designers', type: 'button', title: 'Import a schematic, preset or share code (or drop it anywhere)', onClick: (e: MouseEvent) => {
    if (mode === 'tools') { fileInput.click(); return; }
    menu(e.currentTarget as HTMLElement, [
      { label: 'Open file…', icon: 'upload', onClick: () => fileInput.click() },
      { label: 'Paste code or link…', icon: 'link', onClick: () => pasteDialog(importBtn) },
    ]);
  } }, icon('upload', 14), h('span', { class: 'lbl' }, 'Import'), fileInput);
  const leftToggle = iconButton('panelLeft', 'Toggle tool rail', () => togglePanel('left'), 'panel-toggle');
  const rightToggle = iconButton('panelRight', 'Toggle project panel', () => togglePanel('right'), 'panel-toggle');
  const helpBtn = iconButton('help', 'Shortcuts and tips', () => openHelp(helpBtn));
  $('topbar').append(
    h('div', { class: 'brand' }, h('span', { class: 'logo', 'aria-hidden': 'true' }, icon('cube', 18)), h('span', { class: 'brand-name' }, 'Shapewright')),
    modeSwitch,
    nameInput,
    h('div', { class: 'tb-group' }, undoBtn, redoBtn, historyBtn),
    presetsBtn, importBtn,
    h('div', { class: 'spacer' }),
    gameButton(), helpBtn, themeBtn, leftToggle, rightToggle);
  const app = $('app');
  function togglePanel(side: 'left' | 'right'): void {
    const other = side === 'left' ? 'hide-right' : 'hide-left';
    const cls = side === 'left' ? 'hide-left' : 'hide-right';
    app.classList.toggle(cls);
    // on narrow screens the panels overlay the view: only one at a time
    if (window.matchMedia('(max-width: 1020px)').matches && !app.classList.contains(cls)) app.classList.add(other);
    lsSet('shapewright.panels', `${app.classList.contains('hide-left') ? 1 : 0}${app.classList.contains('hide-right') ? 1 : 0}`);
    leftToggle.setAttribute('aria-pressed', String(!app.classList.contains('hide-left')));
    rightToggle.setAttribute('aria-pressed', String(!app.classList.contains('hide-right')));
  }
  {
    const narrow = window.matchMedia('(max-width: 1020px)').matches;
    const saved = lsGet('shapewright.panels');
    if (narrow) app.classList.add('hide-left', 'hide-right');
    else if (saved) { if (saved[0] === '1') app.classList.add('hide-left'); if (saved[1] === '1') app.classList.add('hide-right'); }
    leftToggle.setAttribute('aria-pressed', String(!app.classList.contains('hide-left')));
    rightToggle.setAttribute('aria-pressed', String(!app.classList.contains('hide-right')));
  }

  // crossing into the narrow layout closes both drawers so they never cover the view uninvited
  window.matchMedia('(max-width: 1020px)').addEventListener('change', (e) => {
    if (e.matches) app.classList.add('hide-left', 'hide-right');
    leftToggle.setAttribute('aria-pressed', String(!app.classList.contains('hide-left')));
    rightToggle.setAttribute('aria-pressed', String(!app.classList.contains('hide-right')));
  });

  // ---------------------------------------------------------------------------------------------- presets menu
  function openPresets(anchor: HTMLElement): void {
    const name = h('input', { class: 'input', type: 'text', 'aria-label': 'Preset name', placeholder: 'Preset name', maxlength: 60, value: store.state.name === 'Untitled' ? '' : store.state.name });
    const list = h('div', { class: 'plist' });
    const render = (): void => {
      clear(list);
      const items = Store.listPresets().sort((a, b) => b.time - a.time);
      if (items.length === 0) list.append(h('p', { class: 'muted pad' }, 'No saved presets yet. Presets live in this browser.'));
      for (const it of items) {
        const label = h('button', { class: 'plabel-btn', type: 'button', title: 'Load this preset', onClick: () => { store.loadPreset(it.id); pop.close(); toast(`Loaded ${it.name}`, 'ok'); } },
          h('span', { class: 'n' }, it.name), h('span', { class: 'muted small' }, new Date(it.time).toLocaleDateString()));
        const rename = iconButton('edit', `Rename ${it.name}`, () => {
          const inp = h('input', { class: 'input', type: 'text', value: it.name, 'aria-label': 'New name', maxlength: 60 });
          row.replaceChildren(inp, iconButton('check', 'Save name', () => commit()));
          const commit = (): void => { Store.renamePreset(it.id, inp.value); render(); };
          inp.addEventListener('keydown', (e) => { if (e.key === 'Enter') commit(); });
          inp.focus(); inp.select();
        });
        const del = iconButton('trash', `Delete ${it.name}`, () => { Store.deletePreset(it.id); render(); }, 'danger');
        const row = h('div', { class: 'prow' }, label, rename, del);
        list.appendChild(row);
      }
    };
    const save = h('button', { class: 'btn primary', type: 'button', onClick: () => {
      const e = store.savePreset(name.value || store.state.name || 'Preset');
      toast(`Saved ${e.name}`, 'ok'); render();
    } }, icon('save', 14), 'Save');
    name.addEventListener('keydown', (e) => { if (e.key === 'Enter') save.click(); });
    const body = h('div', { class: 'presets' }, h('div', { class: 'row gap' }, name, save), list);
    const pop = popover(anchor, body, { width: 320 });
    render();
    name.focus();
  }

  function pasteDialog(anchor: HTMLElement): void {
    const ta = h('textarea', { class: 'input mono', rows: 4, placeholder: 'Paste a share code (EBS1:… or P1.…), a link with #p=…, or preset JSON', 'aria-label': 'Share code or link' });
    const go = h('button', { class: 'btn primary', type: 'button', onClick: () => { if (importText(ta.value, 'Pasted')) pop.close(); } }, 'Import');
    const pop = popover(anchor, h('div', { class: 'paste' }, ta, h('div', { class: 'row gap' }, go)), { width: 340 });
    ta.focus();
  }

  function openHelp(anchor: HTMLElement): void {
    const row = (k: string, v: string): HTMLElement => h('div', { class: 'krow' }, h('kbd', null, k), h('span', null, v));
    popover(anchor, h('div', { class: 'help-pop' },
      h('h3', { class: 'sub' }, 'Shortcuts'),
      row('Ctrl+Z', 'Undo'), row('Ctrl+Shift+Z', 'Redo'), row('Ctrl+Y', 'Redo (also Ctrl+Shift+Z)'), row('F', 'Frame selected part, or fit view'), row('Shift+F', 'Fit view'), row('1 – 7', 'Iso, top, front, back, left, right, bottom'), row('Numpad 5', 'Perspective / orthographic'), row('/', 'Open the shape list (Shape button in the tool rail) and search it'), row('Tool rail', 'Up / Down / Home / End move between tools, Enter or Space picks one'),
      h('h3', { class: 'sub' }, 'Parts (Shapes tab)'),
      row('Click', 'Select a part in the view; a part in a group selects its group first, click the same spot again to select the part'), row('G  R  T', 'Move, rotate, scale gizmo'), row('Esc  right-click', 'Cancel a gizmo drag; Esc also deselects'), row('Del  X', 'Delete selected part'), row('Ctrl+D', 'Duplicate part'), row('Ctrl+C  Ctrl+V', 'Copy / paste the selected parts'), row('F2', 'Rename the selected object'), row('H  Shift+H', 'Hide / show the selected object; show all'),
      row('Insert  +', 'Add part'), row('[  ]  Tab', 'Previous / next part (Shift+Tab back)'), row('Arrows  PgUp  PgDn', 'Nudge part (Shift = 5)'),
      row('W A S D  Q  E  Space  C', 'Fly the camera (Q down, E up, Shift = fast)'), row('ViewCube', 'Click a face, edge or corner to snap the view; drag to orbit'),
      h('h3', { class: 'sub' }, 'Sculpt edit (Sculpt button on a sculpt object)'),
      row('Click', 'Select a face (Shift adds, Alt = flat region, drag = box)'), row('Ctrl+click', 'Select the loop around the part'), row('Right drag', 'Orbit (middle drag pans)'), row('A', 'Select all faces / none'), row('E', 'Extrude: drag or type a distance, click / Enter applies, Esc cancels, - carves'),
      row('↑ ↓  PgUp PgDn  + -', 'Push / pull the faces'), row('I  B', 'Inset, bevel: like E, drag or type the amount, Enter applies, Esc cancels'), row('K', 'Loop cut at the cursor (axis X Y Z)'), row('N', 'Knife: cut the band under the cursor'),
      row('F  X', 'Fill / erase brush'), row('Esc', 'Brush off, clear faces, then leave'),
      h('h3', { class: 'sub' }, 'Designers editor'),
      row('B  G  E  I', 'Brush, fill, eraser, eyedropper'), row('1 – 5', 'Pick a slot'), row('[  ]', 'Brush size'), row('T', 'Toggle grid'), row('Wheel / right drag', 'Zoom / pan'),
      h('h3', { class: 'sub' }, 'Sliders'),
      row('Shift', 'Fine steps while dragging'), row('Double-click', 'Reset to default'),
      h('h3', { class: 'sub' }, 'Mouse'),
      row('Left drag', 'Orbit'), row('Right drag', 'Pan'), row('Wheel', 'Zoom to cursor'), row('Touch', 'Two fingers pan and pinch-zoom. The Orbit / Edit button (touch screens) picks what one finger does: orbit, or work the gizmo and sculpt tools'), row('View menu', 'Navigation: Classic or Blender (middle mouse orbits)'),
      h('p', { class: 'muted small' }, 'Everything saves to this browser automatically. Drop a .nbt, .litematic or .schem file, a preset .json or a share code anywhere to import it.')),
    { align: 'end', width: 320 });
  }

  // ---------------------------------------------------------------------------------------------- import
  function importText(text: string, source: string): boolean {
    try {
      const next = parseAnyText(text, store.state);
      if (next.params === store.state.params) return false;
      if (source !== 'Pasted' && next.name === store.state.name) next.name = source.replace(/\.[^.]+$/, '') || next.name;
      store.load(next);
      toast(`${source === 'Pasted' ? 'Imported' : `Imported ${source}`}: ${shapeLabel(next.params.type)}${next.params.parts.length ? ` + ${next.params.parts.length} parts` : ''}`, 'ok');
      return true;
    } catch (e) {
      const m = (e as Error).message;
      toast(/atob|decode|JSON|Unexpected token/i.test(m) ? 'Could not import: that is not a valid share code or preset' : `Could not import: ${m}`, 'error', 5000);
      return false;
    }
  }

  async function importFiles(files: FileList | File[]): Promise<void> {
    if (mode !== 'shapes') {
      if (mode === 'designers' || mode === 'rooms' || mode === 'concept') setMode('tools');
      await tools.loadFiles(Array.from(files));
      return;
    }
    for (const f of Array.from(files)) {
      try {
        if (/\.(json|txt)$/i.test(f.name)) { importText(await f.text(), f.name); continue; }
        const bytes = new Uint8Array(await f.arrayBuffer());
        // text pasted as a file (share codes)
        if (bytes.length < 200_000 && /^(EBS1:|P1\.|\{)/.test(new TextDecoder().decode(bytes.subarray(0, 8)))) { importText(new TextDecoder().decode(bytes), f.name); continue; }
        const info = await schematics.add(bytes, f.name);
        store.update((p) => {
          p.params = { ...defaultParams('SCHEMATIC'), schematic: info.name, parts: p.params.parts, centerBlock: p.params.centerBlock, ...(p.params.groups ? { groups: p.params.groups } : {}) };
          if (p.name === 'Untitled') p.name = info.name;
        }, { label: 'Import schematic' });
        toast(`Imported ${info.name}: ${info.size.join(' × ')}, ${info.blocks.toLocaleString()} blocks`, 'ok');
      } catch (e) { toast(`Could not import ${f.name}: ${(e as Error).message}`, 'error', 6000); }
    }
  }

  const dropzone = h('div', { class: 'dropzone', hidden: true }, h('div', null, icon('upload', 28), h('p', null, 'Drop to import'), h('p', { class: 'muted' }, '.nbt, .litematic, .schem, preset .json or a share code')));
  document.body.appendChild(dropzone);
  let dragDepth = 0;
  const hasFiles = (e: DragEvent): boolean => !!e.dataTransfer && Array.from(e.dataTransfer.types).some((t) => t === 'Files' || t === 'text/plain');
  window.addEventListener('dragenter', (e) => { if (!hasFiles(e)) return; dragDepth++; dropzone.hidden = false; });
  window.addEventListener('dragleave', () => { dragDepth = Math.max(0, dragDepth - 1); if (dragDepth === 0) dropzone.hidden = true; });
  window.addEventListener('dragover', (e) => { if (hasFiles(e)) e.preventDefault(); });
  window.addEventListener('drop', (e) => {
    dragDepth = 0; dropzone.hidden = true;
    if (!e.dataTransfer) return;
    e.preventDefault();
    if (e.dataTransfer.files.length) void importFiles(e.dataTransfer.files);
    else if (mode === 'shapes') { const t = e.dataTransfer.getData('text/plain'); if (t) importText(t, 'Pasted'); }
  });
  window.addEventListener('paste', (e) => {
    if (isTextField(e.target)) return;
    const t = e.clipboardData?.getData('text/plain');
    if (mode === 'shapes' && t && /^(EBS1:|P1\.|\{|.*#p=)/s.test(t.trim())) { e.preventDefault(); importText(t, 'Pasted'); }
  });

  // ---------------------------------------------------------------------------------------------- modes
  const stage = $('stage');
  const designers: DesignersMode = new DesignersMode({
    docs, viewport,
    sendToTools: (grid, name) => { setMode('tools'); tools.receive(grid, name); },
  });
  const rooms: RoomsMode = new RoomsMode({
    docs, viewport,
    sendToTools: (grid, name) => { setMode('tools'); tools.receive(grid, name); },
  });
  const concept: ConceptMode = new ConceptMode({
    docs, viewport,
    sendToTools: (grid, name) => { setMode('tools'); tools.receive(grid, name); },
  });
  const tools: ToolsMode = new ToolsMode({
    docs, viewport,
    shapeGrid: async () => {
      const s = store.state;
      const grid = await client.grid({ params: s.params, palette: s.palette, seed: s.seed, fit: fit.args() });
      return grid.voxels.length === 0 ? null : { grid, name: s.name && s.name !== 'Untitled' ? s.name : shapeLabel(s.params.type) };
    },
    designerGrid: () => ({ grid: designers.currentGrid(), name: `shapewright-${designers.model.tab}` }),
    shapePalette: () => store.state.palette,
    shapeSeed: () => store.state.seed,
  });
  designers.left.hidden = true; designers.right.hidden = true; rooms.left.hidden = true; rooms.right.hidden = true; concept.left.hidden = true; concept.right.hidden = true; tools.left.hidden = true; tools.right.hidden = true;
  left.append(designers.left, rooms.left, concept.left, tools.left);
  right.append(designers.right, rooms.right, concept.right, tools.right);
  stage.append(designers.stageEl, tools.layerBarEl);
  designers.stageEl.hidden = true;
  docs.onBusy = (b) => { viewport.setBusy(b); app.classList.toggle('is-busy', b); };

  function undoCur(): void { if (mode === 'shapes') store.undo(); else if (mode === 'designers') designers.undo(); else if (mode === 'rooms') rooms.undo(); else if (mode === 'concept') concept.undo(); else if (mode === 'tools') tools.undo(); }
  function redoCur(): void { if (mode === 'shapes') store.redo(); else if (mode === 'designers') designers.redo(); else if (mode === 'rooms') rooms.redo(); else if (mode === 'concept') concept.redo(); else if (mode === 'tools') tools.redo(); }
  function syncUndo(): void {
    const u = mode === 'shapes' ? store.canUndo : mode === 'designers' ? designers.canUndo : mode === 'rooms' ? rooms.canUndo : mode === 'concept' ? concept.canUndo : tools.canUndo;
    const r = mode === 'shapes' ? store.canRedo : mode === 'designers' ? designers.canRedo : mode === 'rooms' ? rooms.canRedo : mode === 'concept' ? concept.canRedo : tools.canRedo;
    undoBtn.disabled = !u; redoBtn.disabled = !r;
    const ul = mode === 'shapes' ? store.undoLabel : null, rl = mode === 'shapes' ? store.redoLabel : null;
    undoBtn.title = undoBtn.ariaLabel = ul ? `Undo ${ul} (Ctrl+Z)` : 'Undo (Ctrl+Z)';
    redoBtn.title = redoBtn.ariaLabel = rl ? `Redo ${rl} (Ctrl+Shift+Z)` : 'Redo (Ctrl+Shift+Z)';
  }
  designers.setHistoryListener(syncUndo);
  rooms.setHistoryListener(syncUndo);
  tools.setHistoryListener(syncUndo);

  function setMode(next: Mode): void {
    const prev = mode;
    if (prev === 'designers') designers.deactivate();
    if (prev === 'rooms') rooms.deactivate();
    if (prev === 'concept') concept.deactivate();
    if (prev === 'tools') tools.deactivate();
    mode = next;
    sculpt.setActive(next === 'shapes');
    partGizmo.setActive(next === 'shapes');
    lsSet('shapewright.mode', next);
    app.dataset.mode = next;
    for (const [id, b] of modeButtons) { b.setAttribute('aria-checked', String(id === next)); b.classList.toggle('on', id === next); b.tabIndex = id === next ? 0 : -1; }
    shapesLeft.hidden = shapesRight.hidden = next !== 'shapes';
    designers.left.hidden = designers.right.hidden = designers.stageEl.hidden = next !== 'designers';
    rooms.left.hidden = rooms.right.hidden = next !== 'rooms';
    concept.left.hidden = concept.right.hidden = next !== 'concept';
    tools.left.hidden = tools.right.hidden = next !== 'tools';
    leftToggle.setAttribute('title', next === 'shapes' ? 'Toggle tool rail' : 'Toggle settings panel');
    rightToggle.setAttribute('title', next === 'shapes' ? 'Toggle project panel' : 'Toggle output panel');
    fileInput.accept = next === 'tools' ? '.nbt,.litematic,.schem,.schematic,.obj,.mtl,image/*' : '.nbt,.litematic,.schem,.schematic,.json,.txt';
    if (next === 'shapes') { request('full', true); syncAll('load'); }
    else if (next === 'designers') designers.activate();
    else if (next === 'rooms') rooms.activate();
    else if (next === 'concept') concept.activate();
    else tools.activate();
    syncUndo();
  }
  modeSwitch.addEventListener('keydown', (e) => {
    if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
    const i = MODES.findIndex((m) => m.id === mode);
    const n = MODES[(i + (e.key === 'ArrowRight' ? 1 : MODES.length - 1)) % MODES.length].id;
    setMode(n); modeButtons.get(n)!.focus(); e.preventDefault();
  });

  // ---------------------------------------------------------------------------------------------- generation scheduling
  let lastFullMs = 0;
  let lastSubmit = -1e9;
  let timer = 0;
  let wantMode: 'fast' | 'full' = 'full';
  const argsFor = (mode: 'fast' | 'full'): GenArgs => ({
    params: store.state.params, palette: store.state.palette, seed: store.state.seed, mode, progressive: mode === 'full', fit: fit.args(),
  });
  // ---------------------------------------------------------------------------------------------- drag preview (gen/dragSplit.ts)
  // While parts are dragged the view shows the rest of the build (built once) plus the dragged parts alone, so a step costs only
  // the dragged parts; a plain move shifts their mesh on the GPU and asks the worker only now and then (for boxes and the outline).
  let split: { params: ShapeParams; drag: number[] } | null = null;
  let splitSent = -1e9;
  let splitTimer = 0;
  const sameIds = (a: readonly number[], b: readonly number[]): boolean => a.length === b.length && a.every((v, i) => v === b[i]);
  function submitSplit(drag: number[]): void {
    if (splitTimer) { clearTimeout(splitTimer); splitTimer = 0; }
    splitSent = performance.now();
    client.submit({ ...argsFor(lastFullMs > SPLIT_FLAT_ABOVE_MS ? 'fast' : 'full'), progressive: false, split: drag });
  }
  /** a drag step: true when the split preview took it (no whole rebuild needed) */
  function dragRequest(): boolean {
    if (!store.dragging || mode !== 'shapes' || fit.args() || (!split && lastFullMs < SPLIT_ABOVE_MS)) return false;
    const params = store.state.params;
    const drag = splitPlan(params, partGizmo.dragIds);
    if (!drag) return false;
    const d = split && sameIds(split.drag, drag) ? moveOnlyDelta(split.params, params, drag) : null;
    if (!d) { submitSplit(drag); return true; }
    viewport.view.setOverlayOffset(d);
    const wait = SPLIT_BOXES_MS - (performance.now() - splitSent);
    if (wait <= 0) submitSplit(drag);
    else if (!splitTimer) splitTimer = window.setTimeout(() => { splitTimer = 0; if (store.dragging) dragRequest(); }, wait);
    return true;
  }
  /** a split frame: the rest (when it came along) becomes the model, the dragged parts the overlay, shifted to where they are now */
  function showSplit(f: GenFrame, drag: number[]): void {
    if (f.split!.rest) viewport.view.setMesh(f.split!.rest, { palette: f.split!.restPalette });
    // a frame that is only a move of what is shown brings boxes; the mesh on screen already shows it
    const known = split && !f.split!.rest && sameIds(split.drag, drag) && moveOnlyDelta(split.params, f.params, drag);
    if (!known) { viewport.view.setOverlayMesh(f.mesh); split = { params: f.params, drag }; }
    viewport.view.setOverlayOffset(moveOnlyDelta(split!.params, store.state.params, drag) ?? [0, 0, 0]);
  }

  function flush(): void {
    timer = 0;
    lastSubmit = performance.now();
    client.submit(argsFor(wantMode));
    wantMode = 'full';
  }
  /** Leading + trailing throttle: the first change after a pause goes out at once, a burst sends at most one request per 60 ms. */
  function request(mode: 'fast' | 'full', now = false): void {
    wantMode = mode === 'full' || wantMode === 'full' && timer !== 0 ? 'full' : 'fast';
    if (mode === 'full') wantMode = 'full';
    const wait = THROTTLE_MS - (performance.now() - lastSubmit);
    if (now || wait <= 0) { if (timer) clearTimeout(timer); flush(); return; }
    if (!timer) timer = window.setTimeout(flush, wait);
  }

  client.onBusy = (b) => viewport.setBusy(b);
  client.onError = (m) => toast(`Generation failed: ${m}`, 'error', 6000);
  client.onFrame = (f: GenFrame) => {
    if (mode !== 'shapes') return;
    if (f.split && f.drag) { showSplit(f, f.drag); return; }
    split = null;
    viewport.show(f);
    if (f.mode === 'full' && f.final && f.stage === 'full') lastFullMs = f.stats.ms.total;
    parts.setCounts(f.stats.labelCounts);
    materials.setStats(f.stats, f.mode === 'full' && f.final);
  };
  viewport.setLabelNamer((l) => {
    const shape = l < 0 ? store.state.params : store.state.params.parts[l]?.shape;
    return displayName(shape?.name, l < 0 ? 0 : l + 1, shapeLabel(shape?.type ?? ''));
  });

  // ---------------------------------------------------------------------------------------------- sync
  function syncAll(kind: ChangeKind): void {
    const s = store.state;
    if (document.activeElement !== nameInput) nameInput.value = s.name;
    document.title = `${s.name || 'Untitled'} – Shapewright`;
    syncUndo();
    syncPicker();
    editor.sync();
    partsBadge.hidden = s.params.parts.length === 0;
    partsBadge.textContent = String(s.params.parts.length);
    syncRight();
    fit.refresh();
    void kind;
  }
  store.subscribe((kind) => {
    syncAll(kind);
    if (kind === 'settle') { request('full', true); return; }
    if (dragRequest()) return;
    const fast = store.dragging && lastFullMs > FAST_PREVIEW_ABOVE_MS;
    // a drag goes out at once: the client keeps only the newest request while one runs, so nothing piles up
    request(fast ? 'fast' : 'full', store.dragging);
  });
  fit.onChange(() => request('full', true));
  schematics.onChange(() => { /* the editor listens itself */ });

  // ---------------------------------------------------------------------------------------------- keyboard
  window.addEventListener('keydown', (e) => {
    const mod = e.ctrlKey || e.metaKey;
    if (mod && !e.altKey && (e.key === 'z' || e.key === 'Z')) {
      if (isTextField(e.target)) return;
      e.preventDefault();
      if (e.shiftKey) redoCur(); else undoCur();
    } else if (mod && !e.altKey && (e.key === 'y' || e.key === 'Y')) {
      if (isTextField(e.target)) return;
      e.preventDefault(); redoCur();
    } else if (!mod && !e.altKey && !isTextField(e.target) && (e.target as HTMLElement).tagName !== 'SELECT') {
      if (isTypingTarget(e.target)) return; // number boxes too: digits, F and / are text there
      if (e.key === 'F' && e.shiftKey) { viewport.view.fitToContent(); }
      else if (e.key === 'f' || e.key === 'F') { if (!(mode === 'shapes' && partGizmo.frame())) viewport.view.fitToContent(); }
      else if (e.key === '/' && mode === 'shapes') { e.preventDefault(); if (app.classList.contains('hide-left')) togglePanel('left'); if (!shapeFlyout) openShapeFlyout(); else picker.focusSearch(); }
      else if (/^[1-7]$/.test(e.key) && e.code !== 'Numpad5' && !isTypingTarget(e.target)) { const v = (['iso', 'top', 'front', 'back', 'left', 'right', 'bottom'] as const)[Number(e.key) - 1]; viewport.view.setViewPreset(v); }
    }
  });
  window.addEventListener('beforeunload', () => store.saveNow());
  window.addEventListener('pagehide', () => store.saveNow());

  // ---------------------------------------------------------------------------------------------- start
  selectTab(activeTab);
  syncAll('load');
  await viewport.atlasLoaded;
  await client.init(blocks, { cols: ATLAS.cols, rows: ATLAS.rows });
  await docs.init(blocks, { cols: ATLAS.cols, rows: ATLAS.rows });
  // modded blocks from the game (live or stored): catalog + atlas change -> workers and views follow
  let started = false;
  await game.start({
    catalogChanged: async (png) => {
      const grid = await viewport.setExtraAtlas(png);
      await client.init(blocks, grid);
      await docs.init(blocks, grid);
      if (!started) return;
      syncAll('load');
      palette.sync();
      if (mode === 'shapes') request('full', true);
      else if (mode === 'designers') designers.activate();
      else if (mode === 'rooms') rooms.activate();
      else if (mode === 'concept') concept.activate();
      else tools.activate();
    },
  });
  await schematics.restore();
  void tools.restore();
  syncAll('load');
  const savedMode = lsGet('shapewright.mode');
  const startMode: Mode = MODES.some((m) => m.id === savedMode) ? (savedMode as Mode) : 'shapes';
  setMode('shapes');
  if (startMode !== 'shapes') setMode(startMode);
  started = true;
  palette.sync();
  // shape icons: a few shapes at a time so a pending build is never kept waiting long
  void (async () => {
    const types = specs.map((s) => s.name);
    for (let i = 0; i < types.length; i += 4) {
      try { for (const t of await client.thumbs(types.slice(i, i + 4))) thumbs.set(t.type, t.cells); } catch { /* icons are optional */ }
      await new Promise((r) => setTimeout(r, 0));
    }
  })();
  void download; void closePopover;
  return { store, client, viewport, ctx };
}

export type { ShapeParams };
