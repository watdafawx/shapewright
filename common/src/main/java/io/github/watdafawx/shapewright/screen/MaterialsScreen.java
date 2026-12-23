package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitScrollbar;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.CellButton;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.Label;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;

import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftOutcome;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftRequest;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftResult;
import io.github.watdafawx.shapewright.compat.create.CreateClipboard;
import io.github.watdafawx.shapewright.compat.jei.JeiBookmarks;
import io.github.watdafawx.shapewright.network.AE2CraftResultS2CPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.QueryAE2CountC2SPacket;
import io.github.watdafawx.shapewright.network.RequestAE2CraftC2SPacket;
import io.github.watdafawx.shapewright.network.WriteClipboardC2SPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.InventoryHelper;
import io.github.watdafawx.shapewright.utilities.ItemQuery;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * What a build needs: each block, how many, how many the player carries, how many their AE2 network
 * holds (with a linked wireless terminal), what is still missing, per-block substitution (Swap),
 * and buttons to request AE2 autocrafting for missing items.
 */
public class MaterialsScreen extends Screen implements KitScaled {

    private static final int ROW_H = 20, COL_W = 58;
    private static final int REFRESH_PER_TICK = 10;
    private static final int CRAFT_BTN_W = 46, SWAP_BTN_W = 36, BTN_H = 14, BTN_GAP = 4;
    /** Kept free right of the headings, where the list has its scrollbar. */
    private static final int BAR_PAD = KitScrollbar.SMALL_W + 1;

    /** Hook into the parent screen for live schematic block substitution. */
    public interface Substitutor {
        Map<String, String> substitutions();
        void setSubstitutions(Map<String, String> substitutions);
        Map<Item, Integer> recomputeRequired();
        /** Schematic blocks this game doesn't have, id → count; each can be given a block to build instead. */
        default Map<String, Integer> unknownBlocks() { return Map.of(); }
    }

    private final Screen parent;
    private final @Nullable Substitutor substitutor;
    private List<Map.Entry<Item, Integer>> rows;
    /** Listed above {@link #rows}: blocks this game doesn't have, the most used first. */
    private List<Map.Entry<String, Integer>> unknown = List.of();
    private int total;
    /** What of {@link #unknown} and {@link #rows} the search leaves: the list on screen. */
    private List<Map.Entry<String, Integer>> shownUnknown = List.of();
    private List<Map.Entry<Item, Integer>> shownRows = List.of();
    private String query = "";
    private final Set<Item> pendingCrafts = new HashSet<>();
    private Box list;
    private Scroll listScroll;
    /** The item under the mouse, for its tooltip. */
    private @Nullable ItemStack hoveredStack;
    /** Next row to refresh from the network; see {@link #tick()}. */
    private int refreshRow = 0;
    private @Nullable Button craftAllButton;
    private @Nullable Button resetSwapsButton;
    private @Nullable Button bookmarkButton;
    private @Nullable Button clipboardButton;
    private int ticks = 0;
    private @Nullable String statusText;
    private Role statusRole = Role.OK;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "materials", 660, 420);

    /** @param required block item → count; blocks without a known item are passed as null keys and skipped */
    public MaterialsScreen(Screen parent, Map<Item, Integer> required) {
        this(parent, required, null);
    }

    /** @param substitutor optional hook enabling per-row block substitution when viewing a schematic's blocks */
    public MaterialsScreen(Screen parent, Map<Item, Integer> required, @Nullable Substitutor substitutor) {
        super(Component.translatable("shapewright.screen.materials"));
        this.parent = parent;
        this.substitutor = substitutor;
        setRows(required);
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    private void setRows(Map<Item, Integer> required) {
        this.rows = new ArrayList<>(required.entrySet());
        this.rows.sort(Map.Entry.<Item, Integer>comparingByValue().reversed());
        this.total = required.values().stream().mapToInt(Integer::intValue).sum();
        if (substitutor != null) {
            this.unknown = new ArrayList<>(substitutor.unknownBlocks().entrySet());
            this.unknown.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
        }
        filter();
    }

    private void filter() {
        ItemQuery typed = ItemQuery.parse(query);
        shownRows = rows.stream().filter(e -> e.getKey() != null && BlockSearch.matches(typed, e.getKey())).toList();
        shownUnknown = typed.isEmpty() ? unknown : unknown.stream()
                .filter(e -> typed.matches(field -> (MissingBlocks.name(e.getKey()) + "\n" + e.getKey())
                        .toLowerCase(Locale.ROOT))).toList();
        if (list != null) fillList();
    }

    private void openReplacePicker(String id) {
        if (minecraft == null) return;
        minecraft.setScreen(BlockPickerScreen.everyBlock(this,
                Component.translatable("shapewright.screen.materials_swap_title", MissingBlocks.name(id)),
                MissingBlocks.search(id), picked -> replaceUnknown(id, picked)));
    }

    private void replaceUnknown(String id, @Nullable Item picked) {
        if (substitutor == null) return;
        TreeMap<String, String> next = new TreeMap<>(substitutor.substitutions());
        if (picked == null) next.remove(id);
        else if (picked instanceof BlockItem item) {
            next.put(id, BuiltInRegistries.BLOCK.getKey(ShapeMaterials.wallForm(id, item.getBlock())).toString());
        }
        substitutor.setSubstitutions(next);
        setRows(substitutor.recomputeRequired());
        queryAllRows();
        updateResetSwapsButton();
    }

    /** Called on the client when {@link AE2CraftResultS2CPacket} arrives. */
    public static void receiveCraftResults(AE2CraftResultS2CPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof MaterialsScreen screen) {
            screen.onCraftResults(packet.results(), packet.restock());
        }
    }

    private boolean isCreative() {
        return minecraft != null && minecraft.player != null && minecraft.player.isCreative();
    }

    private boolean hasAe2() {
        return minecraft != null && minecraft.player != null && AE2Integration.hasLinkedTerminal(minecraft.player);
    }

    private boolean canSwap() {
        return substitutor != null;
    }

    @Override
    protected void init() {
        list = null; // the layout fills a new one
        listScroll = null;
        boolean showCraft = hasAe2() && !isCreative();
        boolean showSwap = canSwap();
        int maxW = showCraft && showSwap ? 610 : (showCraft || showSwap ? 560 : 520);
        ResizableBox box = LayoutParts.window("materials", maxW, 400, 380, 150);
        box.gap(4).surface(KitUi::panel).padding(Insets.of(5, 6, 6, 6));
        box.content(this::fill);
        Box root = Box.column(Size.fill(), Size.fill()).align(Box.Align.CENTER, Box.Align.CENTER);
        root.surface(KitUi::backdrop);
        root.child(box);
        addRenderableWidget(LayoutParts.view(this, root));
        if (showCraft) queryAllRows();
        // Their counts depend on what the network holds
        else if (clipboardButton != null || bookmarkButton != null) queryAllRows();
        updateResetSwapsButton();
        updateExportButtons();
    }

    /** The window's contents, {@code innerW} wide; run again whenever its size changes. */
    private void fill(Box box, int innerW, int innerH) {
        boolean ae2 = hasAe2(), creative = isCreative();
        boolean showCraft = ae2 && !creative;
        boolean showSwap = canSwap();
        double keepScroll = listScroll != null ? listScroll.offset() : 0;

        // Title and search, with the list-export buttons at the right, where there is room
        Box header = Box.row(Size.fill(), Size.content()).gap(4).align(Box.Align.START, Box.Align.CENTER);
        header.child(LayoutParts.text(title, Role.TEXT).margins(Insets.horizontal(2)));
        int used = font.width(title) + 4 + 16 + 4;
        clipboardButton = null;
        bookmarkButton = null;
        if (JeiBookmarks.isAvailable()) {
            bookmarkButton = LayoutParts.button(Component.translatable("shapewright.screen.materials_bookmark_empty"), 128, 16,
                    this::toggleBookmarks);
            used += 128 + 4;
        }
        if (CreateClipboard.isAvailable()) {
            clipboardButton = LayoutParts.button(Component.translatable("shapewright.screen.materials_clipboard"), 80, 16,
                    this::writeClipboard);
            clipboardButton.setTooltip(Tooltip.create(Component.translatable("shapewright.screen.materials_clipboard_tip")));
            used += 80 + 4;
        }
        SearchBox search = new SearchBox(font, 0, 0, Math.max(60, Math.min(170, innerW - used - 8)), 16,
                Component.translatable("shapewright.screen.palette_search")).explainSyntax();
        search.setValue(query);
        search.setResponder(text -> {
            query = text;
            if (listScroll != null) listScroll.scrollTo(0);
            filter();
        });
        header.child(new Widget<>(search));
        header.child(LayoutParts.space());
        if (bookmarkButton != null) header.child(new Widget<>(bookmarkButton));
        if (clipboardButton != null) header.child(new Widget<>(clipboardButton));
        header.child(LayoutParts.cog(this, SCALE));
        box.child(header);

        Box totals = Box.row(Size.fill(), Size.content()).gap(6);
        totals.padding(Insets.horizontal(2));
        String sum = I18n.get("shapewright.screen.materials_total", total, rows.size());
        totals.child(new Label(Size.fixed(font.width(sum)), () -> sum, KitText::secondary));
        totals.child(new Label(Size.expand(), this::absentText, () -> KitUi.theme().accentGold));
        if (creative) {
            String text = I18n.get("shapewright.screen.materials_creative");
            totals.child(new Label(Size.fixed(font.width(text)), () -> text, () -> KitUi.theme().accentGreen));
        } else {
            Label status = new Label(Size.fill(55), () -> statusText == null ? "" : statusText, () -> KitUi.color(statusRole));
            totals.child(status);
        }
        box.child(totals);
        Node divider = new Node(Size.fill(), Size.fixed(2));
        divider.surface((g, x, y, w, h) -> KitUi.divider(g, x, y, w));
        box.child(divider);

        // Columns: block | needed | carried | AE2 | missing [| swap] [| craft]
        Box headings = Box.row(Size.fill(), Size.content()).gap(BTN_GAP);
        headings.padding(Insets.of(0, 0, 4, 4 + BAR_PAD));
        headings.child(heading(Size.expand(), I18n.get("shapewright.screen.materials_block")));
        headings.child(heading(Size.fixed(COL_W), I18n.get("shapewright.screen.materials_needed")));
        headings.child(heading(Size.fixed(COL_W), I18n.get("shapewright.screen.materials_have")));
        if (ae2) headings.child(heading(Size.fixed(COL_W), "AE2"));
        headings.child(heading(Size.fixed(COL_W), I18n.get("shapewright.screen.materials_missing")));
        if (showSwap) headings.child(heading(Size.fixed(SWAP_BTN_W), I18n.get("shapewright.screen.materials_swap")));
        if (showCraft) headings.child(heading(Size.fixed(CRAFT_BTN_W), I18n.get("shapewright.screen.materials_craft")));
        box.child(headings);

        list = Box.column(Size.fill(), Size.content());
        listScroll = LayoutParts.scroll(Size.fill(), Size.fill(), list);
        listScroll.step(ROW_H * 3);
        listScroll.id("materials-list");
        Box well = Box.column(Size.fill(), Size.expand());
        well.surface(KitUi::inset).padding(Insets.of(2));
        well.child(listScroll);
        box.child(well);

        Box bottom = Box.row(Size.fill(), Size.content()).gap(4).align(Box.Align.END, Box.Align.CENTER);
        craftAllButton = null;
        resetSwapsButton = null;
        if (showSwap) {
            resetSwapsButton = LayoutParts.button(Component.translatable("shapewright.screen.materials_reset_swaps_empty"), 92, 18,
                    this::resetSubstitutions);
            bottom.child(new Widget<>(resetSwapsButton));
        }
        if (showCraft) {
            craftAllButton = LayoutParts.button(Component.translatable("shapewright.screen.materials_craft_all_empty"), 114, 18,
                    this::requestAllMissing);
            craftAllButton.active = false;
            bottom.child(new Widget<>(craftAllButton));
        }
        bottom.child(LayoutParts.place(Component.translatable("gui.done"), 70, 18, this::onClose));
        box.child(bottom);

        fillList();
        listScroll.scrollTo(keepScroll);
    }

    private Label heading(Size width, String text) {
        return new Label(width, () -> text, KitText::secondary);
    }

    private String absentText() {
        int absent = 0;
        Map<String, String> chosen = substitutor == null ? Map.of() : substitutor.substitutions();
        for (var e : unknown) if (!chosen.containsKey(e.getKey())) absent += e.getValue();
        return absent > 0 ? "·  " + I18n.get("shapewright.screen.missing_blocks", absent) : "";
    }

    private void fillList() {
        list.clear();
        int index = 0;
        for (var e : shownUnknown) {
            list.child(unknownRow(index, e.getKey(), e.getValue()));
            index++;
        }
        for (var e : shownRows) {
            list.child(itemRow(index, e.getKey(), e.getValue()));
            index++;
        }
    }

    private Box row(int index) {
        Box row = Box.row(Size.fill(), Size.fixed(ROW_H)).gap(BTN_GAP).align(Box.Align.START, Box.Align.CENTER);
        row.padding(Insets.horizontal(2));
        row.surface((g, x, y, w, h) -> g.fill(x, y, x + w, y + h, index % 2 == 1 ? KitUi.theme().rowHoverFill : KitUi.theme().rowFill));
        return row;
    }

    /** The block's picture and name; hovering the picture shows the item's tooltip. */
    private Box blockCell(Supplier<ItemStack> stack, Supplier<String> name, IntSupplier color) {
        Box cell = Box.row(Size.expand(), Size.content()).gap(4).align(Box.Align.START, Box.Align.CENTER);
        cell.child(new Node(Size.fixed(16), Size.fixed(16)) {
            @Override
            protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
                ItemStack now = stack.get();
                g.renderItem(now, x(), y());
                if (hovered() && mouseX >= 0) hoveredStack = now;
            }
        });
        cell.child(new Label(Size.expand(), name, color));
        return cell;
    }

    private Node unknownRow(int index, String id, int count) {
        boolean showCraft = hasAe2() && !isCreative();
        Box row = row(index);
        Supplier<@Nullable Block> chosen = () -> {
            String to = substitutor == null ? null : substitutor.substitutions().get(id);
            ResourceLocation key = to == null ? null : ResourceLocation.tryParse(to);
            return key == null ? null : BuiltInRegistries.BLOCK.getOptional(key).orElse(null);
        };
        Block block = chosen.get();
        ItemStack stack = new ItemStack(block == null || block.asItem() == Items.AIR ? Items.BARRIER : block.asItem());
        Box cell = blockCell(() -> stack, () -> MissingBlocks.name(id),
                () -> block == null ? KitUi.theme().rowAccentGold : KitText.rowText());
        cell.tooltip(Component.translatable("shapewright.screen.materials_not_in_game_tip", id));
        row.child(cell);
        row.child(new Label(Size.fixed(COL_W), () -> amount(count), KitText::rowText));
        // What stands in for it, across the columns that have no number for a block the game lacks
        String state = block == null ? I18n.get("shapewright.screen.materials_not_in_game") : "-> " + block.getName().getString();
        int across = (hasAe2() ? 3 : 2) * COL_W + (hasAe2() ? 2 : 1) * BTN_GAP;
        row.child(new Label(Size.fixed(across), () -> state,
                () -> block == null ? KitUi.theme().rowAccentGold : KitUi.theme().rowAccentGreen));
        CellButton swap = new CellButton(KitTheme::get, SWAP_BTN_W, BTN_H, () -> CellButton.Face.button(
                I18n.get("shapewright.screen.materials_swap"), block != null,
                Component.translatable("shapewright.screen.materials_not_in_game_tip", id)), () -> openReplacePicker(id));
        swap.id("swap-" + index);
        row.child(swap);
        if (showCraft) row.child(new Node(Size.fixed(CRAFT_BTN_W), Size.fixed(0)));
        return row;
    }

    private Node itemRow(int index, Item item, int needed) {
        boolean ae2 = hasAe2(), creative = isCreative();
        boolean showCraft = ae2 && !creative;
        ItemStack stack = new ItemStack(item);
        IntSupplier have = () -> minecraft != null && minecraft.player != null
                ? InventoryHelper.findTotalItemsInInventory(minecraft.player, item) : 0;
        IntSupplier net = () -> ae2 ? Math.max(0, AE2Integration.getCachedCount(item)) : 0;
        IntSupplier missing = () -> creative ? 0 : Math.max(0, needed - have.getAsInt() - net.getAsInt());
        Box row = row(index);
        String name = stack.getHoverName().getString();
        row.child(blockCell(() -> stack, () -> name, KitText::rowText));
        row.child(new Label(Size.fixed(COL_W), () -> amount(needed), KitText::rowText));
        row.child(new Label(Size.fixed(COL_W), () -> amount(have.getAsInt()),
                () -> have.getAsInt() >= needed ? KitUi.theme().rowAccentGreen : KitText.rowText()));
        if (ae2) {
            row.child(new Label(Size.fixed(COL_W), () -> {
                if (AE2Integration.shouldQueryCount(item)) PacketHandler.sendToServer(new QueryAE2CountC2SPacket(item));
                return amount(net.getAsInt());
            }, () -> KitUi.theme().accentBlue));
        }
        row.child(new Label(Size.fixed(COL_W), () -> missing.getAsInt() == 0 ? "✔" : amount(missing.getAsInt()),
                () -> missing.getAsInt() == 0 ? KitUi.theme().rowAccentGreen : KitUi.theme().error));
        if (canSwap()) {
            if (item instanceof BlockItem bi) {
                String blockId = BuiltInRegistries.BLOCK.getKey(bi.getBlock()).toString();
                CellButton swap = new CellButton(KitTheme::get, SWAP_BTN_W, BTN_H, () -> {
                    boolean swapped = substitutor.substitutions().containsValue(blockId);
                    return CellButton.Face.button(I18n.get("shapewright.screen.materials_swap"), swapped,
                            Component.translatable(swapped ? "shapewright.screen.materials_swap_tip_active"
                                    : "shapewright.screen.materials_swap_tip"));
                }, () -> openSwapPicker(item));
                swap.id("swap-" + index);
                row.child(swap);
            } else {
                row.child(new Node(Size.fixed(SWAP_BTN_W), Size.fixed(0)));
            }
        }
        if (showCraft) {
            row.child(new CellButton(KitTheme::get, CRAFT_BTN_W, BTN_H, () -> craftFace(item, missing.getAsInt()),
                    () -> craft(item, needed)));
        }
        return row;
    }

    /** The craft column of a row: a button while something can be ordered, else what is under way. */
    private CellButton.@Nullable Face craftFace(Item item, int missing) {
        if (pendingCrafts.contains(item)) return CellButton.Face.note("    ...", KitText.rowMuted(), null);
        int crafting = AE2Integration.getCachedCrafting(item);
        if (missing > 0 && AE2Integration.isCachedCraftable(item) && missing > crafting) {
            int toCraft = missing - crafting;
            return CellButton.Face.button(I18n.get("shapewright.screen.materials_craft"), false, crafting > 0
                    ? Component.translatable("shapewright.screen.materials_craft_tip_more", amount(toCraft), amount(crafting))
                    : Component.translatable("shapewright.screen.materials_craft_tip", amount(toCraft)));
        }
        if (crafting > 0) {
            return CellButton.Face.note(I18n.get("shapewright.screen.materials_crafting"), KitUi.theme().rowAccentGreen,
                    Component.translatable("shapewright.screen.materials_crafting_tip", amount(crafting)));
        }
        return null;
    }

    private void craft(Item item, int needed) {
        if (minecraft == null || minecraft.player == null) return;
        int toCraft = needed - InventoryHelper.findTotalItemsInInventory(minecraft.player, item)
                - Math.max(0, AE2Integration.getCachedCount(item)) - AE2Integration.getCachedCrafting(item);
        if (toCraft > 0) sendCraftRequests(List.of(new CraftRequest(item, toCraft)));
    }

    /** The screen's surfaces are its own; vanilla's blur and dim stay out. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (craftAllButton != null) {
            int count = craftableMissing().size();
            craftAllButton.active = count > 0 && pendingCrafts.isEmpty();
            craftAllButton.setMessage(count > 0
                    ? Component.translatable("shapewright.screen.materials_craft_all", count)
                    : Component.translatable("shapewright.screen.materials_craft_all_empty"));
        }
        updateResetSwapsButton();
        hoveredStack = null;
        super.render(g, mouseX, mouseY, partialTick);
        if (hoveredStack != null) g.renderTooltip(font, hoveredStack, mouseX, mouseY);
    }

    /** The blocks still to be gathered, biggest first: what the Missing column shows. */
    private List<CreateClipboard.Line> missing() {
        if (isCreative() || minecraft == null || minecraft.player == null) return List.of();
        boolean ae2 = hasAe2();
        List<CreateClipboard.Line> list = new ArrayList<>();
        for (var entry : rows) {
            Item item = entry.getKey();
            int have = InventoryHelper.findTotalItemsInInventory(minecraft.player, item);
            int net = ae2 ? Math.max(0, AE2Integration.getCachedCount(item)) : 0;
            int short_ = entry.getValue() - have - net;
            if (short_ > 0) list.add(new CreateClipboard.Line(item, short_));
        }
        return list;
    }

    private List<Item> missingItems() {
        return missing().stream().map(CreateClipboard.Line::item).toList();
    }

    private void updateExportButtons() {
        if (clipboardButton != null) clipboardButton.active = !missing().isEmpty();
        if (bookmarkButton == null) return;
        JeiBookmarks.Change change = JeiBookmarks.pending(missingItems());
        int added = JeiBookmarks.added().size();
        boolean remove = change.isEmpty() && added > 0;
        bookmarkButton.active = !change.isEmpty() || remove;
        bookmarkButton.setMessage(remove
                ? Component.translatable("shapewright.screen.materials_unbookmark", added)
                : added > 0
                ? Component.translatable("shapewright.screen.materials_bookmark_update")
                : change.add().isEmpty()
                ? Component.translatable("shapewright.screen.materials_bookmark_empty")
                : Component.translatable("shapewright.screen.materials_bookmark", change.add().size()));
        bookmarkButton.setTooltip(Tooltip.create(Component.translatable(remove
                ? "shapewright.screen.materials_unbookmark_tip"
                : "shapewright.screen.materials_bookmark_tip")));
    }

    private void toggleBookmarks() {
        JeiBookmarks.Change change = JeiBookmarks.pending(missingItems());
        if (change.isEmpty()) change = new JeiBookmarks.Change(List.of(), JeiBookmarks.added());
        JeiBookmarks.apply(change);
        statusText = I18n.get("shapewright.screen.materials_bookmarked", change.add().size(), change.remove().size());
        statusRole = Role.OK;
        updateExportButtons();
    }

    private void writeClipboard() {
        if (minecraft == null || minecraft.player == null) return;
        List<CreateClipboard.Line> lines = missing();
        if (lines.isEmpty()) return;
        if (CreateClipboard.findSlot(minecraft.player) < 0) {
            statusText = I18n.get("shapewright.screen.materials_clipboard_none");
            statusRole = Role.ERROR;
            return;
        }
        Services.NETWORK.sendPayloadToServer(new WriteClipboardC2SPacket(lines));
        statusText = I18n.get("shapewright.screen.materials_clipboard_done",
                Math.min(lines.size(), WriteClipboardC2SPacket.MAX_LINES));
        statusRole = Role.OK;
    }

    private void queryAllRows() {
        if (!hasAe2()) return;
        for (var e : rows) {
            if (AE2Integration.shouldQueryCount(e.getKey())) {
                PacketHandler.sendToServer(new QueryAE2CountC2SPacket(e.getKey()));
            }
        }
    }

    /**
     * Keeps every row's network numbers current, not just the visible ones: Craft missing counts all of
     * them. A few per tick, so a long list does not send hundreds of queries at once.
     */
    @Override
    public void tick() {
        if (++ticks % 10 == 0) updateExportButtons();
        if ((craftAllButton == null && clipboardButton == null && bookmarkButton == null) || !hasAe2()) return;
        int sent = 0;
        for (int i = 0; i < rows.size() && sent < REFRESH_PER_TICK; i++) {
            refreshRow = (refreshRow + 1) % rows.size();
            Item item = rows.get(refreshRow).getKey();
            if (AE2Integration.shouldQueryCount(item)) {
                PacketHandler.sendToServer(new QueryAE2CountC2SPacket(item));
                sent++;
            }
        }
    }

    private void updateResetSwapsButton() {
        if (resetSwapsButton == null || substitutor == null) return;
        int n = substitutor.substitutions().size();
        resetSwapsButton.active = n > 0;
        resetSwapsButton.setMessage(n > 0
                ? Component.translatable("shapewright.screen.materials_reset_swaps", n)
                : Component.translatable("shapewright.screen.materials_reset_swaps_empty"));
    }

    private void resetSubstitutions() {
        if (substitutor == null) return;
        substitutor.setSubstitutions(Map.of());
        setRows(substitutor.recomputeRequired());
        queryAllRows();
        updateResetSwapsButton();
        statusText = I18n.get("shapewright.screen.materials_swaps_cleared");
        statusRole = Role.TEXT;
    }

    private void openSwapPicker(Item item) {
        if (substitutor == null || minecraft == null || !(item instanceof BlockItem bi)) return;
        String fromId = BuiltInRegistries.BLOCK.getKey(bi.getBlock()).toString();
        String itemName = new ItemStack(item).getHoverName().getString();
        minecraft.setScreen(new BlockPickerScreen(
                this,
                Component.translatable("shapewright.screen.materials_swap_title", itemName),
                picked -> applySwap(fromId, picked)));
    }

    private void applySwap(String fromId, @Nullable Item picked) {
        if (substitutor == null) return;
        TreeMap<String, String> next = new TreeMap<>(substitutor.substitutions());
        if (picked == null) {
            // "None" removes any substitution producing or starting from this block
            next.remove(fromId);
            next.entrySet().removeIf(e -> e.getValue().equals(fromId));
        } else if (picked instanceof BlockItem targetBi) {
            String toId = BuiltInRegistries.BLOCK.getKey(targetBi.getBlock()).toString();
            // Chain any existing substitutions that already pointed at fromId -> toId
            for (var e : new ArrayList<>(next.entrySet())) {
                if (e.getValue().equals(fromId)) {
                    if (e.getKey().equals(toId)) next.remove(e.getKey());
                    else next.put(e.getKey(), toId);
                }
            }
            if (!fromId.equals(toId)) next.put(fromId, toId);
        }
        substitutor.setSubstitutions(next);
        setRows(substitutor.recomputeRequired());
        queryAllRows();
        updateResetSwapsButton();
    }

    private List<CraftRequest> craftableMissing() {
        if (!hasAe2() || isCreative() || minecraft == null || minecraft.player == null) return List.of();
        List<CraftRequest> list = new ArrayList<>();
        for (var entry : rows) {
            Item item = entry.getKey();
            if (pendingCrafts.contains(item) || !AE2Integration.isCachedCraftable(item)) continue;
            int needed = entry.getValue();
            int have = InventoryHelper.findTotalItemsInInventory(minecraft.player, item);
            int net = Math.max(0, AE2Integration.getCachedCount(item));
            int crafting = AE2Integration.getCachedCrafting(item);
            int toCraft = needed - have - net - crafting;
            if (toCraft > 0) {
                list.add(new CraftRequest(item, toCraft));
                if (list.size() >= RequestAE2CraftC2SPacket.MAX_REQUESTS) break;
            }
        }
        return list;
    }

    /**
     * Asks the server to bring every craftable block of the build up to what it needs, not only the ones
     * short right now: crafting one often uses up another (gravel for concrete powder).
     */
    private void requestAllMissing() {
        List<CraftRequest> shortNow = craftableMissing();
        if (shortNow.isEmpty() || minecraft == null || minecraft.player == null) return;
        List<CraftRequest> wanted = new ArrayList<>();
        for (var entry : rows) {
            Item item = entry.getKey();
            if (!AE2Integration.isCachedCraftable(item)) continue;
            int want = entry.getValue() - InventoryHelper.findTotalItemsInInventory(minecraft.player, item);
            if (want > 0) wanted.add(new CraftRequest(item, want));
            if (wanted.size() >= RequestAE2CraftC2SPacket.MAX_REQUESTS) break;
        }
        for (CraftRequest r : shortNow) pendingCrafts.add(r.item());
        statusText = I18n.get("shapewright.screen.materials_craft_sending", shortNow.size());
        statusRole = Role.TEXT;
        Services.NETWORK.sendPayloadToServer(new RequestAE2CraftC2SPacket(wanted, true));
    }

    private void sendCraftRequests(List<CraftRequest> requests) {
        if (requests.isEmpty()) return;
        for (CraftRequest r : requests) pendingCrafts.add(r.item());
        statusText = I18n.get("shapewright.screen.materials_craft_sending", requests.size());
        statusRole = Role.TEXT;
        Services.NETWORK.sendPayloadToServer(new RequestAE2CraftC2SPacket(requests, false));
    }

    private void onCraftResults(List<CraftResult> results, boolean restock) {
        // A restock may find some of them already covered and order nothing for them
        if (restock) pendingCrafts.clear();
        else for (CraftResult r : results) pendingCrafts.remove(r.item());
        if (results.isEmpty()) {
            statusText = null;
            return;
        }
        int started = 0;
        CraftResult firstFailure = null;
        for (CraftResult r : results) {
            if (r.outcome() == CraftOutcome.STARTED) started++;
            else if (firstFailure == null) firstFailure = r;
        }
        if (results.size() == 1) {
            CraftResult r = results.getFirst();
            String itemName = new ItemStack(r.item()).getHoverName().getString();
            if (r.outcome() == CraftOutcome.STARTED) {
                statusText = I18n.get("shapewright.screen.materials_craft_started_one", itemName, amount(r.count()));
                statusRole = Role.OK;
            } else {
                statusText = itemName + ": " + outcomeText(r.outcome());
                statusRole = Role.ERROR;
            }
        } else if (firstFailure == null) {
            statusText = I18n.get("shapewright.screen.materials_craft_started_many", started);
            statusRole = Role.OK;
        } else if (started > 0) {
            statusText = I18n.get("shapewright.screen.materials_craft_partial", started, results.size(), outcomeText(firstFailure.outcome()));
            statusRole = Role.ACCENT;
        } else {
            statusText = outcomeText(firstFailure.outcome());
            statusRole = Role.ERROR;
        }
    }

    private static String outcomeText(CraftOutcome o) {
        return switch (o) {
            case STARTED -> I18n.get("shapewright.screen.materials_craft_ok");
            case MISSING_INGREDIENTS -> I18n.get("shapewright.screen.materials_craft_missing_ingredients");
            case NO_CPU -> I18n.get("shapewright.screen.materials_craft_no_cpu");
            case CPU_TOO_SMALL -> I18n.get("shapewright.screen.materials_craft_cpu_small");
            case NOT_CRAFTABLE -> I18n.get("shapewright.screen.materials_craft_no_pattern");
            case NO_NETWORK -> I18n.get("shapewright.screen.materials_craft_no_network");
            case FAILED -> I18n.get("shapewright.screen.materials_craft_failed");
        };
    }

    /** "130" or "2 st + 2" once it is at least a stack. */
    private static String amount(int n) {
        if (n < 64) return String.valueOf(n);
        int stacks = n / 64, rest = n % 64;
        return rest == 0 ? stacks + " st" : stacks + " st + " + rest;
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
