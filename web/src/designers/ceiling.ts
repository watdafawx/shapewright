// Port of CeilingDesigner.java. Preserve Java RNG calls and iteration order.
import { Random, rows } from './support';
import { ceilingStyles } from './types';
import type { CeilingConfig } from './types';
import { generateCeilingExtra } from './ceilingExtra';
type Rows = Int32Array[];
const EMPTY = -1, BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4;
export function generateCeilingRows(cfg: CeilingConfig): {
  grid: Rows;
  relief: Rows;
} {
  let w = cfg.width, d = cfg.depth;
  let grid = rows(d, w);
  let relief = rows(d, w);
  let rng = new Random(BigInt(cfg.seed) * 0x9e3779b97f4a7c15n + BigInt(ceilingStyles.indexOf(cfg.style)) * 37n + BigInt(cfg.complexity));
  switch (cfg.style) {
    case 'COFFERED': {
      coffered(grid, relief, cfg);
      break;
    }
    case 'RIBBED_VAULT': {
      ribbedVault(grid, relief, cfg);
      break;
    }
    case 'DOME': {
      dome(grid, relief, cfg);
      break;
    }
    case 'CHANDELIER': {
      chandelier(grid, relief, cfg, rng);
      break;
    }
    case 'TIMBER_BEAMS': {
      timberBeams(grid, relief, cfg);
      break;
    }
    case 'SKYLIGHT': {
      skylight(grid, relief, cfg);
      break;
    }
    default: {
      generateCeilingExtra(grid, relief, cfg);
      break;
    }
  }
  if (cfg.border) {
    for (let z = 0; z < d; z++) {
      for (let x = 0; x < w; x++) {
        if (x == 0 || z == 0 || x == w - 1 || z == d - 1) {
          grid[z][x] = TRIM;
          relief[z][x] = Math.min(1, cfg.depthLayers - 1);
        }
      }
    }
  }
  if (cfg.depthLayers <= 1) {
    for (let z = 0; z < d; z++) {
      for (let x = 0; x < w; x++)
        relief[z][x] = 0;
    }
  }
  return { grid, relief };
}
function coffered(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  let d = g.length, w = g[0].length;
  let cell = Math.max(4, 9 - cfg.complexity);
  let drop = cfg.depthLayers - 1;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let lx = x % cell;
      let lz = z % cell;
      let beam = (lx == 0 || lz == 0 || x == w - 1 || z == d - 1);
      let step = (lx == 1 || lz == 1 || lx == cell - 1 || lz == cell - 1);
      let center = (lx == Math.trunc(cell / 2) && lz == Math.trunc(cell / 2));
      if (beam) {
        g[z][x] = (lx == 0 && lz == 0) ? PRIMARY : TRIM;
        rel[z][x] = drop;
      }
      else if (center) {
        g[z][x] = ACCENT;
        rel[z][x] = 0;
      }
      else if (step) {
        g[z][x] = SECONDARY;
        rel[z][x] = Math.max(0, drop - 1);
      }
      else {
        g[z][x] = BASE;
        rel[z][x] = 0;
      }
    }
  }
}
function ribbedVault(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  let d = g.length, w = g[0].length;
  let cx = Math.trunc(w / 2), cz = Math.trunc(d / 2);
  let maxDrop = cfg.depthLayers - 1;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let dx = (x - cx) / (cx + 0.5);
      let dz = (z - cz) / (cz + 0.5);
      let r = Math.hypot(dx, dz);
      let ax = Math.abs(dx), az = Math.abs(dz);
      let onCardinal = Math.abs(x - cx) <= 0 || Math.abs(z - cz) <= 0;
      let onDiag = Math.abs(ax - az) < (0.09 + 0.015 * cfg.complexity);
      let onOuter = ax > 0.88 || az > 0.88;
      if (Math.abs(x - cx) <= 1 && Math.abs(z - cz) <= 1) {
        g[z][x] = ACCENT;
        rel[z][x] = maxDrop;
      }
      else if (onCardinal || onDiag || onOuter) {
        g[z][x] = (onOuter ? PRIMARY : TRIM);
        rel[z][x] = maxDrop;
      }
      else {
        let webRel = maxDrop >= 2 && r < 0.65 ? -1 : 0;
        g[z][x] = ((Math.abs(x - cx) + Math.abs(z - cz)) % 4 == 0) ? SECONDARY : BASE;
        rel[z][x] = webRel;
      }
    }
  }
}
function dome(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  let d = g.length, w = g[0].length;
  let cx = Math.trunc(w / 2), cz = Math.trunc(d / 2);
  let maxStep = cfg.depthLayers - 1;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let dx = (x - cx) / (cx + 0.5);
      let dz = (z - cz) / (cz + 0.5);
      let r = Math.hypot(dx, dz);
      if (r < 0.14) {
        g[z][x] = ACCENT;
        rel[z][x] = -maxStep;
      }
      else if (r < 0.22) {
        g[z][x] = TRIM;
        rel[z][x] = -maxStep;
      }
      else if (r < 0.52) {
        let ang = Math.atan2(dz, dx);
        let spokes = 4 + cfg.complexity * 2;
        let rib = Math.abs(Math.sin(ang * spokes / 2.0)) < 0.14;
        g[z][x] = rib ? TRIM : PRIMARY;
        rel[z][x] = -(maxStep > 0 ? 1 : 0);
      }
      else if (r < 0.80) {
        g[z][x] = r > 0.72 ? TRIM : SECONDARY;
        rel[z][x] = 0;
      }
      else {
        g[z][x] = BASE;
        rel[z][x] = maxStep > 0 ? 1 : 0;
      }
    }
  }
}
function chandelier(g: Rows, rel: Rows, cfg: CeilingConfig, rng: Random): void {
  let d = g.length, w = g[0].length;
  let cx = Math.trunc(w / 2), cz = Math.trunc(d / 2);
  let drop = cfg.depthLayers;
  let phase = rng.nextDouble() * Math.PI;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let dx = (x - cx) / (cx + 0.5);
      let dz = (z - cz) / (cz + 0.5);
      let r = Math.hypot(dx, dz);
      let ang = Math.atan2(dz, dx);
      if (r < 0.10) {
        g[z][x] = ACCENT;
        rel[z][x] = drop;
      }
      else if (r < 0.24) {
        let arm = Math.abs(Math.sin(ang * 4 + phase)) < 0.22;
        g[z][x] = arm ? TRIM : PRIMARY;
        rel[z][x] = Math.max(1, drop - 1);
      }
      else if (Math.abs(r - 0.34) < 0.06) {
        g[z][x] = (Math.cos(ang * 8) > 0.3) ? ACCENT : TRIM;
        rel[z][x] = Math.min(1, drop - 1);
      }
      else if (r < 0.62) {
        let petal = Math.cos(ang * (4 + cfg.complexity * 2));
        g[z][x] = petal > 0.35 ? SECONDARY : BASE;
        rel[z][x] = 0;
      }
      else if (Math.abs(r - 0.78) < 0.05) {
        g[z][x] = TRIM;
        rel[z][x] = Math.min(1, drop - 1);
      }
      else {
        g[z][x] = BASE;
        rel[z][x] = 0;
      }
    }
  }
}
function timberBeams(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  let d = g.length, w = g[0].length;
  let spacing = Math.max(3, 7 - cfg.complexity);
  let drop = cfg.depthLayers - 1;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let mainBeam = (z % spacing == 0);
      let crossBeam = (x % (spacing * 2) == 0);
      if (mainBeam && crossBeam) {
        g[z][x] = ACCENT;
        rel[z][x] = drop;
      }
      else if (mainBeam) {
        g[z][x] = PRIMARY;
        rel[z][x] = drop;
      }
      else if (crossBeam) {
        g[z][x] = TRIM;
        rel[z][x] = Math.max(0, drop - 1);
      }
      else {
        g[z][x] = ((x + z) % 2 == 0 && cfg.complexity >= 4) ? SECONDARY : BASE;
        rel[z][x] = 0;
      }
    }
  }
}
function skylight(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  let d = g.length, w = g[0].length;
  let cx = Math.trunc(w / 2), cz = Math.trunc(d / 2);
  let openW = Math.max(2, Math.trunc(w / 4));
  let openD = Math.max(2, Math.trunc(d / 4));
  let drop = cfg.depthLayers - 1;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let ax = Math.abs(x - cx), az = Math.abs(z - cz);
      if (ax < openW && az < openD) {
        if (ax == 0 || az == 0) {
          g[z][x] = TRIM;
          rel[z][x] = 0;
        }
        else {
          g[z][x] = EMPTY;
          rel[z][x] = 0;
        }
      }
      else if (ax == openW && az <= openD || az == openD && ax <= openW) {
        g[z][x] = PRIMARY;
        rel[z][x] = drop;
      }
      else if (ax == openW + 2 && az == openD + 2) {
        g[z][x] = ACCENT;
        rel[z][x] = 0;
      }
      else if (ax <= openW + 2 && az <= openD + 2) {
        g[z][x] = SECONDARY;
        rel[z][x] = 0;
      }
      else {
        g[z][x] = BASE;
        rel[z][x] = 0;
      }
    }
  }
}
