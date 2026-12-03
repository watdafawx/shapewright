// What the Tools panels need from the Tools mode shell. Keeps the panels free of the shell's internals.

import type { BlockGrid } from '../gen/types';
import type { DocOp, PaletteStateRef } from './toolsTypes';
import type { DocClient } from './docClient';

export interface SecondDoc { name: string; grid: BlockGrid }

export interface ToolsApi {
  docs: DocClient;
  grid(): BlockGrid | null;
  name(): string;
  /** run an op on the document, push the result on the history and report it in a toast */
  apply(label: string, op: DocOp): Promise<boolean>;
  /** replace the document with a grid made by a converter (undoable) */
  second(): SecondDoc | null;
  loadSecond(file: File): Promise<void>;
  clearSecond(): void;
  onSecond(fn: () => void): void;
  /** the palette of the Shapes mode, for "replace with palette" */
  shapePalette(): PaletteStateRef;
  shapeSeed(): number;
}
