import { describe, expect, it } from 'vitest';
import { SCULPT_HINTS, SCULPT_HINTS_BLENDER, hintsText } from '../src/ui/statusbar';

describe('sculpt selection hints', () => {
  it('status bar names Alt+click for the whole flat face', () => {
    expect(hintsText(SCULPT_HINTS)).toContain('Alt+click whole flat face');
    expect(hintsText(SCULPT_HINTS_BLENDER)).toContain('Alt+click whole flat face');
  });
});
