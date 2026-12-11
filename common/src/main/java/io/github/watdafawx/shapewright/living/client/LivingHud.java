package io.github.watdafawx.shapewright.living.client;

import io.github.watdafawx.shapewright.living.Kind;
import io.github.watdafawx.shapewright.living.Material;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.living.net.LivingStatusS2C;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The hammer's HUD: a tool bar above the hotbar with real item icons, one context line and one hint line, a cost
 * line for what is previewed, a style carousel and a material list while choosing, and short toasts.
 * Kept to the bottom middle and the right edge, so the crosshair and most of the view stay free.
 */
final class LivingHud {

    static final int GOLD = 0xFFF2C14E, CYAN = 0xFF5CD6EB, RED = 0xFFFF6B6B, GREEN = 0xFF6EE07A, MUTED = 0xFFA9B1C2,
            TEXT = 0xFFF1F3F7, PANEL = 0xD0101318, PANEL_SOFT = 0xA8101318, SLOT = 0xFF1C212B, SLOT_EDGE = 0xFF2E3544;

    private static final int SLOT_SIZE = 20, SLOT_BIG = 26, GAP = 3;
    private static final long TOAST_NANOS = 3_200_000_000L;
    /** How long the style carousel / material list stay up after a change made without the STYLE tool. */
    private static final long CHOOSER_NANOS = 1_600_000_000L;

    private record Toast(Component text, ItemStack icon, int color, long at) {}

    private static final List<Toast> toasts = new ArrayList<>();
    private static long carouselBump;
    private static int carouselDir;
    private static long lastStyleChange, lastMaterialChange;
    private static int lastStyleSeen = Integer.MIN_VALUE;
    private static ResourceLocation lastMaterialSeen;

    private LivingHud() {}

    // ---- toasts -------------------------------------------------------------------------------------

    static void toast(Component text, ItemStack icon, int color) {
        long now = System.nanoTime();
        // The same message again just refreshes the old one
        toasts.removeIf(t -> t.text().getString().equals(text.getString()));
        toasts.add(new Toast(text, icon, color, now));
        while (toasts.size() > 4) toasts.removeFirst();
    }

    static void tick() {
        long now = System.nanoTime();
        toasts.removeIf(t -> now - t.at() > TOAST_NANOS);
    }

    static void bumpCarousel() {
        carouselBump = System.nanoTime();
    }

    static void onStatus(LivingStatusS2C packet) {
        if (!packet.ok()) {
            Component msg = packet.message().getString().isEmpty()
                    ? Component.translatable("shapewright.living.ui.toast.refused") : packet.message();
            toast(msg, ItemStack.EMPTY, RED);
            return;
        }
        int shown = 0;
        for (LivingStatusS2C.Amount a : packet.used()) {
            if (shown++ >= 3) break;
            Component name = new ItemStack(a.item()).getHoverName();
            String key = a.network() >= a.count() ? "shapewright.living.ui.toast.used_ae2"
                    : a.network() > 0 ? "shapewright.living.ui.toast.used_mixed" : "shapewright.living.ui.toast.used";
            toast(Component.translatable(key, a.count(), name, a.network()), new ItemStack(a.item()), a.network() > 0 ? CYAN : TEXT);
        }
        for (LivingStatusS2C.Amount a : packet.refunded()) {
            if (shown++ >= 4) break;
            Component name = new ItemStack(a.item()).getHoverName();
            String key = a.network() > 0 ? "shapewright.living.ui.toast.returned_ae2" : "shapewright.living.ui.toast.returned";
            toast(Component.translatable(key, a.count(), name), new ItemStack(a.item()), GREEN);
        }
        int more = packet.used().size() + packet.refunded().size() - shown;
        if (more > 0) toast(Component.translatable("shapewright.living.ui.toast.more", more), ItemStack.EMPTY, MUTED);
        if (shown == 0 && !packet.message().getString().isEmpty()) toast(packet.message(), ItemStack.EMPTY, GREEN);
    }

    // ---- drawing ------------------------------------------------------------------------------------

    static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.player == null || mc.screen != null) return;
        Font font = mc.font;
        int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
        long now = System.nanoTime();
        noticeChanges(now);

        Tool tool = LivingClient.tool();
        boolean creative = Stock.creative();
        boolean menu = LivingClient.menuHeld() && !Screen.hasShiftDown();

        // ---- tool bar -----------------------------------------------------------------------------
        Tool[] tools = Tool.values();
        int barW = (tools.length - 1) * SLOT_SIZE + SLOT_BIG + (tools.length - 1) * GAP;
        int barBottom = h - (creative ? 28 : 56);
        int barTop = barBottom - SLOT_BIG;
        int x0 = w / 2 - barW / 2;
        g.fill(x0 - 4, barTop - 3, x0 + barW + 4, barBottom + 3, menu ? 0xE0101318 : PANEL);
        int x = x0;
        float pulse = (float) (0.5 + 0.5 * Math.sin(now / 1e9 * 4));
        for (Tool t : tools) {
            boolean on = t == tool;
            int size = on ? SLOT_BIG : SLOT_SIZE;
            int y = barBottom - size;
            g.fill(x, y, x + size, y + size, on ? 0xFF2A2412 : SLOT);
            // Accent under each tool: gold draws, cyan edits, red takes down
            g.fill(x + 2, y + size - 2, x + size - 2, y + size - 1, on ? t.color : (t.color & 0x00FFFFFF) | 0x70000000);
            if (on) {
                int glow = Fx.lerpColor(t.color, 0xFFFFFFFF, pulse * 0.35f);
                g.renderOutline(x - 1, y - 1, size + 2, size + 2, glow);
                g.renderOutline(x - 2, y - 2, size + 4, size + 4, (glow & 0x00FFFFFF) | 0x50000000);
                g.pose().pushPose();
                g.pose().translate(x + size / 2f, y + size / 2f - 1, 0);
                g.pose().scale(1.3f, 1.3f, 1f);
                g.renderItem(t.icon(), -8, -8);
                g.pose().popPose();
            } else {
                g.renderOutline(x, y, size, size, SLOT_EDGE);
                g.renderItem(t.icon(), x + 2, y + 2);
                if (!menu) g.fill(x + 1, y + 1, x + size - 1, y + size - 2, 0x40101318);
            }
            x += size + GAP;
        }

        // ---- lines above the bar, stacked upwards ---------------------------------------------------
        int cursorY = barTop - 4;
        Component title = title(tool);
        cursorY -= 10;
        centered(g, font, title, w / 2, cursorY, tool.color, PANEL_SOFT);

        boolean carousel = showCarousel(tool, now);
        if (carousel) {
            cursorY -= 24;
            drawCarousel(g, font, w / 2, cursorY, tool, now);
        } else {
            cursorY -= 12;
            centered(g, font, hint(tool, menu), w / 2, cursorY, MUTED, PANEL_SOFT);
        }

        LivingClient.CraftOffer offer = LivingClient.craftOffer();
        if (offer != null) {
            cursorY -= 22;
            drawMissing(g, font, w / 2, cursorY, offer);
        }

        LivingClient.Preview preview = LivingClient.preview();
        if (preview != null && !creative) {
            Plans.Diff diff = Plans.diff(preview.before(), preview.after());
            if (!diff.cost().isEmpty()) {
                cursorY -= 22;
                drawCost(g, font, w / 2, cursorY, diff, preview.removing());
            }
        } else if (preview != null && preview.removing()) {
            cursorY -= 14;
            centered(g, font, Component.translatable("shapewright.living.ui.remove_creative"), w / 2, cursorY, RED, PANEL_SOFT);
        }

        // ---- material list on the right ---------------------------------------------------------------
        if (showMaterials(tool, now)) drawMaterials(g, font, w, h);

        drawToasts(g, font, w, now);
    }

    private static void noticeChanges(long now) {
        Kind k = LivingClient.drawKind();
        int style = LivingClient.tool() == Tool.OPENING ? 1000 + LivingClient.openingType().ordinal()
                : k.ordinal() * 100 + LivingClient.styleOf(k);
        if (style != lastStyleSeen) {
            if (lastStyleSeen != Integer.MIN_VALUE) {
                lastStyleChange = now;
                carouselBump = now;
                carouselDir = Integer.compare(style, lastStyleSeen);
            }
            lastStyleSeen = style;
        }
        ResourceLocation m = LivingClient.material();
        if (!m.equals(lastMaterialSeen)) {
            if (lastMaterialSeen != null) lastMaterialChange = now;
            lastMaterialSeen = m;
        }
    }

    private static Component title(Tool tool) {
        MutableComponent c = Component.translatable(tool.nameKey()).copy();
        Component dot = Component.literal("  ·  ");
        if (tool.draws()) {
            Kind k = LivingClient.drawKind();
            c.append(dot).append(Component.translatable(k.styleKey(LivingClient.styleOf(k))));
            c.append(dot).append(Material.of(LivingClient.material()).base().getName());
            c.append(dot).append(LivingClient.usesWidth(k)
                    ? Component.translatable("shapewright.living.ui.size.wide", LivingClient.widthOf(k))
                    : Component.translatable("shapewright.living.ui.size.high", LivingClient.heightOf(k)));
            List<?> pts = LivingClient.drawPoints();
            if (!pts.isEmpty()) {
                Spec s = LivingClient.drawSpec();
                double len = s == null ? 0 : LivingClient.paths(s).length();
                c.append(dot).append(Component.translatable("shapewright.living.ui.length", (int) Math.round(len)));
            }
        } else if (tool == Tool.OPENING) {
            c.append(dot).append(Component.translatable(LivingClient.openingType().translationKey()));
        } else {
            Builds.Build b = target(tool);
            if (b != null) {
                Spec s = tool == Tool.STYLE && b.id().equals(LivingClient.styleId()) && LivingClient.styleSpec() != null
                        ? LivingClient.styleSpec() : b.spec();
                c.append(dot).append(Component.translatable(s.kind().translationKey()));
                c.append(dot).append(Material.of(s.material()).base().getName());
            }
        }
        return c;
    }

    private static Builds.Build target(Tool tool) {
        if (tool == Tool.GRAB) {
            LivingClient.Drag d = LivingClient.drag();
            if (d != null) return Builds.get(d.id());
            LivingClient.Handle hh = LivingClient.hoverHandle();
            return hh == null ? null : Builds.get(hh.id());
        }
        if (tool == Tool.STYLE && LivingClient.styleId() != null && LivingClient.styleSpec() != null) {
            Builds.Build b = Builds.get(LivingClient.styleId());
            if (b != null) return b;
        }
        return LivingClient.aimed();
    }

    private static Component hint(Tool tool, boolean menu) {
        if (menu) return Component.translatable("shapewright.living.ui.hint.menu");
        String key = switch (tool) {
            case WALL, FENCE, STAIRS, BRIDGE -> LivingClient.drawPoints().isEmpty()
                    ? (LivingClient.cursor() == null ? "shapewright.living.ui.hint.draw_aim" : "shapewright.living.ui.hint.draw_start")
                    : "shapewright.living.ui.hint.drawing";
            case OPENING -> LivingClient.aimedEditable() == null ? "shapewright.living.ui.hint.aim_wall"
                    : LivingClient.hoverOpening() != null ? "shapewright.living.ui.hint.opening_existing"
                    : "shapewright.living.ui.hint.opening";
            case GRAB -> LivingClient.drag() != null ? "shapewright.living.ui.hint.dragging"
                    : LivingClient.hoverHandle() != null ? "shapewright.living.ui.hint.grab_ready"
                    : LivingClient.handles().isEmpty() ? "shapewright.living.ui.hint.grab_none" : "shapewright.living.ui.hint.grab";
            case STYLE -> LivingClient.aimed() != null && LivingClient.aimedEditable() == null ? "shapewright.living.ui.hint.not_yours"
                    : LivingClient.aimedEditable() == null && LivingClient.styleId() == null ? "shapewright.living.ui.hint.aim_build"
                    : "shapewright.living.ui.hint.style";
            case REMOVE -> LivingClient.aimed() != null && LivingClient.aimedEditable() == null ? "shapewright.living.ui.hint.not_yours"
                    : LivingClient.aimedEditable() == null ? "shapewright.living.ui.hint.aim_build" : "shapewright.living.ui.hint.remove";
        };
        return Component.translatable(key, KeyBindings.openRadialMenu.getTranslatedKeyMessage());
    }

    // ---- style carousel -------------------------------------------------------------------------------

    private static boolean showCarousel(Tool tool, long now) {
        if (tool == Tool.STYLE) return target(tool) != null && (LivingClient.aimedEditable() != null || LivingClient.styleId() != null);
        if (tool == Tool.OPENING) return now - lastStyleChange < CHOOSER_NANOS || Screen.hasControlDown();
        if (tool.draws()) return now - lastStyleChange < CHOOSER_NANOS || Screen.hasControlDown() && !Screen.hasShiftDown();
        return false;
    }

    /** previous · CURRENT · next, sliding a little when it changes. */
    private static void drawCarousel(GuiGraphics g, Font font, int cx, int y, Tool tool, long now) {
        List<Component> names = new ArrayList<>();
        int current;
        if (tool == Tool.OPENING) {
            for (var t : io.github.watdafawx.shapewright.living.Opening.Type.values()) names.add(Component.translatable(t.translationKey()));
            current = LivingClient.openingType().ordinal();
        } else {
            Kind k;
            int style;
            if (tool == Tool.STYLE) {
                Builds.Build b = target(tool);
                if (b == null) return;
                Spec s = b.id().equals(LivingClient.styleId()) && LivingClient.styleSpec() != null ? LivingClient.styleSpec() : b.spec();
                k = s.kind();
                style = s.style();
            } else {
                k = LivingClient.drawKind();
                style = LivingClient.styleOf(k);
            }
            for (int i = 0; i < k.styleCount(); i++) names.add(Component.translatable(k.styleKey(i)));
            current = style;
        }
        int n = names.size();
        Component prev = names.get(Math.floorMod(current - 1, n)), cur = names.get(current), next = names.get(Math.floorMod(current + 1, n));
        int curW = font.width(cur) + 20;
        int sideW = 76;
        int total = curW + sideW * 2 + 8;
        g.fill(cx - total / 2 - 2, y - 2, cx + total / 2 + 2, y + 20, PANEL);
        // Slide: the new current name eases in from the side it came from
        float t = Math.min(1f, (now - carouselBump) / 160_000_000f);
        int slide = Math.round((1 - t) * (1 - t) * 10 * carouselDir);

        int left = cx - curW / 2 - 4 - sideW, right = cx + curW / 2 + 4;
        sideLabel(g, font, prev, left, y + 5, sideW, true);
        sideLabel(g, font, next, right, y + 5, sideW, false);
        int bx = cx - curW / 2;
        g.fill(bx, y, bx + curW, y + 18, 0xFF2A2412);
        g.renderOutline(bx, y, curW, 18, GOLD);
        g.drawString(font, cur, cx - font.width(cur) / 2 + slide, y + 5, 0xFFFFFFFF, true);
        // Position dots
        int dotsW = n * 4;
        for (int i = 0; i < n; i++) {
            int dx = cx - dotsW / 2 + i * 4;
            g.fill(dx, y + 21, dx + 2, y + 23, i == current ? GOLD : 0xFF505868);
        }
    }

    private static void sideLabel(GuiGraphics g, Font font, Component text, int x, int y, int width, boolean leftSide) {
        String s = font.plainSubstrByWidth(text.getString(), width - 12);
        int tw = font.width(s);
        if (leftSide) {
            g.drawString(font, "◀", x + 1, y, 0xFF7A8396, false);
            g.drawString(font, s, x + width - tw, y, 0xFFC3CAD6, true);
        } else {
            g.drawString(font, s, x, y, 0xFFC3CAD6, true);
            g.drawString(font, "▶", x + width - 7, y, 0xFF7A8396, false);
        }
    }

    // ---- materials ------------------------------------------------------------------------------------

    private static boolean showMaterials(Tool tool, long now) {
        if (tool == Tool.STYLE) return target(tool) != null && (LivingClient.aimedEditable() != null || LivingClient.styleId() != null);
        if (!tool.draws()) return false;
        return now - lastMaterialChange < CHOOSER_NANOS || Screen.hasShiftDown() && !Screen.hasControlDown() && !LivingClient.isBusy();
    }

    private static void drawMaterials(GuiGraphics g, Font font, int w, int h) {
        List<Stock.Choice> list = Stock.choices();
        boolean creative = Stock.creative();
        ResourceLocation current;
        if (LivingClient.tool() == Tool.STYLE) {
            Builds.Build b = target(Tool.STYLE);
            if (b == null) return;
            current = b.id().equals(LivingClient.styleId()) && LivingClient.styleSpec() != null
                    ? LivingClient.styleSpec().material() : b.spec().material();
        } else {
            current = LivingClient.material();
        }
        int rowH = 20, panelW = 164, rows = 7;
        int x = w - panelW - 6;
        int top = h / 2 - (rows * rowH) / 2;
        g.fill(x - 3, top - 15, x + panelW + 3, top + rows * rowH + 3, PANEL);
        g.drawString(font, Component.translatable("shapewright.living.ui.materials"), x + 2, top - 11, GOLD, true);
        if (list.isEmpty()) {
            g.drawString(font, Component.translatable(Stock.received() ? "shapewright.living.ui.no_materials" : "shapewright.living.ui.loading"),
                    x + 2, top + 6, MUTED, true);
            return;
        }
        int idx = Math.max(0, Stock.indexOf(current));
        int first = Math.clamp(idx - rows / 2, 0, Math.max(0, list.size() - rows));
        for (int r = 0; r < rows && first + r < list.size(); r++) {
            Stock.Choice c = list.get(first + r);
            boolean on = c.id().equals(current);
            int y = top + r * rowH;
            if (on) {
                g.fill(x, y, x + panelW, y + rowH - 1, 0xFF2A2412);
                g.renderOutline(x, y, panelW, rowH - 1, GOLD);
            }
            g.renderItem(new ItemStack(c.item()), x + 2, y + 1);
            String count = creative ? "∞" : c.have() < 0 ? "?" : compact(c.have());
            int countColor = creative ? MUTED : c.have() <= 0 ? RED : TEXT;
            int countW = font.width(count);
            int tagW = c.network() > 0 && !creative ? font.width("AE2") + 8 : 0;
            int nameW = panelW - 24 - countW - 8 - tagW;
            String name = font.plainSubstrByWidth(c.block().getName().getString(), nameW);
            g.drawString(font, name, x + 21, y + 6, on ? 0xFFFFFFFF : 0xFFC3CAD6, true);
            g.drawString(font, count, x + panelW - countW - 3, y + 6, countColor, true);
            if (tagW > 0) {
                // A chip, so it never reads as part of the number
                int tx = x + panelW - countW - 3 - tagW;
                g.fill(tx, y + 4, tx + tagW - 4, y + 15, 0xFF123640);
                g.drawString(font, "AE2", tx + 2, y + 6, CYAN, false);
            }
        }
        if (first > 0) g.drawString(font, "▲", x + panelW / 2 - 3, top - 11, MUTED, false);
        if (first + rows < list.size()) g.drawString(font, "▼", x + panelW / 2 - 3, top + rows * rowH - 4, MUTED, false);
    }

    // ---- cost ---------------------------------------------------------------------------------------

    private static void drawCost(GuiGraphics g, Font font, int cx, int y, Plans.Diff diff, boolean removing) {
        List<Map.Entry<Item, Integer>> entries = new ArrayList<>(diff.cost().entrySet());
        entries.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        int shown = Math.min(entries.size(), 6);
        Component label = removing ? Component.translatable("shapewright.living.ui.returns", diff.returned())
                : diff.needed() > 0 ? Component.translatable("shapewright.living.ui.needs") : Component.translatable("shapewright.living.ui.gives_back");
        int labelW = font.width(label) + 6;
        List<String> texts = new ArrayList<>();
        int itemsW = 0;
        for (int i = 0; i < shown; i++) {
            int v = entries.get(i).getValue();
            String t = v > 0 ? compact(v) + "/" + (Stock.received() ? compact(Stock.total(entries.get(i).getKey())) : "?") : "+" + compact(-v);
            texts.add(t);
            itemsW += 18 + font.width(t) + 8;
        }
        int more = entries.size() - shown;
        String moreText = more > 0 ? "+" + more : "";
        int total = labelW + itemsW + (more > 0 ? font.width(moreText) + 4 : 0);
        int x = cx - total / 2;
        g.fill(x - 4, y - 2, x + total + 4, y + 18, PANEL);
        boolean anyShort = false;
        g.drawString(font, label, x, y + 5, removing ? GREEN : TEXT, true);
        x += labelW;
        for (int i = 0; i < shown; i++) {
            Item item = entries.get(i).getKey();
            int v = entries.get(i).getValue();
            g.renderItem(new ItemStack(item), x, y);
            int color;
            boolean ae2 = false;
            if (v > 0) {
                int inv = Stock.inventory(item), all = Stock.total(item);
                boolean enough = !Stock.received() || all >= v;
                anyShort |= !enough;
                ae2 = enough && inv < v && Stock.network(item) > 0;
                color = !Stock.received() ? MUTED : enough ? GREEN : RED;
            } else {
                color = CYAN;
            }
            g.drawString(font, texts.get(i), x + 18, y + 5, color, true);
            if (ae2) {
                g.pose().pushPose();
                g.pose().translate(x + 10, y - 2, 200);
                g.pose().scale(0.6f, 0.6f, 1f);
                g.drawString(font, "AE2", 0, 0, CYAN, true);
                g.pose().popPose();
            }
            x += 18 + font.width(texts.get(i)) + 8;
        }
        if (more > 0) g.drawString(font, moreText, x, y + 5, MUTED, true);
        if (anyShort) g.fill(cx - total / 2 - 4, y + 18, cx + total / 2 + 4, y + 19, RED);
    }

    private static void drawMissing(GuiGraphics g, Font font, int cx, int y, LivingClient.CraftOffer offer) {
        boolean craftable = offer.missing().stream().anyMatch(LivingStatusS2C.Missing::craftable);
        Component label = Component.translatable("shapewright.living.ui.missing");
        Component action = craftable ? Component.translatable("shapewright.living.ui.craft_enter") : Component.empty();
        int shown = Math.min(offer.missing().size(), 5);
        int itemsW = 0;
        for (int i = 0; i < shown; i++) itemsW += 18 + font.width(compact(offer.missing().get(i).count())) + 6;
        int total = font.width(label) + 6 + itemsW + (craftable ? font.width(action) + 4 : 0);
        int x = cx - total / 2;
        g.fill(x - 4, y - 2, x + total + 4, y + 18, 0xE0301214);
        g.renderOutline(x - 4, y - 2, total + 8, 20, RED);
        g.drawString(font, label, x, y + 5, RED, true);
        x += font.width(label) + 6;
        for (int i = 0; i < shown; i++) {
            LivingStatusS2C.Missing m = offer.missing().get(i);
            g.renderItem(new ItemStack(m.item()), x, y);
            String n = compact(m.count());
            g.drawString(font, n, x + 18, y + 5, m.craftable() ? CYAN : RED, true);
            x += 18 + font.width(n) + 6;
        }
        if (craftable) g.drawString(font, action, x, y + 5, 0xFFFFFFFF, true);
    }

    // ---- toasts ---------------------------------------------------------------------------------------

    private static void drawToasts(GuiGraphics g, Font font, int w, long now) {
        int y = 8;
        Iterator<Toast> it = toasts.iterator();
        while (it.hasNext()) {
            Toast t = it.next();
            float age = (now - t.at()) / 1e9f;
            float life = TOAST_NANOS / 1e9f;
            float alpha = Math.min(1f, Math.min(age / 0.12f, (life - age) / 0.4f));
            if (alpha <= 0.02f) continue;
            int slideIn = Math.round((1 - Math.min(1f, age / 0.15f)) * -12);
            boolean icon = !t.icon().isEmpty();
            int tw = font.width(t.text()) + (icon ? 20 : 0) + 12;
            // Top left: clear of boss bars and of whatever a pack puts in the middle
            int x = 6 + slideIn;
            int yy = y;
            int a = Math.round(alpha * 0xD0) << 24;
            g.fill(x, yy, x + tw, yy + 18, a | 0x101318);
            g.fill(x, yy, x + 2, yy + 18, (Math.round(alpha * 255) << 24) | (t.color() & 0xFFFFFF));
            int tx = x + 7;
            if (icon && alpha > 0.5f) g.renderItem(t.icon(), tx, yy + 1);
            if (icon) tx += 20;
            g.drawString(font, t.text(), tx, yy + 5, (Math.max(5, Math.round(alpha * 255)) << 24) | (t.color() & 0xFFFFFF), true);
            y += 21;
        }
    }

    // ---- helpers --------------------------------------------------------------------------------------

    private static void centered(GuiGraphics g, Font font, Component text, int cx, int y, int color, int backdrop) {
        int tw = font.width(text);
        g.fill(cx - tw / 2 - 4, y - 2, cx + tw / 2 + 4, y + 10, backdrop);
        g.drawString(font, text, cx - tw / 2, y, color, true);
    }

    static String compact(int n) {
        if (n >= 100_000_000) return (n / 1_000_000) + "M";
        if (n >= 10_000) return (n / 1000) + "k";
        return Integer.toString(n);
    }
}
