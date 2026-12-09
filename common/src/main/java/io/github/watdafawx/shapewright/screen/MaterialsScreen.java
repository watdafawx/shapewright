package io.github.watdafawx.shapewright.screen;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftOutcome;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftRequest;
import io.github.watdafawx.shapewright.compat.ae2.AE2Integration.CraftResult;
import io.github.watdafawx.shapewright.network.AE2CraftResultS2CPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.QueryAE2CountC2SPacket;
import io.github.watdafawx.shapewright.network.RequestAE2CraftC2SPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.InventoryHelper;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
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
public class MaterialsScreen extends Screen {

    private static final int ROW_H = 20;
    private static final int REFRESH_PER_TICK = 10;
    private static final int CRAFT_BTN_W = 46, SWAP_BTN_W = 36, BTN_H = 14, BTN_GAP = 4;

    /** Hook into the parent screen for live schematic block substitution. */
    public interface Substitutor {
        Map<String, String> substitutions();
        void setSubstitutions(Map<String, String> substitutions);
        Map<Item, Integer> recomputeRequired();
    }

    private final Screen parent;
    private final @Nullable Substitutor substitutor;
    private List<Map.Entry<Item, Integer>> rows;
    private int total;
    private final Set<Item> pendingCrafts = new HashSet<>();
    private int panelW, panelH, scroll = 0;
    /** Next row to refresh from the network; see {@link #tick()}. */
    private int refreshRow = 0;
    private @Nullable Button craftAllButton;
    private @Nullable Button resetSwapsButton;
    private @Nullable String statusText;
    private int statusColor = 0x88DD88;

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

    private void setRows(Map<Item, Integer> required) {
        this.rows = new ArrayList<>(required.entrySet());
        this.rows.sort(Map.Entry.<Item, Integer>comparingByValue().reversed());
        this.total = required.values().stream().mapToInt(Integer::intValue).sum();
        this.scroll = Math.max(0, Math.min(this.scroll, Math.max(0, rows.size() - visibleRows())));
    }

    /** Called on the client when {@link AE2CraftResultS2CPacket} arrives. */
    public static void receiveCraftResults(AE2CraftResultS2CPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof MaterialsScreen screen) {
            screen.onCraftResults(packet.results());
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
        int by = panelY() + panelH - 20;
        int rightX = panelX() + panelW - 6;

        rightX -= 70;
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose())
                .bounds(rightX, by, 70, 16).build());

        if (showCraft) {
            rightX -= 4 + 114;
            craftAllButton = addRenderableWidget(Button.builder(
                            Component.translatable("shapewright.screen.materials_craft_all_empty"),
                            b -> requestAllMissing())
                    .bounds(rightX, by, 114, 16).build());
            craftAllButton.active = false;
            queryAllRows();
        } else {
            craftAllButton = null;
        }

        if (showSwap) {
            rightX -= 4 + 92;
            resetSwapsButton = addRenderableWidget(Button.builder(
                            Component.translatable("shapewright.screen.materials_reset_swaps_empty"),
                            b -> resetSubstitutions())
                    .bounds(rightX, by, 92, 16).build());
            updateResetSwapsButton();
        } else {
            resetSwapsButton = null;
        }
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
        if (craftAllButton == null || !hasAe2()) return;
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
        statusColor = 0xAACCFF;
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

    private void requestAllMissing() {
        List<CraftRequest> batch = craftableMissing();
        if (!batch.isEmpty()) sendCraftRequests(batch);
    }

    private void sendCraftRequests(List<CraftRequest> requests) {
        if (requests.isEmpty()) return;
        for (CraftRequest r : requests) pendingCrafts.add(r.item());
        statusText = I18n.get("shapewright.screen.materials_craft_sending", requests.size());
        statusColor = 0xAACCFF;
        Services.NETWORK.sendPayloadToServer(new RequestAE2CraftC2SPacket(requests));
    }

    private void onCraftResults(List<CraftResult> results) {
        for (CraftResult r : results) pendingCrafts.remove(r.item());
        if (results.isEmpty()) return;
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
                statusColor = 0x88DD88;
            } else {
                statusText = itemName + ": " + outcomeText(r.outcome());
                statusColor = 0xFF7777;
            }
        } else if (firstFailure == null) {
            statusText = I18n.get("shapewright.screen.materials_craft_started_many", started);
            statusColor = 0x88DD88;
        } else if (started > 0) {
            statusText = I18n.get("shapewright.screen.materials_craft_partial", started, results.size(), outcomeText(firstFailure.outcome()));
            statusColor = 0xFFCC66;
        } else {
            statusText = outcomeText(firstFailure.outcome());
            statusColor = 0xFF7777;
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
        scroll = Math.max(0, Math.min(Math.max(0, rows.size() - visibleRows()), scroll + (scrollY > 0 ? -step : step)));
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        if (button != 0 || minecraft == null || minecraft.player == null) return false;
        boolean showCraft = hasAe2() && !isCreative();
        boolean showSwap = canSwap();
        int cSwap = swapColX(showCraft);
        int cCraft = craftColX();
        for (int r = 0; r < visibleRows(); r++) {
            int i = r + scroll;
            if (i >= rows.size()) break;
            int y = listTop() + r * ROW_H;
            int by = y + 1;
            if (mouseY < by || mouseY >= by + BTN_H) continue;
            Item item = rows.get(i).getKey();
            if (showSwap && item instanceof BlockItem
                    && mouseX >= cSwap && mouseX < cSwap + SWAP_BTN_W) {
                openSwapPicker(item);
                return true;
            }
            if (showCraft && mouseX >= cCraft && mouseX < cCraft + CRAFT_BTN_W) {
                if (pendingCrafts.contains(item) || !AE2Integration.isCachedCraftable(item)) return false;
                int needed = rows.get(i).getValue();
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
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, width, height, 170 << 24);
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

        g.drawString(font, title, px + 6, py + 7, 0xFFFFFF);
        g.drawString(font, I18n.get("shapewright.screen.materials_total", total, rows.size()), px + 6, py + 19, 0xAAAAAA);
        if (creative) {
            g.drawString(font, I18n.get("shapewright.screen.materials_creative"), px + 200, py + 19, 0x88DD88);
        } else if (statusText != null) {
            int maxW = Math.max(80, panelW - 180);
            String shown = font.plainSubstrByWidth(statusText, maxW);
            g.drawString(font, shown, px + panelW - 6 - font.width(shown), py + 19, statusColor);
        }

        // Columns: block | needed | carried | AE2 | missing [| swap] [| craft]
        int cCraft = craftColX();
        int cSwap = swapColX(showCraft);
        int rightDataEdge = showSwap ? cSwap - 6 : (showCraft ? cCraft - 6 : px + panelW - 6);
        int cMiss = rightDataEdge - 58;
        int cNet = cMiss - 58, cHave = cNet - 58, cNeed = cHave - 58;
        int hy = py + 34;
        g.drawString(font, I18n.get("shapewright.screen.materials_block"), px + 6, hy, 0xCCCCCC);
        g.drawString(font, I18n.get("shapewright.screen.materials_needed"), cNeed, hy, 0xCCCCCC);
        g.drawString(font, I18n.get("shapewright.screen.materials_have"), cHave, hy, 0xCCCCCC);
        if (ae2) g.drawString(font, "AE2", cNet, hy, 0xCCCCCC);
        g.drawString(font, I18n.get("shapewright.screen.materials_missing"), cMiss, hy, 0xCCCCCC);
        if (showSwap) g.drawString(font, I18n.get("shapewright.screen.materials_swap"), cSwap, hy, 0xCCCCCC);
        if (showCraft) g.drawString(font, I18n.get("shapewright.screen.materials_craft"), cCraft, hy, 0xCCCCCC);

        Map<String, String> activeSubs = substitutor == null ? Map.of() : substitutor.substitutions();
        ItemStack hovered = null;
        Component hoveredTip = null;
        for (int r = 0; r < visibleRows(); r++) {
            int i = r + scroll;
            if (i >= rows.size()) break;
            Item item = rows.get(i).getKey();
            int needed = rows.get(i).getValue();
            int y = listTop() + r * ROW_H;
            if (r % 2 == 1) g.fill(px + 4, y - 2, px + panelW - 4, y + ROW_H - 2, 0x18FFFFFF);
            ItemStack stack = new ItemStack(item);
            g.renderItem(stack, px + 6, y);
            g.drawString(font, font.plainSubstrByWidth(stack.getHoverName().getString(), cNeed - px - 34), px + 26, y + 4, 0xEEEEEE);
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
            g.drawString(font, amount(needed), cNeed, y + 4, 0xFFFFFF);
            g.drawString(font, amount(have), cHave, y + 4, have >= needed ? 0x88DD88 : 0xDDDDDD);
            if (ae2) g.drawString(font, amount(net), cNet, y + 4, 0xAACCFF);
            g.drawString(font, missing == 0 ? "✔" : amount(missing), cMiss, y + 4, missing == 0 ? 0x88DD88 : 0xFF7777);

            int by = y + 1;
            if (showSwap && item instanceof BlockItem bi) {
                String blockId = BuiltInRegistries.BLOCK.getKey(bi.getBlock()).toString();
                boolean isSwapped = activeSubs.containsValue(blockId);
                boolean overSwap = mouseX >= cSwap && mouseX < cSwap + SWAP_BTN_W && mouseY >= by && mouseY < by + BTN_H;
                g.fill(cSwap, by, cSwap + SWAP_BTN_W, by + BTN_H, overSwap ? Ui.BG_BTN_HOVER : Ui.BG_BTN);
                g.renderOutline(cSwap, by, SWAP_BTN_W, BTN_H, overSwap ? Ui.BORDER_HOVER : isSwapped ? Ui.ACCENT : Ui.BORDER);
                String label = I18n.get("shapewright.screen.materials_swap");
                g.drawString(font, label, cSwap + (SWAP_BTN_W - font.width(label)) / 2, by + 3,
                        overSwap ? 0xFFFFFF : isSwapped ? Ui.ACCENT : 0xCCCCCC, false);
                if (overSwap) {
                    hoveredTip = Component.translatable(isSwapped
                            ? "shapewright.screen.materials_swap_tip_active"
                            : "shapewright.screen.materials_swap_tip");
                }
            }

            if (showCraft) {
                boolean overBtn = mouseX >= cCraft && mouseX < cCraft + CRAFT_BTN_W && mouseY >= by && mouseY < by + BTN_H;
                if (pendingCrafts.contains(item)) {
                    g.drawString(font, "...", cCraft + 16, y + 4, 0xAACCFF);
                } else if (missing > 0 && craftable) {
                    int toCraft = missing - crafting;
                    if (toCraft > 0) {
                        g.fill(cCraft, by, cCraft + CRAFT_BTN_W, by + BTN_H, overBtn ? Ui.BG_BTN_HOVER : Ui.BG_BTN);
                        g.renderOutline(cCraft, by, CRAFT_BTN_W, BTN_H, overBtn ? Ui.BORDER_HOVER : Ui.BORDER);
                        String label = I18n.get("shapewright.screen.materials_craft");
                        g.drawString(font, label, cCraft + (CRAFT_BTN_W - font.width(label)) / 2, by + 3, overBtn ? 0xFFFFFF : 0xAACCFF, false);
                        if (overBtn) {
                            hoveredTip = crafting > 0
                                    ? Component.translatable("shapewright.screen.materials_craft_tip_more", amount(toCraft), amount(crafting))
                                    : Component.translatable("shapewright.screen.materials_craft_tip", amount(toCraft));
                        }
                    } else {
                        String lbl = I18n.get("shapewright.screen.materials_crafting");
                        g.drawString(font, lbl, cCraft, y + 4, 0x66DDCC);
                        if (overBtn) hoveredTip = Component.translatable("shapewright.screen.materials_crafting_tip", amount(crafting));
                    }
                } else if (crafting > 0) {
                    String lbl = I18n.get("shapewright.screen.materials_crafting");
                    g.drawString(font, lbl, cCraft, y + 4, 0x66DDCC);
                    if (overBtn) hoveredTip = Component.translatable("shapewright.screen.materials_crafting_tip", amount(crafting));
                }
            }
        }
        if (rows.size() > visibleRows()) {
            g.drawString(font, (scroll + 1) + "–" + Math.min(rows.size(), scroll + visibleRows()) + " / " + rows.size()
                    + "  " + I18n.get("shapewright.screen.scroll_for_more"), px + 6, py + panelH - 16, 0x777777);
        }
        if (hovered != null) g.renderTooltip(font, hovered, mouseX, mouseY);
        else if (hoveredTip != null) g.renderTooltip(font, hoveredTip, mouseX, mouseY);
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
    private int craftColX() { return panelX() + panelW - CRAFT_BTN_W - 6; }
    private int swapColX(boolean showCraft) {
        return showCraft ? craftColX() - BTN_GAP - SWAP_BTN_W : panelX() + panelW - SWAP_BTN_W - 6;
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
