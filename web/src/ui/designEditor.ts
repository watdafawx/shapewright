// 2D slot-grid editor for the designers: zoom / pan canvas with crisp cells, brush, fill, eraser, eyedropper,
// mirror modes and a grid toggle. It paints straight into the DesignerModel and tells the host when something changed.

import { EMPTY } from '../designers';
import { clamp, h, icon } from './dom';
import { MIRRORS, SLOT_NAMES, slotName, type DesignerModel, type MirrorMode, type PaintTool } from './designerState';

const TOOLS: { id: PaintTool; label: string; key: string; icon: string; title: string }[] = [
  { id: 'brush', label: 'Brush', key: 'B', icon: 'edit', title: 'Brush (B). Drag to paint with the active slot.' },
  { id: 'fill', label: 'Fill', key: 'G', icon: 'bucket', title: 'Fill bucket (G). Fills the connected area.' },
  { id: 'eraser', label: 'Eraser', key: 'E', icon: 'eraser', title: 'Eraser (E). Makes cells empty.' },
  { id: 'eyedropper', label: 'Pick', key: 'I', icon: 'pipette', title: 'Eyedropper (I, or Alt+click). Picks the slot under the cursor.' },
];

const hex = (c: number): string => `#${(c & 0xffffff).toString(16).padStart(6, '0')}`;

export interface EditorHost {
  model: DesignerModel;
  /** 0xRRGGBB for a slot (average colour of its block) */
  colorOf(slot: number): number;
  /** a stroke changed the grid */
  onEdit(): void;
  onUndo(): void;
  onRedo(): void;
}

export class DesignEditor {
  readonly el = h('div', { class: 'dz-editor', tabindex: -1 });
  private canvas = h('canvas', { class: 'dz-canvas', tabindex: 0, 'aria-label': 'Slot grid editor. Click or drag to paint. Wheel zooms, middle or right drag pans.' });
  private status = h('div', { class: 'dz-status muted' });
  private toolBtns = new Map<PaintTool, HTMLButtonElement>();
  private sizeBtns: HTMLButtonElement[] = [];
  private mirrorBtns = new Map<MirrorMode, HTMLButtonElement>();
  private slotBtns: HTMLButtonElement[] = [];
  private gridBtn!: HTMLButtonElement;
  private undoBtn!: HTMLButtonElement;
  private redoBtn!: HTMLButtonElement;
  private ctx2d: CanvasRenderingContext2D;
  private img = document.createElement('canvas');
  private imgKey = '';
  /** slot whose cells are emphasised while its swatch is hovered (everything else is dimmed) */
  private highlight: number | null = null;
  private dim = document.createElement('canvas');

  tool: PaintTool = 'brush';
  brush = 1;
  mirror: MirrorMode = 'full';
  slot = 1;
  grid = true;

  private scale = 12;
  private offX = 0;
  private offY = 0;
  private cssW = 0;
  private cssH = 0;
  private needFit = true;
  private raf = 0;
  private hover: { x: number; y: number } | null = null;
  private painting = false;
  private panning: { x: number; y: number; ox: number; oy: number } | null = null;
  private last: { x: number; y: number } | null = null;
  private spaceDown = false;

  constructor(private host: EditorHost) {
    this.ctx2d = this.canvas.getContext('2d')!;
    this.el.append(this.buildBar(), h('div', { class: 'dz-area' }, this.canvas), this.status);
    new ResizeObserver(() => this.resize()).observe(this.canvas);
    this.bindPointer();
    this.el.addEventListener('keydown', (e) => this.onKey(e));
    this.el.addEventListener('keyup', (e) => { if (e.key === ' ') this.spaceDown = false; });
    this.syncBar();
  }

  // ---------------------------------------------------------------------------------------------- toolbar

  private buildBar(): HTMLElement {
    const mk = (cls: string, ...c: (Node | string)[]): HTMLElement => h('div', { class: cls }, ...c);
    const tools = mk('tb-group', ...TOOLS.map((t) => {
      const b = h('button', { class: 'btn tb toggle', type: 'button', title: t.title, 'aria-pressed': 'false', onClick: () => this.setTool(t.id) }, icon(t.icon, 14), h('span', { class: 'lbl' }, t.label));
      this.toolBtns.set(t.id, b);
      return b;
    }));
    const sizes = mk('tb-group', h('span', { class: 'tb-cap', title: 'Brush size' }, 'Size'), ...[1, 2, 3, 4, 5].map((n) => {
      const b = h('button', { class: 'btn tb toggle sq', type: 'button', title: `Brush size ${n} ( [ and ] )`, 'aria-pressed': 'false', onClick: () => { this.brush = n; this.syncBar(); this.schedule(); } }, String(n));
      this.sizeBtns.push(b);
      return b;
    }));
    const mirrors = mk('tb-group', h('span', { class: 'tb-cap', title: 'Paint mirrored copies at the same time' }, 'Mirror'), ...MIRRORS.map((m) => {
      const b = h('button', { class: 'btn tb toggle', type: 'button', title: m.title, 'aria-pressed': 'false', onClick: () => { this.mirror = m.id; this.syncBar(); } }, m.label);
      this.mirrorBtns.set(m.id, b);
      return b;
    }));
    const slots = mk('tb-group', ...SLOT_NAMES.map((name, i) => {
      const sw = h('span', { class: 'sw-chip' });
      const b = h('button', { class: 'btn tb toggle slot', type: 'button', title: `${name} (${i + 1})`, 'aria-pressed': 'false', onClick: () => { this.slot = i; if (this.tool === 'eraser' || this.tool === 'eyedropper') this.tool = 'brush'; this.syncBar(); } }, sw, h('span', { class: 'lbl' }, name));
      b.addEventListener('pointerenter', () => this.setHighlight(i));
      b.addEventListener('pointerleave', () => this.setHighlight(null));
      b.addEventListener('focus', () => this.setHighlight(i));
      b.addEventListener('blur', () => this.setHighlight(null));
      this.slotBtns.push(b);
      return b;
    }));
    this.gridBtn = h('button', { class: 'btn tb toggle', type: 'button', title: 'Show the cell grid (T)', 'aria-pressed': 'true', onClick: () => { this.grid = !this.grid; this.syncBar(); this.schedule(); } }, icon('grid', 14), h('span', { class: 'lbl' }, 'Grid'));
    this.undoBtn = h('button', { class: 'btn tb icon', type: 'button', title: 'Undo (Ctrl+Z)', 'aria-label': 'Undo', onClick: () => this.host.onUndo() }, icon('undo', 14));
    this.redoBtn = h('button', { class: 'btn tb icon', type: 'button', title: 'Redo (Ctrl+Y)', 'aria-label': 'Redo', onClick: () => this.host.onRedo() }, icon('redo', 14));
    const fit = h('button', { class: 'btn tb icon', type: 'button', title: 'Fit the grid to the editor', 'aria-label': 'Fit', onClick: () => { this.fit(); } }, icon('fit', 14));
    return h('div', { class: 'dz-bar' }, tools, sizes, mirrors, slots, mk('tb-group', this.gridBtn, fit, this.undoBtn, this.redoBtn));
  }

  private syncBar(): void {
    for (const [id, b] of this.toolBtns) b.setAttribute('aria-pressed', String(id === this.tool));
    this.sizeBtns.forEach((b, i) => b.setAttribute('aria-pressed', String(i + 1 === this.brush)));
    const wall = this.host.model.tab === 'wall';
    for (const [id, b] of this.mirrorBtns) {
      b.setAttribute('aria-pressed', String(id === this.mirror));
      b.disabled = wall && (id === 'quad' || id === 'full');
    }
    this.slotBtns.forEach((b, i) => {
      b.setAttribute('aria-pressed', String(i === this.slot && this.tool !== 'eraser'));
      (b.firstChild as HTMLElement).style.background = hex(this.host.colorOf(i));
    });
    this.gridBtn.setAttribute('aria-pressed', String(this.grid));
    this.undoBtn.disabled = !this.host.model.canUndo;
    this.redoBtn.disabled = !this.host.model.canRedo;
  }

  /** Emphasise the cells of one slot (null clears). Used by the slot swatches in this bar and in the side panel. */
  setHighlight(slot: number | null): void {
    if (slot === this.highlight) return;
    this.highlight = slot;
    this.schedule();
  }

  private updateDim(): void {
    const d = this.host.model.design;
    if (this.dim.width !== d.width || this.dim.height !== d.height) { this.dim.width = d.width; this.dim.height = d.height; }
    const c = this.dim.getContext('2d')!;
    const data = c.createImageData(d.width, d.height);
    const px = new Uint32Array(data.data.buffer);
    const shade = 0x99000000; // 60% black, ABGR
    for (let i = 0; i < d.slots.length; i++) px[i] = d.slots[i] === this.highlight ? 0 : shade;
    c.putImageData(data, 0, 0);
  }

  setTool(t: PaintTool): void { this.tool = t; this.syncBar(); this.updateCursor(); }

  // ---------------------------------------------------------------------------------------------- view

  /** Call after the model changed (new design, tab switch, undo, slot colours). */
  refresh(): void {
    const wall = this.host.model.tab === 'wall';
    if (wall && (this.mirror === 'quad' || this.mirror === 'full')) this.mirror = 'x';
    this.imgKey = '';
    this.syncBar();
    this.schedule();
  }

  /** a new design with another size: refit */
  refit(): void { this.needFit = true; this.schedule(); }

  fit(): void {
    const d = this.host.model.design;
    const w = this.cssW, hh = this.cssH;
    if (w < 10 || hh < 10) { this.needFit = true; return; }
    let s = Math.min((w - 24) / d.width, (hh - 24) / d.height);
    if (s >= 4) s = Math.floor(s);
    this.scale = clamp(s, 1, 64);
    this.offX = (w - d.width * this.scale) / 2;
    this.offY = (hh - d.height * this.scale) / 2;
    this.needFit = false;
    this.schedule();
  }

  private resize(): void {
    const r = this.canvas.getBoundingClientRect();
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    this.cssW = r.width; this.cssH = r.height;
    this.canvas.width = Math.max(1, Math.round(r.width * dpr));
    this.canvas.height = Math.max(1, Math.round(r.height * dpr));
    if (this.needFit) this.fit(); else this.schedule();
  }

  private schedule(): void {
    if (this.raf) return;
    this.raf = requestAnimationFrame(() => { this.raf = 0; this.draw(); });
  }

  private updateImage(): void {
    const d = this.host.model.design;
    const key = `${d.width}x${d.height}`;
    if (this.img.width !== d.width || this.img.height !== d.height) { this.img.width = d.width; this.img.height = d.height; }
    const c = this.img.getContext('2d')!;
    const data = c.createImageData(d.width, d.height);
    const px = new Uint32Array(data.data.buffer);
    const table = [0, 1, 2, 3, 4, 5].map((s) => { const col = this.host.colorOf(s); return (0xff000000 | ((col & 0xff) << 16) | (col & 0xff00) | ((col >> 16) & 0xff)) >>> 0; });
    for (let i = 0; i < d.slots.length; i++) { const s = d.slots[i]; px[i] = s === EMPTY ? 0 : table[s]; }
    c.putImageData(data, 0, 0);
    this.imgKey = key;
  }

  private draw(): void {
    const g = this.ctx2d;
    const d = this.host.model.design;
    const dpr = this.canvas.width / Math.max(1, this.cssW);
    g.setTransform(dpr, 0, 0, dpr, 0, 0);
    g.clearRect(0, 0, this.cssW, this.cssH);
    this.updateImage();
    const s = this.scale, W = d.width * s, H = d.height * s;
    // checker behind empty cells
    g.save();
    g.beginPath(); g.rect(this.offX, this.offY, W, H); g.clip();
    const cs = Math.max(4, Math.min(s, 8));
    g.fillStyle = getComputedStyle(this.canvas).getPropertyValue('--surface-2') || '#1f242c';
    g.fillRect(this.offX, this.offY, W, H);
    g.fillStyle = getComputedStyle(this.canvas).getPropertyValue('--surface-3') || '#272d37';
    for (let y = 0; y * cs < H; y++) for (let x = (y & 1); x * cs < W; x += 2) g.fillRect(this.offX + x * cs, this.offY + y * cs, cs, cs);
    g.imageSmoothingEnabled = false;
    g.drawImage(this.img, 0, 0, d.width, d.height, this.offX, this.offY, W, H);
    if (this.highlight !== null) { this.updateDim(); g.drawImage(this.dim, 0, 0, d.width, d.height, this.offX, this.offY, W, H); }
    if (this.grid && s >= 6) {
      g.lineWidth = 1;
      for (let i = 0; i <= d.width; i++) {
        g.strokeStyle = i % 5 === 0 ? 'rgba(0,0,0,.38)' : 'rgba(0,0,0,.18)';
        const x = Math.round(this.offX + i * s) + 0.5;
        g.beginPath(); g.moveTo(x, this.offY); g.lineTo(x, this.offY + H); g.stroke();
      }
      for (let i = 0; i <= d.height; i++) {
        g.strokeStyle = i % 5 === 0 ? 'rgba(0,0,0,.38)' : 'rgba(0,0,0,.18)';
        const y = Math.round(this.offY + i * s) + 0.5;
        g.beginPath(); g.moveTo(this.offX, y); g.lineTo(this.offX + W, y); g.stroke();
      }
    }
    // mirror axes
    if (this.mirror !== 'none') {
      g.strokeStyle = 'rgba(255, 200, 61, .85)'; g.lineWidth = 1; g.setLineDash([5, 4]);
      const mx = this.offX + W / 2, my = this.offY + H / 2;
      g.beginPath(); g.moveTo(mx, this.offY); g.lineTo(mx, this.offY + H); g.stroke();
      if (this.mirror !== 'x' && d.kind !== 'wall') { g.beginPath(); g.moveTo(this.offX, my); g.lineTo(this.offX + W, my); g.stroke(); }
      if (this.mirror === 'full' && d.kind !== 'wall' && d.width === d.height) {
        g.beginPath(); g.moveTo(this.offX, this.offY); g.lineTo(this.offX + W, this.offY + H); g.moveTo(this.offX + W, this.offY); g.lineTo(this.offX, this.offY + H); g.stroke();
      }
      g.setLineDash([]);
    }
    g.restore();
    g.strokeStyle = 'rgba(128,128,128,.8)'; g.lineWidth = 1;
    g.strokeRect(this.offX - 0.5, this.offY - 0.5, W + 1, H + 1);
    // brush footprint
    if (this.hover && (this.tool === 'brush' || this.tool === 'eraser')) {
      const r = Math.floor(this.brush / 2), n = this.brush;
      g.strokeStyle = this.tool === 'eraser' ? '#ff6b6b' : '#ffffff'; g.lineWidth = 2;
      g.strokeRect(this.offX + (this.hover.x - r) * s + 1, this.offY + (this.hover.y - r) * s + 1, n * s - 2, n * s - 2);
      g.strokeStyle = '#000000'; g.lineWidth = 1;
      g.strokeRect(this.offX + (this.hover.x - r) * s + 0.5, this.offY + (this.hover.y - r) * s + 0.5, n * s - 1, n * s - 1);
    } else if (this.hover && this.hover.x >= 0 && this.hover.y >= 0 && this.hover.x < d.width && this.hover.y < d.height) {
      g.strokeStyle = '#ffffff'; g.lineWidth = 2;
      g.strokeRect(this.offX + this.hover.x * s + 1, this.offY + this.hover.y * s + 1, s - 2, s - 2);
    }
    this.syncStatus();
  }

  private syncStatus(): void {
    const m = this.host.model, d = m.design;
    const where = this.hover && this.hover.x >= 0 && this.hover.y >= 0 && this.hover.x < d.width && this.hover.y < d.height
      ? `Cell ${this.hover.x}, ${this.hover.y}: ${(() => { const v = d.slots[this.hover.y * d.width + this.hover.x]; return v === EMPTY ? 'empty' : slotName(v); })()}`
      : 'Hover a cell';
    this.status.textContent = `${d.width} × ${d.height}   ·   ${where}   ·   zoom ${Math.round(this.scale * 100) / 100}×`;
  }

  // ---------------------------------------------------------------------------------------------- input

  private cellAt(e: { clientX: number; clientY: number }): { x: number; y: number } {
    const r = this.canvas.getBoundingClientRect();
    return { x: Math.floor((e.clientX - r.left - this.offX) / this.scale), y: Math.floor((e.clientY - r.top - this.offY) / this.scale) };
  }

  private updateCursor(): void {
    this.canvas.style.cursor = this.panning ? 'grabbing' : this.spaceDown ? 'grab' : this.tool === 'eyedropper' ? 'copy' : 'crosshair';
  }

  private bindPointer(): void {
    const c = this.canvas;
    c.addEventListener('contextmenu', (e) => e.preventDefault());
    c.addEventListener('pointerdown', (e) => {
      c.focus();
      c.setPointerCapture(e.pointerId);
      if (e.button === 1 || e.button === 2 || this.spaceDown) {
        this.panning = { x: e.clientX, y: e.clientY, ox: this.offX, oy: this.offY };
        this.updateCursor(); e.preventDefault();
        return;
      }
      if (e.button !== 0) return;
      const cell = this.cellAt(e);
      const tool: PaintTool = e.altKey ? 'eyedropper' : this.tool;
      this.act(tool, cell, true);
    });
    c.addEventListener('pointermove', (e) => {
      const cell = this.cellAt(e);
      if (this.panning) {
        this.offX = this.panning.ox + (e.clientX - this.panning.x);
        this.offY = this.panning.oy + (e.clientY - this.panning.y);
        this.schedule();
        return;
      }
      if (!this.hover || this.hover.x !== cell.x || this.hover.y !== cell.y) { this.hover = cell; this.schedule(); }
      if (this.painting) this.act(this.tool, cell, false);
    });
    const end = (): void => {
      if (this.panning) { this.panning = null; this.updateCursor(); }
      if (this.painting) {
        this.painting = false; this.last = null;
        this.host.model.endStroke();
        this.syncBar();
      }
    };
    c.addEventListener('pointerup', end);
    c.addEventListener('pointercancel', end);
    c.addEventListener('pointerleave', () => { if (!this.painting) { this.hover = null; this.schedule(); } });
    c.addEventListener('wheel', (e) => {
      e.preventDefault();
      const r = c.getBoundingClientRect();
      const px = e.clientX - r.left, py = e.clientY - r.top;
      const ns = clamp(this.scale * Math.pow(1.0018, -e.deltaY * (e.deltaMode === 1 ? 33 : 1)), 1, 64);
      this.offX = px - (px - this.offX) * (ns / this.scale);
      this.offY = py - (py - this.offY) * (ns / this.scale);
      this.scale = ns;
      this.schedule();
    }, { passive: false });
  }

  private act(tool: PaintTool, cell: { x: number; y: number }, first: boolean): void {
    const m = this.host.model;
    if (tool === 'eyedropper') {
      const v = m.slotAt(cell.x, cell.y);
      if (v === null) return;
      if (v === EMPTY) this.setTool('eraser'); else { this.slot = v; this.tool = this.tool === 'eyedropper' ? 'brush' : this.tool; this.syncBar(); }
      return;
    }
    const slot = tool === 'eraser' ? EMPTY : this.slot;
    if (first) { m.beginStroke(); this.painting = true; this.last = null; }
    if (tool === 'fill') {
      if (first) { m.fill(cell.x, cell.y, this.slot, this.mirror); this.host.onEdit(); this.imgKey = ''; this.schedule(); }
      return;
    }
    // dab along the line from the previous cell so quick drags leave no gaps
    const from = this.last ?? cell;
    const steps = Math.max(Math.abs(cell.x - from.x), Math.abs(cell.y - from.y), 1);
    for (let i = 1; i <= steps; i++) {
      const t = this.last ? i / steps : 1;
      m.dab(Math.round(from.x + (cell.x - from.x) * t), Math.round(from.y + (cell.y - from.y) * t), slot, this.brush, this.mirror);
      if (!this.last) break;
    }
    this.last = cell;
    this.host.onEdit();
    this.imgKey = '';
    this.schedule();
  }

  private onKey(e: KeyboardEvent): void {
    if (e.ctrlKey || e.metaKey || e.altKey) return;
    const k = e.key.toLowerCase();
    let handled = true;
    if (k === 'b') this.setTool('brush');
    else if (k === 'g') this.setTool('fill');
    else if (k === 'e') this.setTool('eraser');
    else if (k === 'i') this.setTool('eyedropper');
    else if (k === 't') { this.grid = !this.grid; this.syncBar(); this.schedule(); }
    else if (k === '[') { this.brush = Math.max(1, this.brush - 1); this.syncBar(); this.schedule(); }
    else if (k === ']') { this.brush = Math.min(5, this.brush + 1); this.syncBar(); this.schedule(); }
    else if (/^[1-5]$/.test(k)) { this.slot = Number(k) - 1; if (this.tool === 'eraser' || this.tool === 'eyedropper') this.tool = 'brush'; this.syncBar(); }
    else if (k === ' ') { this.spaceDown = true; this.updateCursor(); }
    else if (k === 'f') this.fit();
    else handled = false;
    if (handled) { e.preventDefault(); e.stopPropagation(); }
  }
}
