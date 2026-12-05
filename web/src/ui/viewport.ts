// Centre 3D view: VoxelView + toolbar (view presets, display toggles, slice, fit, fullscreen, screenshot) + HUD.

import * as THREE from 'three';
import { VoxelView, type HighlightSpec, type PickInfo, type ViewPreset } from '../render';
import type { GenStats } from '../worker/protocol';
import { ATLAS, atlasUrl, blockTitle } from './blocks';
import type { Frame, GenFrame } from './client';
import {
  CLAY_KEY, CLAY_MODES, CLAY_MODE_KEY, ENV_KEY, ENV_PRESETS, parseClayMode, parseClayOn, parseEnvSettings, presetInfo,
  serializeEnvSettings, type ClayMode, type EnvSettings,
} from '../render/envLogic';
import { ViewCube } from './viewCube';
import { isTypingTarget } from './keys';
import { navAriaLabel } from './statusbar';
import { download, fmt, h, icon, iconButton, lsGet, lsSet, popover, toast } from './dom';
import { defaultLabelColor } from '../render/mesh';
import { VANILLA_ATLAS_ROWS, composeAtlas } from '../render/runtimeAtlas';
import { BrushPreview } from './brushPreview';
import { COARSE_QUERY, TOUCH_KEY, parseTouchMode, touchBindings, touchModeLabel, type TouchMode } from './touchMode';

const VIEWS: { v: ViewPreset; label: string; key: string }[] = [
  { v: 'iso', label: 'Iso', key: '1' }, { v: 'top', label: 'Top', key: '2' }, { v: 'front', label: 'Front', key: '3' },
  { v: 'back', label: 'Back', key: '4' }, { v: 'left', label: 'Left', key: '5' }, { v: 'right', label: 'Right', key: '6' }, { v: 'bottom', label: 'Bottom', key: '7' },
];

export type Navigation = 'classic' | 'blender';
export const PIVOT_KEY = 'shapewright.pivot';
const NAV_KEY = 'shapewright.nav';
export const NAV_LABELS: Record<Navigation, string> = {
  classic: 'Classic (left orbit, right pan)',
  blender: 'Blender (MMB orbit, Shift+MMB pan, wheel zoom)',
};

export interface HudInfo { stats: GenStats | null; mode: 'fast' | 'full'; genMs: number; busy: boolean }

export class Viewport {
  readonly el = h('div', { class: 'viewport' });
  readonly canvas = h('canvas', { class: 'view-canvas', tabindex: 0, 'aria-label': navAriaLabel('classic', false) });
  readonly view: VoxelView;
  /** extra toolbar group (the part gizmo's mode buttons go here) */
  readonly extraBar = h('div', { class: 'tb-group', role: 'group', 'aria-label': 'Part tools' });
  private hudStats = h('div', { class: 'hud-stats', 'aria-live': 'off' });
  private hudHover = h('div', { class: 'hud-hover', hidden: true });
  private hudNote = h('div', { class: 'hud-note', role: 'status' });
  private busyDot = h('span', { class: 'busy', title: 'Building', 'aria-hidden': 'true' });
  private fpsText = '';
  private fpsTimer = 0;
  private lastMove = 0;
  private slice = { lo: [0, 0, 0], hi: [0, 0, 0], min: [0, 0, 0], max: [0, 0, 0] };
  private sliceBtn!: HTMLButtonElement;
  private viewBtn!: HTMLButtonElement;
  private orthoBtn!: HTMLButtonElement;
  readonly cube: ViewCube;
  private sculpting = false;
  /** translucent brush radius ring on the hovered face (sculpt editing with a brush tool) */
  readonly brush: BrushPreview;
  private touchMode: TouchMode = 'orbit';
  private touchBtn!: HTMLButtonElement;
  private touchGroup!: HTMLElement;
  private coarse = typeof matchMedia === 'function' ? matchMedia(COARSE_QUERY) : null;
  private navListeners = new Set<(n: Navigation) => void>();
  /** extra hover text for a cell (the group a part sits in); set by the app */
  hoverInfo: ((p: PickInfo) => string | null) | null = null;
  private labelOf: (label: number) => string = (l) => (l < 0 ? 'Main shape' : `Part ${l + 1}`);
  private lastPalette: string[] | null = null;
  private hasMesh = false;
  /** resolves once the block atlas texture is on the GPU (or failed to load) */
  readonly atlasLoaded: Promise<void>;
  private vanillaTex: THREE.Texture | null = null;
  private extraTex: THREE.Texture | null = null;

  constructor() {
    this.el.append(this.canvas);
    this.view = new VoxelView(this.canvas);
    this.view.autoFit = 'first';
    this.view.setMeshOptions({ greedy: true, ao: false, shade: true });
    const loader = new THREE.TextureLoader();
    this.atlasLoaded = new Promise<void>((resolve) => {
      loader.load(atlasUrl(), (tex) => { this.vanillaTex = tex; this.view.setAtlas({ texture: tex, cols: ATLAS.cols, rows: ATLAS.rows }); resolve(); }, undefined, () => resolve());
    });
    this.view.onHover = (p) => this.hover(p);
    this.brush = new BrushPreview(this.view);
    // a press starts a drag / stroke: the ring would lag behind it, so hide until the pointer hovers again
    this.canvas.addEventListener('pointerdown', () => this.brush.setHover(null));
    this.canvas.addEventListener('pointerleave', () => this.brush.setHover(null));
    this.installFlyKeys();
    this.view.controls.addEventListener('change', () => this.pulse());
    {
      const saved = lsGet(NAV_KEY);
      if (saved === 'blender' || saved === 'classic') this.view.setNavigation(saved);
      this.syncAria();
    }

    this.viewBtn = h('button', { class: 'btn tb', type: 'button', title: 'Camera view, projection and navigation (keys 1-7)', 'aria-haspopup': 'dialog', 'aria-expanded': 'false' }, icon('cube', 14), 'View', icon('chevron', 12));
    this.viewBtn.addEventListener('click', () => this.openViewMenu());
    this.orthoBtn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': 'false', title: 'Perspective / orthographic (Numpad 5)' }, 'Ortho');
    this.orthoBtn.addEventListener('click', () => this.setOrthographic(!this.view.orthographic));
    this.pivotBtn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': 'false' });
    try { this.pivotSelected = lsGet(PIVOT_KEY) === 'selection'; } catch { /* storage blocked */ }
    this.pivotBtn.addEventListener('click', () => this.setPivotSelected(!this.pivotSelected));
    this.syncPivot();
    const views = h('div', { class: 'tb-group', role: 'group', 'aria-label': 'Camera' }, this.viewBtn, this.orthoBtn, this.pivotBtn);
    const toggle = (label: string, title: string, on: boolean, fn: (b: boolean) => void): HTMLButtonElement => {
      const b = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': String(on), title }, label);
      b.addEventListener('click', () => { const v = b.getAttribute('aria-pressed') !== 'true'; b.setAttribute('aria-pressed', String(v)); fn(v); });
      return b;
    };
    this.sliceBtn = h('button', { class: 'btn tb', type: 'button', title: 'Slice: hide layers (cut views)', 'aria-haspopup': 'dialog', 'aria-expanded': 'false' }, icon('slice', 14), 'Slice');
    this.sliceBtn.addEventListener('click', () => this.openSlice());
    const toggles = h('div', { class: 'tb-group', role: 'group', 'aria-label': 'Display options' },
      toggle('Edges', 'Outline quads', false, (v) => this.view.setEdges(v)),
      toggle('Wire', 'Triangle wireframe', false, (v) => this.view.setWireframe(v)),
      toggle('Grid', 'Floor grid', true, (v) => this.view.setGridVisible(v)),
      toggle('Axes', 'XYZ axes', true, (v) => this.view.setAxesVisible(v)),
      toggle('Box', 'Bounding box and size label', true, (v) => this.view.setBoundsVisible(v)),
      this.sliceBtn);
    this.envBtn = h('button', { class: 'btn tb', type: 'button', title: 'Environment: sky, studio backdrop, ground; clay view options', 'aria-haspopup': 'dialog', 'aria-expanded': 'false' }, icon('sun', 14), 'Scene', icon('chevron', 12));
    this.envBtn.setAttribute('aria-label', 'Environment and clay view');
    this.envBtn.addEventListener('click', () => this.openEnvMenu());
    this.clayBtn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': 'false' }, 'Clay');
    this.clayBtn.addEventListener('click', () => this.setClayOn(!this.clayOn));
    const look = h('div', { class: 'tb-group', role: 'group', 'aria-label': 'Look' }, this.envBtn, this.clayBtn);
    this.restoreLook();
    const actions = h('div', { class: 'tb-group' },
      iconButton('fit', 'Fit to view (F)', () => this.view.fitToContent(), 'tb'),
      iconButton('maximize', 'Fullscreen', () => this.fullscreen(), 'tb'),
      iconButton('camera', 'Screenshot (PNG)', () => this.screenshot(), 'tb'));
    this.touchBtn = h('button', { class: 'btn tb touch-mode', type: 'button' });
    this.touchBtn.addEventListener('click', () => this.setTouchMode(this.touchMode === 'edit' ? 'orbit' : 'edit'));
    this.touchGroup = h('div', { class: 'tb-group touch-group', role: 'group', 'aria-label': 'Touch' }, this.touchBtn);
    const toolbar = h('div', { class: 'toolbar' }, views, this.extraBar, toggles, look, actions, this.touchGroup);
    try { this.touchMode = parseTouchMode(lsGet(TOUCH_KEY)); } catch { /* storage blocked */ }
    this.syncTouch();
    this.coarse?.addEventListener?.('change', () => this.syncTouch());
    this.el.append(toolbar);
    this.trackToolbar(toolbar);
    this.cube = new ViewCube(this.view);
    this.el.append(h('div', { class: 'hud' }, this.cube.axes, h('div', { class: 'hud-row' }, this.busyDot, this.hudStats), this.hudNote), this.hudHover, this.cube.el);
  }

  // ---------------------------------------------------------------------------------------------- orbit pivot

  private pivotBtn!: HTMLButtonElement;
  private pivotSelected = false;
  /** where the selection is, set by the app (null = nothing to orbit: the whole build) */
  private selectionCenter: (() => [number, number, number] | null) | null = null;

  /** True when orbiting circles the selected object instead of the whole build. */
  get orbitsSelection(): boolean { return this.pivotSelected; }

  /** The app tells the viewport how to find the selection's centre. */
  setSelectionCenter(fn: () => [number, number, number] | null): void { this.selectionCenter = fn; }

  private syncPivot(): void {
    this.pivotBtn.textContent = this.pivotSelected ? 'Orbit: Selection' : 'Orbit: All';
    this.pivotBtn.setAttribute('aria-pressed', String(this.pivotSelected));
    this.pivotBtn.title = this.pivotSelected ? 'Orbit around the selected object (click for the whole build)' : 'Orbit around the whole build (click for the selected object)';
  }

  setPivotSelected(on: boolean): void {
    this.pivotSelected = on;
    try { lsSet(PIVOT_KEY, on ? 'selection' : 'all'); } catch { /* storage blocked */ }
    this.syncPivot();
    this.refocus();
  }

  /** Re-aims the orbit pivot: the selection's centre in Selection mode, the middle of the build otherwise. Call when the selection changes. */
  refocus(): void {
    if (!this.pivotSelected) { this.view.aimAt(this.view.contentCenter()); return; }
    this.view.aimAt(this.selectionCenter?.() ?? this.view.contentCenter());
  }

  // ---------------------------------------------------------------------------------------------- display

  /**
   * Show modded textures: the vanilla atlas plus the game's tiles below it (null = vanilla only). Returns the atlas grid the
   * mesh builders must use. Meshes built before this call keep the old uv layout, so callers rebuild right after.
   */
  async setExtraAtlas(png: Uint8Array | null): Promise<{ cols: number; rows: number }> {
    await this.atlasLoaded;
    const vanilla = this.vanillaTex;
    if (!vanilla) return { cols: ATLAS.cols, rows: ATLAS.rows };
    let next: { texture: THREE.Texture; cols: number; rows: number } = { texture: vanilla, cols: ATLAS.cols, rows: VANILLA_ATLAS_ROWS };
    if (png) {
      try {
        const bmp = await createImageBitmap(new Blob([png as BlobPart], { type: 'image/png' }));
        const c = composeAtlas(vanilla.image as CanvasImageSource, bmp, bmp.width, bmp.height);
        bmp.close();
        const tex = new THREE.CanvasTexture(c.canvas);
        next = { texture: tex, cols: c.cols, rows: c.rows };
      } catch { /* undecodable atlas: modded blocks fall back to flat colours */ }
    }
    this.view.setAtlas(next);
    this.extraTex?.dispose();
    this.extraTex = next.texture === vanilla ? null : next.texture;
    return { cols: next.cols, rows: next.rows };
  }

  /** Fly with the keyboard: W A S D move, Space or E up, Q or C down, Shift is fast. Ignored while typing or when the view is hidden. */
  private installFlyKeys(): void {
    const keys = new Set<string>();
    const sync = (): void => {
      const f = this.view.fly;
      f.z = (keys.has('w') ? 1 : 0) - (keys.has('s') ? 1 : 0);
      f.x = (keys.has('d') ? 1 : 0) - (keys.has('a') ? 1 : 0);
      f.y = (keys.has('e') || keys.has(' ') ? 1 : 0) - (keys.has('q') || keys.has('c') ? 1 : 0);
      this.view.invalidate();
    };
    window.addEventListener('keydown', (e) => {
      if (e.ctrlKey || e.metaKey || e.altKey || isTypingTarget(e.target) || !this.canvas.offsetParent) return;
      if (e.code === 'Numpad5') { e.preventDefault(); this.setOrthographic(!this.view.orthographic); return; }
      const k = e.key.toLowerCase();
      if (!'wasdeqc '.includes(k) || k.length !== 1) return;
      if (k === ' ') e.preventDefault();
      keys.add(k);
      this.view.fly.fast = e.shiftKey;
      sync();
    });
    window.addEventListener('keyup', (e) => {
      keys.delete(e.key.toLowerCase());
      this.view.fly.fast = e.shiftKey;
      sync();
    });
    window.addEventListener('blur', () => { keys.clear(); sync(); });
  }

  /** Keep `--toolbar-h` (the wrapped toolbar's height) on the viewport so the ViewCube always sits below it. */
  private trackToolbar(bar: HTMLElement): void {
    const set = (): void => { this.el.style.setProperty('--toolbar-h', `${bar.offsetHeight}px`); };
    set();
    if (typeof ResizeObserver === 'undefined') return;
    new ResizeObserver(set).observe(bar);
  }

  private syncAria(): void { this.canvas.setAttribute('aria-label', navAriaLabel(this.navigation, this.sculpting)); }

  /** Sculpt editing on / off: remaps the mouse buttons (Classic only) and updates the canvas description. */
  setSculpting(on: boolean): void {
    this.sculpting = on;
    this.brush.setEnabled(on);
    this.view.setSculptNav(on);
    this.syncAria();
  }

  setTheme(light: boolean): void { this.view.setBackground(light ? 0xe6eaf0 : 0x12151a); this.cube.sync(true); }
  setBusy(b: boolean): void { this.busyDot.classList.toggle('on', b); }

  /** Show a worker frame. */
  show(f: Frame): void {
    this.view.setOverlayMesh(null);
    this.lastPalette = f.gridPalette;
    this.view.setMesh(f.mesh, { palette: f.gridPalette });
    // "By part" clay on block-grid meshes finds parts by their boxes (only the shape builder's frames have them)
    this.view.setPartBoxes('boxes' in f ? (f as GenFrame).boxes : null);
    this.hasMesh = f.mesh.quadCount > 0;
    this.updateSliceBounds(f.stats);
    this.hudNote.textContent = f.stats.note ?? '';
    this.hudNote.hidden = !f.stats.note;
    const s = f.stats;
    const t = s.ms;
    this.hudStats.textContent = s.cells === 0
      ? 'Empty shape'
      : `${s.cells.toLocaleString()} blocks   ${s.size[0]} × ${s.size[1]} × ${s.size[2]}   ${Math.round(t.total)} ms${f.mode === 'fast' && f.stage === 'fast' ? ' (preview)' : ''}${this.fpsText ? `   ${this.fpsText}` : ''}`;
    this.hudStats.title = `generate ${Math.round(t.gen)} ms · palette ${Math.round(t.palette)} ms · mesh ${Math.round(t.mesh)} ms · round trip ${Math.round(f.roundTrip)} ms · ${s.quads.toLocaleString()} quads`;
    this.pulse();
  }

  /** Show where some blocks are used (see VoxelView.highlightBlocks); null clears. */
  highlightBlocks(spec: HighlightSpec): void { this.view.highlightBlocks(spec); }

  setLabelNamer(fn: (label: number) => string): void { this.labelOf = fn; }

  private hover(p: PickInfo | null): void {
    this.brush.setHover(p);
    if (!p) { this.hudHover.textContent = ''; this.hudHover.hidden = true; return; }
    const what = p.state ? blockTitle(p.state) + (p.state.includes('[') ? ` ${p.state.slice(p.state.indexOf('['))}` : '') : this.labelOf(p.label ?? -1);
    this.hudHover.hidden = false;
    const extra = this.hoverInfo?.(p) ?? null;
    this.hudHover.textContent = `${p.x}, ${p.y}, ${p.z}   ${extra ? (p.state ? `${what} · ${extra}` : extra) : what}`;
    if (p.label !== null) this.hudHover.style.setProperty('--dot', `#${defaultLabelColor(p.label).toString(16).padStart(6, '0')}`);
  }

  // ---------------------------------------------------------------------------------------------- touch

  get touchModeValue(): TouchMode { return this.touchMode; }
  /** true on phones and tablets (the Orbit / Edit toggle is only shown there) */
  get isCoarse(): boolean { return !!this.coarse?.matches; }

  /** One finger: orbit the camera, or edit (gizmo / sculpt). Two fingers always pan and zoom. Saved in this browser. */
  setTouchMode(m: TouchMode): void {
    this.touchMode = m;
    lsSet(TOUCH_KEY, m);
    this.syncTouch();
  }

  private syncTouch(): void {
    const coarse = this.isCoarse;
    this.touchGroup.hidden = !coarse;
    const l = touchModeLabel(this.touchMode);
    this.touchBtn.replaceChildren(icon(this.touchMode === 'edit' ? 'edit' : 'rotate', 14), h('span', null, l.text));
    this.touchBtn.title = l.title;
    this.touchBtn.setAttribute('aria-label', l.aria);
    this.touchBtn.setAttribute('aria-pressed', String(this.touchMode === 'edit'));
    this.touchBtn.classList.toggle('active', this.touchMode === 'edit');
    Object.assign(this.view.controls.touches, touchBindings(this.touchMode, coarse));
  }

  // ---------------------------------------------------------------------------------------------- camera options

  get navigation(): Navigation { return this.view.navigation; }
  /** Navigation preset (saved in this browser). Sculpt editing keeps its own mapping through view.setSculptNav. */
  setNavigation(n: Navigation): void {
    this.view.setNavigation(n);
    lsSet(NAV_KEY, n);
    this.syncAria();
    for (const l of this.navListeners) l(n);
  }
  onNavigation(fn: (n: Navigation) => void): void { this.navListeners.add(fn); }

  setOrthographic(on: boolean): void {
    this.view.setOrthographic(on);
    this.orthoBtn.setAttribute('aria-pressed', String(this.view.orthographic));
  }

  private openViewMenu(): void {
    const body = h('div', { class: 'view-menu' });
    const pop = popover(this.viewBtn, body, { width: 270 });
    body.append(h('div', { class: 'plabel' }, 'View'));
    const grid = h('div', { class: 'view-grid' });
    for (const v of VIEWS) grid.append(h('button', { class: 'btn', type: 'button', title: `${v.label} view (${v.key})`, onClick: () => { this.view.setViewPreset(v.v); pop.close(); } }, h('kbd', null, v.key), ' ', v.label));
    body.append(grid, h('div', { class: 'plabel' }, 'Navigation'));
    const nav = h('div', { class: 'view-nav', role: 'radiogroup', 'aria-label': 'Navigation' });
    (Object.keys(NAV_LABELS) as Navigation[]).forEach((n) => {
      const b = h('button', { class: 'btn', type: 'button', role: 'radio', 'aria-checked': String(this.navigation === n), onClick: () => {
        this.setNavigation(n);
        for (const c of Array.from(nav.children)) c.setAttribute('aria-checked', String((c as HTMLElement).dataset.nav === n));
      } }, NAV_LABELS[n]);
      b.dataset.nav = n;
      nav.append(b);
    });
    body.append(nav, h('p', { class: 'muted small' }, 'Blender: left button only selects. In sculpt, right orbits in Classic.'));
  }

  // ---------------------------------------------------------------------------------------------- look: environment + clay

  private envBtn!: HTMLButtonElement;
  private clayBtn!: HTMLButtonElement;
  private clayOn = false;
  private clayMode: ClayMode = 'clay';

  private restoreLook(): void {
    this.view.setEnvironment(parseEnvSettings(lsGet(ENV_KEY)));
    this.clayMode = parseClayMode(lsGet(CLAY_MODE_KEY));
    this.clayOn = parseClayOn(lsGet(CLAY_KEY));
    this.applyClay();
    window.addEventListener('keydown', (e) => {
      // Z: clay view on / off (Ctrl+Z stays undo; a running G/R/S modal takes Z as an axis before this sees it)
      if (e.key !== 'z' && e.key !== 'Z') return;
      if (e.ctrlKey || e.metaKey || e.altKey || e.shiftKey || e.repeat || e.defaultPrevented) return;
      if (isTypingTarget(e.target) || (e.target as HTMLElement | null)?.tagName === 'SELECT' || !this.canvas.offsetParent) return;
      e.preventDefault();
      this.setClayOn(!this.clayOn);
    });
  }

  /** Untextured view: neutral matte colours shaded by face direction (Z). Remembered in this browser. */
  setClayOn(on: boolean): void {
    this.clayOn = on;
    lsSet(CLAY_KEY, on ? '1' : '0');
    this.applyClay();
  }

  setClayMode(m: ClayMode): void {
    this.clayMode = m;
    lsSet(CLAY_MODE_KEY, m);
    this.applyClay();
  }

  private applyClay(): void {
    this.view.setClay(this.clayOn ? this.clayMode : null);
    const label = CLAY_MODES.find((c) => c.id === this.clayMode)?.label ?? 'Clay';
    this.clayBtn.textContent = this.clayOn && this.clayMode !== 'clay' ? `Clay: ${label}` : 'Clay';
    this.clayBtn.setAttribute('aria-pressed', String(this.clayOn));
    this.clayBtn.title = `Clay view: shapes without textures, shaded by face (Z). Style: ${label} (change it in Scene)`;
  }

  setEnvironment(s: EnvSettings): void {
    this.view.setEnvironment(s);
    lsSet(ENV_KEY, serializeEnvSettings(s));
  }

  private openEnvMenu(): void {
    const body = h('div', { class: 'env-menu' });
    popover(this.envBtn, body, { width: 280 });
    const render = (): void => {
      // re-rendering replaces the buttons: keep keyboard focus on the one that was used
      const focusKey = (document.activeElement as HTMLElement | null)?.closest?.('.env-menu') ? (document.activeElement as HTMLElement).dataset.k : undefined;
      const s = this.view.getEnvironment();
      const info = presetInfo(s.preset);
      const set = (patch: Partial<EnvSettings>): void => { this.setEnvironment({ ...this.view.getEnvironment(), ...patch }); render(); };
      const presets = h('div', { class: 'env-presets', role: 'radiogroup', 'aria-label': 'Environment' });
      for (const p of ENV_PRESETS) {
        presets.append(h('button', { class: 'btn', type: 'button', role: 'radio', 'data-k': `p-${p.id}`, 'aria-checked': String(s.preset === p.id), onClick: () => set({ preset: p.id }) }, p.label));
      }
      const check = (label: string, on: boolean, disabled: boolean, title: string, fn: (v: boolean) => void): HTMLElement => {
        const b = h('button', { class: 'btn tb toggle', type: 'button', 'data-k': `o-${label}`, 'aria-pressed': String(on), title, onClick: () => fn(!on) }, label);
        b.disabled = disabled;
        return b;
      };
      const opts = h('div', { class: 'env-opts' },
        check('Ground', s.ground, false, 'A floor under the model with a soft shadow, fading into the horizon', (v) => set({ ground: v })),
        check('Animate clouds', s.animate, !info.clouds, info.clouds ? 'Let the clouds drift (off when the system asks for reduced motion)' : 'This environment has no clouds', (v) => set({ animate: v })));
      body.replaceChildren(h('div', { class: 'plabel' }, 'Environment'), presets, opts);
      if (info.body) {
        const r = h('input', { class: 'range', type: 'range', min: '0', max: '90', step: '1', value: String(s.sun), 'aria-label': info.body === 'sun' ? 'Sun height' : 'Moon height' });
        const out = h('output', { class: 'num-out' }, `${s.sun}°`);
        r.addEventListener('input', () => {
          out.textContent = `${r.valueAsNumber}°`;
          this.setEnvironment({ ...this.view.getEnvironment(), sun: r.valueAsNumber });
        });
        body.append(h('div', { class: 'slice-row' }, h('span', { class: 'plabel' }, info.body === 'sun' ? 'Sun height' : 'Moon height'), r, out));
      }
      const clay = h('div', { class: 'env-presets', role: 'radiogroup', 'aria-label': 'Clay view style' });
      for (const c of CLAY_MODES) {
        clay.append(h('button', { class: 'btn', type: 'button', role: 'radio', 'data-k': `c-${c.id}`, title: c.title, 'aria-checked': String(this.clayOn && this.clayMode === c.id), onClick: () => {
          if (this.clayOn && this.clayMode === c.id) this.setClayOn(false);
          else { this.setClayMode(c.id); if (!this.clayOn) this.setClayOn(true); }
          render();
        } }, c.label));
      }
      body.append(h('div', { class: 'plabel' }, 'Clay view (Z)'), clay,
        h('p', { class: 'muted small' }, 'Clay hides textures so the form reads clearly. Click the active style again to turn it off.'));
      if (focusKey) (body.querySelector(`[data-k="${focusKey}"]`) as HTMLElement | null)?.focus();
    };
    render();
  }

  // ---------------------------------------------------------------------------------------------- fps

  /** Measure frames while the camera is moving; the number sticks until the next move. */
  private pulse(): void {
    this.lastMove = performance.now();
    if (this.fpsTimer) return;
    let frames = 0, t0 = performance.now();
    const tick = (): void => {
      frames++;
      const t = performance.now();
      if (t - t0 >= 500) {
        this.fpsText = `${Math.round((frames * 1000) / (t - t0))} fps`;
        const cur = this.hudStats.textContent ?? '';
        this.hudStats.textContent = cur.replace(/\s{3}\d+ fps$/, '') + (cur ? `   ${this.fpsText}` : '');
        frames = 0; t0 = t;
      }
      if (t - this.lastMove < 700) this.fpsTimer = requestAnimationFrame(tick);
      else {
        // idle: the last sample (often 1-2 fps from a nearly still frame) would otherwise stick on screen
        this.fpsTimer = 0;
        this.fpsText = '';
        this.hudStats.textContent = (this.hudStats.textContent ?? '').replace(/\s+\d+ fps$/, '');
      }
    };
    this.fpsTimer = requestAnimationFrame(tick);
  }

  // ---------------------------------------------------------------------------------------------- slice

  private updateSliceBounds(s: GenStats): void {
    const sl = this.slice;
    const prevMin = [...sl.min], prevMax = [...sl.max];
    sl.min = [...s.min];
    sl.max = s.max.map((v) => v - 1);
    for (let a = 0; a < 3; a++) {
      // keep a cut that was at the old extreme at the new extreme
      if (sl.lo[a] <= prevMin[a] || sl.lo[a] < sl.min[a]) sl.lo[a] = sl.min[a];
      if (sl.hi[a] >= prevMax[a] || sl.hi[a] > sl.max[a]) sl.hi[a] = sl.max[a];
    }
    this.applySlice();
  }

  private applySlice(): void {
    const sl = this.slice;
    const axes = ['x', 'y', 'z'] as const;
    let active = false;
    axes.forEach((ax, a) => {
      const lo = sl.lo[a] > sl.min[a] ? sl.lo[a] : null, hi = sl.hi[a] < sl.max[a] ? sl.hi[a] : null;
      if (lo !== null || hi !== null) active = true;
      this.view.setSlice(ax, lo, hi);
    });
    this.sliceBtn.classList.toggle('active', active);
  }

  /** Additive hook for the layer slider of Tools mode: the Y range of the current mesh (inclusive). */
  get sliceBoundsY(): { min: number; max: number } { return { min: this.slice.min[1], max: this.slice.max[1] }; }

  /** Cut the view along Y only (null = no cut on that side). Same state as the Slice popover. */
  setCutY(lo: number | null, hi: number | null): void {
    const sl = this.slice;
    sl.lo[1] = lo === null ? sl.min[1] : Math.max(lo, sl.min[1]);
    sl.hi[1] = hi === null ? sl.max[1] : Math.min(hi, sl.max[1]);
    this.applySlice();
  }

  private openSlice(): void {
    const sl = this.slice;
    const body = h('div', { class: 'slice' });
    const rows: { sync(): void }[] = [];
    (['X', 'Y', 'Z'] as const).forEach((name, a) => {
      const mk = (which: 'lo' | 'hi'): { el: HTMLElement; sync(): void } => {
        const r = h('input', { class: 'range', type: 'range', 'aria-label': `${name} ${which === 'lo' ? 'from' : 'up to'}` });
        const out = h('output', { class: 'num-out' });
        const upd = (): void => { r.min = String(sl.min[a]); r.max = String(Math.max(sl.max[a], sl.min[a])); r.value = String(sl[which][a]); out.textContent = String(sl[which][a]); };
        r.addEventListener('input', () => {
          const v = r.valueAsNumber;
          if (which === 'lo') sl.lo[a] = Math.min(v, sl.hi[a]); else sl.hi[a] = Math.max(v, sl.lo[a]);
          upd(); this.applySlice();
        });
        upd();
        return { el: h('div', { class: 'slice-row' }, h('span', { class: 'plabel' }, `${name} ${which === 'lo' ? 'from' : 'up to'}`), r, out), sync: upd };
      };
      const hi = mk('hi'), lo = mk('lo');
      rows.push(hi, lo);
      body.append(hi.el, lo.el);
    });
    const reset = h('button', { class: 'btn', type: 'button', onClick: () => {
      sl.lo = [...sl.min]; sl.hi = [...sl.max]; this.applySlice(); rows.forEach((r) => r.sync());
    } }, 'Show everything');
    body.append(h('div', { class: 'row gap' }, reset), h('p', { class: 'muted small' }, 'Cuts the view only; exports always contain everything.'));
    popover(this.sliceBtn, body, { width: 280 });
  }

  // ---------------------------------------------------------------------------------------------- actions

  fullscreen(): void {
    if (document.fullscreenElement) void document.exitFullscreen();
    else void this.el.requestFullscreen?.().catch(() => toast('Fullscreen is not available here', 'info'));
  }

  async screenshotBlob(): Promise<Blob | null> {
    this.view.render();
    return new Promise((resolve) => this.canvas.toBlob((b) => resolve(b), 'image/png'));
  }

  /**
   * A contact sheet of the current model from several angles (2 columns), as base64 JPEG. Used to show a model what
   * it built. Leaves the camera on the isometric view.
   */
  async captureSheet(presets: readonly ViewPreset[], cell = 640): Promise<{ mediaType: 'image/jpeg'; base64: string }> {
    const cols = Math.min(2, presets.length), rows = Math.ceil(presets.length / cols);
    const sheet = document.createElement('canvas');
    sheet.width = cols * cell; sheet.height = rows * cell;
    const ctx = sheet.getContext('2d');
    if (!ctx) throw new Error('No canvas support');
    ctx.fillStyle = '#14171c'; ctx.fillRect(0, 0, sheet.width, sheet.height);
    ctx.font = '600 22px sans-serif';
    for (let i = 0; i < presets.length; i++) {
      this.view.setViewPreset(presets[i], false);
      this.view.render();
      // toBlob must run in the same task as the draw: the buffer is cleared after compositing
      const blob = await new Promise<Blob | null>((res) => this.canvas.toBlob((b) => res(b), 'image/png'));
      if (!blob) continue;
      const bmp = await createImageBitmap(blob);
      const k = Math.min(cell / bmp.width, cell / bmp.height);
      const w = bmp.width * k, hh = bmp.height * k;
      const x = (i % cols) * cell + (cell - w) / 2, y = Math.floor(i / cols) * cell + (cell - hh) / 2;
      ctx.drawImage(bmp, x, y, w, hh);
      bmp.close();
      ctx.fillStyle = '#e6c15a'; ctx.fillText(presets[i].toUpperCase(), (i % cols) * cell + 12, Math.floor(i / cols) * cell + 30);
    }
    this.view.setViewPreset('iso', false);
    const url = sheet.toDataURL('image/jpeg', 0.85);
    return { mediaType: 'image/jpeg', base64: url.slice(url.indexOf(',') + 1) };
  }

  screenshot(name = 'shapewright'): void {
    this.view.render();
    // toBlob must run in the same task as the draw: the buffer is cleared after compositing
    this.canvas.toBlob((b) => {
      if (!b) { toast('Screenshot failed', 'error'); return; }
      download(`${name}.png`, b, 'image/png');
    }, 'image/png');
  }

  get empty(): boolean { return !this.hasMesh; }
  get paletteStates(): string[] | null { return this.lastPalette; }
  fmtNum = fmt;
}
