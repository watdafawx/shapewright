// three.js voxel viewer for Shapewright.
//
//   const view = new VoxelView(canvas);
//   view.setCells(genResult);                 // flat colour per label (fast preview)
//   view.setGrid(blockGrid, { style, atlas }) // per-block colours, textured when an atlas + tiles are given
//   view.setMesh(prebuiltMeshData)            // mesh built in a worker (see mesh.ts / async.ts)
//
// Rendering is on demand (a frame is drawn only when something changed). Lighting is baked into vertex colours,
// so the scene has no lights. Output colour space is linear pass-through: hex colours appear as written.

import * as THREE from 'three';
import { dragPose, easeOutCubic, lerpPose, offsetFromPose, poseFromOffset, quickTurn, type OrbitPose } from './viewCubeLogic';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import type { BlockGrid, GenResult } from '../gen/types';
import {
  buildEdgeIndices, buildGridMesh, buildMesh, defaultLabelColor,
  type MeshData, type MeshOptions, type Vec3,
} from './mesh';
import { raycastVoxels, type VoxelRange } from './pick';
import { makePaletteTable, type BlockStyle } from './style';
import { flagsFor, type HighlightSpec } from './highlight';
import { Environment } from './environment';
import { injectClay } from './clayShader';
import {
  CLAY_BASE, CLAY_MODE_INDEX, MAX_CLAY_BOXES, clayBoxes, clayIdColors, hexToRgb, partClayColor,
  type ClayMode, type EnvSettings,
} from './envLogic';

export type { MeshData, MeshOptions, Vec3 } from './mesh';
export { buildMesh, buildGridMesh, buildEdgeIndices, meshTransferables, defaultLabelColor, DEFAULT_LABEL_COLORS } from './mesh';
export { raycastVoxels } from './pick';
export type { VoxelHit, VoxelRange } from './pick';
export { defaultBlockStyle, defaultBlockColor, makePaletteTable, blockName } from './style';
export type { BlockStyle, BlockStyleInfo } from './style';
export { MeshBuilder } from './async';
export { matchPalette, flagsFor, parseState, familyPaths } from './highlight';
export type { HighlightSpec } from './highlight';
export type { ClayMode, EnvSettings, EnvPreset } from './envLogic';

/** A texture atlas of square tiles laid out in a cols x rows grid (tile 0 = top-left, row-major). */
export interface AtlasInfo {
  texture: THREE.Texture;
  cols: number;
  rows: number;
}

export interface PickInfo {
  /** world voxel coordinates */
  x: number; y: number; z: number;
  /** normal of the face under the cursor */
  nx: number; ny: number; nz: number;
  /** raw id: label + 2 (cell meshes) or palette index (block grids) */
  id: number;
  /** cell meshes: MAIN (-1) or part index; null for block grids */
  label: number | null;
  /** block grids: the blockstate string; null for cell meshes */
  state: string | null;
  /** distance from the camera */
  distance: number;
}

export interface SetGridOptions {
  /** per-block colour/tiles; overrides the one given to setBlockStyle for this call */
  style?: BlockStyle | null;
  /** atlas; overrides the one given to setAtlas for this call */
  atlas?: AtlasInfo | null;
}

export interface ViewStats {
  cells: number;
  quads: number;
  vertices: number;
  triangles: number;
  /** ms spent in the last mesh build on this thread (0 when a prebuilt mesh was given) */
  buildMs: number;
  /** ms spent uploading the last mesh to the GPU / creating the scene objects */
  uploadMs: number;
}

export type ViewPreset = 'iso' | 'top' | 'bottom' | 'front' | 'back' | 'left' | 'right';
export type Axis = 'x' | 'y' | 'z';

const rgb = (hex: number): THREE.Color => new THREE.Color().setHex(hex, THREE.LinearSRGBColorSpace);

type Source =
  | { kind: 'cells'; res: GenResult; color?: (label: number) => number }
  | { kind: 'grid'; grid: BlockGrid; opts?: SetGridOptions }
  | { kind: 'mesh' }
  | null;

/**
 * Some browsers (Firefox with a blocklisted GPU, resistFingerprinting, no hardware acceleration) refuse the
 * preferred context. Try progressively plainer settings before giving up.
 */
function createRenderer(canvas: HTMLCanvasElement): THREE.WebGLRenderer {
  const attempts: THREE.WebGLRendererParameters[] = [
    { canvas, antialias: true, powerPreference: 'high-performance' },
    { canvas, antialias: false },
    { canvas, antialias: false, failIfMajorPerformanceCaveat: false, preserveDrawingBuffer: false, stencil: false, depth: true },
  ];
  let last: unknown;
  for (const options of attempts) {
    try { return new THREE.WebGLRenderer(options); } catch (e) { last = e; }
  }
  throw last instanceof Error ? last : new Error('Error creating WebGL context.');
}

const PERSPECTIVE_FOV = 45;
const ORTHO_FOV = 2;

export class VoxelView {
  readonly canvas: HTMLCanvasElement;
  readonly renderer: THREE.WebGLRenderer;
  readonly scene = new THREE.Scene();
  readonly camera = new THREE.PerspectiveCamera(PERSPECTIVE_FOV, 1, 0.1, 5000);
  readonly controls: OrbitControls;

  /** called when the cursor moves over the canvas (null when over nothing). Not called while dragging. */
  onHover: ((p: PickInfo | null) => void) | null = null;
  /** called at the start of every draw (gizmos keep a constant screen size here) */
  beforeRender: (() => void) | null = null;
  /** called on a click (press and release without dragging). */
  onPick: ((p: PickInfo | null, ev: PointerEvent) => void) | null = null;
  /** draw an outline on the hovered voxel */
  hoverHighlight = true;
  /**
   * Replaces the voxel pick (hover, click, the sculpt brush): sculpt source editing shows its own mesh and picks its own cells.
   * Called instead of the built mesh's ray cast; null = normal.
   */
  pickOverride: ((clientX: number, clientY: number) => PickInfo | null) | null = null;
  /** refit the camera when content appears. 'first' = only when the view was empty. */
  autoFit: 'first' | 'always' | 'never' = 'first';

  private meshOpts: MeshOptions = { greedy: true, ao: false, shade: true };
  private style: BlockStyle | null = null;
  private atlas: AtlasInfo | null = null;
  private source: Source = null;
  private data: MeshData | null = null;
  private palette: readonly string[] | null = null;
  private stats: ViewStats = { cells: 0, quads: 0, vertices: 0, triangles: 0, buildMs: 0, uploadMs: 0 };

  private content = new THREE.Group();
  /** a box shown instead of the built mesh (see setContentOverride): Fit and the orbit pivot use it */
  private override: { min: Vec3; max: Vec3 } | null = null;
  private geometry: THREE.BufferGeometry | null = null;
  private mesh: THREE.Mesh | null = null;
  /** drag preview: the dragged parts' own mesh, drawn with the model's material and shifted by setOverlayOffset (see setOverlayMesh) */
  private overlay: { mesh: THREE.Mesh; origin: [number, number, number] } | null = null;
  private edges: THREE.LineSegments | null = null;
  private edgeGeometry: THREE.BufferGeometry | null = null;
  private flatMaterial: THREE.MeshBasicMaterial;
  private texMaterial: THREE.MeshBasicMaterial;
  private edgeMaterial: THREE.LineBasicMaterial;
  private bboxHelper: THREE.Box3Helper | null = null;
  private gridHelper: THREE.GridHelper | null = null;
  private axesHelper: THREE.AxesHelper | null = null;
  private label: THREE.Sprite | null = null;
  private labelAspect = 1;
  private highlight: THREE.LineSegments;
  /** shared by both voxel materials: per-id flag texture (255 = keep bright, 0 = dim) and on/off */
  private hlUniforms = { uHl: { value: null as THREE.DataTexture | null }, uHlOn: { value: 0 } };
  private hlTex: THREE.DataTexture | null = null;
  private hlSpec: HighlightSpec = null;
  private hlActive = false;

  /** the backdrop (sky / studio / ground); hidden for the plain clear colour */
  private env = new Environment();
  private bgHex = 0x14171c;
  /** the material the mesh uses when the clay view is off */
  private baseMaterial: THREE.MeshBasicMaterial | null = null;
  /** untextured view: neutral colour shaded by face direction (render-time material swap, no remesh) */
  private clayMaterial: THREE.MeshBasicMaterial;
  private clay: ClayMode | null = null;
  private clayFailed = false;
  private clayChecked = false;
  private clayPalFor: MeshData | null = null;
  private clayPartBoxes: ReturnType<typeof clayBoxes> = [];
  private clayUniforms = {
    uClayMode: { value: 1 },
    uClayBase: { value: new THREE.Vector3(...hexToRgb(CLAY_BASE)) },
    uClayMain: { value: new THREE.Vector3(...hexToRgb(partClayColor(-1))) },
    uClayPal: { value: null as THREE.DataTexture | null },
    uClayBoxCount: { value: 0 },
    uClayBoxLo: { value: Array.from({ length: MAX_CLAY_BOXES }, () => new THREE.Vector3()) },
    uClayBoxHi: { value: Array.from({ length: MAX_CLAY_BOXES }, () => new THREE.Vector3()) },
    uClayBoxCol: { value: Array.from({ length: MAX_CLAY_BOXES }, () => new THREE.Vector3()) },
  };
  private clayPalTex: THREE.DataTexture | null = null;
  private envTimer = 0;
  private reduceMotion: MediaQueryList | null = typeof matchMedia === 'function' ? matchMedia('(prefers-reduced-motion: reduce)') : null;

  private showEdges = false;
  private showBounds = true;
  private showGrid = true;
  private showAxes = true;
  private showLabel = true;
  private wire = false;

  private sliceMin: Vec3 = [-Infinity, -Infinity, -Infinity];
  private sliceMax: Vec3 = [Infinity, Infinity, Infinity];
  private clipPlanes: THREE.Plane[] = [];

  private raf = 0;
  private disposed = false;
  private resizeObserver: ResizeObserver | null = null;
  private raycaster = new THREE.Raycaster();
  private downX = 0;
  private downY = 0;
  private downT = 0;
  private dragging = false;
  private lastHoverKey = '';

  constructor(canvas: HTMLCanvasElement) {
    this.canvas = canvas;
    this.renderer = createRenderer(canvas);
    this.renderer.outputColorSpace = THREE.LinearSRGBColorSpace;
    this.renderer.localClippingEnabled = true;
    this.renderer.setClearColor(rgb(this.bgHex));
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));

    this.flatMaterial = new THREE.MeshBasicMaterial({
      vertexColors: true, polygonOffset: true, polygonOffsetFactor: 1, polygonOffsetUnits: 1,
    });
    this.texMaterial = new THREE.MeshBasicMaterial({
      vertexColors: true, polygonOffset: true, polygonOffsetFactor: 1, polygonOffsetUnits: 1,
    });
    // faces without a tile carry u = -1 and keep their flat vertex colour
    this.flatMaterial.onBeforeCompile = (shader) => this.injectHighlight(shader);
    this.texMaterial.onBeforeCompile = (shader) => {
      this.injectHighlight(shader);
      shader.fragmentShader = shader.fragmentShader.replace(
        '#include <map_fragment>',
        `#ifdef USE_MAP
          if (vMapUv.x >= 0.0) {
            vec4 sampledDiffuseColor = texture2D( map, vMapUv );
            if (sampledDiffuseColor.a < 0.5) discard;
            diffuseColor *= sampledDiffuseColor;
          }
        #endif`,
      );
    };
    this.clayMaterial = new THREE.MeshBasicMaterial({
      vertexColors: true, polygonOffset: true, polygonOffsetFactor: 1, polygonOffsetUnits: 1,
    });
    this.clayMaterial.onBeforeCompile = (shader) => { this.injectHighlight(shader); injectClay(shader, this.clayUniforms); };
    this.edgeMaterial = new THREE.LineBasicMaterial({ color: rgb(0x000000), transparent: true, opacity: 0.4 });
    {
      // the "By part" lookup needs some texture bound before the first mesh arrives
      const t = new THREE.DataTexture(new Uint8Array([255, 255, 255, 255]), 1, 1, THREE.RGBAFormat, THREE.UnsignedByteType);
      t.needsUpdate = true;
      this.clayUniforms.uClayPal.value = t;
      this.clayPalTex = t;
    }
    this.env.setBackground(this.bgHex);
    this.scene.add(this.env.mesh);
    if (typeof document !== 'undefined') document.addEventListener('visibilitychange', this.onVisibility);

    const hb = new THREE.EdgesGeometry(new THREE.BoxGeometry(1.02, 1.02, 1.02));
    this.highlight = new THREE.LineSegments(hb, new THREE.LineBasicMaterial({ color: rgb(0xffffff), depthTest: false }));
    this.highlight.visible = false;
    this.highlight.renderOrder = 10;

    this.scene.add(this.content);
    this.scene.add(this.highlight);

    this.controls = new OrbitControls(this.camera, canvas);
    this.controls.enableDamping = true;
    this.controls.dampingFactor = 0.14;
    this.controls.screenSpacePanning = true;
    this.controls.zoomToCursor = true;
    this.controls.addEventListener('change', this.invalidate);

    canvas.addEventListener('pointerdown', this.onPointerDown);
    canvas.addEventListener('pointermove', this.onPointerMove);
    canvas.addEventListener('pointerup', this.onPointerUp);
    canvas.addEventListener('pointerleave', this.onPointerLeave);
    if (typeof ResizeObserver !== 'undefined') {
      this.resizeObserver = new ResizeObserver(() => this.resize());
      this.resizeObserver.observe(canvas);
    }

    this.camera.position.set(14, 11, 16);
    this.controls.target.set(0, 0, 0);
    this.rebuildHelpers();
    this.resize();
  }

  // ---------------------------------------------------------------------------------------------- content

  /** Fast preview: flat colour per label (MAIN = -1, parts 0..). `color` maps label -> 0xRRGGBB. */
  setCells(res: GenResult, color?: (label: number) => number): void {
    this.source = { kind: 'cells', res, color };
    this.rebuild();
  }

  /**
   * Per-block colours; textured when an atlas and tile indices are available.
   * `opts.style` / `opts.atlas` override what setBlockStyle / setAtlas stored.
   */
  setGrid(grid: BlockGrid, opts?: SetGridOptions): void {
    this.source = { kind: 'grid', grid, opts };
    this.rebuild();
  }

  /** Display a mesh built elsewhere (worker). `info.palette` is needed for block-grid meshes to report block states. */
  setMesh(data: MeshData, info?: { palette?: readonly string[] | null }): void {
    this.source = { kind: 'mesh' };
    this.palette = info?.palette ?? null;
    this.applyMesh(data, 0);
  }

  /** Default block style for setGrid (e.g. built from the palette agent's blocks.json). */
  setBlockStyle(style: BlockStyle | null): void {
    this.style = style;
    if (this.source?.kind === 'grid') this.rebuild();
  }

  /**
   * Atlas for textured blocks. The texture is switched to nearest filtering / pass-through colour space
   * (and must not be shared with a differently configured renderer).
   */
  setAtlas(atlas: AtlasInfo | null): void {
    this.atlas = atlas;
    if (atlas) this.prepareAtlas(atlas.texture);
    if (this.source?.kind === 'grid') this.rebuild();
  }

  /** Meshing options for setCells / setGrid. Rebuilds the current content. */
  setMeshOptions(o: MeshOptions): void {
    this.meshOpts = { ...this.meshOpts, ...o };
    if (this.source && this.source.kind !== 'mesh') this.rebuild();
  }

  getMeshOptions(): MeshOptions {
    return { ...this.meshOpts };
  }

  clear(): void {
    this.source = null;
    this.palette = null;
    this.disposeMesh();
    this.data = null;
    this.rebuildHelpers();
    this.invalidate();
  }

  getStats(): ViewStats {
    return { ...this.stats };
  }

  /** The current mesh (bounds, ids, ...), or null. */
  getMesh(): MeshData | null {
    return this.data;
  }

  /**
   * Sculpt source editing: hide the built mesh and frame `box` (inclusive cell bounds, hi + 1 taken here) instead, so Fit and the
   * orbit pivot follow the sculpt that an editor draws itself. null restores the build and frames it again. `refit` false only updates the box.
   */
  setContentOverride(box: { lo: readonly number[]; hi: readonly number[] } | null, refit = true): void {
    const was = this.override !== null;
    this.override = box ? { min: [box.lo[0], box.lo[1], box.lo[2]], max: [box.hi[0] + 1, box.hi[1] + 1, box.hi[2] + 1] } : null;
    this.content.visible = !box;
    if (refit && (box || was)) this.fitToContent();
    this.invalidate();
  }

  /**
   * Show where some blocks are used: voxels of the given blocks stay bright, everything else is dimmed and desaturated.
   * `spec` = palette indices (Set<number>) or block ids / states to match against the grid palette (string[]; a plain id
   * also matches its stairs/slabs/walls..., an id with [properties] only matches those states). null clears.
   * Costs one tiny texture upload and one redraw; the mesh is not rebuilt. Only block-grid meshes react (cell meshes
   * carry labels, not blocks). The spec is kept across mesh changes.
   */
  highlightBlocks(spec: HighlightSpec): void {
    this.hlSpec = spec;
    this.applyHighlight();
  }

  /** The palette the mesh was built from (block grids), or null. */
  get gridPalette(): readonly string[] | null { return this.data?.idKind === 'palette' ? this.palette : null; }

  private applyHighlight(): void {
    const d = this.data;
    const pal = d && d.idKind === 'palette' && d.quadCount > 0 ? this.palette : null;
    const flags = pal ? flagsFor(pal, this.hlSpec) : null;
    const was = this.hlActive;
    if (!pal || !flags) {
      this.hlActive = false;
      this.hlUniforms.uHlOn.value = 0;
      if (was) this.invalidate();
      return;
    }
    const w = 256, rows = Math.max(1, Math.ceil(flags.length / w));
    if (!this.hlTex || this.hlTex.image.height < rows) {
      this.hlTex?.dispose();
      const t = new THREE.DataTexture(new Uint8Array(w * rows), w, rows, THREE.RedFormat, THREE.UnsignedByteType);
      t.magFilter = THREE.NearestFilter; t.minFilter = THREE.NearestFilter; t.generateMipmaps = false;
      t.colorSpace = THREE.NoColorSpace;
      this.hlTex = t;
      this.hlUniforms.uHl.value = t;
    }
    const buf = this.hlTex.image.data as Uint8Array;
    buf.fill(0);
    for (let i = 0; i < flags.length; i++) buf[i] = flags[i] ? 255 : 0;
    this.hlTex.needsUpdate = true;
    this.hlActive = true;
    this.hlUniforms.uHlOn.value = 1;
    this.invalidate();
  }

  private injectHighlight(shader: { uniforms: Record<string, THREE.IUniform>; vertexShader: string; fragmentShader: string }): void {
    shader.uniforms.uHl = this.hlUniforms.uHl;
    shader.uniforms.uHlOn = this.hlUniforms.uHlOn;
    shader.vertexShader = shader.vertexShader
      .replace('void main() {', `attribute float bid;
uniform sampler2D uHl;
uniform float uHlOn;
varying float vHl;
void main() {`)
      .replace('#include <color_vertex>', `#include <color_vertex>
  vHl = 1.0;
  if (uHlOn > 0.5) {
    int bi = int(bid + 0.5);
    vHl = texelFetch(uHl, ivec2(bi & 255, bi >> 8), 0).r;
  }`);
    shader.fragmentShader = shader.fragmentShader
      .replace('void main() {', `varying float vHl;
void main() {`)
      .replace('#include <opaque_fragment>', `if (vHl < 0.5) {
    float l = dot(outgoingLight, vec3(0.299, 0.587, 0.114));
    outgoingLight = mix(vec3(l), outgoingLight, 0.15) * 0.3 + vec3(0.03);
  }
  #include <opaque_fragment>`);
  }

  private prepareAtlas(t: THREE.Texture): void {
    t.colorSpace = THREE.NoColorSpace;
    t.magFilter = THREE.NearestFilter;
    t.minFilter = THREE.NearestFilter;
    t.generateMipmaps = false;
    t.flipY = true;
    t.needsUpdate = true;
  }

  private rebuild(): void {
    const src = this.source;
    if (!src || src.kind === 'mesh') return;
    let data: MeshData;
    const t0 = performance.now();
    if (src.kind === 'cells') {
      const { res, color } = src;
      let maxLabel = -1;
      const labels = res.labels;
      for (let i = 0; i < labels.length; i++) if (labels[i] > maxLabel) maxLabel = labels[i];
      const colors: number[] = [];
      const fn = color ?? defaultLabelColor;
      for (let l = -1; l <= maxLabel; l++) colors.push(fn(l));
      data = buildMesh(res.cells, labels, { ...this.meshOpts, colors });
      this.palette = null;
    } else {
      const style = src.opts && 'style' in src.opts ? src.opts.style : this.style;
      const atlas = src.opts && 'atlas' in src.opts ? src.opts.atlas : this.atlas;
      if (atlas) this.prepareAtlas(atlas.texture);
      const { table, visible } = makePaletteTable(src.grid.palette, style, atlas ? { cols: atlas.cols, rows: atlas.rows } : null);
      data = buildGridMesh(src.grid.origin, src.grid.size, src.grid.voxels, table, { ...this.meshOpts, visible });
      this.palette = src.grid.palette;
    }
    this.applyMesh(data, performance.now() - t0, src.kind === 'grid' ? (src.opts?.atlas ?? this.atlas) : null);
  }

  private applyMesh(data: MeshData, buildMs: number, atlas: AtlasInfo | null = this.atlas): void {
    const t0 = performance.now();
    const hadContent = this.data !== null && this.data.quadCount > 0;
    this.disposeMesh();
    this.data = data;
    this.lastHoverKey = '';
    this.highlight.visible = false;

    if (data.quadCount > 0) {
      const g = geometryOf(data);
      this.geometry = g;
      const textured = !!data.uvs && !!atlas;
      if (textured) {
        this.texMaterial.map = atlas!.texture;
        this.texMaterial.needsUpdate = true;
      }
      this.baseMaterial = textured ? this.texMaterial : this.flatMaterial;
      this.mesh = new THREE.Mesh(g, this.meshMaterial());
      this.mesh.position.set(data.origin[0], data.origin[1], data.origin[2]);
      this.mesh.matrixAutoUpdate = false;
      this.mesh.updateMatrix();
      this.content.add(this.mesh);
      this.applyMaterialState();
      if (this.showEdges) this.buildEdges();
    }
    this.rebuildHelpers();

    this.stats = {
      cells: data.cellCount, quads: data.quadCount, vertices: data.vertexCount, triangles: data.quadCount * 2,
      buildMs: buildMs || data.buildMs, uploadMs: performance.now() - t0,
    };
    this.applyHighlight();
    if (this.clay === 'part') this.ensureClayPalette();
    if (data.quadCount > 0 && (this.autoFit === 'always' || (this.autoFit === 'first' && !hadContent))) this.fitToContent();
    this.invalidate();
  }

  /**
   * Drag preview: shows `data` (the dragged parts alone, from a split frame) next to the model, or removes it (null). It uses
   * the model's current material, is not picked and has no edges; setOverlayOffset shifts it without re-meshing.
   */
  setOverlayMesh(data: MeshData | null): void {
    if (this.overlay) { this.content.remove(this.overlay.mesh); this.overlay.mesh.geometry.dispose(); this.overlay = null; }
    if (data && data.quadCount > 0) {
      if (data.uvs && this.atlas && !this.texMaterial.map) { this.texMaterial.map = this.atlas.texture; this.texMaterial.needsUpdate = true; }
      const mesh = new THREE.Mesh(geometryOf(data), this.clay && !this.clayFailed ? this.clayMaterial : data.uvs && this.atlas ? this.texMaterial : this.flatMaterial);
      mesh.matrixAutoUpdate = false;
      mesh.frustumCulled = false;
      this.overlay = { mesh, origin: [data.origin[0], data.origin[1], data.origin[2]] };
      this.setOverlayOffset([0, 0, 0]);
      this.content.add(mesh);
    }
    this.invalidate();
  }

  /** Moves the drag preview mesh by `d` blocks from where it was built. */
  setOverlayOffset(d: readonly number[]): void {
    const o = this.overlay;
    if (!o) return;
    o.mesh.position.set(o.origin[0] + d[0], o.origin[1] + d[1], o.origin[2] + d[2]);
    o.mesh.updateMatrix();
    this.invalidate();
  }

  private disposeMesh(): void {
    if (this.mesh) this.content.remove(this.mesh);
    if (this.edges) this.content.remove(this.edges);
    this.geometry?.dispose();
    this.edgeGeometry?.dispose();
    this.mesh = null; this.edges = null; this.geometry = null; this.edgeGeometry = null;
  }

  // ---------------------------------------------------------------------------------------------- display toggles

  /** Quad outlines (a block grid look). With greedy meshing the outlines follow the merged quads: turn greedy off for per-block lines. */
  setEdges(on: boolean): void {
    this.showEdges = on;
    if (on) this.buildEdges();
    else if (this.edges) { this.content.remove(this.edges); this.edges = null; this.edgeGeometry?.dispose(); this.edgeGeometry = null; }
    this.invalidate();
  }

  /** Triangle wireframe (debug). */
  setWireframe(on: boolean): void {
    this.wire = on;
    this.applyMaterialState();
    this.invalidate();
  }

  setBoundsVisible(on: boolean): void { this.showBounds = on; this.updateHelperVisibility(); this.invalidate(); }
  setGridVisible(on: boolean): void { this.showGrid = on; this.updateHelperVisibility(); this.invalidate(); }
  setAxesVisible(on: boolean): void { this.showAxes = on; this.updateHelperVisibility(); this.invalidate(); }
  /** the "W x H x D" size label */
  setSizeLabelVisible(on: boolean): void { this.showLabel = on; this.updateHelperVisibility(); this.invalidate(); }

  setBackground(hex: number): void {
    this.bgHex = hex;
    this.renderer.setClearColor(rgb(hex));
    this.env.setBackground(hex);
    this.invalidate();
  }

  /**
   * Backdrop behind the model: None (flat clear colour), Studio, Day sky, Sunset, Night, Space, plus an optional ground
   * with a soft contact shadow. One fullscreen pass drawn first; picking, grid, gizmos and slices are unaffected.
   */
  setEnvironment(s: EnvSettings): void {
    this.env.set(s);
    this.updateHelperVisibility();
    this.invalidate();
  }

  getEnvironment(): EnvSettings { return this.env.current; }

  /**
   * Clay view: null = normal colours / textures. 'clay' = one neutral colour, 'part' = a pastel colour per part (block
   * type when the mesh carries no parts), 'normals' = face direction as colour. Shaded by face direction. A material
   * swap plus a uniform: instant, nothing is re-meshed; edges, wireframe, slices and block highlight keep working.
   */
  setClay(mode: ClayMode | null): void {
    this.clay = mode;
    if (mode) this.clayUniforms.uClayMode.value = CLAY_MODE_INDEX[mode];
    if (mode === 'part') this.ensureClayPalette();
    if (this.mesh) this.mesh.material = this.meshMaterial();
    this.invalidate();
  }

  getClay(): ClayMode | null { return this.clayFailed ? null : this.clay; }

  /**
   * Part boxes of the current build (each part's box, then the main shape's last; hi inclusive), for "By part" on
   * block-grid meshes, which carry block ids instead of part labels. null = unknown (colour by block type instead).
   */
  setPartBoxes(boxes: readonly ({ lo: readonly number[]; hi: readonly number[] } | null)[] | null): void {
    const list = clayBoxes(boxes);
    this.clayPartBoxes = list;
    this.applyClayBoxes();
    if (this.clay === 'part') this.invalidate();
  }

  private applyClayBoxes(): void {
    const u = this.clayUniforms;
    // only block-grid meshes need the boxes: cell meshes know each voxel's part already
    const use = this.data?.idKind === 'palette' ? this.clayPartBoxes : [];
    u.uClayBoxCount.value = use.length;
    use.forEach((b, i) => {
      u.uClayBoxLo.value[i].set(b.lo[0], b.lo[1], b.lo[2]);
      u.uClayBoxHi.value[i].set(b.hi[0], b.hi[1], b.hi[2]);
      u.uClayBoxCol.value[i].set(...hexToRgb(b.color));
    });
  }

  private meshMaterial(): THREE.MeshBasicMaterial {
    if (this.clay && !this.clayFailed) return this.clayMaterial;
    return this.baseMaterial ?? this.flatMaterial;
  }

  /** "By part" colour per mesh id (cell meshes: part labels; block grids without boxes: block types). */
  private ensureClayPalette(): void {
    this.applyClayBoxes();
    const d = this.data;
    if (!d || d.quadCount === 0 || this.clayPalFor === d) return;
    this.clayPalFor = d;
    let maxId = 0;
    if (d.idKind === 'palette' && this.palette) maxId = this.palette.length - 1;
    else for (let i = 0; i < d.vertexIds.length; i++) if (d.vertexIds[i] > maxId) maxId = d.vertexIds[i];
    const colors = clayIdColors(d.idKind, maxId + 1);
    const w = 256, rows = Math.max(1, Math.ceil(colors.length / w));
    const buf = new Uint8Array(w * rows * 4);
    for (let i = 0; i < colors.length; i++) {
      const c = colors[i];
      buf[i * 4] = (c >> 16) & 255; buf[i * 4 + 1] = (c >> 8) & 255; buf[i * 4 + 2] = c & 255; buf[i * 4 + 3] = 255;
    }
    const t = new THREE.DataTexture(buf, w, rows, THREE.RGBAFormat, THREE.UnsignedByteType);
    t.magFilter = THREE.NearestFilter; t.minFilter = THREE.NearestFilter; t.generateMipmaps = false;
    t.colorSpace = THREE.NoColorSpace;
    t.needsUpdate = true;
    this.clayPalTex?.dispose();
    this.clayPalTex = t;
    this.clayUniforms.uClayPal.value = t;
  }

  /**
   * Show only voxels with lo <= coordinate <= hi on `axis` (world voxel coordinates, inclusive). null = unbounded.
   * "Hide above Y = n": setSlice('y', null, n). Clips on the GPU, no re-meshing; cut surfaces show the inside.
   */
  setSlice(axis: Axis, lo: number | null, hi: number | null): void {
    const i = axis === 'x' ? 0 : axis === 'y' ? 1 : 2;
    this.sliceMin[i] = lo ?? -Infinity;
    this.sliceMax[i] = hi ?? Infinity;
    this.updateClip();
  }

  /** Shortcut: hide everything above layer y (null = show all). */
  setSliceTop(y: number | null): void { this.setSlice('y', null, y); }

  clearSlice(): void {
    this.sliceMin = [-Infinity, -Infinity, -Infinity];
    this.sliceMax = [Infinity, Infinity, Infinity];
    this.updateClip();
  }

  getSlice(): { min: Vec3; max: Vec3 } {
    return { min: [...this.sliceMin] as Vec3, max: [...this.sliceMax] as Vec3 };
  }

  private updateClip(): void {
    const planes: THREE.Plane[] = [];
    for (let i = 0; i < 3; i++) {
      if (this.sliceMin[i] > -Infinity) {
        const n = new THREE.Vector3(); n.setComponent(i, 1);
        planes.push(new THREE.Plane(n, -this.sliceMin[i]));
      }
      if (this.sliceMax[i] < Infinity) {
        const n = new THREE.Vector3(); n.setComponent(i, -1);
        planes.push(new THREE.Plane(n, this.sliceMax[i] + 1));
      }
    }
    const changedCount = planes.length !== this.clipPlanes.length;
    this.clipPlanes = planes;
    this.applyMaterialState(changedCount);
    this.lastHoverKey = '';
    this.invalidate();
  }

  private applyMaterialState(recompile = true): void {
    const clipped = this.clipPlanes.length > 0;
    for (const m of [this.flatMaterial, this.texMaterial, this.clayMaterial]) {
      m.clippingPlanes = clipped ? this.clipPlanes : null;
      m.side = clipped ? THREE.DoubleSide : THREE.FrontSide;
      m.wireframe = this.wire;
      if (recompile) m.needsUpdate = true;
    }
    this.edgeMaterial.clippingPlanes = clipped ? this.clipPlanes : null;
    if (recompile) this.edgeMaterial.needsUpdate = true;
  }

  private buildEdges(): void {
    if (!this.data || !this.geometry || this.edges) return;
    const g = new THREE.BufferGeometry();
    g.setAttribute('position', this.geometry.getAttribute('position'));
    g.setIndex(new THREE.BufferAttribute(buildEdgeIndices(this.data.vertexCount), 1));
    g.boundingBox = this.geometry.boundingBox;
    g.boundingSphere = this.geometry.boundingSphere;
    this.edgeGeometry = g;
    this.edges = new THREE.LineSegments(g, this.edgeMaterial);
    this.edges.position.copy(this.mesh!.position);
    this.edges.matrixAutoUpdate = false;
    this.edges.updateMatrix();
    this.content.add(this.edges);
  }

  /** what the current helpers were built for (bounds, or none); the colours are fixed, so nothing else changes them */
  private helperKey = '';

  private rebuildHelpers(): void {
    const dd = this.data;
    const hasContent = !!dd && dd.quadCount > 0;
    const key = hasContent ? `${dd!.bounds.min.join(',')}|${dd!.bounds.max.join(',')}` : 'empty';
    // an edit that leaves the bounds alone (most are) keeps the grid, axes, box and size label: no dispose, no canvas redraw
    if (key === this.helperKey && this.gridHelper && this.axesHelper) { this.updateHelperVisibility(); return; }
    this.helperKey = key;
    for (const o of [this.bboxHelper, this.gridHelper, this.axesHelper, this.label]) {
      if (!o) continue;
      this.scene.remove(o);
      disposeObject(o);
    }
    this.bboxHelper = this.gridHelper = this.axesHelper = null;
    this.label = null;
    const d = this.data;
    const has = !!d && d.quadCount > 0;
    const min = has ? d!.bounds.min : [0, 0, 0];
    const max = has ? d!.bounds.max : [8, 8, 8];
    const ext = [max[0] - min[0], max[1] - min[1], max[2] - min[2]];
    this.env.setContent(min, max);
    const maxExt = Math.max(ext[0], ext[1], ext[2]);

    // grid on the floor of the content, snapped to the block lattice
    let step = 1;
    while ((maxExt + 6) / step > 64) step *= 2;
    const size = Math.max(2 * step, Math.ceil((maxExt + 6) / (2 * step)) * 2 * step);
    const cx = Math.round((min[0] + max[0]) / 2), cz = Math.round((min[2] + max[2]) / 2);
    const grid = new THREE.GridHelper(size, size / step, rgb(0x56637a), rgb(0x2b3340));
    grid.position.set(cx, min[1] - 0.002, cz);
    (grid.material as THREE.Material).depthWrite = false;
    this.gridHelper = grid;

    const axes = new THREE.AxesHelper(Math.max(4, Math.ceil(maxExt / 2)));
    this.axesHelper = axes;

    if (has) {
      const box = new THREE.Box3(new THREE.Vector3(...(min as Vec3)), new THREE.Vector3(...(max as Vec3)));
      this.bboxHelper = new THREE.Box3Helper(box, rgb(0xffd54a));
      this.label = this.makeLabel(`${ext[0]} × ${ext[1]} × ${ext[2]}`);
      this.label.position.set((min[0] + max[0]) / 2, max[1] + 0.6, (min[2] + max[2]) / 2);
      this.scene.add(this.bboxHelper, this.label);
    }
    this.scene.add(grid, axes);
    this.updateHelperVisibility();
  }

  private updateHelperVisibility(): void {
    if (this.bboxHelper) this.bboxHelper.visible = this.showBounds;
    if (this.gridHelper) {
      this.gridHelper.visible = this.showGrid;
      // over the environment's ground the grid recedes a little so the floor reads as one surface
      const m = this.gridHelper.material as THREE.Material;
      const ground = this.env.groundOn;
      if (m.transparent !== ground) { m.transparent = ground; m.opacity = ground ? 0.45 : 1; m.needsUpdate = true; }
    }
    if (this.axesHelper) this.axesHelper.visible = this.showAxes;
    if (this.label) this.label.visible = this.showLabel && this.showBounds;
  }

  private makeLabel(text: string): THREE.Sprite {
    const c = document.createElement('canvas');
    const ctx = c.getContext('2d')!;
    const font = '600 28px system-ui, sans-serif';
    ctx.font = font;
    const w = Math.ceil(ctx.measureText(text).width) + 24, h = 44;
    c.width = w; c.height = h;
    ctx.font = font;
    ctx.fillStyle = 'rgba(20,23,28,0.78)';
    ctx.beginPath();
    ctx.roundRect(0, 0, w, h, 10);
    ctx.fill();
    ctx.fillStyle = '#ffd54a';
    ctx.textBaseline = 'middle';
    ctx.fillText(text, 12, h / 2 + 1);
    const tex = new THREE.CanvasTexture(c);
    tex.colorSpace = THREE.NoColorSpace;
    const sp = new THREE.Sprite(new THREE.SpriteMaterial({ map: tex, depthTest: false, transparent: true }));
    sp.renderOrder = 20;
    this.labelAspect = w / h;
    return sp;
  }

  // ---------------------------------------------------------------------------------------------- camera

  /** Where the camera must go to frame the content from direction `dir` (default: the current one). */
  private computeFit(dir?: Vec3): { target: THREE.Vector3; dir: THREE.Vector3; dist: number; near: number; far: number; minD: number; maxD: number } {
    const d = this.data;
    const has = !!d && d.quadCount > 0;
    const min = this.override ? this.override.min : has ? d!.bounds.min : [0, 0, 0];
    const max = this.override ? this.override.max : has ? d!.bounds.max : [8, 8, 8];
    const center = new THREE.Vector3((min[0] + max[0]) / 2, (min[1] + max[1]) / 2, (min[2] + max[2]) / 2);
    const radius = Math.max(1, 0.5 * Math.hypot(max[0] - min[0], max[1] - min[1], max[2] - min[2]));
    const v = new THREE.Vector3();
    if (dir) v.set(dir[0], dir[1], dir[2]);
    else v.copy(this.camera.position).sub(this.controls.target);
    if (v.lengthSq() < 1e-6) v.set(1, 0.8, 1.2);
    v.normalize();
    const fovV = THREE.MathUtils.degToRad(this.camera.fov);
    const fovH = 2 * Math.atan(Math.tan(fovV / 2) * this.camera.aspect);
    const dist = (radius / Math.sin(Math.min(fovV, fovH) / 2)) * 1.05;
    // the orthographic mode is a very narrow lens far away, so every distance limit scales with it
    const k = this.lensScale();
    return {
      target: center, dir: v, dist,
      near: Math.max(0.02, radius * 0.01 * k), far: Math.max(200, radius * 60) * k,
      minD: Math.max(0.5, radius * 0.02) * k, maxD: radius * 30 * k,
    };
  }

  /** Frame the content (or the default area when empty), keeping the current view direction unless `dir` is given. */
  fitToContent(dir?: Vec3): void {
    const f = this.computeFit(dir);
    this.viewAnim = null; this.aim = null;
    this.controls.target.copy(f.target);
    this.camera.position.copy(f.target).addScaledVector(f.dir, f.dist);
    this.camera.near = f.near;
    this.camera.far = f.far;
    this.camera.updateProjectionMatrix();
    this.controls.minDistance = f.minD;
    this.controls.maxDistance = f.maxD;
    this.controls.update();
    this.invalidate();
  }

  // ---- animated camera moves (View menu presets, ViewCube clicks, quick turns)

  private viewAnim: { t0: number; dur: number; from: OrbitPose; to: OrbitPose; fromTarget: THREE.Vector3; toTarget: THREE.Vector3 } | null = null;
  static readonly VIEW_ANIM_MS = 240;

  /** Current camera position relative to the orbit target as spherical angles (for the ViewCube and quick turns). */
  getPose(): OrbitPose {
    const o = this.camera.position.clone().sub(this.controls.target);
    return poseFromOffset(o.x, o.y, o.z);
  }

  /** Fly to `to` (and `toTarget`, default the current target) with the preset easing; instant when `ms` is 0 or motion is reduced. */
  private animatePose(to: OrbitPose, toTarget?: THREE.Vector3, ms = VoxelView.VIEW_ANIM_MS): void {
    const reduce = typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;
    this.viewAnim = { t0: performance.now(), dur: reduce ? 0 : ms, from: this.getPose(), to, fromTarget: this.controls.target.clone(), toTarget: toTarget ?? this.controls.target.clone() };
    this.invalidate();
  }

  /** Smooth version of fitToContent(dir): same framing, eased transition. */
  animateToDir(dir: Vec3): void {
    const f = this.computeFit(dir);
    this.camera.near = f.near;
    this.camera.far = f.far;
    this.camera.updateProjectionMatrix();
    this.controls.minDistance = f.minD;
    this.controls.maxDistance = f.maxD;
    this.animatePose(poseFromOffset(f.dir.x, f.dir.y, f.dir.z), f.target);
    this.viewAnim!.to.dist = f.dist;
  }

  /** Orbit around the vertical axis by quarter turns (smooth), keeping distance, tilt and target. */
  quickTurn(quarters: number): void { this.animatePose(quickTurn(this.getPose(), quarters)); }

  /** Orbit by a pixel drag (immediate; cancels any running move). */
  orbitByPixels(dx: number, dy: number): void {
    this.viewAnim = null;
    const p = dragPose(this.getPose(), dx, dy);
    const o = offsetFromPose(p);
    this.camera.position.set(this.controls.target.x + o[0], this.controls.target.y + o[1], this.controls.target.z + o[2]);
    this.controls.update();
    this.invalidate();
  }

  private aim: { t0: number; dur: number; from: THREE.Vector3; to: THREE.Vector3 } | null = null;

  /** Where Fit would aim: the middle of the content (what "orbit around everything" pivots on). */
  contentCenter(): Vec3 {
    const t = this.computeFit().target;
    return [t.x, t.y, t.z];
  }

  /** Turns the orbit pivot to `to` (eased); the camera stays where it is and re-aims, so orbiting now circles that point. */
  aimAt(to: Vec3, ms = 240): void {
    const reduce = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
    this.aim = { t0: performance.now(), dur: reduce ? 0 : ms, from: this.controls.target.clone(), to: new THREE.Vector3(to[0], to[1], to[2]) };
    this.invalidate();
  }

  private stepAim(): boolean {
    const a = this.aim;
    if (!a) return false;
    const t = a.dur <= 0 ? 1 : Math.min(1, (performance.now() - a.t0) / a.dur);
    this.controls.target.copy(a.from).lerp(a.to, easeOutCubic(t));
    if (t >= 1) this.aim = null;
    return true;
  }

  private stepViewAnim(): boolean {
    const a = this.viewAnim;
    if (!a) return false;
    const t = a.dur <= 0 ? 1 : Math.min(1, (performance.now() - a.t0) / a.dur);
    const e = easeOutCubic(t);
    const p = lerpPose(a.from, a.to, e);
    this.controls.target.copy(a.fromTarget).lerp(a.toTarget, e);
    const o = offsetFromPose(p);
    this.camera.position.set(this.controls.target.x + o[0], this.controls.target.y + o[1], this.controls.target.z + o[2]);
    if (t >= 1) this.viewAnim = null;
    return true;
  }

  /** how much farther the camera sits than with the normal lens (1 = perspective) */
  private lensScale(): number {
    return Math.tan(THREE.MathUtils.degToRad(PERSPECTIVE_FOV) / 2) / Math.tan(THREE.MathUtils.degToRad(this.camera.fov) / 2);
  }

  /** true while the view is orthographic */
  get orthographic(): boolean { return this.camera.fov < PERSPECTIVE_FOV; }

  /**
   * Perspective / orthographic. Orthographic is the same camera with a very narrow lens moved back, so picking, gizmos,
   * fit, orbit and zoom-to-cursor keep working unchanged. The framing (what is in view) stays the same.
   */
  setOrthographic(on: boolean): void {
    if (on === this.orthographic) return;
    const before = this.lensScale();
    this.camera.fov = on ? ORTHO_FOV : PERSPECTIVE_FOV;
    const ratio = this.lensScale() / before;
    const off = this.camera.position.clone().sub(this.controls.target).multiplyScalar(ratio);
    this.camera.position.copy(this.controls.target).add(off);
    this.camera.near *= ratio;
    this.camera.far *= ratio;
    this.controls.minDistance *= ratio;
    this.controls.maxDistance *= ratio;
    this.camera.updateProjectionMatrix();
    this.controls.update();
    this.invalidate();
  }

  // ---------------------------------------------------------------------------------------------- navigation

  /** mouse mapping: classic = left orbit, right pan, middle dolly. blender = middle orbit, Shift+middle pan, wheel zoom (left selects) */
  private nav: 'classic' | 'blender' = 'classic';
  private navSculpting = false;
  get navigation(): 'classic' | 'blender' { return this.nav; }
  /** Sculpt editing remaps the mouse itself; it (or the app) tells the view so a navigation change keeps that mapping. */
  setSculptNav(editing: boolean): void { this.navSculpting = editing; this.applyNav(); }
  setNavigation(mode: 'classic' | 'blender'): void { this.nav = mode; this.applyNav(); }
  /** the mapping the current navigation preset wants (-1 = button unused); sculpt editing remaps the classic one */
  navButtons(): { LEFT: number; MIDDLE: number; RIGHT: number } {
    if (this.nav === 'blender') return { LEFT: -1, MIDDLE: THREE.MOUSE.ROTATE, RIGHT: -1 };
    if (this.navSculpting) return { LEFT: -1, MIDDLE: THREE.MOUSE.PAN, RIGHT: THREE.MOUSE.ROTATE };
    return { LEFT: THREE.MOUSE.ROTATE, MIDDLE: THREE.MOUSE.DOLLY, RIGHT: THREE.MOUSE.PAN };
  }
  private applyNav(): void {
    const mb = this.controls.mouseButtons as { LEFT: number; MIDDLE: number; RIGHT: number };
    Object.assign(mb, this.navButtons());
  }

  /** Smooth by default; `animate = false` jumps (screenshots / contact sheets need the final camera at once). */
  setViewPreset(p: ViewPreset, animate = true): void {
    const dirs: Record<ViewPreset, Vec3> = {
      iso: [1, 0.8, 1.2], top: [0, 1, 0.0001], bottom: [0, -1, 0.0001], front: [0, 0, 1], back: [0, 0, -1], left: [-1, 0, 0], right: [1, 0, 0],
    };
    if (animate) this.animateToDir(dirs[p]); else this.fitToContent(dirs[p]);
  }

  // ---------------------------------------------------------------------------------------------- picking

  /** The voxel under a client-space pixel position, or null. Honours the slice. */
  pick(clientX: number, clientY: number): PickInfo | null {
    if (this.pickOverride) return this.pickOverride(clientX, clientY);
    const d = this.data;
    if (!d || d.quadCount === 0) return null;
    const r = this.canvas.getBoundingClientRect();
    if (r.width === 0 || r.height === 0) return null;
    const ndc = new THREE.Vector2(((clientX - r.left) / r.width) * 2 - 1, -(((clientY - r.top) / r.height) * 2 - 1));
    this.raycaster.setFromCamera(ndc, this.camera);
    const o = this.raycaster.ray.origin, dir = this.raycaster.ray.direction;
    const range: VoxelRange | null = this.clipPlanes.length ? { min: this.sliceMin, max: this.sliceMax } : null;
    const h = raycastVoxels(d, o.x, o.y, o.z, dir.x, dir.y, dir.z, range);
    if (!h) return null;
    const isLabel = d.idKind === 'label';
    return {
      x: h.x, y: h.y, z: h.z, nx: h.nx, ny: h.ny, nz: h.nz, id: h.id,
      label: isLabel ? h.id - 2 : null,
      state: !isLabel && this.palette ? (this.palette[h.id] ?? null) : null,
      distance: h.t,
    };
  }

  /** Outline a voxel (world coordinates), or null to hide. Also used by hover. */
  setHighlight(v: { x: number; y: number; z: number } | null): void {
    if (v) this.highlight.position.set(v.x + 0.5, v.y + 0.5, v.z + 0.5);
    this.highlight.visible = !!v;
    this.invalidate();
  }

  private onPointerDown = (e: PointerEvent): void => {
    this.viewAnim = null;
    this.downX = e.clientX; this.downY = e.clientY; this.downT = performance.now();
    this.dragging = true;
    if (this.hoverHighlight) this.setHighlight(null);
  };

  private onPointerUp = (e: PointerEvent): void => {
    const moved = Math.hypot(e.clientX - this.downX, e.clientY - this.downY);
    const wasClick = this.dragging && e.button === 0 && moved < 5 && performance.now() - this.downT < 500;
    this.dragging = false;
    if (wasClick && this.onPick) this.onPick(this.pick(e.clientX, e.clientY), e);
  };

  private onPointerMove = (e: PointerEvent): void => {
    if (this.dragging || e.buttons !== 0) return;
    if (!this.hoverHighlight && !this.onHover) return;
    const p = this.pick(e.clientX, e.clientY);
    const key = p ? `${p.x},${p.y},${p.z},${p.nx},${p.ny},${p.nz}` : '';
    if (key === this.lastHoverKey) return;
    this.lastHoverKey = key;
    if (this.hoverHighlight) this.setHighlight(p);
    this.onHover?.(p);
  };

  private onPointerLeave = (): void => {
    this.dragging = false;
    if (this.lastHoverKey === '') return;
    this.lastHoverKey = '';
    if (this.hoverHighlight) this.setHighlight(null);
    this.onHover?.(null);
  };

  // ---------------------------------------------------------------------------------------------- frame loop

  resize(): void {
    if (this.disposed) return;
    const w = this.canvas.clientWidth, h = this.canvas.clientHeight;
    if (w === 0 || h === 0) return;
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    this.renderer.setSize(w, h, false);
    this.camera.aspect = w / h;
    this.camera.updateProjectionMatrix();
    this.invalidate();
  }

  /** Request a redraw (coalesced to one per animation frame). */
  invalidate = (): void => {
    if (this.raf || this.disposed) return;
    this.raf = requestAnimationFrame(this.frame);
  };

  /** Held fly keys: x = strafe right, y = up, z = forward (each -1..0..1). Set by the UI (WASD, Space/Shift or Q/E). */
  readonly fly = { x: 0, y: 0, z: 0, fast: false };
  private flyLast = 0;
  private flyVec = new THREE.Vector3();
  private flyRight = new THREE.Vector3();

  /** Move camera and orbit target together along the view, speed scaled by distance to the target. */
  private flyStep(): boolean {
    const f = this.fly;
    if (!f.x && !f.y && !f.z) { this.flyLast = 0; return false; }
    const now = performance.now();
    const dt = this.flyLast ? Math.min(0.1, (now - this.flyLast) / 1000) : 1 / 60;
    this.flyLast = now;
    const dist = this.camera.position.distanceTo(this.controls.target);
    const speed = Math.max(4, dist * 0.9) * (f.fast ? 3 : 1) * dt;
    const fwd = this.flyVec;
    this.camera.getWorldDirection(fwd);
    fwd.y = 0;
    if (fwd.lengthSq() < 1e-6) { fwd.copy(this.camera.up).applyQuaternion(this.camera.quaternion); fwd.y = 0; }
    fwd.normalize();
    const right = this.flyRight.crossVectors(fwd, this.camera.up).normalize();
    const d = new THREE.Vector3().addScaledVector(fwd, f.z).addScaledVector(right, f.x);
    d.y += f.y;
    d.multiplyScalar(speed);
    this.camera.position.add(d);
    this.controls.target.add(d);
    return true;
  }

  private frame = (): void => {
    this.raf = 0;
    if (this.disposed) return;
    const flying = this.flyStep();
    const animating = this.stepViewAnim() || this.stepAim();
    const moving = this.controls.update();
    this.render();
    if (moving || flying || animating) this.invalidate();
    else this.scheduleEnvFrame();
  };

  /** Drifting clouds: ~30 fps, only while the canvas is shown, the tab is visible and motion is not reduced. */
  private scheduleEnvFrame(): void {
    if (this.envTimer || !this.env.animating || this.reduceMotion?.matches) return;
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return;
    if (!this.canvas.isConnected || this.canvas.offsetParent === null || this.canvas.clientWidth === 0) return;
    this.envTimer = window.setTimeout(() => { this.envTimer = 0; this.invalidate(); }, 33);
  }

  /** back to a visible tab: one frame restarts the cloud clock */
  private onVisibility = (): void => { if (document.visibilityState === 'visible') this.invalidate(); };

  /** Draw immediately. Returns the CPU time spent submitting, in ms. */
  render(): number {
    const t0 = performance.now();
    this.beforeRender?.();
    if (this.label?.visible) {
      // constant on-screen size: 22 px tall
      const dist = this.camera.position.distanceTo(this.label.position);
      const h = this.canvas.clientHeight || 1;
      const s = (dist * 2 * Math.tan(THREE.MathUtils.degToRad(this.camera.fov) / 2) * 22) / h;
      this.label.scale.set(s * this.labelAspect, s, 1);
    }
    this.env.update(this.camera);
    this.renderer.render(this.scene, this.camera);
    if (this.afterRenderChecks()) this.renderer.render(this.scene, this.camera);
    return performance.now() - t0;
  }

  /**
   * A shader the GPU refuses (old drivers) must not leave a black view: once each program has run, check it and fall
   * back (flat background / normal colours) with a console warning. True when something changed and a redraw is due.
   */
  private afterRenderChecks(): boolean {
    let again = this.env.checkProgram(this.renderer);
    if (this.clay && !this.clayChecked && !this.clayFailed && this.mesh?.material === this.clayMaterial) {
      const prog = (this.renderer.properties.get(this.clayMaterial) as { currentProgram?: { diagnostics?: { runnable: boolean; programLog?: string } } }).currentProgram;
      if (prog) {
        this.clayChecked = true;
        if (prog.diagnostics && !prog.diagnostics.runnable) {
          this.clayFailed = true;
          console.warn('Shapewright: the clay view shader did not compile; showing normal colours.', prog.diagnostics.programLog ?? '');
          this.mesh.material = this.meshMaterial();
          again = true;
        }
      }
    }
    return again;
  }

  /** Orbit the camera for `frames` animation frames and report timing (rAF-paced, so capped by the display rate). */
  benchmark(frames = 120): Promise<{ frames: number; avgFrameMs: number; avgCpuMs: number; fps: number }> {
    return new Promise((resolve) => {
      let n = 0, cpu = 0;
      const start = performance.now();
      const step = (): void => {
        const a = 0.02;
        const p = this.camera.position.clone().sub(this.controls.target);
        const x = p.x * Math.cos(a) - p.z * Math.sin(a), z = p.x * Math.sin(a) + p.z * Math.cos(a);
        this.camera.position.set(this.controls.target.x + x, this.camera.position.y, this.controls.target.z + z);
        this.camera.lookAt(this.controls.target);
        cpu += this.render();
        if (++n < frames && !this.disposed) requestAnimationFrame(step);
        else {
          const el = performance.now() - start;
          this.controls.update();
          this.invalidate();
          resolve({ frames: n, avgFrameMs: el / n, avgCpuMs: cpu / n, fps: (n * 1000) / el });
        }
      };
      requestAnimationFrame(step);
    });
  }

  dispose(): void {
    if (this.disposed) return;
    this.disposed = true;
    if (this.raf) cancelAnimationFrame(this.raf);
    this.raf = 0;
    if (this.envTimer) clearTimeout(this.envTimer);
    this.envTimer = 0;
    if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', this.onVisibility);
    this.resizeObserver?.disconnect();
    this.canvas.removeEventListener('pointerdown', this.onPointerDown);
    this.canvas.removeEventListener('pointermove', this.onPointerMove);
    this.canvas.removeEventListener('pointerup', this.onPointerUp);
    this.canvas.removeEventListener('pointerleave', this.onPointerLeave);
    this.controls.removeEventListener('change', this.invalidate);
    this.controls.dispose();
    this.disposeMesh();
    for (const o of [this.bboxHelper, this.gridHelper, this.axesHelper, this.label, this.highlight]) if (o) disposeObject(o);
    this.hlTex?.dispose();
    this.flatMaterial.dispose();
    this.texMaterial.dispose();
    this.clayMaterial.dispose();
    this.clayPalTex?.dispose();
    this.env.dispose();
    this.edgeMaterial.dispose();
    this.renderer.dispose();
    this.data = null;
    this.source = null;
  }
}

function disposeObject(o: THREE.Object3D): void {
  o.traverse((c) => {
    const m = c as THREE.Mesh;
    m.geometry?.dispose();
    const mat = m.material as THREE.Material | THREE.Material[] | undefined;
    for (const x of Array.isArray(mat) ? mat : mat ? [mat] : []) {
      (x as THREE.SpriteMaterial).map?.dispose();
      x.dispose();
    }
  });
}

/** GPU geometry of a worker mesh (positions relative to `data.origin`). */
function geometryOf(data: MeshData): THREE.BufferGeometry {
  const g = new THREE.BufferGeometry();
  g.setAttribute('position', new THREE.BufferAttribute(data.positions, 3));
  g.setAttribute('color', new THREE.BufferAttribute(data.colors, 4, true));
  if (data.uvs) g.setAttribute('uv', new THREE.BufferAttribute(data.uvs, 2));
  g.setAttribute('bid', new THREE.BufferAttribute(data.vertexIds ?? new Uint16Array(data.vertexCount), 1));
  g.setIndex(new THREE.BufferAttribute(data.indices, 1));
  const bb = new THREE.Box3(
    new THREE.Vector3(data.bounds.min[0] - data.origin[0], data.bounds.min[1] - data.origin[1], data.bounds.min[2] - data.origin[2]),
    new THREE.Vector3(data.bounds.max[0] - data.origin[0], data.bounds.max[1] - data.origin[1], data.bounds.max[2] - data.origin[2]),
  );
  g.boundingBox = bb;
  g.boundingSphere = bb.getBoundingSphere(new THREE.Sphere());
  return g;
}
