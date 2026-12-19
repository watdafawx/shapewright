package io.github.watdafawx.shapewright.shape;

import java.util.Random;

/**
 * Procedural multi-block ceiling designer: produces an {@code int[depth][width]} grid of palette
 * indices ({@code -1} = empty/skylight, {@code 0} = base, {@code 1} = primary, {@code 2} = secondary,
 * {@code 3} = trim/beams, {@code 4} = accent/lights) plus an optional {@code int[depth][width]}
 * vertical relief map ({@code > 0} hangs down into the room, {@code < 0} recesses upward).
 *
 * <p>Any size from 5 to 81, odd or even (an even side has its center between two blocks). Every style is mirror
 * symmetric on both axes. Beams and coffers are spread so whole coffers fit between the walls whatever the room's
 * size ({@link #fitLines}), and lights sit at the middle of each coffer or on the beam crossings.
 */
public final class CeilingDesigner {

    public static final int EMPTY = -1;
    public static final int BASE = 0;
    public static final int PRIMARY = 1;
    public static final int SECONDARY = 2;
    public static final int TRIM = 3;
    public static final int ACCENT = 4;

    /** Smallest and largest ceiling side, in blocks. */
    public static final int MIN_SIZE = 5, MAX_SIZE = 81;

    public enum Style {
        COFFERED("coffered"),
        RIBBED_VAULT("ribbed_vault"),
        DOME("dome"),
        CHANDELIER("chandelier"),
        TIMBER_BEAMS("timber_beams"),
        SKYLIGHT("skylight");

        public final String key;
        Style(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.ceiling_designer.style." + key; }
    }

    public record Config(Style style, int width, int depth, int complexity, int depthLayers, int seed, boolean border) {
        public Config {
            width = Math.max(MIN_SIZE, Math.min(MAX_SIZE, width));
            depth = Math.max(MIN_SIZE, Math.min(MAX_SIZE, depth));
            complexity = Math.max(1, Math.min(5, complexity));
            depthLayers = Math.max(1, Math.min(3, depthLayers));
        }

        public static Config defaults() {
            return new Config(Style.COFFERED, 25, 25, 3, 2, 1, true);
        }
    }

    public record Result(int[][] grid, int[][] relief) {}

    private CeilingDesigner() {}

    public static Result generate(Config cfg) {
        int w = cfg.width(), d = cfg.depth();
        int[][] grid = new int[d][w];
        int[][] relief = new int[d][w];
        Random rng = new Random(cfg.seed() * 0x9E3779B97F4A7C15L + cfg.style().ordinal() * 37L + cfg.complexity());

        switch (cfg.style()) {
            case COFFERED -> coffered(grid, relief, cfg);
            case RIBBED_VAULT -> ribbedVault(grid, relief, cfg);
            case DOME -> dome(grid, relief, cfg);
            case CHANDELIER -> chandelier(grid, relief, cfg, rng);
            case TIMBER_BEAMS -> timberBeams(grid, relief, cfg);
            case SKYLIGHT -> skylight(grid, relief, cfg);
        }

        if (cfg.border()) {
            for (int z = 0; z < d; z++) {
                for (int x = 0; x < w; x++) {
                    if (x == 0 || z == 0 || x == w - 1 || z == d - 1) {
                        grid[z][x] = TRIM;
                        relief[z][x] = Math.min(1, cfg.depthLayers() - 1);
                    }
                }
            }
        }

        if (cfg.depthLayers() <= 1) {
            for (int z = 0; z < d; z++) {
                for (int x = 0; x < w; x++) relief[z][x] = 0;
            }
        }
        return new Result(grid, relief);
    }

    // ---- exact fit ----

    /**
     * Positions of beam lines across a side whose blocks are {@code 0..last}: one on each wall and as many between as
     * keep the coffers near {@code pitch} blocks, spread evenly so the room holds whole coffers (never a short one at
     * the far wall) and mirrored, so line {@code i} and line {@code n - i} are {@code last} apart in sum. Strictly
     * ascending, at least {@code 2} apart.
     */
    static int[] fitLines(int last, int pitch) {
        int n = Math.max(1, (int) Math.round(last / (double) Math.max(2, pitch)));
        n = Math.min(n, Math.max(1, last / 2));
        // A line on the exact middle needs an even span; otherwise use an odd count so the middle is a coffer
        if (n % 2 == 0 && (last & 1) == 1) n = n + 1 <= last / 2 ? n + 1 : Math.max(1, n - 1);
        int[] pos = new int[n + 1];
        for (int i = 0; i <= n / 2; i++) {
            pos[i] = (int) Math.floor(i * (double) last / n + 0.5);
            pos[n - i] = last - pos[i];
        }
        return pos;
    }

    /** Marks the blocks of {@code 0..last} that lie on a line. */
    private static boolean[] marks(int last, int[] lines) {
        boolean[] on = new boolean[last + 1];
        for (int p : lines) on[p] = true;
        return on;
    }

    /**
     * Blocks at the middle of each coffer between consecutive lines: the middle block of an odd gap, the pair of an even
     * gap at the room's middle and, for the mirrored coffers either side of it, the one block of the pair nearer
     * the middle's mirror, so the result stays symmetric.
     */
    private static boolean[] coffer(int last, int[] lines) {
        boolean[] on = new boolean[last + 1];
        for (int i = 0; i + 1 < lines.length; i++) {
            int a = lines[i], b = lines[i + 1], m = b - a - 1; // m blocks between the lines
            if (m < 1) continue;
            if ((m & 1) == 1) {
                on[a + 1 + m / 2] = true;
            } else if (a + b == last) { // the coffer in the middle of the room: both
                on[a + m / 2] = true;
                on[a + m / 2 + 1] = true;
            } else {
                on[a + m / 2 + (a + b < last ? 0 : 1)] = true;
            }
        }
        return on;
    }

    /** Distance from block x to the coffer line before it and after it, and the blocks between them: {@code {gapStart, gapEnd}}. */
    private static int[] gap(int x, int[] lines) {
        for (int i = 0; i + 1 < lines.length; i++) if (x >= lines[i] && x <= lines[i + 1]) return new int[]{lines[i], lines[i + 1]};
        return new int[]{0, 0};
    }

    /** Smallest distance from a cell to the center of its side, in whole blocks (0 for odd, half a block for even). */
    private static double midOffset(int n) {
        return (n & 1) == 1 ? 0 : 0.5;
    }

    /** Folds a block's distance from the center line into a whole number: |x - c| on an odd side, 0, 0, 1, 1... on an even one. */
    private static int fold(double fromCenter) {
        return (int) Math.floor(Math.abs(fromCenter));
    }

    /** 1. Coffered ceiling: recessed square panels framed by hanging beams, central lights. */
    private static void coffered(int[][] g, int[][] rel, Config cfg) {
        int d = g.length, w = g[0].length;
        int pitch = Math.max(4, 9 - cfg.complexity()); // 8,7,6,5,4
        int drop = cfg.depthLayers() - 1;
        int[] linesX = fitLines(w - 1, pitch), linesZ = fitLines(d - 1, pitch);
        boolean[] beamX = marks(w - 1, linesX), beamZ = marks(d - 1, linesZ);
        boolean[] lightX = coffer(w - 1, linesX), lightZ = coffer(d - 1, linesZ);
        for (int z = 0; z < d; z++) {
            int[] gz = gap(z, linesZ);
            for (int x = 0; x < w; x++) {
                int[] gx = gap(x, linesX);
                boolean beam = beamX[x] || beamZ[z];
                // A stepped inner ring only where the coffer is wide enough to keep a calm center
                boolean wide = gx[1] - gx[0] - 1 >= 5 && gz[1] - gz[0] - 1 >= 5;
                boolean step = wide && (x - gx[0] == 1 || gx[1] - x == 1 || z - gz[0] == 1 || gz[1] - z == 1);
                if (beam) {
                    g[z][x] = (beamX[x] && beamZ[z]) ? PRIMARY : TRIM;
                    rel[z][x] = drop;
                } else if (lightX[x] && lightZ[z]) {
                    g[z][x] = ACCENT;
                    rel[z][x] = 0;
                } else if (step) {
                    g[z][x] = SECONDARY;
                    rel[z][x] = Math.max(0, drop - 1);
                } else {
                    g[z][x] = BASE;
                    rel[z][x] = 0;
                }
            }
        }
    }

    /** 2. Ribbed Vault: gothic diagonal + cardinal stone ribs meeting at a central boss. */
    private static void ribbedVault(int[][] g, int[][] rel, Config cfg) {
        int d = g.length, w = g[0].length;
        double cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        int maxDrop = cfg.depthLayers() - 1;
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                double dx = (x - cx) / (cx + 0.5);
                double dz = (z - cz) / (cz + 0.5);
                double r = Math.hypot(dx, dz);
                double ax = Math.abs(dx), az = Math.abs(dz);
                // A rib is one block wide through the center of an odd side, two blocks wide through an even one
                boolean onCardinal = Math.abs(x - cx) <= 0.5 || Math.abs(z - cz) <= 0.5;
                boolean onDiag = Math.abs(ax - az) < (0.09 + 0.015 * cfg.complexity());
                boolean onOuter = ax > 0.88 || az > 0.88;

                if (Math.abs(x - cx) <= 1 && Math.abs(z - cz) <= 1) {
                    g[z][x] = ACCENT;
                    rel[z][x] = maxDrop;
                } else if (onCardinal || onDiag || onOuter) {
                    g[z][x] = (onOuter ? PRIMARY : TRIM);
                    rel[z][x] = maxDrop;
                } else {
                    // Vault web rises toward center (negative relief when depthLayers >= 3)
                    int webRel = maxDrop >= 2 && r < 0.65 ? -1 : 0;
                    g[z][x] = ((fold(x - cx) + fold(z - cz)) % 4 == 0) ? SECONDARY : BASE;
                    rel[z][x] = webRel;
                }
            }
        }
    }

    /** Radius of the cell nearest the center (0 on odd sides; a half block off on an even side), in room units. */
    private static double nearestCell(int w, int d) {
        double cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        return Math.hypot(midOffset(w) / (cx + 0.5), midOffset(d) / (cz + 0.5));
    }

    /** 3. Recessed Dome: concentric stepped rings rising upward to a glowing oculus. */
    private static void dome(int[][] g, int[][] rel, Config cfg) {
        int d = g.length, w = g[0].length;
        double cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        int maxStep = cfg.depthLayers() - 1;
        // The oculus always covers the block(s) nearest the center, however small the room
        double oculus = Math.max(0.14, nearestCell(w, d) + 1e-6);
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                double dx = (x - cx) / (cx + 0.5);
                double dz = (z - cz) / (cz + 0.5);
                double r = Math.hypot(dx, dz);
                if (r < oculus) {
                    g[z][x] = ACCENT;
                    rel[z][x] = -maxStep;
                } else if (r < Math.max(0.22, oculus + 0.08)) {
                    g[z][x] = TRIM;
                    rel[z][x] = -maxStep;
                } else if (r < 0.52) {
                    double ang = Math.atan2(dz, dx);
                    int spokes = 4 + cfg.complexity() * 2;
                    boolean rib = Math.abs(Math.sin(ang * spokes / 2.0)) < 0.14;
                    g[z][x] = rib ? TRIM : PRIMARY;
                    rel[z][x] = -(maxStep > 0 ? 1 : 0);
                } else if (r < 0.80) {
                    g[z][x] = r > 0.72 ? TRIM : SECONDARY;
                    rel[z][x] = 0;
                } else {
                    g[z][x] = BASE;
                    rel[z][x] = maxStep > 0 ? 1 : 0;
                }
            }
        }
    }

    /** 4. Chandelier Medallion: ornate ceiling rosette with hanging multi-tier center fixture. */
    private static void chandelier(int[][] g, int[][] rel, Config cfg, Random rng) {
        int d = g.length, w = g[0].length;
        double cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        int drop = cfg.depthLayers();
        // Arms on the axes or on the diagonals (a turned phase would break the room's mirror symmetry)
        double phase = rng.nextDouble() < 0.5 ? 0 : Math.PI / 2;
        double core = Math.max(0.10, nearestCell(w, d) + 1e-6);
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                double dx = (x - cx) / (cx + 0.5);
                double dz = (z - cz) / (cz + 0.5);
                double r = Math.hypot(dx, dz);
                double ang = Math.atan2(dz, dx);

                if (r < core) {
                    g[z][x] = ACCENT;
                    rel[z][x] = drop;
                } else if (r < Math.max(0.24, core + 0.10)) {
                    boolean arm = Math.abs(Math.sin(ang * 4 + phase)) < 0.22;
                    g[z][x] = arm ? TRIM : PRIMARY;
                    rel[z][x] = Math.max(1, drop - 1);
                } else if (Math.abs(r - 0.34) < 0.06) {
                    g[z][x] = (Math.cos(ang * 8) > 0.3) ? ACCENT : TRIM;
                    rel[z][x] = Math.min(1, drop - 1);
                } else if (r < 0.62) {
                    double petal = Math.cos(ang * (4 + cfg.complexity() * 2));
                    g[z][x] = petal > 0.35 ? SECONDARY : BASE;
                    rel[z][x] = 0;
                } else if (Math.abs(r - 0.78) < 0.05) {
                    g[z][x] = TRIM;
                    rel[z][x] = Math.min(1, drop - 1);
                } else {
                    g[z][x] = BASE;
                    rel[z][x] = 0;
                }
            }
        }
    }

    /**
     * 5. Timber Beams: heavy parallel rafters with cross purlins and hanging lantern accents at the crossings. Rafters
     * and purlins are spread to fit ({@link #fitLines}), with one on each wall, so the last bay is never short.
     */
    private static void timberBeams(int[][] g, int[][] rel, Config cfg) {
        int d = g.length, w = g[0].length;
        int spacing = Math.max(3, 7 - cfg.complexity());
        int drop = cfg.depthLayers() - 1;
        boolean[] rafter = marks(d - 1, fitLines(d - 1, spacing));
        boolean[] purlin = marks(w - 1, fitLines(w - 1, spacing * 2));
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                boolean mainBeam = rafter[z];
                boolean crossBeam = purlin[x];
                if (mainBeam && crossBeam) {
                    g[z][x] = ACCENT;
                    rel[z][x] = drop;
                } else if (mainBeam) {
                    g[z][x] = PRIMARY;
                    rel[z][x] = drop;
                } else if (crossBeam) {
                    g[z][x] = TRIM;
                    rel[z][x] = Math.max(0, drop - 1);
                } else {
                    // Checker from the middle outward so it mirrors
                    g[z][x] = ((fold(x - (w - 1) / 2.0) + fold(z - (d - 1) / 2.0)) % 2 == 0 && cfg.complexity() >= 4) ? SECONDARY : BASE;
                    rel[z][x] = 0;
                }
            }
        }
    }

    /** 6. Skylight: framed central glass/open skylight with decorative coffered surround. */
    private static void skylight(int[][] g, int[][] rel, Config cfg) {
        int d = g.length, w = g[0].length;
        double cx = (w - 1) / 2.0, cz = (d - 1) / 2.0;
        // Opening about 44% of each side, centered (odd on an odd side, even on an even one), a ring of wall left
        double halfX = (opening(w) - 1) / 2.0, halfZ = (opening(d) - 1) / 2.0;
        int drop = cfg.depthLayers() - 1;
        for (int z = 0; z < d; z++) {
            for (int x = 0; x < w; x++) {
                double ax = Math.abs(x - cx), az = Math.abs(z - cz);
                if (ax <= halfX && az <= halfZ) {
                    // Mullion cross inside skylight (one block wide, or two on an even side)
                    if (ax < 0.75 || az < 0.75) {
                        g[z][x] = TRIM;
                        rel[z][x] = 0;
                    } else {
                        g[z][x] = EMPTY;
                        rel[z][x] = 0;
                    }
                } else if (ax == halfX + 1 && az <= halfZ + 1 || az == halfZ + 1 && ax <= halfX + 1) {
                    g[z][x] = PRIMARY;
                    rel[z][x] = drop;
                } else if (ax == halfX + 3 && az == halfZ + 3) {
                    g[z][x] = ACCENT;
                    rel[z][x] = 0;
                } else if (ax <= halfX + 3 && az <= halfZ + 3) {
                    g[z][x] = SECONDARY;
                    rel[z][x] = 0;
                } else {
                    g[z][x] = BASE;
                    rel[z][x] = 0;
                }
            }
        }
    }

    /** Width of the skylight opening for a side {@code n} wide: about 44% of it, the parity of {@code n}, at least 3 (4), leaving a ring. */
    private static int opening(int n) {
        int k = (int) Math.round(n * 0.44);
        if ((k & 1) != (n & 1)) k++;
        int min = (n & 1) == 1 ? 3 : 4;
        return Math.max(min, Math.min(k, n - 2));
    }
}
