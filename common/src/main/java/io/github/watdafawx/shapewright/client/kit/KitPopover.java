package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitButton;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.jetbrains.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * A small floating panel anchored to a widget, with a caret pointing at it: the kit's popover (settings flyout, "more" menu,
 * a quick picker). Opaque, themed like {@link GuiKitTheme#drawPanel}, drawn above everything the screen draws.
 *
 * <p><b>Using it in a screen</b>: call {@link #attach(Screen)} in {@code init()}; {@link KitPopovers} then draws it after the screen
 * and gives it every mouse and key event while it is open (Esc closes it first), so no other glue is needed.
 * <pre>{@code
 * pop = new KitPopover(this::currentTheme, 140, 0).title(Component.literal("Options")).attach(this);
 * pop.addMenuItem(Component.literal("Rename"), () -> ...);          // or pop.add(widget, relX, relY) / pop.content(renderer)
 * // wherever the trigger is pressed:
 * pop.toggle(triggerButton, KitPopover.Side.BELOW, width, height);
 * }</pre>
 *
 * <p>While open it is modal: a click outside closes it and goes no further (a click on the trigger therefore just closes it, which
 * is what {@link #toggle} relies on). It flips to the opposite side when the preferred one does not fit, and slides along the edge to
 * stay on screen; the caret keeps pointing at the anchor either way.
 */
public class KitPopover extends AbstractWidget {
    /** Which side of the anchor the popover prefers. */
    public enum Side {
        BELOW, ABOVE, RIGHT, LEFT;

        Side opposite() {
            return switch (this) {
                case BELOW -> ABOVE;
                case ABOVE -> BELOW;
                case RIGHT -> LEFT;
                case LEFT -> RIGHT;
            };
        }

        boolean vertical() {
            return this == BELOW || this == ABOVE;
        }
    }

    /** Draws free-form content; {@code (x, y)} is the content origin and {@code w}/{@code h} its size. */
    @FunctionalInterface
    public interface Content {
        void render(GuiGraphics gg, GuiKitTheme theme, Font font, int x, int y, int w, int h, int mouseX, int mouseY);
    }

    public static final int PAD = 6;
    public static final int CARET = 5;
    private static final int GAP = CARET + 1;
    private static final int MARGIN = 4;
    private static final int TITLE_H = 14;
    private static final int ITEM_H = 18;
    private static final int ITEM_GAP = 2;

    private record Child(AbstractWidget widget, int rx, int ry) {
    }

    private final Supplier<GuiKitTheme> themeSupplier;
    private final List<Child> children = new ArrayList<>();
    private @Nullable Component title;
    private @Nullable Content content;
    private @Nullable Runnable onClosed;
    private int contentW;
    private int contentH;
    private int menuY;

    private boolean open;
    private Side side = Side.BELOW;
    private int anchorX, anchorY, anchorW, anchorH;
    private int caret;
    private @Nullable AbstractWidget focus;

    /** @param contentW width of the content area; @param contentH its height (menu items grow it as they are added). */
    public KitPopover(Supplier<GuiKitTheme> themeSupplier, int contentW, int contentH) {
        super(0, 0, 0, 0, Component.empty());
        this.themeSupplier = themeSupplier;
        this.contentW = contentW;
        this.contentH = contentH;
        this.visible = false;
        this.active = false;
    }

    // ---- building ----

    /** Registers this popover with {@code screen} so {@link KitPopovers} draws it and feeds it input. Call from {@code init()}. */
    public KitPopover attach(net.minecraft.client.gui.screens.Screen screen) {
        KitPopovers.register(screen, this);
        return this;
    }

    public KitPopover title(@Nullable Component title) {
        this.title = title;
        return this;
    }

    public KitPopover content(Content renderer) {
        this.content = renderer;
        return this;
    }

    /** Runs whenever the popover closes, however it closed. */
    public KitPopover onClosed(Runnable onClosed) {
        this.onClosed = onClosed;
        return this;
    }

    /** A child widget at {@code (rx, ry)} from the content origin. The popover renders it and forwards input to it. */
    public <T extends AbstractWidget> T add(T widget, int rx, int ry) {
        children.add(new Child(widget, rx, ry));
        contentH = Math.max(contentH, ry + widget.getHeight());
        return widget;
    }

    /** Stacks a full-width button under the previous menu item; pressing it runs {@code action} and closes the popover. */
    public KitButton addMenuItem(Component label, Runnable action) {
        KitButton button = new KitButton(themeSupplier, 0, 0, contentW, ITEM_H, label, b -> {
            close();
            action.run();
        });
        add(button, 0, menuY);
        menuY += ITEM_H + ITEM_GAP;
        return button;
    }

    public List<AbstractWidget> childWidgets() {
        return children.stream().map(Child::widget).toList();
    }

    // ---- size and placement ----

    private int headerH() {
        return title == null ? 0 : TITLE_H;
    }

    public int panelW() {
        return contentW + PAD * 2;
    }

    public int panelH() {
        return contentH + PAD * 2 + headerH();
    }

    public boolean isOpen() {
        return open;
    }

    public Side side() {
        return side;
    }

    /** Opens next to {@code anchor}, closing instead if already open (the trigger button's press handler). */
    public void toggle(AbstractWidget anchor, Side preferred, int screenW, int screenH) {
        if (open)
            close();
        else
            open(anchor, preferred, screenW, screenH);
    }

    public void open(AbstractWidget anchor, Side preferred, int screenW, int screenH) {
        open(anchor.getX(), anchor.getY(), anchor.getWidth(), anchor.getHeight(), preferred, screenW, screenH);
    }

    public void open(int ax, int ay, int aw, int ah, Side preferred, int screenW, int screenH) {
        anchorX = ax;
        anchorY = ay;
        anchorW = aw;
        anchorH = ah;

        int pw = panelW();
        int ph = panelH();
        side = fits(preferred, pw, ph, screenW, screenH) || !fits(preferred.opposite(), pw, ph, screenW, screenH)
                ? preferred : preferred.opposite();

        int x;
        int y;
        if (side.vertical()) {
            x = Mth.clamp(ax + aw / 2 - pw / 2, MARGIN, Math.max(MARGIN, screenW - pw - MARGIN));
            y = side == Side.BELOW ? ay + ah + GAP : ay - GAP - ph;
            y = Mth.clamp(y, 0, Math.max(0, screenH - ph));
            caret = Mth.clamp(ax + aw / 2 - x, CARET + 3, pw - CARET - 3);
        } else {
            y = Mth.clamp(ay + ah / 2 - ph / 2, MARGIN, Math.max(MARGIN, screenH - ph - MARGIN));
            x = side == Side.RIGHT ? ax + aw + GAP : ax - GAP - pw;
            x = Mth.clamp(x, 0, Math.max(0, screenW - pw));
            caret = Mth.clamp(ay + ah / 2 - y, CARET + 3, ph - CARET - 3);
        }

        setX(x);
        setY(y);
        setSize(pw, ph);
        layoutChildren();
        focus = null;
        open = true;
        visible = true;
        active = true;
    }

    /** Whether the panel fits on that side of the anchor; the cross axis is clamped instead of flipped. */
    private boolean fits(Side s, int pw, int ph, int sw, int sh) {
        return switch (s) {
            case BELOW -> anchorY + anchorH + GAP + ph <= sh;
            case ABOVE -> anchorY - GAP - ph >= 0;
            case RIGHT -> anchorX + anchorW + GAP + pw <= sw;
            case LEFT -> anchorX - GAP - pw >= 0;
        };
    }

    private void layoutChildren() {
        int ox = getX() + PAD;
        int oy = getY() + PAD + headerH();
        for (Child c : children) {
            c.widget().setX(ox + c.rx());
            c.widget().setY(oy + c.ry());
        }
    }

    public void close() {
        if (!open)
            return;

        open = false;
        visible = false;
        active = false;
        if (focus != null) {
            focus.setFocused(false);
            focus = null;
        }
        if (onClosed != null)
            onClosed.run();
    }

    // ---- drawing ----

    @Override
    protected void renderWidget(GuiGraphics gg, int mouseX, int mouseY, float partialTick) {
        if (!open)
            return;

        GuiKitTheme theme = themeSupplier.get();
        Font font = Minecraft.getInstance().font;
        int x = getX();
        int y = getY();
        int w = width;
        int h = height;

        gg.pose().pushPose();
        gg.pose().translate(0.0F, 0.0F, 400.0F);

        gg.fill(x + 2, y + 3, x + w + 2, y + h + 3, theme.dark ? 0x66000000 : 0x40000000);
        // A dark rim all round: the popover floats over a panel of the same colour, so the panel's own border is not enough to separate them.
        gg.renderOutline(x - 1, y - 1, w + 2, h + 2, theme.dark ? 0xFF10121A : 0xFF3C3E50);
        theme.drawPanel(gg, x, y, w, h);
        drawCaret(gg, theme, x, y, w, h);

        int cx = x + PAD;
        int cy = y + PAD + headerH();
        if (title != null) {
            gg.drawString(font, font.plainSubstrByWidth(title.getString(), contentW), cx, y + PAD, theme.text, false);
            theme.drawDivider(gg, cx, y + PAD + 10, contentW);
        }

        if (content != null)
            content.render(gg, theme, font, cx, cy, contentW, contentH, mouseX, mouseY);

        for (Child c : children)
            c.widget().render(gg, mouseX, mouseY, partialTick);

        gg.pose().popPose();
    }

    /** A pixel triangle on the edge facing the anchor: outlined in the panel's dark line, filled with the panel colour. */
    private void drawCaret(GuiGraphics gg, GuiKitTheme theme, int x, int y, int w, int h) {
        int line = theme.glass ? theme.edge : theme.dark ? 0xFF10121A : 0xFF3C3E50;
        int fill = theme.panelFill;

        // d = 0 is the apex, CARET - 1 the row touching the panel; lateral runs -d..d. Rows d >= CARET are inside the panel,
        // where the fill covers the panel's own border so the caret opens into the body instead of sitting on a line.
        for (int d = 0; d < CARET + 2; d++) {
            int reach = Math.min(d, CARET - 1);
            if (d >= CARET)
                reach = CARET - 1;
            for (int l = -reach; l <= reach; l++) {
                boolean edge = d < CARET && (Math.abs(l) == reach);
                plot(gg, x, y, w, h, d, l, edge ? line : fill);
            }
        }
    }

    private void plot(GuiGraphics gg, int x, int y, int w, int h, int d, int l, int color) {
        int px;
        int py;
        switch (side) {
            case BELOW -> {
                px = x + caret + l;
                py = y - CARET + d;
            }
            case ABOVE -> {
                px = x + caret + l;
                py = y + h + CARET - 1 - d;
            }
            case RIGHT -> {
                px = x - CARET + d;
                py = y + caret + l;
            }
            default -> {
                px = x + w + CARET - 1 - d;
                py = y + caret + l;
            }
        }
        gg.fill(px, py, px + 1, py + 1, color);
    }

    // ---- input ----

    @Override
    public boolean isMouseOver(double mouseX, double mouseY) {
        return open;
    }

    private boolean inPanel(double mx, double my) {
        return mx >= getX() && mx < getX() + width && my >= getY() && my < getY() + height;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!open)
            return false;

        if (!inPanel(mouseX, mouseY)) {
            close();
            return true;
        }

        AbstractWidget hit = null;
        for (int i = children.size() - 1; i >= 0 && hit == null; i--) {
            AbstractWidget w = children.get(i).widget();
            if (w.visible && w.isMouseOver(mouseX, mouseY))
                hit = w;
        }

        if (focus != null && focus != hit)
            focus.setFocused(false);
        focus = hit;

        if (hit != null) {
            hit.setFocused(true);
            hit.mouseClicked(mouseX, mouseY, button);
        }
        return true; // inside the panel: never reaches the screen below
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (!open)
            return false;

        for (Child c : children)
            c.widget().mouseReleased(mouseX, mouseY, button);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!open)
            return false;

        if (focus != null)
            focus.mouseDragged(mouseX, mouseY, button, dragX, dragY);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (!open)
            return false;

        for (Child c : children)
            if (c.widget().visible && c.widget().isMouseOver(mouseX, mouseY) && c.widget().mouseScrolled(mouseX, mouseY, scrollX, scrollY))
                return true;
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (!open)
            return false;

        if (keyCode == 256) { // Esc
            close();
            return true;
        }

        return focus != null && focus.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        return open && focus != null && focus.charTyped(codePoint, modifiers);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
    }
}
