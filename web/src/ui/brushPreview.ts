// Brush radius preview: a translucent disc with a bright rim drawn on the hovered face while a sculpt brush is active.
// The footprint rule mirrors sculptLayer.brushFootprint (radius 1 = the cell, bigger = a round-ish disc in the face plane).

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

const SEGMENTS = 48;

export class BrushPreview {
  private readonly group = new THREE.Group();
  private readonly disc: THREE.Mesh;
  private readonly rim: THREE.LineLoop;
  private last: PickInfo | null = null;
  private enabled = false;
  /** returns the brush radius in cells, or null when no brush tool is active */
  radius: () => number | null = () => null;

  constructor(private view: Pick<VoxelView, 'scene' | 'invalidate'>) {
    const fill = new THREE.MeshBasicMaterial({ color: 0xffc83d, transparent: true, opacity: 0.2, side: THREE.DoubleSide, depthWrite: false, depthTest: false });
    this.disc = new THREE.Mesh(new THREE.CircleGeometry(1, SEGMENTS), fill);
    const pts: number[] = [];
    for (let i = 0; i < SEGMENTS; i++) { const a = (i / SEGMENTS) * Math.PI * 2; pts.push(Math.cos(a), Math.sin(a), 0); }
    const g = new THREE.BufferGeometry();
    g.setAttribute('position', new THREE.Float32BufferAttribute(pts, 3));
    this.rim = new THREE.LineLoop(g, new THREE.LineBasicMaterial({ color: 0xffc83d, transparent: true, opacity: 0.95, depthTest: false }));
    this.group.add(this.disc, this.rim);
    this.group.visible = false;
    this.group.renderOrder = 905;
    this.disc.renderOrder = 904; this.rim.renderOrder = 905;
    this.group.frustumCulled = false;
    view.scene.add(this.group);
  }

  /** sculpt editing on / off */
  setEnabled(on: boolean): void { this.enabled = on; this.refresh(); }

  /** the hovered cell (null = pointer left the model) */
  setHover(p: PickInfo | null): void { this.last = p; this.refresh(); }

  /** re-read the radius and redraw (call when the brush tool or its radius changed) */
  refresh(): void {
    const p = this.last, r = this.enabled && p ? this.radius() : null;
    const show = !!p && r !== null;
    if (show && p && r !== null) {
      const [cx, cy, cz] = brushCenter(p);
      const s = brushWorldRadius(r);
      this.group.position.set(cx, cy, cz);
      this.group.quaternion.setFromUnitVectors(new THREE.Vector3(0, 0, 1), new THREE.Vector3(p.nx, p.ny, p.nz).normalize());
      this.group.scale.set(s, s, s);
    }
    if (this.group.visible !== show || show) { this.group.visible = show; this.view.invalidate(); }
  }

  get visible(): boolean { return this.group.visible; }

  dispose(): void {
    this.view.scene.remove(this.group);
    this.disc.geometry.dispose(); (this.disc.material as THREE.Material).dispose();
    this.rim.geometry.dispose(); (this.rim.material as THREE.Material).dispose();
  }
}
