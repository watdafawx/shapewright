// Sculpt edit mode: Blender-style face editing of a selected SCULPT object in the 3D view. Click faces to select them
// (Shift adds, Alt picks the connected flat region, A all), then extrude (E, drag or type), inset (I), push / pull
// (arrows, PgUp / PgDn, + -), bevel (B), loop cut (K) or paint single cells (F fill, X erase). Esc steps back out.
// The edits themselves are the pure functions of gen/sculpt.ts; this file maps the view to the sculpt's own cells.

import * as THREE from 'three';
import type { Grid } from '../gen/grid';
import { allFaces, bevel, brush, dirOf, DIRS, exposedOnly, extrude, faceKey, faceKeys, inset, isExposed, knifeBand, knifeCut, knifeLoop, knifeSliceCut, loopCut, mirrorEdit, selectRegion, shiftFaces, type Faces } from '../gen/sculpt';
import { SCULPT, SCULPT_MAX, decodeSculpt, encodeSculpt } from '../gen/sculptCode';
import type { ShapeParams } from '../gen/types';
import type { PickInfo, VoxelView } from '../render/index';
import type { Ctx } from './ctx';
import { clamp, h, toast } from './dom';
import { MAIN_SEL, type PartGizmo } from './partGizmo';

type Tool = 'select' | 'fill' | 'erase' | 'knife';
const NONE: Faces = new Int32Array(0);
const AXES = ['X', 'Y', 'Z'] as const;

export class SculptEditor {
  readonly bar = h('div', { class: 'tb-group sculpt-bar', role: 'group', 'aria-label': 'Sculpt tools', hidden: true });
  private active = false;
  private editing = false;
  private sel = -1;
  private tool: Tool = 'select';
  private faces: Faces = NONE;
  private axis = 1;
  private hover: PickInfo | null = null;
  private cache = { code: '', grid: null as Grid | null };
  private seq = 0;
  private drag: { base: Grid; faces: Faces; x: number; y: number; dir: [number, number]; n: number; typed: string; key: string } | null = null;
  private overlay: THREE.Mesh;
  private hoverQuad: THREE.Mesh;

  private editBtn = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': 'false', title: 'Edit the sculpt face by face (Esc leaves)' }, 'Sculpt');
  private tools = h('span', { class: 'sculpt-tools', hidden: true });
  private toolBtns = new Map<Tool, HTMLButtonElement>();
  private axisBtns: HTMLButtonElement[] = [];
  private amount = h('input', { class: 'input num tb-num', type: 'number', min: 1, max: 32, step: 1, value: '1', title: 'Amount for inset, bevel and push / pull', 'aria-label': 'Sculpt amount' });
  private status = h('span', { class: 'muted small sculpt-status' });

  constructor(private view: VoxelView, private ctx: Ctx, private gizmo: PartGizmo) {
    this.editBtn.addEventListener('click', () => this.setEditing(!this.editing));
    const tb = (label: string, title: string, fn: () => void): HTMLButtonElement => h('button', { class: 'btn tb', type: 'button', title, onClick: fn }, label);
    for (const [t, label, title] of [['select', 'Faces', 'Select faces: click, or drag a box (Shift adds), Alt-click picks the flat region, Ctrl-click the loop around the whole part at that distance from the edge (click an edge block for the rim), A all. Right mouse orbits, middle pans'], ['fill', 'Fill', 'Fill brush: click a face to add a block (F)'], ['erase', 'Erase', 'Erase brush: click to remove a block (X)'], ['knife', 'Knife', 'Knife (N): hover a face. On a face across the chosen axis (X/Y/Z buttons) the line is the contour round the whole part, at the same distance from its edge. On any other face (e.g. a wall with Y chosen) it is the band round the part at that level, and a click cuts the part through there. The amount box sets the cut width']] as [Tool, string, string][]) {
      const b = h('button', { class: 'btn tb toggle', type: 'button', title, 'aria-pressed': String(t === 'select'), onClick: () => this.setTool(t) }, label);
      this.toolBtns.set(t, b);
      this.tools.append(b);
    }
    const axisGroup = h('span', { class: 'sculpt-axis', title: 'Loop cut axis' }, AXES.map((a, i) => {
      const b = h('button', { class: 'btn tb toggle sq', type: 'button', 'aria-pressed': String(i === this.axis), title: `Loop cut across ${a}`, onClick: () => this.setAxis(i) }, a);
      this.axisBtns.push(b);
      return b;
    }));
    this.tools.append(
      tb('Extrude', 'Extrude the selected faces (E): move the mouse or type a distance, click / Enter to apply, Esc cancels. Negative carves.', () => this.startExtrude()),
      tb('Inset', 'Inset (I): shrink the selection by the amount and cut the ring one block deep', () => this.inset()),
      tb('Bevel', 'Bevel (B): chamfer the rim of the selection by the amount', () => this.bevel()),
      tb('Cut', 'Loop cut (K): duplicate the slice under the cursor across the chosen axis', () => this.loopCut()),
      h('span', { class: 'sculpt-axis', title: 'Mirror: every edit also happens on the opposite side of the sculpt\'s centre' }, AXES.map((a, i) => {
        const b = h('button', { class: 'btn tb toggle', type: 'button', 'aria-pressed': 'false', title: `Mirror edits across the ${a} centre plane`, onClick: () => this.toggleMirror(i) }, `Mirror ${a}`);
        this.mirrorBtns.push(b);
        const n = h('input', { class: 'input num tb-num', type: 'number', step: 0.5, hidden: true, title: `Mirror ${a} plane position (blocks, in the sculpt's own coordinates)`, 'aria-label': `Mirror ${a} plane position` });
        n.addEventListener('input', () => { if (Number.isFinite(n.valueAsNumber)) { this.planes[i] = Math.round(n.valueAsNumber * 2) - 1; this.syncMirror(); } });
        this.mirrorInputs.push(n);
        const m = new THREE.Mesh(new THREE.PlaneGeometry(1, 1), new THREE.MeshBasicMaterial({ color: 0x5aa0ff, transparent: true, opacity: 0.18, side: THREE.DoubleSide, depthWrite: false }));
        m.visible = false; m.renderOrder = 800; m.frustumCulled = false; view.scene.add(m);
        this.mirrorPlanes.push(m);
        return h('span', null, b, n);
      })),
      axisGroup, this.amount, this.status);
    this.bar.append(this.editBtn, this.tools);

    this.overlay = new THREE.Mesh(new THREE.BufferGeometry(), new THREE.MeshBasicMaterial({ color: 0xff9a1f, transparent: true, opacity: 0.55, side: THREE.DoubleSide, depthWrite: false, polygonOffset: true, polygonOffsetFactor: -2, polygonOffsetUnits: -2 }));
    this.hoverQuad = new THREE.Mesh(new THREE.BufferGeometry(), new THREE.MeshBasicMaterial({ color: 0xffffff, transparent: true, opacity: 0.35, side: THREE.DoubleSide, depthWrite: false, polygonOffset: true, polygonOffsetFactor: -2, polygonOffsetUnits: -2 }));
    for (const m of [this.overlay, this.hoverQuad]) { m.renderOrder = 900; m.visible = false; m.frustumCulled = false; view.scene.add(m); }

    // runs before the part gizmo's handlers, which it replaces while editing
    const prevPick = view.onPick;
    view.onPick = (p, ev) => { if (this.editing) this.pick(p, ev); else prevPick?.(p, ev); };
    const prevHover = view.onHover;
    view.onHover = (p) => { prevHover?.(p); if (this.editing) this.setHover(p); };
    window.addEventListener('keydown', (e) => this.key(e), true);
    window.addEventListener('pointermove', (e) => { this.dragMove(e); this.boxMove(e); });
    window.addEventListener('pointerup', (e) => this.boxEnd(e));
    window.addEventListener('pointerdown', (e) => this.boxStart(e));
    window.addEventListener('pointerdown', (e) => this.dragDown(e), true);
    ctx.store.subscribe(() => this.refresh());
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

  /** where the sculpt's own cells land in the view, or why they cannot be mapped */
  private offset(): [number, number, number] | string {
    const p = this.ctx.store.state.params;
    const turned = (s: ShapeParams): boolean => ['rotate_x', 'rotate_y', 'rotate_z'].some((k) => (s.values[k] ?? 0) % 360 !== 0);
    if (turned(p)) return 'Sculpt editing needs the main shape unturned (rotate 0).';
    if (['anchor', 'anchor_x', 'anchor_y', 'anchor_z'].some((k) => Math.round(p.values[k] ?? 0) !== 0)) return 'Sculpt editing needs the main shape\'s anchor at Base center with no offset.';
    if (p.sizing === 'PATH') return 'Sculpt editing does not work with Path sizing.';
    if (this.sel === MAIN_SEL) return [0, 0, 0];
    const part = p.parts[this.sel];
    if (!part) return 'Nothing selected.';
    if (turned(part.shape)) return 'Sculpt editing needs this part unturned (rotate 0).';
    return [part.x, part.y, part.z];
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
    const n = this.faces.length / 4;
    this.status.textContent = this.editing ? (this.drag ? `Extrude ${this.drag.typed || this.drag.n}` : `${n.toLocaleString()} face${n === 1 ? '' : 's'}`) : '';
  }

  private setEditing(on: boolean): void {
    if (on === this.editing) return;
    if (on) {
      if (!this.active || !this.isSculpt()) return;
      const off = this.offset();
      if (typeof off === 'string') { toast(off, 'info'); return; }
    } else {
      this.cancelDrag();
      this.clearMirror();
    }
    this.editing = on;
    // left button selects (drag = box), right button orbits, middle pans
    const mb = this.view.controls.mouseButtons as { LEFT: number; MIDDLE: number; RIGHT: number };
    if (on) { mb.LEFT = -1; mb.MIDDLE = THREE.MOUSE.PAN; mb.RIGHT = THREE.MOUSE.ROTATE; }
    else { mb.LEFT = THREE.MOUSE.ROTATE; mb.MIDDLE = THREE.MOUSE.DOLLY; mb.RIGHT = THREE.MOUSE.PAN; this.boxCancel(); }
    this.faces = NONE;
    this.selAt.clear();
    this.tool = 'select';
    for (const [t, b] of this.toolBtns) b.setAttribute('aria-pressed', String(t === 'select'));
    this.gizmo.setActive(this.active && !on);
    if (on) this.gizmo.select(this.sel, false);
    this.setHover(null);
    this.draw();
    this.sync();
  }

  private setTool(t: Tool): void {
    this.tool = t;
    for (const [k, b] of this.toolBtns) b.setAttribute('aria-pressed', String(k === t));
    this.view.canvas.style.cursor = t === 'select' ? '' : 'crosshair';
  }

  private setAxis(a: number): void {
    this.axis = a;
    this.axisBtns.forEach((b, i) => b.setAttribute('aria-pressed', String(i === a)));
  }

  private amountValue(): number { return clamp(Math.round(Number(this.amount.value) || 1), 1, 32); }

  /** after any change (undo too): drop faces that no longer exist, leave if the object stopped being a sculpt */
  private refresh(): void {
    if (!this.editing) { this.sync(); return; }
    if (!this.isSculpt() || typeof this.offset() === 'string') { this.setEditing(false); this.sync(); return; }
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

  private toggleMirror(a: number): void {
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
    this.mirrorBtns.forEach((m, i) => m.setAttribute('aria-pressed', String(this.planes[i] !== null)));
    this.mirrorInputs.forEach((n, i) => {
      const s = this.planes[i];
      n.hidden = s === null;
      if (s !== null && document.activeElement !== n) n.value = String((s + 1) / 2);
    });
    const b = this.grid()?.tight(), off = this.offset();
    this.mirrorPlanes.forEach((m, a) => {
      const s = this.planes[a];
      m.visible = this.editing && s !== null && !!b && typeof off !== 'string';
      if (!m.visible || s === null || !b || typeof off === 'string') return;
      const [u, v] = [(a + 1) % 3, (a + 2) % 3];
      const size = [b.hi[u] - b.lo[u] + 3, b.hi[v] - b.lo[v] + 3];
      if (a === 2) m.scale.set(size[0], size[1], 1); else m.scale.set(size[1], size[0], 1);
      m.position.set(0, 0, 0);
      const pos = [0, 0, 0];
      pos[a] = (s + 1) / 2 + off[a];
      pos[u] = (b.lo[u] + b.hi[u] + 1) / 2 + off[u];
      pos[v] = (b.lo[v] + b.hi[v] + 1) / 2 + off[v];
      m.position.set(pos[0], pos[1], pos[2]);
      // the plane's normal is the mirror axis
      m.rotation.set(a === 1 ? -Math.PI / 2 : 0, a === 0 ? Math.PI / 2 : 0, 0);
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
    const off = this.offset(), g = this.grid();
    if (typeof off === 'string' || !g) return null;
    const label = this.sel === MAIN_SEL ? -1 : this.sel;
    if (p.label !== null && p.label !== label) return null;
    const x = p.x - off[0], y = p.y - off[1], z = p.z - off[2], d = dirOf(p.nx, p.ny, p.nz);
    if (d < 0 || g.get(x, y, z) === 0) return null;
    return [x, y, z, d];
  }

  private pick(p: PickInfo | null, ev: PointerEvent): void {
    if (this.drag) return;
    const f = this.local(p);
    const g = this.grid();
    if (!g) return;
    if (this.tool === 'knife') {
      if (!f) return;
      const out = this.knifeAcross(f[3]) ? knifeCut(g, knifeLoop(g, f[0], f[1], f[2], f[3], this.amountValue())) : knifeSliceCut(g, f[0], f[1], f[2], this.axis, this.amountValue());
      if (!out) { toast('That would remove the whole sculpt.', 'info'); return; }
      this.commit(out, exposedOnly(out, this.faces), `knife${++this.seq}`);
      return;
    }
    if (this.tool !== 'select') {
      if (!f) return;
      const out = brush(g, f[0], f[1], f[2], f[3], this.tool === 'fill');
      if (!out) { this.tooBig(); return; }
      if (out.isEmpty()) { toast('That is the last block of the sculpt.', 'info'); return; }
      this.commit(out, exposedOnly(out, this.faces), `brush${++this.seq}`);
      return;
    }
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
    el.style.cssText = 'position:fixed;pointer-events:none;border:1px solid #ff9a1f;background:rgba(255,154,31,.15);z-index:50;display:none';
    document.body.append(el);
    this.box = { x: e.clientX, y: e.clientY, moved: false, el };
  }

  private boxMove(e: PointerEvent): void {
    const b = this.box;
    if (!b) return;
    if (!b.moved && Math.hypot(e.clientX - b.x, e.clientY - b.y) < 5) return;
    b.moved = true;
    const x = Math.min(b.x, e.clientX), y = Math.min(b.y, e.clientY);
    b.el.style.cssText += `;display:block;left:${x}px;top:${y}px;width:${Math.abs(e.clientX - b.x)}px;height:${Math.abs(e.clientY - b.y)}px`;
  }

  private boxCancel(): void { this.box?.el.remove(); this.box = null; }

  private boxEnd(e: PointerEvent): void {
    const b = this.box;
    if (!b) return;
    this.boxCancel();
    if (!b.moved) return; // a plain click goes through pick()
    const g = this.grid(), off = this.offset();
    if (!g || typeof off === 'string') return;
    const r = this.view.canvas.getBoundingClientRect();
    const x0 = Math.min(b.x, e.clientX), x1 = Math.max(b.x, e.clientX), y0 = Math.min(b.y, e.clientY), y1 = Math.max(b.y, e.clientY);
    const cam = this.view.camera;
    cam.updateMatrixWorld();
    const p = new THREE.Vector3(), eye = cam.position;
    const out: number[] = [];
    const all = allFaces(g);
    for (let i = 0; i < all.length; i += 4) {
      const [dx, dy, dz] = DIRS[all[i + 3]];
      // face centre in world space
      const cx = all[i] + off[0] + 0.5 + dx * 0.5, cy = all[i + 1] + off[1] + 0.5 + dy * 0.5, cz = all[i + 2] + off[2] + 0.5 + dz * 0.5;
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
        const gx = Math.floor(cx + vx * t - off[0]), gy = Math.floor(cy + vy * t - off[1]), gz = Math.floor(cz + vz * t - off[2]);
        if (g.get(gx, gy, gz) !== 0) hidden = true;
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
  private knifeAcross(d: number): boolean { return d >> 1 === this.axis; }

  private knifeLine(g: Grid, f: [number, number, number, number], width = this.amountValue()): Faces {
    return this.knifeAcross(f[3]) ? knifeLoop(g, f[0], f[1], f[2], f[3], width) : knifeBand(g, f[0], f[1], f[2], this.axis);
  }

  private setHover(p: PickInfo | null): void {
    this.hover = p;
    const f = this.editing ? this.local(p) : null;
    const off = this.offset();
    if (!f || typeof off === 'string') { if (this.hoverQuad.visible) { this.hoverQuad.visible = false; this.view.invalidate(); } return; }
    const g = this.grid();
    const shown = this.tool === 'knife' && g ? this.knifeLine(g, f) : Int32Array.of(f[0], f[1], f[2], f[3]);
    this.fill(this.hoverQuad, shown, off);
    this.view.invalidate();
  }

  // ---------------------------------------------------------------------------------------------- overlay

  /** the selection each sculpt state had (by its cell code), so undo and redo restore it */
  private selAt = new Map<string, Faces>();

  private draw(): void {
    const code = this.target()?.sculpt;
    if (this.editing && code) {
      this.selAt.delete(code);
      this.selAt.set(code, this.faces);
      if (this.selAt.size > 300) this.selAt.delete(this.selAt.keys().next().value as string);
    }
    if (this.mirrorPlanes.length && this.planes.some((p) => p !== null)) this.syncMirror();
    const off = this.offset();
    if (!this.editing || !this.faces.length || typeof off === 'string') { this.overlay.visible = false; this.view.invalidate(); return; }
    this.fill(this.overlay, this.faces, off);
    this.view.invalidate();
  }

  /** one quad per face, just outside the block */
  private fill(mesh: THREE.Mesh, faces: Faces, off: [number, number, number]): void {
    const n = faces.length / 4;
    const pos = new Float32Array(n * 18);
    const e = 0.01;
    let o = 0;
    const c = [0, 0, 0];
    for (let i = 0; i < faces.length; i += 4) {
      const d = faces[i + 3], a = d >> 1, ua = (a + 1) % 3, va = (a + 2) % 3;
      c[0] = faces[i] + off[0]; c[1] = faces[i + 1] + off[1]; c[2] = faces[i + 2] + off[2];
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

  private inset(): void {
    const g = this.need();
    if (!g) return;
    const r = inset(g, this.faces, this.amountValue(), 1);
    if (!r) { this.tooBig(); return; }
    if (!r.faces.length) toast('The selection is too small for that inset.', 'info');
    if (r.grid.isEmpty()) return;
    this.commit(r.grid, r.faces, `inset${++this.seq}`);
  }

  private bevel(): void {
    const g = this.need();
    if (!g) return;
    const r = bevel(g, this.faces, this.amountValue());
    if (!r) { this.tooBig(); return; }
    if (r.grid.isEmpty()) return;
    this.commit(r.grid, r.faces, `bevel${++this.seq}`);
  }

  private loopCut(): void {
    const g = this.grid();
    const f = this.local(this.hover);
    if (!g) return;
    if (!f) { toast('Hover the sculpt where the cut should go, then press K.', 'info'); return; }
    const out = loopCut(g, this.axis, f[this.axis]);
    if (!out) { this.tooBig(); return; }
    this.commit(out, exposedOnly(out, shiftFaces(this.faces, this.axis, f[this.axis])), `cut${++this.seq}`);
  }

  private selectAll(): void {
    const g = this.grid();
    if (!g) return;
    this.faces = this.faces.length && this.faces.length === allFaces(g).length ? NONE : allFaces(g);
    this.draw();
    this.sync();
  }

  // ---------------------------------------------------------------------------------------------- extrude drag

  private startExtrude(): void {
    const g = this.need();
    if (!g || this.drag) return;
    const off = this.offset();
    if (typeof off === 'string') return;
    // screen direction of one block along the first face's normal
    const f = this.faces, v = DIRS[f[3]];
    const c = new THREE.Vector3(f[0] + off[0] + 0.5 + v[0] * 0.5, f[1] + off[1] + 0.5 + v[1] * 0.5, f[2] + off[2] + 0.5 + v[2] * 0.5);
    const r = this.view.canvas.getBoundingClientRect();
    const toPx = (p: THREE.Vector3): [number, number] => { const q = p.clone().project(this.view.camera); return [(q.x + 1) / 2 * r.width, (1 - q.y) / 2 * r.height]; };
    const a = toPx(c), b = toPx(c.clone().add(new THREE.Vector3(v[0], v[1], v[2])));
    let dir: [number, number] = [b[0] - a[0], b[1] - a[1]];
    if (Math.hypot(dir[0], dir[1]) < 6) dir = [0, -24]; // normal points at the camera: drag up to extrude
    this.drag = { base: g, faces: f, x: NaN, y: NaN, dir, n: 0, typed: '', key: `extrude${++this.seq}` };
    this.ctx.store.setDragging(true);
    this.sync();
  }

  private dragMove(e: PointerEvent): void {
    const d = this.drag;
    if (!d || d.typed) return;
    if (Number.isNaN(d.x)) { d.x = e.clientX; d.y = e.clientY; return; }
    const dx = e.clientX - d.x, dy = e.clientY - d.y;
    const n = Math.round((dx * d.dir[0] + dy * d.dir[1]) / (d.dir[0] * d.dir[0] + d.dir[1] * d.dir[1]));
    this.applyExtrude(n);
  }

  private applyExtrude(n: number): void {
    const d = this.drag;
    if (!d || n === d.n) return;
    const r = extrude(d.base, d.faces, n);
    if (!r || r.grid.isEmpty()) return;
    d.n = n;
    this.commit(r.grid, r.faces, d.key, d.base);
  }

  private dragDown(e: PointerEvent): void {
    if (!this.drag) return;
    e.preventDefault();
    e.stopPropagation();
    if (e.button === 0) this.endExtrude(true); else this.endExtrude(false);
  }

  private endExtrude(apply: boolean): void {
    const d = this.drag;
    if (!d) return;
    if (!apply && d.n !== 0) this.commit(d.base, d.faces, d.key, d.base);
    this.drag = null;
    this.ctx.store.setDragging(false);
    this.sync();
  }

  private cancelDrag(): void { this.endExtrude(false); }

  // ---------------------------------------------------------------------------------------------- keys

  /** Hotkeys while editing (capture phase, so the gizmo, camera and app keys stay quiet). Only when nothing else has focus. */
  private key(e: KeyboardEvent): void {
    if (!this.editing || e.ctrlKey || e.metaKey || !this.view.canvas.offsetParent) return;
    const t = e.target as HTMLElement | null;
    if (t && t !== document.body && t !== this.view.canvas) return;
    const k = e.key, lower = k.toLowerCase();
    const take = (): void => { e.preventDefault(); e.stopImmediatePropagation(); };
    if (this.drag) {
      take();
      if (k === 'Escape') this.endExtrude(false);
      else if (k === 'Enter') this.endExtrude(true);
      else if (/^[0-9]$/.test(k) || k === '-' || k === 'Backspace') {
        const d = this.drag;
        d.typed = k === 'Backspace' ? d.typed.slice(0, -1) : k === '-' ? (d.typed.startsWith('-') ? d.typed.slice(1) : `-${d.typed}`) : d.typed + k;
        const n = Number.parseInt(d.typed, 10);
        this.applyExtrude(Number.isFinite(n) ? clamp(n, -SCULPT_MAX, SCULPT_MAX) : 0);
        this.sync();
      }
      return;
    }
    if (e.altKey) return;
    if (k === 'Escape') {
      take();
      if (this.tool !== 'select') this.setTool('select');
      else if (this.faces.length) { this.faces = NONE; this.draw(); this.sync(); }
      else this.setEditing(false);
      return;
    }
    if (e.shiftKey && lower !== 'a') return;
    switch (lower) {
      case 'a': take(); this.selectAll(); return;
      case 'e': take(); this.startExtrude(); return;
      case 'i': take(); this.inset(); return;
      case 'b': take(); this.bevel(); return;
      case 'k': take(); this.loopCut(); return;
      case 'f': take(); this.setTool(this.tool === 'fill' ? 'select' : 'fill'); return;
      case 'n': take(); this.setTool(this.tool === 'knife' ? 'select' : 'knife'); return;
      case 'x': take(); this.setTool(this.tool === 'erase' ? 'select' : 'erase'); return;
      default: break;
    }
    if (k === 'ArrowUp' || k === 'PageUp' || k === '+' || k === '=') { take(); this.push(this.amountValue()); }
    else if (k === 'ArrowDown' || k === 'PageDown' || k === '-') { take(); this.push(-this.amountValue()); }
    else if (k === 'Delete' || k === 'Backspace' || k === 'ArrowLeft' || k === 'ArrowRight' || k === 'Tab' || k === '[' || k === ']' || k === 'Insert') take();
  }
}
