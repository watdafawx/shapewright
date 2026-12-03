import type { ShapeParams } from './types';

export interface Slider { labelKey: string; min: number; max: number; step: number; defaultValue: number; }
export class Preset {
  constructor(
    public readonly id: string, public readonly template: string, public readonly mode: number,
    public readonly scale: number, public readonly size: number, public readonly length: number,
    public readonly height: number, public readonly thickness: number,
    public readonly paramA: Slider | null, public readonly paramB: Slider | null,
  ) {}
  nameKey(): string { return `shapewright.equation.preset.${this.id}`; }
  isSurface(): boolean { return this.mode >= 3; }
  defaultA(): number { return this.paramA?.defaultValue ?? 1; }
  defaultB(): number { return this.paramB?.defaultValue ?? 1; }
  formula(a = this.defaultA(), b = this.defaultB()): string {
    return substitute(substitute(this.template, '{a}', a), '{b}', b);
  }
  applyTo(base: ShapeParams, a = this.defaultA(), b = this.defaultB()): ShapeParams {
    return { ...base, schematic: this.formula(a, b), size: this.size,
      values: { ...base.values, length: this.length, eq_mode: this.mode, eq_scale: this.scale,
        height: this.height, thickness: this.thickness } };
  }
}

function substitute(text: string, token: string, value: number): string {
  const num = formatNum(value);
  return text.split(token).map((part, i) => i === 0 ? part :
    (num === '1' && /^[\p{L}(]/u.test(part) ? '' : num) + part).join('');
}

export function formatNum(value: number): string {
  const scaled = value * 100;
  const roundedLong = Number.isNaN(scaled) ? 0 : scaled >= 9223372036854775808 ? 9223372036854775808
    : scaled <= -9223372036854775808 ? -9223372036854775808 : Math.round(scaled);
  const rounded = roundedLong / 100;
  if (Math.abs(rounded - Math.round(rounded)) < 1e-9) return BigInt(Math.round(rounded)).toString();
  return String(rounded).replace(/(\.\d*?)0+$/, '$1').replace(/\.$/, '');
}
function s(key: string, min: number, max: number, step: number, defaultValue: number): Slider {
  return { labelKey: `shapewright.equation.slider.${key}`, min, max, step, defaultValue };
}

export const ALL: readonly Preset[] = [
            // 2D curves & fills
            new Preset("sine_wave", "y = {a}sin({b}x)", 0, 1, 12, 6, 1, 1,
                    s("amplitude", 0.5, 8, 0.5, 2), s("frequency", 0.2, 2.5, 0.1, 1)),
            new Preset("parabola", "y = x^2 / {a}", 0, 1, 10, 14, 1, 1,
                    s("width", 1, 16, 1, 6), null),
            new Preset("heart", "(x^2 + y^2 - {a})^3 = {b}x^2 y^3", 0, 8, 12, 12, 1, 1,
                    s("size", 0.5, 2.0, 0.1, 1), s("pinch", 0.4, 2.5, 0.1, 1)),
            new Preset("star", "|x|^(2/3) + |y|^(2/3) = {a}", 0, 4, 12, 12, 1, 1,
                    s("size", 1.0, 3.5, 0.25, 2), null),
            new Preset("infinity", "(x^2 + y^2)^2 = {a}(x^2 - y^2)", 0, 5, 12, 8, 1, 1,
                    s("span", 1, 8, 0.5, 4), null),
            new Preset("arch_fill", "y < -x^2 / {a} + {b}", 1, 1, 10, 10, 1, 1,
                    s("spread", 2, 16, 1, 8), s("height", 2, 12, 1, 8)),
            // 3D surfaces & terrain
            new Preset("ripple", "z = {a}cos({b}sqrt(x^2 + y^2))", 3, 1.5, 14, 14, 1, 1,
                    s("amplitude", 0.5, 6, 0.5, 2), s("frequency", 0.3, 2.5, 0.1, 1)),
            new Preset("waves", "z = {a}sin({b}x) + {a}cos({b}y)", 3, 2, 14, 14, 1, 1,
                    s("amplitude", 0.5, 5, 0.5, 1), s("frequency", 0.3, 2.5, 0.1, 1)),
            new Preset("saddle", "z = (x^2 - y^2) / {a}", 3, 1.5, 12, 12, 1, 1,
                    s("curve", 2, 16, 1, 6), null),
            new Preset("bowl", "z = (x^2 + y^2) / {a}", 3, 1, 12, 12, 1, 1,
                    s("depth", 3, 24, 1, 10), null),
            new Preset("rolling_hills", "z = {a}sin(x/{b})cos(y/{b}) + 1.5cos(x/2)", 4, 1, 14, 14, 1, 1,
                    s("height", 1, 8, 0.5, 3), s("spread", 1.5, 8, 0.5, 3)),
            new Preset("volcano", "z = {a}exp(-(x^2+y^2)/18) - {b}exp(-(x^2+y^2)/2)", 4, 1.5, 14, 14, 1, 1,
                    s("peak", 2, 10, 0.5, 5), s("crater", 0, 8, 0.5, 3)),
            new Preset("terrace", "z = floor(sqrt(x^2 + y^2) / {a})", 4, 1, 12, 12, 1, 1,
                    s("step_size", 1, 6, 0.5, 2), null),
            new Preset("tent", "z = max(0, {a} - |x| - |y|)", 3, 1, 10, 10, 1, 1,
                    s("height", 3, 16, 1, 8), null),
            // 3D volumes: f(x, y, z), size / length / height are the half-extents of the box that is searched
            new Preset("ring_band", "max(|sqrt(x^2 + y^2) - {a}| - 3, -z - 1, z - 1 - floor(2mod(atan2(y, x){b}/tau, 1))) < 0",
                    5, 1, 30, 30, 3, 1,
                    s("radius", 8, 28, 1, 24), s("teeth", 4, 64, 1, 24)),
            new Preset("crescent_shard", "max(sqrt((x/1.5)^2 + y^2) - {a}, {a} - sqrt((x/1.5)^2 + (y - {b})^2), |z| - 1) < 0",
                    5, 1, 14, 12, 2, 1,
                    s("size", 4, 12, 1, 8), s("curl", 1, 8, 1, 4)),
            new Preset("crystal_cage", "min(max({a} - 1.5 - max(min(|x|, |y|), min(|y|, |z|), min(|x|, |z|)), max(|x|, |y|, |z|) - {a}), |x| + |y| + |z| - {b}) < 0",
                    5, 1, 14, 14, 14, 1,
                    s("size", 5, 13, 1, 9), s("core", 1, 8, 1, 4)),
            new Preset("rock_noise", "sqrt(x^2 + y^2 + z^2) + {a}noise(x/4, y/4, z/4) < {b}",
                    5, 1, 14, 14, 14, 1,
                    s("roughness", 0, 8, 0.5, 3), s("size", 4, 13, 1, 9))
];

export function match(params: ShapeParams): Preset | undefined {
  const text = params.schematic.trim(), mode = Math.floor((params.values.eq_mode ?? 0) + 0.5);
  return ALL.find(p => p.mode === mode && p.formula() === text);
}
export const EquationPresets = { ALL, match, formatNum };
