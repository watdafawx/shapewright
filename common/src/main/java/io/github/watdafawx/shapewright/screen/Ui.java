package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.hud.MenuSkin;
import io.wispforest.owo.ui.component.Components;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.ParentComponent;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import net.minecraft.network.chat.Component;

/** Shared look and helpers for the mod's owo-ui screens. */
public final class Ui {

    public static final int TEXT = 0xFFFFFF, MUTED = 0xA8A8A8, ACCENT = 0xFFFF55, SECTION = 0xFFFF55;
    /** Screen background, and panels on it. */
    public static final int BACKGROUND = 0xC0000000;

    // Neutral fills for what is drawn by hand; frames and buttons come from {@link MenuSkin}
    public static final int BG_SCREEN = 0xC0000000;
    public static final int BG_PANEL = 0xD0141414;
    public static final int BG_CARD = 0x80000000;
    public static final int BG_BTN = 0xFF3A3A3A;
    public static final int BG_BTN_HOVER = 0xFF555555;
    public static final int BORDER = 0xFF4A4A4A;
    public static final int BORDER_HOVER = 0xFFC0C0C0;
    /** Rim and wash of the picked item in a grid. */
    public static final int SELECTED_RIM = 0xFFFFFFFF;
    public static final int SELECTED_SURFACE = 0x30FFFFFF;
    public static final int AMBER_SURFACE = 0x30FFFF55;
    public static final int AMBER_BORDER = 0xFFFFFF55;

    private Ui() {}

    /** A sunken group of controls. */
    public static FlowLayout card(FlowLayout flow) {
        flow.surface(inset());
        flow.padding(Insets.of(6));
        return flow;
    }

    /** Dims the world behind a screen. */
    public static Surface backdrop() {
        return (ctx, c) -> MenuSkin.backdrop(ctx, c.x(), c.y(), c.width(), c.height());
    }

    /** A sunken area: a list, a preview, a group of settings. */
    public static Surface inset() {
        return (ctx, c) -> MenuSkin.inset(ctx, c.x(), c.y(), c.width(), c.height());
    }

    /** A framed window. */
    public static Surface window() {
        return (ctx, c) -> MenuSkin.window(ctx, c.x() + 2, c.y() + 2, c.width() - 4, c.height() - 4);
    }

    /** The face of a button, for rows and cards that are clicked like one. */
    public static Surface face(MenuSkin.State state) {
        return (ctx, c) -> MenuSkin.button(ctx, c.x(), c.y(), c.width(), c.height(), state);
    }

    /** Behind a dropdown: solid, so what is under it does not read through. */
    public static Surface menuSurface() {
        return Surface.flat(0xF8101010).and(Surface.outline(BORDER_HOVER));
    }

    /** A button. */
    public static io.wispforest.owo.ui.component.ButtonComponent flatBtn(
            Component text, java.util.function.Consumer<io.wispforest.owo.ui.component.ButtonComponent> onPress) {
        var btn = Components.button(text, onPress);
        btn.renderer(renderer(false));
        return btn;
    }

    /** A tab; the open one is marked. */
    public static io.wispforest.owo.ui.component.ButtonComponent pillTab(
            Component text, boolean active,
            java.util.function.Consumer<io.wispforest.owo.ui.component.ButtonComponent> onPress) {
        var btn = Components.button(text, onPress);
        btn.renderer(renderer(active));
        return btn;
    }

    /** The screen's main action. */
    public static io.wispforest.owo.ui.component.ButtonComponent primaryBtn(
            Component text, java.util.function.Consumer<io.wispforest.owo.ui.component.ButtonComponent> onPress) {
        var btn = Components.button(text, onPress);
        btn.renderer(renderer(true));
        return btn;
    }

    private static io.wispforest.owo.ui.component.ButtonComponent.Renderer renderer(boolean selected) {
        return (ctx, button, delta) -> MenuSkin.button(ctx, button.getX(), button.getY(), button.getWidth(),
                button.getHeight(), state(button.active, button.isHovered(), selected));
    }

    static MenuSkin.State state(boolean active, boolean hovered, boolean selected) {
        return !active ? MenuSkin.State.DISABLED : selected ? MenuSkin.State.SELECTED
                : hovered ? MenuSkin.State.HOVER : MenuSkin.State.NORMAL;
    }

    /** A small on/off switch (28x14px). */
    public static io.wispforest.owo.ui.core.Component toggleSwitch(boolean on, Runnable flip) {
        return new io.wispforest.owo.ui.base.BaseComponent() {
            { sizing(Sizing.fixed(28), Sizing.fixed(14)); }

            @Override
            public void draw(io.wispforest.owo.ui.core.OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
                MenuSkin.button(ctx, x, y, width, height, MenuSkin.State.DISABLED);
                if (on) ctx.fill(x + 2, y + 2, x + width - 2, y + height - 2, 0xFF3C8527);
                MenuSkin.button(ctx, on ? x + width - 10 : x, y, 10, height,
                        isInBoundingBox(mouseX, mouseY) ? MenuSkin.State.HOVER : MenuSkin.State.NORMAL);
            }

            @Override
            public boolean onMouseDown(double mouseX, double mouseY, int button) {
                if (button == 0) {
                    flip.run();
                    return true;
                }
                return false;
            }
        };
    }

    /**
     * A label whose text clicks do nothing. owo passes clicks on plain text to the screen with no style,
     * and a mod in the pack (an EMI add-on) crashes on that; none of our labels have links anyway.
     */
    public static LabelComponent label(Component text) {
        return Components.label(text).textClickHandler(style -> false);
    }

    public static LabelComponent label(Component text, int color) {
        return label(text).color(Color.ofRgb(color));
    }

    /** A bold yellow heading. */
    public static LabelComponent heading(String text) {
        return (LabelComponent) label(Component.literal(text).withStyle(s -> s.withBold(true)), SECTION).margins(Insets.bottom(2));
    }

    /** Applies the {@link #label} guard to every label under a component (e.g. dropdown entries). */
    public static void ignoreTextClicks(io.wispforest.owo.ui.core.Component c) {
        if (c instanceof LabelComponent l) l.textClickHandler(style -> false);
        if (c instanceof ParentComponent parent) parent.children().forEach(Ui::ignoreTextClicks);
    }

    /** Pushes what follows to the right edge (owo's own spacer also grows vertically, stretching the row). */
    public static io.wispforest.owo.ui.core.Component hspace() {
        return Components.spacer().verticalSizing(Sizing.fixed(0));
    }

    /** A sunken panel with padding. */
    public static FlowLayout panel(FlowLayout flow) {
        flow.surface(inset());
        flow.padding(Insets.of(6));
        return flow;
    }

    /** Height of one entry in a dropdown menu, for placing the menu before it is laid out. */
    private static final int MENU_ENTRY_H = 12;
    /** Rows a scrolling menu shows at once. */
    private static final int SCROLL_ENTRIES = 16;

    /**
     * A button showing the current choice with a ▼; clicking opens a menu of every option (current one
     * marked). Picking applies it, then runs {@code after}.
     */
    public static <T> io.wispforest.owo.ui.component.ButtonComponent choice(net.minecraft.client.gui.screens.Screen screen,
            FlowLayout root, String shown, java.util.List<T> options, java.util.function.Function<T, String> name,
            java.util.function.Consumer<T> pick, Runnable after) {
        return flatBtn(Component.literal(shown + "  ▼"), b -> openMenu(screen, root, b, shown, options, name, pick, after));
    }

    /** Opens a menu under the button (above it when there is no room below); entries are guarded like {@link #label}. */
    public static <T> void openMenu(net.minecraft.client.gui.screens.Screen screen, FlowLayout root,
            net.minecraft.client.gui.components.AbstractWidget b, String current, java.util.List<T> options,
            java.util.function.Function<T, String> name, java.util.function.Consumer<T> pick, Runnable after) {
        int menuH = options.size() * MENU_ENTRY_H + 8;
        if (menuH > screen.height - 8) {
            openColumnMenu(screen, root, b, current, options, name, pick, after);
            return;
        }
        int menuY = b.getY() + b.getHeight() + menuH <= screen.height - 4 ? b.getY() + b.getHeight() : Math.max(4, b.getY() - menuH);
        var opened = io.wispforest.owo.ui.component.DropdownComponent.openContextMenu(screen, root, FlowLayout::child, b.getX(), menuY, menu -> {
            menu.surface(menuSurface());
            for (T option : options) {
                String text = name.apply(option);
                menu.button(Component.literal(text.equals(current) ? "» " + text : "   " + text), m -> {
                    pick.accept(option);
                    m.remove();
                    after.run();
                });
            }
        });
        ignoreTextClicks(opened);
        opened.zIndex(300); // above fields (drawn batched, so depth decides) and below tooltips
    }

    /**
     * A menu too tall for the screen: the entries run in several columns side by side so none is cut off,
     * or in one scrolling list when the columns would not fit across. Closes on any click outside it.
     */
    private static <T> void openColumnMenu(net.minecraft.client.gui.screens.Screen screen, FlowLayout root,
            net.minecraft.client.gui.components.AbstractWidget b, String current, java.util.List<T> options,
            java.util.function.Function<T, String> name, java.util.function.Consumer<T> pick, Runnable after) {
        var font = net.minecraft.client.Minecraft.getInstance().font;
        int perColumn = Math.max(1, (screen.height - 12) / MENU_ENTRY_H);
        int columns = (options.size() + perColumn - 1) / perColumn;
        int entryW = 0;
        for (T option : options) entryW = Math.max(entryW, font.width(name.apply(option)) + 12);
        // Columns that would run off the side (long or very many entries) become one scrolling list instead
        boolean scrolling = columns * entryW + 6 > screen.width - 8;
        if (scrolling) {
            columns = 1;
            perColumn = options.size();
            entryW = Math.min(entryW, Math.max(160, screen.width / 2));
        }
        int menuW = columns * entryW + (scrolling ? 12 : 6);
        int menuH = scrolling
                ? Math.min(SCROLL_ENTRIES * MENU_ENTRY_H, screen.height - 14) + 6
                : Math.min(options.size(), perColumn) * MENU_ENTRY_H + 6;
        int x = Math.max(4, Math.min(b.getX(), screen.width - menuW - 4));
        // A scrolling list hangs under the button like a dropdown (above it when there is no room below)
        int below = b.getY() + b.getHeight();
        int wantedY = !scrolling ? b.getY() : below + menuH <= screen.height - 4 ? below : b.getY() - menuH;
        int y = Math.max(4, Math.min(wantedY, screen.height - menuH - 4));

        io.wispforest.owo.ui.core.Component selected = null;
        FlowLayout menu = io.wispforest.owo.ui.container.Containers.horizontalFlow(Sizing.content(), Sizing.content());
        menu.surface(menuSurface());
        menu.padding(Insets.of(2));
        menu.positioning(io.wispforest.owo.ui.core.Positioning.absolute(x - root.x(), y - root.y()));
        // A clear sheet behind the menu: a click anywhere outside it closes the menu
        FlowLayout backdrop = io.wispforest.owo.ui.container.Containers.verticalFlow(Sizing.fill(100), Sizing.fill(100));
        backdrop.positioning(io.wispforest.owo.ui.core.Positioning.absolute(0, 0));
        backdrop.mouseDown().subscribe((mx, my, button) -> {
            root.removeChild(backdrop);
            root.removeChild(menu);
            return true;
        });
        for (int c = 0; c < columns; c++) {
            FlowLayout column = io.wispforest.owo.ui.container.Containers.verticalFlow(Sizing.content(), Sizing.content());
            for (int i = c * perColumn; i < Math.min(options.size(), (c + 1) * perColumn); i++) {
                T option = options.get(i);
                String text = name.apply(option);
                String mark = text.equals(current) ? "» " : "";
                // Too long: keep the end, which is the file name of a schematic path
                int room = entryW - 8 - font.width(mark);
                boolean cut = font.width(text) > room;
                String shown = cut ? "…" + font.plainSubstrByWidth(text, room - font.width("…"), true) : text;
                var entry = flatBtn(Component.literal(mark + shown), btn -> {
                    pick.accept(option);
                    root.removeChild(backdrop);
                    root.removeChild(menu);
                    after.run();
                });
                w(entry).sizing(Sizing.fixed(entryW), Sizing.fixed(MENU_ENTRY_H));
                if (cut) w(entry).tooltip(Component.literal(text));
                if (text.equals(current)) selected = w(entry);
                column.child(w(entry));
            }
            if (scrolling) {
                var scroll = io.wispforest.owo.ui.container.Containers.verticalScroll(
                        Sizing.fixed(menuW - 4), Sizing.fixed(menuH - 4), column);
                scroll.scrollStep(MENU_ENTRY_H * 3);
                menu.child(scroll);
            } else {
                menu.child(column);
            }
        }
        root.child(backdrop);
        backdrop.zIndex(299);
        root.child(menu);
        menu.zIndex(300);
        ignoreTextClicks(menu);
        // After mounting, so the list opens showing the current choice
        if (scrolling && selected != null
                && menu.children().getFirst() instanceof io.wispforest.owo.ui.container.ScrollContainer<?> scroll) {
            scroll.scrollTo(selected);
        }
    }

    /** owo turns vanilla widgets into UI components at runtime; this gives them that type for the compiler. */
    public static io.wispforest.owo.ui.core.Component w(Object widget) {
        return (io.wispforest.owo.ui.core.Component) widget;
    }

    /** An owo search field, like {@link SearchBox}: a right click clears it. */
    static void clearOnRightClick(io.wispforest.owo.ui.component.TextBoxComponent box) {
        w(box).mouseDown().subscribe((x, y, button) -> {
            if (button != 1) return false;
            box.text("");
            return true;
        });
    }
}
