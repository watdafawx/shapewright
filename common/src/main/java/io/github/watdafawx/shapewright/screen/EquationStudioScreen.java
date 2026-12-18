package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.KitDisplayMenu;
import io.github.watdafawx.shapewright.client.kit.KitPopovers;
import io.github.watdafawx.shapewright.client.kit.KitScaleBinding;
import io.github.watdafawx.shapewright.client.kit.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.foxui.KitTrackSlider;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.wispforest.owo.ui.base.BaseComponent;
import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.container.Containers;
import io.wispforest.owo.ui.container.FlowLayout;
import io.wispforest.owo.ui.core.Insets;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.OwoUIDrawContext;
import io.wispforest.owo.ui.core.Sizing;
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
public class EquationStudioScreen extends BaseOwoScreen<FlowLayout> implements KitScaled {

    /** Auto keeps two columns of presets and the whole control deck under a useful preview. */
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen("equation-studio", 620, 340);

    private enum Filter { ALL, CURVES_2D, SURFACES_3D }

    private static final int GAP = 6;
    /** The space between the window's edge and the screen's content (the panel's border is in it), and the display cog. */
    private static final int EDGE = 8, COG = 16;
    private static final int HEADER_H = 20;
    /** Height of the small tabs and buttons. */
    private static final int SMALL_H = 14;
    private static final int MIN_SLIDER_W = 140;
    /** Room at the right of a scrolling list for its scrollbar (7 wide). */
    private static final int SCROLLBAR_ROOM = 9;
    /** Below this screen height the control deck scrolls, so the preview keeps its half. */
    private static final int SHORT_H = 290;
    private static final int CONTROL_H = 16;
    private static final int CARD_H = 60;
    /** The least width of a preset's card that still shows its name; a narrower gallery has one card per row. */
    private static final int MIN_CARD_W = 96;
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

    private @Nullable WellParts.Field formulaBox;
    private @Nullable LabelComponent errorLabel;
    private @Nullable KeepScroll galleryScroll, deckScroll;
    private double savedGalleryScroll;
    private @Nullable KitDisplayMenu display;
    private int builtW, builtH, errorMaxW = 40;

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
    protected void init() {
        boolean reopened = uiAdapter != null;
        super.init();
        if (!reopened) return;
        // owo keeps the old components on a resize (or a new GUI scale), and their widths were worked out for the old size
        if (width != builtW || height != builtH) rebuildUi();
        else if (display != null) display.popover.attach(this);
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void build(FlowLayout root) {
        BlockColorCache.ensureReady();
        builtW = width;
        builtH = height;
        deckScroll = null;
        root.surface(WellParts.fullScreen());
        root.padding(Insets.of(EDGE));
        root.gap(GAP);

        int innerW = Math.max(320, width - 2 * EDGE);
        int galleryW = Math.max(176, Math.min(238, innerW * 35 / 100));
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
        double deckAt = deckScroll != null ? deckScroll.offset() : 0;
        uiAdapter.rootComponent.clearChildren();
        build(uiAdapter.rootComponent);
        if (galleryScroll != null) galleryScroll.restore(savedGalleryScroll);
        if (deckScroll != null) deckScroll.restore(deckAt);
    }

    // =========================================================================
    // Header
    // =========================================================================

    private FlowLayout buildHeader() {
        FlowLayout top = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(HEADER_H));
        top.gap(4).verticalAlignment(VerticalAlignment.CENTER);

        Component titleText = Component.translatable("shapewright.equation.studio.title").withStyle(s -> s.withBold(true));
        top.child(Ui.label(titleText).margins(Insets.right(4)));

        String sub = activePreset != null ? I18n.get(activePreset.nameKey()) : I18n.get("shapewright.equation.custom");
        String applyText = I18n.get("shapewright.equation.studio.apply");
        int cancelW = Math.max(48, font.width(I18n.get("gui.cancel")) + 12);
        int applyW = Math.max(54, font.width(applyText) + 16);
        // Title (and its margin), name, spacer, buttons and cog: five gaps
        int subMax = Math.max(40, width - 2 * EDGE - font.width(titleText) - 4 - cancelW - applyW - COG - 5 * 4);
        top.child(Ui.label(Component.literal(fit(sub, subMax)), KitUi.Role.ACCENT));
        top.child(Ui.hspace());

        ButtonComponent cancel = Ui.flatBtn(Component.translatable("gui.cancel"), b -> onClose());
        w(cancel).sizing(Sizing.fixed(cancelW), Sizing.fixed(COG));
        top.child(w(cancel));

        ButtonComponent apply = Ui.primaryBtn(Component.literal(applyText), b -> {
            onApply.accept(working);
            onClose();
        });
        w(apply).sizing(Sizing.fixed(applyW), Sizing.fixed(COG));
        top.child(w(apply));

        // Told where the layout will put it: after a scale change its menu reopens there before owo has laid it out
        KitPopovers.forget(this);
        display = KitUi.display(this, SCALE);
        top.child(w(display.trigger(width - EDGE - COG, EDGE + (HEADER_H - COG) / 2)).sizing(Sizing.fixed(COG), Sizing.fixed(COG)));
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
        return w(btn).sizing(Sizing.fixed(font.width(text) + 10), Sizing.fixed(SMALL_H));
    }

    // =========================================================================
    // Left column: visual preset gallery
    // =========================================================================

    private FlowLayout buildGallery(int galleryW) {
        FlowLayout panel = Ui.panel(Containers.verticalFlow(Sizing.fixed(galleryW), Sizing.fill(100)));
        panel.gap(4);

        FlowLayout head = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(14));
        head.gap(2).verticalAlignment(VerticalAlignment.CENTER);
        head.child(WellParts.heading(I18n.get("shapewright.equation.studio.gallery")));
        head.child(Ui.hspace());
        head.child(filterTab(Filter.ALL, "shapewright.equation.studio.filter.all"));
        head.child(filterTab(Filter.CURVES_2D, "shapewright.equation.studio.filter.2d"));
        head.child(filterTab(Filter.SURFACES_3D, "shapewright.equation.studio.filter.3d"));
        panel.child(head);

        List<Preset> shown = filteredPresets();
        int innerW = galleryW - 12 - SCROLLBAR_ROOM; // the panel's padding
        int cols = innerW >= MIN_CARD_W * 2 + 4 ? 2 : 1;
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
        WellParts.row(card, selected, () -> selectPreset(preset));

        card.child(new PresetThumb(preset, cardW - 6, THUMB_H));

        String rawName = I18n.get(preset.nameKey()).replace(" (2D)", "").replace(" (3D)", "");
        FlowLayout footer = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(11));
        footer.verticalAlignment(VerticalAlignment.CENTER);
        footer.child(WellParts.label(fit(rawName, cardW - 6), WellParts.onRow(selected, WellParts.TEXT)));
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

        // Live 3D preview card; on a short screen it keeps half the column and the deck under it scrolls
        boolean shortScreen = height < SHORT_H;
        int columnH = height - 2 * EDGE - HEADER_H - GAP;
        FlowLayout previewCard = Ui.panel(Containers.verticalFlow(Sizing.fill(100), shortScreen ? Sizing.fixed(columnH / 2) : Sizing.expand()));
        previewCard.gap(3);
        previewCard.child(new StudioPreview().sizing(Sizing.fill(100), Sizing.expand()));

        FlowLayout viewRow = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(SMALL_H));
        viewRow.gap(3).verticalAlignment(VerticalAlignment.CENTER);
        ShapePreview.View[] views = {ShapePreview.View.THREE_D, ShapePreview.View.TOP, ShapePreview.View.SIDE};
        int tabsW = 0;
        for (ShapePreview.View v : views) tabsW += font.width(viewName(v)) + 10 + 3;
        String dragHint = I18n.get("shapewright.screen.drag_to_rotate");
        if (font.width(dragHint) + 3 + tabsW <= rightW - 12) viewRow.child(WellParts.label(dragHint, WellParts.MUTED));
        viewRow.child(Ui.hspace());
        for (ShapePreview.View v : views) {
            String lbl = viewName(v);
            ButtonComponent tab = Ui.pillTab(Component.literal(lbl), preview.view == v, b -> {
                preview.view = v;
                rebuildUi();
            });
            viewRow.child(w(tab).sizing(Sizing.fixed(font.width(lbl) + 10), Sizing.fixed(SMALL_H)));
        }
        previewCard.child(viewRow);
        col.child(previewCard);

        // Control deck card
        if (shortScreen) {
            FlowLayout card = Ui.panel(Containers.verticalFlow(Sizing.fill(100), Sizing.expand()));
            int deckW = Math.max(140, rightW - 12 - SCROLLBAR_ROOM);
            deckScroll = new KeepScroll(Sizing.fill(100), Sizing.expand(),
                    buildControlDeck(Containers.verticalFlow(Sizing.fixed(deckW), Sizing.content()), deckW));
            card.child(deckScroll);
            col.child(card);
        } else {
            col.child(buildControlDeck(Ui.panel(Containers.verticalFlow(Sizing.fill(100), Sizing.content())), Math.max(140, rightW - 12)));
        }
        return col;
    }

    private static String viewName(ShapePreview.View view) {
        return I18n.get("shapewright.screen.view." + view.name().toLowerCase(java.util.Locale.ROOT));
    }

    /** Fills {@code deck} with the controls, {@code innerW} wide. */
    private FlowLayout buildControlDeck(FlowLayout deck, int innerW) {
        deck.gap(3);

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
            modeRow.child(w(pill).sizing(Sizing.fixed(font.width(lbl) + 9), Sizing.fixed(SMALL_H)).margins(Insets.bottom(2)));
        }
        modeRow.child(miniStepper(I18n.get("shapewright.equation.studio.size"), working.size(), 1, true, 2, 64,
                v -> working = working.withSize((int) v).with("length", (int) v)));
        modeRow.child(miniStepper(I18n.get("shapewright.equation.studio.scale"), working.get("eq_scale"), 0.5, false, 0.2, 32,
                v -> working = working.with("eq_scale", v)));
        deck.child(modeRow);

        // 2. Tweak sliders (when a preset is active)
        if (activePreset != null && (activePreset.paramA() != null || activePreset.paramB() != null)) {
            int count = (activePreset.paramA() != null ? 1 : 0) + (activePreset.paramB() != null ? 1 : 0);
            int eachW = (innerW - (count - 1) * 6) / count;
            // Side by side, or one under the other when that would leave no track to drag on
            boolean stacked = eachW < MIN_SLIDER_W;
            if (stacked) eachW = innerW;
            FlowLayout sliders = stacked ? Containers.verticalFlow(Sizing.fill(100), Sizing.content())
                    : Containers.horizontalFlow(Sizing.fill(100), Sizing.content());
            sliders.gap(stacked ? 2 : 6);
            if (activePreset.paramA() != null) {
                sliders.child(slider(activePreset.paramA(), valA, eachW, v -> {
                    valA = v;
                    applySliderValues();
                }));
            }
            if (activePreset.paramB() != null) {
                sliders.child(slider(activePreset.paramB(), valB, eachW, v -> {
                    valB = v;
                    applySliderValues();
                }));
            }
            deck.child(sliders);
        }

        // 3. Formula header + full-width input box (inset by 4px so all borders stay crisp inside panel)
        FlowLayout formulaHead = Containers.horizontalFlow(Sizing.fill(100), Sizing.fixed(SMALL_H));
        formulaHead.gap(4).verticalAlignment(VerticalAlignment.CENTER);
        String formulaTitle = I18n.get("shapewright.shape.param.equation");
        formulaHead.child(WellParts.heading(formulaTitle));
        errorLabel = Ui.label(Component.empty(), WellParts.RED);
        formulaHead.child(errorLabel);
        formulaHead.child(Ui.hspace());
        formulaHead.child(WellParts.help(Math.max(15, SMALL_H), formulaTitle, wrapped(I18n.get("shapewright.equation.help.description"))));
        deck.child(formulaHead);

        formulaBox = new WellParts.Field(Sizing.fixed(innerW - 2));
        w(formulaBox).verticalSizing(Sizing.fixed(CONTROL_H - 2));
        formulaBox.setMaxLength(120);
        updatingBox = true;
        formulaBox.text(working.text());
        updatingBox = false;
        // Title (bold), error, spacer and help badge: three gaps
        errorMaxW = Math.max(40, innerW - font.width(formulaTitle) - formulaTitle.length() - SMALL_H - 3 * 4 - 2);
        validateFormula(working.text());
        formulaBox.onChanged().subscribe(text -> {
            if (updatingBox) return;
            working = working.withSchematic(text);
            activePreset = EquationPresets.match(working).orElse(null);
            validateFormula(text);
        });
        deck.child(w(formulaBox));

        // 4. Clickable math chips
        FlowLayout chips = Containers.ltrTextFlow(Sizing.fill(100), Sizing.content());
        chips.gap(2);
        for (String token : MATH_CHIPS) {
            ButtonComponent chip = Ui.flatBtn(Component.literal(token), b -> insertToken(token));
            w(chip).sizing(Sizing.fixed(Math.max(16, font.width(token) + 8)), Sizing.fixed(SMALL_H));
            chips.child(w(chip).margins(Insets.bottom(2)));
        }
        String clearLbl = I18n.get("shapewright.equation.studio.clear");
        ButtonComponent clearBtn = Ui.flatBtn(Component.literal(clearLbl), b -> {
            if (formulaBox != null) {
                int clearMode = working.getInt("eq_mode");
                formulaBox.text(clearMode == 5 ? "" : clearMode >= 3 ? "z = " : "y = ");
                formulaBox.moveCursorToEnd(false);
            }
        });
        w(clearBtn).sizing(Sizing.fixed(font.width(clearLbl) + 8), Sizing.fixed(SMALL_H));
        chips.child(w(clearBtn).margins(Insets.bottom(2)));
        deck.child(chips);

        return deck;
    }

    /** The kit's slider over a preset parameter's steps: name, track with a handle, value. Drag, click, wheel or arrow keys. */
    private io.wispforest.owo.ui.core.Component slider(Slider spec, double initial, int sliderW, DoubleConsumer onChange) {
        java.util.function.IntToDoubleFunction valueAt = i ->
                Math.min(spec.max(), Math.round((spec.min() + i * spec.step()) * 1000.0) / 1000.0);
        int steps = (int) Math.round((spec.max() - spec.min()) / spec.step());
        int start = (int) Math.round((initial - spec.min()) / spec.step());
        String name = I18n.get(spec.labelKey());
        KitTrackSlider slider = new KitTrackSlider(KitTheme::get, 0, 0, sliderW, CONTROL_H, Component.literal(name), font.width(name),
                0, steps, start, "", i -> onChange.accept(valueAt.applyAsDouble(i)))
                .formatter(i -> EquationPresets.formatNum(valueAt.applyAsDouble(i)));
        return w(slider).sizing(Sizing.fixed(sliderW), Sizing.fixed(CONTROL_H));
    }

    private void applySliderValues() {
        if (activePreset == null) return;
        String text = activePreset.formula(valA, valB);
        working = working.withSchematic(text);
        if (formulaBox != null) {
            updatingBox = true;
            formulaBox.text(text);
            updatingBox = false;
            validateFormula(text);
        }
    }

    private void insertToken(String token) {
        if (formulaBox == null) return;
        formulaBox.insertText(token);
        if (uiAdapter != null && uiAdapter.rootComponent.focusHandler() != null) {
            uiAdapter.rootComponent.focusHandler().focus(w(formulaBox), io.wispforest.owo.ui.core.Component.FocusSource.MOUSE_CLICK);
        }
    }

    private void validateFormula(String text) {
        if (formulaBox == null || errorLabel == null) return;
        try {
            Expr.parse(text, working.getInt("eq_mode") >= 3 && working.getInt("eq_mode") != 5);
            formulaBox.invalid = false;
            errorLabel.text(Component.empty());
            errorLabel.tooltip(List.<ClientTooltipComponent>of());
        } catch (Expr.ParseException e) {
            formulaBox.invalid = true;
            String msg = e.getMessage() != null ? e.getMessage() : "invalid";
            errorLabel.text(Component.literal(fit(msg, errorMaxW)));
            errorLabel.tooltip(wrapped(I18n.get("shapewright.equation.error", msg)));
        }
    }

    private FlowLayout miniStepper(String label, double value, double step, boolean integer, double min, double max, DoubleConsumer set) {
        FlowLayout row = Containers.horizontalFlow(Sizing.content(), Sizing.fixed(15));
        row.gap(2).verticalAlignment(VerticalAlignment.CENTER).margins(Insets.of(0, 2, 4, 0));
        row.child(WellParts.label(label, WellParts.MUTED));
        LabelComponent valLabel = WellParts.label(EquationPresets.formatNum(value), WellParts.TEXT);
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
    // Custom components: PresetThumb, StudioPreview
    // =========================================================================

    /** Cached miniature visual preview of an equation preset (top-down for 2D, isometric height-shaded for 3D). */
    private static final class PresetThumb extends BaseComponent {
        /** The 2D / 3D tag, in the picture's own colours: the picture is dark in both themes. */
        private static final int TAG_2D = 0xFFF0B04C, TAG_3D = 0xFF8AC4EA;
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
            ctx.fill(x, y, x + thumbW, y + thumbH, WellParts.CUTOUT_BG);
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
            var font = KitUi.font();
            String tag = preset.isSurface() ? "3D" : "2D";
            WellParts.overPreview(ctx, font, Component.literal(tag).getVisualOrderText(), x + thumbW - font.width(tag) - 1, y + 2,
                    preset.isSurface() ? TAG_3D : TAG_2D);
        }
    }

    /** Interactive 3D/slice preview using {@link ShapePreview}. */
    private final class StudioPreview extends BaseComponent {
        @Override
        public void draw(OwoUIDrawContext ctx, int mouseX, int mouseY, float partialTicks, float delta) {
            // One pixel in: the cutout's frame goes around the preview
            preview.render(ctx, font, x + 1, y + 1, width - 2, height - 2, working);
            String size = preview.sizeText(working);
            if (!size.isEmpty()) {
                int lineY = y + 4;
                for (String line : size.split(" {2}· {2}")) { // one fact per line
                    WellParts.overPreview(ctx, font, Component.literal(line).getVisualOrderText(), x + 5, lineY, WellParts.CUTOUT_TEXT);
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
