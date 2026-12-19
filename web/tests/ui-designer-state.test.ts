import { describe, expect, it } from 'vitest';
import { themes } from '../src/designers/index.js';
import { CONTROLS, DesignerModel, coerceValue, floodSlots, mirrorToPaint, paramSpecOf } from '../src/ui/designerState.js';

describe('designer controls', () => {
  it('every control maps to a param spec with the same default', () => {
    for (const tab of ['floor', 'wall', 'ceiling'] as const) {
      for (const c of CONTROLS[tab]) {
        const spec = paramSpecOf(c);
        expect(spec.key).toBe(c.key);
        expect(spec.min).toBeLessThanOrEqual(spec.max);
        expect(spec.default).toBeGreaterThanOrEqual(spec.min);
        expect(spec.default).toBeLessThanOrEqual(spec.max);
      }
    }
  });

  it('keeps classic sizes inside the Java limits, even or odd', () => {
    expect(coerceValue('floor', 'width', 12)).toBe(12);
    expect(coerceValue('floor', 'width', 100000)).toBe(81);
    expect(coerceValue('floor', 'width', -5)).toBe(5);
    expect(coerceValue('ceiling', 'depth', 82)).toBe(81);
    expect(coerceValue('wall', 'width', 4)).toBe(5);
    expect(coerceValue('wall', 'width', 36)).toBe(35);
    expect(coerceValue('wall', 'height', 6)).toBe(7);
    expect(coerceValue('floor', 'width', 100000, 'CHEVRON')).toBe(129);
  });

  it('maps mirror modes to paint symmetry', () => {
    expect(mirrorToPaint('none')).toBe('NONE');
    expect(mirrorToPaint('x')).toBe(2);
    expect(mirrorToPaint('quad')).toBe(4);
    expect(mirrorToPaint('full')).toBe(8);
  });
});

/** a cell well inside the round floor */
const mid = (m: DesignerModel): [number, number] => [Math.floor(m.design.width / 2), Math.floor(m.design.height / 2)];

describe('DesignerModel', () => {
  it('generates the active design and a grid from it', () => {
    const m = new DesignerModel();
    expect(m.design.width).toBeGreaterThan(0);
    const g = m.grid();
    expect(g.voxels.length).toBeGreaterThan(0);
    expect(g.palette[0]).toBe('minecraft:air');
  });

  it('a settings change regenerates, and undo brings the painting back', () => {
    const m = new DesignerModel();
    const [cx, cy] = mid(m);
    const was = m.slotAt(cx, cy);
    const slot = was === 3 ? 2 : 3;
    m.beginStroke();
    m.dab(cx, cy, slot, 1, 'none');
    expect(m.endStroke()).toBe(true);
    expect(m.slotAt(cx, cy)).toBe(slot);
    m.setConfig({ seed: 777 });
    expect(m.cfgs.floor.seed).toBe(777);
    expect(m.undo()).toBe(true);
    expect(m.slotAt(cx, cy)).toBe(slot);
    expect(m.redo()).toBe(true);
    expect(m.cfgs.floor.seed).toBe(777);
  });

  it('a stroke that changes nothing is not an undo step', () => {
    const m = new DesignerModel();
    const [cx, cy] = mid(m);
    const cur = m.slotAt(cx, cy)!;
    m.beginStroke();
    m.dab(cx, cy, cur, 1, 'none');
    expect(m.endStroke()).toBe(false);
    expect(m.canUndo).toBe(false);
  });

  it('brush size covers a square of cells', () => {
    const m = new DesignerModel();
    const [cx, cy] = mid(m);
    m.beginStroke();
    m.dab(cx, cy, 4, 3, 'none');
    m.endStroke();
    let n = 0;
    for (let y = cy - 1; y <= cy + 1; y++) for (let x = cx - 1; x <= cx + 1; x++) if (m.slotAt(x, y) === 4) n++;
    expect(n).toBe(9);
  });

  it('flood fill changes a connected region and reports its size', () => {
    const m = new DesignerModel();
    const [cx, cy] = mid(m);
    const before = m.slotAt(cx, cy)!;
    const target = before === 4 ? 3 : 4;
    const region = floodSlots(m.design, cx, cy);
    expect(region.length).toBeGreaterThan(0);
    m.beginStroke();
    const n = m.fill(cx, cy, target, 'none');
    m.endStroke();
    expect(n).toBe(region.length);
    expect(m.slotAt(cx, cy)).toBe(target);
    expect(m.fill(cx, cy, target, 'none')).toBe(0);
  });

  it('floodSlots is empty outside the grid', () => {
    const m = new DesignerModel();
    expect(floodSlots(m.design, -1, 0)).toEqual([]);
    expect(floodSlots(m.design, 0, m.design.height)).toEqual([]);
    expect(floodSlots(m.design, m.design.width, 0)).toEqual([]);
  });

  it('mirror painting writes symmetric cells', () => {
    const m = new DesignerModel();
    const [cx, cy] = mid(m);
    const x = cx - 3;
    m.beginStroke();
    m.dab(x, cy, 4, 1, 'x');
    m.endStroke();
    const w = m.design.width;
    expect(m.slotAt(x, cy)).toBe(4);
    expect(m.slotAt(w - 1 - x, cy)).toBe(4);
  });

  it('applying a theme sets all five slot blocks; editing a slot makes the theme custom', () => {
    const m = new DesignerModel();
    const t = themes[1];
    expect(m.applyTheme(t.id)).toBe(true);
    expect(m.slotBlocks).toEqual([...t.blocks]);
    expect(m.theme).toBe(t.id);
    m.setSlotBlock(1, 'minecraft:gold_block');
    expect(m.theme).toBeNull();
    expect(m.undo()).toBe(true);
    expect(m.theme).toBe(t.id);
    expect(m.applyTheme('nope')).toBe(false);
  });

  it('switching tabs keeps each tab design', () => {
    const m = new DesignerModel();
    const floor = m.design;
    m.setTab('wall');
    expect(m.design).not.toBe(floor);
    m.setTab('floor');
    expect(m.design).toBe(floor);
  });

  it('notifies listeners with the reason', () => {
    const m = new DesignerModel();
    const seen: string[] = [];
    m.subscribe((w) => seen.push(w));
    m.setConfig({ seed: 5 });
    m.dab(...mid(m), 2, 1, 'none');
    m.setTab('ceiling');
    expect(seen).toEqual(['edit', 'paint', 'tab']);
  });

  it('slot counts add up to the grid size', () => {
    const m = new DesignerModel();
    expect(m.slotCounts().reduce((a, b) => a + b, 0)).toBe(m.design.width * m.design.height);
  });
});
