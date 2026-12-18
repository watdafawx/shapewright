package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitCheckbox;
import io.github.watdafawx.foxui.KitCollapsibleHeader;
import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitNumericStepper;
import io.github.watdafawx.foxui.KitSegmentedControl;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.foxui.KitSwitch;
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

import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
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
        /** Room the dropdown chevron takes at the right; the message carries trailing spaces this wide so owo sizes the button for it. */
        private static final String CHEVRON_ROOM = "    ";
        private boolean selected, primary;
        /** Set for a dropdown button: the label shown left of the chevron. */
        private Component dropdown;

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

        /** Makes this a dropdown button: {@code label}, then a chevron sprite at the right edge. */
        Btn dropdown(Component label) {
            this.dropdown = label;
            setMessage(Component.empty().append(label).append(CHEVRON_ROOM));
            return this;
        }

        @Override
        public void renderWidget(net.minecraft.client.gui.GuiGraphics gg, int mouseX, int mouseY, float delta) {
            GuiKitTheme t = KitTheme.get();
            KitButton.paintFace(gg, t, this, selected, primary);
            if (dropdown == null) {
                KitButton.paintLabel(gg, t, this, getMessage());
                return;
            }
            boolean hovered = active && isHovered();
            int color = !active ? t.btnDisabledText : hovered ? t.btnHoverText : t.btnText;
            int yOff = t.buttonTextYOffset(active, hovered);
            var font = Minecraft.getInstance().font;
            int right = getX() + width - 14;
            int startX = getX() + Math.max(4, (right - getX() - font.width(dropdown)) / 2);
            GuiKitTheme.drawClippedText(gg, font, dropdown, startX, right, getY() + (height - 7) / 2 + yOff, color, t.btnShadow);
            KitSprites.drawIcon(gg, t, KitSprites.Icon.CHEVRON_DOWN, getX() + width - 16, getY() + (height - 16) / 2 + yOff, color);
        }
    }

    /** A square button showing one kit icon; greyed with the disabled face when {@code active} is false. */
    static final class IconBtn extends ButtonComponent {
        private final KitSprites.Icon icon;
        private boolean selected;

        IconBtn(KitSprites.Icon icon, Component tooltip, Consumer<ButtonComponent> onPress) {
            super(tooltip, onPress);
            this.icon = icon;
        }

        IconBtn selected(boolean selected) {
            this.selected = selected;
            return this;
        }

        @Override
        public void renderWidget(net.minecraft.client.gui.GuiGraphics gg, int mouseX, int mouseY, float delta) {
            GuiKitTheme t = KitTheme.get();
            KitButton.paintFace(gg, t, this, selected, false);
            boolean hovered = active && isHovered();
            int color = !active ? t.btnDisabledText : hovered ? t.btnHoverText : t.btnText;
            KitSprites.drawIcon(gg, t, icon, getX() + (width - 16) / 2,
                    getY() + (height - 16) / 2 + t.buttonTextYOffset(active, hovered), color);
        }
    }

    /** {@link KitSegmentedControl} as an owo component: equal segments, one picked. Labels, icons or both. */
    static final class Segmented extends BaseComponent {
        private final List<Component> labels;
        private final List<KitSprites.Icon> icons;
        private final List<Component> tips;
        private final IntConsumer onSelect;
        private int selected;
        private int tipFor = -2;

        Segmented(List<Component> labels, List<KitSprites.Icon> icons, List<Component> tips, int selected, IntConsumer onSelect) {
            this.labels = List.copyOf(labels);
            this.icons = icons;
            this.tips = tips;
            this.selected = selected;
            this.onSelect = onSelect;
            cursorStyle(CursorStyle.HAND);
        }

        @Override
        protected int determineHorizontalContentSize(Sizing sizing) {
            return KitSegmentedControl.preferredWidth(Minecraft.getInstance().font, labels, icons);
        }

        @Override
        protected int determineVerticalContentSize(Sizing sizing) {
            return 16;
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            int hovered = isInBoundingBox(mouseX, mouseY) ? KitSegmentedControl.segmentAt(x, width, labels.size(), mouseX) : -1;
            if (hovered != tipFor && !tips.isEmpty()) {
                tipFor = hovered;
                if (hovered >= 0 && hovered < tips.size() && tips.get(hovered) != null) tooltip(tips.get(hovered));
                else tooltip((List<net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent>) null);
            }
            KitSegmentedControl.paint(ctx, KitTheme.get(), x, y, width, height, labels, icons, selected, hovered, true);
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            int i = KitSegmentedControl.segmentAt(x, width, labels.size(), x + mouseX);
            if (i < 0) return false;
            click();
            if (i != selected) {
                selected = i;
                onSelect.accept(i);
            }
            return true;
        }
    }

    /** {@link KitNumericStepper} as an owo component: {@code - [value] +}, scroll wheel, Shift for the larger step. */
    static final class Stepper extends BaseComponent {
        private final int step, shiftStep, min, max;
        private final Consumer<Integer> onChange;
        private int value;

        Stepper(int value, int step, int shiftStep, int min, int max, Consumer<Integer> onChange) {
            this.min = Math.min(min, max);
            this.max = Math.max(min, max);
            this.step = Math.max(1, step);
            this.shiftStep = Math.max(1, shiftStep);
            this.onChange = onChange;
            this.value = Math.max(this.min, Math.min(this.max, value));
            cursorStyle(CursorStyle.HAND);
        }

        @Override
        protected int determineHorizontalContentSize(Sizing sizing) {
            var font = Minecraft.getInstance().font;
            int digits = Math.max(font.width(Integer.toString(min)), font.width(Integer.toString(max)));
            return 2 * 16 + 2 + Math.max(20, digits + 8);
        }

        @Override
        protected int determineVerticalContentSize(Sizing sizing) {
            return 16;
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            int hover = isInBoundingBox(mouseX, mouseY) ? KitNumericStepper.partAt(x, width, height, mouseX) : KitNumericStepper.NONE;
            KitNumericStepper.paint(ctx, KitTheme.get(), x, y, width, height, Component.literal(Integer.toString(value)),
                    value > min, value < max, hover, true);
        }

        private void nudge(int dir) {
            int next = Math.max(min, Math.min(max, value + dir * KitNumericStepper.stepFor(step, shiftStep)));
            if (next == value) return;
            value = next;
            onChange.accept(next);
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            int part = KitNumericStepper.partAt(x, width, height, x + mouseX);
            if (part != KitNumericStepper.MINUS && part != KitNumericStepper.PLUS) return false;
            click();
            nudge(part == KitNumericStepper.PLUS ? 1 : -1);
            return true;
        }

        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            if (amount == 0) return false;
            nudge(amount > 0 ? 1 : -1);
            return true;
        }
    }

    /** {@link KitCollapsibleHeader} as an owo component: a full-width bar with a chevron; a click runs {@code onToggle}. */
    static final class Header extends BaseComponent {
        private final Component label;
        private final Runnable onToggle;
        private boolean expanded;

        Header(Component label, boolean expanded, Runnable onToggle) {
            this.label = label;
            this.expanded = expanded;
            this.onToggle = onToggle;
            horizontalSizing(Sizing.fill(100));
            verticalSizing(Sizing.fixed(14));
            cursorStyle(CursorStyle.HAND);
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            KitCollapsibleHeader.paint(ctx, KitTheme.get(), x, y, width, height, label, expanded, isInBoundingBox(mouseX, mouseY), true);
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            click();
            expanded = !expanded;
            onToggle.run();
            return true;
        }
    }

    /**
     * A block swatch: the kit's slot cell with the item in it, its slot number small in the top-left corner and a gold lock badge
     * in the bottom-right when locked. Left click picks it, right click locks or unlocks it.
     */
    static final class Swatch extends BaseComponent {
        static final int SIZE = 20;
        private final int slot;
        private final net.minecraft.world.item.ItemStack stack;
        private final boolean selected, locked;
        private final Runnable onSelect, onToggleLock;

        Swatch(int slot, net.minecraft.world.item.ItemStack stack, boolean selected, boolean locked, Runnable onSelect,
                Runnable onToggleLock, Component tooltip) {
            this.slot = slot;
            this.stack = stack;
            this.selected = selected;
            this.locked = locked;
            this.onSelect = onSelect;
            this.onToggleLock = onToggleLock;
            sizing(Sizing.fixed(SIZE), Sizing.fixed(SIZE));
            cursorStyle(CursorStyle.HAND);
            if (tooltip != null) tooltip(tooltip);
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            GuiKitTheme t = KitTheme.get();
            KitSprites.drawSlot(ctx, t, x + 1, y + 1);
            if (stack != null && !stack.isEmpty()) ctx.renderItem(stack, x + 2, y + 2);
            boolean hovered = isInBoundingBox(mouseX, mouseY);
            if (selected) {
                ctx.renderOutline(x, y, width, height, t.rowSelBorder);
            } else if (hovered) {
                ctx.renderOutline(x, y, width, height, (0x90 << 24) | (t.rowSelBorder & 0xFFFFFF));
            }
            // Corner marks sit above the item (items draw up to z 150 + their depth).
            var pose = ctx.pose();
            pose.pushPose();
            pose.translate(0, 0, 250);
            if (slot > 0) {
                pose.pushPose();
                pose.translate(x + 2, y + 2, 0);
                pose.scale(0.5f, 0.5f, 1);
                ctx.drawString(Minecraft.getInstance().font, Integer.toString(slot), 0, 0, t.rowMuted, false);
                pose.popPose();
            }
            if (locked) {
                ctx.fill(x + width - 8, y + height - 8, x + width - 1, y + height - 1, (0xD0 << 24) | (t.panelBg & 0xFFFFFF));
                KitSprites.drawIcon(ctx, t, KitSprites.Icon.LOCK, x + width - 8.5f, y + height - 8.5f, 0.5f, t.accentGold);
            }
            pose.popPose();
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            if (button == 0 && onSelect != null) {
                click();
                onSelect.run();
                return true;
            }
            if (button == 1 && onToggleLock != null) {
                click();
                onToggleLock.run();
                return true;
            }
            return false;
        }
    }

    /** The vanilla button click, for components that are not vanilla buttons. */
    static void click() {
        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0F));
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
