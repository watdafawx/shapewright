package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.palette.PaletteSuggester;
import io.github.watdafawx.shapewright.utilities.ItemQuery;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.Predicate;

/**
 * A scrollable, searchable grid of every scanned block, sorted by color (greys by lightness, then around
 * the color wheel). Copies of the same block from other mods can be hidden. Shared by the palette screen
 * and the block picker; the owning screen passes in where to draw it.
 * <p>
 * The color scan only covers full cubes. {@link #everyBlock()} lists all blocks instead (stairs, signs,
 * trapdoors...), in registry order.
 */
public class BlockGrid {

    public static final int SLOT = 20;

    private final boolean every;

    private String search = "";
    private boolean hideCopies = true;
    private int scroll = 0;
    private final ScrollBar bar = new ScrollBar();
    private List<Item> allItems;
    private int warmed;

    // Big packs have 18k+ blocks: filter and sort only when something changes
    private List<Item> cache = List.of();
    private Object cacheKey = null;
    /** Keeps only these blocks (null: all scanned ones); {@link #filterToken} says when the rule changed. */
    private @Nullable Predicate<Item> filter;
    private Object filterToken = "";

    public BlockGrid() {
        this(false);
    }

    private BlockGrid(boolean every) {
        this.every = every;
    }

    public static BlockGrid everyBlock() {
        return new BlockGrid(true);
    }

    public boolean showsEveryBlock() { return every; }

    public void setSearch(String search) {
        this.search = search;
        scroll = 0;
    }

    public String search() { return search; }

    /**
     * Limits the grid to the blocks {@code rule} accepts (null for every scanned block). {@code token} must differ
     * whenever the rule's answers can (the grid caches its list by it). Has no effect on {@link #everyBlock()}.
     */
    public void setFilter(@Nullable Predicate<Item> rule, Object token) {
        this.filter = rule;
        this.filterToken = token;
        scroll = 0;
    }

    public boolean hideCopies() { return hideCopies; }

    public void toggleHideCopies() {
        hideCopies = !hideCopies;
        scroll = 0;
    }

    /** Blocks shown, in grid order. */
    public List<Item> items() {
        Map<Item, Integer> colors = every ? Map.of() : hideCopies ? BlockColorCache.distinctColors() : BlockColorCache.colors();
        Object key = List.of(System.identityHashCode(colors), colors.size(), search, hideCopies, filterToken);
        if (!key.equals(cacheKey)) {
            ItemQuery query = ItemQuery.parse(search);
            List<Item> list = new ArrayList<>();
            for (Item item : every ? allItems() : colors.keySet()) {
                if (!every && filter != null && !filter.test(item)) continue;
                if (BlockSearch.matches(query, item)) list.add(item);
            }
            if (!every) list.sort(Comparator.comparingDouble(item -> hueKey(colors.get(item))));
            cache = list;
            cacheKey = key;
        }
        return cache;
    }

    private List<Item> allItems() {
        if (allItems == null) allItems = BuiltInRegistries.ITEM.stream().filter(i -> i instanceof BlockItem).toList();
        return allItems;
    }

    /** Call each tick: reads tooltips a bit at a time, so the first search of a big pack does not stall. */
    public void warm() {
        int size = every ? allItems().size() : BlockColorCache.colors().size();
        if (warmed < size) {
            warmed = BlockSearch.warm(every ? allItems() : List.copyOf(BlockColorCache.colors().keySet()), warmed, 4_000_000);
        }
    }

    private static double hueKey(int rgb) {
        double[] lch = PaletteSuggester.lch(PaletteSuggester.lab(rgb));
        if (lch[1] < 10) return lch[0] / 100.0; // greys: 0..1 by lightness
        // Hue bands of 15 degrees, each running dark to light
        return 1 + Math.floor(lch[2] / 15) + lch[0] / 101.0;
    }

    /** Draws the visible part of the grid and its scrollbar; returns the block under the mouse, if any. */
    public @Nullable Item render(GuiGraphics g, Font font, int x, int y, int w, int h, int mouseX, int mouseY,
                                 String emptyText) {
        List<Item> grid = items();
        int cols = cols(w), rows = rows(h);
        scroll = Math.max(0, Math.min(scroll, maxScroll(w, h)));
        Item hovered = null;
        for (int i = 0; i < cols * rows; i++) {
            int index = i + scroll * cols;
            if (index >= grid.size()) break;
            Item item = grid.get(index);
            int sx = x + (i % cols) * SLOT, sy = y + (i / cols) * SLOT;
            if (every) KitSprites.drawSlot(g, KitTheme.get(), sx, sy);
            else g.fill(sx, sy, sx + SLOT - 2, sy + SLOT - 2, 0xFF000000 | BlockColorCache.colorOf(item));
            g.renderItem(new ItemStack(item), sx + 1, sy + 1);
            if (mouseX >= sx && mouseX < sx + SLOT - 2 && mouseY >= sy && mouseY < sy + SLOT - 2) hovered = item;
        }
        bar.render(g, barX(x, w), y, rows * SLOT, totalRows(w), rows, scroll, mouseX, mouseY);
        if (grid.isEmpty()) g.drawString(font, emptyText, x, y + 4, KitUi.muted(), false);
        return hovered;
    }

    public @Nullable Item itemAt(double mouseX, double mouseY, int x, int y, int w, int h) {
        if (mouseX < x || mouseY < y) return null;
        int col = (int) (mouseX - x) / SLOT, row = (int) (mouseY - y) / SLOT;
        if (col >= cols(w) || row >= rows(h)) return null;
        int index = (row + scroll) * cols(w) + col;
        List<Item> grid = items();
        return index < grid.size() ? grid.get(index) : null;
    }

    /** @return true when the click was on the scrollbar */
    public boolean pressBar(double mouseX, double mouseY, int x, int y, int w, int h) {
        int rows = rows(h);
        return bar.press(mouseX, mouseY, barX(x, w), y, rows * SLOT, totalRows(w), rows, scroll, v -> scroll = v);
    }

    public boolean dragBar(double mouseY, int y, int w, int h) {
        int rows = rows(h);
        return bar.drag(mouseY, y, rows * SLOT, totalRows(w), rows, v -> scroll = v);
    }

    public void releaseBar() {
        bar.release();
    }

    /** Scrolls one row per wheel notch, or a few rows at once while Alt is held. */
    public void scroll(double scrollY, int w, int h) {
        scroll = Math.max(0, Math.min(maxScroll(w, h), scroll + (scrollY > 0 ? -1 : 1) * scrollStep(rows(h))));
    }

    /** Rows to move per wheel notch: 1, or most of a page with Alt held (for long lists). */
    public static int scrollStep(int visibleRows) {
        return Screen.hasAltDown() ? Math.max(3, visibleRows - 1) : 1;
    }

    private int totalRows(int w) {
        return (items().size() + cols(w) - 1) / cols(w);
    }

    private int maxScroll(int w, int h) {
        return Math.max(0, totalRows(w) - rows(h));
    }

    private static int barX(int x, int w) { return x + w - ScrollBar.WIDTH; }

    /** Columns that fit beside the scrollbar. */
    public static int cols(int w) { return Math.max(1, (w - ScrollBar.WIDTH - 2) / SLOT); }
    public static int rows(int h) { return Math.max(1, h / SLOT); }
}
