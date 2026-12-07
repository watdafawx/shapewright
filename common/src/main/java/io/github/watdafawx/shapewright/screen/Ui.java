package io.github.watdafawx.shapewright.screen;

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

    public static final int TEXT = 0xE4E7EE, MUTED = 0x8B95A8, ACCENT = 0xFBBF24, SECTION = 0xE8A33D;
    /** Screen background, and panels on it. */
    public static final int BACKGROUND = 0xEE0F1218;

    // Modern flat dark kit tokens
    public static final int BG_SCREEN = 0xEE0F1218;
    public static final int BG_PANEL = 0xFF151922;
    public static final int BG_CARD = 0xFF1A1F2B;
    public static final int BG_BTN = 0xFF1E2430;
    public static final int BG_BTN_HOVER = 0xFF283042;
    public static final int BORDER = 0xFF2A3142;
    public static final int BORDER_HOVER = 0xFF44506B;
    public static final int GREEN = 0xFF22C55E;
    public static final int GREEN_HOVER = 0xFF34D399;
    public static final int GREEN_SURFACE = 0x2622C55E;
    public static final int AMBER_SURFACE = 0x24FBBF24;
    public static final int AMBER_BORDER = 0x88FBBF24;

    private Ui() {}

    /** Flat dark card container with crisp 1px border. */
    public static FlowLayout card(FlowLayout flow) {
        flow.surface(Surface.flat(BG_CARD).and(Surface.outline(BORDER)));
        flow.padding(Insets.of(6));
        return flow;
    }

    /** Flat dark button (no chunky vanilla stone texture). */
    public static io.wispforest.owo.ui.component.ButtonComponent flatBtn(
            Component text, java.util.function.Consumer<io.wispforest.owo.ui.component.ButtonComponent> onPress) {
        var btn = Components.button(text, onPress);
        btn.renderer(flatRenderer(BG_BTN, BG_BTN_HOVER, BORDER, BORDER_HOVER));
        return btn;
    }

    /** Flat pill tab with active accent highlight. */
    public static io.wispforest.owo.ui.component.ButtonComponent pillTab(
            Component text, boolean active,
            java.util.function.Consumer<io.wispforest.owo.ui.component.ButtonComponent> onPress) {
        var btn = Components.button(text, onPress);
        if (active) {
            btn.renderer(flatRenderer(AMBER_SURFACE, 0x36FBBF24, AMBER_BORDER, 0xCCFBBF24));
        } else {
            btn.renderer(flatRenderer(0xFF141821, BG_BTN_HOVER, BORDER, BORDER_HOVER));
        }
        return btn;
    }

    /** Primary green CTA button. */
    public static io.wispforest.owo.ui.component.ButtonComponent primaryBtn(
            Component text, java.util.function.Consumer<io.wispforest.owo.ui.component.ButtonComponent> onPress) {
        var btn = Components.button(text, onPress);
        btn.renderer(flatRenderer(0xFF1F8A4C, 0xFF26A65B, 0xFF34D399, 0xFF6EE7B7));
        return btn;
    }

    public static io.wispforest.owo.ui.component.ButtonComponent.Renderer flatRenderer(
            int bg, int bgHover, int border, int borderHover) {
        return (ctx, button, delta) -> {
            boolean hover = button.isHovered() && button.active;
            int x = button.getX(), y = button.getY(), w = button.getWidth(), h = button.getHeight();
            ctx.fill(x, y, x + w, y + h, hover ? bgHover : bg);
            ctx.renderOutline(x, y, w, h, hover ? borderHover : border);
        };
    }

    /** Compact modern pill toggle switch (28x14px). */
    public static io.wispforest.owo.ui.core.Component toggleSwitch(boolean on, Runnable flip) {
        return new io.wispforest.owo.ui.base.BaseComponent() {
            { sizing(Sizing.fixed(28), Sizing.fixed(14)); }

            @Override
            public void draw(io.wispforest.owo.ui.core.OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
                int track = on ? 0xFF1F9D55 : 0xFF283042;
                int rim = on ? 0xFF34D399 : (isInBoundingBox(mouseX, mouseY) ? BORDER_HOVER : BORDER);
                ctx.fill(x, y, x + width, y + height, track);
                ctx.renderOutline(x, y, width, height, rim);
                int knobX = on ? (x + width - 12) : (x + 2);
                ctx.fill(knobX, y + 2, knobX + 10, y + height - 2, 0xFFF1F5F9);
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

    /** A bold orange heading. */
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

    /** A dark panel with an outline and padding. */
    public static FlowLayout panel(FlowLayout flow) {
        flow.surface(Surface.flat(BG_PANEL).and(Surface.outline(BORDER)));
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
            menu.surface(Surface.flat(0xF5151922).and(Surface.outline(BORDER_HOVER)));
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
        menu.surface(Surface.flat(0xF5151922).and(Surface.outline(BORDER_HOVER)));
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
}
