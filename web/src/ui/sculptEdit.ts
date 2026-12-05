// Sculpt edit mode: Blender-style face editing of a selected SCULPT object in the 3D view. Click faces to select them
// (Shift adds, Alt picks the connected flat region, A all), then extrude (E, drag or type), inset (I), push / pull
// (arrows, PgUp / PgDn, + -), bevel (B), scale (S) and soft move (G) with a proportional falloff, loop cut (K) or paint single
// cells (F fill, X erase). Esc steps back out.
// The edits themselves are the pure functions of gen/sculpt.ts; this file maps the view to the sculpt's own cells.
// Where a sculpt sits in the view is decided by sculptSpace.ts: any whole-cell placement (offsets, quarter turns of the part, its group
// or the main shape, every anchor) is edited in place on the assembled model, every pick, overlay and brush going through the exact
// map the generator used (recomputed after each edit, since turn pivots and anchors follow the bounds). Placements that are not such a
// map (a turn that is not a quarter turn, Path sizing, repeats, modifiers) are edited as the source sculpt, shown alone in its own
// coordinates and labelled so, with the whole design kept.

import * as THREE from 'three';
import type { Grid } from '../gen/grid';
import { planeToSum, sumToPlane } from '../gen/mirrorPlane';
import { allFaces, bevel, brushCells, dominantDir, DIRS, exposedOnly, extrude, faceKey, faceKeys, inset, isExposed, knifeBand, knifeCut, knifeLoop, knifeSliceCut, loopCut, mirrorEdit, selectRegion, shiftFaces, type EditResult, type Faces } from '../gen/sculpt';
import { FALLOFF_KINDS, FALLOFF_LABEL, FALLOFF_MAX, autoScaleAxes, buildField, cleanFalloff, moveFacesSoft, scaleFaces, type AxisMask, type Falloff, type FalloffKind, type Field } from '../gen/sculptProportional';
import { SCULPT, SCULPT_MAX, decodeSculpt, encodeSculpt } from '../gen/sculptCode';
import type { ShapeParams } from '../gen/types';
import type { PickInfo, VoxelView } from '../render/index';
import type { Ctx } from './ctx';
import { clamp, h, lsGet, lsSet, toast } from './dom';
import { MAIN_SEL, type PartGizmo } from './partGizmo';
import { isTypingTarget } from './keys';
import { TouchTracker, secondFingerCancels } from './touchMode';
import { brushFootprint, layerSliceFaces } from './sculptLayer';
import { SOURCE_PLACE, localAxis, localFace, localPoint, moveLocal, moveView, pickGrid, scaleAxesIn, sculptSpace, sourceBuffers, worldAxis, worldBox, worldFaces, worldPoint, worldVec, type Placement, type SculptSpace } from './sculptSpace';
import { NO_AXIS, axisText, blocksFromMouse, clampFactor, factorFromMouse, nextAxisState, parseTyped, typedEdit, wheelRadius, type AxisState, type PropKind } from './sculptScale';
import type { Hint, StatusBar } from './statusbar';

type Tool = 'select' | 'fill' | 'erase' | 'knife' | 'cut';
/** the sculpt tools, for the brush ring */
export type SculptTool = Tool;
type Modal = 'extrude' | 'inset' | 'bevel' | PropKind;
const NONE: Faces = new Int32Array(0);
const AXES = ['X', 'Y', 'Z'] as const;
const MODAL_LABEL: Record<Modal, string> = { extrude: 'Extrude', inset: 'Inset', bevel: 'Bevel', scale: 'Scale selection', moveSoft: 'Move soft' };
const FALLOFF_STORE = 'shapewright.sculptFalloff';

/** the state of a running Scale / Move soft modal (the weight field is built once and reused for every mouse position) */
interface PropState {
  field: Field | null;
  axis: AxisState;
  /** current factor (scale) or blocks (move) */
  value: number;
  /** the selection's centre on screen (client px), for the scale factor */
  pivot: [number, number];
  /** screen direction (px) of one block of move along the default or chosen axis */
  dirPx: [number, number];
  /** default scale axes (the ones the selection is thick along) */
  auto: AxisMask;
  /** dominant normal direction of the selection (default move direction) */
  normal: number;
  /** why the last value did nothing, shown in the status line */
  note: string;
}

function loadFalloff(): Falloff {
  try {
    const v = JSON.parse(lsGet(FALLOFF_STORE) ?? 'null') as Partial<Falloff> | null;
    if (v && typeof v === 'object') return cleanFalloff(v);
  } catch { /* ignore a broken value */ }
  return { kind: 'smooth', radius: 4 };
}
/** pixels of mouse travel per unit of inset / bevel */
const MODAL_PX = 24;


/** one toolbar group: a small caption and its controls */
function group(label: string, ...kids: (HTMLElement | null)[]): HTMLElement {
  return h('span', { class: 'sg', role: 'group', 'aria-label': label }, h('span', { class: 'sg-label' }, label), ...kids);
}

/** a group without a visible caption (the aria-label still names it): keeps the toolbar compact */
function quietGroup(label: string, ...kids: (HTMLElement | null)[]): HTMLElement {
  return h('span', { class: 'sg', role: 'group', 'aria-label': label }, ...kids);
}
/** brush radius limit (cells) for Fill / Erase */
const BRUSH_MAX = 5;

export class SculptEditor {
  readonly bar = h('div', { class: 'sculpt-bar', role: 'group', 'aria-label': 'Sculpt tools', hidden: true });
  private active = false;
  private editing = false;
  private sel = -1;
  private tool: Tool = 'select';
  private faces: Faces = NONE;
  private axis = 1;
  private hover: PickInfo | null = null;
  private cache = { code: '', grid: null as Grid | null };
  private seq = 0;
  /** the running modal edit (extrude / inset / bevel): live in the store, rolled back whole on cancel */
  private drag: { kind: Modal; base: Grid; baseCode: string; faces: Faces; x: number; y: number; dir: [number, number]; n: number; typed: string; key: string; moved: boolean; prop: PropState | null } | null = null;
  /** the proportional falloff of Scale / Move soft (radius in blocks, 0 = off) */
  private falloff: Falloff = loadFalloff();
  /** the faint box showing how far the falloff reaches while Scale / Move soft runs */
  private radiusBox: THREE.LineSegments;
  /** the running Fill / Erase stroke: locked to the plane of the face it started on */
  private stroke: { d: number; layer: number; plane: number; add: boolean; key: string; px: number; py: number; seen: Set<number>; faces: Faces } | null = null;
  private ptr: { x: number; y: number } | null = null;
  /** fingers down on the view: a second one during a stroke or box select cancels it so the pinch / pan can proceed */
  private touches = new TouchTracker();
  private overlay: THREE.Mesh;
  private hoverQuad: THREE.Mesh;
  private sliceQuad: THREE.Mesh;
  /** the source sculpt drawn alone while the sculpt is edited in its own coordinates (see sculptSpace.ts) */
  private sourceMesh: THREE.Mesh;
  private sourceOn = false;
  private sourceCode = '';
  private sourceNote = h('span', { class: 'sculpt-source', hidden: true, role: 'status' }, 'Source sculpt');

  private editBtn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': 'false', title: 'Edit the sculpt face by face (Esc leaves)' }, 'Sculpt');
  private tools = h('span', { class: 'sculpt-tools', hidden: true });
  private toolBtns = new Map<Tool, HTMLButtonElement>();
  private axisBtns: HTMLButtonElement[] = [];
  private amount = h('input', { class: 'input num tb-num', type: 'number', min: 1, max: 32, step: 1, value: '1', title: 'Amount for inset, bevel and push / pull', 'aria-label': 'Sculpt amount' });
  private status = h('span', { class: 'muted small sculpt-status' });
  /** set by the app: modal edits and brush strokes show their own key hints there */
  statusBar: StatusBar | null = null;
  private editingCbs: ((on: boolean) => void)[] = [];
  private notified = false;
  private hintKey = '';
  private hintOff: (() => void) | null = null;
  private amountLabel = h('label', { class: 'sg-label', title: 'Amount for inset, bevel, knife width and push / pull' }, 'Amount');
  private amountWrap = h('span', { class: 'sg-pair' });
  private axisGroup: HTMLElement;
  private falloffGroup: HTMLElement;
  private falloffKindSel = h('select', { class: 'input', 'aria-label': 'Falloff shape', title: 'How fast the pull of Scale (S) and Move soft (G) fades with distance from the selection' }, FALLOFF_KINDS.map((k) => h('option', { value: k }, FALLOFF_LABEL[k])));
  private falloffNum = h('input', { class: 'input num tb-num', type: 'number', min: 0, max: FALLOFF_MAX, step: 1, title: 'Falloff radius in blocks for Scale (S) and Move soft (G): the surface this far round the selection follows smoothly. 0 = off, only the selection moves. Mouse wheel changes it while S or G runs', 'aria-label': 'Falloff radius' });

  constructor(private view: VoxelView, private ctx: Ctx, private gizmo: PartGizmo) {
    this.editBtn.addEventListener('click', () => this.setEditing(!this.editing));
    const tb = (label: string, title: string, fn: () => void): HTMLButtonElement => h('button', { class: 'btn tb', type: 'button', title, onClick: fn }, label);
    const toolBtn = (t: Tool, label: string, title: string): HTMLButtonElement => {
      const b = h('button', { class: 'btn tb toggle', type: 'button', title, 'aria-pressed': String(t === 'select'), onClick: () => this.setTool(t) }, label);
      this.toolBtns.set(t, b);
      return b;
    };
    this.axisBtns = AXES.map((a, i) => h('button', { class: 'btn tb toggle sq', type: 'button', 'aria-pressed': String(i === this.axis), title: `Loop cut across ${a}`, onClick: () => this.setAxis(i) }, a));
    const mirrorBtns = AXES.map((a, i) => {
      const b = h('button', { class: 'btn tb toggle sq', type: 'button', 'aria-pressed': 'false', title: `Mirror edits across the ${a} centre plane: every edit also happens on the opposite side of the sculpt's centre`, onClick: () => this.toggleMirror(i) }, a);
      this.mirrorBtns.push(b);
      const n = h('input', { class: 'input num tb-num', type: 'number', step: 0.5, hidden: true, title: `Mirror ${a} plane position (blocks, in the sculpt's own coordinates)`, 'aria-label': `Mirror ${a} plane position` });
      n.addEventListener('input', () => { if (Number.isFinite(n.valueAsNumber)) { this.planes[this.ownAxis(i)] = planeToSum(n.valueAsNumber); this.syncMirror(); } });
      this.mirrorInputs.push(n);
      const m = new THREE.Mesh(new THREE.PlaneGeometry(1, 1), new THREE.MeshBasicMaterial({ color: 0x5aa0ff, transparent: true, opacity: 0.18, side: THREE.DoubleSide, depthWrite: false }));
      m.visible = false; m.renderOrder = 800; m.frustumCulled = false; view.scene.add(m);
      this.mirrorPlanes.push(m);
      return h('span', { class: 'sg-pair' }, b, n);
    });
    this.amount.id = 'sculpt-amount';
    this.amountLabel.htmlFor = this.amount.id;
    this.amountWrap.append(this.amountLabel, this.amount);
    this.axisGroup = group('Cut axis', ...this.axisBtns);
    this.falloffNum.value = String(this.falloff.radius);
    this.falloffKindSel.value = this.falloff.kind;
    this.falloffNum.addEventListener('input', () => { if (Number.isFinite(this.falloffNum.valueAsNumber)) this.setFalloff({ radius: this.falloffNum.valueAsNumber }, false); });
    this.falloffKindSel.addEventListener('change', () => this.setFalloff({ kind: this.falloffKindSel.value as FalloffKind }, false));
    this.falloffGroup = group('Falloff', this.falloffNum, this.falloffKindSel);
    this.tools.append(
      quietGroup('Tools',
        toolBtn('select', 'Faces', 'Select faces: click, or drag a box (Shift adds), Alt-click picks the flat region, Ctrl-click the loop around the whole part at that distance from the edge (click an edge block for the rim), A all. Right mouse orbits, middle pans'),
        toolBtn('fill', 'Fill', 'Fill brush (F): click or drag to add blocks in front of the faces under the cursor, one undo step per stroke'),
        toolBtn('erase', 'Erase', 'Erase brush (X): click or drag to remove blocks under the cursor, one undo step per stroke'),
        toolBtn('knife', 'Knife', 'Knife (N): hover a face. On a face across the chosen axis (X/Y/Z buttons) the line is the contour round the whole part, at the same distance from its edge. On any other face (e.g. a wall with Y chosen) it is the band round the part at that level, and a click cuts the part through there. The amount box sets the cut width')),
      quietGroup('Edit',
        tb('Extrude', 'Extrude the selected faces (E): move the mouse or type a distance, click / Enter to apply, Esc or right click cancels. Negative carves.', () => this.startModal('extrude', true)),
        tb('Inset', 'Inset (I): move the mouse or type how far the selection shrinks, click / Enter to apply, Esc or right click cancels. Enter right away uses the amount box', () => this.startModal('inset', true)),
        tb('Bevel', 'Bevel (B): move the mouse or type the chamfer size, click / Enter to apply, Esc or right click cancels. Enter right away uses the amount box', () => this.startModal('bevel', true)),
        tb('Scale selection', 'Scale selection (S): grow or shrink the selected faces about their centre, move the mouse or type a factor (2 doubles, 0.5 halves), X / Y / Z limit the axis (Shift leaves it out), the mouse wheel sets the falloff radius so the surface round it follows smoothly. Click / Enter applies, Esc or right click cancels', () => this.startProp('scale', true)),
        tb('Move soft', 'Move soft (G): move the selected faces along their normal (X / Y / Z pick a world axis) and let the surface within the falloff radius follow smoothly. Move the mouse or type a distance (negative dents), click / Enter applies, Esc or right click cancels', () => this.startProp('moveSoft', true)),
        toolBtn('cut', 'Loop cut', 'Loop cut (K): hover the sculpt to preview the slice (cyan ring), K or click duplicates it across the chosen cut axis')),
      this.axisGroup, this.amountWrap, this.falloffGroup,
      group('Symmetry', ...mirrorBtns),
      this.sourceNote,
      this.status);
    this.bar.append(this.editBtn, h('span', { class: 'sg-sep', 'aria-hidden': 'true' }), this.tools);

    this.overlay = new THREE.Mesh(new THREE.BufferGeometry(), new THREE.MeshBasicMaterial({ color: 0xff9a1f, transparent: true, opacity: 0.55, side: THREE.DoubleSide, depthWrite: false, polygonOffset: true, polygonOffsetFactor: -2, polygonOffsetUnits: -2 }));
    this.hoverQuad = new THREE.Mesh(new THREE.BufferGeometry(), new THREE.MeshBasicMaterial({ color: 0xffffff, transparent: true, opacity: 0.35, side: THREE.DoubleSide, depthWrite: false, polygonOffset: true, polygonOffsetFactor: -2, polygonOffsetUnits: -2 }));
    this.sliceQuad = new THREE.Mesh(new THREE.BufferGeometry(), new THREE.MeshBasicMaterial({ color: 0x35d0ff, transparent: true, opacity: 0.55, side: THREE.DoubleSide, depthWrite: false, polygonOffset: true, polygonOffsetFactor: -3, polygonOffsetUnits: -3 }));
    for (const m of [this.overlay, this.hoverQuad, this.sliceQuad]) { m.renderOrder = 900; m.visible = false; m.frustumCulled = false; view.scene.add(m); }
    this.sourceMesh = new THREE.Mesh(new THREE.BufferGeometry(), new THREE.MeshBasicMaterial({ vertexColors: true, side: THREE.DoubleSide }));
    this.sourceMesh.visible = false; this.sourceMesh.frustumCulled = false; view.scene.add(this.sourceMesh);
    this.radiusBox = new THREE.LineSegments(new THREE.EdgesGeometry(new THREE.BoxGeometry(1, 1, 1)), new THREE.LineBasicMaterial({ color: 0xff9a1f, transparent: true, opacity: 0.45, depthWrite: false }));
    this.radiusBox.renderOrder = 901; this.radiusBox.visible = false; this.radiusBox.frustumCulled = false; view.scene.add(this.radiusBox);

    // runs before the part gizmo's handlers, which it replaces while editing
    const prevPick = view.onPick;
    view.onPick = (p, ev) => { if (this.editing) this.pick(p, ev); else prevPick?.(p, ev); };
    const prevHover = view.onHover;
    view.onHover = (p) => { prevHover?.(p); if (this.editing) this.setHover(p); };
    window.addEventListener('keydown', (e) => this.key(e), true);
    // the mouse wheel sets the falloff radius while Scale / Move soft runs (the view would zoom otherwise)
    window.addEventListener('wheel', (e) => this.propWheel(e), { capture: true, passive: false });
    window.addEventListener('pointermove', (e) => { this.ptr = { x: e.clientX, y: e.clientY }; this.dragMove(e); this.strokeMove(e); this.boxMove(e); });
    window.addEventListener('pointerup', (e) => { this.touches.up(e); this.strokeEnd(); this.boxEnd(e); });
    window.addEventListener('pointercancel', (e) => { this.touches.up(e); this.cancelStroke(); this.boxCancel(); });
    window.addEventListener('blur', () => { this.cancelStroke(); this.boxCancel(); });
    window.addEventListener('pointerdown', (e) => {
      if (secondFingerCancels(this.touches.down(e))) { this.cancelStroke(); this.boxCancel(); return; }
      this.strokeStart(e); this.boxStart(e);
    });
    window.addEventListener('pointerdown', (e) => this.dragDown(e), true);
    ctx.store.subscribe(() => this.refresh());
  }

  /** Read-only view of the tool state for the brush ring: the active tool, the amount box and the cut axis (0 x, 1 y, 2 z). */
  get toolInfo(): { tool: SculptTool; amount: number; axis: number; editing: boolean } {
    return { tool: this.tool, amount: this.tool === 'fill' || this.tool === 'erase' ? this.brushRadius() : this.amountValue(), axis: this.axis, editing: this.editing };
  }

  /** on in Shapes mode only */
  setActive(on: boolean): void {
    this.active = on;
    if (!on) this.setEditing(false);
    this.sync();
  }

  /** the object list selection changed (MAIN_SEL, part index or -1) */
  select(i: number): void {
    if (i === this.sel) return;
    this.setEditing(false);
    this.clearMirror();
    this.sel = i;
    this.sync();
  }

  // ---------------------------------------------------------------------------------------------- state

  private target(params: ShapeParams = this.ctx.store.state.params): ShapeParams | undefined {
    return this.sel === MAIN_SEL ? params : this.sel >= 0 ? params.parts[this.sel]?.shape : undefined;
  }

  private isSculpt(): boolean { return this.target()?.type === SCULPT; }

  /** the placement of the selected sculpt, kept for the project state it was made for (turned / anchored ones run the generator's layout) */
  private spaceCache: { params: ShapeParams; sel: number; space: SculptSpace } | null = null;

  /**
   * Where the sculpt's own cells land in the view (sculptSpace.ts). The map follows the bounds of the build, so it is made again
   * for every project state: after any edit (an extrude that grows the sculpt moves the turn pivot and the anchor of a turned build).
   */
  private space(): SculptSpace {
    const params = this.ctx.store.state.params, c = this.spaceCache;
    if (c && c.params === params && c.sel === this.sel) return c.space;
    const space = sculptSpace(params, this.sel);
    this.spaceCache = { params, sel: this.sel, space };
    return space;
  }

  /** how the sculpt's own cells map to the view (source mode: they are drawn as they are, the identity), or why there is nothing to edit */
  private place(): Placement | string {
    const sp = this.space();
    return sp.mode === 'none' ? sp.reason : sp.mode === 'world' ? sp.place : SOURCE_PLACE;
  }

  /** the loop cut / knife axis in the sculpt's own axes (the buttons name the view's X / Y / Z) */
  private cutAxis(): number {
    const pl = this.place();
    return typeof pl === 'string' ? this.axis : localAxis(pl, this.axis);
  }

  private grid(): Grid | null {
    const code = this.target()?.sculpt;
    if (code === undefined) return null;
    if (code !== this.cache.code || !this.cache.grid) this.cache = { code, grid: decodeSculpt(code) };
    return this.cache.grid;
  }

  private sync(): void {
    const show = this.active && this.isSculpt();
    this.bar.hidden = !show;
    if (!show && this.editing) this.setEditing(false);
    this.editBtn.setAttribute('aria-pressed', String(this.editing));
    this.tools.hidden = !this.editing;
    this.syncBar();
    const n = this.faces.length / 4;
    const d = this.drag;
    this.status.textContent = !this.editing ? '' : d?.prop ? this.propStatus(d) : d ? `${MODAL_LABEL[d.kind]} ${d.typed || d.n}  (drag or type, Enter ok, Esc cancel)` : `${n.toLocaleString()} face${n === 1 ? '' : 's'}`;
    this.updateHints();
  }

  /** show Cut axis only for Knife / Loop cut and the amount box only where a tool reads it */
  private syncBar(): void {
    const brush = this.tool === 'fill' || this.tool === 'erase';
    this.axisGroup.hidden = !(this.tool === 'knife' || this.tool === 'cut');
    this.amountWrap.hidden = !(brush || this.tool === 'knife' || (this.tool === 'select' && this.faces.length > 0));
    this.falloffGroup.hidden = !(this.tool === 'select' && this.faces.length > 0);
    this.amountLabel.textContent = brush ? 'Radius' : 'Amount';
    this.amountLabel.title = brush ? `Brush radius in blocks (1-${BRUSH_MAX})` : 'Amount for inset, bevel, knife width and push / pull';
    this.amount.max = String(brush ? BRUSH_MAX : 32);
    this.amount.title = this.amountLabel.title;
    this.amount.setAttribute('aria-label', brush ? 'Brush radius' : 'Sculpt amount');
  }

  /** live key hints in the status bar while a modal edit or a brush stroke runs */
  private updateHints(): void {
    const d = this.drag, st = this.stroke;
    let hints: Hint[] | null = null;
    if (d?.prop) hints = [{ keys: this.propStatus(d), text: 'move or type' }, { keys: 'X Y Z', text: 'axis (Shift = not)' }, { keys: 'Wheel', text: 'falloff radius' }, { keys: 'Click / Enter', text: 'apply' }, { keys: 'Esc', text: 'cancel' }];
    else if (d) hints = [{ keys: `${MODAL_LABEL[d.kind]} ${d.typed || d.n}`, text: 'move or type' }, { keys: 'Click / Enter', text: 'apply' }, { keys: 'Esc', text: 'cancel' }];
    else if (st) hints = [{ keys: st.add ? 'Fill' : 'Erase', text: 'drag to paint' }, { keys: 'Esc', text: 'cancel stroke' }];
    const key = hints ? JSON.stringify(hints) : '';
    if (key === this.hintKey) return;
    this.hintKey = key;
    this.hintOff?.();
    this.hintOff = hints && this.statusBar ? this.statusBar.pushTool(hints) : null;
  }

  /** called with true when sculpt editing starts and false when it ends */
  onEditingChange(cb: (on: boolean) => void): void { this.editingCbs.push(cb); }

  private setEditing(on: boolean): void {
    if (on === this.editing) return;
    if (on) {
      if (!this.active || !this.isSculpt()) return;
      const pl = this.place();
      if (typeof pl === 'string') { toast(pl, 'info'); return; }
      const sp = this.space();
      if (sp.mode === 'source') toast(`${sp.reason}, so you edit the source sculpt on its own (shown in its own coordinates). The turn, anchor, group and path stay as designed and apply again when you leave.`, 'info');
    } else {
      this.cancelDrag();
      this.cancelStroke();
      this.clearMirror();
    }
    this.editing = on;
    // the mouse mapping (left selects, right orbits in Classic) belongs to the view's navigation preset: the app switches it from onEditingChange
    if (!on) this.boxCancel();
    this.faces = NONE;
    this.selAt.clear();
    this.setTool('select'); // also clears the crosshair cursor
    this.gizmo.setActive(this.active && !on);
    if (on) this.gizmo.select(this.sel, false);
    this.setHover(null);
    this.draw();
    this.sync();
    if (this.notified !== on) { this.notified = on; for (const cb of this.editingCbs) cb(on); }
  }

  private setTool(t: Tool): void {
    this.tool = t;
    for (const [k, b] of this.toolBtns) b.setAttribute('aria-pressed', String(k === t));
    this.view.canvas.style.cursor = t === 'select' ? '' : 'crosshair';
    this.syncBar();
    this.setHover(this.hover);
  }

  private setAxis(a: number): void {
    this.axis = a;
    this.axisBtns.forEach((b, i) => b.setAttribute('aria-pressed', String(i === a)));
    this.setHover(this.hover);
  }

  private amountValue(): number { return clamp(Math.round(Number(this.amount.value) || 1), 1, 32); }

  private brushRadius(): number { return clamp(Math.round(Number(this.amount.value) || 1), 1, BRUSH_MAX); }

  /** after any change (undo too): drop faces that no longer exist, leave if the object stopped being a sculpt */
  private refresh(): void {
    if (!this.editing) { this.sync(); return; }
    if (!this.isSculpt() || typeof this.place() === 'string') { this.setEditing(false); this.sync(); return; }
    if (!this.drag) {
      const g = this.grid();
      // undo / redo brings back the selection the sculpt had in that state
      const saved = this.selAt.get(this.target()?.sculpt ?? '');
      this.faces = g ? exposedOnly(g, saved ?? this.faces) : NONE;
    }
    this.draw();
    this.sync();
  }

  /** writes new cells into the selected sculpt (one undo step per `key` burst) */
  private commit(g: Grid, faces: Faces, key: string, before: Grid | null = this.grid()): void {
    if (before && this.planes.some((p) => p !== null)) {
      const m = mirrorEdit(before, g, this.planes);
      if (!m) { this.tooBig(); return; }
      g = m;
    }
    const code = encodeSculpt(g);
    this.faces = faces;
    this.cache = { code, grid: g };
    const sel = this.sel;
    this.ctx.store.update((p) => {
      const s = sel === MAIN_SEL ? p.params : p.params.parts[sel]?.shape;
      if (s && s.type === SCULPT) s.sculpt = code;
    }, { key: `sculpt${sel}:${key}` });
    this.draw();
    this.sync();
  }

  /** mirror planes (lo + hi of the sculpt when the toggle went on), null = off */
  private planes: (number | null)[] = [null, null, null];
  private mirrorBtns: HTMLButtonElement[] = [];

  /** the mirror buttons name the view's X / Y / Z; `planes` is kept in the sculpt's own axes (see localAxis) */
  private ownAxis(viewAxis: number): number {
    const pl = this.place();
    return typeof pl === 'string' ? viewAxis : localAxis(pl, viewAxis);
  }

  private toggleMirror(viewAxis: number): void {
    const a = this.ownAxis(viewAxis);
    if (this.planes[a] !== null) this.planes[a] = null;
    else {
      const b = this.grid()?.tight();
      if (!b) return;
      this.planes[a] = b.lo[a] + b.hi[a];
    }
    this.syncMirror();
  }

  private mirrorInputs: HTMLInputElement[] = [];
  private mirrorPlanes: THREE.Mesh[] = [];

  /** buttons, position boxes and the translucent plane in the view */
  private syncMirror(): void {
    this.mirrorBtns.forEach((m, i) => m.setAttribute('aria-pressed', String(this.planes[this.ownAxis(i)] !== null)));
    this.mirrorInputs.forEach((n, i) => {
      const s = this.planes[this.ownAxis(i)];
      n.hidden = s === null;
      if (s !== null && document.activeElement !== n) n.value = String(sumToPlane(s));
    });
    const b = this.grid()?.tight(), pl = this.place();
    this.mirrorPlanes.forEach((m, wa) => {
      const la = this.ownAxis(wa), s = this.planes[la];
      m.visible = this.editing && s !== null && !!b && typeof pl !== 'string';
      if (!m.visible || s === null || !b || typeof pl === 'string') return;
      // the plane in the sculpt's own coordinates: at the mirror position on its axis, centred on the sculpt on the others
      const centre = [0, 1, 2].map((k) => (k === la ? sumToPlane(s) : (b.lo[k] + b.hi[k] + 1) / 2));
      const ext = [0, 0, 0]; // size along each view axis: the own axis that lies along it
      for (let w = 0; w < 3; w++) { const k = localAxis(pl, w); ext[w] = b.hi[k] - b.lo[k] + 3; }
      if (wa === 2) m.scale.set(ext[0], ext[1], 1); else if (wa === 0) m.scale.set(ext[2], ext[1], 1); else m.scale.set(ext[0], ext[2], 1);
      const pos = worldPoint(pl, centre);
      m.position.set(pos[0], pos[1], pos[2]);
      // the plane's normal is the mirror axis in the view
      m.rotation.set(wa === 1 ? -Math.PI / 2 : 0, wa === 0 ? Math.PI / 2 : 0, 0);
    });
    this.view.invalidate();
  }

  private clearMirror(): void {
    this.planes = [null, null, null];
    this.syncMirror();
  }

  private tooBig(): void { toast(`A sculpt is at most ${SCULPT_MAX} blocks on each axis.`, 'error'); }

  // ---------------------------------------------------------------------------------------------- picking

  /** the picked face in the sculpt's own cells, when it belongs to the selected sculpt */
  private local(p: PickInfo | null): [number, number, number, number] | null {
    if (!p) return null;
    const pl = this.place(), g = this.grid();
    if (typeof pl === 'string' || !g) return null;
    return localFace(g, pl, this.sel === MAIN_SEL ? -1 : this.sel, p);
  }

  private pick(p: PickInfo | null, ev: PointerEvent): void {
    if (this.drag) return;
    const f = this.local(p);
    const g = this.grid();
    if (!g) return;
    if (this.tool === 'knife') {
      if (!f) return;
      const out = this.knifeAcross(f[3]) ? knifeCut(g, knifeLoop(g, f[0], f[1], f[2], f[3], this.amountValue())) : knifeSliceCut(g, f[0], f[1], f[2], this.cutAxis(), this.amountValue());
      if (!out) { toast('That would remove the whole sculpt.', 'info'); return; }
      this.commit(out, exposedOnly(out, this.faces), `knife${++this.seq}`);
      return;
    }
    // Fill / Erase paint from pointerdown on (strokeStart), so the pick that ends a click has nothing left to do
    if (this.tool === 'fill' || this.tool === 'erase') return;
    if (this.tool === 'cut') { if (f) this.cutAt(g, f); return; }
    if (!f || !isExposed(g, f[0], f[1], f[2], f[3])) {
      if (!ev.shiftKey) { this.faces = NONE; this.draw(); this.sync(); }
      return;
    }
    const picked = ev.altKey ? selectRegion(g, f[0], f[1], f[2], f[3]) : ev.ctrlKey || ev.metaKey ? this.knifeLine(g, f, 1) : Int32Array.of(f[0], f[1], f[2], f[3]);
    if (!ev.shiftKey) this.faces = picked;
    else {
      const keys = faceKeys(this.faces);
      const k = faceKey(f[0], f[1], f[2], f[3]);
      if (!ev.altKey && !ev.ctrlKey && !ev.metaKey && keys.has(k)) {
        // Shift-click on a selected face drops it
        const out: number[] = [];
        for (let i = 0; i < this.faces.length; i += 4) if (faceKey(this.faces[i], this.faces[i + 1], this.faces[i + 2], this.faces[i + 3]) !== k) out.push(this.faces[i], this.faces[i + 1], this.faces[i + 2], this.faces[i + 3]);
        this.faces = Int32Array.from(out);
      } else {
        const merged = new Int32Array(this.faces.length + picked.length);
        merged.set(this.faces); merged.set(picked, this.faces.length);
        this.faces = exposedOnly(g, merged);
      }
    }
    this.draw();
    this.sync();
  }

  // ---------------------------------------------------------------------------------------------- box select

  private box: { x: number; y: number; moved: boolean; el: HTMLElement } | null = null;

  private boxStart(e: PointerEvent): void {
    if (!this.editing || this.tool !== 'select' || this.drag || e.button !== 0 || e.target !== this.view.canvas) return;
    const el = h('div', { class: 'box-select' });
    // the look lives in style.css (.box-select); only the live rectangle is set here
    el.style.display = 'none';
    document.body.append(el);
    this.box = { x: e.clientX, y: e.clientY, moved: false, el };
  }

  private boxMove(e: PointerEvent): void {
    const b = this.box;
    if (!b) return;
    if (!b.moved && Math.hypot(e.clientX - b.x, e.clientY - b.y) < 5) return;
    b.moved = true;
    const x = Math.min(b.x, e.clientX), y = Math.min(b.y, e.clientY);
    const s = b.el.style;
    s.display = 'block'; s.left = `${x}px`; s.top = `${y}px`; s.width = `${Math.abs(e.clientX - b.x)}px`; s.height = `${Math.abs(e.clientY - b.y)}px`;
  }

  private boxCancel(): void { this.box?.el.remove(); this.box = null; }

  private boxEnd(e: PointerEvent): void {
    const b = this.box;
    if (!b) return;
    this.boxCancel();
    if (!b.moved) return; // a plain click goes through pick()
    const g = this.grid(), pl = this.place();
    if (!g || typeof pl === 'string') return;
    const r = this.view.canvas.getBoundingClientRect();
    const x0 = Math.min(b.x, e.clientX), x1 = Math.max(b.x, e.clientX), y0 = Math.min(b.y, e.clientY), y1 = Math.max(b.y, e.clientY);
    const cam = this.view.camera;
    cam.updateMatrixWorld();
    const p = new THREE.Vector3(), eye = cam.position;
    const out: number[] = [];
    const all = allFaces(g);
    for (let i = 0; i < all.length; i += 4) {
      // the face's normal and centre in the view (the sculpt's own cells go through the placement: turned and anchored ones too)
      const [dx, dy, dz] = worldVec(pl, DIRS[all[i + 3]]);
      const [cx, cy, cz] = worldPoint(pl, [all[i] + 0.5 + DIRS[all[i + 3]][0] * 0.5, all[i + 1] + 0.5 + DIRS[all[i + 3]][1] * 0.5, all[i + 2] + 0.5 + DIRS[all[i + 3]][2] * 0.5]);
      const vx = eye.x - cx, vy = eye.y - cy, vz = eye.z - cz;
      if (vx * dx + vy * dy + vz * dz <= 0) continue; // faces away
      p.set(cx, cy, cz).project(cam);
      if (p.z > 1) continue;
      const sx = r.left + ((p.x + 1) / 2) * r.width, sy = r.top + ((1 - p.y) / 2) * r.height;
      if (sx < x0 || sx > x1 || sy < y0 || sy > y1) continue;
      // hidden behind other cells of this sculpt? walk the line to the camera
      const len = Math.hypot(vx, vy, vz), steps = Math.min(400, Math.floor(len / 0.4));
      let hidden = false;
      for (let s = 1; s <= steps && !hidden; s++) {
        const t = (s * 0.4) / len;
        const own = localPoint(pl, [cx + vx * t, cy + vy * t, cz + vz * t]);
        if (g.get(Math.floor(own[0]), Math.floor(own[1]), Math.floor(own[2])) !== 0) hidden = true;
      }
      if (!hidden) out.push(all[i], all[i + 1], all[i + 2], all[i + 3]);
    }
    let faces = Int32Array.from(out);
    if (e.shiftKey && this.faces.length) {
      const merged = new Int32Array(this.faces.length + faces.length);
      merged.set(this.faces); merged.set(faces, this.faces.length);
      faces = exposedOnly(g, merged);
    }
    this.faces = faces;
    this.draw();
    this.sync();
  }

  /** true when the knife runs across the face's own axis (a top face with Y chosen): it follows the silhouette; otherwise it cuts round the part at that level */
  private knifeAcross(d: number): boolean { return d >> 1 === this.cutAxis(); }

  private knifeLine(g: Grid, f: [number, number, number, number], width = this.amountValue()): Faces {
    return this.knifeAcross(f[3]) ? knifeLoop(g, f[0], f[1], f[2], f[3], width) : knifeBand(g, f[0], f[1], f[2], this.cutAxis());
  }

  private setHover(p: PickInfo | null): void {
    this.hover = p;
    const f = this.editing && !this.drag && !this.stroke ? this.local(p) : null;
    const pl = this.place();
    if (!f || typeof pl === 'string') {
      if (this.hoverQuad.visible || this.sliceQuad.visible) { this.hoverQuad.visible = false; this.sliceQuad.visible = false; this.view.invalidate(); }
      return;
    }
    const g = this.grid();
    const shown = this.tool === 'knife' && g ? this.knifeLine(g, f) : Int32Array.of(f[0], f[1], f[2], f[3]);
    this.fill(this.hoverQuad, shown, pl);
    // where a loop cut would slice, shown before clicking: only with the Loop cut tool, and only that layer is scanned
    if (g && this.tool === 'cut') { const ca = this.cutAxis(); this.fill(this.sliceQuad, layerSliceFaces(g, ca, f[ca]), pl); }
    else this.sliceQuad.visible = false;
    this.view.invalidate();
  }

  // ---------------------------------------------------------------------------------------------- overlay

  /** the selection each sculpt state had (by its cell code), so undo and redo restore it */
  private selAt = new Map<string, Faces>();

  /**
   * Source mode (sculptSpace.ts): the built mesh is hidden and the sculpt's own cells are drawn and picked here, in their own
   * coordinates. Rebuilt only when the sculpt code changed; back to the build when editing ends or the placement becomes a plain shift.
   */
  private syncSource(): void {
    const sp = this.editing ? this.space() : null;
    const g = sp?.mode === 'source' ? this.grid() : null;
    this.sourceNote.hidden = !g;
    if (sp?.mode === 'source') this.sourceNote.title = `${sp.reason}. You edit the source sculpt: its own cells, without the turn, anchor, group or path placement. The design keeps all of it and applies it again when you leave.`;
    if (!g) {
      if (!this.sourceOn) return;
      this.sourceOn = false; this.sourceCode = '';
      this.sourceMesh.visible = false;
      this.view.pickOverride = null;
      this.view.setContentOverride(null);
      return;
    }
    const code = this.target()?.sculpt ?? '';
    const b = g.tight() ?? { lo: [0, 0, 0], hi: [0, 0, 0] };
    if (!this.sourceOn) {
      this.sourceOn = true; this.sourceCode = '';
      this.view.pickOverride = (x, y) => this.pickSource(x, y);
      this.view.setContentOverride(b);
    }
    if (code === this.sourceCode) return;
    this.sourceCode = code;
    const buf = sourceBuffers(g);
    const geo = new THREE.BufferGeometry();
    geo.setAttribute('position', new THREE.BufferAttribute(buf.positions, 3));
    geo.setAttribute('color', new THREE.BufferAttribute(buf.colors, 3));
    this.sourceMesh.geometry.dispose();
    this.sourceMesh.geometry = geo;
    this.sourceMesh.visible = buf.faces > 0;
    this.view.setContentOverride(b, false);
  }

  /** the cell and face of the source sculpt under a client position (the view's pick while the source sculpt is shown) */
  private pickSource(clientX: number, clientY: number): PickInfo | null {
    const g = this.grid();
    const r = this.view.canvas.getBoundingClientRect();
    if (!g || !r.width || !r.height) return null;
    const ray = new THREE.Raycaster();
    ray.setFromCamera(new THREE.Vector2(((clientX - r.left) / r.width) * 2 - 1, -((clientY - r.top) / r.height) * 2 + 1), this.view.camera);
    const o = ray.ray.origin, d = ray.ray.direction;
    const hit = pickGrid(g, [o.x, o.y, o.z], [d.x, d.y, d.z]);
    if (!hit) return null;
    const label = this.sel === MAIN_SEL ? -1 : this.sel;
    return { x: hit.x, y: hit.y, z: hit.z, nx: hit.nx, ny: hit.ny, nz: hit.nz, id: label + 2, label, state: null, distance: hit.t };
  }

  private draw(): void {
    this.syncSource();
    const code = this.target()?.sculpt;
    if (this.editing && code) {
      this.selAt.delete(code);
      this.selAt.set(code, this.faces);
      if (this.selAt.size > 300) this.selAt.delete(this.selAt.keys().next().value as string);
    }
    if (this.mirrorPlanes.length && this.planes.some((p) => p !== null)) this.syncMirror();
    const pl = this.place();
    if (!this.editing || !this.faces.length || typeof pl === 'string') { this.overlay.visible = false; this.view.invalidate(); return; }
    this.fill(this.overlay, this.faces, pl);
    this.view.invalidate();
  }

  /** one quad per face of the sculpt, just outside the block it is on in the view (the faces go through the placement) */
  private fill(mesh: THREE.Mesh, own: Faces, pl: Placement): void {
    const faces = worldFaces(pl, own);
    const n = faces.length / 4;
    const pos = new Float32Array(n * 18);
    const e = 0.01;
    let o = 0;
    const c = [0, 0, 0];
    for (let i = 0; i < faces.length; i += 4) {
      const d = faces[i + 3], a = d >> 1, ua = (a + 1) % 3, va = (a + 2) % 3;
      c[0] = faces[i]; c[1] = faces[i + 1]; c[2] = faces[i + 2];
      const plane = (d & 1) === 0 ? c[a] + 1 + e : c[a] - e;
      const corner = (du: number, dv: number): void => {
        const p = [0, 0, 0];
        p[a] = plane; p[ua] = c[ua] + du; p[va] = c[va] + dv;
        pos[o++] = p[0]; pos[o++] = p[1]; pos[o++] = p[2];
      };
      corner(0, 0); corner(1, 0); corner(1, 1);
      corner(0, 0); corner(1, 1); corner(0, 1);
    }
    mesh.geometry.dispose();
    const geo = new THREE.BufferGeometry();
    geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    mesh.geometry = geo;
    mesh.visible = n > 0;
  }

  // ---------------------------------------------------------------------------------------------- operations

  private need(): Grid | null {
    const g = this.grid();
    if (!g) return null;
    if (!this.faces.length) { toast('Select faces first (click, Alt-click a flat region, A for all).', 'info'); return null; }
    return g;
  }

  private push(n: number): void {
    const g = this.need();
    if (!g) return;
    const r = extrude(g, this.faces, n);
    if (!r) { this.tooBig(); return; }
    if (r.grid.isEmpty()) { toast('That would remove the whole sculpt.', 'info'); return; }
    this.commit(r.grid, r.faces, 'push');
  }

  private loopCut(): void {
    const g = this.grid();
    const f = this.local(this.hover);
    if (!g) return;
    if (!f) { toast('Hover the sculpt where the cut should go, then press K.', 'info'); return; }
    this.cutAt(g, f);
  }

  /** duplicates the slice through the hovered cell across the chosen axis */
  private cutAt(g: Grid, f: [number, number, number, number]): void {
    const ca = this.cutAxis();
    const out = loopCut(g, ca, f[ca]);
    if (!out) { this.tooBig(); return; }
    this.sliceQuad.visible = false;
    this.commit(out, exposedOnly(out, shiftFaces(this.faces, ca, f[ca])), `cut${++this.seq}`);
  }

  private selectAll(): void {
    const g = this.grid();
    if (!g) return;
    this.faces = this.faces.length && this.faces.length === allFaces(g).length ? NONE : allFaces(g);
    this.draw();
    this.sync();
  }

  // ---------------------------------------------------------------------------------------------- modal edits (extrude / inset / bevel)

  /** screen direction (px) of one block along the selection's dominant normal, taken at the middle of those faces */
  private extrudeDir(pl: Placement): [number, number] {
    const f = this.faces, dd = dominantDir(f), own = DIRS[dd];
    let n = 0;
    const sum = [0, 0, 0];
    for (let i = 0; i < f.length; i += 4) if (f[i + 3] === dd) { sum[0] += f[i]; sum[1] += f[i + 1]; sum[2] += f[i + 2]; n++; }
    // the middle of those faces and their normal, in the view
    const mid = worldPoint(pl, [sum[0] / Math.max(1, n) + 0.5 + own[0] * 0.5, sum[1] / Math.max(1, n) + 0.5 + own[1] * 0.5, sum[2] / Math.max(1, n) + 0.5 + own[2] * 0.5]);
    const v = worldVec(pl, own);
    const c = new THREE.Vector3(mid[0], mid[1], mid[2]);
    const r = this.view.canvas.getBoundingClientRect();
    const toPx = (p: THREE.Vector3): [number, number] => { const q = p.clone().project(this.view.camera); return [(q.x + 1) / 2 * r.width, (1 - q.y) / 2 * r.height]; };
    const a = toPx(c), b = toPx(c.clone().add(new THREE.Vector3(v[0], v[1], v[2])));
    const dir: [number, number] = [b[0] - a[0], b[1] - a[1]];
    return Math.hypot(dir[0], dir[1]) < 6 ? [0, -24] : dir; // normal points at the camera: drag up to extrude
  }

  /** `fromButton`: launched from a toolbar button, so the pointer is over the toolbar and cannot anchor the drag; the first move over the canvas does */
  private startModal(kind: 'extrude' | 'inset' | 'bevel', fromButton = false): void {
    const g = this.need();
    if (!g || this.drag) return;
    const pl = this.place();
    if (typeof pl === 'string') return;
    const dir = kind === 'extrude' ? this.extrudeDir(pl) : [MODAL_PX, 0] as [number, number];
    const baseCode = this.target()?.sculpt ?? '';
    this.drag = {
      kind, base: g, baseCode, faces: this.faces, x: fromButton ? NaN : this.ptr?.x ?? NaN, y: fromButton ? NaN : this.ptr?.y ?? NaN, dir, n: 0, typed: '', moved: false, prop: null,
      key: `${kind}${++this.seq}`,
    };
    this.ctx.store.setDragging(true);
    this.setHover(null);
    this.sync();
  }

  private dragMove(e: PointerEvent): void {
    const d = this.drag;
    if (!d || d.typed) return;
    if (d.prop) { this.propMove(e, d, d.prop); return; }
    // no anchor yet (started from a button, or before any pointer move): the first move over the canvas sets it and changes nothing
    if (Number.isNaN(d.x)) { if (e.target === this.view.canvas) { d.x = e.clientX; d.y = e.clientY; } return; }
    const dx = e.clientX - d.x, dy = e.clientY - d.y;
    if (Math.hypot(dx, dy) > 3) d.moved = true;
    // extrude follows the face normal on screen (signed); inset and bevel grow with the distance from where they started
    const n = d.kind === 'extrude' ? Math.round((dx * d.dir[0] + dy * d.dir[1]) / (d.dir[0] * d.dir[0] + d.dir[1] * d.dir[1])) : Math.round(Math.hypot(dx, dy) / MODAL_PX);
    this.applyModal(d.kind === 'extrude' ? n : clamp(n, 0, SCULPT_MAX));
  }

  private applyModal(n: number): void {
    const d = this.drag;
    if (!d || d.prop || n === d.n) return;
    let r: EditResult | null;
    if (d.kind === 'extrude') r = extrude(d.base, d.faces, n);
    else if (d.kind === 'inset') r = inset(d.base, d.faces, n, 1);
    else r = bevel(d.base, d.faces, n);
    if (!r || r.grid.isEmpty()) return;
    d.n = n;
    this.commit(r.grid, r.faces, d.key, d.base);
  }

  private dragDown(e: PointerEvent): void {
    if (!this.drag) return;
    e.preventDefault();
    e.stopPropagation();
    this.endModal(e.button === 0);
  }

  private endModal(apply: boolean): void {
    const d = this.drag;
    if (!d) return;
    if (apply && !d.prop && d.kind !== 'extrude' && d.n === 0 && !d.typed && !d.moved) this.applyModal(this.amountValue()); // a bare Enter / click uses the amount box
    // the whole modal edit is one drag: cancelling restores project, undo and redo exactly, with no undo entry
    if (apply) this.ctx.store.setDragging(false); else this.ctx.store.cancelDrag();
    this.drag = null;
    if (d.prop) this.showRadius(null);
    if (!apply) this.afterCancel(d);
    this.sync();
  }

  /** after a cancelled modal edit the store is back at the base state: refresh the face selection and overlay */
  private afterCancel(d: NonNullable<SculptEditor['drag']>): void {
    const g = this.grid();
    this.faces = g ? exposedOnly(g, d.faces) : NONE;
    this.draw();
  }

  private cancelDrag(): void { this.endModal(false); }

  // ---------------------------------------------------------------------------------------------- Scale (S) / Move soft (G)

  /** client pixel position of a world point */
  private screenPx(p: THREE.Vector3): [number, number] {
    const r = this.view.canvas.getBoundingClientRect();
    const q = p.clone().project(this.view.camera);
    return [r.left + ((q.x + 1) / 2) * r.width, r.top + ((1 - q.y) / 2) * r.height];
  }

  /** the middle of a selection's bounding box in the view (the sculpt's cell centre sits half a block in) */
  private centerWorld(f: Field, pl: Placement): THREE.Vector3 {
    const c = worldPoint(pl, [f.center[0] + 0.5, f.center[1] + 0.5, f.center[2] + 0.5]);
    return new THREE.Vector3(c[0], c[1], c[2]);
  }

  /** screen direction (px) of one block of move along the default (normal) or chosen axis; a vertical default when it points at the camera */
  private moveDirPx(p: PropState): [number, number] {
    const pl = this.place();
    if (!p.field || typeof pl === 'string') return [0, -24];
    const c = this.centerWorld(p.field, pl), v = moveView(pl, p.axis, p.normal, 1);
    const a = this.screenPx(c), b = this.screenPx(c.clone().add(new THREE.Vector3(v[0], v[1], v[2])));
    const dir: [number, number] = [b[0] - a[0], b[1] - a[1]];
    return Math.hypot(dir[0], dir[1]) < 6 ? [0, -24] : dir;
  }

  /**
   * Scale (S) or Move soft (G) on the selected faces, with the proportional falloff of the toolbar. The mouse (or a typed number)
   * sets the factor / distance, X / Y / Z limit the axis, the wheel changes the falloff radius. `fromButton`: see startModal.
   */
  private startProp(kind: PropKind, fromButton = false): void {
    const g = this.need();
    if (!g || this.drag) return;
    const pl = this.place();
    if (typeof pl === 'string') return;
    const field = buildField(g, this.faces, this.falloff);
    if (!field) { toast('Select faces first (click, Alt-click a flat region, A for all).', 'info'); return; }
    const p: PropState = { field, axis: NO_AXIS, value: kind === 'scale' ? 1 : 0, pivot: this.screenPx(this.centerWorld(field, pl)), dirPx: [0, -24], auto: autoScaleAxes(this.faces), normal: dominantDir(this.faces), note: '' };
    p.dirPx = this.moveDirPx(p);
    this.drag = {
      kind, base: g, baseCode: this.target()?.sculpt ?? '', faces: this.faces, x: fromButton ? NaN : this.ptr?.x ?? NaN, y: fromButton ? NaN : this.ptr?.y ?? NaN,
      dir: [MODAL_PX, 0], n: 0, typed: '', moved: false, prop: p, key: `${kind}${++this.seq}`,
    };
    this.ctx.store.setDragging(true);
    this.setHover(null);
    this.showRadius(field);
    this.sync();
  }

  private propStatus(d: NonNullable<SculptEditor['drag']>): string {
    const p = d.prop;
    if (!p) return '';
    const ax = axisText(p.axis);
    const v = d.typed || (d.kind === 'scale' ? `x${p.value}` : `${p.value > 0 ? '+' : ''}${p.value}`);
    const fo = this.falloff.radius > 0 ? `falloff ${this.falloff.radius}` : 'no falloff';
    return `${MODAL_LABEL[d.kind]} ${v}${ax ? ` ${ax}` : ''} · ${fo}${p.note ? ` · ${p.note}` : ''}`;
  }

  private propMove(e: PointerEvent, d: NonNullable<SculptEditor['drag']>, p: PropState): void {
    // no anchor yet (started from a button): the first move over the canvas sets it and changes nothing
    if (Number.isNaN(d.x)) { if (e.target === this.view.canvas) { d.x = e.clientX; d.y = e.clientY; } return; }
    const dx = e.clientX - d.x, dy = e.clientY - d.y;
    if (Math.hypot(dx, dy) > 3) d.moved = true;
    this.applyProp(d.kind === 'scale' ? factorFromMouse(p.pivot, [d.x, d.y], [e.clientX, e.clientY]) : blocksFromMouse(dx, dy, p.dirPx));
  }

  /** runs the edit for `value` (a factor, or blocks of move) from the unchanged base grid and shows it live; `force` redoes it for the same value (axis or radius changed) */
  private applyProp(value: number, force = false): void {
    const d = this.drag, p = d?.prop;
    if (!d || !p || (!force && value === p.value)) return;
    const neutral = d.kind === 'scale' ? Math.abs(value - 1) < 1e-9 : Math.abs(value) < 1e-9;
    p.note = '';
    if (neutral) {
      p.value = value;
      this.commit(d.base, d.faces, d.key, d.base);
      return;
    }
    // X / Y / Z name the view's axes: in a turned placement they are other axes of the sculpt's own cells
    const pl = this.place();
    const own = typeof pl === 'string' ? SOURCE_PLACE : pl;
    const r: EditResult | null = d.kind === 'scale'
      ? scaleFaces(d.base, d.faces, clampFactor(value), { axes: scaleAxesIn(own, p.axis, p.auto), falloff: this.falloff, field: p.field })
      : moveFacesSoft(d.base, d.faces, moveLocal(own, p.axis, p.normal, value), this.falloff, p.field);
    if (!r || r.grid.isEmpty()) { p.note = 'too big or nothing to do'; this.sync(); return; }
    p.value = value;
    this.commit(r.grid, r.faces, d.key, d.base);
  }

  private propKey(e: KeyboardEvent, d: NonNullable<SculptEditor['drag']>, p: PropState): void {
    const k = e.key;
    if (k === 'Escape') { this.endModal(false); return; }
    if (k === 'Enter') { this.endModal(true); return; }
    const ax = nextAxisState(p.axis, k, e.shiftKey);
    if (ax) {
      p.axis = ax;
      if (d.kind === 'moveSoft') p.dirPx = this.moveDirPx(p);
      this.applyProp(p.value, true);
      return;
    }
    if (k === 'PageUp' || k === 'PageDown') { this.setFalloff({ radius: wheelRadius(this.falloff.radius, k === 'PageUp' ? -1 : 1, e.shiftKey) }, true); return; }
    const t = typedEdit(d.typed, k);
    if (t === null) return;
    d.typed = t;
    const n = parseTyped(t);
    const neutral = d.kind === 'scale' ? 1 : 0;
    this.applyProp(n === null ? neutral : d.kind === 'scale' ? clampFactor(n) : clamp(n, -SCULPT_MAX, SCULPT_MAX), true);
    this.sync();
  }

  /** the mouse wheel steps the falloff radius while Scale / Move soft runs */
  private propWheel(e: WheelEvent): void {
    if (!this.drag?.prop || !this.editing) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    this.setFalloff({ radius: wheelRadius(this.falloff.radius, e.deltaY, e.shiftKey) }, true);
  }

  /** changes the falloff (toolbar box or select, wheel, PgUp / PgDn); a running Scale / Move soft rebuilds its weights and redraws */
  private setFalloff(patch: Partial<Falloff>, updateBox: boolean): void {
    this.falloff = cleanFalloff({ ...this.falloff, ...patch });
    try { lsSet(FALLOFF_STORE, JSON.stringify(this.falloff)); } catch { /* ignore */ }
    if (updateBox || document.activeElement !== this.falloffNum) this.falloffNum.value = String(this.falloff.radius);
    this.falloffKindSel.value = this.falloff.kind;
    const d = this.drag;
    if (d?.prop) {
      d.prop.field = buildField(d.base, d.faces, this.falloff);
      this.showRadius(d.prop.field);
      this.applyProp(d.prop.value, true);
    }
  }

  /** the faint box round the selection that shows how far the falloff reaches; null (or radius 0) hides it */
  private showRadius(field: Field | null): void {
    const m = this.radiusBox, pl = this.place();
    if (!field || this.falloff.radius <= 0 || typeof pl === 'string') {
      if (m.visible) { m.visible = false; this.view.invalidate(); }
      return;
    }
    const r = this.falloff.radius;
    const box = worldBox(pl, [0, 1, 2].map((a) => field.selLo[a] - r), [0, 1, 2].map((a) => field.selHi[a] + 1 + r));
    const lo = box.lo, hi = box.hi;
    m.position.set((lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2);
    m.scale.set(hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2]);
    m.visible = true;
    this.view.invalidate();
  }

  // ---------------------------------------------------------------------------------------------- Fill / Erase strokes

  /** world position where the pointer's ray meets the plane `axis = coord`, or null */
  private rayAtPlane(cx: number, cy: number, axis: number, coord: number): THREE.Vector3 | null {
    const r = this.view.canvas.getBoundingClientRect();
    if (!r.width || !r.height) return null;
    const ray = new THREE.Raycaster();
    ray.setFromCamera(new THREE.Vector2(((cx - r.left) / r.width) * 2 - 1, -((cy - r.top) / r.height) * 2 + 1), this.view.camera);
    const n = new THREE.Vector3(axis === 0 ? 1 : 0, axis === 1 ? 1 : 0, axis === 2 ? 1 : 0);
    return ray.ray.intersectPlane(new THREE.Plane(n, -coord), new THREE.Vector3());
  }

  private strokeStart(e: PointerEvent): void {
    if (!this.editing || this.drag || e.button !== 0 || e.target !== this.view.canvas || (this.tool !== 'fill' && this.tool !== 'erase')) return;
    const f = this.local(this.view.pick(e.clientX, e.clientY));
    const pl = this.place();
    if (!f || typeof pl === 'string') return;
    const a = f[3] >> 1, sign = DIRS[f[3]][a];
    // the stroke stays on the plane of the face it started on, so a mesh that has not caught up yet cannot stack layers.
    // `plane` is that plane's coordinate along axis `a` of the sculpt's own cells: the view's plane is found again for every move,
    // since a growing sculpt moves the turn pivot and the anchor of a turned build
    this.stroke = { d: f[3], layer: f[a], plane: f[a] + (sign > 0 ? 1 : 0), add: this.tool === 'fill', key: `stroke${++this.seq}`, px: e.clientX, py: e.clientY, seen: new Set(), faces: this.faces };
    this.ctx.store.setDragging(true); // the whole stroke is one undo step, however long it pauses
    this.updateHints();
    this.paint(e.clientX, e.clientY, e.clientX, e.clientY);
  }

  private strokeMove(e: PointerEvent): void {
    const s = this.stroke;
    if (!s) return;
    if ((e.buttons & 1) === 0) { this.strokeEnd(); return; }
    this.paint(s.px, s.py, e.clientX, e.clientY);
    s.px = e.clientX; s.py = e.clientY;
  }

  private strokeEnd(): void {
    if (!this.stroke) return;
    this.stroke = null;
    this.ctx.store.setDragging(false);
    this.updateHints();
  }

  /** abort a running stroke (Esc, pointercancel, window blur, leaving edit mode): the project, undo stack and face selection go back to before it */
  private cancelStroke(): void {
    const s = this.stroke;
    if (!s) return;
    this.stroke = null;
    this.ctx.store.cancelDrag();
    const g = this.grid();
    this.faces = g ? exposedOnly(g, s.faces) : NONE;
    this.draw();
    this.sync();
  }

  /** paints the cells under the pointer path (x0,y0) -> (x1,y1) in one edit */
  private paint(x0: number, y0: number, x1: number, y1: number): void {
    const s = this.stroke, g = this.grid(), pl = this.place();
    if (!s || !g || typeof pl === 'string') return;
    const a = s.d >> 1, u = (a + 1) % 3, v = (a + 2) % 3;
    const steps = Math.max(1, Math.min(200, Math.ceil(Math.hypot(x1 - x0, y1 - y0) / 3)));
    const cells: number[] = [];
    const wa = worldAxis(pl, a), viewPlane = worldPoint(pl, [0, 1, 2].map((k) => (k === a ? s.plane : 0)))[wa];
    for (let i = 0; i <= steps; i++) {
      // the pointer's ray meets the stroke's plane (a view plane); that point is read in the sculpt's own cells
      const hit = this.rayAtPlane(x0 + ((x1 - x0) * i) / steps, y0 + ((y1 - y0) * i) / steps, wa, viewPlane);
      if (!hit) continue;
      const own = localPoint(pl, [hit.x, hit.y, hit.z]);
      const c = [0, 0, 0];
      c[a] = s.layer; c[u] = Math.floor(own[u]); c[v] = Math.floor(own[v]);
      const k = faceKey(c[0], c[1], c[2], s.d);
      if (s.seen.has(k)) continue;
      s.seen.add(k);
      cells.push(c[0], c[1], c[2]);
    }
    if (!cells.length) return;
    const out = brushCells(g, brushFootprint(cells, s.d, this.brushRadius()), s.d, s.add);
    if (!out) { this.tooBig(); this.strokeEnd(); return; }
    if (out === g) return;
    if (out.isEmpty()) { toast('That is the last block of the sculpt.', 'info'); this.strokeEnd(); return; }
    this.commit(out, exposedOnly(out, this.faces), s.key);
  }

  // ---------------------------------------------------------------------------------------------- keys

  /** Hotkeys while editing (capture phase, so the gizmo, camera and app keys stay quiet). Ignored only while typing in a text field. */
  private key(e: KeyboardEvent): void {
    if (e.ctrlKey || e.metaKey || !this.view.canvas.offsetParent) return;
    if (isTypingTarget(e.target)) return;
    if ((e.target as HTMLElement | null)?.closest?.('.viewcube')) return; // the focused view cube has its own arrow keys
    const k = e.key, lower = k.toLowerCase();
    const take = (): void => { e.preventDefault(); e.stopImmediatePropagation(); };
    // Tab enters / leaves edit mode on a sculpt (never traps Tab out of a focused control); on anything else the part gizmo cycles objects
    if (k === 'Tab' && !e.shiftKey && !e.altKey && this.active && (!e.target || e.target === document.body || e.target === this.view.canvas) && (this.editing || this.isSculpt())) {
      take();
      if (!this.drag) this.setEditing(!this.editing);
      return;
    }
    if (!this.editing) return;
    if (this.drag) {
      take();
      if (this.drag.prop) { this.propKey(e, this.drag, this.drag.prop); return; }
      if (k === 'Escape') this.endModal(false);
      else if (k === 'Enter') this.endModal(true);
      else if (/^[0-9]$/.test(k) || (k === '-' && this.drag.kind === 'extrude') || k === 'Backspace') {
        const d = this.drag;
        d.typed = k === 'Backspace' ? d.typed.slice(0, -1) : k === '-' ? (d.typed.startsWith('-') ? d.typed.slice(1) : `-${d.typed}`) : d.typed + k;
        const n = Number.parseInt(d.typed, 10);
        // only an extrude can go negative (it carves); inset and bevel stay between 0 and the sculpt limit
        this.applyModal(Number.isFinite(n) ? (d.kind === 'extrude' ? clamp(n, -SCULPT_MAX, SCULPT_MAX) : clamp(n, 0, SCULPT_MAX)) : 0);
        this.sync();
      }
      return;
    }
    if (e.altKey) return;
    if (k === 'Escape') {
      take();
      if (this.stroke) { this.cancelStroke(); return; }
      if (this.tool !== 'select') this.setTool('select');
      else if (this.faces.length) { this.faces = NONE; this.draw(); this.sync(); }
      else this.setEditing(false);
      return;
    }
    if (k === '[' || k === ']') { this.setEditing(false); return; } // leave edit mode and let the part gizmo cycle objects
    if (e.shiftKey && lower !== 'a') return;
    switch (lower) {
      case 'a': take(); this.selectAll(); return;
      case 'e': take(); this.startModal('extrude'); return;
      case 'i': take(); this.startModal('inset'); return;
      case 'b': take(); this.startModal('bevel'); return;
      case 's': take(); this.startProp('scale'); return;
      case 'g': take(); this.startProp('moveSoft'); return;
      case 'k': take(); this.loopCut(); return;
      case 'f': take(); this.setTool(this.tool === 'fill' ? 'select' : 'fill'); return;
      case 'n': take(); this.setTool(this.tool === 'knife' ? 'select' : 'knife'); return;
      case 'x': take(); this.setTool(this.tool === 'erase' ? 'select' : 'erase'); return;
      default: break;
    }
    if (k === 'ArrowUp' || k === 'PageUp' || k === '+' || k === '=') { take(); this.push(this.amountValue()); }
    else if (k === 'ArrowDown' || k === 'PageDown' || k === '-') { take(); this.push(-this.amountValue()); }
    else if (k === 'Delete' || k === 'Backspace' || k === 'ArrowLeft' || k === 'ArrowRight' || k === 'Insert') take();
  }
}
