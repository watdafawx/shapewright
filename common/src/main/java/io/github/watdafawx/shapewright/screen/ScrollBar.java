package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.KitScrollbar;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import net.minecraft.client.gui.GuiGraphics;

import java.util.function.IntConsumer;

/**
 * A draggable scrollbar beside a list scrolled by whole rows. The list keeps the offset; this draws it and turns
 * clicks and drags on the bar into new ones. A click on the track jumps there and drags on.
 */
public final class ScrollBar {

    /** The kit's small scrollbar: AE2's 7 px track with its fixed 15 px thumb. */
    public static final int WIDTH = KitScrollbar.SMALL_W;

    private boolean dragging;
    /** Where in the thumb it was picked up, from its top. */
    private double grab;

    public boolean dragging() {
        return dragging;
    }

    public static int thumbHeight(int height, int total, int visible) {
        // AE2's thumb is always the same size, however long the list is
        return Math.min(height, KitScrollbar.THUMB_H);
    }

    public static int thumbTop(int y, int height, int total, int visible, int offset) {
        int most = total - visible;
        if (most <= 0) return y;
        return y + (int) Math.round((double) (height - thumbHeight(height, total, visible)) * offset / most);
    }

    /** The offset that puts the thumb's top at {@code top}. */
    public static int offsetAt(double top, int y, int height, int total, int visible) {
        int most = total - visible, travel = height - thumbHeight(height, total, visible);
        if (most <= 0 || travel <= 0) return 0;
        return (int) Math.max(0, Math.min(most, Math.round((top - y) / travel * most)));
    }

    public void render(GuiGraphics g, int x, int y, int height, int total, int visible, int offset,
                       int mouseX, int mouseY) {
        if (total <= visible) {
            KitScrollbar.paint(g, KitTheme.get(), x, y, WIDTH, height, y, false, false);
            return;
        }
        int top = thumbTop(y, height, total, visible, offset);
        int bottom = top + thumbHeight(height, total, visible);
        boolean lit = dragging || mouseX >= x && mouseX < x + WIDTH && mouseY >= top && mouseY < bottom;
        KitScrollbar.paint(g, KitTheme.get(), x, y, WIDTH, height, top, true, lit);
    }

    /** @return true when the click was on the bar; {@code set} then has the offset it asks for */
    public boolean press(double mouseX, double mouseY, int x, int y, int height, int total, int visible, int offset,
                         IntConsumer set) {
        if (total <= visible || mouseX < x || mouseX >= x + WIDTH || mouseY < y || mouseY >= y + height) return false;
        int top = thumbTop(y, height, total, visible, offset), thumb = thumbHeight(height, total, visible);
        grab = mouseY >= top && mouseY < top + thumb ? mouseY - top : thumb / 2.0;
        dragging = true;
        drag(mouseY, y, height, total, visible, set);
        return true;
    }

    public boolean drag(double mouseY, int y, int height, int total, int visible, IntConsumer set) {
        if (!dragging) return false;
        set.accept(offsetAt(mouseY - grab, y, height, total, visible));
        return true;
    }

    public void release() {
        dragging = false;
    }
}
