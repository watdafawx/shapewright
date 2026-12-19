package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.CursorStyle;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;

/**
 * What the Shape Generator and the Equation Studio need from the gui kit beyond {@link Ui}: text colours that are readable inside
 * a sunken well (the theme's own text colours are only checked against the panel, which is lighter than the light theme's well),
 * list rows, small icon buttons, a text field with a hint and an error state, and text over a dark preview.
 */
final class WellParts {
    private WellParts() {}

    // ---- text colours ----

    /**
     * Text in a well or on the panel. Dark mode: near-white primary and secondary text (never grey on dark); a picked row is a light
     * face, so a label on it goes through {@link #onRow}. Light mode: the same dark inks as before.
     */
    static final IntSupplier TEXT = () -> KitTheme.get().dark ? KitText.primary() : onWell(0xFFEDF0F7, 0xFF1D1F2C);
    static final IntSupplier MUTED = () -> KitTheme.get().dark ? KitText.secondary() : onWell(0xFF9EA6BC, 0xFF42475B);
    static final IntSupplier ACCENT = () -> onWell(0xFFFFCA4F, 0xFF7C4400);
    static final IntSupplier BLUE = () -> onWell(0xFF7CC8FF, 0xFF16569C);
    static final IntSupplier GREEN = () -> onWell(0xFF6AFF90, 0xFF0E6028);
    static final IntSupplier RED = () -> onWell(0xFFFF9090, 0xFFA21C00);
    static final IntSupplier VIOLET = () -> onWell(0xFFD4B2FF, 0xFF5B2A8C);

    /** Solved colours, by raw colour and background: the solver is a search, and every label asks every frame. */
    private static final Map<Long, Integer> SOLVED = new HashMap<>();

    /** The colour for the theme in use, nudged until it is readable on every surface a well or the panel has. */
    private static int onWell(int forDark, int forLight) {
        GuiKitTheme t = KitTheme.get();
        int raw = t.dark ? forDark : forLight;
        // The worst background: the lightest one for light text, the darkest one for dark text. Dark mode leaves out the picked
        // row (a light face): text on it is dark ink, chosen by onRow, so the rest of the text stays light.
        int a = t.panelBg, b = t.dark ? lighter(t.wellBg, t.rowHoverBg) : t.wellBg;
        boolean aLighter = GuiKitTheme.relativeLuminance(a) > GuiKitTheme.relativeLuminance(b);
        int worst = aLighter == t.dark ? a : b;
        return solved(raw, worst);
    }

    private static int lighter(int a, int b) {
        return GuiKitTheme.relativeLuminance(a) >= GuiKitTheme.relativeLuminance(b) ? a : b;
    }

    private static int solved(int raw, int worst) {
        if (SOLVED.size() > 256) SOLVED.clear();
        return SOLVED.computeIfAbsent((long) raw << 32 | (worst & 0xFFFFFFFFL), k -> GuiKitTheme.ensureContrast(raw, worst, 4.6));
    }

    /**
     * The colour for a label on a list row: as given while the row is plain, and in Dark mode dark ink on the light face of the
     * picked row, solved against that face so an accent (green, red ...) stays readable on it too. Light mode is unchanged.
     */
    static IntSupplier onRow(boolean selected, IntSupplier color) {
        if (!selected) return color;
        return () -> {
            GuiKitTheme t = KitTheme.get();
            if (!t.dark) return color.getAsInt();
            if (color == TEXT || color == MUTED) return t.rowSelText;
            return solved(color.getAsInt(), t.rowSelBg);
        };
    }

    static LabelComponent label(String text, IntSupplier color) {
        return Ui.label(Component.literal(text), color);
    }

    /** A bold heading inside a well. */
    static LabelComponent heading(String text) {
        return Ui.label(Component.literal(text).withStyle(s -> s.withBold(true)), TEXT);
    }

    // ---- text over a preview: KitUi.cutout is the same dark colour in both themes ----

    static final int CUTOUT_BG = 0xFF151822, CUTOUT_TEXT = 0xFFEDF0F7, CUTOUT_MUTED = 0xFFB8BECD;
    private static final int CUTOUT_SHADE = 0xA0151822;

    /** A line of text over a 3D preview, on a dark strip so blocks behind it do not swallow it. */
    static void overPreview(GuiGraphics g, Font font, net.minecraft.util.FormattedCharSequence text, int x, int y, int color) {
        g.fill(x - 2, y - 1, x + font.width(text) + 1, y + 9, CUTOUT_SHADE);
        g.drawString(font, text, x, y, color, false);
    }

    // ---- surfaces ----

    /** Behind a screen that fills the window: the backdrop, and the kit's panel just inside the window's edge. */
    static Surface fullScreen() {
        return (ctx, c) -> {
            KitUi.backdrop(ctx, c.x(), c.y(), c.width(), c.height());
            KitUi.panel(ctx, c.x() + 2, c.y() + 2, c.width() - 4, c.height() - 4);
        };
    }

    /** An 18x18 item slot. */
    static Surface slot() {
        return (ctx, c) -> KitSprites.drawSlot(ctx, KitTheme.get(), c.x(), c.y());
    }

    /** Makes {@code flow} a list row that can be clicked (left button). */
    static void row(FlowLayout flow, boolean selected, Runnable action) {
        clickable(flow, (ctx, c, over) -> KitUi.row(ctx, c.x(), c.y(), c.width(), c.height(), over, selected), action);
    }

    /** Makes {@code flow} a clickable heading: a groove under it, lit while the mouse is on it. */
    static void headingRow(FlowLayout flow, Runnable action) {
        clickable(flow, (ctx, c, over) -> {
            if (over) ctx.fill(c.x(), c.y(), c.x() + c.width(), c.y() + c.height() - 2, KitUi.theme().rowHoverFill);
            KitUi.divider(ctx, c.x(), c.y() + c.height() - 2, c.width());
        }, action);
    }

    private interface HoverSurface {
        void draw(OwoUIDrawContext ctx, io.wispforest.owo.ui.core.Component c, boolean over);
    }

    private static void clickable(FlowLayout flow, HoverSurface surface, Runnable action) {
        boolean[] over = {false};
        flow.surface((ctx, c) -> surface.draw(ctx, c, over[0]));
        flow.cursorStyle(CursorStyle.HAND);
        flow.mouseEnter().subscribe(() -> over[0] = true);
        flow.mouseLeave().subscribe(() -> over[0] = false);
        flow.mouseDown().subscribe((x, y, button) -> {
            if (button != 0) return false;
            action.run();
            return true;
        });
    }

    // ---- icon buttons ----

    /** An open eye: the shape is shown. */
    static final String[] EYE = {"..#####..", ".#..#..#.", "#..###..#", ".#..#..#.", "..#####.."};
    /** A closed eye: the shape is hidden. */
    static final String[] EYE_CLOSED = {".........", "#.......#", ".##...##.", "#..###..#", "..#...#.."};

    /** A kit icon button as an owo component; the tooltip says what it does. */
    static io.wispforest.owo.ui.core.Component icon(KitSprites.Icon icon, int size, String tooltip, Runnable action) {
        return sized(new KitIconButton(KitTheme::get, 0, 0, size, icon, Component.literal(tooltip), b -> action.run()), size);
    }

    /** The same with a pixel mask of our own, for a picture the kit has no icon for. */
    static io.wispforest.owo.ui.core.Component maskIcon(String[] mask, int size, String tooltip, Runnable action) {
        return maskIcon(mask, size, tooltip, action, false);
    }

    static io.wispforest.owo.ui.core.Component maskIcon(String[] mask, int size, String tooltip, Runnable action, boolean selected) {
        KitIconButton button = new KitIconButton(KitTheme::get, 0, 0, size, KitSprites.Icon.HELP, Component.literal(tooltip), b -> action.run()) {
            @Override
            protected void renderLabel(GuiGraphics gg, int color, int yOff) {
                KitSprites.drawMask(gg, mask, getX() + (width - mask[0].length()) / 2, getY() + (height - mask.length) / 2 + yOff, color);
            }
        };
        button.setSelected(selected);
        return sized(button, size);
    }

    /** A "?" that explains something on hover. {@code lines} are already wrapped (the vanilla tooltip would wrap narrower). */
    static io.wispforest.owo.ui.core.Component help(int size, String narration, List<ClientTooltipComponent> lines) {
        KitIconButton badge = new KitIconButton(KitTheme::get, 0, 0, size, KitSprites.Icon.HELP, Component.literal(narration), b -> {});
        badge.setTooltip(null);
        Ui.w(badge).tooltip(lines);
        return sized(badge, size);
    }

    private static io.wispforest.owo.ui.core.Component sized(KitIconButton button, int size) {
        return Ui.w(button).sizing(Sizing.fixed(size), Sizing.fixed(size));
    }

    // ---- text fields ----

    /** {@link Ui#textBox} that also shows its hint while empty, and a red frame while what is typed is wrong. */
    static final class Field extends TextBoxComponent {
        private long since = Util.getMillis();
        private boolean editable = true;
        private @Nullable Component hint;
        boolean invalid;

        Field(Sizing horizontal) {
            super(horizontal);
        }

        @Override
        public void setHint(Component hint) {
            super.setHint(hint);
            this.hint = hint;
        }

        @Override
        public void setEditable(boolean editable) {
            this.editable = editable;
            super.setEditable(editable);
        }

        @Override
        public void setFocused(boolean focused) {
            if (focused && !isFocused()) since = Util.getMillis();
            super.setFocused(focused);
        }

        @Override
        public void renderWidget(GuiGraphics gg, int mouseX, int mouseY, float delta) {
            GuiKitTheme t = KitTheme.get();
            boolean ownHint = KitText.ownsPlaceholder(this, t, hint);
            KitEditBox.paint(this, gg, Minecraft.getInstance().font, t, editable && this.active, ownHint ? null : hint, since);
            if (ownHint) KitText.drawPlaceholder(this, gg, Minecraft.getInstance().font, hint);
            if (invalid) gg.renderOutline(getX(), getY(), getWidth(), getHeight(), t.error);
        }
    }
}
