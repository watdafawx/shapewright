package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitCheckbox;
import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitNumericStepper;
import io.github.watdafawx.foxui.KitSegmentedControl;
import io.github.watdafawx.foxui.KitSwitch;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Box.Align;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Text;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.foxui.KitScrollbar;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.BlockPool;
import io.github.watdafawx.shapewright.palette.GenRole;
import io.github.watdafawx.shapewright.palette.PaletteGeneratorStore;
import io.github.watdafawx.shapewright.palette.PalettePurpose;
import io.github.watdafawx.shapewright.palette.PaletteSuggester.Swatch;
import io.github.watdafawx.shapewright.palette.PaletteWorkbench;
import io.github.watdafawx.shapewright.palette.PaletteWorkbench.Card;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * The Basic view of the Block Palette: pick what you are building (Castle, Modern, Medieval, Industrial, Fantasy,
 * Natural) and six palette cards appear at once, each drawn as a miniature wall and floor from real block models.
 * <p>
 * Each card has six blocks, one per role ({@link GenRole}): foundation, main, secondary, trim, accent, lighting. Click a
 * block to swap it for a similar one, click its lock (or right-click it) to keep it through every reroll. A card can be
 * rerolled, starred, made the base of variations, used as the building palette (the screen's callbacks) or sent to the
 * Surface Designer. Everything is undoable; the History, Favorites and Presets shelf keeps what you made.
 * All rules are in {@link PaletteWorkbench} (pure and unit tested); this class is the controls and the drawing.
 */
final class PaletteBasicView {

    /** What the screen offers the view. */
    interface Host {
        Screen screen();
        Minecraft mc();
        Font font();
        /** The room inside the screen's window. */
        int innerWidth();
        int innerHeight();
        /** Draws a tooltip over everything, asked for while drawing. */
        void tooltip(Consumer<GuiGraphics> draw);
        /** The palette now in use (or being picked). */
        BlockPalette palette();
        /** Makes this the palette: the building palette, or the one handed to the caller on Use. */
        void applyPalette(BlockPalette palette);
        /** True when the screen is picking a palette for a caller (it has a Use button) rather than setting the building one. */
        boolean picking();
        void open(Screen screen);
        /** Takes a design the Surface Designer saved as the shape to place. */
        void useDesign(String schematic);
    }

    private enum Shelf { HISTORY, FAVORITES, PRESETS }

    private static final int LEFT_W = 140;
    private static final int BTN_H = 18;
    private static final int FIELD_H = 16;
    private static final int GAP = 4;
    private static final int SLOT = 18;
    private static final int SLOT_ROW_H = 20;
    private static final int ACTION_H = 15;
    private static final int SHELF_H = 34;
    private static final int CHIP_W = 118, CHIP_H = 16;
    private static final int MIN_CARD_H = 90, MAX_CARD_H = 190;
    /** Text drawn over a preview's fixed dark cutout, which stays dark on both skins. */
    private static final int CUTOUT_TEXT = 0xFFE6E6E6;
    private static final int CUTOUT_OK = 0xFF9AE6A0;

    private final Host host;
    private final PaletteGeneratorStore store = PaletteGeneratorStore.get();
    private final PaletteWorkbench bench;
    private final Map<String, Item> items = new HashMap<>();

    private PaletteGeneratorStore.Source source = store.source();
    private boolean survival = store.survival();
    private int need = store.need();
    private boolean mixLights = false;
    private int selectedCard = 0;
    private int appliedCard = -1;
    private Shelf shelf = Shelf.HISTORY;
    private String presetName = "";
    private String note = "";
    private float yaw = -35, pitch = 25;
    private boolean contextDirty = true;
    private @Nullable String pendingShowcase;
    private int cols = 3, cardW = 120, cardH = MIN_CARD_H;
    private boolean selectionChanged;
    private boolean wasScanning = BlockColorCache.isScanning();

    private Box left, cardsHost, shelfTabs, shelfList;
    private Scroll leftScroll, cardsScroll, shelfScroll;

    PaletteBasicView(Host host) {
        this.host = host;
        this.bench = new PaletteWorkbench(store.purpose(), System.nanoTime());
    }

    // =========================================================================
    // Layout
    // =========================================================================

    /** Fills the body row (which fills the window under the header): the controls at the left, the cards at the right. */
    void build(Box body) {
        // The window's inner width, less the left column, the gaps and paddings, and the scrollbar the cards leave room for
        int rightW = host.innerWidth() - (LEFT_W + 12) - 6 - 12 - (KitScrollbar.SMALL_W + 2);
        cols = rightW >= 3 * 118 + 2 * GAP ? 3 : 2;
        cardW = Math.max(100, (rightW - (cols - 1) * GAP) / cols);
        // The window's height less its header, bottom bar and the shelf under the cards
        int bodyH = host.innerHeight() - BTN_H - BTN_H - 8;
        int viewport = bodyH - 12 - (BTN_H + SHELF_H) - 2 * 5;
        int rows = (PaletteWorkbench.CARDS + cols - 1) / cols;
        cardH = Math.max(MIN_CARD_H, Math.min(MAX_CARD_H, (viewport - (rows - 1) * GAP) / rows));

        double keepLeft = leftScroll != null ? leftScroll.offset() : 0;
        double keepCards = cardsScroll != null ? cardsScroll.offset() : 0;
        double keepShelf = shelfScroll != null ? shelfScroll.offset() : 0;

        left = Box.column(Size.fill(), Size.content()).gap(4);
        leftScroll = LayoutParts.scroll(Size.fill(), Size.fill(), left);
        leftScroll.scrollTo(keepLeft);
        Box leftPanel = LayoutParts.panel(Box.column(Size.fixed(LEFT_W + 12), Size.fill()));
        leftPanel.child(leftScroll);
        body.child(leftPanel);

        Box right = LayoutParts.panel(Box.column(Size.expand(), Size.fill())).gap(5);
        cardsHost = Box.column(Size.fill(), Size.content()).gap(GAP);
        cardsScroll = LayoutParts.scroll(Size.fill(), Size.expand(), cardsHost);
        cardsScroll.scrollTo(keepCards);
        right.child(cardsScroll);
        shelfTabs = Box.row(Size.fill(), Size.content()).gap(3).align(Align.START, Align.CENTER);
        right.child(shelfTabs);
        shelfList = Box.wrap(Size.fill(), Size.content()).gap(3);
        shelfScroll = LayoutParts.scroll(Size.fill(), Size.fixed(SHELF_H), shelfList);
        shelfScroll.scrollTo(keepShelf);
        right.child(shelfScroll);
        body.child(right);

        prepare();
        refresh();
    }

    void refresh() {
        if (left == null) return;
        fillLeft();
        fillCards();
        fillShelf();
    }

    /** Called every tick: starts generating as soon as the block colours are scanned, then plays a queued showcase. */
    void tick() {
        boolean scanning = BlockColorCache.isScanning();
        if (wasScanning && !scanning) {
            // The colours just arrived: look at the blocks again, make the first cards, redraw (also when there is nothing to choose from)
            contextDirty = true;
            prepare();
            refresh();
        } else if (!bench.hasCards() && !scanning && prepare()) {
            refresh();
        }
        wasScanning = scanning;
        if (pendingShowcase != null && bench.hasCards()) {
            String example = pendingShowcase;
            pendingShowcase = null;
            devShowcase(example);
        }
    }

    // =========================================================================
    // Blocks, stock
    // =========================================================================

    /** The block item of an id, or null when it is empty, unknown or not a block. */
    @Nullable Item itemOf(String id) {
        if (id == null || id.isEmpty()) return null;
        return items.computeIfAbsent(id, i -> {
            ResourceLocation loc = ResourceLocation.tryParse(i);
            Item item = loc == null ? null : BuiltInRegistries.ITEM.getOptional(loc).filter(it -> it instanceof BlockItem).orElse(null);
            return item;
        });
    }

    private int rgbOf(String id) {
        Item item = itemOf(id);
        return item == null ? 0x808080 : BlockColorCache.colorOf(item);
    }

    private String nameOf(String id) {
        Item item = itemOf(id);
        return item == null ? id : item.getDescription().getString();
    }

    private @Nullable Player player() {
        return host.mc().player;
    }

    private PaletteWorkbench.Context buildContext() {
        Map<Item, Integer> colors = BlockColorCache.distinctColors();
        Player player = player();
        BlockPool.Source pool = switch (source) {
            case BUILDING -> BlockPool.Source.ALL_ARCHITECTURAL;
            case CRAFTABLE -> BlockPool.Source.CRAFTABLE;
            case INVENTORY -> BlockPool.Source.AVAILABLE;
        };
        Predicate<Item> allowed = BlockPool.allowed(pool, player);
        List<Swatch> blocks = BlockPool.swatches(BlockPool.filter(colors, null, allowed, false));
        List<Swatch> lights = BlockPool.swatches(BlockPool.filter(colors, null, allowed, true));
        Map<String, Integer> have = null;
        if (survival && player != null) {
            have = new HashMap<>();
            for (var e : BlockPool.availableCounts(player).entrySet()) {
                have.merge(BuiltInRegistries.ITEM.getKey(e.getKey()).toString(), e.getValue(), Integer::sum);
            }
        }
        return new PaletteWorkbench.Context(blocks, lights, this::rgbOf, have, need);
    }

    /** Hands the workbench the current blocks and stock; generates the first six cards when there are none. Returns whether it did. */
    private boolean prepare() {
        BlockColorCache.ensureReady();
        if (BlockColorCache.isScanning()) return false;
        if (contextDirty || !bench.ready()) {
            bench.setContext(buildContext());
            contextDirty = false;
        }
        if (!bench.ready()) {
            note = I18n.get("shapewright.palette.gen.note.empty_pool");
            return false;
        }
        if (!bench.hasCards()) {
            bench.setPurpose(store.purpose(), "first");
            return true;
        }
        return false;
    }

    /** The pool, stock or amount changed: look again and make the cards from the new choice (locks stay). */
    private void settingsChanged() {
        contextDirty = true;
        prepare();
        if (bench.ready()) bench.generateAll("settings");
        refresh();
    }

    // =========================================================================
    // Actions (the controls, and the showcase, run these)
    // =========================================================================

    void choosePurpose(PalettePurpose purpose) {
        store.setPurpose(purpose);
        bench.usePurpose(purpose);
        if (prepare()) {
            // prepare() generated for the new purpose when there were no cards yet
        } else if (bench.ready()) {
            bench.setPurpose(purpose, "purpose:" + purpose.name().toLowerCase());
        }
        note = "";
        refresh();
    }

    void rerollAll() {
        if (!prepare() && bench.ready()) bench.generateAll("all");
        note = bench.lockCount() > 0 ? I18n.get("shapewright.palette.gen.note.rerolled_locked", bench.lockCount()) : "";
        refresh();
    }

    void rerollCard(int card) {
        selectedCard = card;
        if (bench.rerollCard(card, "card:" + (card + 1))) note = "";
        refresh();
    }

    void toggleLock(int card, GenRole role) {
        selectedCard = card;
        if (bench.toggleLock(card, role)) {
            note = bench.card(card).locked(role) ? I18n.get("shapewright.palette.gen.note.locked", I18n.get(role.nameKey())) : "";
        }
        refresh();
    }

    /** Swaps the block for the next similar one that fits the card. */
    void similar(int card, GenRole role) {
        selectedCard = card;
        if (bench.card(card).locked(role)) {
            note = I18n.get("shapewright.palette.gen.note.locked_refused");
        } else {
            String id = bench.replaceSimilar(card, role);
            note = id == null ? I18n.get("shapewright.palette.gen.note.no_similar") : I18n.get("shapewright.palette.gen.note.similar", nameOf(id));
        }
        refresh();
    }

    void variations(int card) {
        selectedCard = 0;
        if (bench.variationsOf(card)) note = I18n.get("shapewright.palette.gen.note.variations", card + 1);
        refresh();
    }

    /** Makes the card the building palette (or the one handed on when picking). */
    void useCard(int card) {
        selectedCard = card;
        List<Item> blocks = new ArrayList<>();
        for (String id : PaletteWorkbench.blockIds(bench.card(card), host.palette().pattern(), mixLights)) {
            Item item = itemOf(id);
            if (item != null) blocks.add(item);
        }
        if (blocks.isEmpty()) return;
        host.applyPalette(host.palette().withSource(BlockPalette.Source.CUSTOM).withCustom(blocks));
        appliedCard = card;
        note = I18n.get(host.picking() ? "shapewright.palette.gen.note.applied_pick" : "shapewright.palette.gen.note.applied", card + 1);
        refresh();
    }

    String[] sendToDesigner(int card) {
        selectedCard = card;
        String[] ids = PaletteWorkbench.floorSlots(bench.card(card));
        if (ids[0].isEmpty()) return ids;
        host.open(new FloorDesignerScreen(host.screen(), host::useDesign).withPalette(ids));
        return ids;
    }

    void toggleFavorite(int card) {
        selectedCard = card;
        Card c = bench.card(card);
        if (c.isEmpty()) return;
        boolean now = store.toggleFavorite(entryName(c), bench.purpose(), c.blocks());
        note = I18n.get(now ? "shapewright.palette.gen.note.favorited" : "shapewright.palette.gen.note.unfavorited");
        refresh();
    }

    void savePreset() {
        Card c = bench.card(selectedCard);
        if (c.isEmpty()) return;
        String name = presetName.strip().isEmpty() ? entryName(c) : presetName.strip();
        store.savePreset(name, bench.purpose(), c.blocks());
        shelf = Shelf.PRESETS;
        note = I18n.get("shapewright.palette.gen.note.saved", name);
        presetName = "";
        refresh();
    }

    void undo() {
        if (bench.undo()) afterHistoryMove();
    }

    void redo() {
        if (bench.redo()) afterHistoryMove();
    }

    void restoreHistory(int index) {
        if (bench.restore(index)) afterHistoryMove();
    }

    private void afterHistoryMove() {
        store.setPurpose(bench.purpose());
        note = "";
        refresh();
    }

    void loadEntry(PaletteGeneratorStore.Entry entry) {
        if (!available(entry)) {
            note = I18n.get("shapewright.palette.gen.note.missing_blocks");
        } else {
            bench.loadCard(selectedCard, entry.blocks(), "load");
            note = I18n.get("shapewright.palette.gen.note.loaded", entry.name(), selectedCard + 1);
        }
        refresh();
    }

    void clearLocks() {
        bench.clearLocks();
        note = "";
        refresh();
    }

    void setSurvival(boolean on) {
        survival = on;
        store.setSurvival(on);
        settingsChanged();
    }

    void setNeed(int value) {
        need = value;
        store.setNeed(value);
        settingsChanged();
    }

    void setSource(PaletteGeneratorStore.Source value) {
        source = value;
        store.setSource(value);
        settingsChanged();
    }

    void swapMissing() {
        int n = bench.swapMissing(selectedCard);
        note = I18n.get(n > 0 ? "shapewright.palette.gen.note.swapped" : "shapewright.palette.gen.note.nothing_to_swap", n);
        refresh();
    }

    /** The blocks of the selected card, for the screen's copy-code button. */
    List<Item> selectedBlocks() {
        List<Item> out = new ArrayList<>();
        for (String id : bench.card(selectedCard).distinctBlocks()) {
            Item item = itemOf(id);
            if (item != null) out.add(item);
        }
        return out;
    }

    void note(String text) {
        note = text;
        refresh();
    }

    private String entryName(Card c) {
        return nameOf(c.block(GenRole.MAIN).isEmpty() ? c.distinctBlocks().getFirst() : c.block(GenRole.MAIN))
                + " · " + I18n.get(bench.purpose().nameKey());
    }

    private boolean available(PaletteGeneratorStore.Entry e) {
        for (String id : e.blocks()) if (!id.isEmpty() && itemOf(id) == null) return false;
        return true;
    }

    // =========================================================================
    // Left column
    // =========================================================================

    private KitButton button(String key, Runnable action) {
        return LayoutParts.button(Component.translatable(key), BTN_H, action);
    }

    private Text muted(Component text, int maxWidth) {
        return LayoutParts.text(text, Role.MUTED).maxWidth(maxWidth);
    }

    private Text heading(String key, int top) {
        Text heading = LayoutParts.heading(I18n.get(key));
        heading.margins(Insets.of(top, 2, 0, 0));
        return heading;
    }

    private void fillLeft() {
        left.clear();
        int inner = LEFT_W - KitScrollbar.SMALL_W - 4;

        left.child(heading("shapewright.palette.gen.purposes", 0));
        PalettePurpose[] all = PalettePurpose.values();
        Box grid = Box.column(Size.fill(), Size.content()).gap(3);
        for (int i = 0; i < all.length; i += 2) {
            Box line = Box.row(Size.fill(), Size.content()).gap(3);
            for (int j = i; j < Math.min(i + 2, all.length); j++) {
                PalettePurpose p = all[j];
                KitButton b = LayoutParts.button(Component.translatable(p.nameKey()), BTN_H, () -> choosePurpose(p))
                        .setSelected(p == bench.purpose());
                line.child(new Widget<>(b, Size.expand(), Size.fixed(BTN_H)).tooltip(Component.translatable(p.descKey())));
            }
            grid.child(line);
        }
        left.child(grid);
        left.child(muted(Component.translatable(bench.purpose().descKey()), inner));

        // Reroll everything, undo, redo
        Box actions = Box.row(Size.fill(), Size.content()).gap(3).align(Align.START, Align.CENTER);
        actions.child(new Widget<>(button("shapewright.palette.gen.reroll_all", this::rerollAll), Size.expand(), Size.fixed(BTN_H))
                .tooltip(Component.translatable("shapewright.palette.gen.reroll_all.description")));
        KitButton undo = LayoutParts.icon(KitSprites.Icon.UNDO, Component.translatable("shapewright.palette.gen.undo"), BTN_H, this::undo);
        undo.active = bench.canUndo();
        KitButton redo = LayoutParts.icon(KitSprites.Icon.REDO, Component.translatable("shapewright.palette.gen.redo"), BTN_H, this::redo);
        redo.active = bench.canRedo();
        actions.child(new Widget<>(undo));
        actions.child(new Widget<>(redo));
        left.child(actions);

        // Locks
        int locks = bench.lockCount();
        Box lockRow = Box.row(Size.fill(), Size.content()).gap(3).align(Align.START, Align.CENTER);
        lockRow.child(muted(locks == 0 ? Component.translatable("shapewright.palette.gen.no_locks")
                : Component.translatable("shapewright.palette.gen.locks", locks), locks == 0 ? inner : inner - 60)
                .tooltip(Component.translatable("shapewright.palette.gen.locks.description")));
        lockRow.child(LayoutParts.space());
        if (locks > 0) lockRow.child(new Widget<>(button("shapewright.palette.gen.clear_locks", this::clearLocks)));
        left.child(lockRow);

        // Where blocks come from, survival
        left.child(LayoutParts.setting("shapewright.palette.gen.source", new Widget<>(LayoutParts.dropdown(76, FIELD_H,
                PaletteGeneratorStore.Source.values(), source, s -> I18n.get(sourceKey(s)), this::setSource))
                .tooltip(Component.translatable("shapewright.palette.gen.source.description"))));
        left.child(LayoutParts.setting("shapewright.palette.gen.survival",
                new Widget<>(new KitSwitch(KitTheme::get, 0, 0, Component.empty(), survival, this::setSurvival))
                        .tooltip(Component.translatable("shapewright.palette.gen.survival.description"))));
        if (survival) {
            left.child(LayoutParts.setting("shapewright.palette.gen.need", new Widget<>(new KitNumericStepper(KitTheme::get, 0, 0,
                    64, 16, need, 1, 2048, 16, 64, v -> {
                        if (v != need) setNeed(v);
                    })).tooltip(Component.translatable("shapewright.palette.gen.need.description"))));
            left.child(LayoutParts.wide(button("shapewright.palette.gen.swap_missing", this::swapMissing))
                    .tooltip(Component.translatable("shapewright.palette.gen.swap_missing.description")));
        }
        left.child(LayoutParts.setting("shapewright.palette.gen.mix_lights",
                new Widget<>(new KitCheckbox(KitTheme::get, 0, 0, Component.empty(), mixLights, on -> mixLights = on))
                        .tooltip(Component.translatable("shapewright.palette.gen.mix_lights.description"))));

        // What the roles are
        left.child(heading("shapewright.palette.gen.roles", 4));
        for (GenRole r : GenRole.values()) {
            left.child(LayoutParts.text(Component.translatable("shapewright.palette.gen.role_line",
                    I18n.get(r.shortKey()), I18n.get(r.nameKey())), Role.TEXT).maxWidth(inner).tooltip(roleTip(r)));
        }

        // What is in use now, and saving
        left.child(heading("shapewright.palette.gen.in_use", 4));
        List<Item> inUse = new ArrayList<>();
        Player player = player();
        for (Item item : player != null ? host.palette().resolve(player) : host.palette().custom()) if (!inUse.contains(item)) inUse.add(item);
        if (inUse.isEmpty()) left.child(muted(Component.translatable("shapewright.palette.gen.in_use.none"), inner));
        else left.child(new BlockStrip(inUse.subList(0, Math.min(inUse.size(), 6))));

        left.child(heading("shapewright.palette.gen.save_heading", 4));
        SearchBox name = new SearchBox(host.font(), 0, 0, inner, FIELD_H, Component.translatable("shapewright.palette.gen.preset_name"));
        name.setMaxLength(40);
        name.setValue(presetName);
        name.setResponder(s -> presetName = s);
        left.child(LayoutParts.wide(name));
        left.child(LayoutParts.wide(LayoutParts.button(
                Component.translatable("shapewright.palette.gen.save_preset", selectedCard + 1), BTN_H, this::savePreset))
                .tooltip(Component.translatable("shapewright.palette.gen.save_preset.description")));

        if (BlockColorCache.isScanning()) {
            left.child(LayoutParts.text(Component.translatable("shapewright.screen.palette_scanning"), Role.ACCENT).maxWidth(inner));
        }
        if (!note.isEmpty()) {
            Text line = LayoutParts.text(Component.literal(note), Role.OK).maxWidth(inner);
            line.margins(Insets.top(2));
            left.child(line);
        }
    }

    private static String sourceKey(PaletteGeneratorStore.Source s) {
        return switch (s) {
            case BUILDING -> "shapewright.palette.source.all_architectural";
            case CRAFTABLE -> "shapewright.palette.source.craftable";
            case INVENTORY -> "shapewright.palette.source.available";
        };
    }

    /** The role's name, what it is and an example, for tooltips. */
    private static Component roleTip(GenRole r) {
        return Component.translatable(r.nameKey()).withStyle(ChatFormatting.BOLD)
                .append(Component.literal("\n")).append(Component.translatable(r.descKey()))
                .append(Component.literal("\n")).append(Component.translatable("shapewright.palette.gen.example", I18n.get(r.exampleKey())).withStyle(ChatFormatting.GRAY));
    }

    // =========================================================================
    // Cards
    // =========================================================================

    private void fillCards() {
        cardsHost.clear();
        if (!bench.hasCards()) {
            String text = BlockColorCache.isScanning() ? I18n.get("shapewright.screen.palette_scanning")
                    : bench.ready() ? "" : I18n.get("shapewright.palette.gen.note.empty_pool");
            Text line = muted(Component.literal(text), 300);
            line.margins(Insets.of(8));
            cardsHost.child(line);
        } else {
            for (int start = 0; start < PaletteWorkbench.CARDS; start += cols) {
                Box line = Box.row(Size.content(), Size.content()).gap(GAP);
                for (int i = start; i < Math.min(start + cols, PaletteWorkbench.CARDS); i++) line.child(card(i));
                cardsHost.child(line);
            }
        }
    }

    private Box card(int i) {
        Box card = Box.column(Size.fixed(cardW), Size.fixed(cardH)).gap(2);
        card.padding(Insets.of(3));
        card.surface((g, x, y, w, h) -> {
            KitUi.inset(g, x, y, w, h);
            if (i == selectedCard) KitUi.tileRing(g, x, y, w, h, true, false);
        });
        int previewH = cardH - 6 - 2 * 2 - SLOT_ROW_H - ACTION_H;
        card.child(new CardPreview(i, previewH));
        card.child(new CardSlots(i));

        Box actions = Box.row(Size.fill(), Size.fixed(ACTION_H)).gap(2).align(Align.START, Align.CENTER);
        actions.child(new Widget<>(LayoutParts.button(Component.translatable("shapewright.palette.gen.card.use"), ACTION_H,
                () -> useCard(i)), Size.expand(), Size.fixed(ACTION_H))
                .tooltip(Component.translatable("shapewright.palette.gen.card.use.description")));
        actions.child(icon(KitSprites.Icon.DICE, "shapewright.palette.gen.card.reroll", () -> rerollCard(i)));
        boolean fav = store.isFavorite(bench.card(i).blocks());
        actions.child(icon(fav ? KitSprites.Icon.STAR : KitSprites.Icon.STAR_OUTLINE,
                fav ? "shapewright.palette.gen.card.unfavorite" : "shapewright.palette.gen.card.favorite", () -> toggleFavorite(i)));
        actions.child(icon(KitSprites.Icon.SLIDERS, "shapewright.palette.gen.card.variations", () -> variations(i)));
        actions.child(icon(KitSprites.Icon.ARROW_RIGHT, "shapewright.palette.gen.card.designer", () -> sendToDesigner(i)));
        card.child(actions);
        return card;
    }

    private Node icon(KitSprites.Icon icon, String key, Runnable action) {
        return new Widget<>(LayoutParts.icon(icon, Component.translatable(key), ACTION_H, action));
    }

    /** The block state a role is drawn with: its block, else the role's stand-in (no light: the accent, then the main block). */
    private @Nullable BlockState[] states(Card card) {
        BlockState[] out = new BlockState[GenRole.COUNT];
        for (GenRole r : GenRole.values()) {
            GenRole from = r;
            Item item = itemOf(card.block(from));
            while (item == null && from != GenRole.MAIN) {
                from = from.fallback();
                item = itemOf(card.block(from));
            }
            if (item instanceof BlockItem bi) out[r.ordinal()] = bi.getBlock().defaultBlockState();
        }
        return out;
    }

    private List<Component> wrap(String text, int width) {
        List<Component> out = new ArrayList<>();
        for (FormattedText line : host.font().getSplitter().splitLines(text, width, Style.EMPTY)) out.add(Component.literal(line.getString()));
        return out;
    }

    private List<Component> slotTip(int card, GenRole role) {
        Card c = bench.card(card);
        String id = c.block(role);
        List<Component> tip = new ArrayList<>();
        tip.add(Component.translatable(role.nameKey()).withStyle(ChatFormatting.BOLD));
        for (Component line : wrap(I18n.get(role.descKey()), 170)) tip.add(line);
        for (Component line : wrap(I18n.get("shapewright.palette.gen.example", I18n.get(role.exampleKey())), 170)) tip.add(line.copy().withStyle(ChatFormatting.GRAY));
        if (id.isEmpty()) {
            tip.add(Component.translatable("shapewright.palette.gen.slot.empty").withStyle(ChatFormatting.RED));
            return tip;
        }
        tip.add(Component.empty());
        tip.add(Component.literal(nameOf(id)).withStyle(ChatFormatting.WHITE)
                .append(Component.literal(c.locked(role) ? "  " + I18n.get("shapewright.palette.gen.slot.locked") : "").withStyle(ChatFormatting.YELLOW)));
        PaletteWorkbench.Context ctx = bench.context();
        if (ctx.survival()) {
            int have = ctx.stockOf(id);
            tip.add(Component.translatable("shapewright.palette.gen.slot.stock", have, need)
                    .withStyle(have >= need ? ChatFormatting.GREEN : have > 0 ? ChatFormatting.GOLD : ChatFormatting.RED));
        }
        tip.add(Component.empty());
        tip.add(Component.translatable("shapewright.palette.gen.slot.hint_swap").withStyle(ChatFormatting.DARK_GRAY));
        tip.add(Component.translatable("shapewright.palette.gen.slot.hint_lock").withStyle(ChatFormatting.DARK_GRAY));
        return tip;
    }

    /** One card's miniature wall and floor. Click selects the card; drag turns all six. */
    private final class CardPreview extends Node {
        private final int card;

        CardPreview(int card, int height) {
            super(Size.fill(), Size.fixed(height));
            this.card = card;
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            KitUi.cutout(g, x(), y(), width(), height());
            Card c = bench.card(card);
            if (c.isEmpty()) return;
            PaletteScenePreview.render(g, states(c), x() + 1, y() + 1, width() - 2, height() - 2, yaw, pitch);
            Font font = host.font();
            g.drawString(font, Integer.toString(card + 1), x() + 3, y() + 3, CUTOUT_TEXT, false);
            if (card == appliedCard) {
                String text = I18n.get("shapewright.palette.gen.card.in_use");
                g.drawString(font, text, x() + width() - font.width(text) - 3, y() + 3, CUTOUT_OK, false);
            }
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (selectedCard != card) {
                selectedCard = card;
                // Only the controls that name the selected palette: the cards stay, so a drag keeps its node
                selectionChanged = true;
            }
            return true;
        }

        @Override
        public void mouseReleased(double mouseX, double mouseY, int button) {
            if (selectionChanged) {
                selectionChanged = false;
                fillLeft();
                fillShelf();
            }
        }

        @Override
        public void mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            yaw += (float) dragX * 0.9f;
            pitch = Math.max(-10, Math.min(80, pitch + (float) dragY * 0.6f));
        }
    }

    /** The six blocks of a card in slots: click swaps for a similar one, the lock corner (or a right click) locks. */
    private final class CardSlots extends Node {
        private final int card;

        CardSlots(int card) {
            super(Size.fill(), Size.fixed(SLOT_ROW_H));
            this.card = card;
        }

        private int gap() {
            return Math.max(1, Math.min(6, (width() - GenRole.COUNT * SLOT) / (GenRole.COUNT - 1)));
        }

        private int offset() {
            int total = GenRole.COUNT * SLOT + (GenRole.COUNT - 1) * gap();
            return Math.max(0, (width() - total) / 2);
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            GuiKitTheme theme = KitTheme.get();
            Font font = host.font();
            Card c = bench.card(card);
            PaletteWorkbench.Context ctx = bench.context();
            int step = SLOT + gap();
            for (GenRole r : GenRole.values()) {
                int sx = x() + offset() + r.ordinal() * step, sy = y() + 1;
                String id = c.block(r);
                boolean locked = c.locked(r);
                boolean hovered = mouseX >= sx && mouseX < sx + SLOT && mouseY >= sy && mouseY < sy + SLOT;
                KitSprites.drawSlot(g, theme, sx, sy);
                Item item = itemOf(id);
                if (item != null) g.renderItem(new ItemStack(item), sx + 1, sy + 1);
                KitUi.tileRing(g, sx, sy, SLOT, SLOT, locked, hovered);
                // Stock: a thin bar along the bottom, full and green when affordable
                if (ctx.survival() && !id.isEmpty()) {
                    double ratio = Math.min(1, (double) ctx.stockOf(id) / Math.max(1, need));
                    int len = (int) Math.round((SLOT - 4) * ratio);
                    g.fill(sx + 2, sy + SLOT - 3, sx + SLOT - 2, sy + SLOT - 2, (0x80 << 24) | (theme.panelBg & 0xFFFFFF));
                    if (len > 0) g.fill(sx + 2, sy + SLOT - 3, sx + 2 + len, sy + SLOT - 2, ratio >= 1 ? KitUi.color(Role.OK) : KitUi.color(Role.ERROR));
                }
                // The role's letter and the lock sit above the item (items draw up to z 150 and a little more)
                var pose = g.pose();
                pose.pushPose();
                pose.translate(0, 0, 250);
                if (!id.isEmpty()) {
                    pose.pushPose();
                    pose.translate(sx + 2, sy + SLOT - 8, 0);
                    pose.scale(0.5f, 0.5f, 1);
                    g.drawString(font, I18n.get(r.shortKey()), 0, 0, theme.text, false);
                    pose.popPose();
                    if (locked) g.fill(sx + SLOT - 8, sy + 1, sx + SLOT - 1, sy + 8, (0xD0 << 24) | (theme.panelBg & 0xFFFFFF));
                    KitSprites.drawIcon(g, theme, locked ? KitSprites.Icon.LOCK : KitSprites.Icon.UNLOCK, sx + SLOT - 8.5f, sy + 0.5f, 0.5f,
                            locked ? theme.text : (0x90 << 24) | (theme.text & 0xFFFFFF));
                }
                pose.popPose();
                if (hovered && hovered()) {
                    List<Component> tip = slotTip(card, r);
                    host.tooltip(gg -> gg.renderComponentTooltip(host.font(), tip, mouseX, mouseY));
                }
            }
        }

        private int slotAt(double mouseX) {
            int step = SLOT + gap();
            double rel = mouseX - offset();
            int i = (int) Math.floor(rel / step);
            if (rel < 0 || i < 0 || i >= GenRole.COUNT || rel - (double) i * step >= SLOT) return -1;
            return i;
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            double px = mouseX - x(), py = mouseY - y();
            int i = slotAt(px);
            if (i < 0 || py < 1 || py >= 1 + SLOT) return false;
            GenRole r = GenRole.values()[i];
            double inSlotX = px - offset() - (double) i * (SLOT + gap());
            boolean lockCorner = inSlotX >= SLOT - 9 && py - 1 < 9;
            if (button == 1 || lockCorner) toggleLock(card, r);
            else if (button == 0) similar(card, r);
            else return false;
            return true;
        }
    }

    // =========================================================================
    // Shelf: history, favorites, saved presets
    // =========================================================================

    private void fillShelf() {
        shelfTabs.clear();
        List<Component> labels = List.of(
                Component.translatable("shapewright.palette.gen.shelf.history", bench.history().size()),
                Component.translatable("shapewright.palette.gen.shelf.favorites", store.favorites().size()),
                Component.translatable("shapewright.palette.gen.shelf.presets", store.presets().size()));
        shelfTabs.child(new Widget<>(new KitSegmentedControl(KitTheme::get, 0, 0,
                KitSegmentedControl.preferredWidth(host.font(), labels, null), 16, labels, shelf.ordinal(), i -> {
                    Shelf picked = Shelf.values()[i];
                    if (picked != shelf) {
                        shelf = picked;
                        fillShelf();
                    }
                })));

        shelfList.clear();
        switch (shelf) {
            case HISTORY -> {
                List<PaletteWorkbench.Snapshot> history = bench.history();
                if (history.isEmpty()) shelfList.child(LayoutParts.text(Component.translatable("shapewright.palette.gen.shelf.history.empty"), Role.MUTED));
                for (int i = history.size() - 1; i >= 0; i--) {
                    PaletteWorkbench.Snapshot s = history.get(i);
                    List<String> mains = new ArrayList<>();
                    for (Card c : s.cards()) mains.add(c.block(GenRole.MAIN));
                    int index = i;
                    boolean current = s.cards().equals(bench.cards());
                    shelfList.child(new Chip(mains, historyLabel(s), List.of(Component.literal(historyLabel(s)),
                            Component.translatable("shapewright.palette.gen.shelf.history.chip").withStyle(ChatFormatting.GRAY)),
                            true, current, () -> restoreHistory(index), null));
                }
            }
            case FAVORITES -> {
                List<PaletteGeneratorStore.Entry> favorites = store.favorites();
                if (favorites.isEmpty()) shelfList.child(LayoutParts.text(Component.translatable("shapewright.palette.gen.shelf.favorites.empty"), Role.MUTED));
                for (int i = 0; i < favorites.size(); i++) {
                    int index = i;
                    PaletteGeneratorStore.Entry e = favorites.get(i);
                    shelfList.child(entryChip(e, () -> loadEntry(e), () -> {
                        store.deleteFavorite(index);
                        refresh();
                    }));
                }
            }
            case PRESETS -> {
                List<PaletteGeneratorStore.Entry> presets = store.presets();
                if (presets.isEmpty()) shelfList.child(LayoutParts.text(Component.translatable("shapewright.palette.gen.shelf.presets.empty"), Role.MUTED));
                for (int i = 0; i < presets.size(); i++) {
                    int index = i;
                    PaletteGeneratorStore.Entry e = presets.get(i);
                    shelfList.child(entryChip(e, () -> loadEntry(e), () -> {
                        store.deletePreset(index);
                        refresh();
                    }));
                }
            }
        }
    }

    private Chip entryChip(PaletteGeneratorStore.Entry e, Runnable load, Runnable delete) {
        List<Component> tip = new ArrayList<>();
        tip.add(Component.literal(e.name()).withStyle(ChatFormatting.BOLD));
        tip.add(Component.translatable(e.purpose().nameKey()).withStyle(ChatFormatting.GRAY));
        for (GenRole r : GenRole.values()) {
            if (e.blocks().get(r.ordinal()).isEmpty()) continue;
            tip.add(Component.translatable("shapewright.palette.gen.shelf.chip.line", I18n.get(r.nameKey()), nameOf(e.blocks().get(r.ordinal()))));
        }
        boolean ok = available(e);
        if (!ok) tip.add(Component.translatable("shapewright.palette.gen.note.missing_blocks").withStyle(ChatFormatting.RED));
        tip.add(Component.translatable("shapewright.palette.gen.shelf.chip.hint").withStyle(ChatFormatting.DARK_GRAY));
        List<String> colors = new ArrayList<>(e.blocks());
        return new Chip(colors, e.name(), tip, ok, false, load, delete);
    }

    private String historyLabel(PaletteWorkbench.Snapshot s) {
        String raw = s.label();
        String purpose = I18n.get(s.purpose().nameKey());
        if (raw.startsWith("purpose:")) return I18n.get("shapewright.palette.gen.history.purpose", purpose);
        if (raw.startsWith("card:")) return I18n.get("shapewright.palette.gen.history.card", raw.substring(5), purpose);
        if (raw.startsWith("similar:")) {
            return I18n.get("shapewright.palette.gen.history.similar", I18n.get("shapewright.palette.gen.role." + raw.substring(8)));
        }
        return switch (raw) {
            case "all" -> I18n.get("shapewright.palette.gen.history.all", purpose);
            case "variations" -> I18n.get("shapewright.palette.gen.history.variations");
            case "swap_missing" -> I18n.get("shapewright.palette.gen.history.swap_missing");
            case "load" -> I18n.get("shapewright.palette.gen.history.load");
            case "settings" -> I18n.get("shapewright.palette.gen.history.settings", purpose);
            default -> I18n.get("shapewright.palette.gen.history.first", purpose);
        };
    }

    /** A saved palette or history step: its colours, a name; left click loads, right click deletes (favorites and presets). */
    private final class Chip extends Node {
        private final List<String> ids;
        private final String label;
        private final List<Component> tip;
        private final boolean enabled, marked;
        private final Runnable click;
        private final @Nullable Runnable delete;

        Chip(List<String> ids, String label, List<Component> tip, boolean enabled, boolean marked, Runnable click, @Nullable Runnable delete) {
            this.ids = ids;
            this.label = label;
            this.tip = tip;
            this.enabled = enabled;
            this.marked = marked;
            this.click = click;
            this.delete = delete;
            sizing(Size.fixed(CHIP_W), Size.fixed(CHIP_H));
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = x(), y = y(), width = width(), height = height();
            KitUi.row(g, x, y, width, height, hovered() && enabled, marked);
            int sx = x + 3;
            for (String id : ids) {
                if (id.isEmpty()) continue;
                g.fill(sx, y + 4, sx + 6, y + height - 4, 0xFF000000 | (enabled ? rgbOf(id) : 0x606060));
                sx += 7;
            }
            Font font = host.font();
            int textX = x + 3 + GenRole.COUNT * 7 + 3;
            String shown = font.plainSubstrByWidth(label, x + width - 3 - textX);
            g.drawString(font, shown, textX, y + (height - 8) / 2, enabled ? KitText.rowText(marked) : KitText.rowMuted(marked), false);
            if (hovered()) host.tooltip(gg -> gg.renderComponentTooltip(host.font(), tip, mouseX, mouseY));
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (button == 0) {
                click.run();
                return true;
            }
            if (button == 1 && delete != null) {
                delete.run();
                return true;
            }
            return false;
        }
    }

    /** A few blocks in slots, with the item tooltip of the one under the mouse. */
    private final class BlockStrip extends Node {
        private final List<Item> blocks;

        BlockStrip(List<Item> blocks) {
            super(Size.fixed(Math.max(1, blocks.size()) * (SLOT + 1)), Size.fixed(SLOT + 1));
            this.blocks = blocks;
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            for (int i = 0; i < blocks.size(); i++) {
                int sx = x() + i * (SLOT + 1), y = y();
                KitSprites.drawSlot(g, KitTheme.get(), sx, y);
                Item item = blocks.get(i);
                g.renderItem(new ItemStack(item), sx + 1, y + 1);
                if (hovered() && mouseX >= sx && mouseX < sx + SLOT && mouseY >= y && mouseY < y + SLOT) {
                    host.tooltip(gg -> gg.renderTooltip(host.font(), new ItemStack(item), mouseX, mouseY));
                }
            }
        }
    }

    // =========================================================================
    // Showcase (the parent's rig tests drive the real controls through these)
    // =========================================================================

    /**
     * Runs a scripted walk through the real controls so a screenshot shows the result: {@code basic} (a purpose and its
     * six cards), {@code locked} (locks held through rerolls), {@code similar} (swapping for similar blocks),
     * {@code survival} (stock prioritised), {@code favorites} (starred cards, a saved preset, the shelf).
     * Waits for the block colours when they are still being scanned.
     */
    void devShowcase(String example) {
        if (!bench.hasCards() && !prepare()) {
            pendingShowcase = example;
            return;
        }
        switch (example) {
            case "locked" -> {
                choosePurpose(PalettePurpose.MEDIEVAL);
                toggleLock(0, GenRole.MAIN);
                toggleLock(0, GenRole.TRIM);
                toggleLock(1, GenRole.FOUNDATION);
                toggleLock(2, GenRole.ACCENT);
                rerollAll();
                rerollAll();
                selectedCard = 0;
            }
            case "similar" -> {
                choosePurpose(PalettePurpose.FANTASY);
                similar(0, GenRole.MAIN);
                similar(0, GenRole.ACCENT);
                similar(0, GenRole.TRIM);
                similar(1, GenRole.SECONDARY);
                selectedCard = 0;
            }
            case "survival" -> {
                choosePurpose(PalettePurpose.INDUSTRIAL);
                setNeed(32);
                setSurvival(true);
                swapMissing();
            }
            case "favorites" -> {
                choosePurpose(PalettePurpose.NATURAL);
                toggleFavorite(0);
                toggleFavorite(2);
                selectedCard = 1;
                presetName = "Showcase preset";
                savePreset();
                shelf = Shelf.FAVORITES;
                rerollCard(3);
                refresh();
            }
            default -> {
                choosePurpose(PalettePurpose.CASTLE);
                selectedCard = 0;
                refresh();
            }
        }
    }
}
