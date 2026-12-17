package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.KitButton;
import io.github.watdafawx.shapewright.client.kit.KitCheckbox;
import io.github.watdafawx.shapewright.client.kit.KitEditBox;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;

/**
 * Reusable UI field builders for screens. Holds field/checkbox state and
 * provides input-handling and rendering helpers.
 */
public class ScreenWidgets {

    // ---- layout constants ----
    public static final int LABEL_W = 62;
    public static final int EDIT_W = 40;
    public static final int VEC_EDIT_W = 38;
    public static final int FIELD_H = 16;
    public static final int ROW_GAP = 22;
    public static final int VEC3_EXTRA_Y = 8;

    // ---- records ----
    public record IntFieldEntry(EditBox field, IntConsumer setter) {}
    public record DoubleFieldEntry(EditBox field, DoubleConsumer setter, double step) {}
    public record CheckboxEntry(int x, int y, int w, int h, String label, boolean value, Runnable toggle) {}

    // ---- state ----
    private final List<IntFieldEntry> intFields = new ArrayList<>();
    private final List<DoubleFieldEntry> doubleFields = new ArrayList<>();
    private final List<CheckboxEntry> checkboxes = new ArrayList<>();

    private final Font font;
    private final Consumer<AbstractWidget> widgetAdder;

    /**
     * @param font       the screen's font
     * @param widgetAdder typically {@code screen::addRenderableWidget}
     */
    public ScreenWidgets(Font font, Consumer<AbstractWidget> widgetAdder) {
        this.font = font;
        this.widgetAdder = widgetAdder;
    }

    /** A dialog in the kit's panel. */
    public static void drawDarkPanel(GuiGraphics g, int x, int y, int w, int h) {
        KitUi.window(g, x, y, w, h);
    }

    /** A kit {@link Button}. */
    public static KitButton flatButton(int x, int y, int w, int h, Component label, Button.OnPress onPress) {
        return new KitButton(KitTheme::get, x, y, w, h, label, onPress);
    }

    /** The screen's main action: a kit button with the green accent. */
    public static KitButton primaryButton(int x, int y, int w, int h, Component label, Button.OnPress onPress) {
        return flatButton(x, y, w, h, label, onPress).setPrimary(true);
    }

    /** Drop-in replacement for {@link Button#builder} that produces a kit button. */
    public static FlatBuilder flatBuilder(Component label, Button.OnPress onPress) {
        return new FlatBuilder(label, onPress, false);
    }

    public static final class FlatBuilder {
        private final Component label;
        private final Button.OnPress onPress;
        private final boolean primary;
        private int x, y, w = 150, h = 20;
        private Tooltip tooltip;

        FlatBuilder(Component label, Button.OnPress onPress, boolean primary) {
            this.label = label;
            this.onPress = onPress;
            this.primary = primary;
        }

        public FlatBuilder bounds(int x, int y, int w, int h) {
            this.x = x; this.y = y; this.w = w; this.h = h;
            return this;
        }

        public FlatBuilder pos(int x, int y) {
            this.x = x; this.y = y;
            return this;
        }

        public FlatBuilder size(int w, int h) {
            this.w = w; this.h = h;
            return this;
        }

        public FlatBuilder tooltip(Tooltip tooltip) {
            this.tooltip = tooltip;
            return this;
        }

        public KitButton build() {
            KitButton b = new KitButton(KitTheme::get, x, y, w, h, label, onPress).setPrimary(primary);
            if (tooltip != null) b.setTooltip(tooltip);
            return b;
        }
    }

    /** A kit text field. */
    private EditBox field(int x, int y, int w) {
        return new KitEditBox(KitTheme::get, font, x, y, w, FIELD_H);
    }

    /** Clears all tracked fields/checkboxes. Call at the start of {@code init()}. */
    public void clear() {
        intFields.clear();
        doubleFields.clear();
        checkboxes.clear();
    }

    // =========================================================================
    // Int field with –/+ buttons
    // =========================================================================

    public void addIntField(int x, int y, String value, IntConsumer setter) {
        EditBox field = field(x + LABEL_W + 12, y, EDIT_W);
        field.setValue(value);
        field.setFilter(s -> s.matches("-?\\d*"));
        field.setResponder(s -> {
            try { setter.accept(Integer.parseInt(s)); }
            catch (NumberFormatException ignored) {}
        });
        field.setTooltip(Tooltip.create(Component.literal("Scroll to adjust")));

        widgetAdder.accept(flatButton(x + LABEL_W, y, 12, FIELD_H, Component.literal("−"),
                btn -> stepInt(field, setter, -1)));
        widgetAdder.accept(field);
        widgetAdder.accept(flatButton(x + LABEL_W + 12 + EDIT_W, y, 12, FIELD_H, Component.literal("+"),
                btn -> stepInt(field, setter, +1)));

        intFields.add(new IntFieldEntry(field, setter));
    }

    public void stepInt(EditBox field, IntConsumer setter, int delta) {
        int cur;
        try { cur = Integer.parseInt(field.getValue()); }
        catch (NumberFormatException e) { cur = 0; }
        int next = cur + delta;
        field.setValue(String.valueOf(next));
        setter.accept(next);
    }

    // =========================================================================
    // Double field with –/+ buttons
    // =========================================================================

    public void addDoubleField(int x, int y, String value, DoubleConsumer setter) {
        addDoubleField(x, y, value, setter, 0.5);
    }

    /** @param step how much the −/+ buttons and scrolling change the value */
    public void addDoubleField(int x, int y, String value, DoubleConsumer setter, double step) {
        EditBox field = field(x + LABEL_W + 16, y, EDIT_W);
        field.setValue(value);
        field.setFilter(s -> s.matches("-?\\d*\\.?\\d*"));
        field.setResponder(s -> {
            try { setter.accept(Double.parseDouble(s)); }
            catch (NumberFormatException ignored) {}
        });

        widgetAdder.accept(flatButton(x + LABEL_W + 2, y, 12, FIELD_H, Component.literal("−"),
                btn -> stepDouble(field, setter, -step)));
        widgetAdder.accept(field);
        widgetAdder.accept(flatButton(x + LABEL_W + 80, y, 12, FIELD_H, Component.literal("+"),
                btn -> stepDouble(field, setter, +step)));

        doubleFields.add(new DoubleFieldEntry(field, setter, step));
    }

    public void stepDouble(EditBox field, DoubleConsumer setter, double delta) {
        double cur;
        try { cur = Double.parseDouble(field.getValue()); }
        catch (NumberFormatException e) { cur = 0; }
        double next = Math.round((cur + delta) * 1000) / 1000.0; // avoid 0.45000000000000007
        field.setValue(formatDouble(next));
        setter.accept(next);
    }

    // =========================================================================
    // Vector3 fields (compact, no –/+ buttons)
    // =========================================================================

    public void addVec3DoubleField(int x, int y, double valX, double valY, double valZ,
                                   DoubleConsumer setX, DoubleConsumer setY, DoubleConsumer setZ) {
        int fieldStart = x + LABEL_W;
        int spacing = VEC_EDIT_W + 4;
        addSmallDoubleField(fieldStart, y, formatDouble(valX), setX);
        addSmallDoubleField(fieldStart + spacing, y, formatDouble(valY), setY);
        addSmallDoubleField(fieldStart + spacing * 2, y, formatDouble(valZ), setZ);
    }

    public void addVec3IntField(int x, int y, int valX, int valY, int valZ,
                                IntConsumer setX, IntConsumer setY, IntConsumer setZ) {
        int fieldStart = x + LABEL_W;
        int spacing = VEC_EDIT_W + 4;
        addSmallIntField(fieldStart, y, String.valueOf(valX), setX);
        addSmallIntField(fieldStart + spacing, y, String.valueOf(valY), setY);
        addSmallIntField(fieldStart + spacing * 2, y, String.valueOf(valZ), setZ);
    }

    private void addSmallDoubleField(int x, int y, String value, DoubleConsumer setter) {
        EditBox field = field(x, y, VEC_EDIT_W);
        field.setValue(value);
        field.setFilter(s -> s.matches("-?\\d*\\.?\\d*"));
        field.setResponder(s -> {
            try { setter.accept(Double.parseDouble(s)); }
            catch (NumberFormatException ignored) {}
        });
        field.setTooltip(Tooltip.create(Component.literal("Scroll to adjust")));
        widgetAdder.accept(field);
        doubleFields.add(new DoubleFieldEntry(field, setter, 0.5));
    }

    private void addSmallIntField(int x, int y, String value, IntConsumer setter) {
        EditBox field = field(x, y, VEC_EDIT_W);
        field.setValue(value);
        field.setFilter(s -> s.matches("-?\\d*"));
        field.setResponder(s -> {
            try { setter.accept(Integer.parseInt(s)); }
            catch (NumberFormatException ignored) {}
        });
        field.setTooltip(Tooltip.create(Component.literal("Scroll to adjust")));
        widgetAdder.accept(field);
        intFields.add(new IntFieldEntry(field, setter));
    }

    // =========================================================================
    // Set-to-player button
    // =========================================================================

    public void addSetToPlayerButton(int x, int y, Runnable action) {
        int fieldStart = x + LABEL_W;
        int spacing = VEC_EDIT_W + 4;
        int btnX = fieldStart + spacing * 3 + 2;
        widgetAdder.accept(flatBuilder(Component.literal("\u2316"), b -> action.run())
                .bounds(btnX, y, FIELD_H, FIELD_H)
                .tooltip(Tooltip.create(Component.literal("Set to player position")))
                .build());
    }

    // =========================================================================
    // Checkbox (plain text, no widget background)
    // =========================================================================

    public void addCheckbox(int x, int y, String label, boolean value, Runnable toggle) {
        // A kit tick box; its square is centred on the 11 px row the old text box used.
        KitCheckbox box = new KitCheckbox(KitTheme::get, x, y - 1, Component.literal(label), value, v -> toggle.run());
        widgetAdder.accept(box);
        checkboxes.add(new CheckboxEntry(x, y, box.getWidth(), box.getHeight(), label, value, toggle));
    }

    // =========================================================================
    // Input handling (delegate from Screen)
    // =========================================================================

    /** Tick boxes are widgets now and take their own clicks; kept so callers need no change. */
    public boolean handleCheckboxClick(double mouseX, double mouseY) {
        return false;
    }

    /** Returns true if a field was scrolled. Call before super in mouseScrolled. */
    public boolean handleScroll(double mouseX, double mouseY, double scrollY) {
        int delta = scrollY > 0 ? 1 : -1;
        for (IntFieldEntry entry : intFields) {
            EditBox field = entry.field();
            if (mouseX >= field.getX() && mouseX <= field.getX() + field.getWidth()
                    && mouseY >= field.getY() && mouseY <= field.getY() + field.getHeight()) {
                stepInt(field, entry.setter(), delta);
                return true;
            }
        }
        for (DoubleFieldEntry entry : doubleFields) {
            EditBox field = entry.field();
            if (mouseX >= field.getX() && mouseX <= field.getX() + field.getWidth()
                    && mouseY >= field.getY() && mouseY <= field.getY() + field.getHeight()) {
                stepDouble(field, entry.setter(), scrollY > 0 ? entry.step() : -entry.step());
                return true;
            }
        }
        return false;
    }

    // =========================================================================
    // Rendering
    // =========================================================================

    /** Tick boxes draw themselves as widgets; kept so callers need no change. */
    public void renderCheckboxes(GuiGraphics graphics, int mouseX, int mouseY) {
    }

    /** Renders X/Y/Z sub-labels above a vector3 field row. */
    public void renderVec3Labels(GuiGraphics graphics, int sx, int y) {
        int fieldStart = sx + LABEL_W;
        int spacing = VEC_EDIT_W + 4;
        int labelY = y - 9;
        int color = KitUi.muted();
        graphics.drawString(font, "X", fieldStart + VEC_EDIT_W / 2 - 2, labelY, color, false);
        graphics.drawString(font, "Y", fieldStart + spacing + VEC_EDIT_W / 2 - 2, labelY, color, false);
        graphics.drawString(font, "Z", fieldStart + spacing * 2 + VEC_EDIT_W / 2 - 2, labelY, color, false);
    }

    // =========================================================================
    // Utilities
    // =========================================================================

    public static String formatDouble(double v) {
        return v == Math.floor(v) ? String.valueOf((int) v) : String.valueOf(v);
    }
}

