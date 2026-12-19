package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.ParentComponent;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import net.minecraft.network.chat.Component;

import java.util.function.IntSupplier;

/**
 * The owo-ui side of the gui kit: every button, label, field, switch and surface the mod's owo screens use, drawn with the kit's
 * skin ({@link GuiKitTheme}: AE2 textures when AE2 is present, else the procedural light or dark twin). Nothing here holds a
 * colour; the theme is read as each thing is drawn, so the display cog restyles an open screen at once.
 */
public final class Ui {

    /** Icon controls use their message for narration, not as a visible label. */
    public static boolean iconOnly(net.minecraft.client.gui.components.AbstractButton button) {
        return button instanceof UiParts.IconBtn || button instanceof io.github.watdafawx.foxui.KitIconButton;
    }

    private Ui() {}

    // ---- surfaces ----

    /** A framed card: a sunken group of controls. */
    public static FlowLayout card(FlowLayout flow) {
        flow.surface(inset());
        flow.padding(Insets.of(6));
        return flow;
    }

    /** Dims the world behind a screen. */
    public static Surface backdrop() {
        return (ctx, c) -> KitUi.backdrop(ctx, c.x(), c.y(), c.width(), c.height());
    }

    /** A sunken area: a list, a preview, a group of settings. */
    public static Surface inset() {
        return (ctx, c) -> KitUi.inset(ctx, c.x(), c.y(), c.width(), c.height());
    }

    /** The kit's panel, filling the component. */
    public static Surface window() {
        return (ctx, c) -> KitUi.panel(ctx, c.x(), c.y(), c.width(), c.height());
    }

    /** The face of a button, for rows and cards that are clicked like one. */
    public static Surface face(KitUi.State state) {
        return (ctx, c) -> KitUi.button(ctx, c.x(), c.y(), c.width(), c.height(), state);
    }

    /** Behind a dropdown: solid, so what is under it does not read through. */
    public static Surface menuSurface() {
        return (ctx, c) -> KitUi.popup(ctx, c.x(), c.y(), c.width(), c.height());
    }

    // ---- buttons ----

    /** A button. */
    public static ButtonComponent flatBtn(Component text, java.util.function.Consumer<ButtonComponent> onPress) {
        return new UiParts.Btn(text, onPress);
    }

    /** A tab; the open one is marked. */
    public static ButtonComponent pillTab(Component text, boolean active, java.util.function.Consumer<ButtonComponent> onPress) {
        return new UiParts.Btn(text, onPress).selected(active);
    }

    /** The screen's main action. */
    public static ButtonComponent primaryBtn(Component text, java.util.function.Consumer<ButtonComponent> onPress) {
        return new UiParts.Btn(text, onPress).primary(true);
    }

    /** A button that shows as the picked one of a group. */
    public static ButtonComponent selectedBtn(Component text, boolean selected, java.util.function.Consumer<ButtonComponent> onPress) {
        return new UiParts.Btn(text, onPress).selected(selected);
    }

    /**
     * A square icon button (16x16) with a hover tooltip, which is also its narration. Set {@code active(false)} to grey it out:
     * the face turns to the disabled one and the icon to the disabled text colour.
     */
    public static ButtonComponent iconBtn(KitSprites.Icon icon, Component tooltip, java.util.function.Consumer<ButtonComponent> onPress) {
        return iconBtn(icon, tooltip, 16, onPress);
    }

    /** {@link #iconBtn} at the height of the row's other controls (at least 15 px, so the glyph keeps its padding). */
    public static ButtonComponent iconBtn(KitSprites.Icon icon, Component tooltip, int size,
            java.util.function.Consumer<ButtonComponent> onPress) {
        int s = Math.max(15, size);
        ButtonComponent b = new UiParts.IconBtn(icon, tooltip, onPress);
        w(b).sizing(Sizing.fixed(s), Sizing.fixed(s));
        w(b).tooltip(tooltip);
        return b;
    }

    /** {@link #iconBtn} that shows as the picked one of a group (a tool). */
    public static ButtonComponent iconBtn(KitSprites.Icon icon, Component tooltip, boolean selected,
            java.util.function.Consumer<ButtonComponent> onPress) {
        ButtonComponent b = iconBtn(icon, tooltip, 16, onPress);
        ((UiParts.IconBtn) b).selected(selected);
        return b;
    }

    /**
     * A connected strip of mutually exclusive choices (tabs, tools): one outer edge, 1 px dividers, the picked one lit. 16 px tall,
     * every segment as wide as the widest label. A click on another segment picks it and calls {@code onSelect} with its index.
     */
    public static io.wispforest.owo.ui.core.Component segmented(java.util.List<Component> labels, int selected,
            java.util.function.IntConsumer onSelect) {
        return new UiParts.Segmented(labels, java.util.List.of(), java.util.List.of(), selected, onSelect);
    }

    /** {@link #segmented} with an icon per segment and no words; {@code tooltips} (same order) name each segment on hover. */
    public static io.wispforest.owo.ui.core.Component segmented(java.util.List<KitSprites.Icon> icons, java.util.List<Component> tooltips,
            int selected, java.util.function.IntConsumer onSelect) {
        java.util.List<Component> empty = java.util.Collections.nCopies(icons.size(), Component.empty());
        return new UiParts.Segmented(empty, icons, tooltips, selected, onSelect);
    }

    /**
     * A {@code - [value] +} stepper, 16 px tall: the buttons and the scroll wheel step by {@code step}, or {@code shiftStep} with
     * Shift held; the value stays within {@code [min, max]} and every change is passed to {@code onChange}.
     */
    public static io.wispforest.owo.ui.core.Component stepper(int value, int step, int shiftStep, int min, int max,
            java.util.function.Consumer<Integer> onChange) {
        return new UiParts.Stepper(value, step, shiftStep, min, max, onChange);
    }

    /**
     * The bar over a collapsible section, full width and 14 px tall: a down chevron when open, a right chevron when folded, then
     * the label. A click runs {@code onToggle} (the screen flips its state and rebuilds the section).
     */
    public static io.wispforest.owo.ui.core.Component collapsibleHeader(Component label, boolean expanded, Runnable onToggle) {
        return new UiParts.Header(label, expanded, onToggle);
    }

    /**
     * A 20x20 block swatch: the item in a slot cell, its slot number small in the top-left corner (none for {@code slot <= 0}),
     * a lock badge when {@code locked}, outlined when {@code selected}. Left click runs {@code onSelect}, right click
     * {@code onToggleLock} (either may be null).
     */
    public static io.wispforest.owo.ui.core.Component swatch(int slot, net.minecraft.world.item.ItemStack stack, boolean selected,
            boolean locked, Runnable onSelect, Runnable onToggleLock, Component tooltip) {
        return new UiParts.Swatch(slot, stack, selected, locked, onSelect, onToggleLock, tooltip);
    }

    /** A button that opens a menu: the label, then a down chevron at its right edge. */
    public static ButtonComponent dropBtn(Component text, java.util.function.Consumer<ButtonComponent> onPress) {
        return new UiParts.Btn(text, onPress).dropdown(text);
    }

    /** The kit's on/off switch (22x12). */
    public static io.wispforest.owo.ui.core.Component toggleSwitch(boolean on, Runnable flip) {
        return new UiParts.Switch(on, flip);
    }

    /** The kit's tick box (14x14), for an item you tick in a list. */
    public static io.wispforest.owo.ui.core.Component tickBox(boolean checked, Runnable flip) {
        return new UiParts.Tick(checked, flip);
    }

    /** A text field in the kit's skin. */
    public static TextBoxComponent textBox(Sizing horizontal) {
        return new UiParts.Box(horizontal);
    }

    public static TextBoxComponent textBox(Sizing horizontal, String text) {
        TextBoxComponent box = new UiParts.Box(horizontal);
        box.text(text);
        return box;
    }

    // ---- text ----

    /**
     * A label whose text clicks do nothing. owo passes clicks on plain text to the screen with no style,
     * and a mod in the pack (an EMI add-on) crashes on that; none of our labels have links anyway.
     */
    public static LabelComponent label(Component text) {
        return label(text, Role.TEXT);
    }

    /** A label in one of the theme's text colours. */
    public static LabelComponent label(Component text, Role role) {
        return label(text, UiParts.role(role));
    }

    /** A label in a colour the theme works out each frame. */
    public static LabelComponent label(Component text, IntSupplier color) {
        return new UiParts.Label(text, color).textClickHandler(style -> false);
    }

    public static LabelComponent muted(Component text) {
        return label(text, Role.MUTED);
    }

    /** A bold heading. */
    public static LabelComponent heading(String text) {
        return (LabelComponent) label(Component.literal(text).withStyle(s -> s.withBold(true)), Role.TEXT).margins(Insets.bottom(2));
    }

    /** Applies the {@link #label} guard to every label under a component (e.g. dropdown entries). */
    public static void ignoreTextClicks(io.wispforest.owo.ui.core.Component c) {
        if (c instanceof LabelComponent l) l.textClickHandler(style -> false);
        if (c instanceof ParentComponent parent) parent.children().forEach(Ui::ignoreTextClicks);
    }

    /** Pushes what follows to the right edge (owo's own spacer also grows vertically, stretching the row). */
    public static io.wispforest.owo.ui.core.Component hspace() {
        return io.wispforest.owo.ui.component.Components.spacer().verticalSizing(Sizing.fixed(0));
    }

    /** A sunken panel with padding. */
    public static FlowLayout panel(FlowLayout flow) {
        flow.surface(inset());
        flow.padding(Insets.of(6));
        return flow;
    }

    // ---- dropdown menus ----

    /** Height of one entry in a dropdown menu, for placing the menu before it is laid out. */
    private static final int MENU_ENTRY_H = 16;
    /** Rows a scrolling menu shows at once. */
    private static final int SCROLL_ENTRIES = 14;

    /**
     * A button showing the current choice with a down chevron ({@link #dropBtn}); clicking opens a menu of every option (current
     * one marked). Picking applies it, then runs {@code after}.
     */
    public static <T> ButtonComponent choice(net.minecraft.client.gui.screens.Screen screen,
            FlowLayout root, String shown, java.util.List<T> options, java.util.function.Function<T, String> name,
            java.util.function.Consumer<T> pick, Runnable after) {
        return dropBtn(Component.literal(shown), b -> openMenu(screen, root, b, shown, options, name, pick, after));
    }

    /**
     * Opens a menu under the button (above it when there is no room below), in several columns when the options would not fit
     * the screen's height, or in one scrolling list when the columns would not fit across. Closes on any click outside it.
     */
    public static <T> void openMenu(net.minecraft.client.gui.screens.Screen screen, FlowLayout root,
            net.minecraft.client.gui.components.AbstractWidget b, String current, java.util.List<T> options,
            java.util.function.Function<T, String> name, java.util.function.Consumer<T> pick, Runnable after) {
        var font = net.minecraft.client.Minecraft.getInstance().font;
        int perColumn = Math.max(1, (screen.height - 12) / MENU_ENTRY_H);
        int columns = (options.size() + perColumn - 1) / perColumn;
        int entryW = Math.max(b.getWidth(), 40);
        for (T option : options) entryW = Math.max(entryW, font.width(name.apply(option)) + 14);
        // Columns that would run off the side (long or very many entries) become one scrolling list instead
        boolean scrolling = columns * entryW + 6 > screen.width - 8;
        if (scrolling) {
            columns = 1;
            perColumn = options.size();
            entryW = Math.min(entryW, Math.max(160, screen.width / 2));
        }
        boolean single = columns == 1 && !scrolling;
        int rows = scrolling ? Math.min(SCROLL_ENTRIES, options.size()) : Math.min(options.size(), perColumn);
        int menuW = columns * entryW + (scrolling ? 12 : 6);
        int menuH = rows * MENU_ENTRY_H + 6;
        int x = Math.max(4, Math.min(b.getX(), screen.width - menuW - 4));
        // One column or a scrolling list hangs under the button like a dropdown (above it when there is no room below)
        int below = b.getY() + b.getHeight();
        int wantedY = !(single || scrolling) ? b.getY() : below + menuH <= screen.height - 4 ? below : b.getY() - menuH;
        int y = Math.max(4, Math.min(wantedY, screen.height - menuH - 4));

        io.wispforest.owo.ui.core.Component selected = null;
        FlowLayout menu = io.wispforest.owo.ui.container.Containers.horizontalFlow(Sizing.content(), Sizing.content());
        menu.surface(menuSurface());
        menu.padding(Insets.of(3));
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
                boolean picked = text.equals(current);
                // Too long: keep the end, which is the file name of a schematic path
                int room = entryW - 10;
                boolean cut = font.width(text) > room;
                String shown = cut ? "…" + font.plainSubstrByWidth(text, room - font.width("…"), true) : text;
                var entry = selectedBtn(Component.literal(shown), picked, btn -> {
                    pick.accept(option);
                    root.removeChild(backdrop);
                    root.removeChild(menu);
                    after.run();
                });
                w(entry).sizing(Sizing.fixed(entryW), Sizing.fixed(MENU_ENTRY_H));
                if (cut) w(entry).tooltip(Component.literal(text));
                if (picked) selected = w(entry);
                column.child(w(entry));
            }
            if (scrolling) {
                var scroll = io.wispforest.owo.ui.container.Containers.verticalScroll(
                        Sizing.fixed(menuW - 6), Sizing.fixed(menuH - 6), column);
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
    static void clearOnRightClick(TextBoxComponent box) {
        w(box).mouseDown().subscribe((x, y, button) -> {
            if (button != 1) return false;
            box.text("");
            return true;
        });
    }

    // ---- the display cog ----

    /**
     * The display cog (theme and this screen's GUI scale) as an owo component, 16x16. Put it last in the header row of the
     * screen's panel, so it sits at the panel's top right. {@code binding} is the screen's {@code KitScaleBinding} (the screen is
     * a {@code KitScaled}).
     */
    public static io.wispforest.owo.ui.core.Component cog(net.minecraft.client.gui.screens.Screen screen,
            io.github.watdafawx.shapewright.client.kit.KitScaleBinding binding) {
        return cog(screen, binding, 16);
    }

    /** The cog at the height of the header's other controls (they all share one height, so the row lines up). */
    public static io.wispforest.owo.ui.core.Component cog(net.minecraft.client.gui.screens.Screen screen,
            io.github.watdafawx.shapewright.client.kit.KitScaleBinding binding, int size) {
        return w(KitUi.display(screen, binding).trigger(0, 0, size)).sizing(Sizing.fixed(size), Sizing.fixed(size));
    }

    // ---- theme shortcuts for screens that draw by hand ----

    public static int textColor() {
        return KitUi.text();
    }

    public static int mutedColor() {
        return KitUi.muted();
    }

    public static GuiKitTheme theme() {
        return KitTheme.get();
    }
}
