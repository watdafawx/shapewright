package io.github.watdafawx.shapewright;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitBackdrop;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.client.gui.DroneStationScreen;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;
import io.github.watdafawx.foxui.KitButton;
import io.github.watdafawx.foxui.KitDisplayMenu;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import io.github.watdafawx.shapewright.client.kit.KitWorld;
import io.github.watdafawx.shapewright.screen.AnchorViewScreen;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.screen.ClientConfigScreen;
import io.github.watdafawx.shapewright.screen.EquationStudioScreen;
import io.github.watdafawx.shapewright.screen.FloorDesignerScreen;
import io.github.watdafawx.shapewright.screen.MaterialsScreen;
import io.github.watdafawx.shapewright.screen.ModifiersScreen;
import io.github.watdafawx.shapewright.screen.PaletteScreen;
import io.github.watdafawx.shapewright.screen.PixelArtScreen;
import io.github.watdafawx.shapewright.screen.RadialMenu;
import io.github.watdafawx.shapewright.screen.SchematicLibraryScreen;
import io.github.watdafawx.shapewright.screen.ServerConfigScreen;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.screen.UndoHistoryScreen;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Widget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.screen;

/**
 * Every Shapewright screen on the gui kit: it has the display cog inside the screen, the cog opens its popover, Light and Dark
 * both switch the look (and the screen is photographed in each), a GUI scale step changes the window scale and leaves the screen
 * rebuilt with the popover back, and after each of those nothing is off the screen or has a label cut short.
 *
 * <p>{@code -Pebonly=kit-screens} runs it; {@code KIT_SCREENS=modifiers,palette} (comma separated names) narrows it.
 */
final class KitScreensTest {
    private static final String NAME = "kit-screens";

    /** A screen to open, by the name its pictures carry. */
    private record Entry(String name, Supplier<Screen> make) {}

    private static final BlockPos STATION = new BlockPos(9300, -60, 9300);

    /** Every check and picture is made in a 1920x1080 window, the size the screens are judged at. */
    private static void to1080p() {
        var w = mc().getWindow();
        if (w.getWidth() != 1920 || w.getHeight() != 1080) w.setWindowed(1920, 1080);
    }

    /** The Drone Station screens (and the station they need) only exist with AE2 in the game. */
    private static boolean ae2() {
        return net.neoforged.fml.ModList.get().isLoaded("ae2");
    }

    private KitScreensTest() {}

    private static List<Entry> entries() {
        Map<Item, Integer> needed = new LinkedHashMap<>();
        needed.put(Items.OAK_PLANKS, 64);
        needed.put(Items.STONE_BRICKS, 128);
        needed.put(Items.GLASS, 12);
        needed.put(Items.GOLD_BLOCK, 5);
        List<Entry> all = new ArrayList<>();
        all.add(new Entry("modifiers", ModifiersScreen::new));
        all.add(new Entry("client-config", ClientConfigScreen::new));
        all.add(new Entry("server-config", ServerConfigScreen::new));
        all.add(new Entry("shape-generator", ShapeGeneratorScreen::new));
        all.add(new Entry("palette", () -> new PaletteScreen(null)));
        all.add(new Entry("undo-history", UndoHistoryScreen::new));
        all.add(new Entry("anchor-view", AnchorViewScreen::new));
        all.add(new Entry("equation-studio", () -> new EquationStudioScreen(null,
                io.github.watdafawx.shapewright.shape.ShapeParams.defaults(io.github.watdafawx.shapewright.shape.ShapeType.values()[0]), p -> {})));
        all.add(new Entry("floor-designer", () -> new FloorDesignerScreen(null, s -> {})));
        all.add(new Entry("materials", () -> new MaterialsScreen(null, needed)));
        all.add(new Entry("pixel-art", () -> new PixelArtScreen(null, s -> {})));
        all.add(new Entry("schematic-library", () -> new SchematicLibraryScreen(null, "", s -> {})));
        all.add(new Entry("themed-rooms", () -> new io.github.watdafawx.shapewright.screen.ThemedRoomsScreen(null, (p, n) -> {})));
        all.add(new Entry("block-picker", () -> new BlockPickerScreen(null, net.minecraft.network.chat.Component.literal("Pick"), i -> {})));
        all.add(new Entry("radial-menu", () -> {
            RadialMenu.keepOpen = true; // it closes itself once its key is not held
            return RadialMenu.instance;
        }));
        if (ae2()) {
            all.add(new Entry("drone-station", () -> new DroneStationScreen(STATION)));
            all.add(new Entry("drone-station-materials", () -> {
                DroneStationScreen s = new DroneStationScreen(STATION);
                s.openMaterialsTab();
                return s;
            }));
        }
        String only = System.getenv("KIT_SCREENS");
        if (only != null && !only.isBlank()) {
            List<String> names = List.of(only.split(","));
            all.removeIf(e -> !names.contains(e.name()));
        }
        return all;
    }

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq(NAME);
        int[] saved = {0};
        seq.run(() -> {
            saved[0] = mc().options.guiScale().get();
            to1080p();
            mc().options.guiScale().set(3);
            mc().resizeDisplay();
            mc().getToasts().clear();
            mc().gui.getChat().clearMessages(false);
            KitTheme.setMode(GuiKitTheme.Mode.LIGHT);
        }).waitTicks(10);

        // A creative player at the test spot; with AE2, a Drone Station holding a schematic beside them
        java.nio.file.Path[] fixtures = {null};
        seq.onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.setGameMode(GameType.CREATIVE);
            p.teleportTo(p.serverLevel(), STATION.getX() + 0.5, STATION.getY() + 1, STATION.getZ() - 3.5, 0, 0);
        }).waitTicks(40);
        if (ae2()) {
            seq.run(() -> {
                fixtures[0] = mc().gameDirectory.toPath().resolve("eb-kit-station-test");
                try {
                    DronePickerTest.writeFixtures(fixtures[0]);
                } catch (java.io.IOException ex) {
                    throw new RuntimeException(ex);
                }
                SchematicLibrary.setExtraFolders(List.of(fixtures[0]));
            }).onServerRun(p -> {
                var level = p.serverLevel();
                level.setBlockAndUpdate(STATION, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                var be = (DroneStationBlockEntity) level.getBlockEntity(STATION);
                try {
                    be.replaceBlueprint("DroneHut.schem", java.nio.file.Files.readAllBytes(fixtures[0].resolve("Village/DroneHut.schem")));
                } catch (java.io.IOException ex) {
                    throw new RuntimeException(ex);
                }
            }).waitUntil(() -> mc().level != null && mc().level.getBlockEntity(STATION) instanceof DroneStationBlockEntity b
                    && b.getBlueprint() != null, 400, "the client never got the station's schematic");
        }

        for (Entry e : entries()) addEntry(seq, e, 0);

        // The World Editor and its list windows need the editor open over a selection
        seq.onServerRun(p -> {
            var level = p.serverLevel();
            for (int dx = 0; dx < 6; dx++) for (int dz = 0; dz < 6; dz++) {
                level.setBlockAndUpdate(STATION.offset(4 + dx, -1, dz), net.minecraft.world.level.block.Blocks.STONE_BRICKS.defaultBlockState());
                level.setBlockAndUpdate(STATION.offset(4 + dx, 0, dz), net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState());
            }
        }).waitTicks(10).run(() -> {
            io.github.watdafawx.shapewright.editor.client.EditorSession.select(
                    new io.github.watdafawx.shapewright.editor.BlockBox(STATION.offset(4, -1, 0), STATION.offset(9, 0, 5)));
            io.github.watdafawx.shapewright.editor.client.EditorSession.open();
        }).waitTicks(15);
        addEntry(seq, new Entry("world-editor", () -> null), 1);
        for (String which : List.of("analyze", "biome", "operations"))
            addEntry(seq, new Entry("editor-" + which, () -> io.github.watdafawx.shapewright.editor.client.EditorSession.listForTest(which)), 2);
        seq.run(() -> io.github.watdafawx.shapewright.editor.client.EditorSession.close());

        // Our screens hide the HUD; another mod's Fox UI screen keeps it
        seq.onServerRun(p -> p.setGameMode(GameType.SURVIVAL)).waitTicks(5)
                .run(() -> mc().setScreen(new ModifiersScreen())).waitTicks(8)
                .check("hud-hidden-own-screen", () -> KitWorld.hidesHud(screen()) ? List.of() : List.of("the HUD is drawn behind our own screen"))
                .waitTicks(8)
                .run(() -> mc().setScreen(new io.github.watdafawx.kitprobe.ForeignKitScreen())).waitTicks(8)
                .check("hud-kept-foreign-screen", () -> {
                    List<String> f = new ArrayList<>();
                    if (KitWorld.hidesHud(screen())) f.add("the HUD is hidden behind another mod's Fox UI screen");
                    if (KitWorld.blurs(screen())) f.add("the world is blurred behind another mod's Fox UI screen");
                    return f;
                }).waitTicks(8)
                .run(() -> mc().setScreen(null));

        seq.run(() -> {
            KitTheme.setMode(GuiKitTheme.Mode.AUTO);
            RadialMenu.keepOpen = false;
            mc().options.guiScale().set(saved[0]);
            mc().resizeDisplay();
        });
        return seq;
    }

    /** {@code leave}: 0 closes to the game, 1 stays, 2 goes back a screen (the editor under a list window). */
    private static void addEntry(SelfTest.Seq seq, Entry e, int leave) {
        seq.run(() -> {
                to1080p();
                mc().resizeDisplay();
                Screen made = e.make().get();
                if (made != null && made != mc().screen) mc().setScreen(made);
            }).waitTicks(15)
                    .check(e.name() + "-has-the-cog", () -> cogProblems(e.name()))
                    .run(() -> press(false, false)).waitTicks(4)
                    .check(e.name() + "-cog-opens-popover", () -> popoverProblems())
                    .run(() -> pickTheme(0)).waitTicks(6)
                    .check(e.name() + "-light", () -> themeProblems(false, e.name()))
                    .run(() -> pickTheme(1)).waitTicks(6)
                    .check(e.name() + "-dark", () -> themeProblems(true, e.name()))
                    .run(() -> setScale(2)).waitTicks(12)
                    .check(e.name() + "-scale-1x", () -> scaleProblems(1, e.name()))
                    .run(() -> setScale(3)).waitTicks(12)
                    .check(e.name() + "-scale-2x", () -> scaleProblems(2, e.name()))
                    .run(() -> setScale(0)).waitTicks(12)
                    .run(() -> pickTheme(1)).waitTicks(4)
                    .run(() -> {
                        KitDisplayMenu m = menu();
                        if (m != null && m.popover.isOpen()) m.popover.close();
                    }).waitTicks(4)
                    .check(e.name() + "-dark-closed", () -> fitProblems(e.name()))
                    .run(() -> pickTheme(0)).waitTicks(4)
                    .run(() -> {
                        KitDisplayMenu m = menu();
                        if (m != null && m.popover.isOpen()) m.popover.close();
                    }).waitTicks(4)
                    .check(e.name() + "-light-closed", () -> fitProblems(e.name()));
        seq.run(() -> {
                    KitTheme.setMode(GuiKitTheme.Mode.LIGHT);
                    KitTheme.setGlass(true);
                }).waitTicks(6)
                .check(e.name() + "-light-glass", () -> glassProblems(e.name()))
                .run(() -> KitTheme.setMode(GuiKitTheme.Mode.DARK)).waitTicks(6)
                .check(e.name() + "-dark-glass", () -> glassProblems(e.name()))
                .run(() -> KitTheme.setGlass(false)).waitTicks(4);
        if (System.getenv("KIT_VARIANTS") != null) {
            List<String> examples = switch (e.name()) {
                case "palette" -> List.of("basic", "advanced", "locked", "similar", "survival", "favorites");
                case "shape-generator" -> List.of("basic", "advanced", "starters", "resize", "favorites", "parts");
                case "floor-designer" -> List.of("room", "corridor", "even", "wall", "ceiling", "wall3d", "ceiling3d", "paint", "pinned", "advanced");
                default -> List.of();
            };
            if (e.name().equals("palette")) seq.onServerRun(p -> {
                for (var item : List.of(net.minecraft.world.item.Items.STONE_BRICKS, net.minecraft.world.item.Items.IRON_BLOCK,
                        net.minecraft.world.item.Items.SMOOTH_STONE, net.minecraft.world.item.Items.POLISHED_ANDESITE,
                        net.minecraft.world.item.Items.DEEPSLATE_BRICKS, net.minecraft.world.item.Items.SEA_LANTERN))
                    p.getInventory().add(new net.minecraft.world.item.ItemStack(item, 64));
            }).waitTicks(8).run(() -> {
                mc().getToasts().clear();
                org.lwjgl.glfw.GLFW.glfwSetCursorPos(mc().getWindow().getWindow(), 4, 4);
            });
            for (String example : examples) {
                seq.run(() -> {
                    switch (mc().screen) {
                        case PaletteScreen s -> s.devShowcasePalette(example);
                        case ShapeGeneratorScreen s -> s.devShowcaseGenerator(example);
                        case FloorDesignerScreen s -> s.devShowcaseSurface(example);
                        default -> throw new IllegalStateException("Expected " + e.name());
                    }
                }).waitTicks(10).check(e.name() + "-example-" + example, () -> fitProblems(e.name()));
                if (example.equals("resize")) ShapeUiShots.checkResize(seq);
            }
            if (e.name().equals("shape-generator")) {
                for (int scale : new int[]{3, 2}) {
                    seq.run(() -> {
                        mc().options.guiScale().set(scale);
                        mc().resizeDisplay();
                    }).waitTicks(5).run(() -> ((ShapeGeneratorScreen) mc().screen).devShowcaseGenerator("basic"))
                            .waitTicks(6);
                    for (String layout : List.of("grid", "list", "collapsed")) {
                        seq.run(() -> ShapeUiShots.libraryControl(layout.equals("collapsed") ? "library-toggle" : "library-view", true))
                                .waitTicks(8).check("library-" + layout + "-" + scale, () -> fitProblems(e.name()));
                    }
                    seq.run(() -> mc().screen.keyPressed(org.lwjgl.glfw.GLFW.GLFW_KEY_F, 0, org.lwjgl.glfw.GLFW.GLFW_MOD_CONTROL))
                            .waitTicks(4).check("library-search-" + scale, ShapeUiShots::librarySearchProblems)
                            .run(() -> ShapeUiShots.libraryControl("type:PYRAMID", false))
                            .waitTicks(15).check("library-hover-" + scale, () -> fitProblems(e.name()))
                            .run(() -> org.lwjgl.glfw.GLFW.glfwSetCursorPos(mc().getWindow().getWindow(), 4, 4));
                }
            }
            if (e.name().equals("palette")) {
                String[][] expected = new String[1][];
                seq.run(() -> {
                    mc().getWindow().setWindowed(1200, 720);
                    mc().options.guiScale().set(2);
                    mc().resizeDisplay();
                }).waitTicks(10).check("palette-compact", () -> fitProblems("palette"))
                        .run(() -> { to1080p(); mc().resizeDisplay(); }).waitTicks(10)
                        .run(() -> expected[0] = ((PaletteScreen) mc().screen).devSendToDesigner())
                        .waitTicks(10).check("palette-to-designer", () ->
                                mc().screen instanceof FloorDesignerScreen f && java.util.Arrays.equals(expected[0], f.currentSlotBlocks())
                                        ? fitProblems("floor-designer") : List.of("Designer did not receive the five mapped blocks"))
                        .run(() -> KitInputTest.click(widgets(mc().screen).stream().filter(w -> w.getMessage().getString().equals(
                                net.minecraft.network.chat.Component.translatable("shapewright.floor_designer.use").getString()))
                                .findFirst().orElseThrow()))
                        .waitTicks(10).check("palette-designer-use", () -> {
                            var active = io.github.watdafawx.shapewright.shape.ShapeClientState.getActive();
                            List<String> bad = new ArrayList<>();
                            if (mc().screen != null) bad.add("Still on " + mc().screen);
                            if (active.type() != io.github.watdafawx.shapewright.shape.ShapeType.SCHEMATIC) bad.add("Active shape is " + active.type());
                            else {
                                var folder = io.github.watdafawx.shapewright.shape.SurfaceDesigns.folder();
                                if (SchematicLibrary.cells(active.schematic()).isEmpty()) bad.add("No blocks in " + active.schematic());
                                try {
                                    java.nio.file.Files.deleteIfExists(folder.resolve(active.schematic() + ".schem"));
                                    java.nio.file.Files.deleteIfExists(folder.resolve(active.schematic() + ".surface.json"));
                                } catch (java.io.IOException ex) {
                                    bad.add("Cannot clean up: " + ex);
                                }
                            }
                            if (io.github.watdafawx.shapewright.buildmode.BuildModes.CLIENT.getBuildMode()
                                    != io.github.watdafawx.shapewright.buildmode.BuildModeEnum.SHAPE) bad.add("Not in Shape mode");
                            return bad;
                        });
            }
        }
        if (e.name().equals("floor-designer")) {
            var FD = io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig.defaults();
            seq.run(() -> {
                        if (mc().screen instanceof FloorDesignerScreen f) {
                            f.devShowcase(new io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig(
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle.PARQUET,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle.DOUBLE_PINSTRIPE,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle.COMPASS,
                                    false), 31, 31, 101L);
                        }
                    }).waitTicks(6)
                    .check("floor-ex-parquet-compass", () -> fitProblems(e.name()))
                    .run(() -> {
                        if (mc().screen instanceof FloorDesignerScreen f) {
                            f.devShowcase(new io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig(
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle.HERRINGBONE,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle.CORNER_BOSSES,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle.OCTAGON,
                                    true), 33, 33, 202L);
                        }
                    }).waitTicks(6)
                    .check("floor-ex-herringbone-octagon", () -> fitProblems(e.name()))
                    .run(() -> {
                        if (mc().screen instanceof FloorDesignerScreen f) {
                            f.devShowcase(new io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig(
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle.DIAGONAL_TILE,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle.INSET_BORDER,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle.DIAMOND,
                                    true), 29, 29, 303L);
                        }
                    }).waitTicks(6)
                    .check("floor-ex-diagonal-diamond", () -> fitProblems(e.name()))
                    .run(() -> {
                        if (mc().screen instanceof FloorDesignerScreen f) {
                            f.devShowcase(new io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig(
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle.GRADIENT,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle.RUNNER,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle.MEDALLION,
                                    true), 45, 25, 404L);
                        }
                    }).waitTicks(6)
                    .check("floor-ex-gradient-hall", () -> fitProblems(e.name()))
                    .run(() -> {
                        if (mc().screen instanceof FloorDesignerScreen f) {
                            f.devShowcase(new io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig(
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle.TUMBLING_BLOCK,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle.INSET_BORDER,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle.NONE,
                                    false), 33, 33, 505L);
                        }
                    }).waitTicks(6)
                    .check("floor-ex-tumbling-cubes", () -> fitProblems(e.name()))
                    .run(() -> {
                        if (mc().screen instanceof FloorDesignerScreen f) {
                            f.devShowcase(new io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig(
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle.PLAIN,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle.GREEK_KEY,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle.MEDALLION,
                                    true), 35, 35, 606L);
                        }
                    }).waitTicks(6)
                    .check("floor-ex-greek-key", () -> fitProblems(e.name()))
                    .run(() -> {
                        if (mc().screen instanceof FloorDesignerScreen f) {
                            f.devShowcase(new io.github.watdafawx.shapewright.shape.FloorDesigner.ComposerConfig(
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FieldStyle.OCTAGON_DOT,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FrameStyle.DOUBLE_PINSTRIPE,
                                    io.github.watdafawx.shapewright.shape.FloorDesigner.FocalStyle.NONE,
                                    true), 31, 31, 707L);
                        }
                    }).waitTicks(6)
                    .check("floor-ex-octagon-dot", () -> fitProblems(e.name()));
        }
        seq.run(() -> {
                        if (leave == 0) mc().setScreen(null);
                        else if (leave == 2 && mc().screen != null) mc().screen.onClose();
                    }).waitTicks(4);
    }

    // ---- driving ----

    private static KitDisplayMenu menu() {
        return ShapeKit.POPOVERS.menu(screen());
    }

    private static void setScale(int step) {
        KitDisplayMenu m = menu();
        if (m != null) m.devSetScaleStep(step);
    }

    private static void press(boolean ctrl, boolean shift) {
        KitDisplayMenu m = menu();
        if (m != null) m.press(ctrl, shift);
    }

    /** Clicks Light (0) or Dark (1) in the popover with the mouse, as a player would. */
    private static void pickTheme(int which) {
        KitDisplayMenu m = menu();
        if (m == null) return;
        if (!m.popover.isOpen()) m.press(false, false);
        KitButton b = m.devThemeButtons().get(which);
        ShapeKit.POPOVERS.click(screen(), b.getX() + b.getWidth() / 2.0, b.getY() + b.getHeight() / 2.0);
    }

    // ---- checks ----

    private static List<String> cogProblems(String name) {
        List<String> f = new ArrayList<>();
        Screen s = screen();
        if (s == null) return List.of("no screen is open");
        if (!(s instanceof KitScaled)) f.add(s.getClass().getSimpleName() + " is not KitScaled");
        KitDisplayMenu m = menu();
        if (m == null) return List.of("no display cog was built");
        KitIconButton cog = m.devTrigger();
        if (cog == null) return List.of("the cog has no trigger");
        if (!widgets(s).contains(cog)) f.add("the cog is not one of the screen's widgets");
        if (!cog.visible) f.add("the cog is hidden");
        if (cog.getX() < 0 || cog.getY() < 0 || cog.getX() + cog.getWidth() > s.width || cog.getY() + cog.getHeight() > s.height)
            f.add("the cog is off the screen at " + cog.getX() + "," + cog.getY());
        // Top right: in the right half and the top third of the screen
        if (cog.getX() < s.width / 2 || cog.getY() > s.height / 3) f.add("the cog is not top right: " + cog.getX() + "," + cog.getY());
        f.addAll(fitProblems(name));
        return f;
    }

    private static List<String> popoverProblems() {
        Screen s = screen();
        KitDisplayMenu m = menu();
        if (m == null) return List.of("no cog");
        List<String> f = new ArrayList<>();
        if (!m.popover.isOpen()) return List.of("the popover did not open");
        var p = m.popover;
        if (p.getX() < 0 || p.getY() < 0 || p.getX() + p.getWidth() > s.width || p.getY() + p.getHeight() > s.height)
            f.add("the popover is off the screen");
        if (ShapeKit.POPOVERS.open(s) != p) f.add("the popovers do not route to the popover");
        return f;
    }

    private static List<String> themeProblems(boolean dark, String name) {
        List<String> f = new ArrayList<>();
        GuiKitTheme t = KitTheme.get();
        if (t.dark != dark) f.add("the theme is " + (t.dark ? "dark" : "light") + ", not " + (dark ? "dark" : "light"));
        KitDisplayMenu m = menu();
        if (m == null || !m.popover.isOpen()) f.add("the popover closed when the theme changed");
        f.addAll(fitProblems(name));
        return f;
    }

    private static List<String> scaleProblems(int scale, String name) {
        List<String> f = new ArrayList<>();
        double got = mc().getWindow().getGuiScale();
        if (got != scale) f.add("the window GUI scale is " + got + ", not " + scale);
        KitDisplayMenu m = menu();
        if (m == null) return List.of("the cog is gone after the scale change");
        if (!m.popover.isOpen()) f.add("the popover did not reopen on the rebuilt screen");
        f.addAll(cogProblemsLight());
        f.addAll(fitProblems(name));
        return f;
    }

    private static List<String> cogProblemsLight() {
        Screen s = screen();
        KitDisplayMenu m = menu();
        if (m == null || m.devTrigger() == null) return List.of("no cog");
        KitIconButton cog = m.devTrigger();
        return widgets(s).contains(cog) && cog.getX() + cog.getWidth() <= s.width ? List.of() : List.of("the cog is not in the rebuilt screen");
    }

    /**
     * An icon button (the cog) overlaps no other widget, and the controls beside it in the header sit at its height: same top, same
     * height, so a header's tabs, search, buttons, cog and close line up.
     */
    private static List<String> iconButtonProblems(Screen s) {
        List<String> f = new ArrayList<>();
        var all = widgets(s).stream().filter(w -> w.visible && w.getWidth() > 0 && w.getHeight() > 0 && !Boolean.TRUE.equals(SKIP.get(w))).toList();
        for (AbstractWidget a : all) {
            if (!(a instanceof KitIconButton)) continue;
            if (a.getWidth() < 15 || a.getHeight() < 15) f.add("icon button " + a.getWidth() + "x" + a.getHeight() + " is smaller than 15 px");
            for (AbstractWidget b : all) {
                if (a == b) continue;
                if (a.getX() < b.getX() + b.getWidth() && b.getX() < a.getX() + a.getWidth()
                        && a.getY() < b.getY() + b.getHeight() && b.getY() < a.getY() + a.getHeight()) {
                    f.add("icon button at " + a.getX() + "," + a.getY() + " " + a.getWidth() + "x" + a.getHeight() + " overlaps "
                            + b.getClass().getSimpleName() + " \"" + b.getMessage().getString() + "\" at " + b.getX() + "," + b.getY()
                            + " " + b.getWidth() + "x" + b.getHeight());
                }
                // A header neighbour: its middle is inside the cog's rows and it is to the cog's left
                int mid = b.getY() + b.getHeight() / 2;
                boolean beside = mid >= a.getY() && mid < a.getY() + a.getHeight() && b.getX() + b.getWidth() <= a.getX() + 1;
                if (beside && (b.getY() != a.getY() || b.getHeight() != a.getHeight()) && !(b instanceof net.minecraft.client.gui.components.EditBox && false)) {
                    f.add("header control " + b.getClass().getSimpleName() + " \"" + b.getMessage().getString() + "\" at " + b.getX() + "," + b.getY()
                            + " " + b.getWidth() + "x" + b.getHeight() + " is not level with the cog (" + a.getY() + ", " + a.getHeight() + ")");
                }
                // a search box ends at least 4 px before the cog
                if (b instanceof net.minecraft.client.gui.components.EditBox && mid >= a.getY() && mid < a.getY() + a.getHeight()
                        && b.getX() < a.getX() && a.getX() - (b.getX() + b.getWidth()) < 4)
                    f.add("the field at " + b.getX() + " ends " + (a.getX() - (b.getX() + b.getWidth())) + " px before the cog (needs 4)");
            }
        }
        return f;
    }

    /** Nothing off the screen, and no label cut short. */
    /** Frosted Glass is on, the last frame blurred the world exactly when this screen asks for it, and everything still fits. */
    private static List<String> glassProblems(String name) {
        List<String> f = new ArrayList<>(fitProblems(name));
        Screen s = screen();
        if (s == null) return f;
        if (!KitTheme.glass()) f.add("Frosted Glass is not on");
        if (KitBackdrop.isBlurred() != KitWorld.blurs(s)) f.add("world blurred: " + KitBackdrop.isBlurred() + ", wanted: " + KitWorld.blurs(s));
        if (!KitWorld.hidesHud(s)) f.add("the HUD is drawn behind " + s.getClass().getSimpleName());
        return f;
    }

    private static List<String> fitProblems(String name) {
        List<String> f = new ArrayList<>();
        Screen s = screen();
        if (s == null) return f;
        var font = Minecraft.getInstance().font;
        for (AbstractWidget w : widgets(s)) {
            if (!w.visible || w.getWidth() <= 0 || w.getHeight() <= 0) continue;
            if (Boolean.TRUE.equals(SKIP.get(w))) continue;
            String label = w.getMessage().getString();
            // The server config scrolls: what is below the fold is clipped, not lost
            if (name.equals("server-config") && w.getY() + w.getHeight() > s.height) continue;
            boolean off = w.getX() < -1 || w.getY() < -1 || w.getX() + w.getWidth() > s.width + 1 || w.getY() + w.getHeight() > s.height + 1;
            if (off && !(w instanceof net.minecraft.client.gui.components.EditBox && w.getWidth() > s.width)) {
                f.add(w.getClass().getSimpleName() + " \"" + label + "\" is off the screen at " + w.getX() + "," + w.getY()
                        + " size " + w.getWidth() + "x" + w.getHeight() + " on " + s.width + "x" + s.height);
            }
            if (w instanceof AbstractButton && !(w instanceof KitIconButton) && !label.isBlank() && w.getWidth() > 20
                    && font.width(label) > w.getWidth() - 4) {
                f.add("label \"" + label + "\" is cut short (" + font.width(label) + " px in " + w.getWidth() + ")");
            }
        }
        f.addAll(iconButtonProblems(s));
        return f;
    }

    /** Widgets under a scroll container are laid out past its edge on purpose. */
    private static final Map<AbstractWidget, Boolean> SKIP = new IdentityHashMap<>();

    /** Every widget on the screen: the plain children and everything in its layout. */
    static List<AbstractWidget> widgets(Screen s) {
        SKIP.clear();
        List<AbstractWidget> out = new ArrayList<>();
        for (GuiEventListener c : s.children()) {
            if (c instanceof AbstractWidget w) out.add(w);
            if (c instanceof LayoutView v) walk(v.root(), out, false);
        }
        return out;
    }

    /** The node of that id in the screen's Fox UI layout, or null. */
    static Node node(Screen s, String id) {
        for (GuiEventListener c : s.children()) {
            if (c instanceof LayoutView v) {
                v.layout();
                Node found = find(v.root(), id);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Node find(Node at, String id) {
        if (id.equals(at.id())) return at;
        for (Node child : at.children()) {
            Node found = find(child, id);
            if (found != null) return found;
        }
        return null;
    }

    /** The widgets in a Fox UI layout. */
    private static void walk(Node at, List<AbstractWidget> out, boolean scrolled) {
        if (at instanceof Widget<?> w) {
            out.add(w.widget());
            if (scrolled) SKIP.put(w.widget(), true);
        }
        for (Node child : at.children()) walk(child, out, scrolled || at instanceof Scroll);
    }
}
