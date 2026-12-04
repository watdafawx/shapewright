import { describe, expect, it } from 'vitest';
import * as THREE from 'three';
import { columnsFromOffsets, listboxNext, rovingNext } from '../src/ui/listboxNav';
import { parseTouchMode, touchBindings, touchModeLabel } from '../src/ui/touchMode';
import { brushCenter, brushWorldRadius } from '../src/ui/brushPreview';
import { brushFootprint } from '../src/ui/sculptLayer';
import { tipText } from '../src/ui/toolRail';

describe('listboxNext (listbox pattern)', () => {
  it('moves one item per Up / Down in a vertical list and clamps at the ends', () => {
    expect(listboxNext(5, -1, 'ArrowDown')).toBe(0);
    expect(listboxNext(5, 0, 'ArrowDown')).toBe(1);
    expect(listboxNext(5, 4, 'ArrowDown')).toBe(4);
    expect(listboxNext(5, 0, 'ArrowUp')).toBe(0);
    expect(listboxNext(5, -1, 'ArrowUp')).toBe(4);
  });
  it('Home / End jump to the first / last item', () => {
    expect(listboxNext(7, 3, 'Home')).toBe(0);
    expect(listboxNext(7, 3, 'End')).toBe(6);
  });
  it('steps by row in a grid, by item with Left / Right, and ignores Left / Right in a plain list', () => {
    expect(listboxNext(20, 2, 'ArrowDown', 6)).toBe(8);
    expect(listboxNext(20, 8, 'ArrowUp', 6)).toBe(2);
    expect(listboxNext(20, 18, 'ArrowDown', 6)).toBe(19);
    expect(listboxNext(20, 2, 'ArrowRight', 6)).toBe(3);
    expect(listboxNext(20, 0, 'ArrowLeft', 6)).toBe(0);
    expect(listboxNext(5, 2, 'ArrowRight', 1)).toBeNull();
  });
  it('returns null for other keys and empty lists', () => {
    expect(listboxNext(5, 2, 'a')).toBeNull();
    expect(listboxNext(5, 2, 'Enter')).toBeNull();
    expect(listboxNext(0, -1, 'ArrowDown')).toBeNull();
  });
  it('recovers when the list shrank under the active index', () => {
    expect(listboxNext(3, 9, 'ArrowUp')).toBe(1);
  });
});

describe('columnsFromOffsets', () => {
  it('counts the items on the first row', () => {
    expect(columnsFromOffsets([0, 0, 0, 0, 40, 40, 40, 40])).toBe(4);
    expect(columnsFromOffsets([0, 0.5, 40])).toBe(2);
    expect(columnsFromOffsets([0, 40, 80])).toBe(1);
    expect(columnsFromOffsets([])).toBe(1);
  });
});

describe('rovingNext (toolbar roving focus)', () => {
  it('wraps around with the arrow keys', () => {
    expect(rovingNext(4, 3, 'ArrowDown')).toBe(0);
    expect(rovingNext(4, 0, 'ArrowUp')).toBe(3);
    expect(rovingNext(4, 1, 'ArrowRight')).toBe(2);
    expect(rovingNext(4, 1, 'ArrowLeft')).toBe(0);
  });
  it('Home / End go to the first / last focusable item', () => {
    expect(rovingNext(4, 2, 'Home')).toBe(0);
    expect(rovingNext(4, 1, 'End')).toBe(3);
    expect(rovingNext(4, 2, 'Home', [true, false, false, false])).toBe(1);
    expect(rovingNext(4, 1, 'End', [false, false, false, true])).toBe(2);
  });
  it('skips items that cannot take focus', () => {
    expect(rovingNext(4, 0, 'ArrowDown', [false, true, true, false])).toBe(3);
    expect(rovingNext(3, 0, 'ArrowDown', [false, true, true])).toBe(0);
    expect(rovingNext(2, 0, 'ArrowDown', [true, true])).toBeNull();
  });
  it('ignores other keys', () => {
    expect(rovingNext(4, 1, 'Tab')).toBeNull();
    expect(rovingNext(0, 0, 'ArrowDown')).toBeNull();
  });
});

describe('touch mode', () => {
  it('parses stored values and falls back to orbit', () => {
    expect(parseTouchMode('edit')).toBe('edit');
    expect(parseTouchMode('orbit')).toBe('orbit');
    expect(parseTouchMode(null)).toBe('orbit');
    expect(parseTouchMode('junk')).toBe('orbit');
  });
  it('orbit: one finger rotates, two fingers pan / zoom', () => {
    expect(touchBindings('orbit', true)).toEqual({ ONE: THREE.TOUCH.ROTATE, TWO: THREE.TOUCH.DOLLY_PAN });
  });
  it('edit on a coarse pointer frees one finger; two fingers still pan / zoom', () => {
    expect(touchBindings('edit', true)).toEqual({ ONE: -1, TWO: THREE.TOUCH.DOLLY_PAN });
  });
  it('edit is ignored on a fine pointer so a mouse device can never lose orbit', () => {
    expect(touchBindings('edit', false).ONE).toBe(THREE.TOUCH.ROTATE);
  });
  it('labels name the current mode and the switch', () => {
    expect(touchModeLabel('orbit').text).toBe('Orbit');
    expect(touchModeLabel('edit').aria).toMatch(/switch to Orbit/);
  });
});

describe('brush preview geometry', () => {
  it('radius 1 is one cell (ring radius 0.5), bigger radii grow', () => {
    expect(brushWorldRadius(1)).toBe(0.5);
    expect(brushWorldRadius(0)).toBe(0.5);
    expect(brushWorldRadius(2)).toBeGreaterThan(brushWorldRadius(1));
    expect(brushWorldRadius(5)).toBeGreaterThan(brushWorldRadius(4));
  });
  it('the ring encloses every cell the brush footprint touches', () => {
    for (let r = 1; r <= 5; r++) {
      const cells = brushFootprint([0, 0, 0], 4, r); // face direction +Y: footprint spreads in x / z
      const R = brushWorldRadius(r);
      for (let i = 0; i < cells.length; i += 3) {
        const d = Math.hypot(cells[i], cells[i + 2]);
        expect(d).toBeLessThanOrEqual(R - 0.5 + 1e-9);
      }
    }
  });
  it('is centred on the hovered face, nudged out along its normal', () => {
    const [x, y, z] = brushCenter({ x: 2, y: 3, z: 4, nx: 0, ny: 1, nz: 0 });
    expect(x).toBe(2.5); expect(z).toBe(4.5);
    expect(y).toBeGreaterThan(4); expect(y).toBeLessThan(4.1);
    expect(brushCenter({ x: 0, y: 0, z: 0, nx: -1, ny: 0, nz: 0 })[0]).toBeLessThan(0);
  });
});

describe('tool rail tooltips', () => {
  it('shows the shortcut next to the name', () => {
    expect(tipText('Move', 'G')).toBe('Move (G)');
    expect(tipText('Fit view')).toBe('Fit view');
  });
});
