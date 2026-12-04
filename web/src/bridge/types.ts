// Types for the Shapewright game bridge (local HTTP API of the Minecraft mod). Everything that comes from the network is
// untrusted: validate.ts turns raw JSON into these types.

export const BRIDGE_VERSION = 1;
export const DEFAULT_BRIDGE_URL = 'http://127.0.0.1:47863';
/** the mod picks the first free port in this range */
export const BRIDGE_PORTS: readonly [number, number] = [47863, 47868];
export const POLL_MS = 5000;

export interface BridgeStatus {
  bridge: number;
  mod: string;
  version: string;
  mc: string;
  loader: string;
  /** all registered blocks */
  blocks: number;
  /** blocks outside the minecraft namespace */
  modded: number;
  namespaces: Record<string, number>;
  inWorld: boolean;
}

/** One entry of GET /api/blocks, after validation. Tiles index the bridge atlas (-1 = no texture). */
export interface BridgeBlock {
  id: string;
  name: string;
  /** 0xRRGGBB average colour */
  color: number;
  cube: boolean;
  tint: boolean;
  solid: boolean;
  technical: boolean;
  top: number;
  side: number;
  bottom: number;
  props: Record<string, string[]>;
  default: string;
}

export interface BridgeAtlas {
  png: Uint8Array;
  /** tile edge in pixels (16) */
  tile: number;
  /** tiles per row (32) */
  cols: number;
}

export interface SendResult {
  saved: string;
  reloaded: boolean;
}

export type BridgeErrorKind = 'network' | 'timeout' | 'aborted' | 'http' | 'protocol' | 'address' | 'token' | 'exists';

export class BridgeError extends Error {
  constructor(readonly kind: BridgeErrorKind, message: string, readonly status = 0) {
    super(message);
    this.name = 'BridgeError';
  }
}

export type ConnectionState =
  | { kind: 'idle' }
  | { kind: 'connecting' }
  | { kind: 'connected'; status: BridgeStatus; /** key of the live block list */ key: string }
  | { kind: 'error'; message: string };

export const HELP_NOT_REACHABLE =
  'Game not reachable: is the mod running with Web bridge enabled? Browsers may also block http pages from reaching localhost: allow it in the site permissions.';
