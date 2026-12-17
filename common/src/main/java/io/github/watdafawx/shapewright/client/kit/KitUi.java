package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Everything a screen needs to look like the rest of the gui kit, in one place: the shared theme, panels, insets, dividers, text
 * colours that stay readable in both skins, and the display cog. Screens call these instead of choosing colours.
 *
 * <p>Nothing here caches a colour: every call reads the current theme, so the whole screen follows the cog's Light / Dark at once.
 */
public final class KitUi {

    /** What a clickable face is doing; {@link #button} draws it. */
    public enum State { NORMAL, HOVER, SELECTED, DISABLED }

    /** The kinds of text a screen writes; each resolves to a contrast-checked colour of the current theme. */
    public enum Role { TEXT, MUTED, ACCENT, ERROR, OK }

    private KitUi() {}

    public static GuiKitTheme theme() {
        return KitTheme.get();
    }

    public static int color(Role role) {
        GuiKitTheme t = theme();
        return switch (role) {
            case TEXT -> t.text;
            case MUTED -> t.muted;
            case ACCENT -> t.accentGold;
            case ERROR -> t.error;
            case OK -> t.accentGreen;
        };
    }

    public static int text() {
        return theme().text;
    }

    public static int muted() {
        return theme().muted;
    }

    /** Draws text the kit way: no drop shadow, theme colour. */
    public static void drawText(GuiGraphics g, Font font, String text, int x, int y, Role role) {
        g.drawString(font, text, x, y, color(role), false);
    }

    public static void drawText(GuiGraphics g, Font font, Component text, int x, int y, Role role) {
        g.drawString(font, text, x, y, color(role), false);
    }

    public static void drawCentered(GuiGraphics g, Font font, Component text, int cx, int y, Role role) {
        g.drawString(font, text, cx - font.width(text) / 2, y, color(role), false);
    }

    // ---- surfaces ----

    /** Dims the world behind a modal screen. */
    public static void backdrop(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, 0x90000000);
    }

    /** A panel: the AE2 background, or its procedural twin. Drawn exactly in the given rectangle. */
    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawPanel(g, x, y, w, h);
    }

    /** A window whose content fills the given rectangle: the panel frame is drawn just outside it. */
    public static void window(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawPanel(g, x - 5, y - 5, w + 10, h + 10);
    }

    /** A sunken area inside a panel: a list, a preview, a group of settings. */
    public static void inset(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawInsetFrame(g, x, y, w, h, theme().wellBg);
    }

    /** Like {@link #inset} over a fixed dark cutout (a 3D preview, a canvas). */
    public static void cutout(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawInsetFrame(g, x, y, w, h, 0xFF151822);
    }

    public static void divider(GuiGraphics g, int x, int y, int w) {
        theme().drawDivider(g, x, y, w);
    }

    public static void verticalDivider(GuiGraphics g, int x, int y, int h) {
        theme().drawVerticalDivider(g, x, y, h);
    }

    /** The face of a button, for rows and cards that are clicked like one. */
    public static void button(GuiGraphics g, int x, int y, int w, int h, State state) {
        GuiKitTheme t = theme();
        boolean active = state != State.DISABLED;
        boolean hovered = state == State.HOVER;
        t.drawButtonBg(g, x, y, w, h, active, hovered);
        if (state == State.SELECTED) {
            int bar = t.dark ? 0xFF7CC0F5 : 0xFF1D62A8;
            g.fill(x + 2, y + h - 3, x + w - 2, y + h - 1, bar);
            g.renderOutline(x, y, w, h, bar);
        }
    }

    /** Text colour for a label drawn on {@link #button}. */
    public static int buttonText(State state) {
        GuiKitTheme t = theme();
        return state == State.DISABLED ? t.btnDisabledText : state == State.HOVER ? t.btnHoverText : t.btnText;
    }

    /** One list row: resting, hovered or the picked one. */
    public static void row(GuiGraphics g, int x, int y, int w, int h, boolean hovered, boolean selected) {
        GuiKitTheme t = theme();
        g.fill(x, y, x + w, y + h, selected ? t.rowSelBg : hovered ? t.rowHoverBg : t.rowBg);
        if (selected) g.renderOutline(x, y, w, h, t.rowSelBorder);
    }

    // ---- the display cog ----

    /** The cog's menu for a screen: theme (Light / Dark) and this screen's GUI scale, kept under {@code binding}. */
    public static KitDisplayMenu display(Screen screen, KitScaleBinding binding) {
        return new KitDisplayMenu(screen, KitTheme::get, KitTheme::setMode, binding);
    }

    /** Builds the cog, adds it to the screen and returns the menu. */
    public static KitDisplayMenu cog(Screen screen, KitScaleBinding binding, int x, int y, Consumer<AbstractWidget> add) {
        KitDisplayMenu menu = display(screen, binding);
        add.accept(menu.trigger(x, y));
        return menu;
    }

    public static Font font() {
        return Minecraft.getInstance().font;
    }
}
