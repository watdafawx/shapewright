package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.render.RoomGuides;
import io.github.watdafawx.shapewright.shape.RoomGuide;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The machines a themed room has places for: what they are and how many, by mod. The one under the mouse, or the one
 * clicked, is the {@link #marked()} entry, whose spots the screen shows in its preview.
 */
final class RoomMachineList {

    private static final int ROW = 18, HEAD = 13;

    /** A heading (no entry) or a machine. */
    private record Line(String text, RoomGuide.@Nullable Entry entry) {
        int height() { return entry == null ? HEAD : ROW; }
    }

    private final ScrollBar bar = new ScrollBar();
    private List<Line> lines = List.of();
    private int x, y, w, h, scroll;
    private RoomGuide.@Nullable Entry picked, hovered;

    void show(RoomGuide guide) {
        List<Line> out = new ArrayList<>();
        String last = null;
        for (RoomGuide.Entry e : guide.entries()) {
            String head = e.kind().equals("machine") && e.id() != null ? Services.PLATFORM.modName(e.id().substring(0, e.id().indexOf(':')))
                    : I18n.get("shapewright.room_guide.kind." + e.kind());
            if (!head.equals(last)) out.add(new Line(head, null));
            last = head;
            out.add(new Line(RoomGuides.name(e), e));
        }
        lines = out;
        scroll = 0;
        picked = hovered = null;
    }

    void place(int x, int y, int w, int h) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
        scroll = Math.clamp(scroll, 0, maxScroll());
    }

    boolean isEmpty() { return lines.isEmpty(); }

    RoomGuide.@Nullable Entry marked() { return hovered != null ? hovered : picked; }

    /** Picks the machine with this block id, as a click on it would. */
    void pick(@Nullable String id) {
        picked = null;
        int at = 0;
        for (Line line : lines) {
            if (line.entry() != null && id != null && id.equals(line.entry().id())) {
                picked = line.entry();
                scroll = Math.clamp(at - h / 2, 0, maxScroll());
                return;
            }
            at += line.height();
        }
    }

    private int total() { return lines.stream().mapToInt(Line::height).sum(); }
    private int maxScroll() { return Math.max(0, total() - h); }
    private int rowW() { return maxScroll() > 0 ? w - ScrollBar.WIDTH - 2 : w; }

    private boolean over(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    private @Nullable Line lineAt(double mx, double my) {
        if (!over(mx, my) || mx >= x + rowW()) return null;
        int at = y - scroll;
        for (Line line : lines) {
            if (my >= at && my < at + line.height()) return line;
            at += line.height();
        }
        return null;
    }

    void render(GuiGraphics g, Font font, int mouseX, int mouseY) {
        Line under = bar.dragging() ? null : lineAt(mouseX, mouseY);
        hovered = under == null ? null : under.entry();
        g.enableScissor(x, y, x + w, y + h);
        int at = y - scroll;
        for (Line line : lines) {
            if (at + line.height() > y && at < y + h) row(g, font, line, at);
            at += line.height();
        }
        g.disableScissor();
        if (maxScroll() > 0) bar.render(g, x + w - ScrollBar.WIDTH, y, h, total(), h, scroll, mouseX, mouseY);
        if (hovered != null) tooltip(g, font, hovered, mouseX, mouseY);
    }

    private void row(GuiGraphics g, Font font, Line line, int at) {
        RoomGuide.Entry e = line.entry();
        if (e == null) {
            g.drawString(font, font.plainSubstrByWidth(line.text(), rowW()), x, at + 3, KitUi.color(Role.MUTED), false);
            return;
        }
        boolean selected = e == picked;
        KitUi.row(g, x, at, rowW(), ROW - 1, e == hovered, selected);
        ItemStack icon = RoomGuides.icon(e);
        if (!icon.isEmpty()) g.renderItem(icon, x + 1, at);
        else g.fill(x + 6, at + 5, x + 12, at + 11, 0xFF000000 | RoomGuides.color(e));
        String count = "×" + e.count();
        int right = x + rowW() - 4 - font.width(count), room = right - 4 - (x + 20);
        String name = font.width(line.text()) <= room ? line.text() : font.plainSubstrByWidth(line.text(), room - font.width("…")) + "…";
        g.drawString(font, name, x + 20, at + 5, RoomGuides.installed(e) ? KitText.rowText(selected) : KitText.rowMuted(selected), false);
        g.drawString(font, count, right, at + 5, KitText.rowMuted(selected), false);
    }

    private void tooltip(GuiGraphics g, Font font, RoomGuide.Entry e, int mouseX, int mouseY) {
        List<Component> text = new ArrayList<>();
        text.add(Component.literal(RoomGuides.name(e)));
        text.add(Component.translatable(e.whole() ? "shapewright.room_guide.machines" : "shapewright.room_guide.blocks", e.count()));
        if (!RoomGuides.installed(e)) text.add(Component.translatable("shapewright.room_guide.not_installed"));
        g.renderTooltip(font, text, Optional.empty(), mouseX, mouseY);
    }

    boolean mouseClicked(double mx, double my) {
        if (bar.press(mx, my, x + w - ScrollBar.WIDTH, y, h, total(), h, scroll, v -> scroll = v)) return true;
        Line line = lineAt(mx, my);
        if (line == null || line.entry() == null) return false;
        picked = picked == line.entry() ? null : line.entry();
        return true;
    }

    boolean mouseDragged(double my) { return bar.drag(my, y, h, total(), h, v -> scroll = v); }

    void mouseReleased() { bar.release(); }

    boolean mouseScrolled(double mx, double my, double amount) {
        if (!over(mx, my)) return false;
        scroll = Math.clamp(scroll - (int) Math.round(amount * ROW), 0, maxScroll());
        return true;
    }
}
