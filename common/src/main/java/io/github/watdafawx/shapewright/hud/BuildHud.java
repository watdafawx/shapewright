package io.github.watdafawx.shapewright.hud;

import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipeline;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.clipboard.ClipboardClient;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.ItemUsageTracker;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Everything the build modes show in the world, as one short row above the hotbar and a line or two over it:
 * what a shape takes while it is being drawn, or the tools while a preview is locked.
 */
public final class BuildHud {

    private static final int MAX_CELLS = 8;
    /** How long the key help stays up before getting out of the way. */
    private static final long HELP_NANOS = 3_500_000_000L;

    private static @Nullable BuildPipeline.BuildState lastState;
    private static String lastTool = "";
    private static long stateSince, toolSince, barDrawnAt;

    private BuildHud() {}

    /** @param size block count and dimensions of the shape being drawn, null when there is none */
    public static void render(GuiGraphics g, @Nullable Component size) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui) return;
        if (BuildPipelineClient.previewLocked) {
            anchorTools(g);
            return;
        }
        if (BuildModes.CLIENT.getBuildMode() == BuildModeEnum.COPY) {
            copyHint(g);
            return;
        }
        BuildPipeline.BuildState state = BuildPipelineClient.getBuildState();
        long now = System.nanoTime();
        if (state != lastState) {
            lastState = state;
            stateSince = now;
        }
        if (state == null) return;
        boolean breaking = state == BuildPipeline.BuildState.BREAKING;
        List<HudModel.Cell> cells = breaking ? breaking(mc) : placing(mc);
        List<HudModel.Line> lines = new ArrayList<>();
        if (size != null) lines.add(new HudModel.Line(size, breaking ? HudModel.Tone.BAD : HudModel.Tone.PLAIN));
        if (now - stateSince < HELP_NANOS) {
            String key = breaking ? "shapewright.hud.help_break"
                    : BuildPipeline.isToolInteractionItem(mc.player.getMainHandItem()) ? "shapewright.hud.help_use"
                    : "shapewright.hud.help_place";
            lines.add(new HudModel.Line(Component.translatable(key), HudModel.Tone.QUIET));
        }
        draw(g, new HudModel(cells, -1, null, lines));
    }

    /** Copy mode with nothing copied yet: what to click next, and how big the box is. */
    private static void copyHint(GuiGraphics g) {
        List<HudModel.Line> lines = new ArrayList<>();
        ClipboardClient.Box box = ClipboardClient.selection();
        if (ClipboardClient.isSelecting() && box != null) {
            lines.add(new HudModel.Line(Component.translatable("shapewright.hud.copy_height"), HudModel.Tone.QUIET));
            lines.add(new HudModel.Line(Component.translatable("shapewright.hud.copy_corner"), HudModel.Tone.QUIET));
            lines.add(new HudModel.Line(Component.translatable("shapewright.hud.copy_size",
                    box.width(), box.height(), box.depth()), HudModel.Tone.PLAIN));
        } else {
            lines.add(new HudModel.Line(Component.translatable("shapewright.hud.copy_start"), HudModel.Tone.QUIET));
        }
        draw(g, new HudModel(List.of(), -1, null, lines));
    }

    private static List<HudModel.Cell> placing(Minecraft mc) {
        ItemUsageTracker tracker = BuildPipelineClient.ITEM_USAGE;
        List<HudModel.Cell> cells = new ArrayList<>();
        // One kind of block in creative needs no shopping list
        if (mc.player.getAbilities().instabuild && tracker.total.size() <= 1) return cells;
        for (Map.Entry<Item, Integer> e : tracker.total.entrySet()) {
            Item item = e.getKey();
            int total = e.getValue();
            int missing = tracker.getMissingCount(item);
            boolean network = tracker.fromNetwork.getOrDefault(item, 0) > 0
                    && tracker.inInventory.getOrDefault(item, 0) < total && missing == 0;
            if (total - missing > 0) add(cells, item, (network ? "§b" : "§f") + compact(total - missing));
            if (missing > 0) add(cells, item, "§c" + compact(missing));
        }
        return cells;
    }

    private static List<HudModel.Cell> breaking(Minecraft mc) {
        var tracker = BuildPipelineClient.BREAK_DISPLAY;
        List<HudModel.Cell> cells = new ArrayList<>();
        if (mc.player.getAbilities().instabuild && tracker.rejected.isEmpty()) return cells;
        tracker.breakable.forEach((item, n) -> add(cells, item, "§f" + compact(n)));
        tracker.rejected.forEach((item, n) -> add(cells, item, "§c" + compact(n)));
        if (tracker.hasMissingTools()) tracker.missingTools.forEach(tool -> add(cells, tool, "§c!"));
        return cells;
    }

    private static void add(List<HudModel.Cell> cells, Item item, String count) {
        if (cells.size() < MAX_CELLS) cells.add(new HudModel.Cell(new ItemStack(item), count));
    }

    private static String compact(int n) {
        return n >= 10_000 ? n / 1000 + "k" : Integer.toString(n);
    }

    public static ItemStack icon(BuildPipelineClient.AnchorTool tool) {
        return new ItemStack(switch (tool) {
            case MOVE -> Items.PISTON;
            case LIFT -> Items.LADDER;
            case POSITION -> Items.COMPASS;
            case ROTATE -> Items.REPEATER;
            case FLIP -> Items.GLASS_PANE;
            case CUT -> ClipboardClient.isCut() ? Items.SHEARS : Items.PAPER;
            case EDIT -> Items.CRAFTING_TABLE;
            case VIEW -> Items.SPYGLASS;
        });
    }

    private static void anchorTools(GuiGraphics g) {
        var tools = BuildPipelineClient.availableAnchorTools();
        BuildPipelineClient.AnchorTool selected = BuildPipelineClient.getAnchorTool();
        boolean focused = BuildPipelineClient.isToolMenuHeld();
        Component key = KeyBindings.openRadialMenu.getTranslatedKeyMessage();
        boolean copy = BuildPipelineClient.isCopyAnchored();
        Component help = Component.translatable(focused ? "shapewright.anchor_tool.hint_focused" : switch (selected) {
            case POSITION -> "shapewright.anchor_tool.hint_position";
            case EDIT, VIEW -> "shapewright.anchor_tool.hint_open";
            default -> copy ? "shapewright.anchor_tool.hint_paste" : "shapewright.anchor_tool.hint";
        }, key);
        toolBar(g, tools.stream().map(BuildHud::icon).toList(), tools.indexOf(selected), focused,
                Component.translatable(selected.getNameKey()), Component.translatable(selected.getDescriptionKey()), help,
                anchorStatus());
    }

    /** The size of the anchored shape and, in survival, what is still needed for it. */
    private static List<HudModel.Line> anchorStatus() {
        if (BuildPipelineClient.isReleaseAsked()) {
            return List.of(new HudModel.Line(Component.translatable("shapewright.hud.confirm_release"), HudModel.Tone.BAD));
        }
        List<HudModel.Line> lines = new ArrayList<>();
        int blocks = BuildPipelineClient.anchorBlockCount();
        boolean copy = BuildPipelineClient.isCopyAnchored();
        if (copy) {
            lines.add(new HudModel.Line(Component.translatable(ClipboardClient.isCut() ? "shapewright.hud.moving"
                    : "shapewright.hud.copying", blocks), HudModel.Tone.PLAIN));
            var anchored = BuildPipelineClient.getAnchorBlocks();
            int blocked = anchored == null ? 0 : anchored.size() - blocks;
            if (blocked > 0) {
                lines.add(new HudModel.Line(Component.translatable(ClipboardClient.isCut() ? "shapewright.hud.copy_blocked_move"
                        : "shapewright.hud.copy_blocked", blocked), HudModel.Tone.BAD));
            }
        } else if (blocks > 0) {
            lines.add(new HudModel.Line(blocks == 1 ? Component.translatable("shapewright.hud.one_block")
                    : Component.translatable("shapewright.hud.blocks", blocks), HudModel.Tone.PLAIN));
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player.getAbilities().instabuild || copy && ClipboardClient.isCut()) return lines;
        ItemUsageTracker tracker = BuildPipelineClient.ITEM_USAGE;
        if (!copy && tracker.total.isEmpty() && !BuildPipeline.isBuildTriggerItem(mc.player.getMainHandItem())) {
            lines.add(new HudModel.Line(Component.translatable("shapewright.hud.anchor_hold"), HudModel.Tone.BAD));
            return lines;
        }
        int missing = 0, kinds = 0;
        Item one = null;
        for (Item item : tracker.total.keySet()) {
            int n = tracker.getMissingCount(item);
            if (n > 0) {
                missing += n;
                kinds++;
                one = item;
            }
        }
        if (kinds == 1) {
            lines.add(new HudModel.Line(Component.translatable("shapewright.hud.anchor_missing", missing,
                    new ItemStack(one).getHoverName()), HudModel.Tone.BAD));
        } else if (kinds > 1) {
            lines.add(new HudModel.Line(Component.translatable("shapewright.hud.anchor_missing_many", missing), HudModel.Tone.BAD));
        }
        return lines;
    }

    /**
     * A row of tools picked by holding the menu key: the anchored preview's, and the Architect's Wand's.
     *
     * @param description what the tool does, shown while the menu key is held and for a moment after a change
     * @param help        the keys that matter, shown at the same times
     * @param status      shown all the time, under those
     */
    public static void toolBar(GuiGraphics g, List<ItemStack> icons, int selected, boolean focused,
                               Component name, Component description, Component help, List<HudModel.Line> status) {
        long now = System.nanoTime();
        String tool = name.getString();
        // New bar, or another tool picked
        if (!tool.equals(lastTool) || now - barDrawnAt > 500_000_000L) toolSince = now;
        lastTool = tool;
        barDrawnAt = now;
        List<HudModel.Line> lines = new ArrayList<>();
        lines.add(new HudModel.Line(name, HudModel.Tone.PLAIN));
        lines.addAll(status);
        if (focused || now - toolSince < HELP_NANOS) {
            lines.add(new HudModel.Line(description, HudModel.Tone.NETWORK));
            lines.add(new HudModel.Line(help, HudModel.Tone.QUIET));
        }
        draw(g, new HudModel(icons.stream().map(i -> new HudModel.Cell(i, null)).toList(), selected, null, lines));
    }

    private static void draw(GuiGraphics g, HudModel model) {
        Minecraft mc = Minecraft.getInstance();
        boolean creative = mc.player != null && mc.player.getAbilities().instabuild;
        int clearance = Services.PLATFORM.statusBarsHeight(creative ? 39 : 59);
        HudLook.current().draw(g, mc.font, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(),
                clearance, model);
    }
}
