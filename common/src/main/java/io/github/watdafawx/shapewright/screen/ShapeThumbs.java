package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.ShapeGenerator;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.wispforest.owo.ui.base.BaseComponent;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import io.wispforest.owo.ui.core.Sizing;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The small pictures of the Shape Generator's library cards and hover help: a design seen from the front and a little above
 * (from straight above when it is low, like a floor), drawn with its blocks' colours, lit on its top and front faces. Each is
 * made once (generating a shape is the slow part) and then drawn as a handful of rectangles.
 */
final class ShapeThumbs {
    private ShapeThumbs() {}

    private static final int AMBER = 0xE8A33D;
    /** How far back blocks shift right and up in the front view (a cabinet projection), per block of depth. */
    private static final double DEPTH_SHIFT = 0.45;

    /** A made picture: x, y, width, height, ARGB per rectangle; or a file icon for a design with no blocks of its own. */
    record Tile(int n, int[] rects, boolean file) {}

    private record Key(ShapeParams params, int n) {}

    private static final Map<Key, Tile> CACHE = new HashMap<>();
    /** Pictures that may still be made this frame; making one generates the whole shape, so only a few are made per frame. */
    private static int budget;

    static void startFrame() {
        budget = 3;
    }

    /** The picture if it was made already. */
    static @Nullable Tile cached(ShapeParams params, int n) {
        return CACHE.get(new Key(params, n));
    }

    /** The picture, made now if needed (for a tooltip, where one hover makes only a few). */
    static Tile tile(ShapeParams params, int n) {
        if (CACHE.size() > 600) CACHE.clear();
        return CACHE.computeIfAbsent(new Key(params, n), k -> {
            try {
                return build(params, n);
            } catch (RuntimeException e) {
                return new Tile(n, new int[0], true);
            }
        });
    }

    private static Tile build(ShapeParams p, int n) {
        LinkedHashMap<Cell, Integer> labels = ShapeGenerator.generateLabeled(p, 256, SchematicLibrary::cells);
        return project(p, n, labels, -1);
    }

    // Keep only the current hover model. Turning it must not regenerate the shape every frame.
    private static ShapeParams hovered;
    private static Map<Cell, Integer> hoverCells;
    private static Tile hoverFrame;
    private static int hoverStep;

    private static Tile rotating(ShapeParams p, int n) {
        int step = (int) (net.minecraft.Util.getMillis() / 65 % 96);
        if (!p.equals(hovered)) {
            hovered = p;
            hoverFrame = null;
            try {
                hoverCells = ShapeGenerator.generateLabeled(p, 256, SchematicLibrary::cells);
                if (hoverCells.size() > 16000) hoverCells = null;
            } catch (RuntimeException ignored) {
                hoverCells = null;
            }
        }
        if (hoverCells == null) return tile(p, n);
        if (hoverFrame == null || hoverStep != step || hoverFrame.n() != n) {
            hoverStep = step;
            hoverFrame = project(p, n, hoverCells, step);
        }
        return hoverFrame;
    }

    private static Tile project(ShapeParams p, int n, Map<Cell, Integer> labels, int step) {
        if (labels.isEmpty()) return new Tile(n, new int[0], true);
        Set<Cell> all = labels.keySet();
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Cell c : all) {
            minX = Math.min(minX, c.x()); maxX = Math.max(maxX, c.x());
            minY = Math.min(minY, c.y()); maxY = Math.max(maxY, c.y());
            minZ = Math.min(minZ, c.z()); maxZ = Math.max(maxZ, c.z());
        }
        int sx = maxX - minX + 1, sy = maxY - minY + 1, sz = maxZ - minZ + 1;
        boolean fromAbove = sy * 3 <= Math.max(sx, sz);
        double width = fromAbove ? sx : sx + DEPTH_SHIFT * sz;
        double height = fromAbove ? sz : sy + DEPTH_SHIFT * sz;
        double scale = (n - 2) / Math.max(width, height);
        double ox = (n - width * scale) / 2, oy = (n - height * scale) / 2;
        double angle = step * Math.PI / 48, cos = Math.cos(angle), sin = Math.sin(angle);
        double pitch = fromAbove ? 1.05 : 0.48, up = Math.sin(pitch), front = Math.cos(pitch);
        if (step >= 0) {
            double span = Math.hypot(sx, sz);
            scale = (n - 3) / Math.max(span, sy * front + span * up);
        }
        int cell = Math.max(1, (int) Math.ceil(scale));

        int[] colors = new int[n * n];
        double[] depth = new double[n * n];
        java.util.Arrays.fill(depth, Double.POSITIVE_INFINITY);
        Map<Integer, Integer> partColors = new HashMap<>();
        for (var e : labels.entrySet()) {
            Cell c = e.getKey();
            int base = AMBER;
            Integer label = e.getValue();
            if (label != null && label >= 0 && label < p.parts().size() && !p.parts().get(label).block().isEmpty()) {
                base = partColors.computeIfAbsent(label, l -> {
                    Item item = itemOf(p.parts().get(l).block());
                    return item != null ? BlockColorCache.colorOf(item) : AMBER;
                });
            }
            double light;
            double dx = c.x() - minX, dy = c.y() - minY, dz = c.z() - minZ;
            int px, py;
            double dep;
            if (step >= 0) {
                dx -= (sx - 1) * 0.5;
                dy -= (sy - 1) * 0.5;
                dz -= (sz - 1) * 0.5;
                double back = dz * cos - dx * sin;
                px = (int) Math.round((n - cell) * 0.5 + (dx * cos + dz * sin) * scale);
                py = (int) Math.round((n - cell) * 0.5 - (dy * front + back * up) * scale);
                dep = back * front - dy * up;
                light = all.contains(new Cell(c.x(), c.y() + 1, c.z())) ? 0.72 : 1;
            } else if (fromAbove) {
                light = sy == 1 ? 1 : 0.55 + 0.45 * dy / (sy - 1);
                px = (int) Math.floor(ox + dx * scale);
                py = (int) Math.floor(oy + dz * scale);
                dep = -c.y();
            } else {
                boolean topFree = !all.contains(new Cell(c.x(), c.y() + 1, c.z()));
                boolean frontFree = !all.contains(new Cell(c.x(), c.y(), c.z() - 1));
                light = topFree ? 1 : frontFree ? 0.78 : 0.6;
                px = (int) Math.floor(ox + (dx + DEPTH_SHIFT * dz) * scale);
                py = (int) Math.floor(n - (oy + (dy + 1 + DEPTH_SHIFT * dz) * scale));
                dep = c.z();
            }
            int r = (int) (((base >> 16) & 0xFF) * light), g = (int) (((base >> 8) & 0xFF) * light), b = (int) ((base & 0xFF) * light);
            int color = 0xFF000000 | r << 16 | g << 8 | b;
            for (int yy = py; yy < py + cell; yy++) {
                if (yy < 0 || yy >= n) continue;
                for (int xx = px; xx < px + cell; xx++) {
                    if (xx < 0 || xx >= n) continue;
                    int i = yy * n + xx;
                    if (dep < depth[i]) {
                        depth[i] = dep;
                        colors[i] = color;
                    }
                }
            }
        }
        return new Tile(n, merge(colors, n), false);
    }

    /** Merges the pixels into rectangles of one colour (x, y, width, height, colour). */
    private static int[] merge(int[] pixels, int n) {
        List<int[]> out = new ArrayList<>();
        boolean[] used = new boolean[pixels.length];
        for (int py = 0; py < n; py++) {
            for (int px = 0; px < n; px++) {
                int i = py * n + px;
                if (pixels[i] == 0 || used[i]) continue;
                int w = 1;
                while (px + w < n && !used[i + w] && pixels[i + w] == pixels[i]) w++;
                int h = 1;
                grow:
                while (py + h < n) {
                    for (int k = 0; k < w; k++) {
                        int j = (py + h) * n + px + k;
                        if (used[j] || pixels[j] != pixels[i]) break grow;
                    }
                    h++;
                }
                for (int dy = 0; dy < h; dy++) for (int dx = 0; dx < w; dx++) used[(py + dy) * n + px + dx] = true;
                out.add(new int[]{px, py, w, h, pixels[i]});
            }
        }
        int[] rects = new int[out.size() * 5];
        for (int r = 0; r < out.size(); r++) System.arraycopy(out.get(r), 0, rects, r * 5, 5);
        return rects;
    }

    private static @Nullable Item itemOf(String id) {
        ResourceLocation key = id.isEmpty() ? null : ResourceLocation.tryParse(id);
        return key == null ? null : BuiltInRegistries.ITEM.get(key);
    }

    /** Draws a made picture with its top left corner at (x, y). */
    static void paint(GuiGraphics g, Tile tile, int x, int y) {
        g.fill(x, y, x + tile.n(), y + tile.n(), WellParts.CUTOUT_BG);
        if (tile.file()) {
            // A page with a folded corner, scaled to the picture
            int u = Math.max(1, tile.n() / 16);
            g.fill(x + 4 * u, y + 2 * u, x + 10 * u, y + 14 * u, 0xFF8A8A8A);
            g.fill(x + 10 * u, y + 5 * u, x + 12 * u, y + 14 * u, 0xFF8A8A8A);
            g.fill(x + 10 * u, y + 2 * u, x + 12 * u, y + 5 * u, 0xFF5A5A5A);
            for (int line = 0; line < 3; line++) g.fill(x + 6 * u, y + (6 + line * 2) * u, x + 10 * u, y + (7 + line * 2) * u, 0xFF4A4A4A);
            return;
        }
        int[] r = tile.rects();
        for (int i = 0; i < r.length; i += 5) g.fill(x + r[i], y + r[i + 1], x + r[i] + r[i + 2], y + r[i + 1] + r[i + 3], r[i + 4]);
    }

    /** A picture as an owo component: made on a later frame if this one has used up its share. */
    static final class Thumb extends BaseComponent {
        private final ShapeParams params;
        private final int n;
        private @Nullable Tile tile;

        Thumb(ShapeParams params, int n) {
            this.params = params;
            this.n = n;
            sizing(Sizing.fixed(n), Sizing.fixed(n));
        }

        @Override
        public void draw(OwoUIDrawContext context, int mouseX, int mouseY, float partialTicks, float delta) {
            if (tile == null) tile = cached(params, n);
            if (tile == null) {
                context.fill(x, y, x + n, y + n, WellParts.CUTOUT_BG);
                if (budget <= 0) return;
                budget--;
                tile = tile(params, n);
            }
            paint(context, tile, x, y);
        }
    }

    /** A row of labelled pictures under the words of a tooltip: what a setting does, or what a shape can look like. */
    static final class ExampleStrip implements ClientTooltipComponent {
        record Item(String label, ShapeParams shape) {}

        private static final int GAP = 4;
        private final List<Item> items;
        private final boolean rotate;
        private final int n;

        ExampleStrip(List<Item> items, int n) {
            this(items, n, false);
        }

        ExampleStrip(List<Item> items, int n, boolean rotate) {
            this.rotate = rotate;
            this.items = items;
            this.n = n;
        }

        private int cellW(Font font, Item item) {
            return Math.max(n, font.width(item.label()));
        }

        @Override
        public int getHeight() {
            return n + 13;
        }

        @Override
        public int getWidth(Font font) {
            int w = -GAP;
            for (Item item : items) w += cellW(font, item) + GAP;
            return Math.max(0, w);
        }

        @Override
        public void renderText(Font font, int x, int y, Matrix4f matrix, MultiBufferSource.BufferSource bufferSource) {
            // Everything is drawn as an image
        }

        @Override
        public void renderImage(Font font, int x, int y, GuiGraphics g) {
            int at = x;
            for (Item item : items) {
                int w = cellW(font, item);
                Tile picture = rotate && item == items.getFirst() ? rotating(item.shape(), n) : tile(item.shape(), n);
                paint(g, picture, at + (w - n) / 2, y + 1);
                g.drawString(font, item.label(), at + (w - font.width(item.label())) / 2, y + n + 3, WellParts.CUTOUT_TEXT, false);
                at += w + GAP;
            }
        }
    }

    // ---- a star that marks a favourite ----

    private static final String[] STAR_ON = {"....#....", "...###...", "...###...", "#########", ".#######.", "..#####..", "..#####..",
            ".###.###.", ".##...##."};
    private static final String[] STAR_OFF = {"....#....", "...#.#...", "...#.#...", "###...###", ".#.....#.", "..#...#..", "..#...#..",
            ".#..#..#.", ".##...##."};

    /** A small star button: filled in the theme's accent colour while the entry is a favourite, an outline otherwise. */
    static io.wispforest.owo.ui.core.Component star(boolean on, int size, String tooltip, Runnable action) {
        KitIconButton button = new KitIconButton(KitTheme::get, 0, 0, size, KitSprites.Icon.HELP, Component.literal(tooltip), b -> action.run()) {
            @Override
            protected void renderLabel(GuiGraphics gg, int color, int yOff) {
                String[] mask = on ? STAR_ON : STAR_OFF;
                KitSprites.drawMask(gg, mask, getX() + (width - mask[0].length()) / 2, getY() + (height - mask.length) / 2 + yOff,
                        on ? WellParts.ACCENT.getAsInt() : color);
            }
        };
        return Ui.w(button).sizing(Sizing.fixed(size), Sizing.fixed(size));
    }
}
