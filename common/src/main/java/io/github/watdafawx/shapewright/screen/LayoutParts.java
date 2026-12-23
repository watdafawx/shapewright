package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Text;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.IntSupplier;

/** What the screens on Fox UI's layout share: kit-coloured text, buttons, the display cog and panels. */
final class LayoutParts {
    private LayoutParts() {}

    static Text text(Component text, IntSupplier color) {
        return new Text(text, color);
    }

    static Text text(Component text, KitUi.Role role) {
        return new Text(text, () -> KitUi.color(role));
    }

    /** Takes the room left over along a row or column. */
    static Node space() {
        return new Node(Size.expand(), Size.fixed(0));
    }

    static KitButton button(Component label, int w, int h, Runnable action) {
        return new KitButton(KitTheme::get, 0, 0, w, h, label, b -> action.run());
    }

    static Node place(Component label, int w, int h, Runnable action) {
        return new Widget<>(button(label, w, h, action));
    }

    static Node cog(Screen screen, KitScaleBinding binding) {
        return new Widget<>(KitUi.display(screen, binding).trigger(0, 0, 16));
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
