import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { expect, it } from 'vitest';
import { exportLitematic, exportStructureNbt, importAny } from '../src/io';

// Opt-in local interoperability checks. External sample assets never enter the repository.
const directory = process.env.SHAPEWRIGHT_IO_SAMPLE_DIR;
it.skipIf(!directory)('reads external schematic samples and preserves them through both exports', () => {
  const names = readdirSync(directory!).filter(name => /\.(nbt|litematic|schem)$/i.test(name)).slice(0, 10);
  expect(names.length).toBeGreaterThan(0);
  for (const name of names) {
    const source = importAny(readFileSync(join(directory!, name)), name);
    expect(source.voxels.length).toBe(source.size[0] * source.size[1] * source.size[2]);
    expect(source.voxels.some(v => v !== 0)).toBe(true);
    for (const bytes of [exportStructureNbt(source), exportLitematic(source, name)]) {
      const result = importAny(bytes, name);
      expect(result.size, name).toEqual(source.size);
      expect(result.origin, name).toEqual(source.origin);
      expect(result.palette, name).toEqual(source.palette);
      expect(result.voxels, name).toEqual(source.voxels);
    }
  }
  console.info(`IO external samples: ${names.join(', ')}`);
});
