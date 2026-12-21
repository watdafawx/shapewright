package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitDisplayMenu;
import io.github.watdafawx.shapewright.client.kit.KitScaleBinding;
import io.github.watdafawx.shapewright.client.kit.KitScaled;
import io.github.watdafawx.foxui.KitScrollbar;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicLibrary.Entry;
import io.github.watdafawx.shapewright.screen.SchematicLibraryFilter.FolderCount;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The schematic library as a card grid, like the web editor's picker: search, folder filter, a preview
 * picture per schematic (loaded only for the cards on screen). Picking returns to the parent screen
 * with the schematic's name.
 */
public class SchematicLibraryScreen extends Screen implements KitScaled {

    private static final int[] THUMB_SIZES = {56, 80, 112};
    /** Remembered between openings. */
    private static int sizeLevel = 1;

    private static final int GAP = 4, BAR = KitScrollbar.SMALL_W, DOUBLE_CLICK_MS = 400, MENU_ROW = 12, MENU_ROWS = 12;
    /** Hover preview: picture resolution, how long the pointer rests on a card before it shows, its largest size on screen. */
    private static final int HOVER_SIDE = 256, HOVER_DELAY_MS = 250, HOVER_MAX = 160;

    /** Text on the fixed dark picture cutout. */
    private static final int ON_DARK = 0xFFB8BECD;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen("schematic-library", 800, 520);
    private KitDisplayMenu display;
    private final Screen parent;
    private final Consumer<String> onPick;
    private final Supplier<List<Entry>> source;
    private final Function<Entry, @Nullable String> unavailable;
    private SchematicThumbs thumbs = new SchematicThumbs();
    /** Bigger pictures for the hover preview, made only for the card the pointer rests on. */
    private SchematicThumbs large = new SchematicThumbs(HOVER_SIDE);
    private @Nullable String hoverName;
    private long hoverSince;

    private List<Entry> all = List.of();
    private List<FolderCount> folders = List.of();
    private List<Entry> shown = List.of();
    private String query = "";
    private String folder = SchematicLibraryFilter.ALL;
    private @Nullable String selected;
    private boolean scrollToSelected;
    private boolean loaded;
    private int scroll;

    private int panelW, panelH;
    private EditBox search;
    private Button folderButton, useButton;

    private boolean draggingBar;
    private int barGrab;
    private boolean menuOpen;
    private int menuScroll;
    private long lastClickAt;
    private @Nullable String lastClickName;

    /**
     * @param current the schematic to preselect and scroll to (empty or unknown: none)
     * @param onPick  called with the picked schematic's name
     */
    public SchematicLibraryScreen(Screen parent, String current, Consumer<String> onPick) {
        this(parent, current, Component.translatable("shapewright.library.title"), SchematicLibrary::entries, entry -> null, onPick);
    }

    /**
     * The library for another use, e.g. a machine that builds schematics.
     *
     * @param source      the schematics to list (read again on Reload, after {@link SchematicLibrary#refresh()})
     * @param unavailable why a schematic can't be picked (shown on its card and greyed out), or null if it can
     */
    public SchematicLibraryScreen(Screen parent, String current, Component title, Supplier<List<Entry>> source,
                                  Function<Entry, @Nullable String> unavailable, Consumer<String> onPick) {
        super(title);
        this.parent = parent;
        this.source = source;
        this.unavailable = unavailable;
        this.onPick = onPick;
        this.selected = current == null || current.isEmpty() ? null : current;
        this.scrollToSelected = this.selected != null;
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    // ---- layout ---------------------------------------------------------------------------------------

    private int panelX() { return (width - panelW) / 2; }
    private int panelY() { return (height - panelH) / 2; }
    private int gridX() { return panelX() + 6; }
    private int gridY() { return panelY() + 46; }
    private int gridW() { return panelW - 12; }
    private int gridH() { return panelH - 46 - 46; }
    private int thumbSize() { return THUMB_SIZES[sizeLevel]; }
    private int cardW() { return Math.max(thumbSize() + 8, 84); }
    private int cardH() { return thumbSize() + 8 + 3 * 10 + 2; }
    private int cols() { return Math.max(1, (gridW() - BAR - 4 + GAP) / (cardW() + GAP)); }
    private int rowCount() { return (shown.size() + cols() - 1) / cols(); }
    private int contentH() { return rowCount() * (cardH() + GAP); }
    private int maxScroll() { return Math.max(0, contentH() - gridH()); }

    @Override
    protected void init() {
        if (!loaded) {
            loaded = true;
            all = source.get();
            folders = SchematicLibraryFilter.folderCounts(all);
            String saved = ClientConfig.INSTANCE.getLastSchematicFolder();
            folder = saved != SchematicLibraryFilter.ALL && folders.stream().anyMatch(f -> f.folder().equals(saved))
                    ? saved
                    : SchematicLibraryFilter.ALL;
            shown = SchematicLibraryFilter.filter(all, query, folder);
        }
        panelW = Math.min(width - 16, 780);
        panelH = Math.min(height - 16, 500);
        int px = panelX(), py = panelY();

        display = KitUi.display(this, SCALE);
        addRenderableWidget(display.trigger(px + panelW - 6 - 16, py + 4));
        search = new SearchBox(font, px + 6, py + 22, 150, 18, Component.translatable("shapewright.library.search"));
        search.setValue(query);
        search.setResponder(text -> {
            query = text;
            applyFilter();
        });
        addRenderableWidget(search);
        setInitialFocus(search);

        folderButton = addRenderableWidget(ScreenWidgets.flatBuilder(folderLabel(), b -> {
                    menuOpen = !menuOpen;
                    menuScroll = 0;
                })
                .bounds(px + 160, py + 22, Math.min(190, Math.max(100, panelW - 6 - 160 - 3 * 20 - 80 - 14)), 18).build());
        String[] sizeKeys = {"small", "medium", "large"};
        int sx = folderButton.getX() + folderButton.getWidth() + 4;
        for (int i = 0; i < 3; i++) {
            int level = i;
            Button size = ScreenWidgets.flatBuilder(Component.translatable("shapewright.library.size_" + sizeKeys[i]), b -> setSizeLevel(level))
                    .bounds(sx + i * 20, py + 22, 20, 18)
                    .tooltip(Tooltip.create(Component.translatable("shapewright.library.size_" + sizeKeys[i] + ".tooltip"))).build();
            addRenderableWidget(size);
        }
        addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("shapewright.library.reload"), b -> reload())
                .bounds(px + panelW - 6 - 70, py + 22, 70, 18)
                .tooltip(Tooltip.create(Component.translatable("shapewright.library.reload.tooltip"))).build());

        int by = py + panelH - 30;
        useButton = addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("shapewright.library.use"), b -> pick())
                .bounds(px + panelW - 6 - 70 - 4 - 80, by, 80, 20).build());
        addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(px + panelW - 6 - 70, by, 70, 20).build());
        useButton.active = usable(selectedEntry());

        if (scrollToSelected) {
            scrollToSelected = false;
            scrollTo(selected);
        }
        scroll = Math.max(0, Math.min(scroll, maxScroll()));
    }

    // ---- state ----------------------------------------------------------------------------------------

    private void applyFilter() {
        shown = SchematicLibraryFilter.filter(all, query, folder);
        scroll = 0;
        menuOpen = false;
    }

    private void reload() {
        SchematicLibrary.refresh();
        all = source.get();
        folders = SchematicLibraryFilter.folderCounts(all);
        if (folder != SchematicLibraryFilter.ALL && folders.stream().noneMatch(f -> f.folder().equals(folder))) {
            folder = SchematicLibraryFilter.ALL;
        }
        thumbs.close();
        thumbs = new SchematicThumbs();
        large.close();
        large = new SchematicThumbs(HOVER_SIDE);
        int keep = scroll;
        applyFilter();
        scroll = Math.min(keep, maxScroll());
        if (folderButton != null) folderButton.setMessage(folderLabel());
        if (useButton != null) useButton.active = usable(selectedEntry());
    }

    private boolean usable(@Nullable Entry entry) {
        return entry != null && unavailable.apply(entry) == null;
    }

    private void setSizeLevel(int level) {
        if (level == sizeLevel) return;
        sizeLevel = level;
        scrollTo(selected);
    }

    private void setFolder(@Nullable String value) {
        folder = value;
        ClientConfig.INSTANCE.setLastSchematicFolder(value);
        ClientConfig.INSTANCE.save();
        folderButton.setMessage(folderLabel());
        applyFilter();
    }

    private Component folderLabel() {
        String text;
        if (folder == SchematicLibraryFilter.ALL) text = menuLabel(SchematicLibraryFilter.ALL);
        else text = menuLabel(folder);
        return Component.literal("▼ " + trim(text, folderButton == null ? 150 : folderButton.getWidth() - 24));
    }

    /** Entries of the folder menu: every folder, then each folder, loose files last. */
    private List<String> menuValues() {
        List<String> values = new ArrayList<>();
        values.add(SchematicLibraryFilter.ALL);
        for (FolderCount f : folders) values.add(f.folder());
        return values;
    }

    private String menuLabel(@Nullable String value) {
        if (value == SchematicLibraryFilter.ALL) {
            return I18n.get("shapewright.library.all_folders", SchematicLibraryFilter.count(all.size()));
        }
        int count = 0;
        for (FolderCount f : folders) if (f.folder().equals(value)) count = f.count();
        String name = value.isEmpty() ? I18n.get("shapewright.library.loose") : value;
        return I18n.get("shapewright.library.folder_count", name, SchematicLibraryFilter.count(count));
    }

    private @Nullable Entry selectedEntry() {
        if (selected == null) return null;
        int i = SchematicLibraryFilter.indexOf(all, selected);
        return i < 0 ? null : all.get(i);
    }

    private void select(Entry entry) {
        selected = entry.name();
        if (useButton != null) useButton.active = usable(entry);
    }

    private void pick() {
        Entry entry = selectedEntry();
        if (!usable(entry)) return;
        onPick.accept(entry.name());
        onClose();
    }

    /** Scrolls so the named schematic's row is in the middle of the grid (nothing when it is not listed). */
    private void scrollTo(@Nullable String name) {
        int i = SchematicLibraryFilter.indexOf(shown, name);
        if (i < 0) {
            scroll = Math.min(scroll, maxScroll());
            return;
        }
        int row = i / cols();
        scroll = Math.max(0, Math.min(maxScroll(), row * (cardH() + GAP) - (gridH() - cardH()) / 2));
    }

    // ---- input ----------------------------------------------------------------------------------------

    /** The index in {@link #shown} of the card under the point, or -1. */
    private int cardAt(double mx, double my) {
        if (mx < gridX() || mx >= gridX() + gridW() - BAR - 2 || my < gridY() || my >= gridY() + gridH()) return -1;
        int rowH = cardH() + GAP, colW = cardW() + GAP;
        double y = my - gridY() + scroll, x = mx - gridX();
        int row = (int) (y / rowH), col = (int) (x / colW);
        if (y % rowH >= cardH() || x % colW >= cardW() || col >= cols()) return -1;
        int i = row * cols() + col;
        return i < shown.size() ? i : -1;
    }

    private int menuX() { return folderButton.getX(); }
    private int menuY() { return folderButton.getY() + folderButton.getHeight(); }
    private int menuW() { return Math.max(folderButton.getWidth(), 230); }
    private int menuVisibleRows() { return Math.min(MENU_ROWS, menuValues().size()); }
    private int menuMaxScroll() { return Math.max(0, menuValues().size() - menuVisibleRows()); }

    private boolean inMenu(double mx, double my) {
        return mx >= menuX() && mx < menuX() + menuW() && my >= menuY() && my < menuY() + menuVisibleRows() * MENU_ROW;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (menuOpen) {
            if (inMenu(mx, my)) {
                List<String> values = menuValues();
                int i = menuScroll + (int) ((my - menuY()) / MENU_ROW);
                if (i >= 0 && i < values.size()) setFolder(values.get(i));
                menuOpen = false;
                return true;
            }
            if (!folderButton.isMouseOver(mx, my)) {
                menuOpen = false;
                return true;
            }
        }
        if (super.mouseClicked(mx, my, button)) return true;
        if (button != 0) return false;
        int max = maxScroll();
        int barX = gridX() + gridW() - BAR;
        if (max > 0 && mx >= barX && mx < barX + BAR && my >= gridY() && my < gridY() + gridH()) {
            int thumbH = barThumbH(), thumbY = barThumbY(thumbH);
            barGrab = my >= thumbY && my < thumbY + thumbH ? (int) my - thumbY : thumbH / 2;
            draggingBar = true;
            dragBarTo(my);
            return true;
        }
        int i = cardAt(mx, my);
        if (i >= 0) {
            Entry entry = shown.get(i);
            long now = System.currentTimeMillis();
            boolean twice = entry.name().equals(lastClickName) && now - lastClickAt <= DOUBLE_CLICK_MS;
            select(entry);
            lastClickName = entry.name();
            lastClickAt = now;
            if (twice) pick();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draggingBar) {
            dragBarTo(my);
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        draggingBar = false;
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (menuOpen) {
            if (inMenu(mx, my)) menuScroll = Math.max(0, Math.min(menuMaxScroll(), menuScroll - (int) Math.signum(scrollY)));
            return true;
        }
        scroll = Math.max(0, Math.min(maxScroll(), scroll - (int) Math.round(scrollY * (cardH() + GAP) / 2.0)));
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (menuOpen && key == GLFW.GLFW_KEY_ESCAPE) {
            menuOpen = false;
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (selectedEntry() == null && !shown.isEmpty()) select(shown.getFirst());
            if (selectedEntry() != null) {
                pick();
                return true;
            }
        }
        return super.keyPressed(key, scan, mods);
    }

    private int barThumbH() {
        return KitScrollbar.THUMB_H;
    }

    private int barThumbY(int thumbH) {
        int max = maxScroll();
        return gridY() + (max == 0 ? 0 : (int) ((long) scroll * (gridH() - thumbH) / max));
    }

    private void dragBarTo(double my) {
        int thumbH = barThumbH(), room = gridH() - thumbH;
        if (room <= 0) return;
        double fraction = (my - barGrab - gridY()) / room;
        scroll = Math.max(0, Math.min(maxScroll(), (int) Math.round(fraction * maxScroll())));
    }

    // ---- drawing --------------------------------------------------------------------------------------

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        KitUi.backdrop(g, 0, 0, width, height);
        int px = panelX(), py = panelY();
        KitUi.panel(g, px, py, panelW, panelH);
        KitUi.divider(g, px + 6, py + panelH - 42, panelW - 12);
        KitUi.inset(g, gridX() - 1, gridY() - 1, gridW() + 2, gridH() + 2);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean overMenu = menuOpen && (inMenu(mouseX, mouseY) || folderButton.isMouseOver(mouseX, mouseY));
        super.render(g, overMenu ? -1 : mouseX, overMenu ? -1 : mouseY, partialTick);
        int px = panelX(), py = panelY();
        GuiKitTheme t = KitUi.theme();
        g.drawString(font, title, px + 8, py + 7, KitText.primary(), false);
        String count = shown.size() == all.size()
                ? (all.size() == 1 ? I18n.get("shapewright.library.count_one")
                        : I18n.get("shapewright.library.count", SchematicLibraryFilter.count(all.size())))
                : I18n.get("shapewright.library.count_filtered", SchematicLibraryFilter.count(shown.size()),
                        SchematicLibraryFilter.count(all.size()));
        g.drawString(font, count, px + 8 + font.width(title) + 10, py + 7, KitText.secondary(), false);

        int hovered = menuOpen ? -1 : cardAt(mouseX, mouseY);
        renderGrid(g, hovered);
        renderBottom(g);

        renderHoverPreview(g, hovered < 0 ? null : shown.get(hovered), mouseX, mouseY);
        if (menuOpen) renderMenu(g, mouseX, mouseY);
    }

    private void renderGrid(GuiGraphics g, int hovered) {
        int gx = gridX(), gy = gridY(), gw = gridW(), gh = gridH();
        if (shown.isEmpty()) {
            renderEmpty(g, gx + 4, gy + 6, gw - 8);
            return;
        }
        int rowH = cardH() + GAP, cols = cols();
        int first = scroll / rowH, last = Math.min(rowCount() - 1, (scroll + gh) / rowH);
        g.enableScissor(gx, gy, gx + gw, gy + gh);
        for (int r = first; r <= last; r++) {
            for (int c = 0; c < cols; c++) {
                int i = r * cols + c;
                if (i >= shown.size()) break;
                drawCard(g, shown.get(i), gx + c * (cardW() + GAP), gy + r * rowH - scroll, i == hovered);
            }
        }
        int max = maxScroll();
        if (max > 0) {
            int bx = gx + gw - BAR, thumbH = barThumbH();
            int ty = barThumbY(thumbH);
            KitScrollbar.paint(g, KitUi.theme(), bx, gy, BAR, gh, ty, true, draggingBar);
        }
        g.disableScissor();
    }

    private void drawCard(GuiGraphics g, Entry entry, int x, int y, boolean hover) {
        int w = cardW(), h = cardH(), size = thumbSize();
        boolean isSelected = entry.name().equalsIgnoreCase(selected);
        GuiKitTheme t = KitUi.theme();
        KitUi.row(g, x, y, w, h, hover, isSelected);
        if (!isSelected) g.renderOutline(x, y, w, h, hover ? t.focusRing : t.dividerDark);

        int tx = x + (w - size) / 2, ty = y + 4;
        g.fill(tx, ty, tx + size, ty + size, 0xFF101010);
        Path thumbSource = entry.preview() != null ? entry.preview() : entry.file();
        SchematicThumbs.Thumb thumb = thumbSource == null ? null : thumbs.get(thumbSource);
        if (thumb != null && thumb.state == SchematicThumbs.State.READY) {
            double scale = Math.min(size / (double) thumb.width, size / (double) thumb.height);
            int dw = Math.max(1, (int) Math.round(thumb.width * scale)), dh = Math.max(1, (int) Math.round(thumb.height * scale));
            g.blit(thumb.id, tx + (size - dw) / 2, ty + (size - dh) / 2, dw, dh, 0f, 0f, thumb.width, thumb.height, thumb.width, thumb.height);
        } else {
            float scale = size / 32f;
            g.pose().pushPose();
            g.pose().translate(tx + size / 2f - 8 * scale, ty + size / 2f - 8 * scale, 0);
            g.pose().scale(scale, scale, 1);
            g.renderItem(new ItemStack(Items.STRUCTURE_BLOCK), 0, 0);
            g.pose().popPose();
        }

        int textX = x + 4, textW = w - 8, textY = ty + size + 4;
        g.drawString(font, trim(SchematicLibraryFilter.leafName(entry.name()), textW), textX, textY, KitText.rowText(isSelected), false);
        String folderText = entry.folder().isEmpty() ? I18n.get("shapewright.library.loose") : entry.folder();
        g.drawString(font, trim(folderText, textW), textX, textY + 10, KitText.rowMuted(isSelected), false);
        String reason = unavailable.apply(entry);
        if (reason != null) {
            g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xB0000000 | (t.rowBg & 0xFFFFFF));
            g.drawString(font, trim(reason, textW), textX, textY + 20, t.error, false);
        } else {
            g.drawString(font, trim(entry.ext() + " · " + SchematicLibraryFilter.formatBytes(entry.bytes()), textW), textX, textY + 20, KitText.rowMuted(isSelected), false);
        }
    }

    /**
     * A bigger picture of the schematic under the pointer, with its full name and details, once the pointer has rested
     * on the card a moment (so sweeping across the grid doesn't render every file large).
     */
    private void renderHoverPreview(GuiGraphics g, @Nullable Entry entry, int mouseX, int mouseY) {
        String name = entry == null ? null : entry.name();
        if (name == null || !name.equals(hoverName)) {
            hoverName = name;
            hoverSince = System.currentTimeMillis();
        }
        if (entry == null || System.currentTimeMillis() - hoverSince < HOVER_DELAY_MS) return;

        int side = Math.max(64, Math.min(HOVER_MAX, height / 2));
        int w = side + 12;
        List<FormattedCharSequence> nameLines = font.split(Component.literal(name), w - 8);
        String folderText = entry.folder().isEmpty() ? I18n.get("shapewright.library.loose") : entry.folder();
        String details = folderText + " · " + entry.ext() + " · " + SchematicLibraryFilter.formatBytes(entry.bytes());
        List<FormattedCharSequence> detailLines = font.split(Component.literal(details), w - 8);
        String reason = unavailable.apply(entry);
        List<FormattedCharSequence> reasonLines = reason == null ? List.of() : font.split(Component.literal(reason), w - 8);
        int h = 6 + side + 4 + 10 * (nameLines.size() + detailLines.size() + reasonLines.size()) + 4;

        // Right of the pointer if it fits, else left; kept on screen.
        int x = mouseX + 14 + w <= width - 4 ? mouseX + 14 : mouseX - 14 - w;
        x = Math.max(4, Math.min(x, width - 4 - w));
        int y = Math.max(4, Math.min(mouseY - h / 3, height - 4 - h));

        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        GuiKitTheme t = KitUi.theme();
        t.drawPopover(g, x - 4, y - 4, w + 8, h + 8);
        int tx = x + 6, ty = y + 6;
        g.fill(tx, ty, tx + side, ty + side, 0xFF101010);

        Path thumbSource = entry.preview() != null ? entry.preview() : entry.file();
        SchematicThumbs.Thumb big = thumbSource == null ? null : large.get(thumbSource);
        // Until the big picture is ready, the card's own picture stands in, scaled up.
        SchematicThumbs.Thumb pic = big != null && big.state == SchematicThumbs.State.READY ? big
                : thumbSource == null ? null : thumbs.get(thumbSource);
        if (pic != null && pic.state == SchematicThumbs.State.READY) {
            double scale = Math.min(side / (double) pic.width, side / (double) pic.height);
            int dw = Math.max(1, (int) Math.round(pic.width * scale)), dh = Math.max(1, (int) Math.round(pic.height * scale));
            g.blit(pic.id, tx + (side - dw) / 2, ty + (side - dh) / 2, dw, dh, 0f, 0f, pic.width, pic.height, pic.width, pic.height);
        }
        if (big != null && big.state == SchematicThumbs.State.LOADING) {
            g.drawString(font, I18n.get("shapewright.library.rendering"), tx + 3, ty + side - 11, ON_DARK, false);
        } else if (pic == null || pic.state == SchematicThumbs.State.FAILED) {
            String none = I18n.get("shapewright.library.no_preview");
            g.drawString(font, none, tx + side / 2 - font.width(none) / 2, ty + side / 2 - 4, ON_DARK, false);
        }

        int ly = ty + side + 4;
        for (FormattedCharSequence line : nameLines) { g.drawString(font, line, x + 4, ly, KitText.primary(), false); ly += 10; }
        for (FormattedCharSequence line : detailLines) { g.drawString(font, line, x + 4, ly, KitText.secondary(), false); ly += 10; }
        for (FormattedCharSequence line : reasonLines) { g.drawString(font, line, x + 4, ly, t.error, false); ly += 10; }
        g.pose().popPose();
    }

    private void renderEmpty(GuiGraphics g, int x, int y, int w) {
        List<String> lines = new ArrayList<>();
        if (all.isEmpty()) {
            lines.add(I18n.get("shapewright.library.empty_title"));
            lines.add(I18n.get("shapewright.library.empty_help"));
            lines.add("  config/shapewright/schematics");
            lines.add("  schematics");
            lines.add(I18n.get("shapewright.library.empty_extra"));
        } else {
            lines.add(I18n.get("shapewright.library.no_match"));
        }
        int ly = y;
        for (int i = 0; i < lines.size(); i++) {
            for (FormattedCharSequence part : font.split(Component.literal(lines.get(i)), w)) {
                g.drawString(font, part, x, ly, i == 0 ? KitText.rowText() : KitText.rowMuted(), false);
                ly += 10;
            }
            if (i == 0) ly += 4;
        }
    }

    private void renderBottom(GuiGraphics g) {
        int px = panelX(), y = panelY() + panelH - 36;
        int textW = panelW - 12 - 70 - 80 - 12;
        Entry entry = selectedEntry();
        if (entry == null) {
            g.drawString(font, trim(I18n.get("shapewright.library.hint"), textW), px + 6, y + 8, KitUi.muted(), false);
            return;
        }
        g.drawString(font, trim(entry.name(), textW), px + 6, y + 2, KitUi.text(), false);
        String reason = unavailable.apply(entry);
        String folderText = entry.folder().isEmpty() ? I18n.get("shapewright.library.loose") : entry.folder();
        g.drawString(font, trim(reason != null ? reason
                        : folderText + " · " + entry.ext() + " · " + SchematicLibraryFilter.formatBytes(entry.bytes()), textW),
                px + 6, y + 14, reason != null ? KitUi.theme().error : KitUi.muted(), false);
    }

    private void renderMenu(GuiGraphics g, int mouseX, int mouseY) {
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        List<String> values = menuValues();
        int x = menuX(), y = menuY(), w = menuW(), rows = menuVisibleRows();
        GuiKitTheme t = KitUi.theme();
        // It opens over the cards: under glass a row's translucent fill would let them read through
        if (t.glass) t.drawPopover(g, x - 1, y - 1, w + 2, rows * MENU_ROW + 4);
        else t.drawInsetFrame(g, x, y, w, rows * MENU_ROW + 2, t.rowBg);
        for (int r = 0; r < rows; r++) {
            int i = menuScroll + r;
            if (i >= values.size()) break;
            String value = values.get(i);
            int ry = y + 1 + r * MENU_ROW;
            boolean current = value == folder || (value != null && value.equals(folder));
            if (inMenu(mouseX, mouseY) && (mouseY - y) / MENU_ROW == r) g.fill(x + 1, ry, x + w - 1, ry + MENU_ROW, t.rowHoverFill);
            g.drawString(font, trim(menuLabel(value), w - 10), x + 4, ry + 2, current ? t.rowAccentGold : KitText.rowText(), false);
        }
        g.pose().popPose();
    }

    /** The text shortened with an ellipsis to fit {@code width} pixels. */
    private String trim(String text, int width) {
        if (font.width(text) <= width) return text;
        return font.plainSubstrByWidth(text, Math.max(0, width - font.width("...")))
                .stripTrailing() + "...";
    }

    // ---- lifecycle ------------------------------------------------------------------------------------

    @Override
    public void removed() {
        thumbs.close();
        large.close();
        super.removed();
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---- for the in-game selftest ---------------------------------------------------------------------

    /** The schematic selected now, or null. */
    public @Nullable String selectedName() {
        Entry entry = selectedEntry();
        return entry == null ? null : entry.name();
    }

    /** Names listed now (after search and folder filter), in order. */
    public List<String> shownNames() {
        return shown.stream().map(Entry::name).toList();
    }

    /** Screen position of the middle of the {@code index}th listed card, scrolled into view first. */
    public int[] cardCenter(int index) {
        int rowH = cardH() + GAP;
        int top = (index / cols()) * rowH;
        if (top < scroll || top + cardH() > scroll + gridH()) scroll = Math.max(0, Math.min(maxScroll(), top));
        return new int[]{gridX() + (index % cols()) * (cardW() + GAP) + cardW() / 2, gridY() + top - scroll + cardH() / 2};
    }

    /** Preview pictures loaded as textures now. */
    public int loadedPreviews() {
        return thumbs.readyCount();
    }

    /** Large hover pictures loaded as textures now. */
    public int loadedHoverPreviews() {
        return large.readyCount();
    }

    /** Whether the Use button can be pressed now. */
    public boolean useActive() {
        return useButton != null && useButton.active;
    }
}
