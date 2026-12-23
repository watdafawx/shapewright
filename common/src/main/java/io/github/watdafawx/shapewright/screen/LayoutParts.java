package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitDropdown;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.LayoutKit;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Text;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Fox UI's {@link LayoutKit} with this mod's theme, popovers and text colours, plus the display cog and windows. */
final class LayoutParts {
    private static final LayoutKit KIT = new LayoutKit(KitTheme::get, ShapeKit.POPOVERS);

    private LayoutParts() {}

    static LayoutView view(Screen screen, Node root) {
        return KIT.view(screen, root);
    }

    static Text text(Component text, IntSupplier color) {
        return LayoutKit.text(text, color);
    }

    static Text text(Component text, KitUi.Role role) {
        return LayoutKit.text(text, () -> KitUi.color(role));
    }

    static Node space() {
        return LayoutKit.space();
    }

    static KitButton button(Component label, int w, int h, Runnable action) {
        return KIT.button(label, w, h, action);
    }

    static KitButton button(Component label, int h, Runnable action) {
        return KIT.button(label, h, action);
    }

    static Node place(Component label, int w, int h, Runnable action) {
        return KIT.place(label, w, h, action);
    }

    static Node cog(Screen screen, KitScaleBinding binding) {
        return cog(screen, binding, 16);
    }

    static Node cog(Screen screen, KitScaleBinding binding, int size) {
        return new Widget<>(KitUi.display(screen, binding).trigger(0, 0, size));
    }

    /** A bold heading. */
    static Text heading(String text) {
        Text heading = text(Component.literal(text).withStyle(x -> x.withBold(true)), KitUi.Role.TEXT);
        heading.margins(Insets.bottom(2));
        return heading;
    }

    static KitIconButton icon(KitSprites.Icon icon, Component tooltip, int size, Runnable action) {
        return KIT.icon(icon, tooltip, size, action);
    }

    static KitButton menuButton(Component label, int w, int h, Runnable action) {
        return KIT.menuButton(label, w, h, action);
    }

    static KitButton dropMenu(Screen screen, Component label, int w, int h, Supplier<List<String>> labels, String current,
            IntConsumer pick) {
        return KIT.dropMenu(screen, label, w, h, labels, current, pick);
    }

    static void openMenu(Screen screen, AbstractWidget anchor, List<String> labels, String current, IntConsumer pick) {
        KIT.openMenu(screen, anchor, labels, current, pick);
    }

    static Node segmented(List<Component> labels, int height, int selected, IntConsumer onSelect) {
        return KIT.segmented(labels, height, selected, onSelect);
    }

    static void click() {
        LayoutKit.click();
    }

    static <T> KitDropdown<T> dropdown(int w, int h, T[] options, T value, Function<T, String> name, Consumer<T> pick) {
        return KIT.dropdown(w, h, options, value, name, pick);
    }

    static Widget<?> wide(AbstractWidget widget) {
        return LayoutKit.wide(widget);
    }

    static Box setting(String labelKey, Node control) {
        return LayoutKit.setting(Component.translatable(labelKey), () -> KitUi.color(KitUi.Role.TEXT), control);
    }

    static Scroll scroll(Size horizontal, Size vertical, Node content) {
        return KIT.scroll(horizontal, vertical, content);
    }

    /** Makes {@code box} a list row that can be clicked (left button). */
    static <T extends Node> T row(T box, boolean selected, Runnable action) {
        return KIT.row(box, selected, action);
    }

    /** A sunken panel with padding. */
    static Box panel(Box box) {
        box.surface(KitUi::inset);
        box.padding(Insets.of(6));
        return box;
    }

    /** A screen's window, resized by its edges and remembered under {@code key}. */
    static ResizableBox window(String key, int defaultW, int defaultH, int minW, int minH) {
        return new ResizableBox(KitTheme::get, ShapeKit.windowSize(key), defaultW, defaultH, minW, minH)
                .hint(Component.translatable("shapewright.screen.resize_hint"));
    }
}
