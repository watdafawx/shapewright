package io.github.watdafawx.shapewright.hud;

import io.github.watdafawx.shapewright.network.HudMessageS2CPacket;
import io.github.watdafawx.shapewright.living.client.LivingClient;
import io.github.watdafawx.shapewright.AllIcons;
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
    /** How long a message stays up. */
    private static final float TOAST_SECONDS = 2.5f;
    private static @Nullable HudModel.Line toast;
    private static long toastAt;

    private BuildHud() {}

    /**
     * One line of news over the row, in place of the vanilla action bar (which is drawn where this HUD is).
     * The newest replaces the last.
     */
    public static void toast(Component text, HudModel.Tone tone) {
        toast = new HudModel.Line(text, tone);
        toastAt = System.nanoTime();
        LivingClient.toast(text, tone); // the hammer has its own HUD
    }

    /** A line sent by the server. */
    public static void onServerMessage(HudMessageS2CPacket packet) {
        HudModel.Tone tone = switch (packet.tone()) {
            case GOOD -> HudModel.Tone.GOOD;
            case BAD -> HudModel.Tone.BAD;
            case QUIET -> HudModel.Tone.QUIET;
            case PLAIN -> HudModel.Tone.PLAIN;
        };
        toast(packet.message(), tone);
        // The editor hides the HUD: it shows undo and redo results itself
        io.github.watdafawx.shapewright.editor.client.EditorSession.onServerMessage(packet.message(), tone);
    }

    private static void addToast(List<HudModel.Line> lines) {
        if (toast == null) return;
        float age = (System.nanoTime() - toastAt) / 1e9f;
        if (age >= TOAST_SECONDS) return;
        lines.add(new HudModel.Line(toast.text(), toast.tone(), Math.clamp((TOAST_SECONDS - age) * 2f, 0f, 1f)));
    }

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
        if (state == null) {
            // Nothing being drawn, but there may still be news (an undo that could not put something back)
            List<HudModel.Line> news = new ArrayList<>();
            addToast(news);
            if (!news.isEmpty()) draw(g, new HudModel(List.of(), -1, null, news));
            return;
        }
        boolean breaking = state == BuildPipeline.BuildState.BREAKING;
        List<HudModel.Cell> cells = breaking ? breaking(mc) : placing(mc);
        List<HudModel.Line> lines = new ArrayList<>();
        if (size != null) lines.add(new HudModel.Line(size, breaking ? HudModel.Tone.BAD : HudModel.Tone.PLAIN));
        if (!breaking) addMissingBlocks(lines);
        if (now - stateSince < HELP_NANOS) {
            String key = breaking ? "shapewright.hud.help_break"
                    : BuildPipeline.isToolInteractionItem(mc.player.getMainHandItem()) ? "shapewright.hud.help_use"
                    : "shapewright.hud.help_place";
            lines.add(new HudModel.Line(Component.translatable(key), HudModel.Tone.QUIET));
        }
        addToast(lines);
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
        addToast(lines);
        draw(g, new HudModel(List.of(), -1, null, lines));
    }

    private static void addMissingBlocks(List<HudModel.Line> lines) {
        int missing = BuildPipelineClient.previewMissingBlocks();
        if (missing > 0) lines.add(new HudModel.Line(Component.translatable("shapewright.hud.missing_blocks", missing), HudModel.Tone.BAD));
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

    public static HudModel.Cell icon(BuildPipelineClient.AnchorTool tool) {
        // The floor toggle shows what it does to the floor: a full block when flush, a slab when on top
        if (tool == BuildPipelineClient.AnchorTool.FLUSH) {
            return new HudModel.Cell(new ItemStack(BuildPipelineClient.isAnchorFlush() ? Items.STONE : Items.STONE_SLAB), null);
        }
        return new HudModel.Cell(switch (tool) {
            case MOVE -> AllIcons.I_TOOL_MOVE;
            case LIFT -> AllIcons.I_TOOL_LIFT;
            case FLUSH -> AllIcons.I_TOOL_LIFT; // never drawn: replaced above by an item
            case POSITION -> AllIcons.I_TOOL_POSITION;
            case ROTATE -> AllIcons.I_TOOL_ROTATE;
            case FLIP -> AllIcons.I_TOOL_FLIP;
            case CUT -> ClipboardClient.isCut() ? AllIcons.I_TOOL_CUT : AllIcons.I_TOOL_COPY;
            case EDIT -> AllIcons.I_TOOL_EDIT;
            case VIEW -> AllIcons.I_TOOL_VIEW;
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
                toolName(selected), toolDescription(selected), help, anchorStatus());
    }

    /** The tool's name; the floor toggle names the state it is in, so the bar says it at a glance. */
    private static Component toolName(BuildPipelineClient.AnchorTool tool) {
        if (tool == BuildPipelineClient.AnchorTool.FLUSH) return floorState();
        return Component.translatable(tool.getNameKey());
    }

    private static Component toolDescription(BuildPipelineClient.AnchorTool tool) {
        if (tool == BuildPipelineClient.AnchorTool.FLUSH) {
            return Component.translatableWithFallback(tool.getDescriptionKey(),
                    "Ctrl+scroll switches between sitting on the floor and replacing it");
        }
        return Component.translatable(tool.getDescriptionKey());
    }

    /** Where the anchored floor will sit: flush with (replacing) the floor underfoot, or on top of it. */
    private static Component floorState() {
        return BuildPipelineClient.isAnchorFlush()
                ? Component.translatableWithFallback("shapewright.anchor_tool.flush.on", "Floor: Flush")
                : Component.translatableWithFallback("shapewright.anchor_tool.flush.off", "Floor: On Top");
    }

    /** The size of the anchored shape and, in survival, what is still needed for it. */
    private static List<HudModel.Line> anchorStatus() {
        List<HudModel.Line> lines = anchorStatusLines();
        addToast(lines);
        return lines;
    }

    private static List<HudModel.Line> anchorStatusLines() {
        if (BuildPipelineClient.isReleaseAsked()) {
            return List.of(new HudModel.Line(Component.translatable("shapewright.hud.confirm_release"), HudModel.Tone.BAD));
        }
        List<HudModel.Line> lines = new ArrayList<>();
        int blocks = BuildPipelineClient.anchorBlockCount();
        boolean copy = BuildPipelineClient.isCopyAnchored();
        // Flush is the unusual state, so another tool in hand still says so; the floor tool's own name already does
        if (BuildPipelineClient.isAnchorFlush() && BuildPipelineClient.getAnchorTool() != BuildPipelineClient.AnchorTool.FLUSH) {
            lines.add(new HudModel.Line(Component.translatableWithFallback("shapewright.hud.anchor_flush",
                    "Flush with the floor"), HudModel.Tone.NETWORK));
        }
        if (copy) {
            var anchored = BuildPipelineClient.getAnchorBlocks();
            int blocked = anchored == null ? 0 : anchored.size() - blocks;
            // "Copy of 0 blocks" over "5 blocks have no room" says the same thing twice
            if (blocks > 0 || blocked <= 0) {
                lines.add(new HudModel.Line(Component.translatable(ClipboardClient.isCut() ? "shapewright.hud.moving"
                        : "shapewright.hud.copying", blocks), HudModel.Tone.PLAIN));
            }
            if (blocked > 0) {
                lines.add(new HudModel.Line(Component.translatable(ClipboardClient.isCut() ? "shapewright.hud.copy_blocked_move"
                        : "shapewright.hud.copy_blocked", blocked), HudModel.Tone.BAD));
            }
        } else if (blocks > 0) {
            lines.add(new HudModel.Line(blocks == 1 ? Component.translatable("shapewright.hud.one_block")
                    : Component.translatable("shapewright.hud.blocks", blocks), HudModel.Tone.PLAIN));
        }
        if (!copy) addMissingBlocks(lines);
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
    public static void toolBar(GuiGraphics g, List<HudModel.Cell> icons, int selected, boolean focused,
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
        draw(g, new HudModel(icons, selected, null, lines));
    }

    private static void draw(GuiGraphics g, HudModel model) {
        Minecraft mc = Minecraft.getInstance();
        boolean creative = mc.player != null && mc.player.getAbilities().instabuild;
        int clearance = Services.PLATFORM.statusBarsHeight(creative ? 39 : 59);
        HudLook.current().draw(g, mc.font, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(),
                clearance, model);
    }
}
