// Modifier handles in the 3D view (Blender / 3ds Max style): small boxes you drag to edit the parameters of the modifier that is
// active in the stack (ui/modStack.ts). Which boxes a modifier has, where they sit and what a drag writes is pure logic in
// ui/modGizmoLogic.ts; this class draws them, picks them and runs the drag. PartGizmo hosts it: it tells it which object is
// selected (and its box) and hides the handles while its own drag, a modal transform or sculpt editing runs.

import * as THREE from 'three';
import type { VoxelView } from '../render/index';
import { MOD_DEFS } from '../gen/mods';
import type { Modifier } from '../gen/types';
import type { Ctx } from './ctx';
import { h } from './dom';
import {
  activeMod, applyHandleDrag, boxCenter, depthAxisOf, dirToWorld, frameFromBox, handleReadout, handlesFor, localToWorld, modsOf, ownerKey, ownerRotation, resolveActive,
  sameOwner, setModAt, type BoxLike, type ModHandle, type ModOwner,
} from './modGizmoLogic';
import type { StatusBar } from './statusbar';
import { TouchTracker, secondFingerCancels } from './touchMode';

const KEY = 'shapewright.modHandles';
export function loadModHandles(): boolean { try { return localStorage.getItem(KEY) !== '0'; } catch { return true; } }
function saveModHandles(on: boolean): void { try { localStorage.setItem(KEY, on ? '1' : '0'); } catch { /* storage blocked: the choice lasts this session */ } }

/** pastel axis colours, not the saturated ones of the move / rotate / scale gizmo: a handle is a box with a white outline, the gizmo is arrows and rings */
const COLORS = [0xffa07a, 0x9be37d, 0x7fb2ff, 0xffe066];
const HOVER = [0xffd0bd, 0xc9f5b8, 0xbad4ff, 0xfff3b0];
/** edge length of a handle as a fraction of the view height */
const SIZE_FRACTION = 0.022;
const GRAB_SCALE = 1.9;

/** what PartGizmo tells the handles about the selection */
export interface ModTarget {
  /** the selected object's stack owner (null: nothing, or several objects, are selected) */
  owner: ModOwner | null;
  /** the selected object's box in world cells (inclusive), null while there is none */
  box: BoxLike | null;
  /** the box belongs to the document as it is now (otherwise the handles stay as they are until it does) */
  valid: boolean;
}

interface Entry {
  handle: ModHandle;
  /** where the box sits now (world, changes while it is dragged) */
  world: THREE.Vector3;
  start: THREE.Vector3;
  from: THREE.Vector3;
  dir: THREE.Vector3;
  mesh: THREE.Mesh;
  grab: THREE.Mesh;
  tether: THREE.Line;
}

interface DragState {
  entry: Entry;
  owner: ModOwner;
  index: number;
  /** the modifier as it was when the drag began: every move is measured from it */
  startMod: Modifier;
  /** parameter along the handle's line at the grab point */
  s0: number;
  pointerId: number;
}

export class ModGizmo {
  /** the app sets this to show mouse / key hints while a handle is dragged */
  statusBar: StatusBar | null = null;
  /** called when the viewport toggle changes */
  onChange: ((on: boolean) => void) | null = null;

  private root = new THREE.Group();
  private entries: Entry[] = [];
  private raycaster = new THREE.Raycaster();
  private layoutKey = '';
  private last: ModTarget = { owner: null, box: null, valid: false };
  private on = loadModHandles();
  private shapesMode = false;
  private suppressed = false;
  private hover: Entry | null = null;
  private drag: DragState | null = null;
  private touches = new TouchTracker();
  private swallowMenu = false;
  private ownsCursor = false;
  private readout = h('div', { class: 'gizmo-readout', hidden: true, 'aria-hidden': 'true' });
  private popHints: (() => void) | null = null;
  private disposed = false;
  private unsubStore: () => void;
  private unsubActive: () => void;
  private prevBeforeRender: (() => void) | null;
  private wrappedBeforeRender: () => void;

  constructor(private view: VoxelView, private ctx: Ctx) {
    this.root.renderOrder = 1001;
    this.root.visible = false;
    view.scene.add(this.root);
    document.body.append(this.readout);
    window.addEventListener('pointerdown', this.onDown, true);
    window.addEventListener('pointermove', this.onMove);
    window.addEventListener('pointerup', this.onUp);
    window.addEventListener('pointercancel', this.onUp);
    window.addEventListener('keydown', this.onKey, true);
    window.addEventListener('contextmenu', this.onMenu, true);
    view.canvas.addEventListener('pointerleave', this.clearHover);
    const prev = view.beforeRender;
    this.prevBeforeRender = prev;
    this.wrappedBeforeRender = () => { prev?.(); this.fit(); };
    view.beforeRender = this.wrappedBeforeRender;
    this.unsubStore = ctx.store.subscribe((kind) => { if (this.drag && (kind === 'load' || kind === 'history')) this.abort(false); });
    this.unsubActive = activeMod.subscribe(() => this.sync(this.last));
  }

  // ------------------------------------------------------------------------------------------------ switches

  /** the viewport toggle ("Modifier handles", key M) */
  get enabled(): boolean { return this.on; }

  setEnabled(on: boolean): void {
    if (on === this.on) return;
    this.on = on;
    saveModHandles(on);
    if (!on) this.abort(true);
    this.sync(this.last);
    this.onChange?.(on);
  }

  /** on in Shapes mode only (sculpt editing and the other modes turn the part gizmo, and with it these handles, off) */
  setActive(on: boolean): void {
    this.shapesMode = on;
    if (!on) this.abort(true);
    this.sync(this.last);
  }

  /** another drag (the part gizmo, a modal transform) is running: hide the handles meanwhile */
  setSuppressed(on: boolean): void {
    if (on === this.suppressed) return;
    this.suppressed = on;
    if (on) this.abort(true);
    this.sync(this.last);
  }

  get dragging(): boolean { return this.drag !== null; }

  /** how many handle boxes are showing (for tests and hints) */
  get count(): number { return this.root.visible ? this.entries.length : 0; }

  /** Abort a running handle drag and put the project back (Esc, or another tool starting). */
  cancel(): void { this.abort(true); }

  // ------------------------------------------------------------------------------------------------ layout

  /** The selection or the boxes changed: show, move or hide the handles. Never throws (the viewport must keep working). */
  sync(t: ModTarget): void {
    this.last = t;
    if (this.disposed) return;
    try { this.layout(t); } catch (err) { console.warn('modifier handles:', err); this.clear(); }
  }

  private layout(t: ModTarget): void {
    if (this.drag) return; // the dragged box follows the pointer; the layout is rebuilt after the drop
    const params = this.ctx.store.state.params;
    const a = this.on && this.shapesMode && !this.suppressed && t.owner && t.box ? resolveActive(params, activeMod.get()) : null;
    if (!a || !t.owner || !t.box || !a.mod.on || !sameOwner(a.owner, t.owner)) { this.clear(); return; }
    const id = `${ownerKey(a.owner)}|${a.index}|${a.mod.kind}`;
    if (!t.valid) { if (!this.layoutKey.startsWith(`${id}|`)) this.clear(); return; } // boxes of an older document: keep what is shown
    const rot = ownerRotation(params, a.owner);
    const frame = frameFromBox(t.box, rot, depthAxisOf(params, a.owner));
    const center = boxCenter(t.box);
    const key = `${id}|${JSON.stringify(a.mod.v)}|${center.join(',')}|${frame.half.map((x) => x.toFixed(3)).join(',')}|${frame.depthAxis}|${rot ? rot.map((x) => x.toFixed(4)).join(',') : ''}`;
    if (key === this.layoutKey) return;
    this.clear();
    this.layoutKey = key;
    const handles = handlesFor(a.mod, frame);
    for (const hd of handles) this.entries.push(this.make(hd, center, rot));
    this.root.visible = this.entries.length > 0;
    this.fit();
    this.view.invalidate();
  }

  private make(hd: ModHandle, center: [number, number, number], rot: readonly number[] | null): Entry {
    const at = localToWorld(center, rot, hd.pos);
    const from = localToWorld(center, rot, hd.from);
    const dirW = dirToWorld(rot, hd.dir);
    const mat = new THREE.MeshBasicMaterial({ color: COLORS[hd.colorAxis], depthTest: false, depthWrite: false, transparent: true, opacity: 0.95 });
    const mesh = new THREE.Mesh(new THREE.BoxGeometry(1, 1, 1), mat);
    mesh.renderOrder = 1002;
    const edges = new THREE.LineSegments(new THREE.EdgesGeometry(mesh.geometry), new THREE.LineBasicMaterial({ color: 0xffffff, depthTest: false, transparent: true, opacity: 0.95 }));
    edges.renderOrder = 1003;
    mesh.add(edges);
    const grab = new THREE.Mesh(new THREE.BoxGeometry(1, 1, 1), new THREE.MeshBasicMaterial({ visible: false }));
    const geo = new THREE.BufferGeometry().setFromPoints([new THREE.Vector3(...from), new THREE.Vector3(...at)]);
    const tether = new THREE.Line(geo, new THREE.LineBasicMaterial({ color: COLORS[hd.colorAxis], depthTest: false, transparent: true, opacity: 0.7 }));
    tether.renderOrder = 1000;
    tether.frustumCulled = false;
    const entry: Entry = { handle: hd, world: new THREE.Vector3(...at), start: new THREE.Vector3(...at), from: new THREE.Vector3(...from), dir: new THREE.Vector3(...dirW).normalize(), mesh, grab, tether };
    grab.userData.entry = entry;
    mesh.position.copy(entry.world);
    grab.position.copy(entry.world);
    this.root.add(tether, mesh, grab);
    return entry;
  }

  private clear(): void {
    this.layoutKey = '';
    this.setHover(null);
    for (const e of this.entries) this.disposeEntry(e);
    this.entries = [];
    this.root.visible = false;
    this.view.invalidate();
  }

  private disposeEntry(e: Entry): void {
    this.root.remove(e.mesh, e.grab, e.tether);
    e.mesh.traverse((o) => {
      const m = o as THREE.Mesh;
      m.geometry?.dispose();
      (m.material as THREE.Material | undefined)?.dispose();
    });
    e.grab.geometry.dispose();
    (e.grab.material as THREE.Material).dispose();
    e.tether.geometry.dispose();
    (e.tether.material as THREE.Material).dispose();
  }

  /** constant on-screen size, every frame (like the part gizmo) */
  private fit(): void {
    if (!this.root.visible) return;
    const cam = this.view.camera;
    const k = 2 * Math.tan(THREE.MathUtils.degToRad(cam.fov) / 2) * SIZE_FRACTION;
    for (const e of this.entries) {
      const s = Math.max(cam.position.distanceTo(e.world) * k, 0.01);
      e.mesh.scale.setScalar(s);
      e.grab.scale.setScalar(s * GRAB_SCALE);
      e.mesh.updateMatrixWorld(true);
      e.grab.updateMatrixWorld(true);
    }
  }

  // ------------------------------------------------------------------------------------------------ picking and dragging

  private ray(e: PointerEvent): THREE.Ray {
    const r = this.view.canvas.getBoundingClientRect();
    const ndc = new THREE.Vector2(((e.clientX - r.left) / Math.max(1, r.width)) * 2 - 1, -(((e.clientY - r.top) / Math.max(1, r.height)) * 2 - 1));
    this.raycaster.setFromCamera(ndc, this.view.camera);
    return this.raycaster.ray;
  }

  private hit(e: PointerEvent): Entry | null {
    if (!this.root.visible || this.entries.length === 0) return null;
    this.ray(e);
    this.fit();
    const hits = this.raycaster.intersectObjects(this.entries.map((x) => x.grab), false);
    return (hits[0]?.object.userData.entry as Entry | undefined) ?? null;
  }

  /** parameter along the line through `origin` with unit direction `dir` that is closest to the mouse ray (null: the view looks along the line) */
  private along(ray: THREE.Ray, origin: THREE.Vector3, dir: THREE.Vector3): number | null {
    const v = ray.direction;
    const w0 = origin.clone().sub(ray.origin);
    const b = dir.dot(v), d = dir.dot(w0), e = v.dot(w0);
    const den = 1 - b * b;
    if (den < 1e-4) return null;
    return (b * e - d) / den;
  }

  private onDown = (e: PointerEvent): void => {
    if (this.disposed) return;
    if (secondFingerCancels(this.touches.down(e))) { if (this.drag) this.abort(true); return; }
    if (this.drag && e.button === 2) { e.stopImmediatePropagation(); e.preventDefault(); this.swallowMenu = true; this.abort(true); return; }
    if (this.drag || e.button !== 0 || e.target !== this.view.canvas) return;
    const entry = this.hit(e);
    if (!entry) return;
    const a = resolveActive(this.ctx.store.state.params, activeMod.get());
    if (!a || a.mod.kind !== entry.handle.kind || !a.mod.on) return;
    const s0 = this.along(this.ray(e), entry.world, entry.dir);
    if (s0 === null) return;
    e.stopImmediatePropagation();
    e.preventDefault();
    this.drag = { entry, owner: a.owner, index: a.index, startMod: { kind: a.mod.kind, on: a.mod.on, v: { ...a.mod.v } }, s0, pointerId: e.pointerId };
    entry.start.copy(entry.world);
    for (const x of this.entries) { x.mesh.visible = x === entry; x.tether.visible = x === entry; }
    this.view.controls.enabled = false;
    try { this.view.canvas.setPointerCapture(e.pointerId); } catch { /* synthetic events */ }
    this.ctx.store.setDragging(true);
    this.popHints = this.statusBar?.pushTool([{ keys: 'Drag', text: `${entry.handle.label}: change` }, { keys: 'Shift', text: 'fine' }, { keys: 'Esc', text: 'cancel' }]) ?? null;
    this.showReadout(e, handleReadout(entry.handle, this.drag.startMod));
    this.view.invalidate();
  };

  private onMove = (e: PointerEvent): void => {
    if (this.disposed) return;
    const d = this.drag;
    if (d) {
      const s = this.along(this.ray(e), d.entry.start, d.entry.dir);
      if (s !== null) this.apply(d, s - d.s0, e);
      return;
    }
    if (e.target !== this.view.canvas || e.buttons !== 0) return;
    this.setHover(this.hit(e));
  };

  /** writes the modifier for a drag of `delta` blocks along the handle (one live store update, inside the drag's single undo step) */
  private apply(d: DragState, delta: number, e: PointerEvent): void {
    const { store } = this.ctx;
    const cur = modsOf(store.state.params, d.owner)?.[d.index];
    if (!cur || cur.kind !== d.startMod.kind) { this.abort(false); return; } // something else sits there now (delete, reorder, undo)
    const next = applyHandleDrag(d.startMod, d.entry.handle, delta, { fine: e.shiftKey });
    const kind = d.startMod.kind;
    store.update((p) => { setModAt(p.params, d.owner, d.index, next); }, { key: `modgz:${ownerKey(d.owner)}:${d.index}:${d.entry.handle.id}`, label: `${MOD_DEFS[kind]?.label ?? 'Modifier'} handle` });
    // the box follows the pointer (a snapped value may differ a little; the layout is rebuilt from the real box after the drop)
    const en = d.entry;
    en.world.copy(en.start).addScaledVector(en.dir, delta);
    en.mesh.position.copy(en.world);
    en.grab.position.copy(en.world);
    const pos = en.tether.geometry.getAttribute('position') as THREE.BufferAttribute;
    pos.setXYZ(1, en.world.x, en.world.y, en.world.z);
    pos.needsUpdate = true;
    this.fit();
    this.showReadout(e, handleReadout(en.handle, next));
    this.view.invalidate();
  }

  private onUp = (e: PointerEvent): void => {
    this.touches.up(e);
    const d = this.drag;
    if (!d) return;
    if (e.pointerId !== d.pointerId && e.pointerType === 'touch') return; // another finger lifting is not the end of this drag
    if (e.button === 2) return; // the right-click that cancels is handled on press
    this.finish('commit');
  };

  private onKey = (e: KeyboardEvent): void => {
    if (e.key !== 'Escape' || !this.drag) return;
    e.stopImmediatePropagation();
    e.preventDefault();
    this.abort(true);
  };

  private onMenu = (e: Event): void => {
    if (!this.swallowMenu && !this.drag) return;
    this.swallowMenu = false;
    e.preventDefault();
  };

  /** Ends the drag (see the three ways below). */
  private finish(how: 'commit' | 'cancel' | 'close'): void {
    const d = this.drag;
    if (!d) return;
    this.drag = null;
    this.view.controls.enabled = true;
    try { this.view.canvas.releasePointerCapture(d.pointerId); } catch { /* not captured */ }
    this.popHints?.();
    this.popHints = null;
    this.readout.hidden = true;
    // commit / close: the session ends as one undo step (close: the project was replaced under the drag, keep what is there); cancel: back to before the drag
    if (this.ctx.store.dragging) { if (how === 'cancel') this.ctx.store.cancelDrag(); else this.ctx.store.setDragging(false); }
    this.clear(); // the real box comes with the next frame; the layout is rebuilt from it
    this.sync(this.last);
  }

  /** `restore`: put the project back (Esc, another tool starting); not: the project was replaced under the drag (load, undo, a stale target) */
  private abort(restore: boolean): void {
    if (!this.drag) return;
    this.finish(restore ? 'cancel' : 'close');
  }

  // ------------------------------------------------------------------------------------------------ hover and readout

  private setHover(en: Entry | null): void {
    if (en === this.hover) return;
    if (this.hover) (this.hover.mesh.material as THREE.MeshBasicMaterial).color.setHex(COLORS[this.hover.handle.colorAxis]);
    this.hover = en;
    if (en) (en.mesh.material as THREE.MeshBasicMaterial).color.setHex(HOVER[en.handle.colorAxis]);
    if (en) { this.view.canvas.style.cursor = 'grab'; this.ownsCursor = true; }
    else if (this.ownsCursor) { this.view.canvas.style.cursor = ''; this.ownsCursor = false; }
    this.view.invalidate();
  }

  private clearHover = (): void => this.setHover(null);

  private showReadout(e: PointerEvent, text: string): void {
    this.readout.textContent = text;
    this.readout.hidden = false;
    this.readout.style.left = `${e.clientX + 18}px`;
    this.readout.style.top = `${e.clientY + 18}px`;
  }

  dispose(): void {
    if (this.disposed) return;
    this.abort(true);
    this.disposed = true;
    this.clear();
    if (this.view.beforeRender === this.wrappedBeforeRender) this.view.beforeRender = this.prevBeforeRender;
    window.removeEventListener('pointerdown', this.onDown, true);
    window.removeEventListener('pointermove', this.onMove);
    window.removeEventListener('pointerup', this.onUp);
    window.removeEventListener('pointercancel', this.onUp);
    window.removeEventListener('keydown', this.onKey, true);
    window.removeEventListener('contextmenu', this.onMenu, true);
    this.view.canvas.removeEventListener('pointerleave', this.clearHover);
    this.unsubStore();
    this.unsubActive();
    this.view.scene.remove(this.root);
    this.readout.remove();
  }
}
