// Port of FloorDesigner.java. Preserve Java RNG calls and iteration order.
import { Random, rows, floorDiv, floorMod } from './support';
import { floorStyles } from './types';
import type { FloorConfig, FloorOutline } from './types';
import { composeFloor, composerOf } from './floorComposed';
type Rows = Int32Array[];
const EMPTY = -1, BASE = 0, PRIMARY = 1, SECONDARY = 2, TRIM = 3, ACCENT = 4;
/** The style's ordinal in the Java enum, which seeds the Java RNG (web indexes differ for COMPOSED, appended last). */
export function floorSeedOrdinal(style: FloorConfig['style']): number {
  return style == 'COMPOSED' ? 14 : floorStyles.indexOf(style);
}
/** Ring index from the centre: the distance rounded up, so an odd side gives ..., -1, 0, 1, ... and an even one ..., -2, -1, 1, 2, ... */
function ringIndex(fromCenter: number): number {
  return Math.trunc(Math.sign(fromCenter) * Math.ceil(Math.abs(fromCenter)));
}
export function generateFloorRows(cfg: FloorConfig): Rows {
  if (cfg.style == 'COMPOSED')
    return composeFloor(cfg, composerOf(cfg));
  let w = cfg.width;
  let d = cfg.depth;
  let halfW = Math.trunc(w / 2);
  let halfD = Math.trunc(d / 2);
  // The true centre: on a block for an odd side, between two blocks for an even one
  let midX = (w - 1) / 2.0, midZ = (d - 1) / 2.0;
  let grid = rows(d, w);
  let rng = new Random(BigInt(cfg.seed) * 0x9e3779b97f4a7c15n + BigInt(floorSeedOrdinal(cfg.style)) * 31n + BigInt(cfg.complexity));
  let freq1 = 1.0 + rng.nextDouble() * 1.5;
  let freq2 = 2.0 + rng.nextDouble() * 2.5;
  let phase = rng.nextDouble() * Math.PI * 2;
  let ringPos = 0.42 + rng.nextDouble() * 0.22;
  let petalSharp = 0.6 + rng.nextDouble() * 0.9;
  let subVariant = rng.nextInt(3);
  if (cfg.style == 'PROCEDURAL') {
    generateProcedural(grid, cfg, rng);
    if (cfg.border)
      applyBorder(grid);
    return grid;
  }
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let dx = (x - midX) / (midX + 0.5);
      let dz = (z - midZ) / (midZ + 0.5);
      if (!inOutline(cfg.outline, dx, dz, cfg.symmetry)) {
        grid[z][x] = EMPTY;
        continue;
      }
      switch (cfg.style) {
        case 'MANDALA': {
          grid[z][x] = mandala(dx, dz, cfg, freq1, freq2, phase, ringPos, petalSharp);
          break;
        }
        case 'FLORAL': {
          grid[z][x] = floral(dx, dz, ringIndex(x - midX), ringIndex(z - midZ), Math.min(halfW, halfD), cfg, freq1, phase, subVariant);
          break;
        }
        case 'SUNBURST': {
          grid[z][x] = sunburst(dx, dz, cfg, petalSharp, phase);
          break;
        }
        case 'CRESCENT': {
          grid[z][x] = crescent(dx, dz, cfg, subVariant);
          break;
        }
        case 'COMPASS': {
          grid[z][x] = compass(dx, dz, cfg);
          break;
        }
        case 'ORNATE_TILE': {
          grid[z][x] = ornateTile(x, z, cfg, subVariant);
          break;
        }
        case 'MEDALLION': {
          grid[z][x] = medallion(dx, dz, x, z, cfg);
          break;
        }
        case 'LABYRINTH': {
          grid[z][x] = labyrinth(dx, dz, ringIndex(x - midX), ringIndex(z - midZ), Math.min(halfW, halfD), cfg);
          break;
        }
        case 'ROSE_WINDOW': {
          grid[z][x] = roseWindow(dx, dz, cfg, freq1);
          break;
        }
        case 'GRADIENT': {
          grid[z][x] = gradient(dx, dz, x, z, cfg, subVariant);
          break;
        }
        case 'HERRINGBONE': {
          grid[z][x] = herringbone(x, z, cfg);
          break;
        }
        case 'PARQUET': {
          grid[z][x] = parquet(x, z, cfg);
          break;
        }
        case 'RUG_RUNNER': {
          grid[z][x] = rugRunner(dx, dz, x, z, w, d, cfg);
          break;
        }
      }
    }
  }
  if (cfg.border) {
    applyBorder(grid);
  }
  return grid;
}
export function inOutline(outline: FloorOutline, dx: number, dz: number, symmetry: number): boolean {
  let ax = Math.abs(dx), az = Math.abs(dz);
  let r = Math.hypot(dx, dz);
  switch (outline) {
    case 'SQUARE': {
      return ax <= 1.0 && az <= 1.0;
    }
    case 'CIRCLE': {
      return r <= 1.0;
    }
    case 'OCTAGON': {
      return ax <= 1.0 && az <= 1.0 && (ax + az) <= 1.42;
    }
    case 'DIAMOND': {
      return (ax + az) <= 1.02;
    }
    case 'QUATREFOIL': {
      let lobe = 0.50;
      let rad = 0.52;
      let inLobe = Math.hypot(dx - lobe, dz) <= rad || Math.hypot(dx + lobe, dz) <= rad
        || Math.hypot(dx, dz - lobe) <= rad || Math.hypot(dx, dz + lobe) <= rad;
      return inLobe || (ax + az) <= 0.78;
    }
    case 'SCALLOPED': {
      let ang = Math.atan2(dz, dx);
      let lobes = Math.max(4, symmetry);
      let maxR = 0.84 + 0.16 * Math.abs(Math.cos(lobes * ang / 2.0));
      return r <= maxR;
    }
  }
}
function foldAngle(dx: number, dz: number, sym: number): number {
  let a = Math.atan2(dz, dx);
  if (a < 0)
    a += Math.PI * 2;
  let sector = (Math.PI * 2) / sym;
  let mod = a % sector;
  return mod > sector / 2.0 ? sector - mod : mod;
}
function mandala(dx: number, dz: number, cfg: FloorConfig, freq1: number, freq2: number, phase: number, ringPos: number, petalSharp: number): number {
  let r = Math.hypot(dx, dz);
  let sym = cfg.symmetry;
  let wa = foldAngle(dx, dz, sym);
  let normA = wa / (Math.PI / sym);
  if (r < 0.08)
    return ACCENT;
  if (r < 0.14)
    return TRIM;
  let innerPetal = 0.16 + 0.24 * Math.pow(Math.cos(normA * Math.PI * 0.5), petalSharp);
  if (r < innerPetal) {
    if (Math.abs(r - innerPetal) < 0.045)
      return TRIM;
    return normA < 0.35 ? PRIMARY : SECONDARY;
  }
  let wave = Math.sin(r * (6.0 + cfg.complexity * 2.5) * freq1 + normA * Math.PI * freq2 + phase);
  let ringDist = Math.abs(r - ringPos);
  if (ringDist < 0.055)
    return TRIM;
  if (ringDist < 0.11 + 0.04 * cfg.complexity) {
    if (wave > 0.35)
      return PRIMARY;
    if (wave < -0.35)
      return SECONDARY;
    return BASE;
  }
  let scroll = Math.cos(normA * Math.PI * (1.0 + cfg.complexity * 0.5)) * Math.sin((r - ringPos) * 10.0 * freq1);
  if (r > ringPos + 0.10) {
    if (Math.abs(normA - 0.5) < 0.10 && Math.abs(r - 0.72) < 0.08)
      return ACCENT;
    if (scroll > 0.42)
      return PRIMARY;
    if (scroll > 0.18)
      return SECONDARY;
    if (scroll < -0.55)
      return TRIM;
  }
  return BASE;
}
function floral(dx: number, dz: number, gx: number, gz: number, half: number, cfg: FloorConfig, freq1: number, phase: number, variant: number): number {
  let ax = Math.abs(dx), az = Math.abs(dz);
  let r = Math.hypot(dx, dz);
  let u = Math.max(ax, az), v = Math.min(ax, az);
  if (u > 0.86)
    return TRIM;
  if (u > 0.78 && v > 0.55)
    return ACCENT;
  if (u > 0.76)
    return (floorDiv(gx + gz, 2) & 1) == 0 ? SECONDARY : BASE;
  let wa = foldAngle(dx, dz, cfg.symmetry);
  let normA = wa / (Math.PI / cfg.symmetry);
  let flowerR = 0.22 + 0.16 * Math.cos(normA * Math.PI);
  if (r < 0.07)
    return ACCENT;
  if (r < flowerR) {
    if (r > flowerR - 0.045)
      return TRIM;
    return r < flowerR * 0.55 ? PRIMARY : SECONDARY;
  }
  let diag = Math.abs(ax - az);
  let leafWave = Math.sin((ax + az) * (5.0 + cfg.complexity * 2.0) * freq1 + phase);
  if (diag < 0.18 + 0.05 * cfg.complexity && r > 0.32 && r < 0.78) {
    if (diag < 0.045)
      return TRIM;
    return leafWave > 0 ? PRIMARY : SECONDARY;
  }
  let cornerDist = Math.hypot(ax - 0.62, az - 0.62);
  if (cornerDist < 0.14)
    return cornerDist < 0.06 ? ACCENT : PRIMARY;
  if (variant == 1 && v < 0.08 && u > 0.40 && u < 0.72)
    return SECONDARY;
  return BASE;
}
function sunburst(dx: number, dz: number, cfg: FloorConfig, sharp: number, phase: number): number {
  let r = Math.hypot(dx, dz);
  if (r < 0.09)
    return ACCENT;
  let points = cfg.symmetry;
  let wa = foldAngle(dx, dz, points);
  let normA = wa / (Math.PI / points);
  let starFactor = 0.58 + 0.42 * Math.pow(1.0 - normA, sharp);
  let scaled = r / starFactor;
  if (scaled < 0.22)
    return ACCENT;
  if (scaled < 0.40)
    return PRIMARY;
  if (scaled < 0.46)
    return TRIM;
  if (scaled < 0.66)
    return SECONDARY;
  if (scaled < 0.72)
    return TRIM;
  if (scaled < 0.90) {
    let ray = Math.sin(normA * Math.PI * (1 + cfg.complexity) + phase);
    return ray > 0.2 ? PRIMARY : BASE;
  }
  return BASE;
}
function crescent(dx: number, dz: number, cfg: FloorConfig, variant: number): number {
  let r = Math.hypot(dx, dz);
  if (r > 0.88)
    return TRIM;
  if (r > 0.78)
    return SECONDARY;
  if (r > 0.72)
    return TRIM;
  let ox = variant == 0 ? 0.18 : (variant == 1 ? -0.18 : 0.14);
  let oz = variant == 2 ? 0.14 : 0.0;
  let inOuter = r <= 0.62;
  let inInner = Math.hypot(dx - ox, dz - oz) <= 0.46;
  if (inOuter && !inInner)
    return PRIMARY;
  if (inInner) {
    let innerR = Math.hypot(dx - ox, dz - oz);
    if (innerR < 0.12 && cfg.complexity >= 3)
      return ACCENT;
    return BASE;
  }
  return SECONDARY;
}
function compass(dx: number, dz: number, cfg: FloorConfig): number {
  let r = Math.hypot(dx, dz);
  if (r < 0.08)
    return ACCENT;
  if (r < 0.14)
    return TRIM;
  let ang = Math.atan2(dz, dx);
  if (r > 0.78 && r < 0.88) {
    let sector = Math.floor((ang + Math.PI) / (Math.PI / (cfg.symmetry * 2)));
    return (sector & 1) == 0 ? TRIM : SECONDARY;
  }
  let ax = Math.abs(dx), az = Math.abs(dz);
  let onCardinal = (ax < 0.24 * (1.0 - r * 0.85) && r < 0.90) || (az < 0.24 * (1.0 - r * 0.85) && r < 0.90);
  if (onCardinal) {
    let halfSide = ax < az ? dx >= 0 : dz >= 0;
    return halfSide ? PRIMARY : SECONDARY;
  }
  let u = (dx + dz) * 0.7071, v = (dx - dz) * 0.7071;
  let au = Math.abs(u), av = Math.abs(v);
  let onDiag = (au < 0.20 * (1.0 - r * 1.1) && r < 0.68) || (av < 0.20 * (1.0 - r * 1.1) && r < 0.68);
  if (onDiag) {
    let halfSide = au < av ? u >= 0 : v >= 0;
    return halfSide ? SECONDARY : TRIM;
  }
  return BASE;
}
function ornateTile(x: number, z: number, cfg: FloorConfig, variant: number): number {
  let period = 5 + cfg.complexity * 2;
  let lx = floorMod(x, period), lz = floorMod(z, period);
  let h = Math.trunc(period / 2);
  let dx = Math.abs(lx - h), dz = Math.abs(lz - h);
  if (lx == 0 || lz == 0)
    return (lx == 0 && lz == 0) ? ACCENT : TRIM;
  if (dx + dz == 0)
    return ACCENT;
  if (dx + dz <= h - 2)
    return (dx + dz == h - 2) ? TRIM : PRIMARY;
  if (variant == 1 && (dx == h - 1 || dz == h - 1))
    return SECONDARY;
  return ((dx + dz) == h - 1) ? SECONDARY : BASE;
}
function medallion(dx: number, dz: number, x: number, z: number, cfg: FloorConfig): number {
  let r = Math.hypot(dx, dz);
  if (r < 0.09)
    return ACCENT;
  if (r < 0.28) {
    let wa = foldAngle(dx, dz, cfg.symmetry);
    return wa < (Math.PI / (cfg.symmetry * 2.0)) ? PRIMARY : SECONDARY;
  }
  if (r < 0.35)
    return TRIM;
  if (r < 0.44)
    return PRIMARY;
  if (r < 0.50)
    return TRIM;
  let tile = Math.max(2, 5 - Math.trunc(cfg.complexity / 2));
  return ((floorDiv(x + z, tile) + floorDiv(x - z, tile)) & 1) == 0 ? BASE : SECONDARY;
}
function labyrinth(dx: number, dz: number, gx: number, gz: number, half: number, cfg: FloorConfig): number {
  let ringStep = Math.max(2, 5 - Math.trunc(cfg.complexity / 2));
  let cheb = Math.max(Math.abs(gx), Math.abs(gz));
  if (cheb <= 1)
    return ACCENT;
  if (cheb == 2)
    return TRIM;
  let ringIdx = Math.trunc(cheb / ringStep);
  let onWall = (cheb % ringStep) == 0;
  if (onWall) {
    let open = (ringIdx & 1) == 0 ? Math.abs(gx) <= 1 : Math.abs(gz) <= 1;
    if (open)
      return PRIMARY;
    return TRIM;
  }
  return (ringIdx & 1) == 0 ? BASE : SECONDARY;
}
function roseWindow(dx: number, dz: number, cfg: FloorConfig, freq1: number): number {
  let r = Math.hypot(dx, dz);
  let spokes = cfg.symmetry;
  let wa = foldAngle(dx, dz, spokes);
  let normA = wa / (Math.PI / spokes);
  if (r < 0.10)
    return ACCENT;
  if (r < 0.16)
    return TRIM;
  if (Math.abs(r - 0.48) < 0.045 || Math.abs(r - 0.82) < 0.045)
    return TRIM;
  if (normA < 0.12 && r < 0.85)
    return TRIM;
  if (r < 0.48) {
    return normA > 0.45 ? PRIMARY : SECONDARY;
  }
  if (r < 0.82) {
    let arch = 0.65 + 0.14 * Math.sin(normA * Math.PI);
    if (Math.abs(r - arch) < 0.045)
      return TRIM;
    if (r < arch)
      return normA > 0.35 && normA < 0.65 && Math.abs(r - 0.62) < 0.07 ? ACCENT : PRIMARY;
    return SECONDARY;
  }
  return (Math.sin(normA * Math.PI * freq1) > 0) ? SECONDARY : BASE;
}
function gradient(dx: number, dz: number, x: number, z: number, cfg: FloorConfig, variant: number): number {
  let t = variant == 0
    ? Math.hypot(dx, dz)
    : (variant == 1 ? (dx + 1.0) * 0.5
      : (dx + dz + 2.0) * 0.25);
  let h = (Math.imul(x, 374761393) + Math.imul(z, 668265263) + Math.imul(cfg.seed, 1442695041)) | 0;
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  let jitter = (((h ^ (h >>> 16)) & 0xFF) / 255.0 - 0.5) * (0.12 + cfg.complexity * 0.04);
  let v = Math.max(0.0, Math.min(0.999, t + jitter));
  if (v < 0.20)
    return ACCENT;
  if (v < 0.42)
    return PRIMARY;
  if (v < 0.65)
    return SECONDARY;
  if (v < 0.85)
    return BASE;
  return TRIM;
}
function herringbone(x: number, z: number, cfg: FloorConfig): number {
  let len = 2 + cfg.complexity;
  let u = floorMod(x + z, len * 2);
  let v = floorMod(x - z, len * 2);
  let horiz = u < len;
  if (horiz) {
    return (v % 2 == 0) ? PRIMARY : BASE;
  }
  return (u % 2 == 0) ? SECONDARY : BASE;
}
function parquet(x: number, z: number, cfg: FloorConfig): number {
  let tile = 3 + cfg.complexity;
  let tx = floorDiv(x, tile), tz = floorDiv(z, tile);
  let lx = floorMod(x, tile), lz = floorMod(z, tile);
  if (lx == 0 && lz == 0)
    return ACCENT;
  if (lx == 0 || lz == 0)
    return TRIM;
  let flip = ((tx + tz) & 1) == 0;
  let stripe = flip ? lx : lz;
  return (stripe & 1) == 0 ? PRIMARY : SECONDARY;
}
function rugRunner(dx: number, dz: number, x: number, z: number, w: number, d: number, cfg: FloorConfig): number {
  let edge = Math.min(Math.min(x, w - 1 - x), Math.min(z, d - 1 - z));
  if (edge == 0)
    return BASE;
  if (edge == 1)
    return TRIM;
  if (edge == 2)
    return ((Math.min(x, w - 1 - x) + Math.min(z, d - 1 - z)) & 1) == 0 ? ACCENT : SECONDARY;
  if (edge == 3)
    return TRIM;
  let r = Math.hypot(dx, dz);
  if (r < 0.10)
    return ACCENT;
  if (r < 0.24)
    return TRIM;
  if (r < 0.42) {
    let wa = foldAngle(dx, dz, cfg.symmetry);
    return wa < (Math.PI / (cfg.symmetry * 2.0)) ? SECONDARY : PRIMARY;
  }
  return PRIMARY;
}
function generateProcedural(grid: Rows, cfg: FloorConfig, rng: Random): void {
  let d = grid.length;
  let w = grid[0].length;
  let halfW = (w - 1) / 2.0;
  let halfD = (d - 1) / 2.0;
  let sym = cfg.symmetry;
  let fieldType = rng.nextInt(4);
  let fieldScale = 2 + rng.nextInt(3);
  let layerCount = Math.min(4, 1 + cfg.complexity);
  let layerKind = new Int32Array(layerCount);
  let rMin = new Float64Array(layerCount);
  let rMax = new Float64Array(layerCount);
  let pSharp = new Float64Array(layerCount);
  let pColor = new Int32Array(layerCount);
  let pAltColor = new Int32Array(layerCount);
  let pBevel = new Int8Array(layerCount);
  let pSym = new Int32Array(layerCount);
  let cursor = 0.88;
  for (let i = 0; i < layerCount; i++) {
    layerKind[i] = rng.nextInt(6);
    let band = 0.16 + rng.nextDouble() * 0.16;
    rMax[i] = cursor;
    rMin[i] = Math.max(0.16, cursor - band);
    cursor = rMin[i] - (0.02 + rng.nextDouble() * 0.05);
    pSharp[i] = 0.6 + rng.nextDouble() * 1.4;
    pColor[i] = (i & 1) == 0 ? PRIMARY : SECONDARY;
    pAltColor[i] = (i & 1) == 0 ? SECONDARY : PRIMARY;
    pBevel[i] = Number(rng.nextBoolean());
    pSym[i] = rng.nextBoolean() ? sym : Math.max(4, Math.trunc(sym / 2));
    if (cursor < 0.22) {
      layerCount = i + 1;
      break;
    }
  }
  let hasJewels = rng.nextBoolean();
  let jewelR = 0.55 + rng.nextDouble() * 0.22;
  let jewelOnDiag = rng.nextBoolean();
  let centerStyle = rng.nextInt(3);
  let autoOutline = rng.nextInt(3) != 0;
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      let dx = (x - halfW) / (halfW + 0.5);
      let dz = (z - halfD) / (halfD + 0.5);
      if (!inOutline(cfg.outline, dx, dz, sym)) {
        grid[z][x] = EMPTY;
        continue;
      }
      let r = Math.hypot(dx, dz);
      let wa = foldAngle(dx, dz, sym);
      let normA = wa / (Math.PI / sym);
      let val: number;
      switch (fieldType) {
        case 1: {
          val = ((floorDiv(x, fieldScale) + floorDiv(z, fieldScale)) & 1) == 0 ? BASE : SECONDARY;
          break;
        }
        case 2: {
          val = ((floorDiv(x + z, fieldScale) + floorDiv(x - z, fieldScale)) & 1) == 0 ? BASE : SECONDARY;
          break;
        }
        case 3: {
          val = (normA < 0.25 && r > 0.35) ? SECONDARY : BASE;
          break;
        }
        default: {
          val = BASE;
          break;
        }
      }
      for (let i = 0; i < layerCount; i++) {
        let lwa = foldAngle(dx, dz, pSym[i]);
        let lNorm = lwa / (Math.PI / pSym[i]);
        let lo = rMin[i], hi = rMax[i], mid = (lo + hi) * 0.5;
        switch (layerKind[i]) {
          case 0: {
            let edge = lo + (hi - lo) * Math.pow(Math.cos(lNorm * Math.PI * 0.5), pSharp[i]);
            if (r <= edge && r >= lo * 0.75) {
              if (Math.abs(r - edge) < 0.045)
                val = TRIM;
              else
                val = pBevel[i] && lNorm < 0.4 ? pAltColor[i] : pColor[i];
            }
            break;
          }
          case 1: {
            let edge = lo + (hi - lo) * Math.pow(1.0 - lNorm, pSharp[i]);
            if (r <= edge && r >= lo * 0.7) {
              val = pBevel[i] && lNorm < 0.45 ? pColor[i] : pAltColor[i];
            }
            break;
          }
          case 2: {
            let arch = mid + (hi - lo) * 0.45 * Math.sin(lNorm * Math.PI);
            if (r >= lo && r <= arch) {
              if (Math.abs(r - arch) < 0.045 || Math.abs(r - lo) < 0.04)
                val = TRIM;
              else
                val = pColor[i];
            }
            break;
          }
          case 3: {
            if (r >= lo && r <= hi) {
              let wave = Math.cos((r - lo) / (hi - lo) * Math.PI * 2.0) * Math.cos(lNorm * Math.PI * 2.0);
              if (wave > 0.25)
                val = pColor[i];
              else if (wave < -0.45)
                val = TRIM;
            }
            break;
          }
          case 4: {
            if (r >= lo && r <= hi) {
              if (Math.abs(r - hi) < 0.04 || Math.abs(r - lo) < 0.04)
                val = TRIM;
              else if (lNorm < 0.14)
                val = TRIM;
              else if (lNorm > 0.4 && lNorm < 0.6)
                val = pColor[i];
            }
            break;
          }
          default: {
            if (r >= lo && r <= hi) {
              if (Math.abs(r - hi) < 0.04 || Math.abs(r - lo) < 0.04)
                val = TRIM;
              else
                val = (lNorm < 0.5) ? pColor[i] : pAltColor[i];
            }
            break;
          }
        }
      }
      if (hasJewels) {
        let targetA = jewelOnDiag ? 1.0 : 0.0;
        let dJewel = Math.hypot(r - jewelR, (normA - targetA) * jewelR * (Math.PI / sym));
        if (dJewel < 0.055)
          val = ACCENT;
        else if (dJewel < 0.095)
          val = TRIM;
      }
      switch (centerStyle) {
        case 0: {
          if (Math.abs(dx) + Math.abs(dz) < 0.11)
            val = ACCENT;
          else if (Math.abs(dx) + Math.abs(dz) < 0.17)
            val = TRIM;
          break;
        }
        case 1: {
          let cStar = 0.18 * (0.55 + 0.45 * (1.0 - normA));
          if (r < 0.07)
            val = ACCENT;
          else if (r < cStar)
            val = PRIMARY;
          break;
        }
        default: {
          if (r < 0.08)
            val = ACCENT;
          else if (r < 0.15)
            val = TRIM;
          break;
        }
      }
      grid[z][x] = val;
    }
  }
  if (autoOutline) {
    let outlineCells = rows(d, w);
    for (let z = 1; z < d - 1; z++) {
      for (let x = 1; x < w - 1; x++) {
        if (grid[z][x] != BASE)
          continue;
        if (grid[z - 1][x] == PRIMARY || grid[z + 1][x] == PRIMARY
          || grid[z][x - 1] == PRIMARY || grid[z][x + 1] == PRIMARY) {
          outlineCells[z][x] = 1;
        }
      }
    }
    for (let z = 1; z < d - 1; z++)
      for (let x = 1; x < w - 1; x++)
        if (outlineCells[z][x])
          grid[z][x] = TRIM;
  }
}
export function applyBorder(grid: Rows): void {
  let d = grid.length;
  let w = grid[0].length;
  let edge = rows(d, w);
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      if (grid[z][x] == EMPTY)
        continue;
      if (x == 0 || z == 0 || x == w - 1 || z == d - 1
        || grid[z - 1][x] == EMPTY || grid[z + 1][x] == EMPTY
        || grid[z][x - 1] == EMPTY || grid[z][x + 1] == EMPTY) {
        edge[z][x] = 1;
      }
    }
  }
  for (let z = 0; z < d; z++) {
    for (let x = 0; x < w; x++) {
      if (edge[z][x])
        grid[z][x] = TRIM;
    }
  }
}
