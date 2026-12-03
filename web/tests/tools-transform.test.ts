import { describe, expect, it } from 'vitest';
import {
  center, crop, flip, mirrorComplete, pad, resizeBox, rotateX, rotateY, rotateZ, scale, symmetrize, translate, transformState, trim, compact, matRotY,
} from '../src/tools/index.js';
import { at, makeGrid, POOL, randomGrid, sameGrid, states } from './tools-util.js';

describe('rotation', () => {
  const g = randomGrid([5, 3, 4], 7, POOL, 0.6, [10, -2, 3]);

  it('rotating 4 quarter turns is the identity (all three axes)', () => {
    let a = g, b = g, c = g;
    for (let i = 0; i < 4; i++) {
      a = rotateY(a, 1);
      b = rotateX(b, 1);
      c = rotateZ(c, 1);
    }
    expect(sameGrid(a, compact(g))).toBe(true);
    expect(sameGrid(b, compact(g))).toBe(true);
    expect(sameGrid(c, compact(g))).toBe(true);
  });

  it('rotateY(2) == rotateY(1) twice, rotateY(3) == rotateY(-1)', () => {
    expect(sameGrid(rotateY(g, 2), rotateY(rotateY(g, 1), 1))).toBe(true);
    expect(sameGrid(rotateY(g, 3), rotateY(g, -1))).toBe(true);
    expect(sameGrid(rotateY(g, 0), compact(g))).toBe(true);
  });

  it('moves voxels: north -> east, size swaps x/z, origin stays', () => {
    // 3 wide (x) 1 high 2 deep (z); block at x=2,z=0 (north-east corner)
    const s = makeGrid([3, 1, 2], (x, _y, z) => (x === 2 && z === 0 ? 'minecraft:stone' : null), [5, 6, 7]);
    const r = rotateY(s, 1);
    expect(r.size).toEqual([2, 1, 3]);
    expect(r.origin).toEqual([5, 6, 7]);
    // clockwise from above: (x, z) -> (sz-1-z, x) = (1, 2)
    expect(at(r, 1, 0, 2)).toBe('minecraft:stone');
    expect(r.voxels.reduce((n, v) => n + (v ? 1 : 0), 0)).toBe(1);
  });

  it('rotates stairs facing north -> east -> south -> west', () => {
    const s = 'minecraft:oak_stairs[facing=north,half=bottom,shape=straight]';
    expect(transformState(s, matRotY(1))).toBe('minecraft:oak_stairs[facing=east,half=bottom,shape=straight]');
    expect(transformState(s, matRotY(2))).toBe('minecraft:oak_stairs[facing=south,half=bottom,shape=straight]');
    expect(transformState(s, matRotY(3))).toBe('minecraft:oak_stairs[facing=west,half=bottom,shape=straight]');
    const one = makeGrid([1, 1, 1], () => s);
    expect(at(rotateY(one, 1), 0, 0, 0)).toBe('minecraft:oak_stairs[facing=east,half=bottom,shape=straight]');
  });

  it('rotates log axes, fence connections, sign rotation, rails, orientation', () => {
    const m = matRotY(1);
    expect(transformState('minecraft:oak_log[axis=x]', m)).toBe('minecraft:oak_log[axis=z]');
    expect(transformState('minecraft:oak_log[axis=y]', m)).toBe('minecraft:oak_log[axis=y]');
    expect(transformState('minecraft:oak_fence[east=true,north=false,south=true,west=false]', m)).toBe(
      'minecraft:oak_fence[east=false,north=false,south=true,west=true]',
    );
    expect(transformState('minecraft:cobblestone_wall[east=low,north=tall,south=none,up=true,west=none]', m)).toBe(
      'minecraft:cobblestone_wall[east=tall,north=none,south=low,up=true,west=none]',
    );
    expect(transformState('minecraft:oak_sign[rotation=0]', m)).toBe('minecraft:oak_sign[rotation=4]');
    expect(transformState('minecraft:oak_sign[rotation=14]', m)).toBe('minecraft:oak_sign[rotation=2]');
    expect(transformState('minecraft:rail[shape=north_south]', m)).toBe('minecraft:rail[shape=east_west]');
    expect(transformState('minecraft:rail[shape=south_east]', m)).toBe('minecraft:rail[shape=south_west]');
    expect(transformState('minecraft:rail[shape=ascending_north]', m)).toBe('minecraft:rail[shape=ascending_east]');
    expect(transformState('minecraft:piston[facing=up]', m)).toBe('minecraft:piston[facing=up]');
    expect(transformState('minecraft:stone', m)).toBe('minecraft:stone');
  });

  it('rotateX turns up into north and keeps stairs horizontal', () => {
    expect(transformState('minecraft:piston[facing=up]', rotateXMat())).toBe('minecraft:piston[facing=north]');
    expect(transformState('minecraft:oak_log[axis=y]', rotateXMat())).toBe('minecraft:oak_log[axis=z]');
    // stairs can't face up: unchanged facing for 90 degree roll
    expect(transformState('minecraft:oak_stairs[facing=north,half=bottom]', rotateXMat())).toBe(
      'minecraft:oak_stairs[facing=north,half=bottom]',
    );
    const one = makeGrid([1, 2, 1], (_x, y) => (y === 1 ? 'minecraft:stone' : null));
    const r = rotateX(one, 1); // top block goes north (z = 0), bottom block stays => size [1,1,2]
    expect(r.size).toEqual([1, 1, 2]);
    expect(at(r, 0, 0, 0)).toBe('minecraft:stone');
    expect(at(r, 0, 0, 1)).toBe('minecraft:air');
  });
});

function rotateXMat() {
  // rotateX(1) matrix through the public API
  return [1, 0, 0, 0, 0, 1, 0, -1, 0];
}

describe('flip', () => {
  const g = randomGrid([4, 3, 5], 11, POOL, 0.7, [-3, 4, 9]);

  it('flipping twice is the identity on every axis', () => {
    for (const a of ['x', 'y', 'z'] as const) {
      expect(sameGrid(flip(flip(g, a), a), compact(g))).toBe(true);
    }
  });

  it('mirrors positions and blockstates', () => {
    const s = makeGrid([3, 1, 1], (x) => (x === 0 ? 'minecraft:oak_stairs[facing=east,half=bottom,shape=inner_left]' : null));
    const f = flip(s, 'x');
    expect(at(f, 2, 0, 0)).toBe('minecraft:oak_stairs[facing=west,half=bottom,shape=inner_right]');
    expect(at(f, 0, 0, 0)).toBe('minecraft:air');
  });

  it('swaps door hinges, chest sides, slab/stair halves on y', () => {
    expect(transformState('minecraft:oak_door[facing=east,half=lower,hinge=left,open=false]', [-1, 0, 0, 0, 1, 0, 0, 0, 1])).toBe(
      'minecraft:oak_door[facing=west,half=lower,hinge=right,open=false]',
    );
    expect(transformState('minecraft:chest[facing=north,type=left]', [1, 0, 0, 0, 1, 0, 0, 0, -1])).toBe(
      'minecraft:chest[facing=south,type=right]',
    );
    expect(transformState('minecraft:oak_slab[type=bottom]', [1, 0, 0, 0, -1, 0, 0, 0, 1])).toBe('minecraft:oak_slab[type=top]');
    expect(transformState('minecraft:oak_stairs[facing=north,half=bottom]', [1, 0, 0, 0, -1, 0, 0, 0, 1])).toBe(
      'minecraft:oak_stairs[facing=north,half=top]',
    );
    expect(transformState('minecraft:oak_sign[rotation=4]', [-1, 0, 0, 0, 1, 0, 0, 0, 1])).toBe('minecraft:oak_sign[rotation=12]');
    expect(transformState('minecraft:oak_sign[rotation=3]', [1, 0, 0, 0, 1, 0, 0, 0, -1])).toBe('minecraft:oak_sign[rotation=5]');
  });
});

describe('symmetrize', () => {
  it('copies the low half over the high half (even size) with mirrored states', () => {
    const s = makeGrid([4, 1, 1], (x) => (x === 0 ? 'minecraft:stone' : x === 1 ? 'minecraft:oak_stairs[facing=east,half=bottom]' : x === 3 ? 'minecraft:dirt' : null));
    const r = symmetrize(s, 'x', 'low');
    expect(states(r)).toEqual([
      'minecraft:stone',
      'minecraft:oak_stairs[facing=east,half=bottom]',
      'minecraft:oak_stairs[facing=west,half=bottom]',
      'minecraft:stone',
    ]);
  });
  it('keeps the middle layer of an odd size and supports the high half', () => {
    const s = makeGrid([5, 1, 1], (x) => ['minecraft:stone', null, 'minecraft:gold_block', null, 'minecraft:dirt'][x]);
    expect(states(symmetrize(s, 'x', 'low'))).toEqual(
      ['minecraft:stone', 'minecraft:air', 'minecraft:gold_block', 'minecraft:air', 'minecraft:stone'],
    );
    expect(states(mirrorComplete(s, 'x', 'high'))).toEqual(
      ['minecraft:dirt', 'minecraft:air', 'minecraft:gold_block', 'minecraft:air', 'minecraft:dirt'],
    );
  });
  it('works on y and z too', () => {
    const s = makeGrid([1, 3, 2], (_x, y, z) => (y === 0 && z === 0 ? 'minecraft:stone' : null));
    const ry = symmetrize(s, 'y', 'low');
    expect(at(ry, 0, 2, 0)).toBe('minecraft:stone');
    const rz = symmetrize(s, 'z', 'low');
    expect(at(rz, 0, 0, 1)).toBe('minecraft:stone');
  });
});

describe('translate / center / crop / trim / pad', () => {
  const s = makeGrid([4, 3, 4], (x, y, z) => (x >= 1 && x <= 2 && y === 1 && z === 2 ? 'minecraft:stone' : null), [10, 20, 30]);

  it('translate moves the origin only', () => {
    const t = translate(s, 1, -2, 3);
    expect(t.origin).toEqual([11, 18, 33]);
    expect(t.voxels).toEqual(s.voxels);
    expect(t.voxels).not.toBe(s.voxels);
  });
  it('center sets origin so the grid is centred', () => {
    expect(center(s).origin).toEqual([-2, 20, -2]);
    expect(center(s, 'xyz').origin).toEqual([-2, -1, -2]);
  });
  it('trim crops to content and keeps world positions', () => {
    const t = trim(s);
    expect(t.size).toEqual([2, 1, 1]);
    expect(t.origin).toEqual([11, 21, 32]);
    expect(states(t)).toEqual(['minecraft:stone', 'minecraft:stone']);
    expect(trim(makeGrid([3, 3, 3], () => null)).size).toEqual([0, 0, 0]);
  });
  it('pad grows with air, negative shrinks, pad+trim round trips', () => {
    const p = pad(s, 2);
    expect(p.size).toEqual([8, 7, 8]);
    expect(p.origin).toEqual([8, 18, 28]);
    expect(sameGrid(trim(p), trim(s))).toBe(true);
    const q = pad(s, [1, 0, 0], [0, 2, 0]);
    expect(q.size).toEqual([5, 5, 4]);
    expect(q.origin).toEqual([9, 20, 30]);
    expect(pad(s, -1).size).toEqual([2, 1, 2]);
  });
  it('crop clips to the grid, resizeBox may grow', () => {
    const c = crop(s, [11, 21, 32], [100, 100, 100]);
    expect(c.origin).toEqual([11, 21, 32]);
    expect(c.size).toEqual([3, 2, 2]);
    const r = resizeBox(s, [8, 20, 30], [20, 22, 33]);
    expect(r.size).toEqual([13, 3, 4]);
    expect(at(r, 3, 1, 2)).toBe('minecraft:stone');
  });
});

describe('scale', () => {
  const g = makeGrid([2, 1, 2], (x, _y, z) => (x === z ? 'minecraft:stone' : 'minecraft:dirt'));

  it('enlarges by an integer factor', () => {
    const r = scale(g, 3);
    expect(r.size).toEqual([6, 3, 6]);
    expect(at(r, 0, 0, 0)).toBe('minecraft:stone');
    expect(at(r, 2, 2, 2)).toBe('minecraft:stone');
    expect(at(r, 3, 1, 0)).toBe('minecraft:dirt');
    expect(at(r, 5, 2, 5)).toBe('minecraft:stone');
  });
  it('up then down returns the original', () => {
    const big = scale(g, 2);
    expect(sameGrid(scale(big, -2, 'majority'), compact(g))).toBe(true);
    expect(sameGrid(scale(big, -2, 'nearest'), compact(g))).toBe(true);
  });
  it('majority picks the most frequent value, air included; nearest the centre voxel', () => {
    // 2x2x2 cell: 5 stone, 3 air
    const five = makeGrid([2, 2, 2], (x, y, z) => (x + 2 * (z + 2 * y) < 5 ? 'minecraft:stone' : null));
    expect(at(scale(five, -2, 'majority'), 0, 0, 0)).toBe('minecraft:stone');
    const three = makeGrid([2, 2, 2], (x, y, z) => (x + 2 * (z + 2 * y) < 3 ? 'minecraft:stone' : null));
    expect(at(scale(three, -2, 'majority'), 0, 0, 0)).toBe('minecraft:air');
    expect(at(scale(three, -2, 'nearest'), 0, 0, 0)).toBe('minecraft:stone'); // voxel (0,0,0) is the "centre" of a 2-cell
  });
  it('partial cells at the edge shrink to ceil(size/f)', () => {
    const odd = makeGrid([5, 1, 3], () => 'minecraft:stone');
    expect(scale(odd, -2).size).toEqual([3, 1, 2]);
    expect(scale(odd, [2, 1, -3]).size).toEqual([10, 1, 1]);
  });
});

describe('palette compaction', () => {
  it('drops unused entries, merges duplicates and orders properties', () => {
    const g = {
      origin: [0, 0, 0] as [number, number, number],
      size: [3, 1, 1] as [number, number, number],
      palette: ['minecraft:air', 'minecraft:unused', 'minecraft:oak_stairs[half=bottom,facing=north]', 'minecraft:oak_stairs[facing=north,half=bottom]'],
      voxels: Uint16Array.from([2, 3, 0]),
    };
    const c = compact(g);
    expect(c.palette).toEqual(['minecraft:air', 'minecraft:oak_stairs[facing=north,half=bottom]']);
    expect(Array.from(c.voxels)).toEqual([1, 1, 0]);
  });
});
