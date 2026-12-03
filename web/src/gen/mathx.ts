// Small numeric helpers shared by the generators, matching java.lang.Math behaviour where it matters.

/** Math.toRadians as in JDK 9+: angdeg * DEGREES_TO_RADIANS */
export const toRad = (deg: number): number => deg * 0.017453292519943295;
/** Math.toDegrees as in JDK 9+ */
export const toDeg = (rad: number): number => rad * 57.29577951308232;
export const hyp = (a: number, b: number): number => Math.sqrt(a * a + b * b);
/** Math.floorDiv for integers */
export const fdiv = (a: number, b: number): number => Math.floor(a / b);
/** Math.floorMod for integers */
export const fmod = (a: number, b: number): number => ((a % b) + b) % b;
