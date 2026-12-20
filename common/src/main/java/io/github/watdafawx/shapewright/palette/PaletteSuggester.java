package io.github.watdafawx.shapewright.palette;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

/**
 * Suggests block palettes from block colors. Colors are compared in CIELAB, where equal distances look
 * about equally different, so "close" means close to the eye. Pure: works on ids, RGB and roughness only.
 * <p>
 * Each mode turns the starting blocks into a list of target colors and picks, for each target, a block
 * near it that is not too close to a block already picked, so a suggestion never repeats the same look.
 * A non-zero {@code seed} picks among the few best matches at random (reroll); seed 0 always takes the best.
 * <p>
 * Every pick also prefers blocks of the first block's material family (same material word, or the same mod
 * for modded blocks, see {@link #familyBonus}), so Create, Chipped or Quark sets pair with their own kind,
 * and blocks about as smooth or busy as the first one ({@link #ROUGHNESS_WEIGHT}).
 */
public final class PaletteSuggester {

    /**
     * A block and the look of its texture.
     *
     * @param rgb       average color (0xRRGGBB)
     * @param roughness spread of the brightness (0 flat, about 0.2 very busy), NaN when not known
     */
    public record Swatch(String id, int rgb, float roughness) {
        public Swatch(String id, int rgb) {
            this(id, rgb, Float.NaN);
        }
    }

    /** Suggestion strategies. */
    public enum Mode {
        /** Dark to light in the first block's color family. */
        SHADES,
        /** The closest colors to the first block. */
        SIMILAR,
        /** Even steps from the first block to the last. */
        BLEND,
        /** Nearby hues on the color wheel. */
        NEIGHBORS,
        /** The first block's color and its opposite, with lighter and darker versions. */
        COMPLEMENT,
        /** Three hues evenly spaced around the wheel. */
        TRIAD,
        /** The first block's hue from near-black to near-white. */
        CONTRAST,
        /**
         * A building palette by the 70/20/10 rule: a calm low-chroma base, a close-value secondary (its
         * weathered twin), a trim with crisp lightness contrast and a matched, more colorful accent. With five
         * or more blocks the order is the floor designer's slots: base, primary, secondary, trim, accent.
         */
        ARCHITECTURAL,
        /** A random colorful block and a random one of the modes above. */
        SURPRISE;

        public String getNameKey() {
            return "shapewright.screen.suggest." + name().toLowerCase(Locale.ROOT);
        }
    }

    /** What a block does in an architectural palette (the floor designer's slots). */
    public enum Role {
        /** The calm field, about 70% of a surface: low chroma, mid lightness. */
        BASE,
        /** Supporting pattern color, part of the 20%: some chroma, clearly lighter or darker than the base. */
        PRIMARY,
        /** The base's weathered twin: close in value and chroma, a little shifted. */
        SECONDARY,
        /** Lines and frames: low chroma, strong lightness contrast with the base. */
        TRIM,
        /** The 10%: the most colorful block, in the palette's hue. */
        ACCENT
    }

    /** Picked blocks must differ from each other by at least this much (CIE76 ΔE; ~2.3 is just noticeable). */
    static final double MIN_DIFFERENCE = 4.0;
    /** A first block up to this chroma is calm enough to be the base of an architectural palette. */
    static final double CALM_CHROMA = 22;
    /** Cost bonus (ΔE units) for a candidate sharing a material word with the first block. */
    static final double STEM_BONUS = 4.0;
    /** Cost bonus for a candidate from the same mod as a modded first block. */
    static final double NAMESPACE_BONUS = 2.0;
    /** Cost (ΔE units) per unit of roughness apart: a nudge of a few units between a flat and a busy texture. */
    static final double ROUGHNESS_WEIGHT = 40;
    /** With a seed, choose among this many best matches. */
    private static final int REROLL_CHOICES = 4;
    /** A role reroll only takes blocks within this much cost of the best, so it never breaks the role. */
    private static final double ROLE_REROLL_SLACK = 8.0;
    /** Hue shifts a reroll may give the primary and accent of an architectural palette. */
    private static final double[] REROLL_SHIFTS = {0, 25, -25, 180, 0, 150, -150};

    /** Words that name a block's form or finish, not its material. */
    private static final Set<String> FORM_WORDS = Set.of(
            "polished", "smooth", "cut", "chiseled", "cracked", "mossy", "carved", "stripped", "waxed",
            "weathered", "exposed", "oxidized", "block", "blocks", "brick", "bricks", "tile", "tiles", "tiled",
            "plank", "planks", "pillar", "slab", "stairs", "wall", "large", "small", "mini", "paved", "pattern",
            "patterned", "layered", "fancy", "ornate", "framed", "glazed", "log", "wood", "stem", "hyphae",
            "top", "side", "of", "the", "and", "casing", "panel", "panels", "shingles", "variant", "solid",
            "raw", "quilted", "chipped", "tiny", "big", "square", "squares", "slabs", "column");
    /** Dye colors and shade words: shared colors are not a shared material. */
    private static final Set<String> COLOR_WORDS = Set.of(
            "white", "orange", "magenta", "light", "blue", "yellow", "lime", "pink", "gray", "grey", "cyan",
            "purple", "brown", "green", "red", "black", "dark", "pale", "bright");

    private PaletteSuggester() {}

    /**
     * As {@link #suggest(Mode, List, List, int, long)}, but the starting blocks whose ids are in {@code keep} are always
     * in it: each takes the place of the suggested block that looks most like it.
     */
    public static List<Swatch> suggest(Mode mode, List<Swatch> start, List<Swatch> all, int count, long seed, Set<String> keep) {
        List<Swatch> out = new ArrayList<>(suggest(mode, start, all, count, seed));
        for (Swatch k : start) {
            if (!keep.contains(k.id()) || out.stream().anyMatch(w -> w.id().equals(k.id()))) continue;
            int at = -1;
            double nearest = Double.POSITIVE_INFINITY;
            for (int i = 0; i < out.size(); i++) {
                if (keep.contains(out.get(i).id())) continue;
                double d = distance(lab(out.get(i).rgb()), lab(k.rgb()));
                if (d < nearest) { nearest = d; at = i; }
            }
            if (at < 0 || out.size() < count) out.add(k); // there is room, or only kept blocks are left
            else out.set(at, k);
        }
        if (mode == Mode.SHADES || mode == Mode.CONTRAST) out.sort(Comparator.comparingDouble(w -> lab(w.rgb())[0]));
        return out;
    }

    /**
     * @param start the palette's current blocks (first and last matter); must not be empty
     * @param all   every block to choose from
     * @param seed  0 for the best matches, anything else for a varied pick
     */
    public static List<Swatch> suggest(Mode mode, List<Swatch> start, List<Swatch> all, int count, long seed) {
        Random rng = seed == 0 ? null : new Random(seed);
        Swatch first = start.getFirst();
        if (mode == Mode.SURPRISE) {
            Random r = rng != null ? rng : new Random(1);
            List<Swatch> colorful = all.stream().filter(w -> lch(lab(w.rgb()))[1] > 18).toList();
            Swatch pick = colorful.isEmpty() ? first : colorful.get(r.nextInt(colorful.size()));
            Mode[] modes = {Mode.SHADES, Mode.NEIGHBORS, Mode.COMPLEMENT, Mode.TRIAD};
            return suggest(modes[r.nextInt(modes.length)], List.of(pick), all, count, r.nextLong() | 1);
        }
        if (mode == Mode.ARCHITECTURAL) return architectural(first, all, count, rng);

        double[] s = lch(lab(first.rgb()));
        List<double[]> targets = new ArrayList<>();
        List<Swatch> pool = all;
        switch (mode) {
            case SIMILAR -> {
                for (int i = 1; i < count; i++) targets.add(s);
            }
            case SHADES -> {
                pool = family(first, all);
                double lo = 100, hi = 0;
                for (Swatch w : pool) { double l = lab(w.rgb())[0]; lo = Math.min(lo, l); hi = Math.max(hi, l); }
                for (int i = 0; i < count; i++) targets.add(new double[]{lo + (hi - lo) * i / Math.max(1, count - 1), s[1], s[2]});
            }
            case BLEND -> {
                double[] a = lab(first.rgb()), b = lab(start.getLast().rgb());
                for (int i = 1; i < count - 1; i++) {
                    double t = (double) i / (count - 1);
                    targets.add(lch(new double[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t, a[2] + (b[2] - a[2]) * t}));
                }
            }
            case NEIGHBORS -> {
                for (int i = 1; i < count; i++) {
                    double step = 30.0 * ((i + 1) / 2) * (i % 2 == 1 ? 1 : -1);
                    targets.add(new double[]{s[0], Math.max(s[1], 20), s[2] + step});
                }
            }
            case COMPLEMENT -> {
                double[][] variants = {{0, 180}, {12, 0}, {12, 180}, {-12, 0}, {-12, 180}, {24, 0}, {24, 180}, {-24, 0}};
                for (int i = 0; i < count - 1; i++) {
                    double[] v = variants[i % variants.length];
                    targets.add(new double[]{clampL(s[0] + v[0]), Math.max(s[1], 20), s[2] + v[1]});
                }
            }
            case TRIAD -> {
                for (int i = 1; i < count; i++) {
                    double lightness = s[0] + (i / 3) * (i % 2 == 0 ? 12 : -12);
                    targets.add(new double[]{clampL(lightness), Math.max(s[1], 20), s[2] + 120 * (i % 3)});
                }
            }
            case CONTRAST -> {
                for (int i = 0; i < count; i++) targets.add(new double[]{15 + 75.0 * i / Math.max(1, count - 1), s[1] * 0.6, s[2]});
            }
            default -> { }
        }

        List<Swatch> picked = new ArrayList<>();
        boolean startsWithSeed = mode != Mode.SHADES && mode != Mode.CONTRAST;
        if (startsWithSeed) picked.add(first);
        for (double[] target : targets) {
            if (picked.size() >= count) break;
            Swatch w = pickNear(labOf(target), pool, picked, first, rng);
            if (w == null && pool != all) w = pickNear(labOf(target), all, picked, first, rng);
            if (w != null) picked.add(w);
        }
        if (mode == Mode.BLEND && count >= 2 && picked.stream().noneMatch(w -> w.id().equals(start.getLast().id()))) {
            picked.add(start.getLast());
        }
        if (mode == Mode.SHADES || mode == Mode.CONTRAST) picked.sort(Comparator.comparingDouble(w -> lab(w.rgb())[0]));
        return picked;
    }

    // -------------------------------------------------------------------------
    // Architectural palettes (70/20/10)
    // -------------------------------------------------------------------------

    /** The roles an architectural suggestion of {@code count} blocks fills, in output order. */
    static List<Role> rolesFor(int count) {
        return switch (Math.max(1, count)) {
            case 1 -> List.of(Role.BASE);
            case 2 -> List.of(Role.BASE, Role.TRIM);
            case 3 -> List.of(Role.BASE, Role.TRIM, Role.ACCENT);
            case 4 -> List.of(Role.BASE, Role.SECONDARY, Role.TRIM, Role.ACCENT);
            default -> List.of(Role.BASE, Role.PRIMARY, Role.SECONDARY, Role.TRIM, Role.ACCENT);
        };
    }

    /**
     * A calm first block becomes the base; a colorful one becomes the accent and a calm base is found in its
     * hue. Roles are then filled base, secondary, primary, trim, accent; blocks past five are further calm
     * steps of the base, lighter and darker.
     */
    private static List<Swatch> architectural(Swatch first, List<Swatch> all, int count, Random rng) {
        double[] f = lch(lab(first.rgb()));
        boolean calm = f[1] <= CALM_CHROMA;
        List<Role> roles = new ArrayList<>(rolesFor(count));
        if (!calm && !roles.contains(Role.ACCENT)) roles.set(roles.size() - 1, Role.ACCENT);
        List<Swatch> picked = new ArrayList<>();
        picked.add(first);

        Swatch base = first;
        if (!calm) {
            base = pickRole(Role.BASE, roleTarget(Role.BASE, f, 0), f[0], all, picked, first, rng);
            if (base == null) return picked;
            picked.add(base);
        }
        double[] b = lch(lab(base.rgb()));
        double shift = rng == null ? 0 : REROLL_SHIFTS[rng.nextInt(REROLL_SHIFTS.length)];

        Swatch[] byRole = new Swatch[Role.values().length];
        byRole[Role.BASE.ordinal()] = base;
        if (!calm) byRole[Role.ACCENT.ordinal()] = first;
        for (Role role : new Role[]{Role.SECONDARY, Role.PRIMARY, Role.TRIM, Role.ACCENT}) {
            if (!roles.contains(role) || byRole[role.ordinal()] != null) continue;
            // The trim contrasts with the base, the field it frames
            double[] target = roleTarget(role, b, role == Role.TRIM ? 0 : shift);
            Swatch w = pickRole(role, target, b[0], all, picked, first, rng);
            if (w != null) {
                byRole[role.ordinal()] = w;
                picked.add(w);
            }
        }

        List<Swatch> out = new ArrayList<>();
        for (Role role : roles) if (byRole[role.ordinal()] != null) out.add(byRole[role.ordinal()]);
        for (int k = 1; out.size() < count; k++) {
            double step = 14.0 * ((k + 1) / 2) * (k % 2 == 1 ? 1 : -1);
            if (Math.abs(step) > 70) break;
            Swatch w = pickRole(Role.BASE, new double[]{clampL(b[0] + step), Math.min(b[1], 12), b[2]}, b[0], all, picked, first, rng);
            if (w == null) break;
            out.add(w);
            picked.add(w);
        }
        return out;
    }

    /**
     * The color (LCh) a role aims for around a base color (LCh). {@code hueShift} turns the primary and
     * accent around the wheel (0 keeps the base's hue).
     */
    public static double[] roleTarget(Role role, double[] base, double hueShift) {
        double l = base[0], c = base[1], h = base[2];
        boolean light = l > 55;
        return switch (role) {
            case BASE -> new double[]{Math.max(30, Math.min(82, l)), Math.min(c, 12), h};
            case SECONDARY -> new double[]{clampL(l + (light ? -7 : 7)), Math.min(c * 0.9 + 3, 16), h + 10};
            case PRIMARY -> new double[]{clampL(l + (light ? -20 : 20)), Math.max(10, Math.min(30, c + 10)), h + hueShift};
            case TRIM -> new double[]{l > 52 ? Math.max(12, l - 38) : Math.min(92, l + 38), Math.min(c * 0.6, 10), h};
            case ACCENT -> new double[]{Math.max(45, Math.min(70, l)), Math.max(c + 25, 40), (c < 6 ? 55 : h) + hueShift};
        };
    }

    /**
     * The best block for a role: nearest the target, but kept in the role's discipline (calm blocks stay low
     * in chroma, the secondary stays close in value to {@code refL}, the trim contrasts with it, the accent is
     * colorful), preferring the anchor's material family. Never a block already picked or nearly the same
     * color as one. With a random source, one of the few best.
     */
    public static @Nullable Swatch pickRole(Role role, double[] targetLch, double refL, List<Swatch> pool,
                                            List<Swatch> picked, @Nullable String anchorId, @Nullable Random rng) {
        return pickRole(role, targetLch, refL, pool, picked, anchorId == null ? null : new Swatch(anchorId, 0), rng);
    }

    private static @Nullable Swatch pickRole(Role role, double[] targetLch, double refL, List<Swatch> pool,
                                             List<Swatch> picked, @Nullable Swatch anchor, @Nullable Random rng) {
        double[] targetLab = labOf(targetLch);
        return pickBest(pool, picked, rng, ROLE_REROLL_SLACK, (w, l) -> distance(targetLab, l) + rolePenalty(role, l, refL)
                + roughnessCost(anchor, w) - familyBonus(anchor == null ? null : anchor.id(), w.id()));
    }

    /** What a block costs for being smoother or busier than the anchor; 0 when either is not known. */
    static double roughnessCost(@Nullable Swatch anchor, Swatch w) {
        if (anchor == null || Float.isNaN(anchor.roughness()) || Float.isNaN(w.roughness())) return 0;
        return Math.abs(anchor.roughness() - w.roughness()) * ROUGHNESS_WEIGHT;
    }

    /** How far a color strays from its role's discipline, in ΔE-like units (0 when it fits). */
    static double rolePenalty(Role role, double[] lab, double refL) {
        double c = Math.hypot(lab[1], lab[2]);
        double dl = Math.abs(lab[0] - refL);
        return switch (role) {
            case BASE -> Math.max(0, c - 18) * 1.5;
            case SECONDARY -> Math.max(0, c - 22) * 1.5 + Math.max(0, dl - 12) * 2;
            case PRIMARY -> Math.max(0, c - 40) + Math.max(0, 8 - dl) * 1.5;
            case TRIM -> Math.max(0, 25 - dl) * 2 + Math.max(0, c - 20);
            case ACCENT -> Math.max(0, 25 - c) * 1.2;
        };
    }

    // -------------------------------------------------------------------------
    // Material families
    // -------------------------------------------------------------------------

    /**
     * How much a candidate is preferred for belonging with the anchor: {@link #STEM_BONUS} when they share a
     * material word ({@code create:cut_andesite_bricks} and {@code create:andesite_casing}), plus
     * {@link #NAMESPACE_BONUS} when both come from the same mod (not vanilla). 0 for the anchor itself.
     */
    public static double familyBonus(@Nullable String anchorId, String candidateId) {
        if (anchorId == null || anchorId.equals(candidateId)) return 0;
        double bonus = 0;
        Set<String> a = materialTokens(anchorId);
        for (String t : materialTokens(candidateId)) {
            if (a.contains(t)) { bonus += STEM_BONUS; break; }
        }
        String na = namespace(anchorId);
        if (!na.equals("minecraft") && na.equals(namespace(candidateId))) bonus += NAMESPACE_BONUS;
        return bonus;
    }

    /**
     * The words of a block id that name its material: form, finish and color words and variant numbers are
     * dropped ({@code chipped:mossy_stone_bricks_3} → {@code stone}). Never empty for a non-empty path.
     */
    public static Set<String> materialTokens(String id) {
        String stem = path(id).replaceAll("_\\d+$", "");
        String[] words = stem.split("_");
        Set<String> out = new LinkedHashSet<>();
        for (String w : words) {
            if (w.isEmpty() || w.chars().allMatch(Character::isDigit)) continue;
            if (FORM_WORDS.contains(w) || COLOR_WORDS.contains(w)) continue;
            out.add(w);
        }
        if (out.isEmpty() && words.length > 0) out.add(words[words.length - 1]);
        return out;
    }

    /** The mod part of a block id ({@code minecraft} when there is none). */
    public static String namespace(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? "minecraft" : id.substring(0, colon);
    }

    /** The lower-case path part of a block id. */
    public static String path(String id) {
        int colon = id.indexOf(':');
        return (colon < 0 ? id : id.substring(colon + 1)).toLowerCase(Locale.ROOT);
    }

    // -------------------------------------------------------------------------
    // Picking
    // -------------------------------------------------------------------------

    /** Lower is better. */
    private interface Cost {
        double of(Swatch w, double[] lab);
    }

    /**
     * The block nearest the target that is not already picked and not nearly the same color as
     * one that is, nudged toward the anchor's family. With a random source, one of the few nearest.
     */
    private static Swatch pickNear(double[] targetLab, List<Swatch> pool, List<Swatch> picked, Swatch anchor, Random rng) {
        return pickBest(pool, picked, rng, Double.POSITIVE_INFINITY,
                (w, l) -> distance(targetLab, l) + roughnessCost(anchor, w) - familyBonus(anchor.id(), w.id()));
    }

    /**
     * The cheapest block that is new and unlike every picked one; with a random source, one of the few
     * cheapest that cost at most {@code slack} more than the cheapest.
     */
    private static Swatch pickBest(List<Swatch> pool, List<Swatch> picked, Random rng, double slack, Cost cost) {
        Set<String> used = new HashSet<>();
        List<double[]> pickedLabs = new ArrayList<>();
        for (Swatch w : picked) { used.add(w.id()); pickedLabs.add(lab(w.rgb())); }

        List<Swatch> best = new ArrayList<>();
        List<Double> bestD = new ArrayList<>();
        int keep = rng == null ? 1 : REROLL_CHOICES;
        for (Swatch w : pool) {
            if (used.contains(w.id())) continue;
            double[] l = lab(w.rgb());
            boolean tooClose = false;
            for (double[] p : pickedLabs) if (distance(l, p) < MIN_DIFFERENCE) { tooClose = true; break; }
            if (tooClose) continue;
            double d = cost.of(w, l);
            int at = 0;
            while (at < bestD.size() && bestD.get(at) <= d) at++;
            if (at < keep) {
                best.add(at, w);
                bestD.add(at, d);
                if (best.size() > keep) { best.removeLast(); bestD.removeLast(); }
            }
        }
        if (best.isEmpty()) return null;
        if (rng == null) return best.getFirst();
        while (best.size() > 1 && bestD.getLast() > bestD.getFirst() + slack) { best.removeLast(); bestD.removeLast(); }
        // Weighted toward the closest: 1, 1/2, 1/3, ...
        double total = 0;
        for (int i = 0; i < best.size(); i++) total += 1.0 / (i + 1);
        double r = rng.nextDouble() * total;
        for (int i = 0; i < best.size(); i++) {
            r -= 1.0 / (i + 1);
            if (r <= 0) return best.get(i);
        }
        return best.getLast();
    }

    /** Blocks of a similar hue and saturation (or all greys, for a grey block). */
    private static List<Swatch> family(Swatch seed, List<Swatch> all) {
        double[] s = lch(lab(seed.rgb()));
        boolean grey = s[1] < 12;
        List<Swatch> out = new ArrayList<>();
        for (Swatch w : all) {
            double[] c = lch(lab(w.rgb()));
            boolean match = grey ? c[1] < 14 : c[1] >= 8 && hueDistance(c[2], s[2]) < 28 && Math.abs(c[1] - s[1]) < 40;
            if (match) out.add(w);
        }
        return out;
    }

    private static double clampL(double l) {
        return Math.max(8, Math.min(95, l));
    }

    // -------------------------------------------------------------------------
    // Color math (sRGB → CIELAB, D65)
    // -------------------------------------------------------------------------

    public static double[] lab(int rgb) {
        double r = linear(((rgb >> 16) & 0xFF) / 255.0);
        double g = linear(((rgb >> 8) & 0xFF) / 255.0);
        double b = linear((rgb & 0xFF) / 255.0);
        double x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047;
        double y = (0.2126 * r + 0.7152 * g + 0.0722 * b);
        double z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883;
        double fx = f(x), fy = f(y), fz = f(z);
        return new double[]{116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)};
    }

    /** Perceptual color distance (CIE76). */
    public static double distance(double[] a, double[] b) {
        return Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]));
    }

    /** Lightness, chroma and hue (degrees) of a CIELAB color. */
    public static double[] lch(double[] lab) {
        double c = Math.hypot(lab[1], lab[2]);
        double h = Math.toDegrees(Math.atan2(lab[2], lab[1]));
        return new double[]{lab[0], c, h < 0 ? h + 360 : h};
    }

    /** CIELAB of a lightness, chroma, hue (degrees) color. */
    public static double[] labOf(double[] lch) {
        double h = Math.toRadians(lch[2]);
        return new double[]{lch[0], lch[1] * Math.cos(h), lch[1] * Math.sin(h)};
    }

    private static double hueDistance(double a, double b) {
        double d = Math.abs(a - b) % 360;
        return d > 180 ? 360 - d : d;
    }

    private static double linear(double c) {
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double f(double t) {
        return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16.0 / 116;
    }
}
