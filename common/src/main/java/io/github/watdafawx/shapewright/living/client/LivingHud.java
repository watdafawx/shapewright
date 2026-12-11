package io.github.watdafawx.shapewright.living.client;

import io.github.watdafawx.shapewright.hud.HudLook;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.Material;
import io.github.watdafawx.shapewright.living.Opening;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.living.net.LivingStatusS2C;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Decides the one thing the hammer's HUD should show right now; the chosen {@link HudLook} draws it.
 * At rest that is two slots, the tool and the material.
 */
final class LivingHud {

    /** How long the tools stay up after switching. */
    private static final long TOOLS_NANOS = 1_200_000_000L;
    /** How long the style or the materials stay up after scrolling. */
    private static final long CHOOSER_NANOS = 1_600_000_000L;
    private static final float MESSAGE_SECONDS = 2.5f;
    private static final int MATERIAL_CELLS = 7, COST_CELLS = 6;

    private static @Nullable HudModel.Line message;
    private static long messageAt;

    private static long toolSince, styleSince, materialSince;
    private static Tool lastTool;
    /** What the style and material belong to: a tool while drawing, a build while restyling. */
    private static Object lastContext;
    private static int lastStyle;
    private static ResourceLocation lastMaterial;

    private LivingHud() {}

    // ---- messages -----------------------------------------------------------------------------------

    /** One line at a time: the newest replaces the last. */
    static void toast(Component text, HudModel.Tone tone) {
        message = new HudModel.Line(text, tone);
        messageAt = System.nanoTime();
    }

    static void onStatus(LivingStatusS2C packet) {
        if (!packet.ok()) {
            toast(packet.message().getString().isEmpty()
                    ? Component.translatable("shapewright.living.ui.toast.refused") : packet.message(), HudModel.Tone.BAD);
            return;
        }
        int used = packet.used().stream().mapToInt(LivingStatusS2C.Amount::count).sum();
        int fromNetwork = packet.used().stream().mapToInt(LivingStatusS2C.Amount::network).sum();
        int returned = packet.refunded().stream().mapToInt(LivingStatusS2C.Amount::count).sum();
        if (used > 0 && returned > 0) {
            toast(Component.translatable("shapewright.living.ui.toast.swapped", used, returned), HudModel.Tone.PLAIN);
        } else if (used > 0 && fromNetwork > 0) {
            toast(Component.translatable("shapewright.living.ui.toast.used_ae2", used, fromNetwork), HudModel.Tone.NETWORK);
        } else if (used > 0) {
            toast(Component.translatable("shapewright.living.ui.toast.used", used), HudModel.Tone.PLAIN);
        } else if (returned > 0) {
            toast(Component.translatable("shapewright.living.ui.toast.returned", returned), HudModel.Tone.GOOD);
        } else if (!packet.message().getString().isEmpty()) {
            toast(packet.message(), HudModel.Tone.GOOD);
        }
    }

    static void nextLook() {
        HudLook next = HudLook.current().next();
        HudLook.select(next);
        ClientConfig.INSTANCE.save();
        toast(Component.translatable("shapewright.living.ui.toast.look", next.displayName()), HudModel.Tone.PLAIN);
    }

    // ---- what to show ---------------------------------------------------------------------------------

    static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null || mc.screen != null) return;
        // Mods that add rows of hearts or armour push this up
        int clearance = Services.PLATFORM.statusBarsHeight(Stock.creative() ? 39 : 59);
        HudLook.current().draw(g, mc.font, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight(),
                clearance, model());
    }

    private static HudModel model() {
        long now = System.nanoTime();
        noticeChanges(now);
        Tool tool = LivingClient.tool();
        boolean ctrl = Screen.hasControlDown(), shift = Screen.hasShiftDown();
        boolean menu = LivingClient.menuHeld() && !shift;

        // Switching tool (the menu key explains the one you are on)
        if (menu || now - toolSince < TOOLS_NANOS) {
            List<HudModel.Cell> cells = new ArrayList<>();
            for (Tool t : Tool.values()) cells.add(new HudModel.Cell(t.icon(), null));
            List<HudModel.Line> lines = new ArrayList<>();
            lines.add(new HudModel.Line(Component.translatable(tool.nameKey()), HudModel.Tone.PLAIN));
            if (menu) {
                lines.add(new HudModel.Line(hint(tool), HudModel.Tone.QUIET));
                lines.add(new HudModel.Line(Component.translatable("shapewright.living.ui.hint.menu"), HudModel.Tone.QUIET));
            }
            return new HudModel(cells, tool.ordinal(), null, lines);
        }

        // Scrolling styles
        if (now - styleSince < CHOOSER_NANOS || ctrl && !shift) {
            Component style = styleName(tool);
            if (style != null) {
                return new HudModel(List.of(), -1, Component.literal("<  ").append(style).append("  >"), withMessage(now, null));
            }
        }

        // Scrolling materials
        if (now - materialSince < CHOOSER_NANOS || shift && !ctrl && !LivingClient.isBusy()) {
            HudModel materials = materials(tool, now);
            if (materials != null) return materials;
        }

        // Refused for lack of blocks
        LivingClient.CraftOffer offer = LivingClient.craftOffer();
        if (offer != null) {
            List<HudModel.Cell> cells = offer.missing().stream().limit(COST_CELLS)
                    .map(m -> new HudModel.Cell(new ItemStack(m.item()), "§c" + compact(m.count()))).toList();
            boolean craftable = offer.missing().stream().anyMatch(LivingStatusS2C.Missing::craftable);
            HudModel.Line caption = craftable
                    ? new HudModel.Line(Component.translatable("shapewright.living.ui.craft_enter"), HudModel.Tone.NETWORK)
                    : new HudModel.Line(Component.translatable("shapewright.living.ui.missing"), HudModel.Tone.BAD);
            return new HudModel(cells, -1, null, withMessage(now, caption));
        }

        // What the preview costs
        LivingClient.Preview preview = LivingClient.preview();
        if (preview != null && !Stock.creative()) {
            HudModel cost = cost(preview, now);
            if (cost != null) return cost;
        }

        // At rest: what is in hand, and with what
        List<HudModel.Cell> cells = new ArrayList<>();
        cells.add(new HudModel.Cell(tool.icon(), null));
        ResourceLocation material = currentMaterial(tool);
        if (material != null) cells.add(new HudModel.Cell(new ItemStack(Material.of(material).base()), null));
        HudModel.Line caption = preview != null && preview.removing() && Stock.creative()
                ? new HudModel.Line(Component.translatable("shapewright.living.ui.remove_creative"), HudModel.Tone.BAD) : null;
        return new HudModel(cells, -1, null, withMessage(now, caption));
    }

    private static List<HudModel.Line> withMessage(long now, @Nullable HudModel.Line caption) {
        List<HudModel.Line> lines = new ArrayList<>();
        if (caption != null) lines.add(caption);
        float age = (now - messageAt) / 1e9f;
        if (message != null && age < MESSAGE_SECONDS) {
            lines.add(new HudModel.Line(message.text(), message.tone(), Math.clamp((MESSAGE_SECONDS - age) * 2f, 0f, 1f)));
        }
        return lines;
    }

    private static void noticeChanges(long now) {
        Tool tool = LivingClient.tool();
        if (tool != lastTool) {
            lastTool = tool;
            toolSince = now;
        }
        Object context = tool;
        int style = -1;
        if (tool == Tool.STYLE) {
            Builds.Build b = target(tool);
            Spec s = targetSpec(tool);
            context = b == null ? null : b.id();
            style = s == null ? -1 : s.style();
        } else if (tool == Tool.OPENING) {
            style = LivingClient.openingType().ordinal();
        } else if (tool.draws()) {
            style = LivingClient.styleOf(LivingClient.drawKind());
        }
        ResourceLocation material = currentMaterial(tool);
        // Looking at another build, or picking another tool, is not scrolling
        if (Objects.equals(context, lastContext)) {
            if (style != lastStyle) styleSince = now;
            if (!Objects.equals(material, lastMaterial)) materialSince = now;
        } else {
            styleSince = materialSince = now - CHOOSER_NANOS;
        }
        lastContext = context;
        lastStyle = style;
        lastMaterial = material;
    }

    private static @Nullable ResourceLocation currentMaterial(Tool tool) {
        if (tool.draws()) return LivingClient.material();
        if (tool != Tool.STYLE) return null;
        Spec s = targetSpec(tool);
        return s == null ? null : s.material();
    }

    private static @Nullable Component styleName(Tool tool) {
        if (tool == Tool.OPENING) return Component.translatable(Opening.Type.values()[LivingClient.openingType().ordinal()].translationKey());
        if (tool == Tool.STYLE) {
            Spec s = targetSpec(tool);
            return s == null ? null : Component.translatable(s.kind().styleKey(s.style()));
        }
        if (!tool.draws()) return null;
        Kind k = LivingClient.drawKind();
        return Component.translatable(k.styleKey(LivingClient.styleOf(k)));
    }

    private static @Nullable HudModel materials(Tool tool, long now) {
        ResourceLocation current = currentMaterial(tool);
        List<Stock.Choice> list = Stock.choices();
        if (current == null || list.isEmpty()) return null;
        int index = Math.max(0, Stock.indexOf(current));
        int first = Math.clamp(index - MATERIAL_CELLS / 2, 0, Math.max(0, list.size() - MATERIAL_CELLS));
        List<HudModel.Cell> cells = list.subList(first, Math.min(list.size(), first + MATERIAL_CELLS)).stream()
                .map(c -> new HudModel.Cell(new ItemStack(c.item()), null)).toList();
        Stock.Choice chosen = list.get(index);
        var text = chosen.block().getName().copy();
        if (!Stock.creative() && chosen.have() >= 0) text.append("  " + chosen.have());
        HudModel.Line caption = new HudModel.Line(text,
                !Stock.creative() && chosen.network() > 0 ? HudModel.Tone.NETWORK : HudModel.Tone.PLAIN);
        return new HudModel(cells, index - first, null, withMessage(now, caption));
    }

    private static @Nullable HudModel cost(LivingClient.Preview preview, long now) {
        Plans.Diff diff = Plans.diff(preview.before(), preview.after());
        if (diff.cost().isEmpty()) return null;
        List<Map.Entry<Item, Integer>> entries = new ArrayList<>(diff.cost().entrySet());
        entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        List<HudModel.Cell> cells = new ArrayList<>();
        for (Map.Entry<Item, Integer> e : entries.subList(0, Math.min(entries.size(), COST_CELLS))) {
            Item item = e.getKey();
            int amount = e.getValue();
            // Green comes back, red you are short of, aqua comes out of the ME network
            String color = amount < 0 ? "§a+" : Stock.received() && Stock.total(item) < amount ? "§c"
                    : Stock.inventory(item) < amount && Stock.network(item) > 0 ? "§b" : "§f";
            cells.add(new HudModel.Cell(new ItemStack(item), color + compact(Math.abs(amount))));
        }
        boolean refund = preview.removing() || diff.needed() <= 0;
        Component label = preview.removing() ? Component.translatable("shapewright.living.ui.returns", diff.returned())
                : Component.translatable(refund ? "shapewright.living.ui.gives_back" : "shapewright.living.ui.needs");
        return new HudModel(cells, -1, null,
                withMessage(now, new HudModel.Line(label, refund ? HudModel.Tone.GOOD : HudModel.Tone.PLAIN)));
    }

    /** The build the editing tools are working on, with any restyle not sent yet. */
    private static @Nullable Spec targetSpec(Tool tool) {
        Builds.Build b = target(tool);
        if (b == null) return null;
        return b.id().equals(LivingClient.styleId()) && LivingClient.styleSpec() != null ? LivingClient.styleSpec() : b.spec();
    }

    private static Builds.Build target(Tool tool) {
        if (tool == Tool.STYLE && LivingClient.styleId() != null && LivingClient.styleSpec() != null) {
            Builds.Build b = Builds.get(LivingClient.styleId());
            if (b != null) return b;
        }
        return LivingClient.aimedEditable() == null ? null : LivingClient.aimed();
    }

    private static Component hint(Tool tool) {
        String key = switch (tool) {
            case WALL, FENCE, STAIRS, BRIDGE -> LivingClient.drawPoints().isEmpty()
                    ? "shapewright.living.ui.hint.draw_start" : "shapewright.living.ui.hint.drawing";
            case OPENING -> LivingClient.hoverOpening() != null ? "shapewright.living.ui.hint.opening_existing"
                    : "shapewright.living.ui.hint.opening";
            case GRAB -> LivingClient.drag() != null ? "shapewright.living.ui.hint.dragging" : "shapewright.living.ui.hint.grab";
            case STYLE -> "shapewright.living.ui.hint.style";
            case REMOVE -> "shapewright.living.ui.hint.remove";
        };
        return Component.translatable(key, KeyBindings.openRadialMenu.getTranslatedKeyMessage());
    }

    static String compact(int n) {
        if (n >= 100_000_000) return (n / 1_000_000) + "M";
        if (n >= 10_000) return (n / 1000) + "k";
        return Integer.toString(n);
    }
}
