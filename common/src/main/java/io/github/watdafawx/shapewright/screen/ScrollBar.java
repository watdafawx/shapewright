package io.github.watdafawx.shapewright.screen;

import net.minecraft.client.gui.GuiGraphics;

import java.util.function.IntConsumer;

/**
 * A draggable scrollbar beside a list scrolled by whole rows. The list keeps the offset; this draws it and turns
 * clicks and drags on the bar into new ones. A click on the track jumps there and drags on.
 */
public final class ScrollBar {

    public static final int WIDTH = 6;
    private static final int MIN_THUMB = 12;

    private boolean dragging;
    /** Where in the thumb it was picked up, from its top. */
    private double grab;

    public boolean dragging() {
        return dragging;
    }

    public static int thumbHeight(int height, int total, int visible) {
        if (total <= visible) return height;
        return Math.min(height, Math.max(MIN_THUMB, (int) ((long) height * visible / total)));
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
        if (total <= visible) return;
        int top = thumbTop(y, height, total, visible, offset);
        int bottom = top + thumbHeight(height, total, visible);
        boolean lit = dragging || mouseX >= x && mouseX < x + WIDTH && mouseY >= top && mouseY < bottom;
        g.fill(x, y, x + WIDTH, y + height, 0x30FFFFFF);
        g.fill(x, top, x + WIDTH, bottom, lit ? 0xFFE0E0E0 : 0xFF909090);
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
