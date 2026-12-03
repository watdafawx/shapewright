// Shared handles passed to every panel.

import type { Store } from './store';
import type { GenClient } from './client';
import type { SchematicRegistry } from './schematics';
import type { Thumbs } from './thumbs';
import type { FitSetting } from './fitPanel';

export interface Ctx {
  store: Store;
  client: GenClient;
  schematics: SchematicRegistry;
  thumbs: Thumbs;
  fit: FitSetting;
  /** import a file picked by the user (schematic, preset, share code) */
  importFiles(files: FileList | File[]): Promise<void>;
}
