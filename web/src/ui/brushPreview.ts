// Tool ring: an outline drawn on the hovered face while a sculpt tool is active, sized by what the tool's Amount means:
//  - Fill / Erase: a disc of the brush radius (the footprint rule mirrors sculptLayer.brushFootprint: radius 1 = the cell,
//    bigger = a round-ish disc in the face plane);
//  - Face tools (select, and the Extrude / Inset / Bevel edits that work on selected faces): the one-cell face footprint;
//  - Knife / Loop cut: a line, the cut across the hovered face.

import * as THREE from 'three';
import type { PickInfo, VoxelView } from '../render';

/** World radius (in cells) of the ring that encloses brushFootprint(radius): 0.5 for one cell, else the farthest included cell centre + half a cell. */
export function brushWorldRadius(radius: number): number {
  const r = Math.max(1, Math.round(radius)) - 1;
  return r === 0 ? 0.5 : Math.sqrt(r * r + r) + 0.5;
}

/** Disc centre: the middle of the hovered face, nudged out so it never z-fights the surface. */
export function brushCenter(p: Pick<PickInfo, 'x' | 'y' | 'z' | 'nx' | 'ny' | 'nz'>): [number, number, number] {
  const k = 0.5 + 0.02;
  return [p.x + 0.5 + p.nx * k, p.y + 0.5 + p.ny * k, p.z + 0.5 + p.nz * k];
}

/** What the ring shows. `line.axis` is the cut axis (0 x, 1 y, 2 z) the slice is perpendicular to. */
export type RingSpec =
  | { shape: 'disc'; radius: number }
  | { shape: 'cell' }
  | { shape: 'line'; length: number; axis: number };

/** The ring for a sculpt tool state (see SculptEditor.toolInfo): null when the tool shows none. */
export function ringSpec(t: { tool: string; amount: number; axis: number } | null): RingSpec | null {
  if (!t) return null;
  const amount = Math.max(1, Math.round(t.amount) || 1);
  switch (t.tool) {
    case 'fill': case 'erase': return { shape: 'disc', radius: amount };
    case 'knife': return { shape: 'line', length: Math.max(2, amount), axis: t.axis };
    case 'cut': return { shape: 'line', length: 3, axis: t.axis };
    case 'select': return { shape: 'cell' };
    default: return null;
  }
}

/**
 * Where a line ring lies on a face with normal (nx,ny,nz): along the intersection of the face plane and the cut plane
 * (normal = axis), i.e. normal x axis. Null when the face is across the axis (the cut there is a contour, not a line).
 */
export function lineDirection(n: readonly [number, number, number], axis: number): [number, number, number] | null {
  const a: [number, number, number] = [axis === 0 ? 1 : 0, axis === 1 ? 1 : 0, axis === 2 ? 1 : 0];
  const d: [number, number, number] = [n[1] * a[2] - n[2] * a[1], n[2] * a[0] - n[0] * a[2], n[0] * a[1] - n[1] * a[0]];
  const len = Math.hypot(d[0], d[1], d[2]);
  return len < 1e-6 ? null : [d[0] / len + 0, d[1] / len + 0, d[2] / len + 0];
}

const SEGMENTS = 48;

export class BrushPreview {
  private readonly group = new THREE.Group();
  private readonly disc: THREE.Mesh;
  private readonly rim: THREE.LineLoop;
  private readonly cell: THREE.LineLoop;
  private readonly line: THREE.Line;
  private last: PickInfo | null = null;
  private enabled = false;
  /** what to draw for the active sculpt tool, or null when none */
  spec: () => RingSpec | null = () => null;

  constructor(private view: Pick<VoxelView, 'scene' | 'invalidate'>) {
    const fill = new THREE.MeshBasicMaterial({ color: 0xffc83d, transparent: true, opacity: 0.2, side: THREE.DoubleSide, depthWrite: false, depthTest: false });
    this.disc = new THREE.Mesh(new THREE.CircleGeometry(1, SEGMENTS), fill);
    const rimMat = (): THREE.LineBasicMaterial => new THREE.LineBasicMaterial({ color: 0xffc83d, transparent: true, opacity: 0.95, depthTest: false });
    const pts: number[] = [];
    for (let i = 0; i < SEGMENTS; i++) { const a = (i / SEGMENTS) * Math.PI * 2; pts.push(Math.cos(a), Math.sin(a), 0); }
    const g = new THREE.BufferGeometry();
    g.setAttribute('position', new THREE.Float32BufferAttribute(pts, 3));
    this.rim = new THREE.LineLoop(g, rimMat());
    const cg = new THREE.BufferGeometry();
    cg.setAttribute('position', new THREE.Float32BufferAttribute([-1, -1, 0, 1, -1, 0, 1, 1, 0, -1, 1, 0], 3));
    this.cell = new THREE.LineLoop(cg, rimMat());
    const lg = new THREE.BufferGeometry();
    lg.setAttribute('position', new THREE.Float32BufferAttribute([-1, 0, 0, 1, 0, 0], 3));
    this.line = new THREE.Line(lg, rimMat());
    this.group.add(this.disc, this.rim, this.cell, this.line);
    this.group.visible = false;
    this.group.renderOrder = 905;
    this.disc.renderOrder = 904; this.rim.renderOrder = 905; this.cell.renderOrder = 905; this.line.renderOrder = 905;
    this.group.frustumCulled = false;
    view.scene.add(this.group);
  }

  /** sculpt editing on / off */
  setEnabled(on: boolean): void { this.enabled = on; this.refresh(); }

  /** the hovered cell (null = pointer left the model) */
  setHover(p: PickInfo | null): void { this.last = p; this.refresh(); }

  /** re-read the tool and redraw (call when the tool or its amount changed) */
  refresh(): void {
    const p = this.last, spec = this.enabled && p ? this.spec() : null;
    let shape: RingSpec['shape'] | null = spec?.shape ?? null;
    if (p && spec) {
      const [cx, cy, cz] = brushCenter(p);
      this.group.position.set(cx, cy, cz);
      this.group.quaternion.setFromUnitVectors(new THREE.Vector3(0, 0, 1), new THREE.Vector3(p.nx, p.ny, p.nz).normalize());
      this.group.scale.set(1, 1, 1);
      if (spec.shape === 'disc') { const s = brushWorldRadius(spec.radius); this.disc.scale.set(s, s, s); this.rim.scale.set(s, s, s); }
      else if (spec.shape === 'line') {
        const d = lineDirection([p.nx, p.ny, p.nz], spec.axis);
        if (!d) shape = 'cell'; // a face across the cut axis: the cut is a contour round the part, so show the cell it starts from
        else {
          const local = new THREE.Vector3(d[0], d[1], d[2]).applyQuaternion(this.group.quaternion.clone().invert());
          this.line.quaternion.setFromUnitVectors(new THREE.Vector3(1, 0, 0), local.normalize());
          const half = spec.length / 2;
          this.line.scale.set(half, half, half);
        }
      }
      if (shape === 'cell') this.cell.scale.set(0.5, 0.5, 0.5);
    }
    this.disc.visible = this.rim.visible = shape === 'disc';
    this.cell.visible = shape === 'cell';
    this.line.visible = shape === 'line';
    const show = !!p && shape !== null;
    if (this.group.visible !== show || show) { this.group.visible = show; this.view.invalidate(); }
  }

  get visible(): boolean { return this.group.visible; }

  dispose(): void {
    this.view.scene.remove(this.group);
    this.disc.geometry.dispose(); (this.disc.material as THREE.Material).dispose();
    for (const l of [this.rim, this.cell, this.line]) { l.geometry.dispose(); (l.material as THREE.Material).dispose(); }
  }
}
