package io.github.watdafawx.shapewright;

import io.wispforest.owo.ui.base.BaseOwoScreen;
import io.wispforest.owo.ui.component.LabelComponent;
import io.wispforest.owo.ui.component.TextBoxComponent;
import io.wispforest.owo.ui.container.ScrollContainer;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.ParentComponent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeParams.Operation;
import io.github.watdafawx.shapewright.shape.ShapeParams.Part;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.palette.BlockPalette;
import io.github.watdafawx.shapewright.palette.PaletteClientState;
import io.github.watdafawx.shapewright.palette.PalettePattern;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Shape Generator screenshots at several window sizes and GUI scales, with simple and complex designs,
 * plus a layout check: nothing off screen, no button whose text does not fit, no label running out of its panel.
 */
final class ShapeUiShots {

    private ShapeUiShots() {}

    private record Design(String name, ShapeParams params, int editing, Consumer<ShapeGeneratorScreen> then) {
        Design(String name, ShapeParams params, int editing) {
            this(name, params, editing, screen -> {});
        }
    }

    private record Window(int width, int height) {}

    private static final String LONG_TEMPLATE = "Grand cathedral rose window with flying buttresses";
    private static final String SCHEMATIC = "eb-selftest-ui";

    static SelfTest.Seq scenario() {
        ShapeParams gear = ShapeParams.defaults(ShapeType.GEAR).withSize(24).withParts(List.of(
                new Part(ShapeParams.defaults(ShapeType.TORUS).withSize(12), Operation.SUBTRACT, 0, 2, 0),
                new Part(ShapeParams.defaults(ShapeType.PRISM).withSize(4), Operation.UNITE, 3, 0, -3, "minecraft:polished_blackstone_bricks", 4, ""),
                new Part(ShapeParams.defaults(ShapeType.STAR).withSize(18), Operation.INTERSECT, 0, 0, 0),
                new Part(ShapeParams.defaults(ShapeType.TEXT).withSchematic("EB"), Operation.UNITE, 0, 6, 0)));
        List<Design> designs = List.of(
                new Design("gear", gear, -1),
                new Design("gear-part", gear, 1),
                new Design("readme-twist", ShapeParams.defaults(ShapeType.STAR).withSize(10).with("height", 26).with(io.github.watdafawx.shapewright.shape.ShapeModifiers.TWIST, 180).with(io.github.watdafawx.shapewright.shape.ShapeModifiers.TAPER, -0.4), -1),
                new Design("readme-bend", ShapeParams.defaults(ShapeType.ARCH).withSize(20).with(io.github.watdafawx.shapewright.shape.ShapeModifiers.BEND, 90).with(io.github.watdafawx.shapewright.shape.ShapeModifiers.WAVE, 3), -1),
                new Design("readme-blocks", ShapeParams.defaults(ShapeType.PYRAMID).withSize(16).withParts(List.of(
                        new Part(ShapeParams.defaults(ShapeType.PRISM).withSize(5), Operation.UNITE, -6, 0, -6, "minecraft:grass_block", 4, ""),
                        new Part(ShapeParams.defaults(ShapeType.PRISM).withSize(5), Operation.UNITE, 6, 0, -6, "minecraft:oak_planks", 4, ""),
                        new Part(ShapeParams.defaults(ShapeType.PRISM).withSize(5), Operation.UNITE, -6, 0, 6, "minecraft:oak_leaves", 4, ""),
                        new Part(ShapeParams.defaults(ShapeType.PRISM).withSize(5), Operation.UNITE, 6, 0, 6, "minecraft:stone_bricks", 4, ""))), -1),
                // A custom palette (stone, mossy bricks, wood, glass-like mix) with a noisy gradient: the preview must show the blocks
                new Design("readme-palette", ShapeParams.defaults(ShapeType.PYRAMID).withSize(18), -1, screen -> {
                    PaletteClientState.setPalette(BlockPalette.defaults().withSource(BlockPalette.Source.CUSTOM)
                            .withCustom(List.of(Items.DEEPSLATE_BRICKS, Items.STONE_BRICKS, Items.MOSSY_STONE_BRICKS, Items.OAK_PLANKS, Items.GRASS_BLOCK))
                            .withPattern(PalettePattern.NOISY_GRADIENT).withBand(2));
                    PaletteClientState.setEnabled(true);
                }),
                new Design("floor", ShapeParams.defaults(ShapeType.FLOOR), -1),
                new Design("frustum", ShapeParams.defaults(ShapeType.FRUSTUM).withSize(10).with("sides", 6).with("height", 14).withHollow(true), -1),
                new Design("roof", ShapeParams.defaults(ShapeType.ROOF).with("roof_style", 3).with("overhang", 1), -1),
                new Design("roof-gable", ShapeParams.defaults(ShapeType.ROOF).with("roof_style", 0).with("overhang", 1), -1),
                new Design("roof-hip", ShapeParams.defaults(ShapeType.ROOF).with("roof_style", 1).with("overhang", 1).with("ridge_length", 3), -1),
                new Design("roof-shed", ShapeParams.defaults(ShapeType.ROOF).with("roof_style", 2).with("overhang", 1), -1),
                new Design("text", ShapeParams.defaults(ShapeType.TEXT).withSchematic("Hello builders|Second line"), -1),
                new Design("schematic", ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(SCHEMATIC), -1),
                // Ctrl+F opens the library (its tab on narrow screens) and focuses the search box
                new Design("search", gear, -1, screen -> {
                    screen.keyPressed(GLFW.GLFW_KEY_F, 0, GLFW.GLFW_MOD_CONTROL);
                    if (adapter(screen).rootComponent.focusHandler().focused() instanceof TextBoxComponent box) box.text("o");
                }));
        List<Window> windows = List.of(new Window(1920, 1080), new Window(1280, 720), new Window(854, 480));

        SelfTest.Seq seq = new SelfTest.Seq("shape-ui").run(ShapeUiShots::provision);
        int[] savedScale = {0};
        seq.run(() -> savedScale[0] = Minecraft.getInstance().options.guiScale().get());
        // The complex design everywhere; the others at a common size
        for (Window window : windows) {
            for (int scale : new int[]{2, 3, 4, 0}) shot(seq, designs.getFirst(), window, scale);
        }
        for (Design design : designs.subList(1, designs.size())) {
            shot(seq, design, windows.get(0), 3);
            shot(seq, design, windows.get(1), 0);
        }
        // Empty hand and no block chosen: every face is a flat color (regression: mixing flat and textured draws crashed "Not building!")
        seq.onServerRun(p -> p.getInventory().clearContent()).waitTicks(10).run(() -> {
            PaletteClientState.setEnabled(false);
            Minecraft mc = Minecraft.getInstance();
            mc.getWindow().setWindowed(1920, 1080);
            mc.options.guiScale().set(3);
            mc.resizeDisplay();
            ShapeClientState.setActive(ShapeParams.defaults(ShapeType.PYRAMID).withSize(12));
            mc.setScreen(new ShapeGeneratorScreen());
        }).waitTicks(10).check("shape-ui-empty-hand", () ->
                Minecraft.getInstance().screen instanceof ShapeGeneratorScreen ? List.of() : List.of("shape generator closed (crash?)"));
        // The Block Palette screen: its own 3D preview must show the real blocks too
        for (Window window : List.of(windows.get(0), windows.get(1))) {
            int scale = window.width() >= 1920 ? 3 : 0;
            String name = "palette-screen-" + window.width() + "x" + window.height();
            seq.run(() -> {
                Minecraft mc = Minecraft.getInstance();
                mc.getWindow().setWindowed(window.width(), window.height());
                mc.options.guiScale().set(scale);
                mc.resizeDisplay();
                PaletteClientState.setPalette(BlockPalette.defaults().withSource(BlockPalette.Source.CUSTOM)
                        .withCustom(List.of(Items.DEEPSLATE_BRICKS, Items.STONE_BRICKS, Items.MOSSY_STONE_BRICKS, Items.OAK_PLANKS, Items.GRASS_BLOCK))
                        .withPattern(PalettePattern.NOISY_GRADIENT).withBand(2));
                PaletteClientState.setEnabled(true);
                mc.setScreen(new io.github.watdafawx.shapewright.screen.PaletteScreen(null));
            }).waitTicks(10).check(name, () -> Minecraft.getInstance().screen instanceof io.github.watdafawx.shapewright.screen.PaletteScreen
                    ? List.of() : List.of("palette screen closed"));
        }
        // Same screen, previewing the selected shape (not the test room): the path that draws the shape with the palette
        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            mc.getWindow().setWindowed(1920, 1080);
            mc.options.guiScale().set(3);
            mc.resizeDisplay();
            ShapeClientState.setActive(ShapeParams.defaults(ShapeType.PYRAMID).withSize(14));
            var screen = new io.github.watdafawx.shapewright.screen.PaletteScreen(null);
            mc.setScreen(screen);
            screen.showAdvanced();
            pressButton(adapter(screen).rootComponent, I18n.get("shapewright.screen.palette_scene_room"));
        }).waitTicks(10).check("palette-screen-shape-1920x1080", () -> {
            Minecraft mc = Minecraft.getInstance();
            if (!(mc.screen instanceof io.github.watdafawx.shapewright.screen.PaletteScreen screen)) return List.of("palette screen closed");
            return hasButton(adapter(screen).rootComponent, I18n.get("shapewright.screen.palette_scene_shape"))
                    ? List.of() : List.of("preview did not switch to the selected shape");
        });
        // The shape list scrolled to its end must show its last row whole
        for (int[] res : new int[][] {{1920, 1080, 3}, {1920, 1080, 2}, {1280, 720, 0}}) {
            seq.run(() -> {
                Minecraft mc = Minecraft.getInstance();
                mc.getWindow().setWindowed(res[0], res[1]);
                mc.options.guiScale().set(res[2]);
                mc.resizeDisplay();
                ShapeClientState.setActive(ShapeParams.defaults(ShapeType.PYRAMID).withSize(14));
                mc.setScreen(new ShapeGeneratorScreen());
            }).waitTicks(6).run(() -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.screen instanceof ShapeGeneratorScreen s) for (int i = 0; i < 60; i++) s.mouseScrolled(20, s.height / 2.0, 0, -1);
            }).waitTicks(20).check("shape-list-end-" + res[0] + "x" + res[1] + "-s" + res[2], () -> {
                Minecraft mc = Minecraft.getInstance();
                if (!(mc.screen instanceof ShapeGeneratorScreen s)) return List.of("screen not open");
                List<String> issues = new ArrayList<>();
                sidebarEnd(adapter(s).rootComponent, issues);
                return issues;
            });
        }
        // The radial menu shows the selected shape's name and a preview in Shape mode
        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            mc.getWindow().setWindowed(1280, 720);
            mc.options.guiScale().set(0);
            mc.resizeDisplay();
            ShapeClientState.setActive(gear);
            io.github.watdafawx.shapewright.buildmode.BuildModes.CLIENT.setBuildMode(io.github.watdafawx.shapewright.buildmode.BuildModeEnum.SHAPE);
            io.github.watdafawx.shapewright.screen.RadialMenu.keepOpen = true;
            mc.setScreen(io.github.watdafawx.shapewright.screen.RadialMenu.instance);
        }).waitTicks(8).check("shape-radial-1280x720", () ->
                Minecraft.getInstance().screen instanceof io.github.watdafawx.shapewright.screen.RadialMenu ? List.of() : List.of("radial menu closed"));
        return seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            io.github.watdafawx.shapewright.screen.RadialMenu.keepOpen = false;
            mc.setScreen(null);
            PaletteClientState.setEnabled(false);
            ShapeClientState.deleteTemplate(LONG_TEMPLATE);
            ShapeClientState.deleteTemplate("Tower");
            mc.options.guiScale().set(savedScale[0]);
            mc.resizeDisplay();
        });
    }

    private static void shot(SelfTest.Seq seq, Design design, Window window, int scale) {
        String name = "shape-ui-" + design.name() + "-" + window.width() + "x" + window.height() + "-s" + (scale == 0 ? "auto" : scale);
        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            mc.getWindow().setWindowed(window.width(), window.height());
            mc.options.guiScale().set(scale);
            mc.resizeDisplay();
            ShapeClientState.setActive(design.params());
            ShapeGeneratorScreen screen = new ShapeGeneratorScreen();
            mc.setScreen(screen);
            if (design.editing() >= 0) screen.editPart(design.editing());
            design.then().accept(screen);
        }).waitTicks(6).check(name, () -> layoutIssues(design));
    }

    /** A schematic to show, and templates (one with a long name) for the sidebar. */
    private static void provision() {
        Map<Cell, BlockState> blocks = new HashMap<>();
        for (int x = 0; x < 6; x++) for (int y = 0; y < 4; y++) blocks.put(new Cell(x, y, 0), Blocks.STONE_BRICKS.defaultBlockState());
        try {
            Path file = SchematicLibrary.FOLDERS.getFirst().resolve(SCHEMATIC + ".schem");
            SchematicWriter.write(file, blocks);
        } catch (java.io.IOException e) {
            SelfTest.fail("shape-ui", "couldn't write the test schematic: " + e);
        }
        ShapeClientState.saveTemplate(new ShapeClientState.Template(LONG_TEMPLATE, ShapeParams.defaults(ShapeType.ARCH)));
        ShapeClientState.saveTemplate(new ShapeClientState.Template("Tower", ShapeParams.defaults(ShapeType.TOWER)));
    }

    // ---- layout check ----

    private static List<String> layoutIssues(Design design) {
        Minecraft mc = Minecraft.getInstance();
        List<String> issues = new ArrayList<>();
        if (!(mc.screen instanceof ShapeGeneratorScreen screen)) return List.of("screen not open");
        walk(adapter(screen).rootComponent, null, mc, screen.width, screen.height, issues);
        if (design.name().equals("search") && !(adapter(screen).rootComponent.focusHandler().focused() instanceof TextBoxComponent)) {
            issues.add("Ctrl+F did not focus the search box");
        }
        return issues;
    }

    /** {@code clip}: the nearest scroll area, whose content may run past the screen. */
    private static void walk(io.wispforest.owo.ui.core.Component c, ScrollContainer<?> clip, Minecraft mc, int sw, int sh, List<String> issues) {
        if (c.width() <= 0 || c.height() <= 0) return;
        String what = describe(c);
        if (clip == null && (c.x() < 0 || c.y() < 0 || c.x() + c.width() > sw || c.y() + c.height() > sh)) {
            issues.add("off screen: " + what);
        }
        if (clip != null && (c.x() < clip.x() || c.x() + c.width() > clip.x() + clip.width())) {
            issues.add("wider than its scroll area: " + what);
        }
        if (c instanceof AbstractButton b && !io.github.watdafawx.shapewright.screen.Ui.iconOnly(b)
                && mc.font.width(b.getMessage()) + 6 > b.getWidth()) {
            issues.add("button text does not fit: " + what);
        }
        if (c instanceof LabelComponent && c.parent() != null) {
            var p = c.parent();
            if (c.x() + c.width() > p.x() + p.width() + 1) issues.add("label runs out of its row: " + what);
        }
        if (c instanceof ParentComponent parent) {
            ScrollContainer<?> inner = c instanceof ScrollContainer<?> s ? s : clip;
            for (var child : parent.children()) walk(child, inner, mc, sw, sh, issues);
        }
    }

    /** The leftmost scroll area is the shape list: its last row has to end inside it. */
    private static boolean sidebarEnd(io.wispforest.owo.ui.core.Component c, List<String> issues) {
        if (c instanceof ScrollContainer<?> sc && sc.x() < 200 && sc.children().size() == 1
                && sc.children().get(0) instanceof ParentComponent list && !list.children().isEmpty()) {
            var last = list.children().get(list.children().size() - 1);
            int bottom = last.y() + last.height(), clipBottom = sc.y() + sc.height();
            issues.add((bottom <= clipBottom ? "info: " : "cut off: ") + "last row " + describe(last) + " bottom " + bottom
                    + ", scroll area " + sc.y() + ".." + clipBottom + ", rows " + list.children().size()
                    + ", list " + list.y() + " h" + list.height() + " bottom " + (list.y() + list.height())
                    + ", padding " + sc.padding().get().vertical() + ", " + scrollState(sc));
            if (bottom <= clipBottom) issues.clear();
            return true;
        }
        if (c instanceof ParentComponent p) for (var child : p.children()) if (sidebarEnd(child, issues)) return true;
        return false;
    }

    private static String scrollState(ScrollContainer<?> sc) {
        try {
            StringBuilder sb = new StringBuilder();
            for (String f : new String[] {"scrollOffset", "currentScrollPosition", "maxScroll", "scrollStep", "childSize"}) {
                var field = ScrollContainer.class.getDeclaredField(f);
                field.setAccessible(true);
                sb.append(f).append('=').append(field.get(sc)).append(' ');
            }
            return sb.toString().trim();
        } catch (ReflectiveOperationException e) {
            return "state unreadable: " + e;
        }
    }


    // ---- gizmo, centering and Add-part menu ----

    private static Object field(Object target, String name) {
        try {
            var f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(target);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static int[] partOffset(ShapeGeneratorScreen screen, int index) {
        Part part = ((ShapeParams) field(screen, "params")).parts().get(index);
        return new int[]{part.x(), part.y(), part.z()};
    }

    /** Drags a gizmo arrow and the middle in the 3D preview, centers a part, opens the Add-part menu. */
    static SelfTest.Seq gizmoScenario() {
        ShapeParams torus = ShapeParams.defaults(ShapeType.TORUS).withSize(20).withParts(List.of(
                new Part(ShapeParams.defaults(ShapeType.PRISM).withSize(3), Operation.UNITE, 7, 5, -9)));
        SelfTest.Seq seq = new SelfTest.Seq("gizmo-ui");
        int[] before = new int[3], hit = new int[3]; // hit: x, y, handle
        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            mc.getWindow().setWindowed(1920, 1080);
            mc.options.guiScale().set(3);
            mc.resizeDisplay();
            ShapeClientState.setActive(torus);
            ShapeGeneratorScreen screen = new ShapeGeneratorScreen();
            mc.setScreen(screen);
            screen.editPart(0);
        }).waitTicks(15).check("gizmo-part-selected", () -> Minecraft.getInstance().screen instanceof ShapeGeneratorScreen
                ? List.of() : List.of("screen not open"));
        // Find an arrow by scanning the preview with the same picking the mouse uses, then drag it
        for (int axis = 0; axis < 3; axis++) {
            int want = axis;
            seq.run(() -> {
                Minecraft mc = Minecraft.getInstance();
                ShapeGeneratorScreen screen = (ShapeGeneratorScreen) mc.screen;
                var preview = (io.github.watdafawx.shapewright.screen.ShapePreview) field(screen, "preview");
                System.arraycopy(partOffset(screen, 0), 0, before, 0, 3);
                hit[2] = -1;
                double scale = mc.getWindow().getGuiScale();
                outer:
                for (int py = 0; py < screen.height; py += 2) {
                    for (int px = 0; px < screen.width; px += 2) {
                        if (preview.pickGizmo(px, py) == want) { hit[0] = px; hit[1] = py; hit[2] = want; break outer; }
                    }
                }
                if (hit[2] < 0) return;
                boolean clicked = screen.mouseClicked(hit[0], hit[1], 0);
                boolean dragged = false;
                for (int i = 1; i <= 20; i++) dragged |= screen.mouseDragged(hit[0] + i * 3, hit[1] + (want == 1 ? -i * 3 : i), 0, 3, want == 1 ? -3 : 1);
                SelfTest.log("gizmo axis " + want + ": at " + hit[0] + "," + hit[1] + " pick=" + preview.pickGizmo(hit[0], hit[1])
                        + " clicked=" + clicked + " dragged=" + dragged + " focused=" + screen.getFocused()
                        + " scale=" + preview.lastScale + " offset " + java.util.Arrays.toString(before) + " -> " + java.util.Arrays.toString(partOffset(screen, 0)));
                screen.mouseReleased(hit[0] + 60, hit[1], 0);
            }).waitTicks(6).check("gizmo-drag-axis-" + "xyz".charAt(axis), () -> {
                if (hit[2] < 0) return List.of("gizmo handle not found in the preview");
                int[] now = partOffset((ShapeGeneratorScreen) Minecraft.getInstance().screen, 0);
                List<String> issues = new ArrayList<>();
                if (java.util.Arrays.equals(before, now)) issues.add("dragging the arrow did not move the part");
                for (int a = 0; a < 3; a++) if (a != want && now[a] != before[a]) issues.add("moved off the axis: " + java.util.Arrays.toString(before) + " -> " + java.util.Arrays.toString(now));
                return issues;
            });
        }
        // Center in main
        seq.run(() -> pressButton(adapter((ShapeGeneratorScreen) Minecraft.getInstance().screen).rootComponent,
                I18n.get("shapewright.screen.center_all"))).waitTicks(8).check("center-in-main", () -> {
            ShapeGeneratorScreen screen = (ShapeGeneratorScreen) Minecraft.getInstance().screen;
            int[] now = partOffset(screen, 0);
            ShapeParams params = (ShapeParams) field(screen, "params");
            int[] want = io.github.watdafawx.shapewright.shape.ShapeGenerator.centeredOffset(params, 0, SchematicLibrary::cells);
            return java.util.Arrays.equals(now, want) ? List.of() : List.of("offset " + java.util.Arrays.toString(now) + " is not centered " + java.util.Arrays.toString(want));
        });
        // Add-part menu: every entry must be on screen
        seq.run(() -> {
            ShapeGeneratorScreen screen = (ShapeGeneratorScreen) Minecraft.getInstance().screen;
            var add = adapter(screen).rootComponent.childById(io.wispforest.owo.ui.core.Component.class, "shape-add-part");
            if (add == null) return;
            int x = add.x() + add.width() / 2, y = add.y() + add.height() / 2;
            screen.mouseClicked(x, y, 0);
            screen.mouseReleased(x, y, 0);
            SelfTest.log("add-part clicked, root children now " + adapter(screen).rootComponent.children().size());
        }).waitTicks(8).check("add-part-menu", () -> {
            ShapeGeneratorScreen screen = (ShapeGeneratorScreen) Minecraft.getInstance().screen;
            List<String> issues = new ArrayList<>();
            var root = adapter(screen).rootComponent;
            int rootKids = root.children().size();
            boolean opened = false;
            for (var kid : root.children()) {
                SelfTest.log("add-part-menu: root child " + describe(kid) + " z=" + kid.zIndex());
                if (kid.zIndex() >= 299) opened = true;
            }
            if (!opened) issues.add("the Add-part menu did not open (root has " + rootKids + " children)");
            menuOnScreen(root, screen.width, screen.height, issues);
            return issues;
        });
        return seq.run(() -> Minecraft.getInstance().setScreen(null));
    }

    /** Clicks the component with this id on the screen that is open. */
    static void clickById(String id) {
        var screen = (io.wispforest.owo.ui.base.BaseOwoScreen<?>) Minecraft.getInstance().screen;
        var control = adapter(screen).rootComponent.childById(io.wispforest.owo.ui.core.Component.class, id);
        if (control == null) throw new IllegalStateException("No " + id);
        int x = control.x() + control.width() / 2, y = control.y() + control.height() / 2;
        screen.mouseClicked(x, y, 0);
        screen.mouseReleased(x, y, 0);
    }

    static void libraryControl(String id, boolean click) {
        var mc = Minecraft.getInstance();
        var screen = (ShapeGeneratorScreen) mc.screen;
        var control = adapter(screen).rootComponent.childById(io.wispforest.owo.ui.core.Component.class, id);
        if (control == null) throw new IllegalStateException("Library control missing: " + id);
        int x = control.x() + control.width() / 2, y = control.y() + control.height() / 2;
        if (click) {
            screen.mouseClicked(x, y, 0);
            screen.mouseReleased(x, y, 0);
        } else {
            double scale = mc.getWindow().getGuiScale();
            GLFW.glfwSetCursorPos(mc.getWindow().getWindow(), x * scale, y * scale);
        }
    }

    static List<String> librarySearchProblems() {
        var screen = (ShapeGeneratorScreen) Minecraft.getInstance().screen;
        return adapter(screen).rootComponent.focusHandler().focused() instanceof TextBoxComponent
                ? List.of() : List.of("Ctrl+F did not reopen and focus library search");
    }

    static void checkResize(SelfTest.Seq seq) {
        ShapeParams[] before = new ShapeParams[1];
        seq.run(() -> {
            var screen = (ShapeGeneratorScreen) Minecraft.getInstance().screen;
            var preview = (io.github.watdafawx.shapewright.screen.ShapePreview) field(screen, "preview");
            before[0] = (ShapeParams) field(screen, "params");
            for (int y = 0; y < screen.height; y += 2) {
                for (int x = 0; x < screen.width; x += 2) {
                    int id = preview.pickResize(x, y);
                    if (id < 0) continue;
                    var h = preview.resizeHandles.get(id);
                    if (h.axis() != 1 || !h.high()) continue;
                    screen.mouseClicked(x, y, 0);
                    for (int d = 4; d <= 32; d += 4) screen.mouseDragged(x, y - d, 0, 0, -4);
                    screen.mouseReleased(x, y - 32, 0);
                    return;
                }
            }
        }).waitTicks(5).check("shape-height-drag", () -> {
            var after = (ShapeParams) field(Minecraft.getInstance().screen, "params");
            return after.equals(before[0]) ? List.of("Dragging the upper handle did not resize the tower") : List.of();
        }).run(() -> Minecraft.getInstance().screen.keyPressed(GLFW.GLFW_KEY_Z, 0, GLFW.GLFW_MOD_CONTROL))
                .waitTicks(4).check("shape-height-undo", () -> before[0].equals(field(Minecraft.getInstance().screen, "params"))
                        ? List.of() : List.of("One undo did not restore the tower"));
    }

    private static void logButtons(io.wispforest.owo.ui.core.Component c, String filter) {
        if (c instanceof AbstractButton b && b.getMessage().getString().toLowerCase().contains(filter))
            SelfTest.log("button \"" + b.getMessage().getString() + "\" at " + b.getX() + "," + b.getY() + " active=" + b.active);
        if (c instanceof ParentComponent p) for (var child : p.children()) logButtons(child, filter);
    }

    /** Any floating menu (a dropdown or the column menu) whose box leaves the screen. */
    private static void menuOnScreen(io.wispforest.owo.ui.core.Component c, int sw, int sh, List<String> issues) {
        if (c instanceof io.wispforest.owo.ui.component.DropdownComponent d
                && (d.y() < 0 || d.y() + d.height() > sh || d.x() < 0 || d.x() + d.width() > sw)) {
            issues.add("menu leaves the screen: " + describe(d) + " screen " + sw + "x" + sh);
        }
        if (c instanceof AbstractButton b && b.getMessage().getString().equals(I18n.get(ShapeType.EQUATION.getNameKey()))
                && (b.getY() + b.getHeight() > sh)) {
            issues.add("last menu entry below the screen: " + describe((io.wispforest.owo.ui.core.Component) (Object) b));
        }
        if (c instanceof ParentComponent p) for (var child : p.children()) menuOnScreen(child, sw, sh, issues);
    }

    private static String describe(io.wispforest.owo.ui.core.Component c) {
        String text = c instanceof AbstractButton b ? " \"" + b.getMessage().getString() + "\""
                : c instanceof LabelComponent l ? " \"" + l.text().getString() + "\"" : "";
        return c.getClass().getSimpleName() + text + " at " + c.x() + "," + c.y() + " " + c.width() + "x" + c.height();
    }

    private static boolean hasButton(io.wispforest.owo.ui.core.Component c, String text) {
        if (c instanceof AbstractButton b && b.getMessage().getString().equals(text)) return true;
        if (c instanceof ParentComponent p) for (var child : p.children()) if (hasButton(child, text)) return true;
        return false;
    }

    private static void pressButton(io.wispforest.owo.ui.core.Component c, String text) {
        if (c instanceof AbstractButton b && b.getMessage().getString().equals(text)) { b.onPress(); return; }
        if (c instanceof ParentComponent p) for (var child : List.copyOf(p.children())) pressButton(child, text);
    }

    private static OwoUIAdapter<?> adapter(BaseOwoScreen<?> screen) {
        try {
            var field = BaseOwoScreen.class.getDeclaredField("uiAdapter");
            field.setAccessible(true);
            return (OwoUIAdapter<?>) field.get(screen);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }
}
