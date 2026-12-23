package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.Label;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicLibrary.Entry;
import io.github.watdafawx.shapewright.screen.SchematicLibraryFilter.FolderCount;
import net.minecraft.client.gui.GuiGraphics;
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

    private static final int GAP = 4, DOUBLE_CLICK_MS = 400;
    /** Hover preview: picture resolution, how long the pointer rests on a card before it shows, its largest size on screen. */
    private static final int HOVER_SIDE = 256, HOVER_DELAY_MS = 250, HOVER_MAX = 160;

    /** Text on the fixed dark picture cutout. */
    private static final int ON_DARK = 0xFFB8BECD;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "schematic-library", 800, 520);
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

    private LayoutView view;
    private Box grid;
    private Scroll gridScroll;
    private final List<Card> cards = new ArrayList<>();
    private SearchBox search;
    private KitButton folderButton, useButton;
    /** The card under the mouse in this frame. */
    private @Nullable Entry hovered;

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

    private int thumbSize() { return THUMB_SIZES[sizeLevel]; }
    private int cardW() { return Math.max(thumbSize() + 8, 84); }
    private int cardH() { return thumbSize() + 8 + 3 * 10 + 2; }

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
        view = null;
        gridScroll = null;
        ResizableBox box = LayoutParts.window("schematic-library", 780, 500, 380, 200);
        box.gap(4).surface(KitUi::panel).padding(Insets.of(5, 6, 6, 6));
        box.content(this::fill);
        Box root = Box.column(Size.fill(), Size.fill()).align(Box.Align.CENTER, Box.Align.CENTER);
        root.surface(KitUi::backdrop);
        root.child(box);
        view = LayoutParts.view(this, root);
        addRenderableWidget(view);
        setFocused(view);
        view.setFocused(search);
        if (scrollToSelected) {
            scrollToSelected = false;
            scrollTo(selected);
        }
    }

    /** The window's contents, {@code innerW} wide; run again whenever its size changes. */
    private void fill(Box box, int innerW, int innerH) {
        double keepScroll = gridScroll != null ? gridScroll.offset() : 0;

        Box header = Box.row(Size.fill(), Size.content()).gap(10).align(Box.Align.START, Box.Align.CENTER);
        header.padding(Insets.horizontal(2));
        header.child(LayoutParts.text(title, KitUi.Role.TEXT));
        header.child(new Label(Size.expand(), this::countText, KitText::secondary));
        header.child(LayoutParts.cog(this, SCALE));
        box.child(header);

        Box tools = Box.row(Size.fill(), Size.content()).gap(4).align(Box.Align.START, Box.Align.CENTER);
        int searchW = Math.max(70, Math.min(150, innerW / 4));
        search = new SearchBox(font, 0, 0, searchW, 18, Component.translatable("shapewright.library.search"));
        search.setValue(query);
        search.setResponder(text -> {
            query = text;
            applyFilter();
        });
        tools.child(new Widget<>(search));
        int folderW = Math.max(90, Math.min(190, innerW - searchW - 3 * 20 - 70 - 16));
        folderButton = LayoutParts.dropMenu(this, folderLabel(), folderW, 18,
                () -> menuValues().stream().map(this::menuLabel).toList(), menuLabel(folder),
                i -> setFolder(menuValues().get(i)));
        tools.child(new Widget<>(folderButton));
        Box sizes = Box.row(Size.content(), Size.content());
        String[] sizeKeys = {"small", "medium", "large"};
        for (int i = 0; i < 3; i++) {
            int level = i;
            KitButton size = LayoutParts.button(Component.translatable("shapewright.library.size_" + sizeKeys[i]), 20, 18,
                    () -> setSizeLevel(level));
            size.setTooltip(Tooltip.create(Component.translatable("shapewright.library.size_" + sizeKeys[i] + ".tooltip")));
            size.setSelected(sizeLevel == level);
            sizes.child(new Widget<>(size));
        }
        tools.child(sizes);
        tools.child(LayoutParts.space());
        KitButton reload = LayoutParts.button(Component.translatable("shapewright.library.reload"), 70, 18, this::reload);
        reload.setTooltip(Tooltip.create(Component.translatable("shapewright.library.reload.tooltip")));
        tools.child(new Widget<>(reload));
        box.child(tools);

        grid = Box.wrap(Size.fill(), Size.content()).gap(GAP);
        gridScroll = LayoutParts.scroll(Size.fill(), Size.fill(), grid);
        gridScroll.step((cardH() + GAP) / 2);
        gridScroll.id("library-grid");
        Box well = Box.column(Size.fill(), Size.expand());
        well.surface(KitUi::inset).padding(Insets.of(2));
        well.child(gridScroll);
        box.child(well);

        Box bottom = Box.row(Size.fill(), Size.content()).gap(4).align(Box.Align.START, Box.Align.CENTER);
        Box info = Box.column(Size.expand(), Size.content()).gap(3);
        info.padding(Insets.horizontal(2));
        info.child(new Label(Size.fill(), () -> {
            Entry entry = selectedEntry();
            return entry == null ? I18n.get("shapewright.library.hint") : entry.name();
        }, () -> selectedEntry() == null ? KitUi.muted() : KitUi.text()));
        info.child(new Label(Size.fill(), this::detailText,
                () -> selectedEntry() != null && !usable(selectedEntry()) ? KitUi.theme().error : KitUi.muted()));
        bottom.child(info);
        useButton = LayoutParts.button(Component.translatable("shapewright.library.use"), 80, 20, this::pick);
        useButton.active = usable(selectedEntry());
        bottom.child(new Widget<>(useButton));
        bottom.child(LayoutParts.place(Component.translatable("gui.cancel"), 70, 20, this::onClose));
        box.child(bottom);

        fillGrid();
        gridScroll.scrollTo(keepScroll);
    }

    private void fillGrid() {
        grid.clear();
        cards.clear();
        if (shown.isEmpty()) {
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
            Box empty = Box.column(Size.fill(), Size.content()).gap(1);
            empty.padding(Insets.of(4));
            for (int i = 0; i < lines.size(); i++) {
                boolean first = i == 0;
                empty.child(LayoutParts.text(Component.literal(lines.get(i)), () -> first ? KitText.rowText() : KitText.rowMuted())
                        .margins(Insets.bottom(first ? 4 : 0)));
            }
            grid.child(empty);
            return;
        }
        for (Entry entry : shown) {
            Card card = new Card(entry);
            cards.add(card);
            grid.child(card);
        }
    }

    // ---- state ----------------------------------------------------------------------------------------

    private void applyFilter() {
        shown = SchematicLibraryFilter.filter(all, query, folder);
        if (gridScroll == null) return;
        gridScroll.scrollTo(0);
        fillGrid();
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
        double keep = gridScroll.offset();
        applyFilter();
        gridScroll.scrollTo(keep);
        folderButton.setMessage(folderLabel());
        useButton.active = usable(selectedEntry());
    }

    private boolean usable(@Nullable Entry entry) {
        return entry != null && unavailable.apply(entry) == null;
    }

    private void setSizeLevel(int level) {
        if (level == sizeLevel) return;
        sizeLevel = level;
        // The buttons show which size is on, and the cards change: build the window again
        rebuildWidgets();
        scrollTo(selected);
    }

    private void setFolder(@Nullable String value) {
        folder = value;
        ClientConfig.INSTANCE.setLastSchematicFolder(value);
        ClientConfig.INSTANCE.save();
        // The menu marks the folder picked when it was built
        rebuildWidgets();
        applyFilter();
    }

    private Component folderLabel() {
        return Component.literal(menuLabel(folder));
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

    private String countText() {
        return shown.size() == all.size()
                ? (all.size() == 1 ? I18n.get("shapewright.library.count_one")
                        : I18n.get("shapewright.library.count", SchematicLibraryFilter.count(all.size())))
                : I18n.get("shapewright.library.count_filtered", SchematicLibraryFilter.count(shown.size()),
                        SchematicLibraryFilter.count(all.size()));
    }

    private String detailText() {
        Entry entry = selectedEntry();
        if (entry == null) return "";
        String reason = unavailable.apply(entry);
        return reason != null ? reason : details(entry);
    }

    private static String details(Entry entry) {
        String folderText = entry.folder().isEmpty() ? I18n.get("shapewright.library.loose") : entry.folder();
        return folderText + " · " + entry.ext() + " · " + SchematicLibraryFilter.formatBytes(entry.bytes());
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
        if (i < 0 || i >= cards.size()) return;
        view.layout();
        Card card = cards.get(i);
        gridScroll.scrollTo(gridScroll.offset() + card.y() - gridScroll.y() - (gridScroll.height() - card.height()) / 2.0);
    }

    // ---- input ----------------------------------------------------------------------------------------

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) {
            if (selectedEntry() == null && !shown.isEmpty()) select(shown.getFirst());
            if (selectedEntry() != null) {
                pick();
                return true;
            }
        }
        return super.keyPressed(key, scan, mods);
    }

    // ---- drawing --------------------------------------------------------------------------------------

    /** One schematic in the grid; drawn (and its picture loaded) only while it is in sight. */
    private class Card extends Node {
        private final Entry entry;

        Card(Entry entry) {
            super(Size.fixed(cardW()), Size.fixed(cardH()));
            this.entry = entry;
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            boolean over = mouseX >= 0 && hovered() && ShapeKit.POPOVERS.open(SchematicLibraryScreen.this) == null;
            if (over) SchematicLibraryScreen.this.hovered = entry;
            drawCard(g, entry, x(), y(), over);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            long now = System.currentTimeMillis();
            boolean twice = entry.name().equals(lastClickName) && now - lastClickAt <= DOUBLE_CLICK_MS;
            select(entry);
            lastClickName = entry.name();
            lastClickAt = now;
            if (twice) pick();
            return true;
        }
    }

    /** The screen's surfaces are its own; vanilla's blur and dim stay out. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // A resize builds the window again, and typing goes on in the new search field
        view.layout();
        if (getFocused() == null) setFocused(view);
        if (view.getFocused() == null) view.setFocused(search);
        hovered = null;
        super.render(g, mouseX, mouseY, partialTick);
        renderHoverPreview(g, hovered, mouseX, mouseY);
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
        view.layout();
        Card card = cards.get(index);
        gridScroll.reveal(card.y(), card.height());
        view.layout();
        return new int[]{card.x() + card.width() / 2, card.y() + card.height() / 2};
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
