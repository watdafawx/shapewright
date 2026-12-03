// Port of WallDesigner.java. Preserve Java RNG calls and iteration order.
import { Random, rows } from './support';
import { wallStyles, extraWallStyles } from './types';
import type { WallConfig } from './types';
import { generateWallExtra, carveDoorwayExtra, applyBattlementsExtra } from './wallExtra';
type Rows = Int32Array[];
const EMPTY = -1, BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4;
export function generateWallRows(cfg: WallConfig): Rows {
  let w = cfg.width, h = cfg.height;
  let single = rows(h, w);
  let rng = new Random(BigInt(cfg.seed) * 0x9e3779b97f4a7c15n + BigInt(wallStyles.indexOf(cfg.style)) * 31n);
  switch (cfg.style) {
    case 'MEDIEVAL_BAY': {
      medievalBay(single, cfg);
      break;
    }
    case 'GOTHIC_ARCH': {
      gothicArch(single, cfg);
      break;
    }
    case 'CASTLE_WALL': {
      castleWall(single, cfg);
      break;
    }
    case 'CLASSICAL': {
      classical(single, cfg);
      break;
    }
    case 'TIMBER_FRAME': {
      timberFrame(single, cfg);
      break;
    }
    case 'RANDOM': {
      randomFacade(single, cfg, rng);
      break;
    }
    default: {
      generateWallExtra(single, cfg);
      break;
    }
  }
  if (cfg.doorway) {
    if (extraWallStyles.includes(cfg.style)) carveDoorwayExtra(single);
    else carveDoorway(single, Math.trunc(w / 2), h);
  }
  if (cfg.battlements && cfg.style !== 'RUINED_WALL') {
    if (extraWallStyles.includes(cfg.style)) applyBattlementsExtra(single);
    else applyBattlements(single);
  }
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
function carveDoorway(g: Rows, cx: number, h: number): void {
  let w = g[0].length;
  let halfW = Math.max(1, Math.min(2, Math.trunc((w - 4) / 4)));
  let doorTop = Math.max(3, h - Math.max(4, Math.trunc(h / 3)));
  carveArchWindow(g, cx, doorTop, h - 1, halfW, false, true);
}
function fill(g: Rows, v: number): void {
  for (let y = 0; y < g.length; y++)
    for (let x = 0; x < g[0].length; x++)
      g[y][x] = v;
}
function medievalBay(g: Rows, cfg: WallConfig): void {
  let h = g.length, w = g[0].length, cx = Math.trunc(w / 2);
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
        g[y][x] = (y >= h - plinthH) ? TRIM : TRIM;
      if (y == 0)
        g[y][x] = PRIMARY;
      else if (y == corniceY)
        g[y][x] = TRIM;
    }
  }
  let winW = Math.max(1, Math.trunc((w - 6) / 2));
  let winTop = corniceY + 2;
  let winBot = h - plinthH - 2;
  carveArchWindow(g, cx, winTop, winBot, winW, false, cfg.openWindow);
}
function gothicArch(g: Rows, cfg: WallConfig): void {
  let h = g.length, w = g[0].length, cx = Math.trunc(w / 2);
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
  let winW = Math.max(2, Math.trunc((w - 6) / 2));
  carveArchWindow(g, cx, 2, h - 4, winW, true, cfg.openWindow);
  if (winW >= 2) {
    for (let y = 4; y <= h - 4; y++)
      g[y][cx] = TRIM;
  }
}
function castleWall(g: Rows, cfg: WallConfig): void {
  let h = g.length, w = g[0].length, cx = Math.trunc(w / 2);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      let course = (y % 3 == 0);
      g[y][x] = course ? SECONDARY : BASE;
      if (x == 0 || x == w - 1)
        g[y][x] = PRIMARY;
      if (y >= h - 2)
        g[y][x] = PRIMARY;
      if (y == 1)
        g[y][x] = (x % 2 == 0) ? TRIM : PRIMARY;
      if (y == 0)
        g[y][x] = PRIMARY;
    }
  }
  let slitTop = Math.max(3, Math.trunc(h / 3));
  let slitBot = Math.min(h - 4, Math.trunc((h * 2) / 3) + 1);
  let slitVal = cfg.openWindow ? EMPTY : ACCENT;
  for (let y = slitTop; y <= slitBot; y++) {
    g[y][cx] = slitVal;
    if (cx - 1 >= 2)
      g[y][cx - 1] = TRIM;
    if (cx + 1 <= w - 3)
      g[y][cx + 1] = TRIM;
  }
  let mid = Math.trunc((slitTop + slitBot) / 2);
  if (cx - 1 >= 2)
    g[mid][cx - 1] = slitVal;
  if (cx + 1 <= w - 3)
    g[mid][cx + 1] = slitVal;
}
function classical(g: Rows, cfg: WallConfig): void {
  let h = g.length, w = g[0].length, cx = Math.trunc(w / 2);
  fill(g, BASE);
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (y == 0)
        g[y][x] = PRIMARY;
      else if (y == 1)
        g[y][x] = (x % 3 == 0) ? ACCENT : TRIM;
      else if (y == 2)
        g[y][x] = PRIMARY;
      else if (y >= h - 2)
        g[y][x] = (y == h - 2) ? TRIM : PRIMARY;
      if (y >= 2 && y < h - 2 && (x == 1 || x == 2 || x == w - 2 || x == w - 3)) {
        g[y][x] = (x == 1 || x == w - 2) ? PRIMARY : SECONDARY;
      }
    }
  }
  let nw = Math.max(1, Math.trunc((w - 8) / 2));
  if (nw >= 1)
    carveArchWindow(g, cx, 4, h - 4, nw, false, cfg.openWindow);
}
function timberFrame(g: Rows, cfg: WallConfig): void {
  let h = g.length, w = g[0].length, cx = Math.trunc(w / 2);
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
  let winW = Math.max(1, Math.trunc((w - 6) / 2));
  let winTop = Math.max(2, midBeam - 2);
  let winBot = Math.min(h - baseH - 2, midBeam + 2);
  let glass = cfg.openWindow ? EMPTY : ACCENT;
  for (let y = winTop - 1; y <= winBot + 1; y++) {
    for (let x = cx - winW - 1; x <= cx + winW + 1; x++) {
      if (y < 1 || y >= h - baseH || x < 1 || x >= w - 1)
        continue;
      let frame = (y == winTop - 1 || y == winBot + 1 || x == cx - winW - 1 || x == cx + winW + 1);
      if (frame)
        g[y][x] = TRIM;
      else if (x == cx || y == midBeam)
        g[y][x] = PRIMARY;
      else
        g[y][x] = glass;
    }
  }
}
function randomFacade(g: Rows, cfg: WallConfig, rng: Random): void {
  let h = g.length, w = g[0].length, cx = Math.trunc(w / 2);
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
        g[y][x] = ((x & 1) == 0) ? ACCENT : TRIM;
    }
  }
  let winW = Math.max(1, Math.min(Math.trunc((w - pilasterW * 2 - 4) / 2), 1 + rng.nextInt(4)));
  let winTop = topBand + 1 + rng.nextInt(2);
  let winBot = Math.max(winTop + 2, h - plinthH - 2);
  carveArchWindow(g, cx, winTop, winBot, winW, pointed, cfg.openWindow);
}
function carveArchWindow(g: Rows, cx: number, top: number, bot: number, halfW: number, pointed: boolean, open: boolean): void {
  let h = g.length, w = g[0].length;
  if (bot <= top + 1 || halfW < 1)
    return;
  let springY = Math.min(bot, top + halfW + (pointed ? 1 : 0));
  let fillVal = open ? EMPTY : ACCENT;
  for (let y = top - 1; y <= bot + 1; y++) {
    for (let x = cx - halfW - 1; x <= cx + halfW + 1; x++) {
      if (y < 0 || y >= h || x < 0 || x >= w)
        continue;
      let dx = Math.abs(x - cx);
      let inside;
      let border;
      if (y >= springY && y <= bot) {
        inside = dx <= halfW;
        border = dx == halfW + 1;
      }
      else if (y < springY && y >= top) {
        let t = (springY - y) / Math.max(1, springY - top);
        let maxDx = pointed ? halfW * (1.0 - t) : halfW * Math.sqrt(Math.max(0, 1.0 - t * t));
        inside = dx <= maxDx + 0.15;
        border = !inside && dx <= maxDx + 1.25;
      }
      else {
        inside = false;
        border = (y == bot + 1 && dx <= halfW + 1) || (y == top - 1 && dx <= 1);
      }
      if (inside)
        g[y][x] = fillVal;
      else if (border)
        g[y][x] = TRIM;
    }
  }
}
function applyBattlements(g: Rows): void {
  let w = g[0].length;
  for (let x = 0; x < w; x++) {
    if ((x % 3) == 1 && x > 0 && x < w - 1)
      g[0][x] = EMPTY;
    else
      g[0][x] = PRIMARY;
  }
}
