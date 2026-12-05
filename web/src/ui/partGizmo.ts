// Ties the 3D gizmo to the project's parts: click a part in the view (or its card) to select it, then move, turn or scale it
// by dragging. Moves write the part's x/y/z, turns its rotate_x/y/z, scaling its size.

import { Gizmo, SelectionOverlay, type GizmoDrag, type GizmoMode, type GizmoPhase } from '../render/gizmo';
import type { PickInfo, VoxelView } from '../render/index';
import type { Ctx } from './ctx';
import type { ShapeParams } from '../gen/types';
import { clamp, h } from './dom';
import type { GenFrame } from './client';
import { DRIFT_ROUNDS, DriftTracker, LatestWins, MAIN_SEL, boxesUsable, groupBoxAt, dragReadout, dragTargetKey, geometrySignature, groupHoverName, groupLabel, groupModeBlockReason, groupShortName, groupTurnValue, setGroupTurn, groupOfPart, inBox, isTypingTarget, mainTurn, modeBlockReason, moveLabel, movableIds, moveReadout, multiModeBlockReason, overlayItemsMulti, resolveGroupPick, toggleInSet, unionBox, validMulti, worldToStoredDelta, type Box } from './gizmoLogic';
import { groupIndexOf, groupSel, isGroupSel } from './groupSel';
import { isModifierKey } from './keys';
import { isIdentityTurn } from '../gen/transform';
import { ModGizmo } from './modGizmo';
import { ownerOfSelection } from './modGizmoLogic';
import { isDerivedPart } from '../gen/instances';
import { modalHud, modalKey, modalOwnsKey, modalMoveDelta, modalRotate, modalScale, modalScaleFactors, modalStart, typedValue, type ModalMode, type ModalState, type ScreenAxes } from './modalTransform';
import * as THREE from 'three';
import { SNAP_THRESHOLD, boxOfId, shiftBox, snapCandidates, snapReadout, snapTargets, type SnapGuide } from './snapLogic';
import { addCorrections, boxCorrections, middleCell, multiScaleBlock, multiStart, rotateMulti, scaleMulti, type MultiStart, type Targets } from './multiTransform';
import { applyScale, axisPermutation, boxDims, clearScale, composeFactors, currentFactors, dimsFactor, isNeutral, isUniform, relativeFactors, scaleBlockedReason, scaleStart, scaleText, worldToLocalDims, worldToLocalFactors, type Factors, type ScaleResult, type ScaleStart } from './scaleLogic';

/** what a running drag (mouse or modal) edits and how it began; `ids` is every object it moves (several only for a multi move) */
interface DragStart { pos: number[]; size: number; rot: number[]; all: number[][]; grp: number[][]; turn: [number, number, number]; /** a group's rx/ry/rz when the drag began */ grot: [number, number, number]; /** one object's scale (single selection; null for a multi) */ sc: ScaleStart | null; /** several objects' rotate / scale about the shared pivot (null for a single object or a move) */ ms: MultiStart | null; /** offset correction per object found by box checks (multi rotate / scale) */ corr: Map<number, [number, number, number]>; /** the gesture value the corrections belong to */ last: string; sel: number; ids: number[]; key: string; count: number; /** corner of the dragged box when the drag began (null: no drift correction) */ lo: number[] | null; /** box of the dragged object(s) when the drag began (null: no snapping) */ box0: Box; /** boxes this drag may snap to, as they were when it began */ others: Box[] }

const SNAP_KEY = 'shapewright.snapToObjects';
function loadSnap(): boolean { try { return localStorage.getItem(SNAP_KEY) !== '0'; } catch { return true; } }
function saveSnap(on: boolean): void { try { localStorage.setItem(SNAP_KEY, on ? '1' : '0'); } catch { /* storage blocked: the choice lasts this session */ } }

/** thin magenta frames in the planes where a dragged box lined up with another object (drawn over the model, cleared on drop) */
class SnapGuides {
  private group = new THREE.Group();
  private mat = new THREE.LineBasicMaterial({ color: 0xff4fd8, transparent: true, opacity: 0.95, depthTest: false });
  private geos: THREE.BufferGeometry[] = [];
  private key = '';
  constructor(private view: VoxelView) { this.group.renderOrder = 8; view.scene.add(this.group); }

  set(guides: readonly SnapGuide[]): void {
    const key = JSON.stringify(guides);
    if (key === this.key) return;
    this.key = key;
    this.clearGeos();
    for (const g of guides) {
      const [b, c] = [0, 1, 2].filter((k) => k !== g.axis);
      const corner = (u: number, v: number): THREE.Vector3 => { const p = [0, 0, 0]; p[g.axis] = g.pos; p[b] = u; p[c] = v; return new THREE.Vector3(p[0], p[1], p[2]); };
      const [u0, u1] = g.span[b], [v0, v1] = g.span[c];
      const pts = [corner(u0, v0), corner(u1, v0), corner(u1, v0), corner(u1, v1), corner(u1, v1), corner(u0, v1), corner(u0, v1), corner(u0, v0)];
      const geo = new THREE.BufferGeometry().setFromPoints(pts);
      const lines = new THREE.LineSegments(geo, this.mat);
      lines.renderOrder = 8;
      this.group.add(lines);
      this.geos.push(geo);
    }
    this.view.invalidate();
  }

  clear(): void { if (this.key !== '') this.set([]); }
  private clearGeos(): void { this.group.clear(); for (const g of this.geos) g.dispose(); this.geos = []; }
  dispose(): void { this.clearGeos(); this.mat.dispose(); this.view.scene.remove(this.group); }
}
/** a small always-on-top cross at the selected group's rotation pivot (one cell centre); three line segments, nothing else */
class PivotMarker {
  private lines: THREE.LineSegments;
  private key = '';
  constructor(private view: VoxelView) {
    const geo = new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(-0.9, 0, 0), new THREE.Vector3(0.9, 0, 0), new THREE.Vector3(0, -0.9, 0), new THREE.Vector3(0, 0.9, 0), new THREE.Vector3(0, 0, -0.9), new THREE.Vector3(0, 0, 0.9)]);
    this.lines = new THREE.LineSegments(geo, new THREE.LineBasicMaterial({ color: 0xffd23f, transparent: true, depthTest: false }));
    this.lines.renderOrder = 9;
    this.lines.visible = false;
    view.scene.add(this.lines);
  }

  /** the pivot cell to mark, or null to hide */
  set(cell: readonly number[] | null | undefined): void {
    const key = cell ? cell.join(',') : '';
    if (key === this.key) return;
    this.key = key;
    this.lines.visible = !!cell;
    if (cell) this.lines.position.set(cell[0] + 0.5, cell[1] + 0.5, cell[2] + 0.5);
    this.view.invalidate();
  }

  dispose(): void { this.lines.geometry.dispose(); (this.lines.material as THREE.Material).dispose(); this.view.scene.remove(this.lines); }
}
const SNAP_TITLE = 'Snap to objects: while dragging, line faces and centres up with other objects (hold Alt to turn it off for one drag)';
const HANDLES_TITLE = 'Modifier handles: small boxes in the view that drag the active modifier (click a modifier card in the stack to pick it). Key M';
const FALLBACK_AXES: ScreenAxes = [[20, 0], [0, -20], [-14, 14]];

export { MAIN_SEL };

/** What the Transform panel shows and edits for the selection (see PartGizmo.scaleInfo) */
export interface ScaleInfo {
  /** movable objects selected (several: only the typed rotate / scale about the shared pivot apply) */
  count: number;
  /** the scale the object's Stretch (or a linked object's instanceScale) holds, per its own axes; null for a multi-selection */
  factors: Factors | null;
  /** box size in blocks along the world axes (null while the build is pending or for a multi-selection; a group's is the unscaled box times its scale) */
  dims: [number, number, number] | null;
  /** the object can take per-axis factors (quarter turns or unturned); false: only uniform factors / locked proportions */
  perAxis: boolean;
  /** the stretch target (a linked object writes instanceScale) */
  linked: boolean;
  /** why a scale cannot be written now (a full modifier stack), or null */
  reason: string | null;
  /** a group (or linked group): its box does not show its own scale, so dimensions are estimated from the unscaled box */
  isGroup: boolean;
}

/** Which way the model's rotate_* values turn compared with the right-handed gizmo ring. */
const ROT_SIGN = [1, 1, 1] as const;
const ROT_KEYS = ['rotate_x', 'rotate_y', 'rotate_z'] as const;
const POS_KEYS = ['x', 'y', 'z'] as const;

export class PartGizmo {
  readonly bar = h('div', { class: 'tb-group', role: 'group', 'aria-label': 'Part gizmo', hidden: true });
  private gizmo: Gizmo;
  private overlay: SelectionOverlay;
  private guides: SnapGuides;
  private pivotMarker: PivotMarker;
  /** draggable boxes for the modifier that is active in the modifier stack (see ui/modGizmo.ts); hidden while any drag of this class runs */
  readonly modHandles: ModGizmo;
  private handlesBtn: HTMLButtonElement;
  /** snap to other objects while dragging (the toolbar toggle; Alt held turns it off for the moment) */
  private snapOn = loadSnap();
  private alt = false;
  private snapBtn: HTMLButtonElement;
  private selected = -1;
  /** the mode the gizmo shows right now */
  private shownMode: GizmoMode = 'move';
  private boxes: Box[] = [];
  /** box of each group (in `groups` order), same evaluation as `boxes` */
  private groupBoxes: Box[] = [];
  /** id of the selected group: the selection id is an index, so a removed or reordered group is followed by id */
  private selGroupId = '';
  /** the cell of the click that selected the group (a second click on it drills into the member part) */
  private groupCell: string | null = null;
  /** geometry signature the boxes were generated for ('' = none yet) */
  private boxesSig = '';
  /** revision of the frame the boxes came from (older frames never replace newer boxes) */
  private boxesRev = 0;
  /** geometry signature of the last mesh shown (its labels index the parts of that document) */
  private meshSig = '';
  /** geometry signature of the document as it is now */
  private liveSig = '';
  private fallbackTimer = 0;
  private overlayKey = '';
  private loader = new LatestWins(() => this.load());
  private active = false;
  /** true while the gizmo is hidden on purpose (solo main shape, nothing to move) */
  private noGizmo = false;
  /** the mode the user picked; the shown one differs when the selection cannot take it */
  private wanted: GizmoMode = 'move';
  private modeButtons = new Map<GizmoMode, HTMLButtonElement>();
  private modeTitles = new Map<GizmoMode, string>();
  private readout = h('div', { class: 'gizmo-readout', hidden: true, 'aria-hidden': 'true' });
  private pointer = { x: 0, y: 0 };
  /** the running gizmo drag: where it began, and which object it edits (sel + key) so it can never hit another one */
  private start: DragStart | null = null;
  /** the 3D multi-selection (Shift / Ctrl-click, or the outliner's set): every selected id, primary last; [] when at most one object is selected */
  private multi: number[] = [];
  private multiCb: ((ids: number[]) => void) | null = null;
  /** running Blender-style keyboard transform (G / R / S) */
  private modal: { st: ModalState; origin: [number, number]; screen: ScreenAxes } | null = null;
  /** closed-loop correction while the main shape is turned (see DriftTracker): the last move to re-apply with a new correction */
  private drift: { tracker: DriftTracker; s: DragStart; world: number[]; axes: number[]; hud: string; rounds: number } | null = null;
  /** closed-loop box check of a multi rotate / scale: the objects' target positions, and what to run again with a new correction */
  private fix: { s: DragStart; targets: Targets; redo: () => void; sig: string; rounds: number; pending: boolean } | null = null;
  /** a typed (panel) transform is running its async box checks */
  private typedBusy = false;
  /** called after every frame of boxes (the Transform panel shows the measured size) */
  onBoxes: (() => void) | null = null;
  /** the drag was dropped but the store session stays open until the final frame confirms the part landed where it was dropped */
  private settling = false;
  private settleTimer = 0;
  private flashTimer = 0;
  private swallowMenu = false;
  private disposed = false;
  private unsubStore: () => void;
  private unsubFrames: () => void;
  /** list operations, set by the app (the Parts panel owns them) */
  actions: { add(): void; duplicate(i: number): void; remove(i: number): void; duplicateMain(): void; removeMain(): void; toggleHidden(i: number): void; showAll(): void; instance?(i: number): void } | null = null;
  /** called when selection changes (card highlight) */
  onSelect: ((index: number) => void) | null = null;

  constructor(private view: VoxelView, private ctx: Ctx) {
    this.gizmo = new Gizmo(view);
    this.overlay = new SelectionOverlay(view);
    this.guides = new SnapGuides(view);
    this.pivotMarker = new PivotMarker(view);
    this.modHandles = new ModGizmo(view, ctx); // after the gizmo: its pointer handlers run second, so an arrow wins where they overlap
    document.body.append(this.readout);
    this.gizmo.onDrag = (d, phase) => this.drag(d, phase);
    const modes: [GizmoMode, string, string][] = [['move', 'Move', 'Drag the arrows (or a corner square for two axes) to move the selection. G with the pointer over the view: type or drag a move, X / Y / Z to constrain'], ['rotate', 'Rotate', 'Drag a ring to turn the selected part or group (15° steps, Shift = 5°); several selected objects turn together about the middle of their joint box. R with the pointer over the view: turn by keyboard'], ['scale', 'Scale', 'Drag the cube to scale all three axes, or a coloured handle to stretch one axis (Shift = the other two). Shapes with a size slider scale uniformly through Size; everything else (sculpt, text, schematic, groups, linked copies) through a Stretch. S with the pointer over the view: scale by keyboard, X / Y / Z for one axis (T just switches to this mode)']];
    for (const [m, label, title] of modes) {
      const b = h('button', { class: 'btn tb toggle', type: 'button', title, 'aria-pressed': String(m === 'move'), onClick: () => { if (!this.blocked(m)) this.setMode(m); } }, label);
      this.modeButtons.set(m, b);
      this.modeTitles.set(m, title);
      this.bar.append(b);
    }
    this.snapBtn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': String(this.snapOn), title: SNAP_TITLE, 'aria-label': 'Snap to objects', onClick: () => this.setSnap(!this.snapOn) }, 'Snap');
    this.bar.append(this.snapBtn);
    this.handlesBtn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': String(this.modHandles.enabled), title: HANDLES_TITLE, 'aria-label': 'Modifier handles', onClick: () => this.modHandles.setEnabled(!this.modHandles.enabled) }, 'Handles');
    this.modHandles.onChange = (on) => this.handlesBtn.setAttribute('aria-pressed', String(on));
    this.bar.append(this.handlesBtn);
    this.liveSig = geometrySignature(ctx.store.state.params);
    window.addEventListener('keydown', this.onTrack);
    window.addEventListener('keyup', this.onTrack);
    window.addEventListener('pointermove', this.onPointer);
    window.addEventListener('keydown', this.onKeyDown);
    // capture phase: a modal transform takes G R S, X Y Z, digits, Enter and Esc before the fly keys (S), the delete key (X), the view presets (1-7) and this class's own hotkeys see them
    window.addEventListener('keydown', this.onModalKey, true);
    window.addEventListener('pointerdown', this.onModalDown, true);
    window.addEventListener('contextmenu', this.onModalMenu, true);
    view.onPick = this.onPick;
    this.unsubStore = ctx.store.subscribe((kind) => this.onStore(kind));
    this.unsubFrames = ctx.client.addFrameListener(this.onFrame);
  }

  private onTrack = (e: KeyboardEvent | PointerEvent): void => { this.shift = e.shiftKey; this.alt = e.altKey; };
  private onPointer = (e: PointerEvent): void => { this.onTrack(e); this.pointer.x = e.clientX; this.pointer.y = e.clientY; this.moveReadout(); if (this.modal) this.updateModal(); };
  private onKeyDown = (e: KeyboardEvent): void => this.key(e);
  private onPick = (p: PickInfo | null, ev: PointerEvent): void => this.pick(p, ev);

  /** Removes every listener, subscription and scene object this gizmo added. Safe to call twice. */
  dispose(): void {
    if (this.disposed) return;
    this.disposed = true;
    this.modHandles.dispose(); // first: it wrapped the gizmo's render hook
    this.abortDrag(true);
    window.removeEventListener('keydown', this.onTrack);
    window.removeEventListener('keyup', this.onTrack);
    window.removeEventListener('pointermove', this.onPointer);
    window.removeEventListener('keydown', this.onKeyDown);
    window.removeEventListener('keydown', this.onModalKey, true);
    window.removeEventListener('pointerdown', this.onModalDown, true);
    window.removeEventListener('contextmenu', this.onModalMenu, true);
    if (this.flashTimer) clearTimeout(this.flashTimer);
    if (this.view.onPick === this.onPick) this.view.onPick = null;
    this.unsubStore();
    this.unsubFrames();
    if (this.fallbackTimer) clearTimeout(this.fallbackTimer);
    this.fallbackTimer = 0;
    this.gizmo.dispose();
    this.overlay.dispose();
    this.guides.dispose();
    this.pivotMarker.dispose();
    this.readout.remove();
    this.bar.remove();
  }

  /** Store change: a load, undo or redo (or an edit that swaps the dragged object) while a drag runs ends that drag first. */
  private onStore(kind: string): void {
    this.liveSig = geometrySignature(this.ctx.store.state.params);
    const s = this.start;
    if (s && (kind === 'load' || kind === 'history' || this.keyFor(s.ids) !== s.key)) this.abortDrag(false);
    else if (this.settling && (kind === 'load' || kind === 'history')) this.endSettle();
    this.refresh();
  }

  /**
   * Boxes arrive with the mesh, from the same evaluation. A frame made for a document that has since changed is not
   * applied (its indices may mean other parts now); during a drag the outline may follow a step behind, but picking stays off.
   */
  private onFrame = (f: GenFrame): void => {
    this.meshSig = f.sig;
    if (f.revision < this.boxesRev) return;
    if (f.sig !== this.liveSig && !this.start && !this.settling) return;
    this.boxes = f.boxes as Box[];
    this.groupBoxes = (f.groupBoxes ?? []) as Box[];
    this.boxesSig = f.sig;
    this.boxesRev = f.revision;
    if (this.fallbackTimer) { clearTimeout(this.fallbackTimer); this.fallbackTimer = 0; }
    if (!this.active) return;
    if (!this.gizmo.dragging) this.place();
    this.syncOverlay();
    this.resolveDrift(f.sig);
    this.resolveFix(f.sig);
    this.onBoxes?.();
  };

  /**
   * A frame for an update of the running (or just dropped) move arrived: where the dragged box really is, against where the move
   * meant it to be. A gap becomes a stored-offset correction and the move is applied again with it (a few rounds at most);
   * after the drop the session stays open until the last frame matches, so the final position is exact and the whole drag is one undo step.
   */
  private resolveDrift(sig: string): void {
    const d = this.drift;
    if (!d || !d.s.lo) return;
    const b = this.box();
    if (!b) return;
    const r = d.tracker.resolve(sig, b.lo, d.s.turn);
    if (!r) return;
    const again = r.changed && d.rounds < DRIFT_ROUNDS && (this.start === d.s || this.settling);
    if (again) { d.rounds++; this.applyMove(d.s, d.world, d.axes, d.hud, true); if (this.settling) this.hideReadout(); return; }
    if (this.settling && !d.tracker.pending) this.endSettle();
  }

  /**
   * Multi rotate / scale: the frame of the last write says where each object really is. The gap to where it should be becomes a
   * stored-offset correction and the gesture is applied again with it (a few rounds at most); after the drop the session stays open
   * until the last frame matches.
   */
  private resolveFix(sig: string): void {
    const x = this.fix;
    if (!x || !x.pending || x.sig !== sig) return;
    x.pending = false;
    const live = this.start === x.s || this.settling;
    const fixes = live ? boxCorrections(x.targets, (id) => this.boxOf(id), x.s.turn) : new Map<number, [number, number, number]>();
    if (fixes.size && x.rounds < DRIFT_ROUNDS) {
      addCorrections(x.s.corr, fixes);
      x.rounds++;
      x.redo();
      if (this.settling) this.hideReadout();
      return;
    }
    if (this.settling) this.endSettle();
  }

  private trackFix(s: DragStart, targets: Targets, redo: () => void, again: boolean): void {
    const prev = this.fix && this.fix.s === s ? this.fix : null;
    this.fix = { s, targets, redo, sig: geometrySignature(this.ctx.store.state.params), rounds: again ? prev?.rounds ?? 0 : 0, pending: true };
  }

  /** ends the settling wait: the store session closes (one undo step) */
  private endSettle(): void {
    if (!this.settling) return;
    this.settling = false;
    if (this.settleTimer) { clearTimeout(this.settleTimer); this.settleTimer = 0; }
    this.drift = null;
    this.fix = null;
    this.hideReadout();
    this.ctx.store.setDragging(false);
    this.refresh();
  }

  /** the boxes were made for the document as it is now (safe to pick or act on) */
  private valid(): boolean {
    const p = this.ctx.store.state.params;
    return boxesUsable(this.boxesSig, this.liveSig, this.boxes.length, p.parts.length, this.groupBoxes.length, p.groups?.length ?? 0);
  }

  /** boxes that can be drawn: same object count (a brief lag after an edit is fine for an outline, never for picking) */
  private drawable(): boolean {
    const p = this.ctx.store.state.params;
    return this.boxes.length === p.parts.length + 1 && this.groupBoxes.length === (p.groups?.length ?? 0);
  }

  /**
   * Ends the running gizmo drag. `restore`: put the project back to how it was before the drag (the caller is about to
   * change something else, or the drag is being thrown away). Not restoring is for when the project was replaced under the
   * drag (load, undo, redo): the old snapshot would be obsolete.
   */
  private abortDrag(restore: boolean): void {
    this.endSettle(); // a dropped move still waiting for its last frame is committed as it is
    this.drift = null;
    this.fix = null;
    this.guides.clear();
    const had = this.start !== null;
    this.start = null; // a later move or end finds nothing to apply to
    this.modal = null;
    if (this.gizmo.dragging) this.gizmo.cancel();
    this.hideReadout();
    if (!had) return;
    if (restore) this.ctx.store.cancelDrag(); else this.ctx.store.setDragging(false);
    this.refresh();
  }

  /** on in Shapes mode only */
  setActive(on: boolean): void {
    this.active = on;
    this.bar.hidden = !on;
    this.modHandles.setActive(on);
    if (!on) { this.abortDrag(true); this.gizmo.setCenter(null); this.overlay.set([]); this.overlayKey = ''; this.hideReadout(); } else this.refresh(true);
  }

  /** the user's wish; the shown mode falls back when the selection cannot take it */
  setMode(m: GizmoMode): void {
    this.wanted = m;
    this.syncModes();
  }

  get index(): number { return this.selected; }

  /** why `m` cannot be used on the current selection (null: it can) */
  private blocked(m: GizmoMode): string | null {
    const { params } = this.ctx.store.state;
    if (this.multi.length > 1) return multiModeBlockReason(m);
    if (isGroupSel(this.selected)) return groupModeBlockReason(m, params.groups?.[groupIndexOf(this.selected)]?.instanceOf !== undefined);
    const main = this.selected === MAIN_SEL;
    const shape = main ? params : params.parts[this.selected]?.shape ?? null;
    return modeBlockReason(m, shape, main, params.parts.length);
  }

  /** grey out the modes the selection cannot take (with the reason as tooltip) and show the best remaining one */
  private syncModes(): void {
    for (const [m, btn] of this.modeButtons) {
      const why = this.selected === -1 ? null : this.blocked(m);
      btn.classList.toggle('is-disabled', !!why);
      btn.setAttribute('aria-disabled', String(!!why));
      btn.title = why ?? this.modeTitles.get(m) ?? '';
    }
    const order: GizmoMode[] = [this.wanted, 'move', 'rotate', 'scale'];
    // a lone main shape cannot move: show no gizmo at all (not a giant rotate gimbal) until the user picks a mode or adds a part
    const bare = this.selected === MAIN_SEL && this.wanted === 'move' && !!this.blocked('move');
    const shown: GizmoMode | null = bare ? null : this.selected === -1 ? this.wanted : order.find((m) => !this.blocked(m)) ?? 'rotate';
    if (bare !== this.noGizmo) { this.noGizmo = bare; if (!this.gizmo.dragging) this.place(); }
    if (shown && shown !== this.shownMode) { this.shownMode = shown; if (!this.gizmo.dragging) this.place(); }
    if (shown) { this.gizmo.setMode(shown); this.gizmo.setLocked(this.selected !== -1 && !!this.blocked(shown)); }
    for (const [k, btn] of this.modeButtons) btn.setAttribute('aria-pressed', String(k === shown));
  }

  select(i: number, notify = true): void {
    const params = this.ctx.store.state.params;
    // a member of an instance group is a copy kept in step with the original: the group is the object ([ ] and Tab can land here)
    if (i >= 0 && isDerivedPart(params, i)) { const gi = groupOfPart(params, i); if (gi >= 0) i = groupSel(gi); }
    const n = params.parts.length;
    const next = i === MAIN_SEL || (i >= 0 && i < n) || (isGroupSel(i) && groupIndexOf(i) < (params.groups?.length ?? 0)) ? i : -1;
    const prevSel = this.selected;
    if (next !== this.selected) this.abortDrag(true); // a drag belongs to the object it started on
    if (!this.multi.includes(next)) this.multi = []; // picking something outside the set ends the multi-selection
    this.selected = next;
    this.selGroupId = isGroupSel(next) ? params.groups![groupIndexOf(next)].id : '';
    if (next !== prevSel || !isGroupSel(next)) this.groupCell = null;
    if (notify) this.onSelect?.(this.selected);
    if (!this.drawable()) this.refresh();
    this.syncModes();
    this.syncOverlay();
    this.place();
  }

  /**
   * After the model changed: keep the selection in range and the overlay in step. The boxes themselves come with the next
   * frame; only when no frame shows up (generation failed or never ran) a worker request fills them in.
   */
  refresh(force = false): void {
    if (!this.active || this.disposed) return;
    const params = this.ctx.store.state.params;
    if (this.multi.length) { const v = validMulti(params, this.multi); if (v.length !== this.multi.length) this.multi = v.length > 1 ? v : []; }
    if (this.selected >= params.parts.length) this.select(-1);
    else if (isGroupSel(this.selected)) {
      // follow the group by id: removing or moving another group shifts the index, removing this one deselects
      const at = (params.groups ?? []).findIndex((g) => g.id === this.selGroupId);
      if (at < 0) this.select(-1);
      else if (at !== groupIndexOf(this.selected)) this.select(groupSel(at));
    }
    this.syncModes();
    this.syncOverlay();
    if (!this.valid()) this.scheduleFallback(force ? 0 : 400);
  }

  private scheduleFallback(ms: number): void {
    if (this.fallbackTimer) return;
    this.fallbackTimer = window.setTimeout(() => {
      this.fallbackTimer = 0;
      // a frame is on its way (busy) or the user is mid-drag: it brings the boxes
      if (this.disposed || !this.active || this.valid() || this.ctx.client.busy || this.ctx.store.dragging) return;
      this.loader.request();
    }, ms);
  }

  /** Fallback only: ask the worker for the boxes of the current document and apply them if it did not change meanwhile. */
  private async load(): Promise<void> {
    const params = this.ctx.store.state.params;
    const sig = geometrySignature(params);
    try {
      const [b, gb] = await Promise.all([this.ctx.client.partBoxes(params), this.ctx.client.groupBoxes(params)]);
      if (this.disposed || geometrySignature(this.ctx.store.state.params) !== sig) return; // stale: the document moved on
      this.boxes = b;
      this.groupBoxes = gb;
      this.boxesSig = sig;
      if (!this.gizmo.dragging) this.place();
      this.syncOverlay();
    } catch { /* generator busy or failed: the next change tries again */ }
  }

  /** selection outline and cutter ghosts follow the boxes */
  private syncOverlay(): void {
    const items = this.active && this.drawable() ? overlayItemsMulti(this.ctx.store.state.params, this.boxes, this.multi.length > 1 ? this.multi : [this.selected], this.groupBoxes) : [];
    this.syncPivotMarker();
    this.syncModHandles();
    const key = JSON.stringify(items);
    if (key === this.overlayKey) return;
    this.overlayKey = key;
    this.overlay.set(items);
  }

  /** the modifier handles follow the single selected object; they hide while a gizmo drag, a modal transform or its settling wait runs */
  private syncModHandles(): void {
    const params = this.ctx.store.state.params;
    const busy = !!this.start || this.gizmo.dragging || !!this.modal || this.settling;
    const owner = this.active && !busy && this.multi.length <= 1 ? ownerOfSelection(params, this.selected, MAIN_SEL) : null;
    this.modHandles.setSuppressed(busy);
    this.modHandles.sync({ owner, box: owner && this.drawable() ? this.boxOf(this.selected) : null, valid: this.valid() });
  }

  /** box of the selection (the main shape's box comes last in the list) */
  private box(): Box {
    if (!this.drawable()) return null;
    // several objects: the gizmo sits in the middle of their joint box (the main shape does not move with them)
    if (this.multi.length > 1) return unionBox(movableIds(this.ctx.store.state.params, this.multi).map((id) => this.boxOf(id)));
    return this.boxOf(this.selected);
  }

  private boxOf(id: number): Box {
    if (isGroupSel(id)) return this.groupBoxes[groupIndexOf(id)] ?? null;
    return this.boxes[id === MAIN_SEL ? this.boxes.length - 1 : id] ?? null;
  }

  /** the pivot cell of several selected objects: the middle cell of their joint box (frozen while a rotate / scale runs) */
  private sharedPivot(): number[] | null {
    if (this.start?.ms) return [...this.start.ms.pivot];
    if (this.multi.length <= 1 || !this.drawable()) return null;
    const b = unionBox(movableIds(this.ctx.store.state.params, this.multi).map((id) => this.boxOf(id)));
    return b ? middleCell(b) : null;
  }

  /** the yellow cross: a selected group's rotation pivot, or the shared pivot of a multi-selection while rotate / scale is shown */
  private syncPivotMarker(): void {
    let cell: readonly number[] | null | undefined = null;
    if (this.active && this.drawable()) {
      if (this.multi.length > 1) cell = this.shownMode !== 'move' && !this.noGizmo ? this.sharedPivot() : null;
      else if (isGroupSel(this.selected)) cell = (this.groupBoxes[groupIndexOf(this.selected)] as Box & { pivot?: number[] })?.pivot;
    }
    this.pivotMarker.set(cell);
  }

  private place(): void {
    const b = this.box();
    this.syncPivotMarker();
    if (!this.active || !b || this.noGizmo) { this.gizmo.setCenter(null); return; }
    // rotating / scaling several objects: the gizmo sits at their shared pivot
    if (this.multi.length > 1 && this.shownMode !== 'move') { const pv = this.sharedPivot(); if (pv) { this.gizmo.setCenter([pv[0] + 0.5, pv[1] + 0.5, pv[2] + 0.5]); return; } }
    // turning a group: the rings sit at its pivot, the point it turns about
    const pivot = this.shownMode === 'rotate' && this.multi.length <= 1 && isGroupSel(this.selected) ? (b as Box & { pivot?: number[] }).pivot : undefined;
    if (pivot && pivot.length === 3) { this.gizmo.setCenter([pivot[0] + 0.5, pivot[1] + 0.5, pivot[2] + 0.5]); return; }
    this.gizmo.setCenter([(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2]);
  }

  private pick(p: PickInfo | null, ev: PointerEvent): void {
    if (!this.active) return;
    const live = this.valid();
    // a cutter ghost wins when nothing else is under the cursor, or when it is in front of a surface that lies inside it (the cut face)
    const ghost = live ? this.overlay.pickGhost(ev.clientX, ev.clientY) : null;
    // Shift / Ctrl / Cmd-click adds or removes the object under the cursor from the multi-selection
    const add = ev.shiftKey || ev.ctrlKey || ev.metaKey;
    if (ghost) {
      const gb = this.boxes[ghost.index];
      if (!p || (gb && ghost.distance < p.distance && inBox(gb, p.x, p.y, p.z))) { this.pickPart(ghost.index, `ghost${ghost.index}`, add); return; }
    }
    if (!p) { if (!add) this.pickPart(-1, '', false); return; }
    const cell = `${p.x},${p.y},${p.z}`;
    // boxes and mesh labels describe the document they were made for: while that is not the current one, picking is off
    if (p.label !== null) { if (this.meshSig === this.liveSig) this.pickPart(p.label >= 0 ? p.label : MAIN_SEL, cell, add); return; }
    if (!live) return;
    const part = this.partAt(p);
    // outside every part box but inside a group's box (a repeat / mirror copy of the group): the group
    const gi = part === -1 ? groupBoxAt(this.ctx.store.state.params, this.groupBoxes, p.x, p.y, p.z) : -1;
    if (gi >= 0) this.pickGroupBox(gi, add);
    else this.pickPart(part, cell, add);
  }

  private pickGroupBox(gi: number, add: boolean): void {
    if (add) { this.toggleId(groupSel(gi)); return; }
    const had = this.multi.length > 1;
    this.select(groupSel(gi));
    if (had) this.emitMulti();
  }

  /** the part (or MAIN_SEL, or -1 for nothing) whose box is the smallest one around the picked cell; needs valid boxes */
  private partAt(p: PickInfo): number {
    let best = -1, bestVol = Infinity;
    this.boxes.forEach((b, k) => {
      if (!b) return;
      const i = k === this.boxes.length - 1 ? MAIN_SEL : k;
      if (!inBox(b, p.x, p.y, p.z)) return;
      const vol = (b.hi[0] - b.lo[0] + 1) * (b.hi[1] - b.lo[1] + 1) * (b.hi[2] - b.lo[2] + 1);
      if (vol < bestVol) { best = i; bestVol = vol; }
    });
    return best;
  }

  /**
   * A click in the view landed on part `part` (or MAIN_SEL / -1). A part inside a group selects the whole group first;
   * a second click on the same cell while the group is selected selects the member part.
   */
  private pickPart(part: number, cell: string, add = false): void {
    if (add) { this.toggleMulti(part); return; }
    const had = this.multi.length > 1;
    if (part < 0) this.select(part);
    else {
      const r = resolveGroupPick(this.ctx.store.state.params, part, this.selected, cell, this.groupCell);
      this.select(r.sel);
      if (isGroupSel(r.sel)) this.groupCell = r.groupCell; // select() clears it; remember the cell that picked the group
    }
    if (had) this.emitMulti(); // the set collapsed to one object (or none): the outliner follows
  }

  // ------------------------------------------------------------------------------------------------ 3D multi-selection

  /** every selected object id, the primary last ([] when nothing is selected) */
  get selection(): number[] {
    if (this.multi.length > 1) return [...this.multi];
    return this.selected === -1 ? [] : [this.selected];
  }

  /**
   * Makes `ids` the selection (the outliner's set; the last id becomes the primary). Does not call onSelect or onMultiChange,
   * so wiring it both ways never echoes. Ids that point at nothing are dropped; fewer than two ids is a plain selection.
   */
  setMulti(ids: number[]): void {
    const v = validMulti(this.ctx.store.state.params, ids);
    this.multi = v.length > 1 ? v : [];
    this.select(v.length ? v[v.length - 1] : -1, false);
  }

  /** Called when a Shift / Ctrl-click in the viewport changes the set, with the whole set (primary last; [id] or [] once it collapses to one or none). onSelect fires first (for the primary), then this. */
  onMultiChange(cb: ((ids: number[]) => void) | null): void { this.multiCb = cb; }

  private emitMulti(): void { this.multiCb?.(this.selection); }

  private toggleMulti(part: number): void {
    const params = this.ctx.store.state.params;
    if (part < 0) return; // main shape (MAIN_SEL) and empty space never join a set
    const gi = groupOfPart(params, part);
    this.toggleId(gi >= 0 ? groupSel(gi) : part);
  }

  private toggleId(id: number): void {
    const base = this.multi.length > 1 ? this.multi : this.selected >= 0 || isGroupSel(this.selected) ? [this.selected] : [];
    const next = toggleInSet(base, id);
    this.multi = next.length > 1 ? next : [];
    this.select(next.length ? next[next.length - 1] : -1);
    this.emitMulti();
  }

  /** HUD text for a hovered cell inside a grouped part ('Wing > Part 2'); null when the cell is not in a group */
  hoverName(p: PickInfo): string | null {
    const params = this.ctx.store.state.params;
    if (!params.groups?.length || !this.active) return null;
    let part = -1;
    if (p.label !== null) { if (this.meshSig === this.liveSig) part = p.label; }
    else if (this.valid()) part = this.partAt(p);
    return part >= 0 ? groupHoverName(params, part) : null;
  }

  private moveReadout(): void {
    if (this.readout.hidden) return;
    this.readout.style.left = `${this.pointer.x + 18}px`;
    this.readout.style.top = `${this.pointer.y + 18}px`;
  }
  private showReadout(text: string): void {
    this.readout.textContent = text;
    this.readout.hidden = false;
    this.moveReadout();
  }
  private hideReadout(): void { this.readout.hidden = true; }

  private drag(d: GizmoDrag, phase: GizmoPhase): void {
    const { store } = this.ctx;
    if (phase === 'cancel') {
      this.hideReadout();
      this.guides.clear();
      this.drift = null;
      this.fix = null;
      if (this.start) { this.start = null; store.cancelDrag(); this.refresh(true); }
      this.syncModHandles();
      return;
    }
    if (phase === 'start') {
      this.endSettle(); // the previous drop was still waiting for its last frame: commit it before this drag opens its own session
      if (this.snapshot(d.mode)) store.setDragging(true);
      this.syncModHandles();
      return;
    }
    const s = this.start;
    if (!s) return;
    // the drag edits the objects it started on: if that is not what sits at their indices any more, it ends without touching anything
    if (this.keyFor(s.ids) !== s.key) { this.abortDrag(false); return; }
    if (d.mode === 'move') {
      const world = [0, 0, 0];
      if (d.plane && d.delta) for (let a = 0; a < 3; a++) world[a] = a === d.axis ? 0 : Math.round(d.delta[a]);
      else world[d.axis] = Math.round(d.value);
      const axes = d.plane ? [0, 1, 2].filter((a) => a !== d.axis) : [d.axis];
      this.applyMove(s, world, axes, this.snapWorld(s, world, axes));
    } else if (d.mode === 'rotate') {
      const step = this.shift ? 5 : 15;
      const deg = Math.round((d.value * ROT_SIGN[d.axis]) / step) * step;
      if (s.ms) this.applyMultiRotate(s, d.axis, deg); else this.applyRotate(s, d.axis, deg);
    } else {
      // the cube (or the group of axes without the dragged one while Shift is held) scales every axis, a handle only its own
      const rel = d.uniform === false ? relativeFactors(d.value, d.axis, this.shift) : relativeFactors(d.value, -1);
      this.applyScaleGesture(s, rel, '', true);
    }
    if (phase === 'end') this.finishGesture();
  }

  /** the drag key of every object in `ids` (null when one of them is gone): it changes when a delete, reorder or undo puts something else at an index */
  private keyFor(ids: readonly number[]): string | null {
    const { params } = this.ctx.store.state;
    const keys = ids.map((id) => dragTargetKey(params, id));
    return keys.some((k) => k === null) ? null : keys.join('|');
  }

  /** Records how the selection looks before a drag begins (null / false: nothing can be dragged, nothing is recorded). Several selected objects only move. */
  private snapshot(mode: GizmoMode): boolean {
    const { params } = this.ctx.store.state;
    const i = this.selected;
    const multi = this.multi.length > 1;
    const ids = multi ? movableIds(params, this.multi) : [i];
    if (!ids.length) return false;
    const grp = !multi && isGroupSel(i) ? params.groups?.[groupIndexOf(i)] : undefined;
    const part = !multi && i >= 0 ? params.parts[i] : undefined;
    const shape = multi || i === MAIN_SEL || grp ? params : part?.shape;
    const key = this.keyFor(ids);
    if (!shape || key === null || (!multi && isGroupSel(i) && !grp)) return false;
    if (this.blocked(mode)) return false; // cannot take this transform: change nothing, record nothing
    // several objects turn / scale about their shared pivot; one object scales through its Size, Stretch or instance scale
    let ms: MultiStart | null = null;
    let sc: ScaleStart | null = null;
    if (multi && mode !== 'move') {
      ms = this.valid() ? multiStart(params, this.multi, (id) => this.boxOf(id)) : null;
      if (!ms) { this.flash('Wait for the build to finish, then try again'); return false; }
    } else if (mode === 'scale') {
      sc = scaleStart(params, i);
      if (!sc) return false;
    }
    this.start = {
      pos: grp ? [grp.x, grp.y, grp.z] : part ? [part.x, part.y, part.z] : [0, 0, 0], size: shape.size, rot: ROT_KEYS.map((k) => shape.values[k] ?? 0),
      all: params.parts.map((q) => [q.x, q.y, q.z]), grp: (params.groups ?? []).map((g) => [g.x, g.y, g.z]), turn: mainTurn(params),
      grot: [grp?.rx ?? 0, grp?.ry ?? 0, grp?.rz ?? 0], sc, ms, corr: new Map(), last: '',
      sel: i, ids, key, count: params.parts.length, lo: null, box0: null, others: [],
    };
    this.snapSetup(this.start, mode, params);
    // a move of parts / groups while the main shape is turned: the build turns about its combined box, so follow where the box lands
    this.drift = null;
    const turn = this.start.turn;
    if (mode === 'move' && !isIdentityTurn(turn[0], turn[1], turn[2]) && !ids.includes(MAIN_SEL)) {
      const b = this.box();
      if (b) { this.start.lo = [...b.lo]; this.drift = { tracker: new DriftTracker(), s: this.start, world: [0, 0, 0], axes: [0], hud: '', rounds: 0 }; }
    }
    return true;
  }

  private finishGesture(): void {
    this.hideReadout();
    this.guides.clear();
    const d = this.drift;
    const s0 = this.start;
    this.start = null;
    this.modal = null;
    const fx = this.fix && s0 && this.fix.s === s0 && this.fix.pending ? this.fix : null;
    if (fx) {
      // multi rotate / scale: keep the session open until the frame of the last write says whether the objects landed (the loop corrects it if not)
      this.settling = true;
      fx.rounds = 0;
      this.settleTimer = window.setTimeout(() => { this.settleTimer = 0; this.endSettle(); }, 1500);
      this.refresh();
      return;
    }
    this.fix = null;
    if (d && d.tracker.pending && (d.world.some((v) => v !== 0) || d.tracker.corr.some((v) => v !== 0))) {
      // keep the session open until the frame of the last update says where the part really landed (the loop corrects it if not)
      this.settling = true;
      d.rounds = 0;
      this.settleTimer = window.setTimeout(() => { this.settleTimer = 0; this.endSettle(); }, 1500);
      this.refresh();
      return;
    }
    this.drift = null;
    this.ctx.store.setDragging(false);
    this.refresh();
  }

  private setSnap(on: boolean): void {
    this.snapOn = on;
    saveSnap(on);
    this.snapBtn.setAttribute('aria-pressed', String(on));
    if (!on) this.guides.clear();
  }

  /**
   * Boxes to snap a move to, taken when the drag begins. Not while the main shape is turned: the build turns about its combined
   * box, so every other object shifts as the dragged one moves, and a recorded box would be wrong a step later.
   */
  private snapSetup(s: DragStart, mode: GizmoMode, params: ShapeParams): void {
    if (mode !== 'move' || s.ids.includes(MAIN_SEL) || !isIdentityTurn(s.turn[0], s.turn[1], s.turn[2])) return;
    const b = this.box();
    if (!b) return;
    s.box0 = { lo: [...b.lo], hi: [...b.hi] };
    s.others = snapTargets(params, this.boxes, this.groupBoxes, s.ids);
  }

  /**
   * Snaps `world` (the raw move on `axes`, changed in place) to faces and centres of other objects. Returns the readout text
   * ('snapped: X face') and shows the guide frames; '' with no guides when snapping is off, Alt is held or nothing is near.
   * The snapped move is what applyMove records for the drift loop, so a turned main shape corrects toward it, not against it.
   */
  private snapWorld(s: DragStart, world: number[], axes: readonly number[]): string {
    if (!this.snapOn || this.alt || !s.box0) { this.guides.clear(); return ''; }
    const r = snapCandidates(shiftBox(s.box0, world), s.others, SNAP_THRESHOLD, axes);
    for (const a of axes) world[a] += r.delta[a];
    this.guides.set(r.guides);
    return snapReadout(r.guides);
  }

  /** the boxes of the current frame when they match the document (null while a build is pending): what the Align section reads */
  currentBoxes(): { boxes: Box[]; groupBoxes: Box[] } | null {
    return this.valid() ? { boxes: this.boxes, groupBoxes: this.groupBoxes } : null;
  }

  /**
   * Moves the dragged objects by `world` blocks (the gizmo's world axes, `axes` = the ones the user moves on, for the readout and
   * label). The change is converted into the stored offsets through the main shape's turn, so a part follows the cursor even when
   * the main shape is rotated. The main shape is the origin: moving it shifts every part the other way. Groups shift their members.
   */
  private applyMove(s: DragStart, world: number[], axes: number[], hud = '', fromDrift = false): void {
    const { store } = this.ctx;
    const d = this.drift && this.drift.s === s && s.lo ? this.drift : null;
    const stored = worldToStoredDelta(world, s.turn);
    if (d) for (let a = 0; a < 3; a++) stored[a] += d.tracker.corr[a];
    const text = moveReadout(world, axes, s.ids.length);
    this.showReadout(hud ? `${hud} · ${text}` : text);
    const multi = s.ids.length > 1;
    const id0 = s.ids[0];
    const planar = axes.length > 1;
    const base = multi ? 'multi' : id0 === MAIN_SEL ? 'main' : isGroupSel(id0) ? `group${groupIndexOf(id0)}` : `part${id0}`;
    const key = `${base}:gizmo:move${planar ? axes.map((a) => 'XYZ'[a]).join('') : axes[0]}`;
    let label: string | undefined;
    if (!multi && isGroupSel(id0) && !planar) label = `Move group ${groupShortName(store.state.params.groups?.[groupIndexOf(id0)] ?? {}, groupIndexOf(id0))} ${'XYZ'[axes[0]]}`;
    else if (multi || planar) label = moveLabel(store.state.params, s.ids, axes);
    store.update((p) => {
      for (const id of s.ids) {
        if (id === MAIN_SEL) p.params.parts.forEach((q, k) => { for (let a = 0; a < 3; a++) q[POS_KEYS[a]] = clamp((s.all[k]?.[a] ?? q[POS_KEYS[a]]) - stored[a], -512, 512); });
        else if (isGroupSel(id)) { const gi = groupIndexOf(id); const q = p.params.groups?.[gi]; if (q) for (let a = 0; a < 3; a++) q[POS_KEYS[a]] = clamp((s.grp[gi]?.[a] ?? q[POS_KEYS[a]]) + stored[a], -512, 512); }
        else { const q = p.params.parts[id]; if (q) for (let a = 0; a < 3; a++) q[POS_KEYS[a]] = clamp((s.all[id]?.[a] ?? q[POS_KEYS[a]]) + stored[a], -512, 512); }
      }
    }, label ? { key, label } : { key });
    if (d && s.lo) {
      d.world = world; d.axes = axes; d.hud = hud;
      if (!fromDrift) d.rounds = 0;
      d.tracker.record(geometrySignature(store.state.params), [s.lo[0] + world[0], s.lo[1] + world[1], s.lo[2] + world[2]]);
    }
  }

  private applyRotate(s: DragStart, axis: 0 | 1 | 2, degrees: number, hud = ''): void {
    const { store } = this.ctx;
    if (isGroupSel(s.sel)) {
      const gi = groupIndexOf(s.sel);
      const v = groupTurnValue(s.grot[axis], degrees);
      const text = dragReadout('rotate', axis, degrees, { total: v });
      this.showReadout(hud ? `${hud} · ${text}` : text);
      const name = groupShortName(store.state.params.groups?.[gi] ?? {}, gi);
      store.update((p) => { const g = p.params.groups?.[gi]; if (g) setGroupTurn(g, axis, v); }, { key: `group${gi}:gizmo:rotate${axis}`, label: `Rotate group ${name} ${'XYZ'[axis]}` });
      return;
    }
    const main = s.sel === MAIN_SEL;
    const k = ROT_KEYS[axis];
    let v = s.rot[axis] + degrees;
    v = ((((v + 180) % 360) + 360) % 360) - 180;
    const text = dragReadout('rotate', axis, degrees, { total: v });
    this.showReadout(hud ? `${hud} · ${text}` : text);
    store.update((p) => { const q = main ? p.params : p.params.parts[s.sel]?.shape; if (q) q.values[k] = v; }, { key: `${main ? 'main' : `part${s.sel}`}:gizmo:rotate${axis}` });
  }

  /** name used in undo labels: 'main shape', 'part 3', 'group Wing', 'N objects' */
  private labelName(s: DragStart): string {
    const { params } = this.ctx.store.state;
    if (s.ids.length > 1) return `${s.ids.length} objects`;
    const id = s.ids[0];
    if (id === MAIN_SEL) return 'main shape';
    if (isGroupSel(id)) return `group ${groupShortName(params.groups?.[groupIndexOf(id)] ?? {}, groupIndexOf(id))}`;
    return `part ${id + 1}`;
  }

  /**
   * One scale step from the recorded start. `rel`: the factor per WORLD axis against the start (1 = unchanged). A single object writes
   * its Size (uniform, shapes with a size slider) or its Stretch / instance scale (see ui/scaleLogic.ts); several objects scale about
   * their shared pivot (ui/multiTransform.ts). `snap`: mouse drags round to 0.05 steps, typed values stay exact.
   */
  private applyScaleGesture(s: DragStart, rel: Factors, hud = '', snap = true, again = false): void {
    const { store } = this.ctx;
    const show = (text: string): void => this.showReadout(hud ? `${hud} · ${text}` : text);
    if (s.ms) { this.applyMultiScale(s, rel, hud, snap, again); return; }
    const sc = s.sc;
    if (!sc) return;
    const local = worldToLocalFactors(rel, sc.frame);
    if (!local) { show('A turned object only scales uniformly: use the cube, or turn it by quarter steps'); return; }
    const viaSize = sc.sizeOk && isUniform(local);
    const why = scaleBlockedReason(sc, viaSize ? sc.v : composeFactors(sc.v, local, snap), viaSize);
    if (why) { show(why); return; }
    let res: ScaleResult | null = null;
    const base = s.sel === MAIN_SEL ? 'main' : isGroupSel(s.sel) ? `group${groupIndexOf(s.sel)}` : `part${s.sel}`;
    store.update((p) => { res = applyScale(p.params, sc, local, snap); }, { key: `${base}:gizmo:scale`, label: `Scale ${this.labelName(s)}` });
    if (res) show(scaleText(res));
  }

  private applyMultiRotate(s: DragStart, axis: 0 | 1 | 2, degrees: number, hud = '', again = false): void {
    const ms = s.ms;
    if (!ms) return;
    const sig = `r${axis}:${degrees}`;
    if (!again && sig !== s.last) s.corr.clear(); // corrections found for another angle do not carry over
    s.last = sig;
    let targets: Targets = new Map(), text = '';
    this.ctx.store.update((p) => { const r = rotateMulti(p.params, ms, axis, degrees, s.corr); targets = r.targets; text = r.text; }, { key: 'multi:gizmo:rotate', label: `Rotate ${this.labelName(s)} ${'XYZ'[axis]}` });
    this.showReadout(hud ? `${hud} · ${text}` : text);
    this.trackFix(s, targets, () => this.applyMultiRotate(s, axis, degrees, hud, true), again);
  }

  private applyMultiScale(s: DragStart, rel: Factors, hud = '', snap = true, again = false): void {
    const ms = s.ms;
    if (!ms) return;
    const why = multiScaleBlock(ms, rel);
    if (why) { this.showReadout(hud ? `${hud} · ${why}` : why); return; }
    const sig = `s${rel.join(',')}:${snap}`;
    if (!again && sig !== s.last) s.corr.clear();
    s.last = sig;
    let targets: Targets = new Map(), text = '';
    this.ctx.store.update((p) => { const r = scaleMulti(p.params, ms, rel, snap, s.corr); if (!('reason' in r)) { targets = r.targets; text = r.text; } }, { key: 'multi:gizmo:scale', label: `Scale ${this.labelName(s)}` });
    this.showReadout(hud ? `${hud} · ${text}` : text);
    this.trackFix(s, targets, () => this.applyMultiScale(s, rel, hud, snap, true), again);
  }

  // ------------------------------------------------------------------------------------------------ modal keyboard transforms

  /** the pointer is over the 3D view (G / R / S only start a modal transform there; elsewhere G / R keep switching the gizmo mode) */
  private overCanvas(): boolean {
    const r = this.view.canvas.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && this.pointer.x >= r.left && this.pointer.x <= r.right && this.pointer.y >= r.top && this.pointer.y <= r.bottom;
  }

  /** a short message at the cursor (why a key did nothing) */
  private flash(text: string): void {
    this.showReadout(text);
    if (this.flashTimer) clearTimeout(this.flashTimer);
    this.flashTimer = window.setTimeout(() => { this.flashTimer = 0; if (!this.start) this.hideReadout(); }, 1600);
  }

  /**
   * Capture-phase keys of the modal transform. Not running: plain G / R / S with the pointer over the viewport and something selected
   * start it (G and R also switch the gizmo mode, like before). Running: only the keys the modal uses are taken (G R S X Y Z, digits,
   * . , - Backspace Enter Esc: so S does not fly, X does not delete, digits do not change the view); other keys go on to their handlers.
   */
  /** the selection ids a running drag or modal transform moves (empty when none runs); the drag preview splits them off */
  get dragIds(): readonly number[] { return this.start?.ids ?? []; }

  private onModalKey = (e: KeyboardEvent): void => {
    if (this.disposed) return;
    const m = this.modal;
    if (m) {
      if (isModifierKey(e.key) || !modalOwnsKey(e.key, e.ctrlKey || e.metaKey || e.altKey)) return; // other keys (view presets' letters, F, ...) keep their usual job
      e.preventDefault();
      e.stopImmediatePropagation();
      const r = modalKey(m.st, e.key, e.shiftKey);
      if (!r) return;
      if (r.kind === 'commit') this.finishGesture();
      else if (r.kind === 'cancel') this.abortDrag(true);
      else { m.st = r.state; this.updateModal(); }
      return;
    }
    // the follow-the-mouse transform belongs to the Blender preset; Classic keeps G / R / T as plain tool switches (key())
    if (!this.active || this.view.navigation !== 'blender' || e.ctrlKey || e.metaKey || e.altKey || e.shiftKey || e.repeat) return;
    const mode: ModalMode | null = e.key === 'g' || e.key === 'G' ? 'move' : e.key === 'r' || e.key === 'R' ? 'rotate' : e.key === 's' || e.key === 'S' ? 'scale' : null;
    if (!mode || this.selected === -1 || this.start || this.gizmo.dragging || this.modHandles.dragging) return;
    if (!this.view.canvas.offsetParent || isTypingTarget(e.target) || !this.overCanvas()) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    this.beginModal(mode);
  };

  /** left click commits, right click cancels (Blender); the click is not passed on, so it neither picks nor opens a menu */
  private onModalDown = (e: PointerEvent): void => {
    if (!this.modal || (e.button !== 0 && e.button !== 2)) return;
    e.preventDefault();
    e.stopImmediatePropagation();
    if (e.button === 0) this.finishGesture(); else { this.swallowMenu = true; this.abortDrag(true); }
  };

  private onModalMenu = (e: Event): void => {
    if (!this.modal && !this.swallowMenu) return;
    this.swallowMenu = false;
    e.preventDefault();
  };

  private beginModal(mode: ModalMode): void {
    const why = this.blocked(mode);
    if (why) { this.flash(why); return; }
    this.abortDrag(true);
    this.setMode(mode);
    if (!this.snapshot(mode)) return;
    this.ctx.store.setDragging(true);
    this.syncModHandles();
    this.modal = { st: modalStart(mode), origin: [this.pointer.x, this.pointer.y], screen: this.gizmo.screenAxes() ?? FALLBACK_AXES };
    this.updateModal();
  }

  /** applies the modal transform for the current pointer and typed value, and writes the HUD line */
  private updateModal(): void {
    const m = this.modal, s = this.start;
    if (!m || !s) return;
    if (this.keyFor(s.ids) !== s.key) { this.abortDrag(false); return; }
    const mouse: [number, number] = [this.pointer.x - m.origin[0], this.pointer.y - m.origin[1]];
    const typed = typedValue(m.st.text);
    if (m.st.mode === 'move') {
      const r = modalMoveDelta(m.st, mouse, m.screen, typed);
      const hud = modalHud(m.st, r.axes);
      const snap = typed === null ? this.snapWorld(s, r.delta, r.axes) : (this.guides.clear(), '');
      this.applyMove(s, r.delta, r.axes, snap ? `${hud} · ${snap}` : hud);
    } else if (m.st.mode === 'rotate') {
      const r = modalRotate(m.st, mouse[0], typed, this.shift);
      if (s.ms) this.applyMultiRotate(s, r.axis, r.degrees, modalHud(m.st, [r.axis])); else this.applyRotate(s, r.axis, r.degrees, modalHud(m.st, [r.axis]));
    } else {
      const f = modalScale(mouse[0], typed, this.view.canvas.clientHeight);
      this.applyScaleGesture(s, modalScaleFactors(m.st, f), modalHud(m.st), typed === null);
    }
  }

  private shift = false;

  /** Hotkeys (only when no text field or button has focus; with the pointer over the viewport G / R / S start a modal transform instead, see onModalKey): G R T mode, Del/X delete, Ctrl+D duplicate, Insert add, Esc deselect, [ ] or Tab cycle, arrows and PgUp/PgDn nudge, F frame. */
  private key(e: KeyboardEvent): void {
    if (!this.active || !this.view.canvas.offsetParent || this.modHandles.dragging) return;
    if (isTypingTarget(e.target)) return;
    // Alt+D (Blender's linked duplicate): an instance of the selected part or group. Every other Alt chord is left alone.
    if (e.altKey && !e.ctrlKey && !e.metaKey && !e.shiftKey && !e.repeat && (e.key.toLowerCase() === 'd' || e.code === 'KeyD') && !this.modal) {
      const i = this.selected;
      if (i === -1 || !this.actions?.instance) return;
      e.preventDefault();
      this.abortDrag(true);
      this.actions.instance(i);
      this.setMode('move');
      return;
    }
    if (e.altKey) return;
    // Tab keeps its normal job (moving focus) on buttons and rows; it cycles objects only with the viewport or nothing focused
    const t = e.target as HTMLElement | null;
    const plain = !t || t === document.body || t === this.view.canvas;
    const n = this.ctx.store.state.params.parts.length;
    const i = this.selected;
    const k = e.key;
    const lower = k.toLowerCase();
    const done = (): void => { e.preventDefault(); };
    if (e.ctrlKey || e.metaKey) {
      if (lower === 'd' && i !== -1 && !isGroupSel(i)) { done(); this.abortDrag(true); this.duplicate(i); }
      return;
    }
    if (lower === 'm' && !e.shiftKey) { done(); this.modHandles.setEnabled(!this.modHandles.enabled); return; }
    if (k === 'Insert' || k === '+') { done(); this.abortDrag(true); this.actions?.add(); this.select(this.ctx.store.state.params.parts.length - 1); return; }
    if (lower === 'h') { done(); this.abortDrag(true); if (e.shiftKey) this.actions?.showAll(); else if (isGroupSel(i)) this.toggleGroupHidden(groupIndexOf(i)); else if (i !== -1) this.actions?.toggleHidden(i); return; }
    const mode = (m: GizmoMode): void => { done(); this.abortDrag(true); if (!this.blocked(m)) this.setMode(m); };
    if (lower === 'g' && !e.shiftKey) { mode('move'); return; }
    if (lower === 'r' && !e.shiftKey) { mode('rotate'); return; }
    if (lower === 't' && !e.shiftKey) { mode('scale'); return; }
    if (k === 'Escape') { if (i !== -1) { done(); this.select(-1); } return; }
    if (k === '[' || k === ']' || (k === 'Tab' && plain)) {
      done();
      this.abortDrag(true);
      // order: main, part 1 .. n
      const dir = k === '[' || (k === 'Tab' && e.shiftKey) ? -1 : 1;
      const at = i === MAIN_SEL || isGroupSel(i) ? 0 : i + 1;
      const next = i === -1 ? (dir > 0 ? 0 : n) : (at + dir + n + 1) % (n + 1);
      this.select(next === 0 ? MAIN_SEL : next - 1);
      return;
    }
    if (i === -1) return;
    if (isGroupSel(i) && (k === 'Delete' || k === 'Backspace' || lower === 'x')) return; // groups are removed from the outliner
    const removing = k === 'Delete' || k === 'Backspace' || lower === 'x';
    if (removing) this.abortDrag(true); // delete changes what the indices mean: end the drag on the old state first
    if (i === MAIN_SEL && (k === 'Delete' || k === 'Backspace' || lower === 'x')) { done(); this.actions?.removeMain(); return; }
    if (i !== MAIN_SEL && (k === 'Delete' || k === 'Backspace' || lower === 'x')) { done(); this.actions?.remove(i); return; } // the panel removes the whole selection and reselects
    const step = e.shiftKey ? 5 : 1;
    const nudge = (axis: 0 | 1 | 2, d: number): void => {
      done();
      this.abortDrag(true);
      const set = this.multi.length > 1 ? movableIds(this.ctx.store.state.params, this.multi) : null;
      this.ctx.store.update((p) => {
        // the nudge is in the gizmo's world axes, like a drag: through the main shape's turn into the stored offsets
        const st = worldToStoredDelta([axis === 0 ? d * step : 0, axis === 1 ? d * step : 0, axis === 2 ? d * step : 0], mainTurn(p.params));
        if (set) {
          for (const id of set) { const q = isGroupSel(id) ? p.params.groups?.[groupIndexOf(id)] : p.params.parts[id]; if (q) for (let a = 0; a < 3; a++) q[POS_KEYS[a]] = clamp(q[POS_KEYS[a]] + st[a], -512, 512); }
        } else if (isGroupSel(i)) { const q = p.params.groups?.[groupIndexOf(i)]; if (q) for (let a = 0; a < 3; a++) q[POS_KEYS[a]] = clamp(q[POS_KEYS[a]] + st[a], -512, 512); }
        else if (i === MAIN_SEL) for (const q of p.params.parts) for (let a = 0; a < 3; a++) q[POS_KEYS[a]] = clamp(q[POS_KEYS[a]] - st[a], -512, 512);
        else { const q = p.params.parts[i]; if (q) for (let a = 0; a < 3; a++) q[POS_KEYS[a]] = clamp(q[POS_KEYS[a]] + st[a], -512, 512); }
      }, set ? { key: `multi:nudge${axis}`, label: moveLabel(this.ctx.store.state.params, set, [axis]) } : isGroupSel(i) ? { key: `group${groupIndexOf(i)}:nudge${axis}`, label: `Nudge group ${groupLabel(this.ctx.store.state.params.groups?.[groupIndexOf(i)] ?? {}, groupIndexOf(i))}` } : { key: `${i === MAIN_SEL ? 'main' : `part${i}`}:nudge${axis}` });
    };
    if (k === 'ArrowLeft') nudge(0, -1);
    else if (k === 'ArrowRight') nudge(0, 1);
    else if (k === 'ArrowUp') nudge(2, -1);
    else if (k === 'ArrowDown') nudge(2, 1);
    else if (k === 'PageUp') nudge(1, 1);
    else if (k === 'PageDown') nudge(1, -1);
  }

  private toggleGroupHidden(gi: number): void {
    this.ctx.store.update((p) => { const g = p.params.groups?.[gi]; if (g) { if (g.hidden) delete g.hidden; else g.hidden = true; } }, { label: 'Hide / show group' });
  }

  private duplicate(i: number): void {
    // the panel duplicates the whole selection and selects the copies
    if (i === MAIN_SEL) this.actions?.duplicateMain(); else this.actions?.duplicate(i);
    this.setMode('move');
  }

  // ------------------------------------------------------------------------------------------------ typed transforms (Transform panel)

  /** the selection a typed transform edits: the movable objects, or [] */
  private typedIds(): number[] {
    const { params } = this.ctx.store.state;
    if (this.multi.length > 1) return movableIds(params, this.multi);
    return this.selected === -1 ? [] : [this.selected];
  }

  /** Scale readout for the panel (null: nothing selected). */
  scaleInfo(): ScaleInfo | null {
    const { params } = this.ctx.store.state;
    const ids = this.typedIds();
    if (!ids.length) return null;
    if (ids.length > 1) return { count: ids.length, factors: null, dims: null, perAxis: true, linked: false, reason: null, isGroup: false };
    const id = ids[0];
    const sc = scaleStart(params, id);
    if (!sc) return null;
    const b = this.drawable() ? this.boxOf(id) : null;
    const isGroup = isGroupSel(id);
    const fc = sc.v;
    const perm = axisPermutation(sc.frame);
    // a group's box ignores the group's own scale: its size is the unscaled box times the factors (exact at quarter turns)
    const dims = b ? (isGroup ? (boxDims(b).map((d, k) => Math.max(1, Math.round(d * fc[perm ? perm.perm.indexOf(k) : k]))) as [number, number, number]) : boxDims(b)) : null;
    return { count: 1, factors: [...fc] as Factors, dims, perAxis: !!perm, linked: sc.target === 'instance', reason: sc.room ? null : scaleBlockedReason(sc, [2, 2, 2], false), isGroup };
  }

  /** the panel is editing: stops a running gesture first */
  private beginTyped(): boolean {
    if (this.typedBusy || this.disposed) return false;
    this.abortDrag(true);
    return true;
  }

  /**
   * Sets the selected object's own scale to exactly `factors` (per its own axes, written to its Stretch / a linked object's instance
   * scale, never to Size). One undo step. Returns why it could not, or null.
   */
  setScale(factors: Factors, label = 'Set scale'): string | null {
    if (!this.beginTyped()) return 'Busy';
    const { store } = this.ctx;
    const ids = this.typedIds();
    if (ids.length !== 1) return 'Select one object';
    const sc = scaleStart(store.state.params, ids[0]);
    if (!sc) return 'Nothing to scale';
    const want = factors.map((v) => Math.min(4, Math.max(0.1, v))) as Factors;
    const rel = [0, 1, 2].map((a) => want[a] / sc.v[a]) as Factors;
    const forced: ScaleStart = { ...sc, sizeOk: false }; // the panel's factors are the Stretch: they never go to Size
    const why = scaleBlockedReason(forced, want, false);
    if (why) return why;
    if (isNeutral(rel)) return null;
    store.update((p) => { applyScale(p.params, forced, rel, false); }, { key: `scale:${ids[0]}`, label });
    return null;
  }

  /** Removes the selected objects' own Stretch / instance scale (their size stays). One undo step. */
  resetScale(): boolean {
    if (!this.beginTyped()) return false;
    const ids = this.typedIds();
    if (!ids.length) return false;
    const { store } = this.ctx;
    if (!ids.some((id) => !isNeutral(currentFactors(store.state.params, id)))) return false;
    store.update((p) => { for (const id of ids) clearScale(p.params, id); }, { label: ids.length > 1 ? `Reset scale of ${ids.length} objects` : 'Reset scale' });
    return true;
  }

  /** fresh boxes of `params` from the worker (the draft the typed transform is trying) */
  private async measure(params: ShapeParams): Promise<{ boxes: Box[]; groups: Box[] }> {
    const [boxes, groups] = await Promise.all([this.ctx.client.partBoxes(params), this.ctx.client.groupBoxes(params)]);
    return { boxes: boxes as Box[], groups: groups as Box[] };
  }

  /**
   * Resizes the selected object to `target` blocks along WORLD axis `axis` (exact size): measures its box, sets its Stretch from the
   * ratio, measures again and nudges (a rounded box can be a block off) until it matches or the rounds run out. `lock`: the other
   * axes keep their ratio. One undo step. Resolves to a message when it stops short (or null when it landed exactly).
   */
  async setDimension(axis: 0 | 1 | 2, target: number, lock: boolean): Promise<string | null> {
    if (!this.beginTyped()) return 'Busy';
    const { store } = this.ctx;
    const ids = this.typedIds();
    if (ids.length !== 1) return 'Select one object';
    const id = ids[0];
    const params0 = store.state.params;
    const sc0 = scaleStart(params0, id);
    if (!sc0) return 'Nothing to scale';
    const perm = axisPermutation(sc0.frame);
    if (!perm && !lock) return 'A turned object can only be resized with Lock proportions on';
    const localAxis = perm ? perm.perm.indexOf(axis) as 0 | 1 | 2 : axis;
    this.typedBusy = true;
    store.beginTransaction(lock ? 'Set size (locked)' : `Set size ${'XYZ'[axis]}`);
    let msg: string | null = null;
    try {
      for (let round = 0; round < 5; round++) {
        const params = store.state.params;
        const sc = scaleStart(params, id);
        if (!sc) { msg = 'Nothing to scale'; break; }
        const fr: ScaleStart = { ...sc, sizeOk: false };
        const m = await this.measure(params);
        if (geometrySignature(store.state.params) !== geometrySignature(params)) { msg = 'The shape changed meanwhile'; break; }
        const b = boxOfId(m.boxes, m.groups, id);
        if (!b) { msg = 'No box to measure yet'; break; }
        let dims = boxDims(b);
        // a group's box ignores the group's own mods: its size is the unscaled box times the factors
        if (isGroupSel(id)) dims = [0, 1, 2].map((a) => Math.max(1, Math.round(dims[a] * sc.v[perm ? perm.perm.indexOf(a) : a]))) as [number, number, number];
        if (dims[axis] === Math.round(target)) break;
        const ld = perm ? worldToLocalDims(dims, sc.frame)! : dims;
        const next = dimsFactor(sc.v, ld, localAxis, target, lock);
        const rel = [0, 1, 2].map((a) => next[a] / sc.v[a]) as Factors;
        const why = scaleBlockedReason(fr, next, false);
        if (why) { msg = why; break; }
        if (isNeutral(rel)) { msg = `Closest size is ${dims[axis]}`; break; }
        store.update((p) => { applyScale(p.params, fr, rel, false); }, { key: `dims:${id}` });
        if (isGroupSel(id)) break; // analytic: nothing to re-measure
      }
    } finally {
      this.typedBusy = false;
      store.commitTransaction();
    }
    return msg;
  }

  /**
   * Turns the selected objects about world axis `axis` by `degrees` around their shared pivot (the middle of their joint box). The box
   * check runs on the worker until the objects sit where they should (a few rounds), then everything lands as ONE undo step.
   */
  async rotateSelection(axis: 0 | 1 | 2, degrees: number): Promise<string | null> {
    return this.typedMulti(`Rotate ${'XYZ'[axis]} ${degrees}°`, (d, ms, corr) => rotateMulti(d, ms, axis, degrees, corr));
  }

  /** Scales the selected objects by the world factors `rel` about their shared pivot; same one-step loop as rotateSelection. */
  async scaleSelection(rel: Factors): Promise<string | null> {
    return this.typedMulti('Scale selection', (d, ms, corr) => {
      const r = scaleMulti(d, ms, rel, false, corr);
      if ('reason' in r) throw new Error(r.reason);
      return r;
    });
  }

  private async typedMulti(label: string, write: (draft: ShapeParams, ms: MultiStart, corr: Map<number, [number, number, number]>) => { targets: Targets }): Promise<string | null> {
    if (!this.beginTyped()) return 'Busy';
    const { store } = this.ctx;
    const ids = this.typedIds();
    if (!ids.length) return 'Select one or more objects';
    const params = store.state.params;
    const sig = geometrySignature(params);
    this.typedBusy = true;
    try {
      const first = await this.measure(params);
      if (geometrySignature(store.state.params) !== sig) return 'The shape changed meanwhile';
      const ms = multiStart(params, ids, (id) => boxOfId(first.boxes, first.groups, id));
      if (!ms) return 'Wait for the build to finish, then try again';
      const corr = new Map<number, [number, number, number]>();
      const turn = mainTurn(params);
      for (let round = 0; round <= DRIFT_ROUNDS; round++) {
        const draft = structuredClone(params);
        const r = write(draft, ms, corr);
        const m = await this.measure(draft);
        const fix = boxCorrections(r.targets, (id) => boxOfId(m.boxes, m.groups, id), turn);
        if (!fix.size) break;
        addCorrections(corr, fix);
      }
      if (geometrySignature(store.state.params) !== sig) return 'The shape changed meanwhile';
      store.update((p) => { write(p.params, ms, corr); }, { label });
      return null;
    } catch (e) {
      return e instanceof Error ? e.message : 'Cannot transform';
    } finally {
      this.typedBusy = false;
    }
  }

  /** The shared pivot of the selection as a cell (null for a single object or while the build is pending). */
  pivotCell(): number[] | null { return this.sharedPivot(); }

  /** Centre of the selection's box in view coordinates (null when nothing with a box is selected; the main shape counts). */
  selectionCenter(): [number, number, number] | null {
    const b = this.box();
    if (!b) return null;
    return [(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2];
  }

  /** True when a part is selected, so F can frame it instead of fitting everything. */
  frame(): boolean {
    const b = this.box();
    if (!b) return false;
    const c: [number, number, number] = [(b.lo[0] + b.hi[0] + 1) / 2, (b.lo[1] + b.hi[1] + 1) / 2, (b.lo[2] + b.hi[2] + 1) / 2];
    const r = Math.max(b.hi[0] - b.lo[0] + 1, b.hi[1] - b.lo[1] + 1, b.hi[2] - b.lo[2] + 1, 4) * 0.9;
    const cam = this.view.camera, ctl = this.view.controls;
    const dir = cam.position.clone().sub(ctl.target).normalize();
    ctl.target.set(c[0], c[1], c[2]);
    cam.position.set(c[0], c[1], c[2]).addScaledVector(dir, r * 2.4);
    ctl.update();
    this.view.invalidate();
    return true;
  }
}
