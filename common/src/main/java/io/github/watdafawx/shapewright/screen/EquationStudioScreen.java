package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.foxui.layout.Box;
import io.github.watdafawx.foxui.layout.Box.Align;
import io.github.watdafawx.foxui.layout.Insets;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Size;
import io.github.watdafawx.foxui.layout.Text;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.foxui.KitTrackSlider;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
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

/**
 * Visual "Equation Studio" sub-screen for {@link ShapeType#EQUATION}:
 * visual preset gallery (2D curves and 3D surfaces), interactive 3D preview, Desmos-style tweak sliders,
 * clickable math token chips, and live syntax validation. Returns {@link ShapeParams} back to the
 * Shape Generator without baking to a schematic.
 */
public class EquationStudioScreen extends Screen implements KitScaled {

    /** Auto keeps two columns of presets and the whole control deck under a useful preview. */
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "equation-studio", 620, 340);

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

    private @Nullable FormulaBox formulaBox;
    private @Nullable Text errorLabel;
    private @Nullable Scroll galleryScroll, deckScroll;
    private double savedGalleryScroll, savedDeckScroll;
    private int errorMaxW = 40;
    private ResizableBox window;
    private LayoutView view;
    private Node cog;
    /** The room inside the window, set each time it is filled. */
    private int innerWidth, innerHeight;

    public EquationStudioScreen(Screen parent, ShapeParams initial, Consumer<ShapeParams> onApply) {
        super(Component.translatable("shapewright.equation.studio.title"));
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
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void init() {
        BlockColorCache.ensureReady();
        cog = LayoutParts.cog(this, SCALE);
        window = LayoutParts.window("equation-studio", ResizableBox.MAX, ResizableBox.MAX, 360, 230);
        // The panel sits 2 px in from the screen, its contents EDGE
        window.keepClear(2).gap(GAP).padding(Insets.of(EDGE - 2)).surface(KitUi::panel);
        window.content((box, w, h) -> {
            keepScroll();
            innerWidth = w;
            innerHeight = h;
            buildContent();
        });
        Box root = Box.column(Size.fill(), Size.fill()).align(Align.CENTER, Align.CENTER);
        root.surface(KitUi::backdrop);
        root.child(window);
        view = LayoutParts.view(this, root);
        addRenderableWidget(view);
    }

    /** The screen's surfaces are its own; vanilla's blur and dim stay out. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
    }

    private void keepScroll() {
        if (galleryScroll != null) savedGalleryScroll = galleryScroll.offset();
        if (deckScroll != null) savedDeckScroll = deckScroll.offset();
    }

    private void buildContent() {
        galleryScroll = null;
        deckScroll = null;
        int innerW = Math.max(320, innerWidth);
        int galleryW = Math.max(176, Math.min(238, innerW * 35 / 100));
        int rightW = Math.max(160, innerW - galleryW - GAP);

        window.child(buildHeader());
        Box body = Box.row(Size.fill(), Size.expand()).gap(GAP);
        body.child(buildGallery(galleryW));
        body.child(buildRightColumn(rightW));
        window.child(body);
    }

    private void rebuildUi() {
        if (window != null) window.rebuild();
    }

    // =========================================================================
    // Header
    // =========================================================================

    private Box buildHeader() {
        Box top = Box.row(Size.fill(), Size.fixed(HEADER_H)).gap(4).align(Align.START, Align.CENTER);

        Component titleText = Component.translatable("shapewright.equation.studio.title").withStyle(s -> s.withBold(true));
        top.child(LayoutParts.text(titleText, KitUi.Role.TEXT).margins(Insets.right(4)));

        String sub = activePreset != null ? I18n.get(activePreset.nameKey()) : I18n.get("shapewright.equation.custom");
        String applyText = I18n.get("shapewright.equation.studio.apply");
        int cancelW = Math.max(48, font.width(I18n.get("gui.cancel")) + 12);
        int applyW = Math.max(54, font.width(applyText) + 16);
        // Title (and its margin), name, spacer, buttons and cog: five gaps
        int subMax = Math.max(40, innerWidth - font.width(titleText) - 4 - cancelW - applyW - COG - 5 * 4);
        top.child(LayoutParts.text(Component.literal(fit(sub, subMax)), KitUi.Role.ACCENT));
        top.child(LayoutParts.space());

        top.child(LayoutParts.place(Component.translatable("gui.cancel"), cancelW, COG, this::onClose));
        top.child(LayoutParts.place(Component.literal(applyText), applyW, COG, () -> {
            onApply.accept(working);
            onClose();
        }));
        top.child(cog);
        return top;
    }

    private Node filterTab(Filter target, String key) {
        String text = I18n.get(key);
        KitButton tab = LayoutParts.button(Component.literal(text), font.width(text) + 10, SMALL_H, () -> {
            if (filter != target) {
                filter = target;
                galleryScroll = null; // a new list starts at the top
                savedGalleryScroll = 0;
                rebuildUi();
            }
        });
        return new Widget<>(tab.setSelected(filter == target));
    }

    // =========================================================================
    // Left column: visual preset gallery
    // =========================================================================

    private Box buildGallery(int galleryW) {
        Box panel = LayoutParts.panel(Box.column(Size.fixed(galleryW), Size.fill())).gap(4);

        Box head = Box.row(Size.fill(), Size.fixed(14)).gap(2).align(Align.START, Align.CENTER);
        head.child(heading(I18n.get("shapewright.equation.studio.gallery")));
        head.child(LayoutParts.space());
        head.child(filterTab(Filter.ALL, "shapewright.equation.studio.filter.all"));
        head.child(filterTab(Filter.CURVES_2D, "shapewright.equation.studio.filter.2d"));
        head.child(filterTab(Filter.SURFACES_3D, "shapewright.equation.studio.filter.3d"));
        panel.child(head);

        List<Preset> shown = filteredPresets();
        int innerW = galleryW - 12 - SCROLLBAR_ROOM; // the panel's padding
        int cols = innerW >= MIN_CARD_W * 2 + 4 ? 2 : 1;
        int cardW = (innerW - (cols - 1) * 4) / cols;

        Box grid = Box.column(Size.fixed(innerW), Size.content()).gap(4);
        for (int i = 0; i < shown.size(); i += cols) {
            Box row = Box.row(Size.fixed(innerW), Size.fixed(CARD_H)).gap(4);
            for (int c = 0; c < cols && i + c < shown.size(); c++) {
                row.child(presetCard(shown.get(i + c), cardW));
            }
            grid.child(row);
        }

        galleryScroll = new Scroll(KitTheme::get, Size.fill(), Size.expand(), grid).step(40);
        galleryScroll.scrollTo(savedGalleryScroll);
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

    private Node presetCard(Preset preset, int cardW) {
        boolean selected = activePreset == preset;
        Box card = Box.column(Size.fixed(cardW), Size.fixed(CARD_H)).gap(2);
        card.padding(Insets.of(3));
        card.surface((g, x, y, w, h) -> KitUi.row(g, x, y, w, h, card.hovered(), selected));
        card.onClick((x, y, button) -> {
            if (button != 0) return false;
            selectPreset(preset);
            return true;
        });

        card.child(new PresetThumb(preset, cardW - 6, THUMB_H));

        String rawName = I18n.get(preset.nameKey()).replace(" (2D)", "").replace(" (3D)", "");
        Box footer = Box.row(Size.fill(), Size.fixed(11)).align(Align.START, Align.CENTER);
        footer.child(LayoutParts.text(Component.literal(fit(rawName, cardW - 6)), WellParts.onRow(selected, WellParts.TEXT)));
        card.child(footer);

        card.tooltip(Component.literal(I18n.get(preset.nameKey()) + "\n" + preset.formula()), TOOLTIP_W);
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

    private Box buildRightColumn(int rightW) {
        Box col = Box.column(Size.expand(), Size.fill()).gap(GAP);

        // Live 3D preview card; on a short screen it keeps half the column and the deck under it scrolls
        boolean shortScreen = innerHeight + 2 * EDGE < SHORT_H;
        int columnH = innerHeight - HEADER_H - GAP;
        Box previewCard = LayoutParts.panel(Box.column(Size.fill(), shortScreen ? Size.fixed(columnH / 2) : Size.expand())).gap(3);
        previewCard.child(new StudioPreview());

        Box viewRow = Box.row(Size.fill(), Size.fixed(SMALL_H)).gap(3).align(Align.START, Align.CENTER);
        ShapePreview.View[] views = {ShapePreview.View.THREE_D, ShapePreview.View.TOP, ShapePreview.View.SIDE};
        int tabsW = 0;
        for (ShapePreview.View v : views) tabsW += font.width(viewName(v)) + 10 + 3;
        String dragHint = I18n.get("shapewright.screen.drag_to_rotate");
        if (font.width(dragHint) + 3 + tabsW <= rightW - 12) {
            viewRow.child(LayoutParts.text(Component.literal(dragHint), WellParts.MUTED));
        }
        viewRow.child(LayoutParts.space());
        for (ShapePreview.View v : views) {
            String lbl = viewName(v);
            KitButton tab = LayoutParts.button(Component.literal(lbl), font.width(lbl) + 10, SMALL_H, () -> {
                preview.view = v;
                rebuildUi();
            });
            viewRow.child(new Widget<>(tab.setSelected(preview.view == v)));
        }
        previewCard.child(viewRow);
        col.child(previewCard);

        // Control deck card
        if (shortScreen) {
            Box card = LayoutParts.panel(Box.column(Size.fill(), Size.expand()));
            int deckW = Math.max(140, rightW - 12 - SCROLLBAR_ROOM);
            deckScroll = new Scroll(KitTheme::get, Size.fill(), Size.expand(),
                    buildControlDeck(Box.column(Size.fixed(deckW), Size.content()), deckW));
            deckScroll.scrollTo(savedDeckScroll);
            card.child(deckScroll);
            col.child(card);
        } else {
            col.child(buildControlDeck(LayoutParts.panel(Box.column(Size.fill(), Size.content())), Math.max(140, rightW - 12)));
        }
        return col;
    }

    private static String viewName(ShapePreview.View view) {
        return I18n.get("shapewright.screen.view." + view.name().toLowerCase(java.util.Locale.ROOT));
    }

    /** Fills {@code deck} with the controls, {@code innerW} wide. */
    private Box buildControlDeck(Box deck, int innerW) {
        deck.gap(3);

        // 1. Mode pills + quick Size / Scale steppers
        Box modeRow = Box.wrap(Size.fill(), Size.content()).gap(3);
        int curMode = working.getInt("eq_mode");
        for (int i = 0; i < MODE_KEYS.length; i++) {
            int modeIdx = i;
            String lbl = I18n.get("shapewright.shape.param.eq_mode." + MODE_KEYS[i]);
            KitButton pill = LayoutParts.button(Component.literal(lbl), font.width(lbl) + 9, SMALL_H, () -> {
                working = working.with("eq_mode", modeIdx);
                activePreset = EquationPresets.match(working).orElse(null);
                rebuildUi();
            });
            modeRow.child(new Widget<>(pill.setSelected(curMode == modeIdx)).margins(Insets.bottom(2)));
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
            Box sliders = stacked ? Box.column(Size.fill(), Size.content()) : Box.row(Size.fill(), Size.content());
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
        Box formulaHead = Box.row(Size.fill(), Size.fixed(SMALL_H)).gap(4).align(Align.START, Align.CENTER);
        String formulaTitle = I18n.get("shapewright.shape.param.equation");
        formulaHead.child(heading(formulaTitle));
        errorLabel = LayoutParts.text(Component.empty(), WellParts.RED);
        formulaHead.child(errorLabel);
        formulaHead.child(LayoutParts.space());
        KitIconButton help = new KitIconButton(KitTheme::get, 0, 0, Math.max(15, SMALL_H), KitSprites.Icon.HELP,
                Component.literal(formulaTitle), b -> {});
        help.setTooltip(null); // the node's is wider than vanilla's
        formulaHead.child(new Widget<>(help).tooltip(Component.translatable("shapewright.equation.help.description"), TOOLTIP_W));
        deck.child(formulaHead);

        formulaBox = new FormulaBox(innerW - 2, CONTROL_H - 2);
        formulaBox.setMaxLength(120);
        formulaBox.setValue(working.text());
        // Title (bold), error, spacer and help badge: three gaps
        errorMaxW = Math.max(40, innerW - font.width(formulaTitle) - formulaTitle.length() - SMALL_H - 3 * 4 - 2);
        validateFormula(working.text());
        formulaBox.setResponder(text -> {
            if (updatingBox) return;
            working = working.withSchematic(text);
            activePreset = EquationPresets.match(working).orElse(null);
            validateFormula(text);
        });
        deck.child(new Widget<>(formulaBox));

        // 4. Clickable math chips
        Box chips = Box.wrap(Size.fill(), Size.content()).gap(2);
        for (String token : MATH_CHIPS) {
            chips.child(LayoutParts.place(Component.literal(token), Math.max(16, font.width(token) + 8), SMALL_H,
                    () -> insertToken(token)).margins(Insets.bottom(2)));
        }
        String clearLbl = I18n.get("shapewright.equation.studio.clear");
        chips.child(LayoutParts.place(Component.literal(clearLbl), font.width(clearLbl) + 8, SMALL_H, () -> {
            if (formulaBox != null) {
                int clearMode = working.getInt("eq_mode");
                formulaBox.setValue(clearMode == 5 ? "" : clearMode >= 3 ? "z = " : "y = ");
                formulaBox.moveCursorToEnd(false);
            }
        }).margins(Insets.bottom(2)));
        deck.child(chips);

        return deck;
    }

    /** The kit's slider over a preset parameter's steps: name, track with a handle, value. Drag, click, wheel or arrow keys. */
    private Node slider(Slider spec, double initial, int sliderW, DoubleConsumer onChange) {
        java.util.function.IntToDoubleFunction valueAt = i ->
                Math.min(spec.max(), Math.round((spec.min() + i * spec.step()) * 1000.0) / 1000.0);
        int steps = (int) Math.round((spec.max() - spec.min()) / spec.step());
        int start = (int) Math.round((initial - spec.min()) / spec.step());
        String name = I18n.get(spec.labelKey());
        KitTrackSlider slider = new KitTrackSlider(KitTheme::get, 0, 0, sliderW, CONTROL_H, Component.literal(name), font.width(name),
                0, steps, start, "", i -> onChange.accept(valueAt.applyAsDouble(i)))
                .formatter(i -> EquationPresets.formatNum(valueAt.applyAsDouble(i)));
        return new Widget<>(slider);
    }

    private void applySliderValues() {
        if (activePreset == null) return;
        String text = activePreset.formula(valA, valB);
        working = working.withSchematic(text);
        if (formulaBox != null) {
            updatingBox = true;
            formulaBox.setValue(text);
            updatingBox = false;
            validateFormula(text);
        }
    }

    private void insertToken(String token) {
        if (formulaBox == null) return;
        formulaBox.insertText(token);
        view.setFocused(formulaBox);
        setFocused(view);
    }

    private void validateFormula(String text) {
        if (formulaBox == null || errorLabel == null) return;
        try {
            Expr.parse(text, working.getInt("eq_mode") >= 3 && working.getInt("eq_mode") != 5);
            formulaBox.setInvalid(false);
            errorLabel.text(Component.empty());
            errorLabel.tooltip(null);
        } catch (Expr.ParseException e) {
            formulaBox.setInvalid(true);
            String msg = e.getMessage() != null ? e.getMessage() : "invalid";
            errorLabel.text(Component.literal(fit(msg, errorMaxW)));
            errorLabel.tooltip(Component.literal(I18n.get("shapewright.equation.error", msg)), TOOLTIP_W);
        }
    }

    private Node miniStepper(String label, double value, double step, boolean integer, double min, double max, DoubleConsumer set) {
        Box row = Box.row(Size.content(), Size.fixed(15)).gap(2).align(Align.START, Align.CENTER);
        row.margins(Insets.of(0, 2, 4, 0));
        row.child(LayoutParts.text(Component.literal(label), WellParts.MUTED));
        Text valLabel = LayoutParts.text(Component.literal(EquationPresets.formatNum(value)), WellParts.TEXT);
        valLabel.margins(Insets.horizontal(2));
        double[] cur = {value};
        Runnable apply = () -> {
            cur[0] = Math.max(min, Math.min(max, Math.round(cur[0] * 100.0) / 100.0));
            if (integer) cur[0] = Math.rint(cur[0]);
            valLabel.text(Component.literal(EquationPresets.formatNum(cur[0])));
            set.accept(cur[0]);
        };
        row.child(LayoutParts.place(Component.literal("−"), 13, 15, () -> {
            cur[0] -= step * (Screen.hasShiftDown() ? 5 : 1);
            apply.run();
        }));
        row.child(valLabel);
        row.child(LayoutParts.place(Component.literal("+"), 13, 15, () -> {
            cur[0] += step * (Screen.hasShiftDown() ? 5 : 1);
            apply.run();
        }));
        row.onScroll(amount -> {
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
    private static final class PresetThumb extends Node {
        /** The 2D / 3D tag, in the picture's own colours: the picture is dark in both themes. */
        private static final int TAG_2D = 0xFFF0B04C, TAG_3D = 0xFF8AC4EA;
        private final Preset preset;
        private final int thumbW, thumbH;
        private int @Nullable [] pixels;

        PresetThumb(Preset preset, int thumbW, int thumbH) {
            this.preset = preset;
            this.thumbW = thumbW;
            this.thumbH = thumbH;
            sizing(Size.fixed(thumbW), Size.fixed(thumbH));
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
        protected void draw(GuiGraphics ctx, int mouseX, int mouseY, float partialTick) {
            int x = x(), y = y();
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
    private final class StudioPreview extends Node {

        StudioPreview() {
            super(Size.fill(), Size.expand());
        }

        @Override
        protected void draw(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = x(), y = y();
            // One pixel in: the cutout's frame goes around the preview
            preview.render(g, font, x + 1, y + 1, width() - 2, height() - 2, working);
            String size = preview.sizeText(working);
            if (!size.isEmpty()) {
                int lineY = y + 4;
                for (String line : size.split(" {2}· {2}")) { // one fact per line
                    WellParts.overPreview(g, font, Component.literal(line).getVisualOrderText(), x + 5, lineY, WellParts.CUTOUT_TEXT);
                    lineY += 10;
                }
            }
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            return button == 0 && preview.view == ShapePreview.View.THREE_D;
        }

        @Override
        public void mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            preview.drag(dragX, dragY);
        }

        @Override
        public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
            preview.scroll(working, scrollY);
            return true;
        }
    }

    /** The formula field, with a red frame while what is typed does not parse. */
    private final class FormulaBox extends KitEditBox {
        boolean invalid;

        FormulaBox(int w, int h) {
            super(KitTheme::get, EquationStudioScreen.this.font, 0, 0, w, h);
        }

        @Override
        public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            super.renderWidget(g, mouseX, mouseY, partialTick);
            if (invalid) g.renderOutline(getX(), getY(), getWidth(), getHeight(), KitTheme.get().error);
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

    private static Text heading(String text) {
        return LayoutParts.text(Component.literal(text).withStyle(s -> s.withBold(true)), WellParts.TEXT);
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }
}
