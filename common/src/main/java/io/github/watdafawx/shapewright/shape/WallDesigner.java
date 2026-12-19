package io.github.watdafawx.shapewright.shape;

import java.util.Random;

/**
 * Procedural multi-block vertical wall/facade bay generator: produces an {@code int[height][width]}
 * grid (row 0 = top, row height-1 = bottom) of palette indices ({@code -1} = empty/window opening,
 * {@code 0} = base wall, {@code 1} = primary/pillars, {@code 2} = secondary/infill,
 * {@code 3} = trim/frame, {@code 4} = accent/glass/light). Pure math, shared and unit-testable.
 *
 * <p>Every bay is mirror symmetric, odd or even wide (an even bay has its window, door and slit centered between
 * two blocks), and starts and ends on the same pilaster column, so bays join seamlessly and a wall of any bay count
 * is symmetric too.
 */
public final class WallDesigner {

    public static final int EMPTY = -1;
    public static final int BASE = 0;
    public static final int PRIMARY = 1;
    public static final int SECONDARY = 2;
    public static final int TRIM = 3;
    public static final int ACCENT = 4;

    /** Narrowest and widest bay, in blocks. */
    public static final int MIN_BAY = 5, MAX_BAY = 35;
    /** Most bays a wall joins. */
    public static final int MAX_BAYS = 5;

    public enum Style {
        RANDOM("random"),
        MEDIEVAL_BAY("medieval_bay"),
        GOTHIC_ARCH("gothic_arch"),
        CASTLE_WALL("castle_wall"),
        CLASSICAL("classical"),
        TIMBER_FRAME("timber_frame");

        public final String key;
        Style(String key) { this.key = key; }
        public String getNameKey() { return "shapewright.wall_designer.style." + key; }
    }

    /**
     * @param width one bay's width, 5 to 35, odd or even (an even bay is centered between two blocks); with
     *              {@code bays} more the bays share their edge pilaster, so the wall is {@code (width - 1) * bays + 1} wide
     * @param doorway one door, in the middle bay (the two middle bays of an even count), instead of a window there
     */
    public record Config(Style style, int width, int height, boolean openWindow, boolean battlements,
                         int seed, int bays, boolean doorway, int depthLayers) {
        public Config {
            width = Math.max(MIN_BAY, Math.min(MAX_BAY, width));
            height = Math.max(7, Math.min(35, height));
            bays = Math.max(1, Math.min(MAX_BAYS, bays));
            depthLayers = Math.max(1, Math.min(3, depthLayers));
        }

        public Config(Style style, int width, int height, boolean openWindow, boolean battlements, int seed) {
            this(style, width, height, openWindow, battlements, seed, 1, false, 1);
        }

        public static Config defaults() {
            return new Config(Style.MEDIEVAL_BAY, 13, 15, true, false, 1, 1, false, 2);
        }

        /** The wall's total width in blocks: what {@link #generate} returns per row. */
        public int totalWidth() {
            return bays <= 1 ? width : (width - 1) * bays + 1;
        }
    }

    /** How a wall of some total width is cut into bays: {@code exact} when {@code (bayWidth - 1) * bays + 1 == totalWidth}. */
    public record BayFit(int bays, int bayWidth, boolean exact) {
        public int totalWidth() {
            return bays <= 1 ? bayWidth : (bayWidth - 1) * bays + 1;
        }
    }

    /**
     * The bay count and width that make a wall exactly {@code totalWidth} wide, preferring bays near 13 blocks (a
     * comfortable window bay) and the fewest of them. A width that cannot be cut exactly (a prime run too wide for one
     * bay) gets the nearest wall the limits allow, with {@code exact} false.
     */
    public static BayFit fitBays(int totalWidth) {
        int total = Math.max(MIN_BAY, totalWidth);
        BayFit best = null;
        double bestScore = Double.MAX_VALUE;
        for (int bays = 1; bays <= MAX_BAYS; bays++) {
            if ((total - 1) % bays != 0) continue;
            int w = (total - 1) / bays + 1;
            if (w < MIN_BAY || w > MAX_BAY) continue;
            double score = Math.abs(w - 13) + bays * 0.01;
            if (score < bestScore) {
                bestScore = score;
                best = new BayFit(bays, w, true);
            }
        }
        if (best != null) return best;
        int bays = Math.min(MAX_BAYS, Math.max(1, (int) Math.ceil((total - 1) / (double) (MAX_BAY - 1))));
        int w = Math.max(MIN_BAY, Math.min(MAX_BAY, (int) Math.round((total - 1) / (double) bays) + 1));
        return new BayFit(bays, w, false);
    }

    private WallDesigner() {}

    /** Generates {@code int[height][totalWidth]} where {@code y = 0} is the top of the wall. */
    public static int[][] generate(Config cfg) {
        int w = cfg.width(), h = cfg.height();
        int[][] plain = bay(cfg, false);
        int[][] doored = cfg.doorway() ? bay(cfg, true) : plain;

        if (cfg.bays() <= 1) return doored;

        // Tile bays seamlessly sharing the edge pilaster column; the door is in the middle bay (two middle bays if even)
        int step = Math.max(1, w - 1);
        int totalW = step * cfg.bays() + 1;
        int[][] multi = new int[h][totalW];
        for (int b = 0; b < cfg.bays(); b++) {
            boolean hasDoor = cfg.doorway() && (cfg.bays() % 2 == 1 ? b == cfg.bays() / 2 : (b == cfg.bays() / 2 - 1 || b == cfg.bays() / 2));
            int[][] src = hasDoor ? doored : plain;
            int ox = b * step;
            for (int y = 0; y < h; y++) {
                System.arraycopy(src[y], 0, multi[y], ox, w);
            }
        }
        return multi;
    }

    /** One finished bay: the style, then the door (in place of its window) if asked, then battlements. */
    private static int[][] bay(Config cfg, boolean withDoor) {
        int w = cfg.width(), h = cfg.height();
        int[][] g = styled(cfg, !withDoor);
        if (withDoor) carveDoorway(g);

        // The edge pilasters are the style's own whatever opening is cut beside them (a window or door that reaches
        // them on a narrow bay would not), so every bay starts and ends the same and bays join at the shared column
        int[][] ref = styled(cfg, false);
        for (int y = 0; y < h; y++) { g[y][0] = ref[y][0]; g[y][w - 1] = ref[y][w - 1]; }

        if (cfg.battlements()) applyBattlements(g);
        return g;
    }

    /** The style's bay with its window ({@code window}) or without it (a door goes there, or it is only the pilaster reference). */
    private static int[][] styled(Config cfg, boolean window) {
        int[][] g = new int[cfg.height()][cfg.width()];
        // Same seed for every bay, so a random facade's bays only differ by the door
        Random rng = new Random(cfg.seed() * 0x9E3779B97F4A7C15L + cfg.style().ordinal() * 31L);
        switch (cfg.style()) {
            case MEDIEVAL_BAY -> medievalBay(g, cfg, window);
            case GOTHIC_ARCH -> gothicArch(g, cfg, window);
            case CASTLE_WALL -> castleWall(g, cfg, window);
            case CLASSICAL -> classical(g, cfg, window);
            case TIMBER_FRAME -> timberFrame(g, cfg, window);
            case RANDOM -> randomFacade(g, cfg, rng, window);
        }
        return g;
    }

    /** Returns Z depth offset for a wall cell when {@code depthLayers > 1}: +1 protrudes, -1 recesses. */
    public static int reliefFor(int cellVal, int depthLayers) {
        if (depthLayers <= 1) return 0;
        if (cellVal == PRIMARY) return 1;
        if (cellVal == TRIM) return depthLayers >= 3 ? 1 : 0;
        if (cellVal == ACCENT) return -1;
        return 0;
    }

    /** Center of a side {@code n} wide, in blocks: on a block when odd, between two blocks when even. */
    private static double center(int n) {
        return (n - 1) / 2.0;
    }

    /**
     * Half the width of an opening that is {@code k} blocks each side of the middle on an odd wall ({@code 2k + 1} wide)
     * and {@code 2k} wide on an even one, so it is always centered with the same margins.
     */
    private static double half(int w, int k) {
        return (w & 1) == 1 ? k : k - 0.5;
    }

    /** Distance of block x from the nearest wall edge: the mirror-symmetric way to alternate a course along a bay. */
    private static int fromEdge(int x, int w) {
        return Math.min(x, w - 1 - x);
    }

    /** The door: an arched opening to the ground, as wide as the bay allows (2 or 3 on a small bay, 4 or 5 on a wide one). */
    private static void carveDoorway(int[][] g) {
        int w = g[0].length, h = g.length;
        int k = Math.max(1, Math.min(2, (w - 4) / 4));
        int doorTop = Math.max(3, h - Math.max(4, h / 3));
        carveArchWindow(g, center(w), doorTop, h - 1, half(w, k), false, true);
    }

    private static void fill(int[][] g, int v) {
        for (int y = 0; y < g.length; y++)
            for (int x = 0; x < g[0].length; x++) g[y][x] = v;
    }

    /** 1. Medieval Bay: stone plinth, corner pilasters, arched window with sill/lintel, top cornice. */
    private static void medievalBay(int[][] g, Config cfg, boolean window) {
        int h = g.length, w = g[0].length;
        fill(g, BASE);
        int plinthH = Math.max(2, h / 5);
        int corniceY = 1;

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                // Foundation plinth
                if (y >= h - plinthH) {
                    g[y][x] = (y == h - plinthH) ? TRIM : SECONDARY;
                }
                // Corner pilasters
                if (x == 0 || x == w - 1) g[y][x] = PRIMARY;
                else if (x == 1 || x == w - 2) g[y][x] = TRIM;
                // Top cornice
                if (y == 0) g[y][x] = PRIMARY;
                else if (y == corniceY) g[y][x] = TRIM;
            }
        }
        // Center arched window
        if (!window) return;
        int winW = Math.max(1, (w - 6) / 2);
        int winTop = corniceY + 2;
        int winBot = h - plinthH - 2;
        carveArchWindow(g, center(w), winTop, winBot, half(w, winW), false, cfg.openWindow());
    }

    /** 2. Gothic Arch: tall pointed lancet window with stone tracery and buttress columns. */
    private static void gothicArch(int[][] g, Config cfg, boolean window) {
        int h = g.length, w = g[0].length;
        fill(g, BASE);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (x <= 1 || x >= w - 2) g[y][x] = (x == 0 || x == w - 1) ? PRIMARY : TRIM;
                if (y == h - 1 || y == h - 2) g[y][x] = PRIMARY;
                if (y == 0) g[y][x] = TRIM;
            }
        }
        if (!window) return;
        int winW = Math.max(2, (w - 6) / 2);
        carveArchWindow(g, center(w), 2, h - 4, half(w, winW), true, cfg.openWindow());
        // Vertical center mullion inside tall gothic window (one block, or the two at the center of an even bay)
        for (int y = 4; y <= h - 4; y++) {
            g[y][(w - 1) / 2] = TRIM;
            g[y][w / 2] = TRIM;
        }
    }

    /** 3. Castle Wall: heavy coursed stone, corbelled top, arrow slit embrasure. */
    private static void castleWall(int[][] g, Config cfg, boolean window) {
        int h = g.length, w = g[0].length;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean course = (y % 3 == 0);
                g[y][x] = course ? SECONDARY : BASE;
                if (x == 0 || x == w - 1) g[y][x] = PRIMARY;
                if (y >= h - 2) g[y][x] = PRIMARY;
                if (y == 1) g[y][x] = (fromEdge(x, w) % 2 == 0) ? TRIM : PRIMARY; // corbels
                if (y == 0) g[y][x] = PRIMARY;
            }
        }
        if (!window) return;
        // Arrow slit in the center: one block wide, or the two center blocks of an even bay
        int sl = (w - 1) / 2, sr = w / 2;
        int slitTop = Math.max(3, h / 3);
        int slitBot = Math.min(h - 4, (h * 2) / 3 + 1);
        int slitVal = cfg.openWindow() ? EMPTY : ACCENT;
        for (int y = slitTop; y <= slitBot; y++) {
            for (int x = sl; x <= sr; x++) g[y][x] = slitVal;
            if (sl - 1 >= 2) g[y][sl - 1] = TRIM;
            if (sr + 1 <= w - 3) g[y][sr + 1] = TRIM;
        }
        int mid = (slitTop + slitBot) / 2;
        if (sl - 1 >= 2) g[mid][sl - 1] = slitVal;
        if (sr + 1 <= w - 3) g[mid][sr + 1] = slitVal;
    }

    /** 4. Classical: plinth, fluted columns, entablature frieze with accent triglyphs. */
    private static void classical(int[][] g, Config cfg, boolean window) {
        int h = g.length, w = g[0].length;
        fill(g, BASE);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                // Entablature top
                if (y == 0) g[y][x] = PRIMARY;
                else if (y == 1) g[y][x] = (fromEdge(x, w) % 3 == 0) ? ACCENT : TRIM;
                else if (y == 2) g[y][x] = PRIMARY;
                // Base plinth
                else if (y >= h - 2) g[y][x] = (y == h - 2) ? TRIM : PRIMARY;
                // Side columns
                if (y >= 2 && y < h - 2 && (x == 1 || x == 2 || x == w - 2 || x == w - 3)) {
                    g[y][x] = (x == 1 || x == w - 2) ? PRIMARY : SECONDARY;
                }
            }
        }
        // Central recessed niche or window
        if (!window) return;
        int nw = Math.max(1, (w - 8) / 2);
        carveArchWindow(g, center(w), 4, h - 4, half(w, nw), false, cfg.openWindow());
    }

    /** 5. Timber Frame: Tudor half-timber beams, diagonal braces, mullioned window. */
    private static void timberFrame(int[][] g, Config cfg, boolean window) {
        int h = g.length, w = g[0].length;
        double c = center(w);
        fill(g, BASE);
        int baseH = Math.max(2, h / 4);
        int midBeam = (h - baseH) / 2;

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (y >= h - baseH) {
                    g[y][x] = (y == h - baseH) ? TRIM : SECONDARY;
                    continue;
                }
                // Timber frame posts & horizontal beams
                boolean beam = (y == 0 || y == midBeam || x == 0 || x == w - 1);
                if (beam) {
                    g[y][x] = TRIM;
                } else if (y < midBeam) {
                    // Diagonal braces in upper bay
                    int dy = y;
                    if (x == dy || (w - 1 - x) == dy) g[y][x] = PRIMARY;
                }
            }
        }
        if (!window) return;
        // Rectangular mullioned window in middle
        double winHalf = half(w, Math.max(1, (w - 6) / 2));
        int winTop = Math.max(2, midBeam - 2);
        int winBot = Math.min(h - baseH - 2, midBeam + 2);
        int glass = cfg.openWindow() ? EMPTY : ACCENT;
        for (int y = winTop - 1; y <= winBot + 1; y++) {
            for (int x = 0; x < w; x++) {
                double dx = Math.abs(x - c);
                if (dx > winHalf + 1 + 1e-9) continue;
                if (y < 1 || y >= h - baseH || x < 1 || x >= w - 1) continue;
                boolean frame = (y == winTop - 1 || y == winBot + 1 || dx > winHalf + 1e-9);
                if (frame) g[y][x] = TRIM;
                else if ((dx < 0.75 && winHalf >= 1) || y == midBeam) g[y][x] = PRIMARY; // no mullion in a 2 wide window
                else g[y][x] = glass;
            }
        }
    }

    /** 6. Procedural Random Facade: seed-driven architectural bay composer. */
    private static void randomFacade(int[][] g, Config cfg, Random rng, boolean window) {
        int h = g.length, w = g[0].length;
        fill(g, BASE);
        int plinthH = 1 + rng.nextInt(Math.max(1, h / 4));
        int pilasterW = 1 + rng.nextInt(2);
        boolean hasBeltCourse = rng.nextBoolean();
        int beltY = plinthH + (h - plinthH) / 2;
        boolean pointed = rng.nextBoolean();
        boolean hasFrieze = rng.nextBoolean();
        int topBand = hasFrieze ? 2 : 1;

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (y >= h - plinthH) g[y][x] = (y == h - plinthH) ? TRIM : SECONDARY;
                if (hasBeltCourse && y == h - beltY) g[y][x] = TRIM;
                if (x < pilasterW || x >= w - pilasterW) g[y][x] = (x == 0 || x == w - 1) ? PRIMARY : TRIM;
                if (y == 0) g[y][x] = PRIMARY;
                else if (hasFrieze && y == 1) g[y][x] = ((fromEdge(x, w) & 1) == 0) ? ACCENT : TRIM;
            }
        }
        int winW = Math.max(1, Math.min((w - pilasterW * 2 - 4) / 2, 1 + rng.nextInt(4)));
        int winTop = topBand + 1 + rng.nextInt(2);
        int winBot = Math.max(winTop + 2, h - plinthH - 2);
        if (!window) return;
        carveArchWindow(g, center(w), winTop, winBot, half(w, winW), pointed, cfg.openWindow());
    }

    /**
     * Carves an arched opening centered on {@code cx}: {@code halfW} is half its width (a whole number on an odd bay,
     * a half number on an even one), framed in trim with a sill and a keystone.
     */
    private static void carveArchWindow(int[][] g, double cx, int top, int bot, double halfW, boolean pointed, boolean open) {
        int h = g.length, w = g[0].length;
        if (bot <= top + 1 || halfW < 0.5) return;
        int springY = Math.min(bot, top + (int) Math.ceil(halfW) + (pointed ? 1 : 0));
        int fillVal = open ? EMPTY : ACCENT;

        for (int y = top - 1; y <= bot + 1; y++) {
            for (int x = (int) Math.floor(cx - halfW - 1); x <= (int) Math.ceil(cx + halfW + 1); x++) {
                if (y < 0 || y >= h || x < 0 || x >= w) continue;
                double dx = Math.abs(x - cx);
                boolean inside;
                boolean border;
                if (y >= springY && y <= bot) {
                    inside = dx <= halfW + 1e-9;
                    border = !inside && dx <= halfW + 1 + 1e-9;
                } else if (y < springY && y >= top) {
                    double t = (double) (springY - y) / Math.max(1, springY - top);
                    double maxDx = pointed ? halfW * (1.0 - t) : halfW * Math.sqrt(Math.max(0, 1.0 - t * t));
                    inside = dx <= maxDx + 0.15;
                    border = !inside && dx <= maxDx + 1.25;
                } else {
                    inside = false;
                    border = (y == bot + 1 && dx <= halfW + 1 + 1e-9) || (y == top - 1 && dx <= 1);
                }
                if (inside) g[y][x] = fillVal;
                else if (border) g[y][x] = TRIM;
            }
        }
    }

    /**
     * Carves crenellations into the top row, mirrored about the bay's middle: a crenel every third block, set so the
     * merlons at both ends are as close to two blocks wide as the bay allows (the corner pilaster is always a merlon).
     */
    private static void applyBattlements(int[][] g) {
        int w = g[0].length;
        int bestPhase = 0, bestScore = Integer.MAX_VALUE;
        for (int phase = 0; phase < 3; phase++) {
            int lead = 1; // merlon blocks from the corner to the first crenel
            while (lead < w - 1 && !crenel(lead, w, phase)) lead++;
            int score = Math.abs(lead - 2);
            if (score < bestScore) {
                bestScore = score;
                bestPhase = phase;
            }
        }
        for (int x = 0; x < w; x++) {
            if (crenel(x, w, bestPhase) && x > 0 && x < w - 1) g[0][x] = EMPTY;
            else g[0][x] = PRIMARY;
        }
    }

    /** Whether block x is a crenel: the third block counted out from the middle (odd) or the middle pair (even). */
    private static boolean crenel(int x, int w, int phase) {
        int m = (w & 1) == 1 ? Math.abs(x - w / 2) : (x < w / 2 ? w / 2 - 1 - x : x - w / 2);
        return m % 3 == phase;
    }
}
