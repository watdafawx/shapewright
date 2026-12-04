// Project / design file schema version. The Java port and older web builds read `v`; a file from a newer Shapewright
// is refused with a clear message instead of being half-read. Missing `v` counts as version 1 (the first format).

export const SCHEMA_VERSION = 1;

/** Accepts a missing value or any integer 1..SCHEMA_VERSION. Throws a readable Error otherwise. */
export function checkProjectVersion(v: unknown): number {
  if (v === undefined || v === null) return 1;
  if (typeof v !== 'number' || !Number.isFinite(v) || !Number.isInteger(v) || v < 1) throw new Error('Not a Shapewright project (bad version)');
  if (v > SCHEMA_VERSION) throw new Error(`This file was made by a newer Shapewright (version ${v})`);
  return v;
}
