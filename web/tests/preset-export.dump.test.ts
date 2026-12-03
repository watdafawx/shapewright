import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { describe, it } from 'vitest';
import { defaultParams, generate, normalize } from '../src/gen';
import { paramsToJson } from '../src/io';
import type { ShapeParams } from '../src/gen/types';

// Dumps web-exported preset .json files plus the web-generated cells, so the Java mod can load
// them (PresetImportCheck.java) and compare. Only runs when PRESET_DUMP_DIR is set.
const dir = process.env.PRESET_DUMP_DIR;
const maybe = dir ? describe : describe.skip;

function make(type: string, size: number, values: Record<string, number>, hollow = false): ShapeParams {
  const d = defaultParams(type);
  return normalize({ ...d, size, hollow, values: { ...d.values, ...values } });
}

maybe('web preset export for the mod', () => {
  it('writes presets', () => {
    const out = dir as string;
    mkdirSync(join(out, 'designs'), { recursive: true });
    const cases: Record<string, ShapeParams> = {
      web_twisted_spire: make('PRISM', 5, { sides: 6, height: 20, taper: 0.8, twist: 180 }, true),
      web_gear: make('GEAR', 9, {}),
      web_hollow_sphere: make('SPHERE', 12, {}, true),
      web_torus: make('TORUS', 10, {}),
      web_dome_noise: make('DOME', 14, { noise: 0.5, seed: 7 }, true),
    };
    const pagoda = make('FRUSTUM', 6, { height: 5, sides: 4, top_ratio: 0.7 }, true);
    pagoda.parts = [
      { shape: make('FRUSTUM', 8, { height: 2, sides: 4, top_ratio: 0.65 }, true), operation: 'UNITE', x: 0, y: 5, z: 0, block: '', repeat: 1, camo: '' },
      { shape: make('PYRAMID', 5, { height: 4 }, true), operation: 'UNITE', x: 0, y: 11, z: 0, block: '', repeat: 2, camo: '' },
      { shape: make('SPHERE', 3, {}), operation: 'SUBTRACT', x: 0, y: 3, z: 0, block: '', repeat: 1, camo: '' },
    ];
    cases.web_pagoda_parts = normalize(pagoda);

    const expected: Record<string, number[]> = {};
    for (const [id, p] of Object.entries(cases)) {
      const json = JSON.parse(paramsToJson(p)) as Record<string, unknown>;
      json.id = id; json.name = id;
      writeFileSync(join(out, 'designs', `${id}.json`), JSON.stringify(json, null, 2));
      expected[id] = Array.from(generate(p).cells);
    }
    writeFileSync(join(out, 'expected.json'), JSON.stringify(expected));
  });
});
