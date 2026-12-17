package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.client.kit.KitButton;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.editor.Measure;
import io.github.watdafawx.shapewright.editor.client.EditorOverlay.Tone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.Util;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The View button's part of the screen: its panel, in place of the tool's, and what is written over the world.
 */
public final class ViewPanel {

    private static final int ROW = 18, LINE = 10, ROWS = 5;

    private record Row(String text, Tone tone) {}

    /** What the readout at the pointer last said. */
    private static List<String> said = List.of();

    private KitButton ruler, back, clear, hidden, bright, info;

    public static List<String> said() {
        return said;
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("shapewright.editor." + key, args);
    }

    private static Component toggle(String key, boolean on) {
        return text(key, Component.translatable(on ? "options.on" : "options.off"));
    }

    /** The buttons. {@code y} is where the panel starts. */
    void init(EditorScreen screen, int x, int y, int w) {
        y += 16;
        ruler = screen.button(x, y, w, 16, Component.empty(), b -> {
            ViewAids.ruler = !ViewAids.ruler;
            screen.letGo();
        });
        ruler.setTooltip(Tooltip.create(text("view.ruler.tooltip")));
        y += ROW;
        back = screen.button(x, y, w / 2 - 1, 16, text("view.back"), b -> ViewAids.removeLast());
        back.setTooltip(Tooltip.create(text("view.back.tooltip")));
        clear = screen.button(x + w / 2 + 1, y, w / 2 - 1, 16, text("view.clear"), b -> ViewAids.points.clear());
        y += ROW;
        hidden = screen.button(x, y, w, 16, Component.empty(), b -> ViewAids.showHidden = !ViewAids.showHidden);
        hidden.setTooltip(Tooltip.create(text("view.hidden.tooltip")));
        y += ROW;
        bright = screen.button(x, y, w, 16, Component.empty(), b -> {
            ViewAids.fullBright = !ViewAids.fullBright;
            ViewAids.relight();
        });
        bright.setTooltip(Tooltip.create(text("view.bright.tooltip")));
        y += ROW;
        info = screen.button(x, y, w, 16, Component.empty(), b -> ViewAids.blockInfo = !ViewAids.blockInfo);
        info.setTooltip(Tooltip.create(text("view.info.tooltip")));
    }

    void update() {
        ruler.setMessage(toggle("view.ruler", ViewAids.ruler));
        ruler.setSelected(ViewAids.ruler);
        back.active = !ViewAids.points.isEmpty();
        clear.active = !ViewAids.points.isEmpty();
        hidden.setMessage(toggle("view.hidden", ViewAids.showHidden));
        hidden.setSelected(ViewAids.showHidden);
        bright.setMessage(toggle("view.bright", ViewAids.fullBright));
        bright.setSelected(ViewAids.fullBright);
        info.setMessage(toggle("view.info", ViewAids.blockInfo));
        info.setSelected(ViewAids.blockInfo);
    }

    /** The panel's height, which grows with what the ruler has to say but never past {@code most}. */
    int height(int most) {
        int buttons = 16 + ROWS * ROW + 2;
        return buttons + rows((most - buttons - 4) / LINE).size() * LINE + 4;
    }

    /** The title and the ruler's figures. */
    void draw(GuiGraphics g, Font font, int x, int y, int w, int most) {
        KitUi.drawText(g, font, text("view.title"), x, y + 4, Role.TEXT);
        int buttons = 16 + ROWS * ROW + 2;
        int line = y + buttons;
        for (Row row : rows((most - buttons - 4) / LINE)) {
            g.drawString(font, font.plainSubstrByWidth(row.text(), w), x, line, row.tone().onPanel(), false);
            line += LINE;
        }
    }

    /** The total, then as many of the newest legs as fit in {@code room} lines. */
    private static List<Row> rows(int room) {
        List<BlockPos> points = ViewAids.points;
        List<Row> rows = new ArrayList<>();
        if (points.isEmpty()) {
            if (ViewAids.ruler) rows.add(new Row(text("view.click").getString(), Tone.MUTED));
            return rows;
        }
        if (points.size() == 1) {
            BlockPos at = points.getFirst();
            rows.add(new Row(text("view.from", at.getX(), at.getY(), at.getZ()).getString(), Tone.MUTED));
            return rows;
        }
        Measure.Leg total = Measure.total(points);
        rows.add(new Row(text("view.total", length(total)).getString(), Tone.ACCENT));
        rows.add(new Row(text("view.offsets", signed(total.dx()), signed(total.dy()), signed(total.dz())).getString(), Tone.TEXT));
        List<Measure.Leg> legs = Measure.legs(points);
        int shown = Math.max(0, Math.min(legs.size(), room - rows.size()));
        // One line goes to saying that some are left out
        if (shown < legs.size()) {
            shown = Math.max(0, shown - 1);
            rows.add(new Row(text("view.earlier", legs.size() - shown).getString(), Tone.MUTED));
        }
        for (int i = legs.size() - shown; i < legs.size(); i++) {
            Measure.Leg leg = legs.get(i);
            rows.add(new Row((i + 1) + ". " + length(leg) + "  " + offsets(leg), Tone.LEG));
        }
        return rows;
    }

    private static String length(Measure.Leg leg) {
        return String.format(Locale.ROOT, "%,.2f", leg.length());
    }

    private static String offsets(Measure.Leg leg) {
        return "(" + signed(leg.dx()) + ", " + signed(leg.dy()) + ", " + signed(leg.dz()) + ")";
    }

    private static String signed(int n) {
        return n > 0 ? "+" + n : Integer.toString(n);
    }

    /**
     * Each leg's figures over its middle, and the total over the last point. Where they would pile up, the newest
     * come first and the rest move aside, or are left to the panel.
     */
    static void labels(GuiGraphics g, Font font, int width, int height) {
        List<BlockPos> points = ViewAids.points;
        List<Measure.Leg> legs = Measure.legs(points);
        List<Rect2i> taken = new ArrayList<>();
        for (int i = legs.size() - 1; i >= 0; i--) {
            Vec3 middle = Vec3.atCenterOf(points.get(i)).lerp(Vec3.atCenterOf(points.get(i + 1)), 0.5);
            label(g, font, width, height, middle, 0, List.of(length(legs.get(i)), offsets(legs.get(i))), Tone.LEG, taken);
        }
        if (legs.size() > 1) {
            label(g, font, width, height, Vec3.atCenterOf(points.getLast()), -18,
                    List.of(text("view.total", length(Measure.total(points))).getString()), Tone.ACCENT, taken);
        }
        // The stretch a click would add
        BlockPos next = ViewAids.pointed;
        if (ViewAids.measuring() && next != null && !points.isEmpty() && !next.equals(points.getLast())) {
            label(g, font, width, height, Vec3.atCenterOf(next), -18,
                    List.of(length(Measure.Leg.between(points.getLast(), next))), Tone.MUTED, taken);
        }
    }

    private static void label(GuiGraphics g, Font font, int width, int height, Vec3 point, int lift,
                              List<String> lines, Tone tone, List<Rect2i> taken) {
        double[] at = EditorSession.project(point);
        if (at == null || Math.abs(at[0]) > 1 || Math.abs(at[1]) > 1) return;
        int x = (int) ((at[0] + 1) / 2 * width), y = (int) ((1 - at[1]) / 2 * height) + lift - lines.size() * LINE / 2;
        int w = 0;
        for (String line : lines) w = Math.max(w, font.width(line));
        Rect2i box = free(x - w / 2 - 5, y - 4, w + 10, lines.size() * LINE + 5, taken);
        if (box == null) return;
        taken.add(box);
        y = box.getY() + 3;
        EditorOverlay.box(g, box.getX(), box.getY(), box.getWidth(), box.getHeight());
        for (String line : lines) {
            EditorOverlay.text(g, font, line, x - font.width(line) / 2, y, tone);
            y += LINE;
        }
    }

    /** The nearest place at or just above or below where a label wants to be that no other has, or null. */
    private static @Nullable Rect2i free(int x, int y, int w, int h, List<Rect2i> taken) {
        for (int step : new int[]{0, 1, -1, 2, -2}) {
            int top = y + step * (h + 1);
            if (taken.stream().noneMatch(other -> x < other.getX() + other.getWidth() && other.getX() < x + w
                    && top < other.getY() + other.getHeight() && other.getY() < top + h)) {
                return new Rect2i(x, top, w, h);
            }
        }
        return null;
    }

    /**
     * The block pointed at, beside the pointer, kept left of {@code right} and above {@code bottom}: its name,
     * where it is and its biome.
     */
    static void readout(GuiGraphics g, Font font, int mouseX, int mouseY, int right, int bottom) {
        ClientLevel level = Minecraft.getInstance().level;
        BlockPos at = ViewAids.pointed;
        said = List.of();
        if (!ViewAids.blockInfo || level == null || at == null) return;
        String biome = level.getBiome(at).unwrapKey().map(ResourceKey::location)
                .map(id -> Component.translatable(Util.makeDescriptionId("biome", id)).getString()).orElse("?");
        said = List.of(level.getBlockState(at).getBlock().getName().getString(),
                at.getX() + ", " + at.getY() + ", " + at.getZ(), biome);
        int w = 0;
        for (String line : said) w = Math.max(w, font.width(line));
        int h = said.size() * LINE;
        int x = mouseX + 10, y = mouseY + 10;
        if (x + w + 3 > right) x = mouseX - 10 - w;
        if (y + h + 2 > bottom) y = mouseY - 6 - h;
        x = Math.max(4, x);
        g.pose().pushPose();
        // Over the panels, should it reach one
        g.pose().translate(0, 0, 200);
        EditorOverlay.box(g, x - 5, y - 5, w + 10, h + 6);
        for (int i = 0; i < said.size(); i++) EditorOverlay.text(g, font, said.get(i), x, y + i * LINE, i == 0 ? Tone.TEXT : Tone.MUTED);
        g.pose().popPose();
    }
}
