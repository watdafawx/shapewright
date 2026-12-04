// Game bridge UI: controller (connection, catalog install, settings), the header "Game" panel and "Send to game" buttons.

import {
  BridgeClient, BridgeConnection, BridgeCache, BridgeError, DEFAULT_BRIDGE_URL, BRIDGE_PORTS, groupByNamespace, mergeCatalog, normalizeBaseUrl,
  pngSize, toBlockInfos, usableTileCount, namespaceOf, type BridgeBlock, type BridgeData, type ConnectionState,
} from '../bridge';
import { blocks, setBlocks, type BlockInfo } from '../palette';
import { moddedAtlas } from './blocks';
import { clear, h, icon, lsGet, lsSet, popover, toast, type Popover } from './dom';
import './game.css';

const KEY = 'shapewright.game.v1';

interface Settings { url: string; token: string; excluded: string[]; wasConnected: boolean }

function loadSettings(): Settings {
  const d: Settings = { url: DEFAULT_BRIDGE_URL, token: '', excluded: [], wasConnected: false };
  try {
    const o = JSON.parse(lsGet(KEY) ?? '{}') as Partial<Settings>;
    if (typeof o.url === 'string' && normalizeBaseUrl(o.url)) d.url = o.url;
    if (typeof o.token === 'string') d.token = o.token.slice(0, 200);
    if (Array.isArray(o.excluded)) d.excluded = o.excluded.filter((x): x is string => typeof x === 'string').slice(0, 4096);
    d.wasConnected = o.wasConnected === true;
  } catch { /* defaults */ }
  return d;
}

/** What the app does when the catalog (and atlas) changed: swap the texture, re-init the workers, rebuild the views. */
export interface GameHooks {
  catalogChanged(png: Uint8Array | null): Promise<void>;
}

export class GameController {
  readonly conn: BridgeConnection;
  private settings = loadSettings();
  private hooks: GameHooks | null = null;
  private vanilla: BlockInfo[] | null = null;
  private chain: Promise<void> = Promise.resolve();
  private listeners = new Set<() => void>();
  private atlasUrl = '';
  /** modded blocks installed in the catalog right now */
  installed = 0;

  constructor() {
    this.conn = new BridgeConnection({
      makeClient: (url) => new BridgeClient(url),
      cache: new BridgeCache(),
      onState: (s) => { this.noteState(s); this.emit(); },
      onData: (d) => { this.enqueue(() => this.install(d)); },
    });
  }

  get state(): ConnectionState { return this.conn.state; }
  get data(): BridgeData | null { return this.conn.data; }
  get url(): string { return this.settings.url; }
  get token(): string { return this.settings.token; }
  get connected(): boolean { return this.conn.state.kind === 'connected'; }
  get excluded(): ReadonlySet<string> { return new Set(this.settings.excluded); }

  onChange(fn: () => void): () => void { this.listeners.add(fn); return () => this.listeners.delete(fn); }
  private emit(): void { for (const fn of [...this.listeners]) fn(); }
  private enqueue(fn: () => Promise<void>): Promise<void> {
    this.chain = this.chain.then(fn).catch((e) => { console.error('game bridge:', e); });
    return this.chain;
  }
  private save(): void { lsSet(KEY, JSON.stringify(this.settings)); }
  private noteState(s: ConnectionState): void {
    const was = this.settings.wasConnected;
    if (s.kind === 'connected') this.settings.wasConnected = true;
    else if (s.kind === 'idle') this.settings.wasConnected = false;
    if (was !== this.settings.wasConnected) this.save();
  }

  /** Call once the bundled catalog is loaded. Restores the stored modded blocks and reconnects if the game was connected last time. */
  async start(hooks: GameHooks): Promise<void> {
    this.hooks = hooks;
    this.vanilla = blocks.filter((b) => !b.modded);
    await this.conn.restore();
    await this.chain;
    const refocus = (): void => { if (document.visibilityState !== 'hidden') this.conn.handleFocus(); };
    window.addEventListener('focus', refocus);
    document.addEventListener('visibilitychange', refocus);
    if (this.settings.wasConnected) void this.conn.connect(this.settings.url);
  }

  setUrl(url: string): void { this.settings.url = url.trim(); this.save(); }
  setToken(token: string): void { this.settings.token = token.trim().slice(0, 200); this.save(); }

  async connect(url = this.settings.url): Promise<void> {
    if (!normalizeBaseUrl(url)) { toast('That is not a valid address. Example: http://127.0.0.1:47863', 'error', 5000); return; }
    this.setUrl(url);
    await this.conn.connect(url);
    await this.chain;
  }
  disconnect(): void { this.conn.disconnect(); }
  async refresh(): Promise<void> { await this.conn.refresh(); await this.chain; }

  /** Remove every modded block (and the stored copy). Vanilla stays. */
  async forget(): Promise<void> {
    await this.conn.forget();
    await this.enqueue(() => this.install(null));
    this.emit();
  }

  setIncluded(ns: string, on: boolean): void {
    const s = new Set(this.settings.excluded);
    if (on) s.delete(ns); else s.add(ns);
    this.settings.excluded = [...s];
    this.save();
    const d = this.conn.data;
    if (d) void this.enqueue(() => this.install(d));
    this.emit();
  }

  /** Put the modded blocks into the catalog. */
  private async install(d: BridgeData | null): Promise<void> {
    if (!this.vanilla) return;
    let infos: BlockInfo[] = [];
    let png: Uint8Array | null = null;
    if (d) {
      const size = d.atlas ? pngSize(d.atlas) : null;
      const tiles = size ? usableTileCount(size.w, size.h) : 0;
      const ex = this.excluded;
      infos = toBlockInfos(d.blocks.filter((b) => !ex.has(namespaceOf(b.id))), tiles);
      png = size ? d.atlas : null;
    }
    this.installed = infos.length;
    setBlocks(mergeCatalog(this.vanilla, infos));
    if (this.atlasUrl) { URL.revokeObjectURL(this.atlasUrl); this.atlasUrl = ''; }
    const size = png ? pngSize(png) : null;
    if (png && size) {
      this.atlasUrl = URL.createObjectURL(new Blob([png as BlobPart], { type: 'image/png' }));
      moddedAtlas.url = this.atlasUrl; moddedAtlas.w = size.w; moddedAtlas.h = size.h;
    } else { moddedAtlas.url = ''; moddedAtlas.w = 0; moddedAtlas.h = 0; }
    await this.hooks?.catalogChanged(png);
    this.emit();
  }

  // ---------------------------------------------------------------------------------------------- send

  /** POST a .nbt. Handles missing token, wrong token and name clashes (asks before overwriting). */
  async send(name: string, bytes: Uint8Array, anchor: HTMLElement): Promise<boolean> {
    if (!this.connected) { toast('Not connected to the game. Open Game in the top bar and press Connect.', 'info', 4500); return false; }
    if (!this.settings.token) { toast('Paste the token from the Shapewright settings screen into the Game panel first.', 'info', 5000); return false; }
    const api = new BridgeClient(this.settings.url);
    const attempt = async (overwrite: boolean): Promise<boolean> => {
      try {
        const r = await api.sendSchematic(name, bytes, this.settings.token, overwrite);
        toast(`Sent to game: ${r.saved}${r.reloaded ? ' (list reloaded)' : ''}`, 'ok', 5000);
        return true;
      } catch (e) {
        if (e instanceof BridgeError && e.kind === 'exists') {
          if (await confirmOverwrite(anchor, name)) return attempt(true);
          return false;
        }
        if (e instanceof BridgeError && e.kind === 'token') toast(e.message, 'error', 6000);
        else toast(`Send failed: ${e instanceof Error ? e.message : String(e)}`, 'error', 6000);
        return false;
      }
    };
    return attempt(false);
  }
}

export const game = new GameController();

function confirmOverwrite(anchor: HTMLElement, name: string): Promise<boolean> {
  return new Promise((resolve) => {
    let answered = false;
    const done = (v: boolean): void => { if (!answered) { answered = true; resolve(v); } pop.close(); };
    const yes = h('button', { class: 'btn primary', type: 'button', onClick: () => done(true) }, 'Overwrite');
    const no = h('button', { class: 'btn', type: 'button', onClick: () => done(false) }, 'Cancel');
    const pop: Popover = popover(anchor, h('div', { class: 'game-confirm' },
      h('p', null, `"${name}" already exists in the game. Overwrite it?`), h('div', { class: 'game-actions' }, yes, no)),
    { width: 300, onClose: () => { if (!answered) { answered = true; resolve(false); } } });
    no.focus();
  });
}

// ------------------------------------------------------------------------------------------------ send button

/** A "Send to game" button. `get` produces the current .nbt (or null when there is nothing to send). */
export function sendToGameButton(get: () => Promise<{ name: string; bytes: Uint8Array } | null>): HTMLButtonElement {
  const b = h('button', { class: 'btn export-btn game-send', type: 'button', title: 'Send this schematic to the running game (needs the Game bridge)' }, icon('send', 14), h('span', null, 'Send to game'));
  const sync = (): void => { b.classList.toggle('dim', !game.connected); };
  game.onChange(sync); sync();
  b.addEventListener('click', async () => {
    if (b.disabled) return;
    b.disabled = true;
    try {
      if (!game.connected) { toast('Not connected to the game. Open Game in the top bar and press Connect.', 'info', 4500); return; }
      const r = await get();
      if (r) await game.send(r.name, r.bytes, b);
    } catch (e) { toast(`Send failed: ${(e as Error).message}`, 'error', 6000); } finally { b.disabled = false; }
  });
  return b;
}

// ------------------------------------------------------------------------------------------------ header button and panel

type Tone = 'ok' | 'warn' | 'bad' | 'busy' | '';

function toneOf(s: ConnectionState, cached: boolean): { tone: Tone; label: string } {
  switch (s.kind) {
    case 'connected': return { tone: 'ok', label: 'Connected' };
    case 'connecting': return { tone: 'busy', label: 'Connecting…' };
    case 'error': return { tone: 'bad', label: 'Not reachable' };
    default: return cached ? { tone: 'warn', label: 'Cached, game not connected' } : { tone: '', label: 'Not connected' };
  }
}

/** The "Game" button for the top bar. */
export function gameButton(): HTMLButtonElement {
  const dot = h('span', { class: 'game-dot', 'aria-hidden': 'true' });
  const lbl = h('span', { class: 'lbl' }, 'Game');
  const b = h('button', { class: 'btn game-btn', type: 'button', 'aria-haspopup': 'dialog', 'aria-expanded': 'false', title: 'Connect to the running Minecraft game' }, icon('plug', 14), lbl, dot);
  const sync = (): void => {
    const { tone, label } = toneOf(game.state, !!game.data);
    dot.className = `game-dot ${tone}`;
    const n = game.installed;
    b.title = `Game bridge: ${label}${n ? ` · ${n.toLocaleString('en-US')} modded blocks` : ''}`;
  };
  game.onChange(sync); sync();
  b.addEventListener('click', () => openGamePanel(b));
  return b;
}

export function openGamePanel(anchor: HTMLElement): Popover {
  const body = h('div', { class: 'game-panel' });
  let unsub: (() => void) | null = null;
  const pop = popover(anchor, body, { width: 380, align: 'end', onClose: () => unsub?.() });
  const urlInput = h('input', { class: 'input', type: 'text', spellcheck: 'false', autocomplete: 'off', 'aria-label': 'Game bridge address', value: game.url });
  const tokenInput = h('input', { class: 'input', type: 'password', spellcheck: 'false', autocomplete: 'off', 'aria-label': 'Bridge token', placeholder: 'Token from the mod settings screen', value: game.token });
  urlInput.addEventListener('keydown', (e) => { if (e.key === 'Enter') void game.connect(urlInput.value); });
  urlInput.addEventListener('change', () => game.setUrl(urlInput.value));
  tokenInput.addEventListener('input', () => game.setToken(tokenInput.value));
  const head = h('div', { class: 'game-head' });
  const msg = h('div');
  const facts = h('div', { class: 'game-facts' });
  const nsBox = h('div');
  const actions = h('div', { class: 'game-actions' });
  const connectBtn = h('button', { class: 'btn primary', type: 'button' }, 'Connect');
  connectBtn.addEventListener('click', () => {
    const k = game.state.kind;
    if (k === 'connected' || k === 'connecting' || game.conn.wantsConnection) game.disconnect(); else void game.connect(urlInput.value);
  });
  const refreshBtn = h('button', { class: 'btn', type: 'button', title: 'Fetch the block list and textures again', onClick: () => void game.refresh() }, icon('rotate', 14), 'Refresh');
  const forgetBtn = h('button', { class: 'btn danger', type: 'button', title: 'Remove modded blocks and the stored copy from this browser', onClick: () => { void game.forget().then(() => toast('Modded blocks forgotten', 'ok')); } }, icon('trash', 14), 'Forget modded blocks');
  body.append(
    head,
    h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'Address'), h('div', { class: 'row gap' }, urlInput, connectBtn)),
    msg, facts,
    h('h3', { class: 'sub' }, 'Namespaces'), nsBox,
    h('h3', { class: 'sub' }, 'Send to game'),
    h('label', { class: 'prm' }, h('span', { class: 'plabel' }, 'Token'), tokenInput),
    h('p', { class: 'muted small' }, 'Copy the token from the Shapewright settings screen in the game. It is kept in this browser only.'),
    actions);
  actions.append(refreshBtn, forgetBtn);

  const fill = (): void => {
    const s = game.state;
    const d = game.data;
    const { tone, label } = toneOf(s, !!d);
    clear(head);
    head.append(h('span', { class: 'title' }, 'Game bridge'), h('span', { class: 'game-chip' }, h('span', { class: `game-dot ${tone}` }), label));
    connectBtn.textContent = s.kind === 'connected' || s.kind === 'connecting' || game.conn.wantsConnection ? 'Disconnect' : 'Connect';
    clear(msg);
    if (s.kind === 'error') msg.append(h('div', { class: 'game-msg bad', role: 'alert' }, s.message));
    else if (s.kind === 'idle' && !d) msg.append(h('div', { class: 'game-msg' }, `Start Minecraft with the Shapewright mod and Web bridge enabled (ports ${BRIDGE_PORTS[0]}–${BRIDGE_PORTS[1]}), then press Connect. Everything else here works without the game.`));
    else if (s.kind !== 'connected' && d) msg.append(h('div', { class: 'game-msg warn' }, 'Modded blocks are restored from the last session (cached, game not connected). Connect to refresh them.'));
    clear(facts);
    if (s.kind === 'connected') {
      const st = s.status;
      facts.append(
        h('div', null, `Shapewright ${st.version} · Minecraft ${st.mc} · ${st.loader}${st.inWorld ? ' · in a world' : ' · not in a world'}`),
        h('div', null, `${st.modded.toLocaleString('en-US')} modded blocks of ${st.blocks.toLocaleString('en-US')} · ${game.installed.toLocaleString('en-US')} in the catalog`));
    } else if (d) {
      facts.append(h('div', null, `Shapewright ${d.status.version} · Minecraft ${d.status.mc} · ${d.status.loader}`),
        h('div', null, `${d.status.modded.toLocaleString('en-US')} modded blocks stored · ${game.installed.toLocaleString('en-US')} in the catalog`));
    }
    renderNamespaces(nsBox, d?.blocks ?? []);
    forgetBtn.disabled = !d;
    refreshBtn.disabled = s.kind === 'connecting' || !(s.kind === 'connected' || game.conn.wantsConnection);
  };
  unsub = game.onChange(fill);
  fill();
  urlInput.focus();
  return pop;
}

function renderNamespaces(host: HTMLElement, list: readonly BridgeBlock[]): void {
  clear(host);
  if (list.length === 0) { host.append(h('p', { class: 'muted small' }, 'No modded blocks loaded yet.')); return; }
  const groups = groupByNamespace(list);
  const ex = game.excluded;
  const box = h('div', { class: 'game-ns', role: 'group', 'aria-label': 'Namespaces to include' });
  for (const g of groups) {
    const cb = h('input', { type: 'checkbox', checked: !ex.has(g.namespace), 'aria-label': `Include ${g.namespace}` });
    cb.addEventListener('change', () => game.setIncluded(g.namespace, cb.checked));
    box.append(h('label', null, cb, h('span', { class: 'n', title: g.namespace }, g.namespace), h('span', { class: 'c' }, String(g.count))));
  }
  host.append(box, h('p', { class: 'muted small' }, 'Vanilla blocks always come from the bundled catalog. Turned-off namespaces are hidden from pickers and suggestions and draw flat.'));
}
