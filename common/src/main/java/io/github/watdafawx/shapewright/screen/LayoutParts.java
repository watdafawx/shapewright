package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitDropdown;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitPopover;
import io.github.watdafawx.foxui.KitSegmentedControl;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Insets;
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
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** What the screens on Fox UI's layout share: kit-coloured text, buttons, the display cog and panels. */
final class LayoutParts {
    private LayoutParts() {}

    /** The layout on a screen; it keeps its tooltips to itself while a popover (display menu, dropdown) is open. */
    static LayoutView view(Screen screen, Node root) {
        return new LayoutView(screen, root).quietWhile(() -> ShapeKit.POPOVERS.open(screen) != null);
    }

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

    /** A button as wide as its label asks. */
    static KitButton button(Component label, int h, Runnable action) {
        return button(label, Minecraft.getInstance().font.width(label) + 12, h, action);
    }

    /** A square icon button; the tooltip also narrates it. */
    static KitIconButton icon(KitSprites.Icon icon, Component tooltip, int size, Runnable action) {
        KitIconButton button = new KitIconButton(KitTheme::get, 0, 0, size, icon, tooltip, b -> action.run());
        button.setTooltip(Tooltip.create(tooltip));
        return button;
    }

    /** A button that opens something: its label, then a down chevron at its right edge. */
    static KitButton menuButton(Component label, int w, int h, Runnable action) {
        return new KitButton(KitTheme::get, 0, 0, w, h, label, b -> action.run()) {
            @Override
            protected void renderLabel(GuiGraphics gg, int color, int yOff) {
                var font = Minecraft.getInstance().font;
                int right = getX() + width - 14;
                int start = getX() + Math.max(4, (right - getX() - font.width(getMessage())) / 2);
                GuiKitTheme.drawClippedText(gg, font, getMessage(), start, right, getY() + (height - 7) / 2 + yOff, color, false);
                KitSprites.drawIcon(gg, KitTheme.get(), KitSprites.Icon.CHEVRON_DOWN, getX() + width - 16, getY() + (height - 16) / 2 + yOff, color);
            }
        };
    }

    /** How tall an opened menu gets before it scrolls. */
    private static final int MENU_H = 198;

    /**
     * A {@link #menuButton} whose press lists {@code labels} under it, {@code current} marked; {@code pick} gets the index chosen.
     * The labels are asked for on every press.
     */
    static KitButton dropMenu(Screen screen, Component label, int w, int h, Supplier<List<String>> labels, String current,
            IntConsumer pick) {
        KitButton[] button = new KitButton[1];
        button[0] = menuButton(label, w, h, () -> openMenu(screen, button[0], labels.get(), current, pick));
        return button[0];
    }

    /** Lists {@code labels} in a popover under {@code anchor} (above it when there is no room below), scrolling when long. */
    static void openMenu(Screen screen, AbstractWidget anchor, List<String> labels, String current, IntConsumer pick) {
        var font = Minecraft.getInstance().font;
        int room = Math.max(160, screen.width / 2);
        int width = anchor.getWidth();
        for (String label : labels) width = Math.max(width, Math.min(room, font.width(label) + 14));
        KitPopover menu = new KitPopover(KitTheme::get, width, 0).maxContentHeight(MENU_H).attach(ShapeKit.POPOVERS, screen);
        KitButton picked = null;
        for (int i = 0; i < labels.size(); i++) {
            int index = i;
            String text = labels.get(i);
            // Too long: keep the end, which is the file name of a schematic path
            boolean cut = font.width(text) > width - 10;
            String shown = cut ? "…" + font.plainSubstrByWidth(text, width - 10 - font.width("…"), true) : text;
            KitButton item = menu.addMenuItem(Component.literal(shown), () -> pick.accept(index));
            if (cut) item.setTooltip(Tooltip.create(Component.literal(text)));
            if (picked == null && text.equals(current)) picked = item.setSelected(true);
        }
        menu.open(anchor, KitPopover.Side.BELOW, screen.width, screen.height);
        if (picked != null) menu.reveal(picked);
    }

    /** A strip of choices, one picked, as wide as its labels ask. */
    static Node segmented(List<Component> labels, int height, int selected, IntConsumer onSelect) {
        int width = KitSegmentedControl.preferredWidth(Minecraft.getInstance().font, labels, null);
        return new Widget<>(new KitSegmentedControl(KitTheme::get, 0, 0, width, height, labels, selected, onSelect));
    }

    /** The vanilla button click, for drawn things that are pressed like one. */
    static void click() {
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
    }

    /** A dropdown of {@code options}; {@code pick} runs when one is chosen. */
    static <T> KitDropdown<T> dropdown(int w, int h, T[] options, T value, Function<T, String> name, Consumer<T> pick) {
        return new KitDropdown<>(KitTheme::get, ShapeKit.POPOVERS, w, h, List.of(options), value,
                o -> Component.literal(name.apply(o)), pick);
    }

    /** A widget as wide as the room it is in. */
    static Widget<?> wide(AbstractWidget widget) {
        return new Widget<>(widget, Size.fill(), Size.fixed(widget.getHeight()));
    }

    /** A label at the left, the control at the right; a long label wraps instead of being cut. */
    static Box setting(String labelKey, Node control) {
        Box row = Box.row(Size.fill(), Size.content()).align(Box.Align.START, Box.Align.CENTER);
        Text label = text(Component.translatable(labelKey), KitUi.Role.TEXT);
        label.sizing(Size.expand(), Size.content()).margins(Insets.right(4));
        return row.child(label).child(control);
    }

    static Scroll scroll(Size horizontal, Size vertical, Node content) {
        return new Scroll(KitTheme::get, horizontal, vertical, content);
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
