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
/**
 * Positions of beam lines across a side whose blocks are 0..last: one on each wall and as many between as keep the
 * coffers near `pitch` blocks, spread evenly and mirrored (port of CeilingDesigner.fitLines).
 */
export function fitLines(last: number, pitch: number): Int32Array {
  let n = Math.max(1, Math.round(last / Math.max(2, pitch)));
  n = Math.min(n, Math.max(1, Math.trunc(last / 2)));
  if (n % 2 == 0 && (last & 1) == 1)
    n = n + 1 <= Math.trunc(last / 2) ? n + 1 : Math.max(1, n - 1);
  const pos = new Int32Array(n + 1);
  for (let i = 0; i <= Math.trunc(n / 2); i++) {
    pos[i] = Math.floor(i * last / n + 0.5);
    pos[n - i] = last - pos[i];
  }
  return pos;
}
function marks(last: number, lines: Int32Array): Uint8Array {
  const on = new Uint8Array(last + 1);
  for (const p of lines)
    on[p] = 1;
  return on;
}
function coffer(last: number, lines: Int32Array): Uint8Array {
  const on = new Uint8Array(last + 1);
  for (let i = 0; i + 1 < lines.length; i++) {
    const a = lines[i], b = lines[i + 1], m = b - a - 1;
    if (m < 1)
      continue;
    if ((m & 1) == 1) {
      on[a + 1 + Math.trunc(m / 2)] = 1;
    }
    else if (a + b == last) {
      on[a + Math.trunc(m / 2)] = 1;
      on[a + Math.trunc(m / 2) + 1] = 1;
    }
    else {
      on[a + Math.trunc(m / 2) + (a + b < last ? 0 : 1)] = 1;
    }
  }
  return on;
}
function gap(x: number, lines: Int32Array, out: Int32Array): void {
  for (let i = 0; i + 1 < lines.length; i++) {
    if (x >= lines[i] && x <= lines[i + 1]) {
      out[0] = lines[i];
      out[1] = lines[i + 1];
      return;
    }
  }
  out[0] = 0;
  out[1] = 0;
}
const midOffset = (n: number): number => (n & 1) == 1 ? 0 : 0.5;
const fold = (fromCenter: number): number => Math.floor(Math.abs(fromCenter));
function nearestCell(w: number, d: number): number {
  const cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
  return Math.hypot(midOffset(w) / (cx + 0.5), midOffset(d) / (cz + 0.5));
}
function coffered(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  const d = g.length, w = g[0].length;
  const pitch = Math.max(4, 9 - cfg.complexity);
  const drop = cfg.depthLayers - 1;
  const linesX = fitLines(w - 1, pitch), linesZ = fitLines(d - 1, pitch);
  const beamX = marks(w - 1, linesX), beamZ = marks(d - 1, linesZ);
  const lightX = coffer(w - 1, linesX), lightZ = coffer(d - 1, linesZ);
  const gx = new Int32Array(2), gz = new Int32Array(2);
  for (let z = 0; z < d; z++) {
    gap(z, linesZ, gz);
    for (let x = 0; x < w; x++) {
      gap(x, linesX, gx);
      const beam = beamX[x] == 1 || beamZ[z] == 1;
      const wide = gx[1] - gx[0] - 1 >= 5 && gz[1] - gz[0] - 1 >= 5;
      const step = wide && (x - gx[0] == 1 || gx[1] - x == 1 || z - gz[0] == 1 || gz[1] - z == 1);
      if (beam) {
        g[z][x] = (beamX[x] == 1 && beamZ[z] == 1) ? PRIMARY : TRIM;
        rel[z][x] = drop;
      }
      else if (lightX[x] == 1 && lightZ[z] == 1) {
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
  const d = g.length, w = g[0].length;
  const cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
  const maxDrop = cfg.depthLayers - 1;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      const dx = (x - cx) / (cx + 0.5);
      const dz = (z - cz) / (cz + 0.5);
      const r = Math.hypot(dx, dz);
      const ax = Math.abs(dx), az = Math.abs(dz);
      const onCardinal = Math.abs(x - cx) <= 0.5 || Math.abs(z - cz) <= 0.5;
      const onDiag = Math.abs(ax - az) < (0.09 + 0.015 * cfg.complexity);
      const onOuter = ax > 0.88 || az > 0.88;
      if (Math.abs(x - cx) <= 1 && Math.abs(z - cz) <= 1) {
        g[z][x] = ACCENT;
        rel[z][x] = maxDrop;
      }
      else if (onCardinal || onDiag || onOuter) {
        g[z][x] = (onOuter ? PRIMARY : TRIM);
        rel[z][x] = maxDrop;
      }
      else {
        const webRel = maxDrop >= 2 && r < 0.65 ? -1 : 0;
        g[z][x] = ((fold(x - cx) + fold(z - cz)) % 4 == 0) ? SECONDARY : BASE;
        rel[z][x] = webRel;
      }
    }
  }
}
function dome(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  let d = g.length, w = g[0].length;
  let cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
  let maxStep = cfg.depthLayers - 1;
  let oculus = Math.max(0.14, nearestCell(w, d) + 1e-6);
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let dx = (x - cx) / (cx + 0.5);
      let dz = (z - cz) / (cz + 0.5);
      let r = Math.hypot(dx, dz);
      if (r < oculus) {
        g[z][x] = ACCENT;
        rel[z][x] = -maxStep;
      }
      else if (r < Math.max(0.22, oculus + 0.08)) {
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
  let cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
  let drop = cfg.depthLayers;
  let phase = rng.nextDouble() < 0.5 ? 0 : Math.PI / 2;
  let core = Math.max(0.10, nearestCell(w, d) + 1e-6);
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let dx = (x - cx) / (cx + 0.5);
      let dz = (z - cz) / (cz + 0.5);
      let r = Math.hypot(dx, dz);
      let ang = Math.atan2(dz, dx);
      if (r < core) {
        g[z][x] = ACCENT;
        rel[z][x] = drop;
      }
      else if (r < Math.max(0.24, core + 0.10)) {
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
  const rafter = marks(d - 1, fitLines(d - 1, spacing));
  const purlin = marks(w - 1, fitLines(w - 1, spacing * 2));
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let mainBeam = rafter[z] == 1;
      let crossBeam = purlin[x] == 1;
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
        g[z][x] = ((fold(x - (w - 1) / 2.0) + fold(z - (d - 1) / 2.0)) % 2 == 0 && cfg.complexity >= 4) ? SECONDARY : BASE;
        rel[z][x] = 0;
      }
    }
  }
}
function opening(n: number): number {
  let k = Math.round(n * 0.44);
  if ((k & 1) != (n & 1))
    k++;
  const min = (n & 1) == 1 ? 3 : 4;
  return Math.max(min, Math.min(k, n - 2));
}
function skylight(g: Rows, rel: Rows, cfg: CeilingConfig): void {
  let d = g.length, w = g[0].length;
  let cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
  let halfX = (opening(w) - 1) / 2.0, halfZ = (opening(d) - 1) / 2.0;
  let drop = cfg.depthLayers - 1;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let ax = Math.abs(x - cx), az = Math.abs(z - cz);
      if (ax <= halfX && az <= halfZ) {
        if (ax < 0.75 || az < 0.75) {
          g[z][x] = TRIM;
          rel[z][x] = 0;
        }
        else {
          g[z][x] = EMPTY;
          rel[z][x] = 0;
        }
      }
      else if (ax == halfX + 1 && az <= halfZ + 1 || az == halfZ + 1 && ax <= halfX + 1) {
        g[z][x] = PRIMARY;
        rel[z][x] = drop;
      }
      else if (ax == halfX + 3 && az == halfZ + 3) {
        g[z][x] = ACCENT;
        rel[z][x] = 0;
      }
      else if (ax <= halfX + 3 && az <= halfZ + 3) {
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
