import { mkdirSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { Grid } from '../src/gen/grid';
import { MOD_DEFS, MOD_KINDS, defaultMod } from '../src/gen/mods';
import { skippedForShape } from '../src/gen/modsSkipped';
import { SCULPT, encodeSculpt } from '../src/gen/sculptCode';
import { encodeShape } from '../src/io/presets';
import type { Group, ModKind, Modifier, Operation, Part, ShapeParams } from '../src/gen/types';

// Writes the web editor's output for shapes that use the editor features the Java mod ported in 5.14.0 (modifier
// stacks, mirror planes, sculpts, groups, hidden shapes) to common/src/test/resources/web-parity/*.json. The mod's
// WebParityTest loads each shape through its own JSON reader and checks it generates exactly the same cells.
// Only runs when WEB_PARITY_DIR is set:
//   WEB_PARITY_DIR=../common/src/test/resources/web-parity npx vitest run tests/web-parity.dump.test.ts
const dir = process.env.WEB_PARITY_DIR;
const maybe = dir ? describe : describe.skip;

function make(type: string, size: number, values: Record<string, number> = {}, hollow = false): ShapeParams {
  const d = defaultParams(type);
  return { ...d, size, hollow, values: { ...d.values, ...values } };
}
function mod(kind: ModKind, v: Record<string, number> = {}, on = true): Modifier {
  const m = defaultMod(kind);
  return { kind, on, v: { ...m.v, ...v } };
}
function part(shape: ShapeParams, operation: Operation, x: number, y: number, z: number, extra: Partial<Part> = {}): Part {
  return { shape, operation, x, y, z, block: '', repeat: 1, camo: '', ...extra };
}
function sculpt(cells: number[][]): ShapeParams {
  const xyz = new Int32Array(cells.flat());
  return { ...defaultParams(SCULPT), sculpt: encodeSculpt(Grid.fromList(xyz)) };
}

/** A lumpy, asymmetric test sculpt: an L of columns with a hole, so turns and mirrors show. */
function lumpCells(): number[][] {
  const out: number[][] = [];
  for (let y = 0; y < 7; y++) for (let z = -2; z <= 3; z++) for (let x = -3; x <= 4; x++) {
    const inL = x <= 0 || z <= 0;
    const hole = x === -1 && z === -1 && y > 1 && y < 5;
    if (inL && !hole && (y < 4 || (x + z + y) % 3 !== 0)) out.push([x, y, z]);
  }
  return out;
}

/** Non-default values for every kind, so each one is exercised away from its defaults. */
const NON_DEFAULT: Record<ModKind, Record<string, number>[]> = {
  mirror: [{ x: 1, y: 0, z: 1, mode: 0 }, { x: 0, y: 1, z: 0, mode: 1 }],
  array: [{ count: 4, dx: 5, dy: 2, dz: -3 }],
  radial: [{ count: 5, radius: 9, axis: 1 }, { count: 3, radius: 4, axis: 0 }],
  extrude: [{ axis: 1, side: 0, length: 5, depth: 2, taper: 0 }, { axis: 0, side: 2, length: 3, depth: 1, taper: 0.5 }, { axis: 2, side: 1, length: 6, depth: 3, taper: 0.25 }],
  hollow: [{ thickness: 2 }],
  smooth: [{ passes: 2 }],
  stretch: [{ x: 1.5, y: 0.6, z: 2.25 }],
  taper: [{ amount: 0.7, axis: 0, origin: 0 }, { amount: -1.5, axis: 1, origin: 1 }],
  twist: [{ degrees: 135, axis: 0, origin: 0 }, { degrees: -60, axis: 3, origin: 2 }],
  bend: [{ degrees: 70, axis: 0, origin: 0 }, { degrees: -120, axis: 2, origin: 1 }],
  shear: [{ amount: 6, axis: 0, origin: 0 }, { amount: -3.5, axis: 1, origin: 2 }],
  wave: [{ amount: 2, length: 8, axis: 0, origin: 0 }, { amount: -4, length: 5, axis: 3, origin: 1 }],
  grow: [{ amount: 2 }, { amount: -1 }],
  noise: [{ amount: 2, seed: 42 }],
  decimate: [{ percent: 35, seed: 7 }],
};

function cases(): Record<string, ShapeParams> {
  const out: Record<string, ShapeParams> = {};
  // Every modifier kind with non-default values, alone on a few base shapes
  const bases: [string, ShapeParams][] = [
    ['cyl', make('CYLINDER', 4, { height: 9 })],
    ['prism', make('PRISM', 5, { sides: 5, height: 7 }, true)],
  ];
  for (const kind of MOD_KINDS) {
    if (!MOD_DEFS[kind]) continue;
    NON_DEFAULT[kind].forEach((v, i) => {
      for (const [name, base] of bases) out[`mod_${kind}_${i}_${name}`] = { ...base, mods: [mod(kind, v)] };
    });
  }
  // Stacks: order matters, a switched-off entry does nothing, values out of range get clamped
  out.stack_twist_array_hollow = { ...make('BOX', 3, { length: 4, height: 10 }), mods: [mod('twist', { degrees: 90 }), mod('array', { count: 3, dx: 0, dy: 0, dz: 8 }), mod('hollow', { thickness: 1 })] };
  out.stack_off_entry = { ...make('SPHERE', 5), mods: [mod('grow', { amount: 3 }, false), mod('decimate', { percent: 50, seed: 3 }), mod('mirror', { x: 0, y: 1, z: 0, mode: 0 })] };
  out.stack_clamped_values = { ...make('SPHERE', 4), mods: [mod('array', { count: 99, dx: 500, dy: 0, dz: 0 }), mod('noise', { amount: 1.6, seed: 12.4 })] };
  out.stack_with_classic_deform = { ...make('PRISM', 4, { sides: 6, height: 12, twist: 60, taper: 0.3 }), mods: [mod('bend', { degrees: 40 }), mod('smooth', { passes: 1 })] };
  out.stack_upright = { ...make('ARCH', 6), orientation: 'UPRIGHT_EW', mods: [mod('extrude', { axis: 2, side: 2, length: 3 }), mod('taper', { amount: 0.5, axis: 2, origin: 1 })] };
  out.stack_rotated = { ...make('BOX', 3, { length: 6, height: 4, rotate_y: 30, rotate_x: 15 }), mods: [mod('radial', { count: 4, radius: 6 })] };
  out.stack_anchor = { ...make('CONE', 5, { anchor_x: 2, anchor_y: -3 }), mods: [mod('shear', { amount: 4 })] };
  // A step that would build an oversized grid is skipped; the steps after it still run
  out.stack_over_limit = { ...make('SPHERE', 40, {}, true), mods: [mod('array', { count: 32, dx: 128, dy: 128, dz: 0 }), mod('hollow', { thickness: 1 }), mod('decimate', { percent: 60, seed: 1 })] };
  // Mods on a part, and parts of a modded main
  const tower = make('CYLINDER', 3, { height: 8 });
  tower.mods = [mod('twist', { degrees: 45 })];
  tower.parts = [
    part({ ...make('SPHERE', 3), mods: [mod('stretch', { x: 2, y: 1, z: 0.5 })] }, 'UNITE', 0, 9, 0),
    part({ ...make('BOX', 2), mods: [mod('array', { count: 3, dx: 0, dy: 3, dz: 0 })] }, 'SUBTRACT', 2, 0, 0),
    part({ ...make('PYRAMID', 3), mods: [mod('wave', { amount: 2, length: 6 })] }, 'UNITE', -6, 0, 0, { repeat: 3 }),
  ];
  out.parts_with_mods = tower;

  // Mirror planes: even values (between blocks), odd values (through a block), negative, on parts
  out.mirror_main_even = { ...make('WEDGE', 4), mirror: { x: 10 } };
  out.mirror_main_odd = { ...make('WEDGE', 4), mirror: { x: 7, z: -3 } };
  out.mirror_main_all = { ...make('STAR', 5), mirror: { x: -4, y: 1, z: 9 } };
  const mp = make('BOX', 2);
  mp.parts = [
    part({ ...make('CONE', 3), mirror: { x: 15 } }, 'UNITE', 6, 0, 0),
    part({ ...make('SPHERE', 2), mirror: { y: -1, z: 4 } }, 'EXCLUDE', 0, 4, 2),
  ];
  out.mirror_parts = mp;
  out.mirror_with_mods = { ...make('PRISM', 3, { sides: 3, height: 6 }), mirror: { x: 9 }, mods: [mod('bend', { degrees: 60 })] };

  // Hidden: a hidden main still sets the repeat pivot; a hidden part adds nothing
  const hm = make('SPHERE', 4);
  hm.hidden = true;
  hm.parts = [part(make('BOX', 2), 'UNITE', 7, 0, 0, { repeat: 4 }), part(make('CYLINDER', 1, { height: 4 }), 'UNITE', 0, 5, 0)];
  out.hidden_main = hm;
  const hp = make('BOX', 4);
  hp.parts = [part({ ...make('SPHERE', 3), hidden: true }, 'SUBTRACT', 0, 2, 0), part(make('CONE', 2), 'UNITE', 0, 4, 0)];
  out.hidden_part = hp;

  // Sculpts
  out.sculpt_lump = sculpt(lumpCells());
  out.sculpt_default_cube = { ...defaultParams(SCULPT), sculpt: 'not a sculpt' };
  out.sculpt_empty = { ...defaultParams(SCULPT), sculpt: '0,0,0,0,0,0;' };
  out.sculpt_offset_origin = sculpt([[100, 50, -30], [101, 50, -30], [100, 51, -30], [100, 52, -29], [103, 53, -27]]);
  out.sculpt_mods = { ...sculpt(lumpCells()), mods: [mod('twist', { degrees: 90, axis: 2 }), mod('mirror', { x: 1, y: 0, z: 0, mode: 1 })] };
  out.sculpt_rotated = { ...sculpt(lumpCells()), values: { ...defaultParams(SCULPT).values, rotate_y: 90, anchor_x: 1 } };
  const sp = make('BOX', 3);
  sp.parts = [part(sculpt(lumpCells()), 'UNITE', 5, 0, 0), part({ ...sculpt([[0, 0, 0], [0, 1, 0], [0, 2, 0]]), mirror: { x: 3 } }, 'SUBTRACT', 0, 1, 0)];
  out.sculpt_parts = sp;

  // Groups
  const g1 = make('BOX', 5);
  g1.parts = [
    part(make('SPHERE', 3), 'UNITE', 0, 6, 0, { group: 'cap' }),
    part(make('CYLINDER', 1, { height: 6 }), 'SUBTRACT', 0, 4, 0, { group: 'cap' }),
    part(make('BOX', 2), 'UNITE', 4, 6, 0, { group: 'cap' }),
    part(make('CONE', 2), 'UNITE', -6, 0, 0),
  ];
  g1.groups = [{ id: 'cap', operation: 'UNITE', x: 0, y: 2, z: 0, repeat: 1 }];
  out.group_basic = g1;
  const g2 = make('CYLINDER', 6, { height: 6 });
  g2.parts = [
    part(make('BOX', 2), 'UNITE', 7, 0, 0, { group: 'ring' }),
    part(make('SPHERE', 2), 'EXCLUDE', 8, 2, 0, { group: 'ring' }),
    part(make('BOX', 3), 'UNITE', 0, 6, 0, { group: 'cut' }),
    part(make('SPHERE', 4), 'INTERSECT', 0, 7, 0, { group: 'cut' }),
  ];
  g2.groups = [
    { id: 'ring', operation: 'UNITE', x: 0, y: 1, z: 0, repeat: 6, mods: [mod('twist', { degrees: 30 })] },
    { id: 'cut', operation: 'SUBTRACT', x: 0, y: -2, z: 0, repeat: 1 },
  ];
  out.group_repeat_mods = g2;
  const g3 = make('SPHERE', 6);
  g3.parts = [
    part(make('BOX', 4), 'UNITE', 3, 0, 0, { group: 'a' }),
    part(make('BOX', 2), 'UNITE', 0, 0, 5, { group: 'b' }),
    part(make('CYLINDER', 2, { height: 3 }), 'UNITE', -4, 0, 0, { group: 'b' }),
  ];
  g3.groups = [
    { id: 'a', operation: 'INTERSECT', x: 1, y: 0, z: -1, repeat: 1, mirror: { x: 0 } },
    { id: 'b', operation: 'EXCLUDE', x: 0, y: 3, z: 0, repeat: 2, mirror: { z: 3 }, mods: [mod('grow', { amount: 1 }), mod('decimate', { percent: 25, seed: 9 })] },
  ];
  out.group_intersect_exclude_mirror = g3;
  const g4 = make('BOX', 4);
  g4.parts = [
    part(make('SPHERE', 3), 'UNITE', 0, 5, 0, { group: 'gone' }),
    part(make('SPHERE', 3), 'UNITE', 0, 0, 6, { group: 'empty' }),
    part(make('CONE', 2), 'UNITE', 6, 0, 0, { group: 'half' }),
    part({ ...make('CONE', 3), hidden: true }, 'UNITE', -6, 0, 0, { group: 'half' }),
    part(make('BOX', 1), 'UNITE', 0, 0, -6, { group: 'nosuch' }),
  ];
  g4.groups = [
    { id: 'gone', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 1, hidden: true },
    // A group whose only member subtracts has no box: it changes nothing even with INTERSECT
    { id: 'empty', operation: 'INTERSECT', x: 0, y: 0, z: 0, repeat: 1 },
    { id: 'half', operation: 'UNITE', x: 0, y: 1, z: 0, repeat: 1, name: 'Half  \u0001 hidden' },
  ];
  g4.parts[1].operation = 'SUBTRACT';
  out.group_hidden_empty_unknown = g4;
  const g5 = make('PRISM', 4, { sides: 6, height: 4 });
  g5.parts = [part(sculpt(lumpCells()), 'UNITE', 6, 0, 0, { group: 'sc' }), part({ ...make('BOX', 2), mods: [mod('shear', { amount: 2 })] }, 'UNITE', 6, 7, 0, { group: 'sc' })];
  g5.groups = [{ id: 'sc', operation: 'UNITE', x: 0, y: 0, z: 0, repeat: 3, mods: [mod('radial', { count: 2, radius: 3, axis: 1 })], mirror: { y: 2 } }];
  g5.mirror = { z: 1 };
  out.group_sculpt_member_radial = g5;

  // Names (normalised; no effect on the cells)
  out.named = { ...make('BOX', 2), name: '  Front\twall  ' };

  // PATH sizing: the JSON leaves the control points out; one placement at the anchor
  out.path_sizing = { ...make('CYLINDER', 2, { height: 3 }), sizing: 'PATH', mods: [mod('array', { count: 2, dx: 3, dy: 0, dz: 0 })] };

  // Stress: big shape, long stack, everything together
  const big = make('SPHERE', 22, {}, true);
  big.mods = [mod('stretch', { x: 1.5, y: 1, z: 1 }), mod('twist', { degrees: 45, axis: 2 }), mod('noise', { amount: 1, seed: 5 }), mod('hollow', { thickness: 2 }),
    mod('radial', { count: 3, radius: 30, axis: 1 }), mod('mirror', { x: 0, y: 1, z: 0, mode: 0 }), mod('smooth', { passes: 1 }), mod('decimate', { percent: 10, seed: 2 })];
  big.mirror = { x: 81 };
  big.parts = [part({ ...make('TORUS', 10), mods: [mod('wave', { amount: 3, length: 10 })] }, 'UNITE', 0, 25, 0, { group: 'top' }),
    part(make('CYLINDER', 4, { height: 30 }), 'SUBTRACT', 0, 10, 0, { group: 'top' }),
    part(make('BOX', 3), 'UNITE', 40, 0, 0, { repeat: 5 })];
  big.groups = [{ id: 'top', operation: 'UNITE', x: 0, y: 4, z: 0, repeat: 1, mods: [mod('extrude', { axis: 1, side: 0, length: 3, taper: 0.3 })] }];
  out.stress_everything = big;
  return out;
}

maybe('web parity fixtures for the mod', () => {
  it('writes fixtures', () => {
    const out = dir as string;
    mkdirSync(out, { recursive: true });
    for (const f of readdirSync(out)) if (f.endsWith('.json')) rmSync(join(out, f));
    for (const [id, raw] of Object.entries(cases())) {
      const p = normalize(raw);
      const res = generate(p);
      const skipped = (skippedForShape(p) ?? []).map((s) => ({ index: s.index, kind: s.kind }));
      const fixture = { id, shape: encodeShape(p), cells: Array.from(res.cells), labels: Array.from(res.labels), skipped };
      writeFileSync(join(out, `${id}.json`), JSON.stringify(fixture) + '\n');
    }
  }, 300_000);
});
