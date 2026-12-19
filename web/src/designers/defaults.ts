// Default configs per kind and style ("room ready" sizes) and kind detection for configs.
import { generateCeiling, generateFloor, generateWall } from './core';
import { defaultComposer } from './floorComposed';
import { ceilingStyles, extraCeilingStyles, extraFloorStyles, extraWallStyles, floorStyles, wallStyles } from './types';
import type { CeilingConfig, CeilingStyle, Designed, DesignerConfig, FloorConfig, FloorOutline, FloorStyle, WallConfig, WallStyle } from './types';

export type DesignKind = Designed['kind'];
export type StyleOf<K extends DesignKind> = K extends 'floor' ? FloorStyle : K extends 'wall' ? WallStyle : CeilingStyle;
export type ConfigOf<K extends DesignKind> = K extends 'floor' ? FloorConfig : K extends 'wall' ? WallConfig : CeilingConfig;

export const defaultStyle: { [K in DesignKind]: StyleOf<K> } = { floor: 'MANDALA', wall: 'MEDIEVAL_BAY', ceiling: 'COFFERED' };

/** Every style of a kind: the Java ports first, then the web-only ones (append only, so indices stay stable). */
export function stylesOf<K extends DesignKind>(kind: K): readonly StyleOf<K>[] {
  return (kind === 'floor' ? floorStyles : kind === 'wall' ? wallStyles : ceilingStyles) as unknown as readonly StyleOf<K>[];
}
/** The web-only styles of a kind (not in the Java mod, no golden fixtures). */
export function extraStylesOf<K extends DesignKind>(kind: K): readonly StyleOf<K>[] {
  return (kind === 'floor' ? extraFloorStyles : kind === 'wall' ? extraWallStyles : extraCeilingStyles) as unknown as readonly StyleOf<K>[];
}

/** Which designer a config belongs to (style names are unique across kinds; shape is the fallback). */
export function configKind(cfg: DesignerConfig): DesignKind {
  if ((floorStyles as readonly string[]).includes(cfg.style) && 'outline' in cfg) return 'floor';
  if ((wallStyles as readonly string[]).includes(cfg.style) && 'bays' in cfg) return 'wall';
  if ((ceilingStyles as readonly string[]).includes(cfg.style) && 'depth' in cfg) return 'ceiling';
  if ('outline' in cfg) return 'floor';
  if ('bays' in cfg) return 'wall';
  if ('depth' in cfg) return 'ceiling';
  throw new RangeError('Not a designer config');
}
/** Generate any config (floor, wall or ceiling). */
export function generateAny(cfg: DesignerConfig): Designed {
  const k = configKind(cfg);
  return k === 'floor' ? generateFloor(cfg as FloorConfig) : k === 'wall' ? generateWall(cfg as WallConfig) : generateCeiling(cfg as CeilingConfig);
}

interface FloorDef { w: number; d: number; outline: FloorOutline; sym?: number; c?: number }
interface WallDef { w: number; h: number; open?: boolean }
interface CeilingDef { w: number; d: number; c?: number }
const floorDefs: Partial<Record<FloorStyle, FloorDef>> = {
  PROCEDURAL: { w: 31, d: 31, outline: 'CIRCLE' }, MANDALA: { w: 31, d: 31, outline: 'CIRCLE' }, FLORAL: { w: 31, d: 31, outline: 'SQUARE' },
  SUNBURST: { w: 31, d: 31, outline: 'CIRCLE' }, CRESCENT: { w: 31, d: 31, outline: 'CIRCLE' }, COMPASS: { w: 31, d: 31, outline: 'CIRCLE' },
  ORNATE_TILE: { w: 31, d: 31, outline: 'SQUARE' }, MEDALLION: { w: 31, d: 31, outline: 'CIRCLE' }, LABYRINTH: { w: 31, d: 31, outline: 'SQUARE' },
  ROSE_WINDOW: { w: 31, d: 31, outline: 'CIRCLE' }, GRADIENT: { w: 31, d: 31, outline: 'SQUARE' }, HERRINGBONE: { w: 31, d: 31, outline: 'SQUARE' },
  PARQUET: { w: 31, d: 31, outline: 'SQUARE' }, RUG_RUNNER: { w: 13, d: 41, outline: 'SQUARE' },
  CHECKER_MARBLE: { w: 31, d: 31, outline: 'SQUARE' }, GREEK_KEY: { w: 33, d: 33, outline: 'SQUARE' }, CHEVRON: { w: 25, d: 25, outline: 'SQUARE' },
  BASKETWEAVE: { w: 24, d: 24, outline: 'SQUARE' }, STARBURST_TILE: { w: 33, d: 33, outline: 'SQUARE' }, COMPASS_INLAY: { w: 31, d: 31, outline: 'CIRCLE' },
  COMPOSED: { w: 25, d: 25, outline: 'SQUARE' },
};
const wallDefs: Partial<Record<WallStyle, WallDef>> = {
  RANDOM: { w: 17, h: 17 }, MEDIEVAL_BAY: { w: 17, h: 17 }, GOTHIC_ARCH: { w: 15, h: 23 }, CASTLE_WALL: { w: 17, h: 15 },
  CLASSICAL: { w: 17, h: 17 }, TIMBER_FRAME: { w: 17, h: 15 },
  ARCHED_COLONNADE: { w: 31, h: 15 }, BRICK_BOND: { w: 21, h: 15 }, STAINED_WINDOW: { w: 15, h: 23 }, TUDOR_HALF_TIMBER: { w: 25, h: 17 },
  SHOJI_SCREEN: { w: 25, h: 13 }, ART_DECO: { w: 25, h: 21 }, RUINED_WALL: { w: 31, h: 15 },
};
const ceilingDefs: Partial<Record<CeilingStyle, CeilingDef>> = {
  COFFERED: { w: 31, d: 31 }, RIBBED_VAULT: { w: 31, d: 31 }, DOME: { w: 31, d: 31 }, CHANDELIER: { w: 31, d: 31 },
  TIMBER_BEAMS: { w: 31, d: 31 }, SKYLIGHT: { w: 31, d: 31 },
  GROIN_VAULT: { w: 25, d: 25 }, STAR_VAULT: { w: 31, d: 31 }, FAN_VAULT: { w: 31, d: 31 }, OCTAGONAL_DOME: { w: 31, d: 31 },
  WAFFLE_GRID: { w: 27, d: 27 }, SUNKEN_PANELS: { w: 33, d: 33 }, STAINED_SKYLIGHT: { w: 31, d: 31 },
};

/** A good starting config for a kind and style (size, outline and toggles that suit that style). */
export function defaultConfig(kind: 'floor', style?: FloorStyle): FloorConfig;
export function defaultConfig(kind: 'wall', style?: WallStyle): WallConfig;
export function defaultConfig(kind: 'ceiling', style?: CeilingStyle): CeilingConfig;
export function defaultConfig(kind: DesignKind, style?: string): DesignerConfig;
export function defaultConfig(kind: DesignKind, style?: string): DesignerConfig {
  if (kind === 'floor') {
    const s = (style ?? defaultStyle.floor) as FloorStyle;
    if (!(floorStyles as readonly string[]).includes(s)) throw new RangeError(`Unknown floor style: ${s}`);
    const f = floorDefs[s] ?? { w: 31, d: 31, outline: 'CIRCLE' as FloorOutline };
    return { style: s, outline: f.outline, width: f.w, depth: f.d, symmetry: f.sym ?? 8, complexity: f.c ?? 3, seed: 1, border: true, relief: false,
      // a composed room starts with the Java defaults (weathered field, inset border, medallion, hidden lights)
      ...(s === 'COMPOSED' ? { composer: defaultComposer() } : {}) };
  }
  if (kind === 'wall') {
    const s = (style ?? defaultStyle.wall) as WallStyle;
    if (!(wallStyles as readonly string[]).includes(s)) throw new RangeError(`Unknown wall style: ${s}`);
    const w = wallDefs[s] ?? { w: 17, h: 17 };
    return { style: s, width: w.w, height: w.h, openWindow: w.open ?? true, battlements: false, seed: 1, bays: 1, doorway: false, depthLayers: 2 };
  }
  if (kind === 'ceiling') {
    const s = (style ?? defaultStyle.ceiling) as CeilingStyle;
    if (!(ceilingStyles as readonly string[]).includes(s)) throw new RangeError(`Unknown ceiling style: ${s}`);
    const c = ceilingDefs[s] ?? { w: 31, d: 31 };
    return { style: s, width: c.w, depth: c.d, complexity: c.c ?? 3, depthLayers: 2, seed: 1, border: true };
  }
  throw new RangeError(`Unknown designer kind: ${String(kind)}`);
}

/** True when the style's output is exactly mirror symmetric (walls: left/right; floors and ceilings: both axes). */
export function isSymmetricStyle(kind: DesignKind, style: string): boolean {
  if (kind === 'wall') return (extraWallStyles as readonly string[]).includes(style) && style !== 'RUINED_WALL';
  if (kind === 'floor') return (extraFloorStyles as readonly string[]).includes(style);
  return (extraCeilingStyles as readonly string[]).includes(style);
}
