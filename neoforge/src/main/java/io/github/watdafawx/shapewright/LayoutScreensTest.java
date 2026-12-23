package io.github.watdafawx.shapewright;

import io.github.watdafawx.foxui.KitDropdown;
import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitSegmentedControl;
import io.github.watdafawx.foxui.KitTrackSlider;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.ResizableBox;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.modifier.ModifierSystem;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.screen.AnchorViewScreen;
import io.github.watdafawx.shapewright.screen.EquationStudioScreen;
import io.github.watdafawx.shapewright.screen.FloorDesignerScreen;
import io.github.watdafawx.shapewright.shape.FloorDesigner;
import io.github.watdafawx.shapewright.screen.PaletteScreen;
import io.github.watdafawx.shapewright.screen.SearchBox;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.palette.PaletteGeneratorStore;
import io.github.watdafawx.shapewright.palette.PalettePattern;
import io.github.watdafawx.shapewright.shape.EquationPresets;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.List;

import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.screen;

/**
 * The Equation Studio and the Anchor View on Fox UI's layout, under real mouse input: what a press, a drag or the wheel changes.
 * {@code -Pebonly=layout-equation,layout-anchor,layout-resize,layout-palette,layout-floor} runs them.
 */
final class LayoutScreensTest {
    private LayoutScreensTest() {}

    // ---- Equation Studio ----

    static SelfTest.Seq equation() {
        SelfTest.Seq seq = new SelfTest.Seq("layout-equation");
        int[] gameScale = {0};
        ShapeParams[] applied = {null};
        String[] text = {""};

        open(seq, gameScale);
        seq.run(() -> mc().setScreen(new EquationStudioScreen(null, ShapeParams.defaults(ShapeType.EQUATION), p -> applied[0] = p)))
           .waitTicks(10);

        seq.run(() -> press(cards().get(1))).waitTicks(6).check("equation-card", () -> {
            EquationPresets.Preset second = EquationPresets.ALL.get(1);
            return expect(formula().getValue().equals(second.formula(second.defaultA(), second.defaultB())),
                    "the field holds " + formula().getValue() + " after picking " + second.id());
        });

        seq.run(() -> {
            KitTrackSlider slider = widgets(KitTrackSlider.class).getFirst();
            double y = slider.getY() + slider.getHeight() / 2.0;
            text[0] = formula().getValue();
            KitInputTest.button(slider.getX() + slider.getWidth() / 2.0, y, 0, 1);
            KitInputTest.move(slider.getX() + slider.getWidth() - 4, y);
            KitInputTest.button(slider.getX() + slider.getWidth() - 4, y, 0, 0);
        }).waitTicks(6).check("equation-slider", () -> expect(!formula().getValue().equals(text[0]), "dragging did not change " + text[0]));

        // A chip types into the field and leaves the caret there
        seq.run(() -> {
            text[0] = formula().getValue();
            KitInputTest.click(button("pi"));
        }).waitTicks(4).run(() -> screen().charTyped('7', 0)).waitTicks(4).check("equation-chip", () -> {
            String got = formula().getValue();
            return expect(got.contains("pi7") && got.length() == text[0].length() + 3 && formula().isFocused(),
                    "the field went from " + text[0] + " to " + got + ", focused " + formula().isFocused());
        });

        seq.run(() -> {
            AbstractWidget plus = button("+");
            KitInputTest.scroll(plus.getX() + 2, plus.getY() + 2, 1);
        }).waitTicks(4);

        seq.run(() -> KitInputTest.click(button(tr("shapewright.shape.param.eq_mode.below")))).waitTicks(6);

        seq.run(() -> {
            Scroll gallery = scroll();
            KitInputTest.scroll(gallery.x() + 20, gallery.y() + 20, -3);
        }).waitTicks(4).check("equation-gallery-wheel", () -> expect(scroll().offset() > 0, "the gallery did not scroll"));

        seq.run(() -> KitInputTest.click(button(tr("shapewright.equation.studio.filter.3d")))).waitTicks(6).check("equation-filter", () -> {
            long surfaces = EquationPresets.ALL.stream().filter(EquationPresets.Preset::isSurface).count();
            return expect(cards().size() == surfaces && scroll().offset() == 0,
                    cards().size() + " cards for " + surfaces + " surfaces, scrolled " + scroll().offset());
        });

        seq.run(() -> {
            text[0] = formula().getValue();
            KitInputTest.click(button(tr("shapewright.equation.studio.apply")));
        }).waitTicks(4).check("equation-apply", () -> {
            List<String> f = new ArrayList<>();
            ShapeParams p = applied[0];
            if (p == null) return List.of("Use did not hand the shape back");
            if (!p.text().equals(text[0])) f.add("applied " + p.text() + ", the field had " + text[0]);
            if (p.getInt("eq_mode") != 1) f.add("applied mode " + p.getInt("eq_mode"));
            if (p.size() != ShapeParams.defaults(ShapeType.EQUATION).size() + 1) f.add("applied size " + p.size());
            if (screen() != null) f.add("the screen stayed open");
            return f;
        });

        close(seq, gameScale);
        return seq;
    }

    // ---- Anchor View ----

    static SelfTest.Seq anchor() {
        SelfTest.Seq seq = new SelfTest.Seq("layout-anchor");
        int[] gameScale = {0};
        BlockPos[] corner = {null};
        float[] turned = {0, 0};

        open(seq, gameScale);
        seq.onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.setGameMode(GameType.CREATIVE);
            p.getAbilities().flying = true;
            p.onUpdateAbilities();
            p.getInventory().setItem(0, new ItemStack(Items.STONE_BRICKS, 64));
            p.teleportTo(p.serverLevel(), 750.5, -57, 596.5, 0, 35);
        }).waitTicks(30).run(() -> {
            mc().player.getInventory().selected = 0;
            mc().player.setYRot(0);
            mc().player.setXRot(35);
            ModifierSystem.CLIENT.clearModifiers();
            BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
            ShapeClientState.setActive(ShapeParams.defaults(ShapeType.PYRAMID).withSize(4));
        }).waitTicks(SelfTest.SETTLE).run(BuildPipelineClient::togglePreviewLock).waitTicks(SelfTest.SETTLE)
          .run(() -> mc().setScreen(new AnchorViewScreen())).waitTicks(10);

        seq.check("anchor-open", () -> expect(BuildPipelineClient.previewLocked && corner() != null, "nothing is anchored"));
        seq.run(() -> {
            corner[0] = corner();
            KitInputTest.click(button("East"));
        }).waitTicks(6).run(() -> KitInputTest.click(button("Up"))).waitTicks(6).check("anchor-move",
                () -> expect(corner().equals(corner[0].offset(1, 1, 0)), "moved from " + corner[0] + " to " + corner()));

        seq.run(() -> {
            turned[0] = view().yaw;
            turned[1] = view().zoom;
            int x = screen().width / 2, y = screen().height / 2;
            KitInputTest.button(x, y, 0, 1);
            KitInputTest.move(x + 60, y);
            KitInputTest.button(x + 60, y, 0, 0);
            KitInputTest.scroll(x, y, 2);
        }).waitTicks(6).check("anchor-turn-and-zoom", () -> expect(view().yaw != turned[0] && view().zoom != turned[1],
                "yaw " + turned[0] + " -> " + view().yaw + ", zoom " + turned[1] + " -> " + view().zoom));

        seq.run(() -> KitInputTest.click(button(tr("shapewright.screen.anchor_terrain_on")))).waitTicks(6)
           .check("anchor-terrain-off", () -> expect(button(tr("shapewright.screen.anchor_terrain_off")) != null, "the label stayed"));

        seq.run(() -> KitInputTest.click(button(tr("shapewright.screen.anchor_release")))).waitTicks(6).check("anchor-release",
                () -> expect(!BuildPipelineClient.previewLocked && screen() == null, "still anchored or still open"));

        close(seq, gameScale);
        return seq;
    }

    private static BlockPos corner() {
        var set = BuildPipelineClient.getAnchorBlocks();
        if (set == null || set.isEmpty()) return null;
        return set.keySet().stream().reduce(BlockPos::min).orElseThrow();
    }

    private static io.github.watdafawx.shapewright.screen.VoxelView view() {
        try {
            var field = AnchorViewScreen.class.getDeclaredField("view");
            field.setAccessible(true);
            return (io.github.watdafawx.shapewright.screen.VoxelView) field.get(screen());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- Block Palette ----

    static SelfTest.Seq palette() {
        SelfTest.Seq seq = new SelfTest.Seq("layout-palette");
        int[] gameScale = {0};
        BlockPalette[] before = {null};
        boolean[] advancedBefore = {false};

        open(seq, gameScale);
        seq.run(() -> {
            before[0] = PaletteClientState.getPalette();
            advancedBefore[0] = PaletteGeneratorStore.get().advanced();
            PaletteClientState.setPalette(BlockPalette.defaults().withSource(BlockPalette.Source.CUSTOM)
                    .withCustom(List.of(Items.STONE_BRICKS, Items.OAK_PLANKS)));
            PaletteGeneratorStore.get().setAdvanced(false);
            mc().setScreen(new PaletteScreen(null));
        }).waitUntil(() -> !BlockColorCache.isScanning() && !BlockColorCache.colors().isEmpty(), 1200, "the block colors were never read")
          .waitTicks(30);

        // Basic: the first card's Use button makes it the building palette
        seq.run(() -> KitInputTest.click(button(tr("shapewright.palette.gen.card.use")))).waitTicks(6).check("palette-use-card",
                () -> expect(!PaletteClientState.getPalette().custom().equals(List.of(Items.STONE_BRICKS, Items.OAK_PLANKS)),
                        "the palette is still " + PaletteClientState.getPalette().custom()));

        seq.run(() -> {
            KitSegmentedControl views = widgets(KitSegmentedControl.class).getFirst();
            double x = views.getX() + views.getWidth() * 3 / 4.0, y = views.getY() + views.getHeight() / 2.0;
            KitInputTest.button(x, y, 0, 1);
            KitInputTest.button(x, y, 0, 0);
        }).waitTicks(6).check("palette-advanced", () -> expect(widgets(SearchBox.class).size() == 1, "no search field"));

        seq.run(() -> ((PaletteScreen) screen()).devSlotControls()).waitTicks(4)
           .check("palette-slot-controls", () -> ((PaletteScreen) screen()).devSlotControls());

        // A dropdown opens a list over the screen, and a press in it picks
        seq.run(() -> mc().setScreen(new PaletteScreen(null))).waitTicks(10)
           .run(() -> KitInputTest.click(button(tr(PaletteClientState.getPalette().pattern().getNameKey()))))
           .waitTicks(6).check("palette-dropdown-opens",
                () -> expect(ShapeKit.POPOVERS.open(screen()) != null, "no list opened"));
        seq.run(() -> {
            var items = ShapeKit.POPOVERS.open(screen()).childWidgets();
            KitInputTest.click(items.get(PalettePattern.CHECKER.ordinal()));
        }).waitTicks(6).check("palette-dropdown-picks", () -> expect(
                PaletteClientState.getPalette().pattern() == PalettePattern.CHECKER && ShapeKit.POPOVERS.open(screen()) == null,
                "pattern " + PaletteClientState.getPalette().pattern()));

        // A block in the grid is added to the picked ones
        int[] count = {0};
        seq.run(() -> {
            count[0] = PaletteClientState.getPalette().custom().size();
            Node grid = node("GridNode");
            KitInputTest.button(grid.x() + 8, grid.y() + 8, 0, 1);
            KitInputTest.button(grid.x() + 8, grid.y() + 8, 0, 0);
        }).waitTicks(6).check("palette-grid-adds", () -> expect(PaletteClientState.getPalette().custom().size() == count[0] + 1,
                "picked " + PaletteClientState.getPalette().custom()));

        seq.run(() -> {
            PaletteClientState.setPalette(before[0]);
            PaletteGeneratorStore.get().setAdvanced(advancedBefore[0]);
        });
        close(seq, gameScale);
        return seq;
    }

    // ---- Surface Designer ----

    static SelfTest.Seq floor() {
        SelfTest.Seq seq = new SelfTest.Seq("layout-floor");
        int[] gameScale = {0};
        int[] count = {0};
        open(seq, gameScale);
        seq.run(() -> mc().setScreen(new FloorDesignerScreen(null, name -> {})))
           .waitUntil(() -> !BlockColorCache.isScanning() && !BlockColorCache.colors().isEmpty(), 1200, "the block colors were never read")
           .waitTicks(20);

        // The style list is longer than a popover: it scrolls, and its last entry can be picked
        seq.run(() -> KitInputTest.click(styleChoice())).waitTicks(6).check("floor-style-opens", () -> {
            var pop = ShapeKit.POPOVERS.open(screen());
            if (pop == null) return List.of("no list opened");
            return expect(pop.childWidgets().size() == FloorDesigner.Style.values().length && pop.maxScrollOffset() > 0
                    && pop.getY() >= 0 && pop.getY() + pop.getHeight() <= screen().height,
                    pop.childWidgets().size() + " entries, scroll " + pop.maxScrollOffset());
        });
        seq.run(() -> {
            var pop = ShapeKit.POPOVERS.open(screen());
            for (int i = 0; i < 20; i++) KitInputTest.scroll(pop.getX() + pop.getWidth() / 2.0, pop.getY() + pop.getHeight() / 2.0, -1);
        }).waitTicks(4).check("floor-style-scrolls", () -> {
            var pop = ShapeKit.POPOVERS.open(screen());
            return expect(pop != null && pop.scrollOffset() == pop.maxScrollOffset(), "not at the end of the list");
        });
        seq.run(() -> KitInputTest.click(ShapeKit.POPOVERS.open(screen()).childWidgets().getLast())).waitTicks(6).check("floor-style-picks",
                () -> expect(ShapeKit.POPOVERS.open(screen()) == null
                        && styleChoice().value() == FloorDesigner.Style.values()[FloorDesigner.Style.values().length - 1],
                        "style " + styleChoice().value()));

        // A swatch opens the blocks to swap its slot for
        seq.run(() -> {
            count[0] = swatches().size();
            press(swatches().getFirst());
        }).waitTicks(6).check("floor-swatch-opens-swaps",
                () -> expect(swatches().size() > count[0], "still " + swatches().size() + " swatches"));

        // Typing a width is taken as it is typed; a press on the canvas leaves the field
        seq.run(() -> {
            EditBox width = widgets(KitEditBox.class).getFirst();
            KitInputTest.click(width);
            width.setValue("");
            screen().charTyped('2', 0);
            screen().charTyped('1', 0);
        }).waitTicks(6).check("floor-width-typed", () -> {
            var cells = ((FloorDesignerScreen) screen()).designBlocks().keySet();
            int wide = cells.stream().mapToInt(c -> c.x()).max().orElse(0) - cells.stream().mapToInt(c -> c.x()).min().orElse(0) + 1;
            return expect(wide == 21, "the floor is " + wide + " wide");
        });
        seq.run(() -> press(node("CanvasNode"))).waitTicks(4).check("floor-field-left",
                () -> expect(layout().getFocused() == null, "still focused: " + layout().getFocused()));

        // Paint: a press on the canvas is one stroke, and Undo can take it back
        seq.run(() -> {
            KitSegmentedControl modes = widgets(KitSegmentedControl.class).get(1);
            double x = modes.getX() + modes.getWidth() * 3 / 4.0, y = modes.getY() + modes.getHeight() / 2.0;
            KitInputTest.button(x, y, 0, 1);
            KitInputTest.button(x, y, 0, 0);
        }).waitTicks(6).run(() -> {
            screen().keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_4, 0, 0);
        }).waitTicks(6).run(() -> {
            Node canvas = node("CanvasNode");
            double x = canvas.x() + canvas.width() / 2.0, y = canvas.y() + canvas.height() / 2.0;
            count[0] = ((FloorDesignerScreen) screen()).designBlocks().hashCode();
            KitInputTest.button(x, y, 0, 1);
            KitInputTest.move(x + 30, y);
            KitInputTest.button(x + 30, y, 0, 0);
        }).waitTicks(6).check("floor-paint", () -> expect(((FloorDesignerScreen) screen()).designBlocks().hashCode() != count[0],
                "the design did not change"));
        seq.run(() -> screen().keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_Z, 0, org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL)).waitTicks(6)
           .check("floor-paint-undone", () -> expect(((FloorDesignerScreen) screen()).designBlocks().hashCode() == count[0],
                   "undo did not take the stroke back"))
           .screenshotStep("floor-paint");

        // The wheel zooms the canvas
        seq.run(() -> {
            Node canvas = node("CanvasNode");
            for (int i = 0; i < 4; i++) KitInputTest.scroll(canvas.x() + canvas.width() / 2.0, canvas.y() + canvas.height() / 2.0, 1);
        }).waitTicks(6).screenshotStep("floor-zoomed");

        close(seq, gameScale);
        return seq;
    }

    private static KitDropdown<?> styleChoice() {
        return widgets(KitDropdown.class).stream().filter(d -> d.value() instanceof FloorDesigner.Style).findFirst().orElseThrow();
    }

    private static List<Node> swatches() {
        return nodes().stream().filter(n -> n.getClass().getSimpleName().equals("SwatchNode")).toList();
    }

    private static LayoutView layout() {
        return (LayoutView) screen().children().stream().filter(c -> c instanceof LayoutView).findFirst().orElseThrow();
    }

    private static Node node(String type) {
        return nodes().stream().filter(n -> n.getClass().getSimpleName().equals(type)).findFirst().orElseThrow();
    }

    // ---- resizing ----

    static SelfTest.Seq resize() {
        SelfTest.Seq seq = new SelfTest.Seq("layout-resize");
        int[] gameScale = {0};
        open(seq, gameScale);
        resize(seq, "undo", io.github.watdafawx.shapewright.screen.UndoHistoryScreen::new);
        resize(seq, "anchor", AnchorViewScreen::new);
        resize(seq, "equation", () -> new EquationStudioScreen(null, ShapeParams.defaults(ShapeType.EQUATION), p -> {}));
        resize(seq, "palette", () -> new PaletteScreen(null));
        resize(seq, "floor-designer", () -> new FloorDesignerScreen(null, name -> {}));
        resize(seq, "materials", () -> new io.github.watdafawx.shapewright.screen.MaterialsScreen(null,
                java.util.Map.of(net.minecraft.world.item.Items.STONE, 640, net.minecraft.world.item.Items.OAK_PLANKS, 12)));
        resize(seq, "schematic-library", () -> new io.github.watdafawx.shapewright.screen.SchematicLibraryScreen(null, "", n -> {}));
        resize(seq, "shape-generator", io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen::new);
        close(seq, gameScale);
        return seq;
    }

    /** Drags a screen's window by its edges and corner, reopens it, and puts it back. */
    private static void resize(SelfTest.Seq seq, String name, java.util.function.Supplier<net.minecraft.client.gui.screens.Screen> make) {
        int[] was = new int[2], want = new int[2];
        seq.run(() -> mc().setScreen(make.get())).waitTicks(10);
        seq.run(() -> {
            Node w = window();
            was[0] = w.width();
            was[1] = w.height();
            double y = w.y() + w.height() / 2.0;
            drag(w.x() + w.width() - 1, y, w.x() + w.width() - 31, y);
        }).waitTicks(4).check(name + "-right-edge", () -> expect(window().width() == was[0] - 60 && window().height() == was[1],
                "from " + was[0] + "x" + was[1] + " to " + window().width() + "x" + window().height()));
        seq.run(() -> {
            Node w = window();
            double x = w.x() + w.width() / 2.0;
            drag(x, w.y(), x, w.y() + 20);
        }).waitTicks(4).check(name + "-top-edge", () -> {
            want[0] = was[0] - 60;
            want[1] = was[1] - 40;
            return expect(window().width() == want[0] && window().height() == want[1],
                    "it is " + window().width() + "x" + window().height() + ", not " + want[0] + "x" + want[1]);
        });
        seq.run(() -> mc().setScreen(null)).waitTicks(4).run(() -> mc().setScreen(make.get())).waitTicks(10)
           .check(name + "-reopened", () -> expect(window().width() == want[0] && window().height() == want[1],
                   "reopened at " + window().width() + "x" + window().height()));
        // All the way in: it stops at its smallest, and the screenshot shows what is left of the layout
        seq.run(() -> {
            Node w = window();
            drag(w.x() + w.width() - 2, w.y() + w.height() - 2, screen().width / 2.0, screen().height / 2.0);
        }).waitTicks(8).check(name + "-smallest", () -> {
            Node w = window();
            List<String> f = new ArrayList<>();
            if (w.width() >= want[0] || w.height() >= want[1]) f.add("it stayed " + w.width() + "x" + w.height());
            for (AbstractWidget b : widgets(AbstractWidget.class))
                if (b.getX() < w.x() || b.getRight() > w.x() + w.width())
                    f.add(b.getMessage().getString() + " sticks out of the window");
            return f;
        });
        seq.run(() -> {
            Node w = window();
            double x = w.x() + w.width() - 2, y = w.y() + w.height() - 2;
            KitInputTest.button(x, y, 1, 1);
            KitInputTest.button(x, y, 1, 0);
        }).waitTicks(4).check(name + "-reset", () -> expect(window().width() == was[0] && window().height() == was[1],
                "after a right click " + window().width() + "x" + window().height()));
        seq.run(() -> mc().setScreen(null)).waitTicks(4);
    }

    private static Node window() {
        return nodes().stream().filter(n -> n instanceof ResizableBox).findFirst().orElseThrow();
    }

    private static void drag(double x, double y, double toX, double toY) {
        KitInputTest.button(x, y, 0, 1);
        KitInputTest.move(toX, toY);
        KitInputTest.button(toX, toY, 0, 0);
    }

    // ---- shared ----

    private static void open(SelfTest.Seq seq, int[] gameScale) {
        seq.run(() -> {
            gameScale[0] = mc().options.guiScale().get();
            mc().getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            mc().getWindow().setWindowed(1920, 1080);
            mc().options.guiScale().set(3);
            mc().resizeDisplay();
            mc().getToasts().clear();
        });
    }

    private static void close(SelfTest.Seq seq, int[] gameScale) {
        seq.run(() -> {
            mc().setScreen(null);
            mc().options.guiScale().set(gameScale[0]);
            mc().resizeDisplay();
        }).onServerRun(SelfTest::clearPlayer).waitTicks(4);
    }

    private static List<String> expect(boolean ok, String otherwise) {
        return ok ? List.of() : List.of(otherwise);
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }

    private static List<Node> nodes() {
        LayoutView view = screen().children().stream().filter(c -> c instanceof LayoutView).map(c -> (LayoutView) c)
                .findFirst().orElseThrow();
        List<Node> out = new ArrayList<>();
        walk(view.root(), out);
        return out;
    }

    private static void walk(Node node, List<Node> out) {
        out.add(node);
        node.children().forEach(c -> walk(c, out));
    }

    private static <T> List<T> widgets(Class<T> type) {
        return nodes().stream().filter(n -> n instanceof Widget<?> w && type.isInstance(w.widget()))
                .map(n -> type.cast(((Widget<?>) n).widget())).toList();
    }

    private static AbstractWidget button(String label) {
        return widgets(AbstractButton.class).stream().filter(b -> b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }

    private static EditBox formula() {
        return widgets(EditBox.class).getFirst();
    }

    /** The preset gallery's scroll is the first on the screen. */
    private static Scroll scroll() {
        return (Scroll) nodes().stream().filter(n -> n instanceof Scroll).findFirst().orElseThrow();
    }

    /** The gallery's cards: the rows of the grid inside its scroll. */
    private static List<Node> cards() {
        return scroll().children().getFirst().children().stream().flatMap(row -> row.children().stream()).toList();
    }

    private static void press(Node node) {
        double x = node.x() + node.width() / 2.0, y = node.y() + node.height() / 2.0;
        KitInputTest.button(x, y, 0, 1);
        KitInputTest.button(x, y, 0, 0);
    }
}
