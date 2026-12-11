package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.hud.MenuSkin;
import io.wispforest.owo.ui.base.BaseComponent;
import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.Components;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.container.Containers;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.CursorStyle;
import io.wispforest.owo.ui.core.HorizontalAlignment;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import io.wispforest.owo.ui.core.Sizing;
import io.wispforest.owo.ui.core.Surface;
import io.wispforest.owo.ui.core.VerticalAlignment;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.shape.EquationPresets;
import io.github.watdafawx.shapewright.shape.EquationPresets.Preset;
import io.github.watdafawx.shapewright.shape.EquationPresets.Slider;
import io.github.watdafawx.shapewright.shape.Expr;
import io.github.watdafawx.shapewright.shape.ShapeGenerator;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

import static io.github.watdafawx.shapewright.screen.Ui.w;

/**
 * Visual "Equation Studio" sub-screen for {@link ShapeType#EQUATION}:
 * visual preset gallery (2D curves and 3D surfaces), interactive 3D preview, Desmos-style tweak sliders,
 * clickable math token chips, and live syntax validation. Returns {@link ShapeParams} back to the
 * Shape Generator without baking to a schematic.
 */
public class EquationStudioScreen extends BaseOwoScreen<FlowLayout> {

    private enum Filter { ALL, CURVES_2D, SURFACES_3D }

    private static final int GAP = 6;
    private static final int CONTROL_H = 16;
    private static final int CARD_H = 60;
    private static final int THUMB_H = 38;
    private static final int TOOLTIP_W = 220;

    private static final String[] MODE_KEYS = {"curve", "below", "above", "surface", "solid", "volume"};
    private static final String[] MATH_CHIPS = {
            "x", "y", "z", "^2", "sqrt(", "sin(", "cos(", "|x|", "floor(", "exp(", "pi"
    };

    /** Cached rasterized preset thumbnails (keyed by preset id + width) so gallery scrolling is instant. */
    private static final Map<String, int[]> CARD_THUMB_CACHE = new HashMap<>();

    private final Screen parent;
    private final Consumer<ShapeParams> onApply;
    private ShapeParams working;
    private final ShapePreview preview = new ShapePreview();

    private Filter filter = Filter.ALL;
    private @Nullable Preset activePreset;
    private double valA = 1, valB = 1;
    private boolean updatingBox;

    private @Nullable TextBoxComponent formulaBox;
    private @Nullable LabelComponent errorLabel;
    private @Nullable KeepScroll galleryScroll;
    private double savedGalleryScroll;

    public EquationStudioScreen(Screen parent, ShapeParams initial, Consumer<ShapeParams> onApply) {
        this.parent = parent;
        this.onApply = onApply;
        this.working = initial.type() == ShapeType.EQUATION ? initial : ShapeParams.defaults(ShapeType.EQUATION);
        this.preview.gizmo = false;
        this.activePreset = EquationPresets.match(this.working).orElse(null);
        if (this.activePreset != null) {
            this.valA = this.activePreset.defaultA();
            this.valB = this.activePreset.defaultB();
            if (this.activePreset.isSurface()) this.filter = Filter.SURFACES_3D;
        }
    }

    @Override
    protected @NotNull OwoUIAdapter<FlowLayout> createAdapter() {
        return OwoUIAdapter.create(this, Containers::verticalFlow);
    }

    @Override
    protected void build(FlowLayout root) {
        BlockColorCache.ensureReady();
        root.surface(Ui.backdrop());
        root.padding(Insets.of(8));
        root.gap(GAP);

        int innerW = Math.max(320, width - 16);
        int galleryW = Math.max(168, Math.min(238, innerW * 35 / 100));
        int rightW = Math.max(160, innerW - galleryW - GAP);

        root.child(buildHeader());

        FlowLayout body = Containers.horizontalFlow(Sizing.fill(100), Sizing.expand());
        body.gap(GAP);
        body.child(buildGallery(galleryW));
        body.child(buildRightColumn(rightW));
        root.child(body);
    }

    private void rebuildUi() {
        if (galleryScroll != null) savedGalleryScroll = galleryScroll.offset();
        if (uiAdapter == null) return;
        uiAdapter.rootComponent.clearChildren();
        build(uiAdapter.rootComponent);
        if (galleryScroll != null) galleryScroll.restore(savedGalleryScroll);
    }

    // =========================================================================
    // Header
    // =========================================================================

    private FlowLayout buildHeader() {
        FlowLayout top = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(20));
        top.gap(4).verticalAlignment(VerticalAlignment.CENTER);

        Component titleText = Component.translatable("shapewright.equation.studio.title").withStyle(s -> s.withBold(true));
        top.child(Ui.label(titleText, 0xFFFFFF).margins(Insets.right(4)));

        String sub = activePreset != null ? I18n.get(activePreset.nameKey()) : I18n.get("shapewright.equation.custom");
        String applyText = I18n.get("shapewright.equation.studio.apply");
        int cancelW = Math.max(48, font.width(I18n.get("gui.cancel")) + 12);
        int applyW = Math.max(54, font.width(applyText) + 16);
        int subMax = Math.max(40, width - 24 - font.width(titleText) - cancelW - applyW - 24);
        top.child(Ui.label(Component.literal(fit(sub, subMax)), Ui.ACCENT));
        top.child(Ui.hspace());

        ButtonComponent cancel = Ui.flatBtn(Component.translatable("gui.cancel"), b -> onClose());
        w(cancel).sizing(Sizing.fixed(cancelW), Sizing.fixed(18));
        top.child(w(cancel));

        ButtonComponent apply = Ui.primaryBtn(Component.literal(applyText), b -> {
            onApply.accept(working);
            onClose();
        });
        w(apply).sizing(Sizing.fixed(applyW), Sizing.fixed(18));
        top.child(w(apply));

        return top;
    }

    private io.wispforest.owo.ui.core.Component filterTab(Filter target, String key) {
        String text = I18n.get(key);
        ButtonComponent btn = Ui.pillTab(Component.literal(text), filter == target, b -> {
            if (filter != target) {
                filter = target;
                savedGalleryScroll = 0;
                rebuildUi();
            }
        });
        return w(btn).sizing(Sizing.fixed(font.width(text) + 10), Sizing.fixed(14));
    }

    // =========================================================================
    // Left column: visual preset gallery
    // =========================================================================

    private FlowLayout buildGallery(int galleryW) {
        FlowLayout panel = Ui.panel(Containers.verticalFlow(Sizing.fixed(galleryW), Sizing.fill(100)));
        panel.gap(4);

        FlowLayout head = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(14));
        head.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        head.child(Ui.label(Component.translatable("shapewright.equation.studio.gallery").withStyle(s -> s.withBold(true)), Ui.SECTION));
        head.child(Ui.hspace());
        head.child(filterTab(Filter.ALL, "shapewright.equation.studio.filter.all"));
        head.child(filterTab(Filter.CURVES_2D, "shapewright.equation.studio.filter.2d"));
        head.child(filterTab(Filter.SURFACES_3D, "shapewright.equation.studio.filter.3d"));
        panel.child(head);

        List<Preset> shown = filteredPresets();
        int innerW = galleryW - 18; // panel padding (10) + scrollbar room (8)
        int cols = innerW >= 146 ? 2 : 1;
        int cardW = (innerW - (cols - 1) * 4) / cols;

        FlowLayout grid = Containers.verticalFlow(Sizing.fixed(innerW), Sizing.content());
        grid.gap(4);

        for (int i = 0; i < shown.size(); i += cols) {
            FlowLayout row = Containers.horizontalFlow(Sizing.fixed(innerW), Sizing.fixed(CARD_H));
            row.gap(4);
            for (int c = 0; c < cols && i + c < shown.size(); c++) {
                row.child(presetCard(shown.get(i + c), cardW));
            }
            grid.child(row);
        }

        galleryScroll = new KeepScroll(Sizing.fill(100), Sizing.expand(), grid);
        galleryScroll.wheelPixels(40);
        galleryScroll.restore(savedGalleryScroll);
        panel.child(galleryScroll);
        return panel;
    }

    private List<Preset> filteredPresets() {
        List<Preset> out = new ArrayList<>();
        for (Preset p : EquationPresets.ALL) {
            if (filter == Filter.CURVES_2D && p.isSurface()) continue;
            if (filter == Filter.SURFACES_3D && !p.isSurface()) continue;
            out.add(p);
        }
        return out;
    }

    private FlowLayout presetCard(Preset preset, int cardW) {
        boolean selected = activePreset == preset;
        FlowLayout card = Containers.verticalFlow(Sizing.fixed(cardW), Sizing.fixed(CARD_H));
        card.gap(2).padding(Insets.of(3));
        Surface normal = selected
                ? Surface.flat(Ui.AMBER_SURFACE).and(Surface.outline(Ui.AMBER_BORDER))
                : Surface.flat(Ui.BG_CARD).and(Surface.outline(Ui.BORDER));
        Surface hover = selected
                ? Surface.flat(0x48FFFF55).and(Surface.outline(Ui.AMBER_BORDER))
                : Surface.flat(Ui.BG_BTN_HOVER).and(Surface.outline(Ui.BORDER_HOVER));
        card.surface(normal);
        card.cursorStyle(CursorStyle.HAND);
        card.mouseEnter().subscribe(() -> card.surface(hover));
        card.mouseLeave().subscribe(() -> card.surface(normal));
        card.mouseDown().subscribe((mx, my, button) -> {
            if (button != 0) return false;
            selectPreset(preset);
            return true;
        });

        card.child(new PresetThumb(preset, cardW - 6, THUMB_H));

        String rawName = I18n.get(preset.nameKey()).replace(" (2D)", "").replace(" (3D)", "");
        FlowLayout footer = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(11));
        footer.verticalAlignment(VerticalAlignment.CENTER);
        footer.child(Ui.label(Component.literal(fit(rawName, cardW - 24)), selected ? 0xFFFFFF : Ui.TEXT));
        footer.child(Ui.hspace());
        footer.child(Ui.label(Component.literal(preset.isSurface() ? "3D" : "2D"),
                preset.isSurface() ? 0x8AC4EA : 0xE8A33D));
        card.child(footer);

        card.tooltip(wrapped(I18n.get(preset.nameKey()) + "\n" + preset.formula()));
        return card;
    }

    private void selectPreset(Preset preset) {
        activePreset = preset;
        valA = preset.defaultA();
        valB = preset.defaultB();
        working = preset.applyTo(working, valA, valB);
        preview.layer = -1;
        rebuildUi();
    }

    // =========================================================================
    // Right column: 3D preview + control deck
    // =========================================================================

    private FlowLayout buildRightColumn(int rightW) {
        FlowLayout col = Containers.verticalFlow(Sizing.expand(), Sizing.fill(100));
        col.gap(GAP);

        // Live 3D preview card
        FlowLayout previewCard = Ui.panel(Containers.verticalFlow(Sizing.fill(100), Sizing.expand()));
        previewCard.gap(3);
        previewCard.child(new StudioPreview().sizing(Sizing.fill(100), Sizing.expand()));

        FlowLayout viewRow = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(14));
        viewRow.gap(3).verticalAlignment(VerticalAlignment.CENTER);
        if (rightW >= 240) {
            viewRow.child(Ui.label(Component.translatable("shapewright.screen.drag_to_rotate"), Ui.MUTED));
        }
        viewRow.child(Ui.hspace());
        for (ShapePreview.View v : new ShapePreview.View[]{ShapePreview.View.THREE_D, ShapePreview.View.TOP, ShapePreview.View.SIDE}) {
            String lbl = I18n.get("shapewright.screen.view." + v.name().toLowerCase(java.util.Locale.ROOT));
            ButtonComponent tab = Ui.pillTab(Component.literal(lbl), preview.view == v, b -> {
                preview.view = v;
                rebuildUi();
            });
            viewRow.child(w(tab).sizing(Sizing.fixed(font.width(lbl) + 10), Sizing.fixed(14)));
        }
        previewCard.child(viewRow);
        col.child(previewCard);

        // Control deck card
        col.child(buildControlDeck(rightW));
        return col;
    }

    private FlowLayout buildControlDeck(int rightW) {
        FlowLayout deck = Ui.panel(Containers.verticalFlow(Sizing.fill(100), Sizing.content()));
        deck.gap(3);
        int innerW = Math.max(140, rightW - 12);

        // 1. Mode pills + quick Size / Scale steppers
        FlowLayout modeRow = Containers.ltrTextFlow(Sizing.fill(100), Sizing.content());
        modeRow.gap(3);
        int curMode = working.getInt("eq_mode");
        for (int i = 0; i < MODE_KEYS.length; i++) {
            int modeIdx = i;
            String lbl = I18n.get("shapewright.shape.param.eq_mode." + MODE_KEYS[i]);
            ButtonComponent pill = Ui.pillTab(Component.literal(lbl), curMode == modeIdx, b -> {
                working = working.with("eq_mode", modeIdx);
                activePreset = EquationPresets.match(working).orElse(null);
                rebuildUi();
            });
            modeRow.child(w(pill).sizing(Sizing.fixed(font.width(lbl) + 9), Sizing.fixed(14)));
        }
        modeRow.child(miniStepper(I18n.get("shapewright.equation.studio.size"), working.size(), 1, true, 2, 64,
                v -> working = working.withSize((int) v).with("length", (int) v)));
        modeRow.child(miniStepper(I18n.get("shapewright.equation.studio.scale"), working.get("eq_scale"), 0.5, false, 0.2, 32,
                v -> working = working.with("eq_scale", v)));
        deck.child(modeRow);

        // 2. Desmos-style tweak sliders (when a preset is active)
        if (activePreset != null && (activePreset.paramA() != null || activePreset.paramB() != null)) {
            FlowLayout sliders = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(16));
            sliders.gap(6).verticalAlignment(VerticalAlignment.CENTER);
            int count = (activePreset.paramA() != null ? 1 : 0) + (activePreset.paramB() != null ? 1 : 0);
            int eachW = (innerW - (count - 1) * 6) / count;
            if (activePreset.paramA() != null) {
                sliders.child(new ParamSlider(activePreset.paramA(), valA, eachW, v -> {
                    valA = v;
                    applySliderValues();
                }));
            }
            if (activePreset.paramB() != null) {
                sliders.child(new ParamSlider(activePreset.paramB(), valB, eachW, v -> {
                    valB = v;
                    applySliderValues();
                }));
            }
            deck.child(sliders);
        }

        // 3. Formula header + full-width input box (inset by 4px so all borders stay crisp inside panel)
        FlowLayout formulaHead = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(13));
        formulaHead.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        String formulaTitle = I18n.get("shapewright.shape.param.equation");
        formulaHead.child(Ui.label(Component.literal(formulaTitle), Ui.SECTION));
        errorLabel = Ui.label(Component.empty(), 0xFF7A7A);
        formulaHead.child(errorLabel);
        formulaHead.child(Ui.hspace());
        FlowLayout helpBadge = Containers.horizontalFlow(Sizing.fixed(13), Sizing.fixed(13));
        helpBadge.horizontalAlignment(HorizontalAlignment.CENTER).verticalAlignment(VerticalAlignment.CENTER);
        helpBadge.surface(Ui.face(MenuSkin.State.NORMAL));
        helpBadge.child(Ui.label(Component.literal("?"), Ui.ACCENT));
        helpBadge.tooltip(wrapped(I18n.get("shapewright.equation.help.description")));
        formulaHead.child(helpBadge);
        deck.child(formulaHead);

        formulaBox = Components.textBox(Sizing.fixed(innerW - 2));
        w(formulaBox).verticalSizing(Sizing.fixed(CONTROL_H - 2));
        formulaBox.setMaxLength(120);
        updatingBox = true;
        formulaBox.text(working.text());
        updatingBox = false;
        validateFormula(working.text(), innerW - font.width(formulaTitle) - 26);
        int errMaxW = Math.max(40, innerW - font.width(formulaTitle) - 26);
        formulaBox.onChanged().subscribe(text -> {
            if (updatingBox) return;
            working = working.withSchematic(text);
            activePreset = EquationPresets.match(working).orElse(null);
            validateFormula(text, errMaxW);
        });
        deck.child(w(formulaBox));

        // 4. Clickable math chips
        FlowLayout chips = Containers.ltrTextFlow(Sizing.fill(100), Sizing.content());
        chips.gap(2);
        for (String token : MATH_CHIPS) {
            ButtonComponent chip = Ui.flatBtn(Component.literal(token), b -> insertToken(token));
            w(chip).sizing(Sizing.fixed(Math.max(16, font.width(token) + 8)), Sizing.fixed(14));
            chips.child(w(chip));
        }
        String clearLbl = I18n.get("shapewright.equation.studio.clear");
        ButtonComponent clearBtn = Ui.flatBtn(Component.literal(clearLbl).withColor(0xE58A8A), b -> {
            if (formulaBox != null) {
                int clearMode = working.getInt("eq_mode");
                formulaBox.text(clearMode == 5 ? "" : clearMode >= 3 ? "z = " : "y = ");
                formulaBox.moveCursorToEnd(false);
            }
        });
        w(clearBtn).sizing(Sizing.fixed(font.width(clearLbl) + 8), Sizing.fixed(14));
        chips.child(w(clearBtn));
        deck.child(chips);

        return deck;
    }

    private void applySliderValues() {
        if (activePreset == null) return;
        String text = activePreset.formula(valA, valB);
        working = working.withSchematic(text);
        if (formulaBox != null) {
            updatingBox = true;
            formulaBox.text(text);
            updatingBox = false;
            validateFormula(text, 120);
        }
    }

    private void insertToken(String token) {
        if (formulaBox == null) return;
        formulaBox.insertText(token);
        if (uiAdapter != null && uiAdapter.rootComponent.focusHandler() != null) {
            uiAdapter.rootComponent.focusHandler().focus(w(formulaBox), io.wispforest.owo.ui.core.Component.FocusSource.MOUSE_CLICK);
        }
    }

    private void validateFormula(String text, int maxW) {
        if (formulaBox == null || errorLabel == null) return;
        try {
            Expr.parse(text, working.getInt("eq_mode") >= 3 && working.getInt("eq_mode") != 5);
            formulaBox.setTextColor(0xE0E0E0);
            errorLabel.text(Component.empty());
            errorLabel.tooltip(List.<ClientTooltipComponent>of());
        } catch (Expr.ParseException e) {
            formulaBox.setTextColor(0xFF7A7A);
            String msg = e.getMessage() != null ? e.getMessage() : "invalid";
            errorLabel.text(Component.literal(fit(msg, Math.max(24, maxW))));
            errorLabel.tooltip(wrapped(I18n.get("shapewright.equation.error", msg)));
        }
    }

    private FlowLayout miniStepper(String label, double value, double step, boolean integer, double min, double max, DoubleConsumer set) {
        FlowLayout row = Containers.horizontalFlow(Sizing.content(), Sizing.fixed(15));
        row.gap(2).verticalAlignment(VerticalAlignment.CENTER).margins(Insets.left(4));
        row.child(Ui.label(Component.literal(label), Ui.MUTED));
        LabelComponent valLabel = Ui.label(Component.literal(EquationPresets.formatNum(value)), Ui.TEXT);
        double[] cur = {value};
        Runnable apply = () -> {
            cur[0] = Math.max(min, Math.min(max, Math.round(cur[0] * 100.0) / 100.0));
            if (integer) cur[0] = Math.rint(cur[0]);
            valLabel.text(Component.literal(EquationPresets.formatNum(cur[0])));
            set.accept(cur[0]);
        };
        ButtonComponent minus = Ui.flatBtn(Component.literal("−"), b -> {
            cur[0] -= step * (Screen.hasShiftDown() ? 5 : 1);
            apply.run();
        });
        ButtonComponent plus = Ui.flatBtn(Component.literal("+"), b -> {
            cur[0] += step * (Screen.hasShiftDown() ? 5 : 1);
            apply.run();
        });
        row.child(w(minus).sizing(Sizing.fixed(13), Sizing.fixed(15)));
        row.child(valLabel.margins(Insets.horizontal(2)));
        row.child(w(plus).sizing(Sizing.fixed(13), Sizing.fixed(15)));
        row.mouseScroll().subscribe((mx, my, amount) -> {
            double mult = (Screen.hasShiftDown() || Screen.hasAltDown()) ? 5 : 1;
            cur[0] += (amount > 0 ? step : -step) * mult;
            apply.run();
            return true;
        });
        return row;
    }

    // =========================================================================
    // Custom components: PresetThumb, StudioPreview, ParamSlider
    // =========================================================================

    /** Cached miniature visual preview of an equation preset (top-down for 2D, isometric height-shaded for 3D). */
    private static final class PresetThumb extends BaseComponent {
        private final Preset preset;
        private final int thumbW, thumbH;
        private int @Nullable [] pixels;

        PresetThumb(Preset preset, int thumbW, int thumbH) {
            this.preset = preset;
            this.thumbW = thumbW;
            this.thumbH = thumbH;
            sizing(Sizing.fixed(thumbW), Sizing.fixed(thumbH));
        }

        private int[] ensurePixels() {
            if (pixels != null) return pixels;
            String key = preset.id() + ":" + thumbW + "x" + thumbH;
            pixels = CARD_THUMB_CACHE.computeIfAbsent(key, k -> rasterize(preset, thumbW, thumbH));
            return pixels;
        }

        private static int[] rasterize(Preset preset, int w, int h) {
            int[] out = new int[w * h];
            ShapeParams p = preset.applyTo(ShapeParams.defaults(ShapeType.EQUATION));
            List<Cell> cells = ShapeGenerator.generate(p, 50_000);
            if (cells.isEmpty()) return out;

            if (!preset.isSurface()) {
                int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
                int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
                for (Cell c : cells) {
                    minX = Math.min(minX, c.x()); maxX = Math.max(maxX, c.x());
                    minZ = Math.min(minZ, c.z()); maxZ = Math.max(maxZ, c.z());
                }
                double spanX = Math.max(1, maxX - minX + 1);
                double spanZ = Math.max(1, maxZ - minZ + 1);
                double scale = Math.min((w - 6) / spanX, (h - 6) / spanZ);
                double ox = (w - spanX * scale) / 2.0;
                double oz = (h - spanZ * scale) / 2.0;
                int dot = Math.max(1, (int) Math.ceil(scale));
                for (Cell c : cells) {
                    int px = (int) Math.floor(ox + (c.x() - minX) * scale);
                    int py = h - 1 - (int) Math.floor(oz + (c.z() - minZ) * scale);
                    for (int dy = 0; dy < dot; dy++) {
                        for (int dx = 0; dx < dot; dx++) {
                            int ix = px + dx, iy = py - dy;
                            if (ix >= 0 && ix < w && iy >= 0 && iy < h) out[iy * w + ix] = 0xFFE8A33D;
                        }
                    }
                }
                return out;
            }

            // 3D surface/solid: isometric projection with height-based color ramp (cool slate -> warm gold)
            double minIsoX = Double.POSITIVE_INFINITY, maxIsoX = Double.NEGATIVE_INFINITY;
            double minIsoY = Double.POSITIVE_INFINITY, maxIsoY = Double.NEGATIVE_INFINITY;
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
            for (Cell c : cells) {
                double ix = c.x() - c.z();
                double iy = (c.x() + c.z()) * 0.45 - c.y() * 0.85;
                minIsoX = Math.min(minIsoX, ix); maxIsoX = Math.max(maxIsoX, ix);
                minIsoY = Math.min(minIsoY, iy); maxIsoY = Math.max(maxIsoY, iy);
                minY = Math.min(minY, c.y()); maxY = Math.max(maxY, c.y());
            }
            double spanX = Math.max(1, maxIsoX - minIsoX);
            double spanY = Math.max(1, maxIsoY - minIsoY);
            double scale = Math.min((w - 6) / spanX, (h - 6) / spanY);
            double ox = (w - spanX * scale) / 2.0;
            double oy = (h - spanY * scale) / 2.0;
            double[] zbuf = new double[w * h];
            java.util.Arrays.fill(zbuf, Double.NEGATIVE_INFINITY);
            int dot = Math.max(1, (int) Math.ceil(scale * 1.1));
            for (Cell c : cells) {
                double ix = c.x() - c.z();
                double iy = (c.x() + c.z()) * 0.45 - c.y() * 0.85;
                double depth = c.x() + c.z() + c.y() * 0.25;
                int px = (int) Math.floor(ox + (ix - minIsoX) * scale);
                int py = (int) Math.floor(oy + (iy - minIsoY) * scale);
                float t = maxY == minY ? 0.6f : (float) (c.y() - minY) / (maxY - minY);
                int r = (int) (72 + t * 176);
                int g = (int) (118 + t * 82);
                int b = (int) (164 - t * 96);
                int color = 0xFF000000 | (r << 16) | (g << 8) | b;
                for (int dy = 0; dy < dot; dy++) {
                    for (int dx = 0; dx < dot; dx++) {
                        int ux = px + dx, uy = py + dy;
                        if (ux >= 0 && ux < w && uy >= 0 && uy < h) {
                            int idx = uy * w + ux;
                            if (depth >= zbuf[idx]) {
                                zbuf[idx] = depth;
                                out[idx] = color;
                            }
                        }
                    }
                }
            }
            return out;
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            ctx.fill(x, y, x + thumbW, y + thumbH, 0xFF10131A);
            int[] px = ensurePixels();
            // Draw merged horizontal spans so rendering stays cheap
            for (int row = 0; row < thumbH; row++) {
                int base = row * thumbW;
                int col = 0;
                while (col < thumbW) {
                    int c = px[base + col];
                    if (c == 0) { col++; continue; }
                    int start = col;
                    while (col < thumbW && px[base + col] == c) col++;
                    ctx.fill(x + start, y + row, x + col, y + row + 1, c);
                }
            }
        }
    }

    /** Interactive 3D/slice preview using {@link ShapePreview}. */
    private final class StudioPreview extends BaseComponent {
        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            ctx.fill(x, y, x + width, y + height, 0xFF10131A);
            preview.render(ctx, font, x, y, width, height, working);
            String size = preview.sizeText(working);
            if (!size.isEmpty()) {
                int lineY = y + 4;
                for (String line : size.split("\n")) {
                    ctx.drawString(font, line, x + 5, lineY, Ui.TEXT, true);
                    lineY += 10;
                }
            }
        }

        @Override
        public boolean canFocus(FocusSource source) {
            return source == FocusSource.MOUSE_CLICK;
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            super.onMouseDown(mouseX, mouseY, button);
            return button == 0 && preview.view == ShapePreview.View.THREE_D;
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            if (button != 0 || preview.view != ShapePreview.View.THREE_D) return false;
            preview.drag(deltaX, deltaY);
            return true;
        }

        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            preview.scroll(working, amount);
            return true;
        }
    }

    /** Sleek Desmos-style horizontal slider for preset parameters {@code a} and {@code b}. */
    private final class ParamSlider extends BaseComponent {
        private final Slider spec;
        private double value;
        private final DoubleConsumer onChange;
        private boolean dragging;

        ParamSlider(Slider spec, double initial, int width, DoubleConsumer onChange) {
            this.spec = spec;
            this.value = initial;
            this.onChange = onChange;
            sizing(Sizing.fixed(width), Sizing.fixed(16));
            cursorStyle(CursorStyle.HAND);
        }

        private void setFromLocalX(double localX) {
            double t = Math.max(0, Math.min(1, localX / Math.max(1, width)));
            double raw = spec.min() + t * (spec.max() - spec.min());
            double snapped = Math.round(raw / spec.step()) * spec.step();
            snapped = Math.max(spec.min(), Math.min(spec.max(), Math.round(snapped * 1000.0) / 1000.0));
            if (Math.abs(snapped - value) > 1e-9) {
                value = snapped;
                onChange.accept(value);
            }
        }

        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            boolean hover = isInBoundingBox(mouseX, mouseY) || dragging;
            MenuSkin.button(ctx, x, y, width, height, MenuSkin.State.DISABLED);
            double frac = (value - spec.min()) / Math.max(1e-9, spec.max() - spec.min());
            int fillW = (int) Math.round(Math.max(0, Math.min(1, frac)) * (width - 2));
            if (fillW > 0) ctx.fill(x + 1, y + 1, x + 1 + fillW, y + height - 1, 0x50FFFF55);
            if (hover) ctx.renderOutline(x, y, width, height, Ui.BORDER_HOVER);
            // Handle bar
            int hx = x + 1 + Math.max(0, Math.min(width - 4, fillW - 1));
            ctx.fill(hx, y + 2, hx + 2, y + height - 2, Ui.ACCENT);

            String name = I18n.get(spec.labelKey());
            String num = EquationPresets.formatNum(value);
            ctx.drawString(font, fit(name, width - font.width(num) - 10), x + 5, y + 4, Ui.TEXT, false);
            ctx.drawString(font, num, x + width - font.width(num) - 5, y + 4, Ui.ACCENT, false);
        }

        @Override
        public boolean canFocus(FocusSource source) {
            return source == FocusSource.MOUSE_CLICK;
        }

        @Override
        public boolean onMouseDown(double mouseX, double mouseY, int button) {
            super.onMouseDown(mouseX, mouseY, button);
            if (button != 0) return false;
            dragging = true;
            setFromLocalX(mouseX);
            return true;
        }

        @Override
        public boolean onMouseDrag(double mouseX, double mouseY, double deltaX, double deltaY, int button) {
            if (!dragging) return false;
            setFromLocalX(mouseX);
            return true;
        }

        @Override
        public boolean onMouseUp(double mouseX, double mouseY, int button) {
            dragging = false;
            return true;
        }

        @Override
        public boolean onMouseScroll(double mouseX, double mouseY, double amount) {
            double next = value + (amount > 0 ? spec.step() : -spec.step());
            next = Math.max(spec.min(), Math.min(spec.max(), Math.round(next * 1000.0) / 1000.0));
            if (Math.abs(next - value) > 1e-9) {
                value = next;
                onChange.accept(value);
            }
            return true;
        }
    }

    // =========================================================================
    // Helpers & lifecycle
    // =========================================================================

    private String fit(String text, int maxW) {
        if (maxW <= 4) return "";
        if (font.width(text) <= maxW) return text;
        String dots = "…";
        int cut = text.length();
        while (cut > 0 && font.width(text.substring(0, cut) + dots) > maxW) cut--;
        return text.substring(0, cut) + dots;
    }

    private List<ClientTooltipComponent> wrapped(String text) {
        List<ClientTooltipComponent> lines = new ArrayList<>();
        for (String para : text.split("\n")) {
            for (FormattedCharSequence line : font.split(Component.literal(para), TOOLTIP_W)) {
                lines.add(ClientTooltipComponent.create(line));
            }
        }
        return lines;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }
}
