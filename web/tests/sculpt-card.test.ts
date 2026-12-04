import { describe, expect, it } from 'vitest';
import { SCULPT_HINTS, SCULPT_HINTS_BLENDER, hintsText } from '../src/ui/statusbar';

describe('sculpt selection hints', () => {
  it('status bar names Alt+click for the whole flat face', () => {
    expect(hintsText(SCULPT_HINTS)).toContain('Alt+click whole flat face');
    expect(hintsText(SCULPT_HINTS_BLENDER)).toContain('Alt+click whole flat face');
  });
  it('status bar names Scale (S) and Move soft (G)', () => {
    expect(hintsText(SCULPT_HINTS)).toContain('S scale · G move soft');
    expect(hintsText(SCULPT_HINTS_BLENDER)).toContain('S scale · G move soft');
  });
});

import { specOf } from '../src/gen/params';
describe('group rotation controls', () => {
  it('borrow the rotate_x spec from a real shape type', () => {
    expect(specOf('BOX').params.find((q) => q.key === 'rotate_x')).toBeTruthy();
  });
});
