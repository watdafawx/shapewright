// Left panel of Tools mode: the operations (Transform, Blocks, Combine, Convert). Each button builds one DocOp and
// hands it to the shell, which runs it in the worker, pushes the result on the history and reports it in a toast.

import { blocks } from '../palette';
import type { MergeMode } from '../tools';
import { blockTitle } from './blocks';
import { h, humanize, icon, toast } from './dom';
import { accordion, blockField, checkField, fieldRow, helpLine, numField, segField, selectField } from './form';
import { decodeImage, type DecodedImage } from './imageIO';
import type { ToolsApi } from './toolsApi';
import { SUBSETS, fileKind, subsetFor, usedBlocks } from './toolsFormat';
import type { Axis, V3 } from './toolsTypes';

const AXES: { value: Axis; label: string }[] = [{ value: 'x', label: 'X' }, { value: 'y', label: 'Y' }, { value: 'z', label: 'Z' }];

export class ToolsOps {
  readonly el = h('div', { class: 'ops' });
  private sections = new Map<string, HTMLDetailsElement>();
  private refreshers: (() => void)[] = [];
  private imgPixel: DecodedImage | null = null;
  private imgHeight: DecodedImage | null = null;
  private obj: { name: string; text: string } | null = null;
  private mtl: { name: string; text: string } | null = null;

  constructor(private api: ToolsApi) {
    this.add('transform', 'Transform', 'rotate', this.transform(), true);
    this.add('blocks', 'Blocks', 'cube', this.blocksPanel());
    this.add('smooth', 'Smooth (slabs/stairs)', 'layers', this.smooth());
    this.add('combine', 'Combine', 'layers', this.combine());
    this.add('convert', 'Convert', 'image', this.convert());
    api.onSecond(() => this.sync());
  }

  private add(id: string, title: string, ic: string, body: HTMLElement, open = false): void {
    const d = accordion(id, title, ic, body, open);
    this.sections.set(id, d);
    this.el.appendChild(d);
  }

  /** document or second schematic changed */
  sync(): void { for (const r of this.refreshers) r(); }

  private go(label: string, ic: string, op: () => Parameters<ToolsApi['apply']>[1] | null, primary = false, title?: string): HTMLButtonElement {
    const b = h('button', { class: `btn${primary ? ' primary' : ''}`, type: 'button', title }, ic ? icon(ic, 14) : null, h('span', null, label));
    b.addEventListener('click', () => { const o = op(); if (o) void this.api.apply(label, o); });
    return b;
  }

  /** A collapsible group inside a panel (summary line + body). */
  private group(title: string, ic: string, open: boolean, ...children: (HTMLElement | null)[]): HTMLDetailsElement {
    return h('details', { class: 'sub-acc', open }, h('summary', null, icon('chevron', 12), icon(ic, 14), title), h('div', { class: 'stack sub-acc-body' }, children));
  }

  // ---------------------------------------------------------------------------------------------- smooth

  private smooth(): HTMLElement {
    const mode = segField<'slabs' | 'slabs+stairs'>('Smooth with', [
      { value: 'slabs', label: 'Slabs', title: 'Turn edge blocks into half slabs where the surface sits half way' },
      { value: 'slabs+stairs', label: 'Slabs + stairs', title: 'Turn edge blocks into slabs and stairs that follow the surface' }], 'slabs+stairs');
    return h('div', { class: 'stack' }, mode.el,
      this.go('Smooth surface', 'wand', () => ({ k: 'smooth', mode: mode.get(), family: 'auto' }), true, 'Replace the outer full blocks by slabs / stairs of the same material'),
      helpLine('Works on blocks that have a slab and stair version (stone, planks, bricks, sandstone...). Other blocks stay as they are. One undo step.'));
  }

  // ---------------------------------------------------------------------------------------------- transform

  private transform(): HTMLElement {
    const api = this.api;
    const rotAxis = segField<Axis>('Rotate around', AXES, 'y');
    const turn = (n: 1 | 2 | 3, deg: string): HTMLButtonElement => this.go(`Rotate ${deg}`, '', () => ({ k: 'rotate', axis: rotAxis.get(), turns: n }), false, `Rotate ${deg} around the chosen axis`);
    const flips = h('div', { class: 'btn-row' }, AXES.map((a) => this.go(`Flip ${a.label}`, 'mirror', () => ({ k: 'flip', axis: a.value }), false, `Mirror the whole schematic along ${a.label} (blockstates follow)`)));
    const symAxis = segField<Axis>('Mirror-complete along', AXES, 'x');
    const symKeep = segField<'low' | 'high'>('Keep', [{ value: 'low', label: 'Low half', title: 'Copy the smaller-coordinate half over the other half' }, { value: 'high', label: 'High half' }], 'low');

    const scaleDir = segField<'up' | 'down'>('Scale', [{ value: 'up', label: 'Enlarge' }, { value: 'down', label: 'Shrink' }], 'up');
    const scaleBy = numField('Factor', { value: 2, min: 2, max: 16 });
    const scaleMode = selectField('Shrink with', [{ value: 'majority', label: 'Majority' }, { value: 'nearest', label: 'Centre' }], 'majority');

    const cmin = [numField('Min X', { value: 0 }), numField('Min Y', { value: 0 }), numField('Min Z', { value: 0 })];
    const cmax = [numField('Max X', { value: 0 }), numField('Max Y', { value: 0 }), numField('Max Z', { value: 0 })];
    const useBounds = h('button', { class: 'btn', type: 'button', title: 'Fill the box with the schematic bounds', onClick: () => {
      const g = api.grid(); if (!g) return;
      for (let i = 0; i < 3; i++) { cmin[i].set(g.origin[i]); cmax[i].set(g.origin[i] + g.size[i] - 1); }
    } }, 'Use bounds');
    const pad = numField('Pad all sides by', { value: 1, min: -64, max: 64, title: 'Air added around the schematic (negative shrinks)' });
    const mv = [numField('X', { value: 0, min: -4096, max: 4096 }), numField('Y', { value: 0, min: -4096, max: 4096 }), numField('Z', { value: 0, min: -4096, max: 4096 })];
    const cx = checkField('X', true), cy = checkField('Y', false), cz = checkField('Z', true);

    this.refreshers.push(() => {
      const g = api.grid(); if (!g || g.size[0] === 0) return;
      // keep a box the user typed; reset when it does not fit the new document at all
      const fits = cmin.every((f, i) => f.get() >= g.origin[i]) && cmax.every((f, i) => f.get() < g.origin[i] + g.size[i]) && cmax.some((f, i) => f.get() > cmin[i].get());
      if (!fits) for (let i = 0; i < 3; i++) { cmin[i].set(g.origin[i]); cmax[i].set(g.origin[i] + g.size[i] - 1); }
    });

    return h('div', { class: 'stack' },
      rotAxis.el, h('div', { class: 'btn-row' }, turn(1, '90°'), turn(2, '180°'), turn(3, '270°')),
      h('h4', { class: 'sub2' }, 'Flip'), flips,
      h('h4', { class: 'sub2' }, 'Mirror-complete'), symAxis.el, symKeep.el,
      this.go('Mirror-complete', 'mirror', () => ({ k: 'symmetrize', axis: symAxis.get(), keep: symKeep.get() }), false, 'Make the schematic symmetric by copying one half over the other'),
      h('h4', { class: 'sub2' }, 'Scale'), scaleDir.el, fieldRow(scaleBy, scaleMode),
      this.go('Scale', 'maximize', () => ({ k: 'scale', factor: (scaleDir.get() === 'up' ? 1 : -1) * scaleBy.get(), mode: scaleMode.get() })),
      h('h4', { class: 'sub2' }, 'Crop, trim, pad'),
      fieldRow(...cmin), fieldRow(...cmax),
      h('div', { class: 'btn-row' }, useBounds, this.go('Crop', 'slice', () => ({ k: 'crop', min: cmin.map((f) => f.get()) as V3, max: cmax.map((f) => f.get()) as V3 }), false, 'Keep only the box (world coordinates)')),
      h('div', { class: 'btn-row' }, this.go('Trim to content', 'fit', () => ({ k: 'trim' }), false, 'Cut away empty space around the blocks')),
      pad.el, this.go('Pad', 'plus', () => { const n = pad.get(); return { k: 'pad', lo: [n, n, n], hi: [n, n, n] }; }),
      h('h4', { class: 'sub2' }, 'Move and centre'),
      fieldRow(...mv), this.go('Move', 'arrowRight', () => ({ k: 'translate', d: mv.map((f) => f.get()) as V3 }), false, 'Shift the origin; blocks do not change'),
      h('div', { class: 'row gap' }, h('span', { class: 'plabel' }, 'Centre on'), cx.el, cy.el, cz.el),
      this.go('Centre', 'target', () => { const axes = `${cx.get() ? 'x' : ''}${cy.get() ? 'y' : ''}${cz.get() ? 'z' : ''}`; return axes ? { k: 'center', axes } : null; }),
      helpLine('Rotating and flipping also turn stairs, logs and other directional blocks. Crop uses world coordinates, shown in the view when you hover a block.'),
    );
  }

  // ---------------------------------------------------------------------------------------------- blocks

  private blocksPanel(): HTMLElement {
    const api = this.api;
    const match = checkField('Match block properties', false, 'Off: every state of the block (all stair directions). On: only the exact state chosen.');
    const from = blockField('Block', '', { empty: 'Choose the block to change' });
    const usedSel = selectField<string>('Or pick one used here', [{ value: '', label: 'Choose…' }], '');
    const refreshUsed = (): void => {
      const g = api.grid();
      const list = g ? usedBlocks(g, match.get()) : [];
      usedSel.setOptions([{ value: '', label: list.length ? 'Choose…' : 'No schematic' }, ...list.slice(0, 300).map((u) => ({ value: u.id, label: `${blockTitle(u.id)}${u.id.includes('[') ? ` [${u.id.slice(u.id.indexOf('[') + 1)}` : ''} ×${u.count.toLocaleString('en-US')}` }))], false);
      usedSel.set('');
    };
    usedSel.onChange((id) => { if (id) from.set(id); });
    match.onChange(refreshUsed);
    this.refreshers.push(refreshUsed);
    const needFrom = (): string | null => { const f = from.get(); if (!f) { toast('Choose the block to change first', 'info'); return null; } return f; };

    const to = blockField('Replace with', '', { empty: 'Choose the new block' });
    const keep = checkField('Keep facing / axis', false, 'Carry the properties of the old block over to the new one');
    const seed = numField('Seed', { value: 0, min: 0, max: 99999 });
    const pal = h('p', { class: 'muted small' });
    const syncPal = (): void => { const p = api.shapePalette(); pal.textContent = p.entries.length ? `Shapes palette: ${p.entries.length} blocks, ${humanize(p.pattern)} pattern.` : 'The Shapes palette is empty.'; seed.set(api.shapeSeed()); };
    syncPal();
    this.refreshers.push(syncPal);

    const thick = numField('Thickness', { value: 1, min: 1, max: 32 });
    const conn = selectField('Edges', [{ value: '6', label: 'Thin (faces)' }, { value: '26', label: 'Thick (diagonals)' }], '6');
    const ext = checkField('Keep inner rooms thick', false, 'Only air connected to the outside counts, so rooms and cavities inside keep their walls');
    const fillB = blockField('Fill with', 'minecraft:stone');

    // detail passes: weathering, edge trim, lights (they use the Block chosen above, when one is chosen)
    const varA = blockField('Variant', '', { empty: 'First replacement block' });
    const varB = blockField('Variant 2 (optional)', '', { empty: 'Second replacement block' });
    const chance = numField('Share %', { value: 20, min: 1, max: 100 });
    const dseed = numField('Seed', { value: 1, min: 0, max: 99999 });
    const trimB = blockField('Trim block', '', { empty: 'Choose the trim block' });
    const trimMode = selectField('Where', [{ value: 'edges', label: 'All sharp edges' }, { value: 'corners', label: 'Corners only' }], 'edges');
    const lightB = blockField('Light block', 'minecraft:sea_lantern');
    const lightGap = numField('Spacing', { value: 4, min: 2, max: 32 });
    const lightFaces = selectField('Faces', [{ value: 'side', label: 'Walls' }, { value: 'all', label: 'Everywhere' }, { value: 'down', label: 'Undersides' }], 'side');
    const fromOpt = (): string | undefined => from.get() || undefined;

    const gReplace = this.group('Replace and remove', 'shuffle', true,
      to.el, keep.el,
      this.go('Replace', 'shuffle', () => { const f = needFrom(); if (!f) return null; const t = to.get(); if (!t) { toast('Choose the new block first', 'info'); return null; } return { k: 'replace', from: f, to: t, matchProperties: match.get(), keepProperties: keep.get() || undefined }; }, true),
      h('h4', { class: 'sub2' }, 'Or repaint with the Shapes palette'), pal, seed.el,
      this.go('Replace with palette', 'wand', () => { const f = needFrom(); if (!f) return null; return { k: 'replacePalette', from: f, palette: api.shapePalette(), seed: seed.get(), matchProperties: match.get() }; }, false, 'Repaint the chosen block with the palette from Shapes mode'),
      h('h4', { class: 'sub2' }, 'Or remove it'),
      this.go('Remove block', 'trash', () => { const f = needFrom(); return f ? { k: 'remove', block: f, matchProperties: match.get() } : null; }),
    );
    const gWeather = this.group('Weathering and variation', 'shuffle', false,
      helpLine('Swaps a share of the block above for other blocks, outside only: cracked and mossy bricks, speckled stone.'),
      varA.el, varB.el, fieldRow(chance, dseed),
      this.go('Scatter variants', 'shuffle', () => {
        const f = needFrom(); if (!f) return null;
        const to = [varA.get(), varB.get()].filter((s) => s.length > 0);
        if (to.length === 0) { toast('Choose a variant block first', 'info'); return null; }
        return { k: 'scatter', from: f, to, chance: chance.get() / 100, seed: dseed.get(), matchProperties: match.get() };
      }, true, 'Swap a random share of the chosen block, on the outside only'),
    );
    const gTrim = this.group('Trim and lights', 'wand', false,
      h('h4', { class: 'sub2 first' }, 'Trim edges'),
      helpLine('Outlines the sharp edges of the outside. The block above limits what gets trimmed (empty: everything).'),
      trimB.el, trimMode.el,
      this.go('Trim edges', 'cube', () => {
        const t = trimB.get(); if (!t) { toast('Choose the trim block first', 'info'); return null; }
        return { k: 'trimEdges', from: fromOpt(), trim: t, mode: trimMode.get() === 'corners' ? 'corners' : 'edges', matchProperties: match.get() };
      }, true, 'Outline the sharp edges of the outside with a trim block'),
      h('h4', { class: 'sub2' }, 'Lights'), lightB.el, fieldRow(lightGap, lightFaces),
      this.go('Place lights', 'wand', () => {
        const b = lightB.get(); if (!b) { toast('Choose the light block first', 'info'); return null; }
        const f = lightFaces.get();
        return { k: 'lights', block: b, spacing: lightGap.get(), faces: f === 'all' ? 'all' : f === 'down' ? 'down' : 'side', from: fromOpt(), matchProperties: match.get() };
      }, false, 'Set light blocks on a regular grid over the outside surface'),
    );
    const gShell = this.group('Hollow, fill and tidy', 'cube', false,
      h('h4', { class: 'sub2 first' }, 'Hollow out'), fieldRow(thick, conn), ext.el,
      this.go('Hollow out', 'cube', () => ({ k: 'hollow', thickness: thick.get(), connectivity: conn.get() === '26' ? 26 : 6, exteriorOnly: ext.get() }), false, 'Remove the inside of solid volumes and keep a shell'),
      h('h4', { class: 'sub2' }, 'Fill hollow'), fillB.el,
      this.go('Fill hollow', 'bucket', () => { const b = fillB.get(); return b ? { k: 'fillHollow', block: b } : null; }, false, 'Fill enclosed cavities (air that cannot reach the outside)'),
      h('h4', { class: 'sub2' }, 'Tidy'),
      this.go('Compact palette', 'check', () => ({ k: 'compact' }), false, 'Drop unused and duplicate palette entries'),
    );
    // one group open at a time keeps the panel short
    const groups = [gReplace, gWeather, gTrim, gShell];
    for (const g of groups) g.addEventListener('toggle', () => { if (g.open) for (const o of groups) if (o !== g) o.open = false; });

    return h('div', { class: 'stack' },
      from.el, usedSel.el, match.el,
      gReplace, gWeather, gTrim, gShell,
      helpLine('Pick the block to change above, then open a group. Match properties limits the change to one exact state.'),
    );
  }

  // ---------------------------------------------------------------------------------------------- combine

  private combine(): HTMLElement {
    const api = this.api;
    const secondName = h('span', { class: 'n' });
    const file = h('input', { type: 'file', hidden: true, accept: '.nbt,.litematic,.schem,.schematic', 'aria-hidden': 'true', tabindex: -1 });
    file.addEventListener('change', () => { const f = file.files?.[0]; if (f) void api.loadSecond(f); file.value = ''; });
    const open = h('button', { class: 'btn', type: 'button', onClick: () => file.click() }, icon('upload', 14), 'Open second…');
    const clr = h('button', { class: 'btn icon', type: 'button', title: 'Forget the second schematic', 'aria-label': 'Clear second schematic', onClick: () => api.clearSecond() }, icon('x', 14));
    const syncSecond = (): void => { const s = api.second(); secondName.textContent = s ? `${s.name} (${s.grid.size.join('×')})` : 'None loaded'; secondName.classList.toggle('muted', !s); clr.hidden = !s; };
    syncSecond();
    this.refreshers.push(syncSecond);

    const mode = selectField<MergeMode>('Merge mode', [
      { value: 'overlay', label: 'Overlay (second on top)' }, { value: 'underlay', label: 'Underlay (fill gaps only)' }, { value: 'subtract', label: 'Subtract second from first' },
      { value: 'intersect', label: 'Intersect (overlap only)' }, { value: 'xor', label: 'Exclusive (xor)' },
    ], 'overlay');
    const off = [numField('Offset X', { value: 0, min: -4096, max: 4096 }), numField('Y', { value: 0, min: -4096, max: 4096 }), numField('Z', { value: 0, min: -4096, max: 4096 })];
    const keep = segField<'a' | 'b'>('Intersect keeps', [{ value: 'a', label: 'First' }, { value: 'b', label: 'Second' }], 'a');
    const n = [numField('Count X', { value: 2, min: 1, max: 64 }), numField('Y', { value: 1, min: 1, max: 64 }), numField('Z', { value: 1, min: 1, max: 64 })];
    const gap = [numField('Gap X', { value: 0, min: -256, max: 256 }), numField('Y', { value: 0, min: -256, max: 256 }), numField('Z', { value: 0, min: -256, max: 256 })];
    const rc = numField('Copies', { value: 4, min: 1, max: 64 });
    const rAxis = segField<Axis>('Around', AXES, 'y');
    const rStart = numField('Start angle°', { value: 0, min: -360, max: 360 });
    const rRot = checkField('Turn blockstates with each copy', true);

    return h('div', { class: 'stack' },
      h('div', { class: 'row gap' }, open, clr, secondName), file,
      mode.el, fieldRow(...off), keep.el,
      this.go('Merge', 'layers', () => {
        const s = api.second(); if (!s) { toast('Open a second schematic first', 'info'); return null; }
        return { k: 'merge', other: s.grid, mode: mode.get(), offset: off.map((f) => f.get()) as V3, keep: keep.get() };
      }, true),
      h('h4', { class: 'sub2' }, 'Array'), fieldRow(...n), fieldRow(...gap),
      this.go('Repeat', 'copy', () => ({ k: 'array', nx: n[0].get(), ny: n[1].get(), nz: n[2].get(), gapX: gap[0].get(), gapY: gap[1].get(), gapZ: gap[2].get() }), false, 'Repeat the schematic in a grid'),
      h('h4', { class: 'sub2' }, 'Radial array'), fieldRow(rc, rStart), rAxis.el, rRot.el,
      this.go('Radial array', 'rotate', () => ({ k: 'radial', count: rc.get(), axis: rAxis.get(), startAngle: rStart.get(), rotateStates: rRot.get() }), false, 'Copies around the schematic centre'),
      helpLine('Merge the document with a second schematic, repeat it in a grid with gaps, or spin copies around an axis. Negative gaps overlap the copies.'),
    );
  }

  // ---------------------------------------------------------------------------------------------- convert

  private convert(): HTMLElement {
    const api = this.api;
    const fileBtn = (label: string, accept: string, onFile: (f: File) => void): { el: HTMLElement; name: HTMLElement } => {
      const input = h('input', { type: 'file', hidden: true, accept, 'aria-hidden': 'true', tabindex: -1 });
      input.addEventListener('change', () => { const f = input.files?.[0]; if (f) onFile(f); input.value = ''; });
      const name = h('span', { class: 'n muted' }, 'No file');
      return { el: h('div', { class: 'row gap' }, h('button', { class: 'btn', type: 'button', onClick: () => input.click() }, icon('upload', 14), label), name, input), name };
    };

    // image -> pixel art
    const pPreview = h('img', { class: 'conv-preview', alt: 'Image preview', hidden: true });
    const pFile = fileBtn('Open image…', 'image/*', (f) => void this.loadImage(f, 'pixel'));
    const pWidth = numField('Width (blocks)', { value: 64, min: 1, max: 512 });
    const pDither = selectField('Dither', [{ value: 'none', label: 'None' }, { value: 'floyd', label: 'Floyd–Steinberg' }], 'none');
    const pPlane = segField<'xy' | 'xz'>('Plane', [{ value: 'xy', label: 'Wall', title: 'Upright wall (image top is up)' }, { value: 'xz', label: 'Floor', title: 'Flat on the ground (image top is north)' }], 'xy');
    const pSet = selectField('Blocks', SUBSETS.map((s) => ({ value: s.id, label: s.label })), 'all');
    this.pixelUi = { preview: pPreview, name: pFile.name, width: pWidth };

    // heightmap -> terrain
    const hPreview = h('img', { class: 'conv-preview', alt: 'Heightmap preview', hidden: true });
    const hFile = fileBtn('Open heightmap…', 'image/*', (f) => void this.loadImage(f, 'height'));
    const hMax = numField('Max height', { value: 32, min: 1, max: 256 });
    const hMin = numField('Min height', { value: 1, min: 0, max: 64 });
    const hWidth = numField('Width (blocks)', { value: 128, min: 1, max: 512 });
    const hInvert = checkField('White is low', false);
    const hBands = selectField('Bands follow', [{ value: 'column', label: 'Each column (stone, dirt, grass on top)' }, { value: 'maxHeight', label: 'Altitude (sand low, snow high)' }], 'column');
    const bl = [blockField('Bottom', 'minecraft:stone'), blockField('Middle', 'minecraft:dirt'), blockField('Top', 'minecraft:grass_block')];
    const bf = [numField('Up to %', { value: 60, min: 1, max: 99 }), numField('Up to %', { value: 90, min: 1, max: 99 })];
    this.heightUi = { preview: hPreview, name: hFile.name, width: hWidth };

    // obj -> voxels
    const oFile = fileBtn('Open .obj…', '.obj', (f) => void this.loadObj(f));
    const mFile = fileBtn('Open .mtl…', '.mtl', (f) => void this.loadMtl(f));
    this.objUi = { obj: oFile.name, mtl: mFile.name };
    const oRes = numField('Resolution', { value: 48, min: 4, max: 256, title: 'Blocks along the longest side' });
    const oHollow = checkField('Hollow shell', false);
    const oZup = checkField('Z is up (Blender / CAD)', false);
    const oBlock = blockField('Block', 'minecraft:stone');

    const need = <T,>(v: T | null, what: string): v is T => { if (v === null) { toast(`Open ${what} first`, 'info'); return false; } return true; };

    return h('div', { class: 'stack' },
      h('h4', { class: 'sub2 first' }, 'Image to pixel art'), pFile.el, pPreview, fieldRow(pWidth, pDither), pPlane.el, pSet.el,
      this.go('Make pixel art', 'image', () => {
        const im = this.imgPixel; if (!need(im, 'an image')) return null;
        return { k: 'pixelArt', rgba: im.rgba, w: im.w, h: im.h, width: pWidth.get(), dither: pDither.get() === 'floyd' ? 'floyd' : 'none', plane: pPlane.get(), subset: subsetFor(pSet.get(), blocks) };
      }, true, 'Replaces the document with the pixel art (undoable)'),
      h('h4', { class: 'sub2' }, 'Heightmap to terrain'), hFile.el, hPreview, fieldRow(hMax, hMin), hWidth.el, hInvert.el, hBands.el,
      h('div', { class: 'band-grid' }, bl[0].el, bf[0].el, bl[1].el, bf[1].el, bl[2].el, h('span', { class: 'muted small' }, 'the rest')),
      this.go('Make terrain', 'chart', () => {
        const im = this.imgHeight; if (!need(im, 'a heightmap image')) return null;
        const layers = [
          { block: bl[0].get() || 'minecraft:stone', maxFraction: bf[0].get() / 100 },
          { block: bl[1].get() || 'minecraft:dirt', maxFraction: Math.max(bf[0].get(), bf[1].get()) / 100 },
          { block: bl[2].get() || 'minecraft:grass_block', maxFraction: 1 },
        ];
        return { k: 'terrain', rgba: im.rgba, w: im.w, h: im.h, width: hWidth.get(), maxHeight: hMax.get(), minHeight: hMin.get(), invert: hInvert.get(), fractionOf: hBands.get() === 'maxHeight' ? 'maxHeight' : 'column', layers };
      }, true, 'Replaces the document with the terrain (undoable)'),
      h('h4', { class: 'sub2' }, 'OBJ model to voxels'), oFile.el, mFile.el, fieldRow(oRes), oHollow.el, oZup.el, oBlock.el,
      this.go('Voxelize model', 'cube', () => {
        const o = this.obj; if (!need(o, 'an .obj model')) return null;
        return { k: 'obj', text: o.text, mtl: this.mtl?.text, resolution: oRes.get(), hollow: oHollow.get(), block: oBlock.get() || 'minecraft:stone', zUp: oZup.get() };
      }, true, 'Replaces the document with the voxel model (undoable). With a .mtl file the block colours follow the materials.'),
      helpLine('Converters replace the document, so use Undo to go back. You can also drop an image or .obj file anywhere on the page while Tools is open.'),
    );
  }

  private pixelUi!: { preview: HTMLImageElement; name: HTMLElement; width: ReturnType<typeof numField> };
  private heightUi!: { preview: HTMLImageElement; name: HTMLElement; width: ReturnType<typeof numField> };
  private objUi!: { obj: HTMLElement; mtl: HTMLElement };

  private async loadImage(file: File, which: 'pixel' | 'height'): Promise<void> {
    try {
      const im = await decodeImage(file);
      const ui = which === 'pixel' ? this.pixelUi : this.heightUi;
      const old = which === 'pixel' ? this.imgPixel : this.imgHeight;
      if (old) URL.revokeObjectURL(old.url);
      if (which === 'pixel') this.imgPixel = im; else this.imgHeight = im;
      ui.preview.src = im.url; ui.preview.hidden = false;
      ui.name.textContent = `${file.name} (${im.w}×${im.h})`; ui.name.classList.remove('muted');
      ui.width.set(Math.min(im.w, which === 'pixel' ? 64 : 128));
      this.open('convert');
    } catch (e) { toast(`Could not read ${file.name}: ${(e as Error).message}`, 'error', 5000); }
  }

  private async loadObj(file: File): Promise<void> {
    try {
      this.obj = { name: file.name, text: await file.text() };
      this.objUi.obj.textContent = file.name; this.objUi.obj.classList.remove('muted');
      this.open('convert');
    } catch (e) { toast(`Could not read ${file.name}: ${(e as Error).message}`, 'error', 5000); }
  }

  private async loadMtl(file: File): Promise<void> {
    this.mtl = { name: file.name, text: await file.text() };
    this.objUi.mtl.textContent = file.name; this.objUi.mtl.classList.remove('muted');
    this.open('convert');
  }

  open(id: string): void { const d = this.sections.get(id); if (d) d.open = true; }

  /** A file dropped in Tools mode that is not a schematic. Returns true when a converter took it. */
  async acceptFile(file: File): Promise<boolean> {
    const kind = fileKind(file.name);
    if (kind === 'image') { await this.loadImage(file, 'pixel'); toast(`Loaded ${file.name} for pixel art. Use Convert to make it, or open it as a heightmap there.`, 'info', 4500); return true; }
    if (kind === 'obj') { await this.loadObj(file); toast(`Loaded ${file.name}. Choose Voxelize model under Convert.`, 'info', 4500); return true; }
    if (kind === 'mtl') { await this.loadMtl(file); return true; }
    return false;
  }
}
