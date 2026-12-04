// Selection ids for groups. Selection indices elsewhere: -1 none, MAIN_SEL (-2) the main shape, 0..n-1 parts.
// A group selects as GROUP_SEL_BASE - groupIndex (groupIndex = position in ShapeParams.groups): -100, -101, ...

export const GROUP_SEL_BASE = -100;
export const groupSel = (groupIndex: number): number => GROUP_SEL_BASE - groupIndex;
export const isGroupSel = (sel: number): boolean => sel <= GROUP_SEL_BASE;
export const groupIndexOf = (sel: number): number => GROUP_SEL_BASE - sel;
