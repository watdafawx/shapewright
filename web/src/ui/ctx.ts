// Shared handles passed to every panel.

import type { Store } from './store';
import type { GenClient } from './client';
import type { SchematicRegistry } from './schematics';
import type { Thumbs } from './thumbs';

export interface Ctx {
  store: Store;
  client: GenClient;
  schematics: SchematicRegistry;
  thumbs: Thumbs;
  /** import a file picked by the user (schematic, preset, share code) */
  importFiles(files: FileList | File[]): Promise<void>;
}
