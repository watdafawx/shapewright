package io.github.watdafawx.shapewright.shape;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * Built-in formula presets for {@link ShapeType#EQUATION}, each with optional Desmos-style tweakable
 * sliders ({@code a} and {@code b}) so players can explore shapes visually without knowing math syntax.
 */
public final class EquationPresets {

    /** A friendly numeric slider bound to {@code {a}} or {@code {b}} in a preset's template. */
    public record Slider(String labelKey, double min, double max, double step, double defaultValue) {}

    /**
     * One ready-to-build equation preset.
     *
     * @param id        translation suffix under {@code shapewright.equation.preset.<id>}
     * @param template  expression with optional {@code {a}} / {@code {b}} placeholders
     * @param mode      {@code eq_mode} index (0 curve, 1 below, 2 above, 3 surface, 4 solid, 5 volume)
     * @param scale     {@code eq_scale} (blocks per formula unit)
     * @param size      X half-width in blocks
     * @param length    Y half-length in blocks
     * @param height    extrusion height for curve/fill modes
     * @param thickness line/shell thickness in blocks
     * @param paramA    optional first tweak slider ({@code {a}})
     * @param paramB    optional second tweak slider ({@code {b}})
     */
    public record Preset(String id, String template, int mode, double scale, int size, int length, int height,
                         int thickness, @Nullable Slider paramA, @Nullable Slider paramB) {
        public String nameKey() {
            return "shapewright.equation.preset." + id;
        }

        public boolean isSurface() {
            return mode >= 3;
        }

        public double defaultA() {
            return paramA != null ? paramA.defaultValue() : 1;
        }

        public double defaultB() {
            return paramB != null ? paramB.defaultValue() : 1;
        }

        /** Default formula with default slider values. */
        public String formula() {
            return formula(defaultA(), defaultB());
        }

        /** Formats the template with the given slider values, tidying trivial {@code 1*} coefficients. */
        public String formula(double a, double b) {
            String out = substitute(template, "{a}", a);
            out = substitute(out, "{b}", b);
            return out;
        }

        /** Applies this preset with default slider values to {@code base}. */
        public ShapeParams applyTo(ShapeParams base) {
            return applyTo(base, defaultA(), defaultB());
        }

        /** Applies this preset's formula and proportions to {@code base}, keeping orientation, sizing, parts, etc. */
        public ShapeParams applyTo(ShapeParams base, double a, double b) {
            return base.withSchematic(formula(a, b))
                    .withSize(size)
                    .with("length", length)
                    .with("eq_mode", mode)
                    .with("eq_scale", scale)
                    .with("height", height)
                    .with("thickness", thickness);
        }
    }

    private static String substitute(String text, String token, double value) {
        int idx = text.indexOf(token);
        if (idx < 0) return text;
        String num = formatNum(value);
        StringBuilder sb = new StringBuilder();
        int from = 0;
        while (idx >= 0) {
            sb.append(text, from, idx);
            int after = idx + token.length();
            boolean followedByTerm = after < text.length() && (Character.isLetter(text.charAt(after)) || text.charAt(after) == '(');
            // Tidy "1sin(x)" -> "sin(x)" and "1x" -> "x" while keeping standalone "1" or "1 + ..."
            if ("1".equals(num) && followedByTerm) {
                // omit redundant 1 coefficient
            } else {
                sb.append(num);
            }
            from = after;
            idx = text.indexOf(token, from);
        }
        sb.append(text, from, text.length());
        return sb.toString();
    }

    public static String formatNum(double value) {
        double rounded = Math.round(value * 100.0) / 100.0;
        if (Math.abs(rounded - Math.rint(rounded)) < 1e-9) {
            return String.valueOf((long) Math.rint(rounded));
        }
        String s = String.valueOf(rounded);
        if (s.contains(".")) {
            while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
            if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static Slider s(String key, double min, double max, double step, double def) {
        return new Slider("shapewright.equation.slider." + key, min, max, step, def);
    }

    public static final List<Preset> ALL = List.of(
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
    );

    /** Returns the preset matching the current formula and mode, if any. */
    public static Optional<Preset> match(ShapeParams params) {
        String text = params.text().trim();
        int mode = params.getInt("eq_mode");
        for (Preset p : ALL) {
            if (p.mode == mode && p.formula().equals(text)) return Optional.of(p);
        }
        return Optional.empty();
    }

    private EquationPresets() {}
}
