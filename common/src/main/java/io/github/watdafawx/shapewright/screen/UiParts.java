package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.GuiKitTheme;
import io.github.watdafawx.shapewright.client.kit.KitButton;
import io.github.watdafawx.shapewright.client.kit.KitCheckbox;
import io.github.watdafawx.shapewright.client.kit.KitEditBox;
import io.github.watdafawx.shapewright.client.kit.KitSwitch;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.wispforest.owo.ui.base.BaseComponent;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.core.Color;
import io.wispforest.owo.ui.core.CursorStyle;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import io.wispforest.owo.ui.core.Sizing;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;
import java.util.function.IntSupplier;

/**
 * The owo components the mod's owo screens are made of, drawn by the gui kit. They keep owo's types ({@link ButtonComponent},
 * {@link LabelComponent}, {@link TextBoxComponent}), so layout and event code is unchanged, but every pixel and colour comes from
 * {@link KitTheme} at draw time: the display cog's Light / Dark restyles an open screen without rebuilding it.
 */
final class UiParts {
    private UiParts() {}

    /** A button with the kit's face, bevel and contrast-checked label. */
    static final class Btn extends ButtonComponent {
        private boolean selected, primary;

        Btn(Component text, Consumer<ButtonComponent> onPress) {
            super(text, onPress);
        }

        Btn selected(boolean selected) {
            this.selected = selected;
            return this;
        }

        Btn primary(boolean primary) {
            this.primary = primary;
            return this;
        }

        @Override
        public void renderWidget(net.minecraft.client.gui.GuiGraphics gg, int mouseX, int mouseY, float delta) {
            GuiKitTheme t = KitTheme.get();
            KitButton.paintFace(gg, t, this, selected, primary);
            KitButton.paintLabel(gg, t, this, getMessage());
        }
    }

    /** A label whose colour follows the theme (and so the cog) every frame. */
    static final class Label extends LabelComponent {
        private final IntSupplier source;

        Label(Component text, IntSupplier source) {
            super(text);
            this.source = source;
            this.shadow = false;
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            this.color.set(Color.ofArgb(0xFF000000 | source.getAsInt()));
            super.draw(ctx, mouseX, mouseY, partialTicks, delta);
        }
    }

    /** A text field with the kit's field background and shadowless text. */
    static final class Box extends TextBoxComponent {
        private final long since = net.minecraft.Util.getMillis();
        private boolean editable = true;
        private net.minecraft.network.chat.Component hint;

        Box(Sizing sizing) {
            super(sizing);
        }

        /** Vanilla keeps the hint private and draws it with its own colours; the kit field draws it, so it is kept here too. */
        @Override
        public void setHint(net.minecraft.network.chat.Component hint) {
            this.hint = hint;
            super.setHint(hint);
        }

        @Override
        public void setEditable(boolean editable) {
            this.editable = editable;
            super.setEditable(editable);
        }

        @Override
        public void renderWidget(net.minecraft.client.gui.GuiGraphics gg, int mouseX, int mouseY, float delta) {
            GuiKitTheme t = KitTheme.get();
            setTextColor(t.fieldText);
            setTextColorUneditable(t.fieldDisabledText);
            KitEditBox.paint(this, gg, Minecraft.getInstance().font, t, editable && this.active, hint, since);
        }

        @Override
        public void drawFocusHighlight(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            // The kit field draws its own focus ring.
        }
    }

    /** The kit's 22x12 switch. The state is the caller's: a click runs {@code flip}, and the screen rebuilds or repaints. */
    static final class Switch extends BaseComponent {
        private final boolean on;
        private final Runnable flip;

        Switch(boolean on, Runnable flip) {
            this.on = on;
            this.flip = flip;
            sizing(Sizing.fixed(KitSwitch.W), Sizing.fixed(KitSwitch.H));
            cursorStyle(CursorStyle.HAND);
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            KitSwitch.paint(ctx, KitTheme.get(), x, y, on, isInBoundingBox(mouseX, mouseY), true);
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            flip.run();
            return true;
        }
    }

    /** The kit's 14x14 tick box, for an item you tick in a list. */
    static final class Tick extends BaseComponent {
        private final boolean checked;
        private final Runnable flip;

        Tick(boolean checked, Runnable flip) {
            this.checked = checked;
            this.flip = flip;
            sizing(Sizing.fixed(KitCheckbox.SIZE), Sizing.fixed(KitCheckbox.SIZE));
            cursorStyle(CursorStyle.HAND);
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            KitCheckbox.paint(ctx, KitTheme.get(), x, y, checked, isInBoundingBox(mouseX, mouseY), true);
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            flip.run();
            return true;
        }
    }

    static IntSupplier role(KitUi.Role role) {
        return () -> KitUi.color(role);
    }
}
