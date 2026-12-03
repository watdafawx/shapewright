// Shape icons: each shape's default form drawn as a tiny isometric voxel picture (cells come from the worker).

const SIZE = 40; // css px; drawn at 2x
const TOP = [214, 232, 255], LEFT = [138, 164, 205], RIGHT = [100, 124, 166];

type Listener = (type: string, url: string) => void;

export class Thumbs {
  private urls = new Map<string, string>();
  private listeners = new Set<Listener>();
  get(type: string): string | undefined { return this.urls.get(type); }
  onReady(fn: Listener): void { this.listeners.add(fn); }

  set(type: string, cells: Int32Array): void {
    const url = draw(cells);
    if (!url) return;
    this.urls.set(type, url);
    for (const l of this.listeners) l(type, url);
  }
}

function draw(cells: Int32Array): string | null {
  const n = cells.length / 3;
  if (n === 0) return null;
  // thin out huge shapes: the icon is 40 px wide anyway
  const stride = n > 6000 ? Math.ceil(n / 6000) : 1;
  const idx: number[] = [];
  for (let i = 0; i < n; i += stride) idx.push(i);
  // iso projection: screen x = (x - z), screen y = (x + z)/2 - y
  let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
  for (const i of idx) {
    const x = cells[i * 3], y = cells[i * 3 + 1], z = cells[i * 3 + 2];
    const sx = x - z, sy = (x + z) / 2 - y;
    if (sx < minX) minX = sx; if (sx > maxX) maxX = sx;
    if (sy < minY) minY = sy; if (sy > maxY) maxY = sy;
  }
  const w = maxX - minX + 2, hgt = maxY - minY + 2.5;
  const px = SIZE * 2 - 6;
  const s = Math.min(px / w, px / hgt);
  const c = document.createElement('canvas');
  c.width = c.height = SIZE * 2;
  const g = c.getContext('2d');
  if (!g) return null;
  const ox = (SIZE * 2 - w * s) / 2 - minX * s + s, oy = (SIZE * 2 - hgt * s) / 2 - minY * s + s * 1.2;
  // far to near: ascending x + y + z
  idx.sort((a, b) => (cells[a * 3] + cells[a * 3 + 1] + cells[a * 3 + 2]) - (cells[b * 3] + cells[b * 3 + 1] + cells[b * 3 + 2]));
  const rgb = (a: number[], k: number): string => `rgb(${a[0] * k | 0},${a[1] * k | 0},${a[2] * k | 0})`;
  const big = s > 3;
  for (const i of idx) {
    const x = cells[i * 3], y = cells[i * 3 + 1], z = cells[i * 3 + 2];
    const cx = ox + (x - z) * s, cy = oy + ((x + z) / 2 - y) * s;
    const k = 0.8 + 0.2 * Math.min(1, Math.max(0, (y - 0) / 24));
    if (!big) {
      g.fillStyle = rgb(TOP, 0.85 * k);
      g.fillRect(cx - s, cy - s, s * 2, s * 1.6);
      continue;
    }
    const hx = s, hy = s / 2;
    // top
    g.fillStyle = rgb(TOP, k);
    g.beginPath(); g.moveTo(cx, cy - s); g.lineTo(cx + hx, cy - s + hy); g.lineTo(cx, cy - s + 2 * hy); g.lineTo(cx - hx, cy - s + hy); g.closePath(); g.fill();
    // left (+z)
    g.fillStyle = rgb(LEFT, k);
    g.beginPath(); g.moveTo(cx - hx, cy - s + hy); g.lineTo(cx, cy - s + 2 * hy); g.lineTo(cx, cy + hy + hy); g.lineTo(cx - hx, cy + hy); g.closePath(); g.fill();
    // right (+x)
    g.fillStyle = rgb(RIGHT, k);
    g.beginPath(); g.moveTo(cx + hx, cy - s + hy); g.lineTo(cx, cy - s + 2 * hy); g.lineTo(cx, cy + hy + hy); g.lineTo(cx + hx, cy + hy); g.closePath(); g.fill();
  }
  return c.toDataURL('image/png');
}
