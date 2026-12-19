// Port of WallDesigner.java. Preserve Java RNG calls and iteration order.
import { Random, rows } from './support';
import { wallStyles, extraWallStyles } from './types';
import type { WallConfig } from './types';
import { generateWallExtra, carveDoorwayExtra, applyBattlementsExtra } from './wallExtra';
type Rows = Int32Array[];
const EMPTY = -1, BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4;
/** Narrowest and widest bay, in blocks (WallDesigner.MIN_BAY / MAX_BAY). */
export const MIN_BAY = 5, MAX_BAY = 35;
export function generateWallRows(cfg: WallConfig): Rows {
  if (extraWallStyles.includes(cfg.style))
    return generateWallExtraRows(cfg);
  let w = cfg.width, h = cfg.height;
  let plain = bay(cfg, false);
  let doored = cfg.doorway ? bay(cfg, true) : plain;
  if (cfg.bays <= 1)
    return doored;
  // Bays share their edge pilaster column; the door is in the middle bay (the two middle bays if even)
  let step = Math.max(1, w - 1);
  let totalW = step * cfg.bays + 1;
  let multi = rows(h, totalW);
  for (let b = 0; b < cfg.bays; b++) {
    let hasDoor = cfg.doorway && (cfg.bays % 2 == 1 ? b == Math.trunc(cfg.bays / 2) : (b == cfg.bays / 2 - 1 || b == cfg.bays / 2));
    let src = hasDoor ? doored : plain;
    let ox = b * step;
    for (let y = 0; y < h; y++)
      multi[y].set(src[y], ox);
  }
  return multi;
}
/** Web-only styles: one bay with its own door and battlements, tiled as is. */
function generateWallExtraRows(cfg: WallConfig): Rows {
  let w = cfg.width, h = cfg.height;
  let single = rows(h, w);
  generateWallExtra(single, cfg);
  if (cfg.doorway)
    carveDoorwayExtra(single);
  if (cfg.battlements && cfg.style !== 'RUINED_WALL')
    applyBattlementsExtra(single);
  if (cfg.bays <= 1)
    return single;
  let step = Math.max(1, w - 1);
  let totalW = step * cfg.bays + 1;
  let multi = rows(h, totalW);
  for (let b = 0; b < cfg.bays; b++) {
    let ox = b * step;
    for (let y = 0; y < h; y++) {
      multi[y].set(single[y], ox);
    }
  }
  return multi;
}
/** One finished bay: the style, then the door (in place of its window) if asked, then battlements. */
function bay(cfg: WallConfig, withDoor: boolean): Rows {
  let w = cfg.width, h = cfg.height;
  let g = styled(cfg, !withDoor);
  if (withDoor)
    carveDoorway(g);
  // The edge pilasters are the style's own whatever opening is cut beside them
  let ref = styled(cfg, false);
  for (let y = 0; y < h; y++) {
    g[y][0] = ref[y][0];
    g[y][w - 1] = ref[y][w - 1];
  }
  if (cfg.battlements)
    applyBattlements(g);
  return g;
}
function styled(cfg: WallConfig, window: boolean): Rows {
  let g = rows(cfg.height, cfg.width);
  let rng = new Random(BigInt(cfg.seed) * 0x9e3779b97f4a7c15n + BigInt(wallStyles.indexOf(cfg.style)) * 31n);
  switch (cfg.style) {
    case 'MEDIEVAL_BAY': {
      medievalBay(g, cfg, window);
      break;
    }
    case 'GOTHIC_ARCH': {
      gothicArch(g, cfg, window);
      break;
    }
    case 'CASTLE_WALL': {
      castleWall(g, cfg, window);
      break;
    }
    case 'CLASSICAL': {
      classical(g, cfg, window);
      break;
    }
    case 'TIMBER_FRAME': {
      timberFrame(g, cfg, window);
      break;
    }
    case 'RANDOM': {
      randomFacade(g, cfg, rng, window);
      break;
    }
  }
  return g;
}
export function reliefFor(cellVal: number, depthLayers: number): number {
  if (depthLayers <= 1)
    return 0;
  if (cellVal == PRIMARY)
    return 1;
  if (cellVal == TRIM)
    return depthLayers >= 3 ? 1 : 0;
  if (cellVal == ACCENT)
    return -1;
  return 0;
}
/** Center of a side n wide, in blocks: on a block when odd, between two blocks when even. */
const center = (n: number): number => (n - 1) / 2.0;
/** Half the width of an opening k blocks each side of the middle on an odd wall (2k + 1 wide), 2k wide on an even one. */
const half = (w: number, k: number): number => (w & 1) == 1 ? k : k - 0.5;
/** Distance of block x from the nearest wall edge. */
const fromEdge = (x: number, w: number): number => Math.min(x, w - 1 - x);
function carveDoorway(g: Rows): void {
  let w = g[0].length, h = g.length;
  let k = Math.max(1, Math.min(2, Math.trunc((w - 4) / 4)));
  let doorTop = Math.max(3, h - Math.max(4, Math.trunc(h / 3)));
  carveArchWindow(g, center(w), doorTop, h - 1, half(w, k), false, true);
}
function fill(g: Rows, v: number): void {
  for (let y = 0; y < g.length; y++)
    for (let x = 0; x < g[0].length; x++)
      g[y][x] = v;
}
function medievalBay(g: Rows, cfg: WallConfig, window: boolean): void {
  let h = g.length, w = g[0].length;
  fill(g, BASE);
  let plinthH = Math.max(2, Math.trunc(h / 5));
  let corniceY = 1;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (y >= h - plinthH) {
        g[y][x] = (y == h - plinthH) ? TRIM : SECONDARY;
      }
      if (x == 0 || x == w - 1)
        g[y][x] = PRIMARY;
      else if (x == 1 || x == w - 2)
        g[y][x] = TRIM;
      if (y == 0)
        g[y][x] = PRIMARY;
      else if (y == corniceY)
        g[y][x] = TRIM;
    }
  }
  if (!window)
    return;
  let winW = Math.max(1, Math.trunc((w - 6) / 2));
  let winTop = corniceY + 2;
  let winBot = h - plinthH - 2;
  carveArchWindow(g, center(w), winTop, winBot, half(w, winW), false, cfg.openWindow);
}
function gothicArch(g: Rows, cfg: WallConfig, window: boolean): void {
  let h = g.length, w = g[0].length;
  fill(g, BASE);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (x <= 1 || x >= w - 2)
        g[y][x] = (x == 0 || x == w - 1) ? PRIMARY : TRIM;
      if (y == h - 1 || y == h - 2)
        g[y][x] = PRIMARY;
      if (y == 0)
        g[y][x] = TRIM;
    }
  }
  if (!window)
    return;
  let winW = Math.max(2, Math.trunc((w - 6) / 2));
  carveArchWindow(g, center(w), 2, h - 4, half(w, winW), true, cfg.openWindow);
  // Vertical center mullion (one block, or the two at the center of an even bay)
  for (let y = 4; y <= h - 4; y++) {
    g[y][Math.trunc((w - 1) / 2)] = TRIM;
    g[y][Math.trunc(w / 2)] = TRIM;
  }
}
function castleWall(g: Rows, cfg: WallConfig, window: boolean): void {
  let h = g.length, w = g[0].length;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      let course = (y % 3 == 0);
      g[y][x] = course ? SECONDARY : BASE;
      if (x == 0 || x == w - 1)
        g[y][x] = PRIMARY;
      if (y >= h - 2)
        g[y][x] = PRIMARY;
      if (y == 1)
        g[y][x] = (fromEdge(x, w) % 2 == 0) ? TRIM : PRIMARY;
      if (y == 0)
        g[y][x] = PRIMARY;
    }
  }
  if (!window)
    return;
  // Arrow slit in the center: one block wide, or the two center blocks of an even bay
  let sl = Math.trunc((w - 1) / 2), sr = Math.trunc(w / 2);
  let slitTop = Math.max(3, Math.trunc(h / 3));
  let slitBot = Math.min(h - 4, Math.trunc((h * 2) / 3) + 1);
  let slitVal = cfg.openWindow ? EMPTY : ACCENT;
  for (let y = slitTop; y <= slitBot; y++) {
    for (let x = sl; x <= sr; x++)
      g[y][x] = slitVal;
    if (sl - 1 >= 2)
      g[y][sl - 1] = TRIM;
    if (sr + 1 <= w - 3)
      g[y][sr + 1] = TRIM;
  }
  let mid = Math.trunc((slitTop + slitBot) / 2);
  if (sl - 1 >= 2)
    g[mid][sl - 1] = slitVal;
  if (sr + 1 <= w - 3)
    g[mid][sr + 1] = slitVal;
}
function classical(g: Rows, cfg: WallConfig, window: boolean): void {
  let h = g.length, w = g[0].length;
  fill(g, BASE);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (y == 0)
        g[y][x] = PRIMARY;
      else if (y == 1)
        g[y][x] = (fromEdge(x, w) % 3 == 0) ? ACCENT : TRIM;
      else if (y == 2)
        g[y][x] = PRIMARY;
      else if (y >= h - 2)
        g[y][x] = (y == h - 2) ? TRIM : PRIMARY;
      if (y >= 2 && y < h - 2 && (x == 1 || x == 2 || x == w - 2 || x == w - 3)) {
        g[y][x] = (x == 1 || x == w - 2) ? PRIMARY : SECONDARY;
      }
    }
  }
  if (!window)
    return;
  let nw = Math.max(1, Math.trunc((w - 8) / 2));
  carveArchWindow(g, center(w), 4, h - 4, half(w, nw), false, cfg.openWindow);
}
function timberFrame(g: Rows, cfg: WallConfig, window: boolean): void {
  let h = g.length, w = g[0].length;
  let c = center(w);
  fill(g, BASE);
  let baseH = Math.max(2, Math.trunc(h / 4));
  let midBeam = Math.trunc((h - baseH) / 2);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (y >= h - baseH) {
        g[y][x] = (y == h - baseH) ? TRIM : SECONDARY;
        continue;
      }
      let beam = (y == 0 || y == midBeam || x == 0 || x == w - 1);
      if (beam) {
        g[y][x] = TRIM;
      }
      else if (y < midBeam) {
        let dy = y;
        if (x == dy || (w - 1 - x) == dy)
          g[y][x] = PRIMARY;
      }
    }
  }
  if (!window)
    return;
  let winHalf = half(w, Math.max(1, Math.trunc((w - 6) / 2)));
  let winTop = Math.max(2, midBeam - 2);
  let winBot = Math.min(h - baseH - 2, midBeam + 2);
  let glass = cfg.openWindow ? EMPTY : ACCENT;
  for (let y = winTop - 1; y <= winBot + 1; y++) {
    for (let x = 0; x < w; x++) {
      let dx = Math.abs(x - c);
      if (dx > winHalf + 1 + 1e-9)
        continue;
      if (y < 1 || y >= h - baseH || x < 1 || x >= w - 1)
        continue;
      let frame = (y == winTop - 1 || y == winBot + 1 || dx > winHalf + 1e-9);
      if (frame)
        g[y][x] = TRIM;
      else if ((dx < 0.75 && winHalf >= 1) || y == midBeam)
        g[y][x] = PRIMARY;
      else
        g[y][x] = glass;
    }
  }
}
function randomFacade(g: Rows, cfg: WallConfig, rng: Random, window: boolean): void {
  let h = g.length, w = g[0].length;
  fill(g, BASE);
  let plinthH = 1 + rng.nextInt(Math.max(1, Math.trunc(h / 4)));
  let pilasterW = 1 + rng.nextInt(2);
  let hasBeltCourse = rng.nextBoolean();
  let beltY = plinthH + Math.trunc((h - plinthH) / 2);
  let pointed = rng.nextBoolean();
  let hasFrieze = rng.nextBoolean();
  let topBand = hasFrieze ? 2 : 1;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (y >= h - plinthH)
        g[y][x] = (y == h - plinthH) ? TRIM : SECONDARY;
      if (hasBeltCourse && y == h - beltY)
        g[y][x] = TRIM;
      if (x < pilasterW || x >= w - pilasterW)
        g[y][x] = (x == 0 || x == w - 1) ? PRIMARY : TRIM;
      if (y == 0)
        g[y][x] = PRIMARY;
      else if (hasFrieze && y == 1)
        g[y][x] = ((fromEdge(x, w) & 1) == 0) ? ACCENT : TRIM;
    }
  }
  let winW = Math.max(1, Math.min(Math.trunc((w - pilasterW * 2 - 4) / 2), 1 + rng.nextInt(4)));
  let winTop = topBand + 1 + rng.nextInt(2);
  let winBot = Math.max(winTop + 2, h - plinthH - 2);
  if (!window)
    return;
  carveArchWindow(g, center(w), winTop, winBot, half(w, winW), pointed, cfg.openWindow);
}
/** Carves an arched opening centered on cx; halfW is half its width (whole on an odd bay, a half number on an even one). */
function carveArchWindow(g: Rows, cx: number, top: number, bot: number, halfW: number, pointed: boolean, open: boolean): void {
  let h = g.length, w = g[0].length;
  if (bot <= top + 1 || halfW < 0.5)
    return;
  let springY = Math.min(bot, top + Math.ceil(halfW) + (pointed ? 1 : 0));
  let fillVal = open ? EMPTY : ACCENT;
  for (let y = top - 1; y <= bot + 1; y++) {
    for (let x = Math.floor(cx - halfW - 1); x <= Math.ceil(cx + halfW + 1); x++) {
      if (y < 0 || y >= h || x < 0 || x >= w)
        continue;
      let dx = Math.abs(x - cx);
      let inside;
      let border;
      if (y >= springY && y <= bot) {
        inside = dx <= halfW + 1e-9;
        border = !inside && dx <= halfW + 1 + 1e-9;
      }
      else if (y < springY && y >= top) {
        let t = (springY - y) / Math.max(1, springY - top);
        let maxDx = pointed ? halfW * (1.0 - t) : halfW * Math.sqrt(Math.max(0, 1.0 - t * t));
        inside = dx <= maxDx + 0.15;
        border = !inside && dx <= maxDx + 1.25;
      }
      else {
        inside = false;
        border = (y == bot + 1 && dx <= halfW + 1 + 1e-9) || (y == top - 1 && dx <= 1);
      }
      if (inside)
        g[y][x] = fillVal;
      else if (border)
        g[y][x] = TRIM;
    }
  }
}
/** Whether block x is a crenel: the third block counted out from the middle (odd) or the middle pair (even). */
function crenel(x: number, w: number, phase: number): boolean {
  let m = (w & 1) == 1 ? Math.abs(x - Math.trunc(w / 2)) : (x < Math.trunc(w / 2) ? Math.trunc(w / 2) - 1 - x : x - Math.trunc(w / 2));
  return m % 3 == phase;
}
/** Crenellations in the top row, mirrored about the bay's middle, merlons at both ends as near two blocks wide as fits. */
function applyBattlements(g: Rows): void {
  let w = g[0].length;
  let bestPhase = 0, bestScore = Number.MAX_SAFE_INTEGER;
  for (let phase = 0; phase < 3; phase++) {
    let lead = 1;
    while (lead < w - 1 && !crenel(lead, w, phase))
      lead++;
    let score = Math.abs(lead - 2);
    if (score < bestScore) {
      bestScore = score;
      bestPhase = phase;
    }
  }
  for (let x = 0; x < w; x++) {
    if (crenel(x, w, bestPhase) && x > 0 && x < w - 1)
      g[0][x] = EMPTY;
    else
      g[0][x] = PRIMARY;
  }
}
