package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitDisplayMenu;
import io.github.watdafawx.shapewright.client.kit.KitScaleBinding;
import io.github.watdafawx.shapewright.client.kit.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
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
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * What a build needs: each block, how many, how many the player carries, how many their AE2 network
 * holds (with a linked wireless terminal), what is still missing, per-block substitution (Swap),
 * and buttons to request AE2 autocrafting for missing items.
 */
public class MaterialsScreen extends Screen implements KitScaled {

    private static final int ROW_H = 20;
    private static final int REFRESH_PER_TICK = 10;
    private static final int CRAFT_BTN_W = 46, SWAP_BTN_W = 36, BTN_H = 14, BTN_GAP = 4;
    /** Kept free right of the columns, for the scrollbar. */
    private static final int RIGHT_PAD = 14;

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
    private final ScrollBar bar = new ScrollBar();
    private final Set<Item> pendingCrafts = new HashSet<>();
    private int panelW, panelH, scroll = 0;
    /** Next row to refresh from the network; see {@link #tick()}. */
    private int refreshRow = 0;
    private @Nullable Button craftAllButton;
    private @Nullable Button resetSwapsButton;
    private @Nullable Button bookmarkButton;
    private @Nullable Button clipboardButton;
    private int ticks = 0;
    private @Nullable String statusText;
    private Role statusRole = Role.OK;
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen("materials", 660, 420);
    private KitDisplayMenu display;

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
        scroll = Math.max(0, Math.min(scroll, rowCount() - visibleRows()));
    }

    private int rowCount() {
        return shownUnknown.size() + shownRows.size();
    }

    private void scrollTo(int row) {
        scroll = Math.max(0, Math.min(row, rowCount() - visibleRows()));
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
        boolean ae2 = hasAe2(), creative = isCreative();
        boolean showCraft = ae2 && !creative;
        boolean showSwap = canSwap();
        int maxW = showCraft && showSwap ? 610 : (showCraft || showSwap ? 560 : 520);
        panelW = Math.min(width - 16, maxW);
        panelH = Math.min(height - 16, 400);
        int by = panelY() + panelH - 22;
        int rightX = panelX() + panelW - 8;
        display = KitUi.display(this, SCALE);
        addRenderableWidget(display.trigger(panelX() + panelW - 8 - 16, panelY() + 5));

        rightX -= 70;
        addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("gui.done"), b -> onClose())
                .bounds(rightX, by, 70, 18).build());

        if (showCraft) {
            rightX -= 4 + 114;
            craftAllButton = addRenderableWidget(ScreenWidgets.flatBuilder(
                            Component.translatable("shapewright.screen.materials_craft_all_empty"),
                            b -> requestAllMissing())
                    .bounds(rightX, by, 114, 18).build());
            craftAllButton.active = false;
            queryAllRows();
        } else {
            craftAllButton = null;
        }

        if (showSwap) {
            rightX -= 4 + 92;
            resetSwapsButton = addRenderableWidget(ScreenWidgets.flatBuilder(
                            Component.translatable("shapewright.screen.materials_reset_swaps_empty"),
                            b -> resetSubstitutions())
                    .bounds(rightX, by, 92, 18).build());
            updateResetSwapsButton();
        } else {
            resetSwapsButton = null;
        }

        // The list-export buttons sit in the header, where there is room
        int hx = panelX() + panelW - 8 - 16 - 6;
        if (CreateClipboard.isAvailable()) {
            hx -= 80;
            clipboardButton = addRenderableWidget(ScreenWidgets.flatBuilder(
                            Component.translatable("shapewright.screen.materials_clipboard"), b -> writeClipboard())
                    .bounds(hx, panelY() + 5, 80, 16)
                    .tooltip(Tooltip.create(Component.translatable("shapewright.screen.materials_clipboard_tip")))
                    .build());
            hx -= 4;
        } else {
            clipboardButton = null;
        }
        if (JeiBookmarks.isAvailable()) {
            hx -= 128;
            bookmarkButton = addRenderableWidget(ScreenWidgets.flatBuilder(
                            Component.translatable("shapewright.screen.materials_bookmark_empty"), b -> toggleBookmarks())
                    .bounds(hx, panelY() + 5, 128, 16).build());
        } else {
            bookmarkButton = null;
        }
        // Beside the title, up to whatever the header buttons left
        int sx = panelX() + 14 + font.width(title);
        SearchBox search = new SearchBox(font, sx, panelY() + 5, Math.max(60, Math.min(170, hx - sx - 8)), 16,
                Component.translatable("shapewright.screen.palette_search")).explainSyntax();
        search.setValue(query);
        search.setResponder(text -> {
            query = text;
            scroll = 0;
            filter();
        });
        addRenderableWidget(search);
        filter(); // the panel has its size now
        // Their counts depend on what the network holds
        if ((clipboardButton != null || bookmarkButton != null) && !showCraft) queryAllRows();
        updateExportButtons();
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

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int step = BlockGrid.scrollStep(visibleRows());
        scrollTo(scroll + (scrollY > 0 ? -step : step));
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        if (button != 0 || minecraft == null || minecraft.player == null) return false;
        if (bar.press(mouseX, mouseY, barX(), listTop(), listHeight(), rowCount(), visibleRows(), scroll,
                this::scrollTo)) return true;
        boolean showCraft = hasAe2() && !isCreative();
        boolean showSwap = canSwap();
        int cSwap = swapColX(showCraft);
        int cCraft = craftColX();
        for (int r = 0; r < visibleRows(); r++) {
            int i = r + scroll;
            if (i >= rowCount()) break;
            int y = listTop() + r * ROW_H;
            int by = y + 1;
            if (mouseY < by || mouseY >= by + BTN_H) continue;
            if (i < shownUnknown.size()) {
                if (mouseX < cSwap || mouseX >= cSwap + SWAP_BTN_W) continue;
                openReplacePicker(shownUnknown.get(i).getKey());
                return true;
            }
            i -= shownUnknown.size();
            Item item = shownRows.get(i).getKey();
            if (showSwap && item instanceof BlockItem
                    && mouseX >= cSwap && mouseX < cSwap + SWAP_BTN_W) {
                openSwapPicker(item);
                return true;
            }
            if (showCraft && mouseX >= cCraft && mouseX < cCraft + CRAFT_BTN_W) {
                if (pendingCrafts.contains(item) || !AE2Integration.isCachedCraftable(item)) return false;
                int needed = shownRows.get(i).getValue();
                int have = InventoryHelper.findTotalItemsInInventory(minecraft.player, item);
                int net = Math.max(0, AE2Integration.getCachedCount(item));
                int crafting = AE2Integration.getCachedCrafting(item);
                int toCraft = needed - have - net - crafting;
                if (toCraft > 0) {
                    sendCraftRequests(List.of(new CraftRequest(item, toCraft)));
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (bar.drag(mouseY, listTop(), listHeight(), rowCount(), visibleRows(), this::scrollTo)) return true;
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        bar.release();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        KitUi.backdrop(g, 0, 0, width, height);
        KitUi.panel(g, panelX(), panelY(), panelW, panelH);
        // The list sits in a sunken well, under its column headings
        KitUi.divider(g, panelX() + 6, panelY() + 31, panelW - 12);
        KitUi.inset(g, panelX() + 4, listTop() - 3, panelW - 8, listHeight() + 4);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        boolean creative = isCreative();
        boolean ae2 = hasAe2();
        boolean showCraft = ae2 && !creative;
        boolean showSwap = canSwap();
        if (craftAllButton != null) {
            int count = craftableMissing().size();
            craftAllButton.active = count > 0 && pendingCrafts.isEmpty();
            craftAllButton.setMessage(count > 0
                    ? Component.translatable("shapewright.screen.materials_craft_all", count)
                    : Component.translatable("shapewright.screen.materials_craft_all_empty"));
        }
        updateResetSwapsButton();

        super.render(g, mouseX, mouseY, partialTick);
        int px = panelX(), py = panelY();

        GuiKitTheme t = KitUi.theme();
        g.drawString(font, title, px + 8, py + 7, KitText.primary(), false);
        String totals = I18n.get("shapewright.screen.materials_total", total, rows.size());
        g.drawString(font, totals, px + 8, py + 23, KitText.secondary(), false);
        int absent = 0;
        Map<String, String> chosen = substitutor == null ? Map.of() : substitutor.substitutions();
        for (var e : unknown) if (!chosen.containsKey(e.getKey())) absent += e.getValue();
        if (absent > 0) {
            g.drawString(font, "·  " + I18n.get("shapewright.screen.missing_blocks", absent),
                    px + 16 + font.width(totals), py + 23, t.accentGold, false);
        }
        if (creative) {
            g.drawString(font, I18n.get("shapewright.screen.materials_creative"), px + 200, py + 23, t.accentGreen, false);
        } else if (statusText != null) {
            int maxW = Math.max(80, panelW - 200);
            String shown = font.plainSubstrByWidth(statusText, maxW);
            g.drawString(font, shown, px + panelW - 8 - font.width(shown), py + 23, KitUi.color(statusRole), false);
        }

        // Columns: block | needed | carried | AE2 | missing [| swap] [| craft]
        int cCraft = craftColX();
        int cSwap = swapColX(showCraft);
        int rightDataEdge = showSwap ? cSwap - 6 : (showCraft ? cCraft - 6 : px + panelW - RIGHT_PAD);
        int cMiss = rightDataEdge - 58;
        int cNet = cMiss - 58, cHave = cNet - 58, cNeed = cHave - 58;
        int hy = py + 34;
        int head = KitText.secondary();
        g.drawString(font, I18n.get("shapewright.screen.materials_block"), px + 8, hy, head, false);
        g.drawString(font, I18n.get("shapewright.screen.materials_needed"), cNeed, hy, head, false);
        g.drawString(font, I18n.get("shapewright.screen.materials_have"), cHave, hy, head, false);
        if (ae2) g.drawString(font, "AE2", cNet, hy, head, false);
        g.drawString(font, I18n.get("shapewright.screen.materials_missing"), cMiss, hy, head, false);
        if (showSwap) g.drawString(font, I18n.get("shapewright.screen.materials_swap"), cSwap, hy, head, false);
        if (showCraft) g.drawString(font, I18n.get("shapewright.screen.materials_craft"), cCraft, hy, head, false);

        Map<String, String> activeSubs = substitutor == null ? Map.of() : substitutor.substitutions();
        ItemStack hovered = null;
        Component hoveredTip = null;
        for (int r = 0; r < visibleRows(); r++) {
            int i = r + scroll;
            if (i >= rowCount()) break;
            int y = listTop() + r * ROW_H;
            g.fill(px + 5, y - 2, px + panelW - 5, y + ROW_H - 2, r % 2 == 1 ? t.rowHoverFill : t.rowFill);
            if (i < shownUnknown.size()) {
                String id = shownUnknown.get(i).getKey();
                ResourceLocation key = activeSubs.containsKey(id) ? ResourceLocation.tryParse(activeSubs.get(id)) : null;
                Block block = key == null ? null : BuiltInRegistries.BLOCK.getOptional(key).orElse(null);
                g.renderItem(new ItemStack(block == null || block.asItem() == Items.AIR ? Items.BARRIER : block.asItem()), px + 6, y);
                g.drawString(font, font.plainSubstrByWidth(MissingBlocks.name(id), cNeed - px - 34), px + 26, y + 4,
                        block == null ? t.rowAccentGold : KitText.rowText(), false);
                g.drawString(font, amount(shownUnknown.get(i).getValue()), cNeed, y + 4, KitText.rowText(), false);
                String state = block == null ? I18n.get("shapewright.screen.materials_not_in_game") : "-> " + block.getName().getString();
                g.drawString(font, font.plainSubstrByWidth(state, cSwap - cHave - 6), cHave, y + 4, block == null ? t.rowAccentGold : t.rowAccentGreen, false);
                int by = y + 1;
                boolean overSwap = mouseX >= cSwap && mouseX < cSwap + SWAP_BTN_W && mouseY >= by && mouseY < by + BTN_H;
                rowButton(g, cSwap, by, SWAP_BTN_W, I18n.get("shapewright.screen.materials_swap"),
                        overSwap ? KitUi.State.HOVER : block != null ? KitUi.State.SELECTED : KitUi.State.NORMAL);
                if (overSwap || mouseX >= px + 6 && mouseX < cNeed && mouseY >= y && mouseY < y + 16) {
                    hoveredTip = Component.translatable("shapewright.screen.materials_not_in_game_tip", id);
                }
                continue;
            }
            Item item = shownRows.get(i - shownUnknown.size()).getKey();
            int needed = shownRows.get(i - shownUnknown.size()).getValue();
            ItemStack stack = new ItemStack(item);
            g.renderItem(stack, px + 6, y);
            g.drawString(font, font.plainSubstrByWidth(stack.getHoverName().getString(), cNeed - px - 34), px + 26, y + 4, KitText.rowText(), false);
            if (mouseX >= px + 6 && mouseX < px + 22 && mouseY >= y && mouseY < y + 16) hovered = stack;

            int have = minecraft != null && minecraft.player != null
                    ? InventoryHelper.findTotalItemsInInventory(minecraft.player, item) : 0;
            int net = 0;
            boolean craftable = false;
            int crafting = 0;
            if (ae2) {
                if (AE2Integration.shouldQueryCount(item)) PacketHandler.sendToServer(new QueryAE2CountC2SPacket(item));
                net = Math.max(0, AE2Integration.getCachedCount(item));
                craftable = AE2Integration.isCachedCraftable(item);
                crafting = AE2Integration.getCachedCrafting(item);
            }
            int missing = creative ? 0 : Math.max(0, needed - have - net);
            g.drawString(font, amount(needed), cNeed, y + 4, KitText.rowText(), false);
            g.drawString(font, amount(have), cHave, y + 4, have >= needed ? t.rowAccentGreen : KitText.rowText(), false);
            if (ae2) g.drawString(font, amount(net), cNet, y + 4, t.accentBlue, false);
            g.drawString(font, missing == 0 ? "✔" : amount(missing), cMiss, y + 4, missing == 0 ? t.rowAccentGreen : t.error, false);

            int by = y + 1;
            if (showSwap && item instanceof BlockItem bi) {
                String blockId = BuiltInRegistries.BLOCK.getKey(bi.getBlock()).toString();
                boolean isSwapped = activeSubs.containsValue(blockId);
                boolean overSwap = mouseX >= cSwap && mouseX < cSwap + SWAP_BTN_W && mouseY >= by && mouseY < by + BTN_H;
                rowButton(g, cSwap, by, SWAP_BTN_W, I18n.get("shapewright.screen.materials_swap"),
                        overSwap ? KitUi.State.HOVER : isSwapped ? KitUi.State.SELECTED : KitUi.State.NORMAL);
                if (overSwap) {
                    hoveredTip = Component.translatable(isSwapped
                            ? "shapewright.screen.materials_swap_tip_active"
                            : "shapewright.screen.materials_swap_tip");
                }
            }

            if (showCraft) {
                boolean overBtn = mouseX >= cCraft && mouseX < cCraft + CRAFT_BTN_W && mouseY >= by && mouseY < by + BTN_H;
                if (pendingCrafts.contains(item)) {
                    g.drawString(font, "...", cCraft + 16, y + 4, KitText.rowMuted(), false);
                } else if (missing > 0 && craftable) {
                    int toCraft = missing - crafting;
                    if (toCraft > 0) {
                        rowButton(g, cCraft, by, CRAFT_BTN_W, I18n.get("shapewright.screen.materials_craft"),
                                overBtn ? KitUi.State.HOVER : KitUi.State.NORMAL);
                        if (overBtn) {
                            hoveredTip = crafting > 0
                                    ? Component.translatable("shapewright.screen.materials_craft_tip_more", amount(toCraft), amount(crafting))
                                    : Component.translatable("shapewright.screen.materials_craft_tip", amount(toCraft));
                        }
                    } else {
                        String lbl = I18n.get("shapewright.screen.materials_crafting");
                        g.drawString(font, lbl, cCraft, y + 4, t.rowAccentGreen, false);
                        if (overBtn) hoveredTip = Component.translatable("shapewright.screen.materials_crafting_tip", amount(crafting));
                    }
                } else if (crafting > 0) {
                    String lbl = I18n.get("shapewright.screen.materials_crafting");
                    g.drawString(font, lbl, cCraft, y + 4, t.rowAccentGreen, false);
                    if (overBtn) hoveredTip = Component.translatable("shapewright.screen.materials_crafting_tip", amount(crafting));
                }
            }
        }
        bar.render(g, barX(), listTop(), listHeight(), rowCount(), visibleRows(), scroll, mouseX, mouseY);
        if (rowCount() > visibleRows()) {
            g.drawString(font, (scroll + 1) + "–" + Math.min(rowCount(), scroll + visibleRows()) + " / " + rowCount()
                    + "  " + I18n.get("shapewright.screen.scroll_for_more"), px + 8, py + panelH - 17, KitText.secondary(), false);
        }
        if (hovered != null) g.renderTooltip(font, hovered, mouseX, mouseY);
        else if (hoveredTip != null) g.renderTooltip(font, hoveredTip, mouseX, mouseY);
    }

    /** A button drawn into a list row: the kit face and its contrast-checked label. */
    private void rowButton(GuiGraphics g, int x, int y, int w, String label, KitUi.State state) {
        KitUi.button(g, x, y, w, BTN_H, state);
        GuiKitTheme t = KitUi.theme();
        boolean hovered = state == KitUi.State.HOVER;
        g.drawString(font, font.plainSubstrByWidth(label, w - 4), x + Math.max(2, (w - font.width(label)) / 2),
                t.buttonTextY(y, BTN_H, true, hovered), KitUi.buttonText(state), false);
    }

    /** "130" or "2 st + 2" once it is at least a stack. */
    private static String amount(int n) {
        if (n < 64) return String.valueOf(n);
        int stacks = n / 64, rest = n % 64;
        return rest == 0 ? stacks + " st" : stacks + " st + " + rest;
    }

    private int panelX() { return (width - panelW) / 2; }
    private int panelY() { return (height - panelH) / 2; }
    private int listTop() { return panelY() + 48; }
    private int visibleRows() { return Math.max(1, (panelH - 48 - 24) / ROW_H); }
    private int listHeight() { return visibleRows() * ROW_H - 2; }
    private int barX() { return panelX() + panelW - 5 - ScrollBar.WIDTH; }
    private int craftColX() { return panelX() + panelW - CRAFT_BTN_W - RIGHT_PAD; }
    private int swapColX(boolean showCraft) {
        return showCraft ? craftColX() - BTN_GAP - SWAP_BTN_W : panelX() + panelW - SWAP_BTN_W - RIGHT_PAD;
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
