package io.github.watdafawx.shapewright;

import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.screen.FloorDesignerScreen;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.ShapeGenerator;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.utilities.BlockSet;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Dev-only in-game selftest harness (NeoForge 1.21.1, singleplayer).
 *
 * <p>The integrated server shares the client's JVM, so after each step the harness snapshots the
 * client <em>and</em> the server and diffs them. A desync ("ghost item") is a client value that
 * disagrees with the server and <em>stays</em> that way - checks re-run once after a short wait so
 * packets in flight don't count. Every check also screenshots, for what only eyes can judge.
 *
 * <p>Modes:
 * <ul>
 *   <li>Unattended: gradle run with {@code -Deb.selftest=auto} (see the skill's gradle
 *   snippet). Deletes and recreates a flat scratch world "{@value #WORLD}", runs {@link #suite},
 *   writes {@code run/eb-selftest.txt}, screenshots to
 *   {@code run/screenshots/eb-selftest-NN-name.png}, quits.</li>
 *   <li>Manual: {@code /ebselftest} in any world runs {@link #manualSuite} - keep that one
 *   non-destructive, it runs in a real save.</li>
 * </ul>
 * Never registered in production ({@link FMLEnvironment#production}).
 */
@EventBusSubscriber(modid = "shapewright", value = Dist.CLIENT)
public final class SelfTest {

    private static final Logger LOG = LogUtils.getLogger();
    private static final String PREFIX = "eb";
    private static final String WORLD = "eb-selftest";
    private static final boolean AUTO = !System.getProperty(PREFIX + ".selftest", "").isEmpty();

    /** Ticks to let a change settle before checking, and extra ticks before the one re-check. */
    static final int SETTLE = 40;
    static final int RECHECK = 20;
    /** Ticks before a screenshot, so the render has caught up with the state. */
    static final int SHOT_DELAY = 8;

    private SelfTest() {}

    // =============================================================================================
    // SCENARIOS - edit these. Each scenario is a Seq of steps; steps run one per tick at most.
    // =============================================================================================

    /** Runs in the throwaway scratch world: free to wipe and provision the player. */
    private static void suite(List<Seq> out) {
        out.add(floorAnchorScenario());
        out.add(roofWorldScenario());
        out.add(smoothFitScenario());
        out.add(scrollGestureScenario());
        out.add(pointedToolsScenario());
        out.add(previewLooksScenario());
        out.add(turnedSchematicScenario());
        out.add(exportNamesScenario());
        out.add(materialsNoItemScenario());
        out.add(ShapeMissingTest.scenario());
        out.add(CropShots.scenario());
        out.add(CropShots.sliceScenario());
        out.add(CropShots.missingScenario());
        out.add(bigGhostScenario());
        if (!ConnectedPreviewTest.kinds().isEmpty()) out.add(ConnectedPreviewTest.scenario());
        out.add(clearInsideScenario());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(Ae2CraftTest.scenario());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2") && DroneHologramTest.present()) out.add(DroneHologramTest.scenario());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DronePickerTest.scenario());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneReplaceTest.scenario());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneReplaceTest.conflictsScenario());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) {
            out.add(DroneWandTest.scenario());
            if (net.neoforged.fml.ModList.get().isLoaded("curios")) {
                out.add(DroneArrayTest.scenario());
                out.add(DroneArrayTest.jobScenario());
                out.add(DroneArrayTest.awayScenario());
                if ("drone-array-video".equals(System.getProperty("eb.selftest.only", "")))
                    out.add(DroneArrayTest.videoScenario());
            }
        }
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneFluidsTest.scenario());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneFluidsTest.entities());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneFluidsTest.keep());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneFluidsTest.edges());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneFluidsTest.leaks());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneFluidsTest.speed());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(DroneFluidsTest.edgesRaised());
        if (net.neoforged.fml.ModList.get().isLoaded("create") && net.neoforged.fml.ModList.get().isLoaded("jei"))
            out.add(MaterialsExportTest.scenario());
        if (io.github.watdafawx.shapewright.compat.FramedCompat.isAvailable()) {
            out.add(framedCamoScenario());
            out.add(framedSlopeScenario());
        }
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(LivingShowcase.scenario());
        if (net.neoforged.fml.ModList.get().isLoaded("ae2")) out.add(LivingShowcase.looksScenario());
        out.add(ShapeUiShots.scenario());
        out.add(ShapeUiShots.gizmoScenario());
        out.add(surfaceDesignerScenario());
        out.add(surfaceBuildScenario());
        out.add(schematicLibraryScenario());
        out.add(equationStudioScenario());
        out.add(shardRingScenario());
        out.add(hugeOutlineScenario());
        out.add(BigBuildTest.animated());
        out.add(BigBuildTest.huge());
        out.add(BigBuildTest.confirmBreak());
        out.add(BigBuildTest.tooBig());
        out.add(WebBridgeTest.scenario());
        out.add(ReadmeShots.scenario());
        out.add(AnchorUxTest.scenario());
        out.add(CopyPasteTest.scenario());
        out.add(WorldEditorTest.scenario());
        out.add(PaintEditorTest.scenario());
        out.add(StepsEditorTest.scenario());
        out.add(OpsEditorTest.scenario());
        out.add(BlockListTest.scenario());
        if (net.neoforged.fml.ModList.get().isLoaded("create")) out.add(ThemedRoomsTest.scenario());
        // Long: only when asked for by name
        if (System.getProperty("eb.selftest.only", "").contains("themed-gallery")) out.add(ThemedRoomsTest.gallery());
        out.add(KitScreensTest.scenario());
        out.add(KitInputTest.scenario());
        out.add(UndoHistoryTest.scenario());
        out.add(LayoutScreensTest.equation());
        out.add(LayoutScreensTest.anchor());
        out.add(LayoutScreensTest.resize());
        out.add(LayoutScreensTest.palette());
        out.add(LayoutScreensTest.floor());
        out.add(EditorGotoTest.scenario());
        out.add(SculptEditorTest.scenario());
        out.add(EntitiesEditorTest.scenario());
        out.add(ViewEditorTest.scenario());
        out.add(SchematicEditorTest.scenario());
        out.add(ReadmeShots.looksScenario());
        if (GhostBridgeTest.present()) out.add(GhostBridgeTest.scenario());
        // EB_SELFTEST_ONLY=shape-ui (comma separated) runs just those scenarios, for quick iteration
        String env = System.getenv("EB_SELFTEST_ONLY");
        String only = env != null && !env.isBlank() ? env : System.getProperty("eb.selftest.only");
        if (only != null && !only.isBlank()) out.removeIf(s -> !List.of(only.split(",")).contains(s.name));
        // Scenarios read the world a moment after building, so builds are not animated here; BigBuildTest
        // switches that on for itself
        if (!out.isEmpty()) out.getFirst().steps.addFirst(() -> {
            io.github.watdafawx.shapewright.config.ServerConfig.INSTANCE.animateBuilds = false;
            return true;
        });
    }

    /** Runs in the player's real world via the command: never destroy anything here. */
    private static void manualSuite(List<Seq> out) {
        out.add(new Seq("manual-ghost-scan").check("client-matches-server", SelfTest::ghostDiff));
    }

    // ---- SCHEMATIC LIBRARY screen ---------------------------------------------------------------------

    /** A picture of {@code w x h} pixels with a diagonal gradient between two colors, written as PNG or JPG. */
    private static void writePicture(Path file, int w, int h, int from, int to) throws IOException {
        boolean jpg = file.getFileName().toString().endsWith(".jpg");
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float t = (x + y) / (float) (w + h - 2);
                int rgb = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int a = (from >> shift) & 0xFF, b = (to >> shift) & 0xFF;
                    rgb |= ((int) (a + (b - a) * t) & 0xFF) << shift;
                }
                img.setRGB(x, y, rgb);
            }
        }
        javax.imageio.ImageIO.write(img, jpg ? "jpg" : "png", file.toFile());
    }

    private static void writeLibraryFixtures(Path dir) throws IOException {
        Map<io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell, net.minecraft.world.level.block.state.BlockState> tower = new LinkedHashMap<>();
        for (int y = 0; y < 6; y++) tower.put(new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(0, y, 0), Blocks.STONE.defaultBlockState());
        Files.createDirectories(dir.resolve("Alpha"));
        Files.createDirectories(dir.resolve("Beta"));
        io.github.watdafawx.shapewright.shape.SchematicWriter.write(dir.resolve("Alpha/Tower.schem"), tower);
        io.github.watdafawx.shapewright.shape.SchematicWriter.write(dir.resolve("Alpha/Hut.schem"), tower);
        io.github.watdafawx.shapewright.shape.SchematicWriter.write(dir.resolve("Beta/Barn.nbt"), tower);
        io.github.watdafawx.shapewright.shape.SchematicWriter.write(dir.resolve("Loose.schem"), tower);
        writePicture(dir.resolve("Alpha/Tower.png"), 400, 300, 0x2E86DE, 0xF1C40F); // bigger than 128: must be shrunk
        writePicture(dir.resolve("Alpha/Hut.jpg"), 200, 200, 0xC0392B, 0x27AE60);  // the JPG path
    }

    /**
     * The schematic library screen over synthetic schematics with pictures (a PNG and a JPG in one folder, one
     * folder without pictures, one loose file): the cards and pictures show, a typed search narrows the list, and
     * a double click returns the clicked card's name and closes the screen, releasing every picture texture.
     */
    private static Seq schematicLibraryScenario() {
        Seq seq = new Seq("schematic-library");
        Path[] dir = {null};
        String[] picked = {null};
        int[] savedScale = {0};
        io.github.watdafawx.shapewright.screen.SchematicLibraryScreen[] ref = {null};
        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            savedScale[0] = mc.options.guiScale().get();
            mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            mc.getToasts().clear();
            mc.getWindow().setWindowed(1920, 1080);
            mc.options.guiScale().set(2);
            mc.resizeDisplay();
            dir[0] = mc.gameDirectory.toPath().resolve("eb-schematic-library-test");
            try {
                writeLibraryFixtures(dir[0]);
            } catch (IOException e) {
                fail("schematic-library", "cannot write fixtures: " + e);
                return;
            }
            io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of(dir[0]));
            ref[0] = new io.github.watdafawx.shapewright.screen.SchematicLibraryScreen(null, "Alpha/Hut", name -> picked[0] = name);
            mc.setScreen(ref[0]);
        }).waitUntil(() -> ref[0] != null && ref[0].loadedPreviews() >= 4, 200, "the four preview pictures never loaded")
          .check("library-open", () -> {
                List<String> f = new ArrayList<>();
                // other schematics may sit in the run directory's own folders: look at ours only
                var names = ref[0].shownNames().stream().filter(n -> n.startsWith("Alpha/") || n.startsWith("Beta/") || n.equals("Loose")).toList();
                if (!names.equals(List.of("Alpha/Hut","Alpha/Tower", "Beta/Barn.nbt", "Loose"))) f.add("listed " + names);
                if (!"Alpha/Hut".equals(ref[0].selectedName())) f.add("preselected " + ref[0].selectedName());
                if (ref[0].loadedPreviews() < 4) f.add("loaded previews " + ref[0].loadedPreviews());
                return f;
          })
          .run(() -> {
                for (char c : "tow".toCharArray()) ref[0].charTyped(c, 0);
          })
          .waitTicks(2)
          .check("library-search", () -> {
                var names = ref[0].shownNames();
                return names.equals(List.of("Alpha/Tower")) ? List.of() : List.of("search 'tow' listed " + names);
          })
          .run(() -> {
                int[] at = ref[0].cardCenter(0);
                ref[0].mouseClicked(at[0], at[1], 0);
          })
          .check("library-selected", () -> "Alpha/Tower".equals(ref[0].selectedName())
                  ? List.of() : List.of("selected " + ref[0].selectedName()))
          .run(() -> {
                int[] at = ref[0].cardCenter(0);
                ref[0].mouseClicked(at[0], at[1], 0); // second click within the double-click time
          })
          .waitTicks(2)
          .check("library-picked", () -> {
                List<String> f = new ArrayList<>();
                if (!"Alpha/Tower".equals(picked[0])) f.add("callback got " + picked[0]);
                if (Minecraft.getInstance().screen == ref[0]) f.add("screen did not close");
                if (ref[0].loadedPreviews() != 0) f.add(ref[0].loadedPreviews() + " preview textures not released");
                return f;
          })
          .run(() -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.guiScale().set(savedScale[0]);
                mc.resizeDisplay();
                io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of());
                if (dir[0] != null && Files.exists(dir[0])) {
                    try (Stream<Path> walk = Files.walk(dir[0])) {
                        walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                    } catch (IOException e) {
                        LOG.error("selftest: couldn't delete the library fixtures", e);
                    }
                }
          });
        return seq;
    }

    // ---- EQUATION STUDIO ------------------------------------------------------------------------------

    private static Seq equationStudioScenario() {
        Seq seq = new Seq("equation-studio");
        int[] savedScale = {0};
        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            savedScale[0] = mc.options.guiScale().get();
            mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            mc.getToasts().clear();
            mc.getWindow().setWindowed(1920, 1080);
            mc.options.guiScale().set(3);
            mc.resizeDisplay();
            ShapeClientState.setActive(ShapeParams.defaults(ShapeType.EQUATION));
            mc.setScreen(new io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen());
        }).waitTicks(SHOT_DELAY + 6).check("equation-generator", () ->
                Minecraft.getInstance().screen instanceof io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen
                        ? List.of() : List.of("ShapeGeneratorScreen did not open"));

        seq.run(() -> {
            ShapeParams init = ShapeParams.defaults(ShapeType.EQUATION);
            Minecraft.getInstance().setScreen(new io.github.watdafawx.shapewright.screen.EquationStudioScreen(null, init, p -> {}));
        }).waitTicks(SHOT_DELAY + 6).check("equation-studio-2d", () ->
                Minecraft.getInstance().screen instanceof io.github.watdafawx.shapewright.screen.EquationStudioScreen
                        ? List.of() : List.of("EquationStudioScreen (2D) did not open"));

        seq.run(() -> {
            var ripple = io.github.watdafawx.shapewright.shape.EquationPresets.ALL.stream()
                    .filter(p -> p.id().equals("ripple")).findFirst().orElseThrow();
            ShapeParams init = ripple.applyTo(ShapeParams.defaults(ShapeType.EQUATION));
            Minecraft.getInstance().setScreen(new io.github.watdafawx.shapewright.screen.EquationStudioScreen(null, init, p -> {}));
        }).waitTicks(SHOT_DELAY + 6).check("equation-studio-3d", () ->
                Minecraft.getInstance().screen instanceof io.github.watdafawx.shapewright.screen.EquationStudioScreen
                        ? List.of() : List.of("EquationStudioScreen (3D) did not open"));

        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            mc.setScreen(null);
            mc.options.guiScale().set(savedScale[0]);
            mc.resizeDisplay();
        });
        return seq;
    }

    // ---- SHARD RING + volume presets ------------------------------------------------------------------

    /** Studio shots of the volume presets, then the Shard Ring locked in the world and seen from above and from the side. */
    private static Seq shardRingScenario() {
        Seq seq = new Seq("shard-ring");
        int[] savedScale = {0};
        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            savedScale[0] = mc.options.guiScale().get();
            mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            mc.getToasts().clear();
            mc.getWindow().setWindowed(1920, 1080);
            mc.options.guiScale().set(3);
            mc.resizeDisplay();
        });
        for (String id : List.of("crescent_shard", "ring_band", "crystal_cage")) {
            seq.run(() -> {
                var preset = io.github.watdafawx.shapewright.shape.EquationPresets.ALL.stream()
                        .filter(p -> p.id().equals(id)).findFirst().orElseThrow();
                ShapeParams init = preset.applyTo(ShapeParams.defaults(ShapeType.EQUATION));
                Minecraft.getInstance().setScreen(new io.github.watdafawx.shapewright.screen.EquationStudioScreen(null, init, p -> {}));
            }).waitTicks(SHOT_DELAY + 10).check("shard-studio-" + id, () ->
                    Minecraft.getInstance().screen instanceof io.github.watdafawx.shapewright.screen.EquationStudioScreen
                            ? List.of() : List.of("studio did not open for " + id));
        }
        seq.run(() -> {
            ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SHARD_RING));
            Minecraft.getInstance().setScreen(new io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen());
        }).waitTicks(SHOT_DELAY + 6).check("shard-ring-generator", () ->
                Minecraft.getInstance().screen instanceof io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen
                        ? List.of() : List.of("generator did not open"));
        seq.run(() -> ((io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen) Minecraft.getInstance().screen)
                .setPreviewView(io.github.watdafawx.shapewright.screen.ShapePreview.View.TOP))
          .waitTicks(SHOT_DELAY + 6).check("shard-ring-generator-top", () -> List.of());
        seq.run(() -> {
            Minecraft mc = Minecraft.getInstance();
            mc.setScreen(null);
            mc.options.guiScale().set(savedScale[0]);
            mc.resizeDisplay();
        });
        // In the world: look straight down, then from the side, at the locked ring
        seq.onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.OBSIDIAN, 64));
                    p.teleportTo(1000.5, -60, 0.5);
                    p.setNoGravity(true);
                })
                .waitTicks(30)
                .run(() -> {
                    Minecraft.getInstance().player.setXRot(90);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SHARD_RING));
                })
                .waitTicks(SETTLE)
                .run(BuildPipelineClient::togglePreviewLock)
                .check("shard-ring-world-locked", () -> {
                    BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
                    if (!BuildPipelineClient.previewLocked || blocks == null) return List.of("preview did not lock");
                    log("shard-ring: " + blocks.validCount() + " blocks");
                    return blocks.validCount() > 200 ? List.of() : List.of("too few blocks: " + blocks.validCount());
                })
                .onServerRun(p -> p.teleportTo(1000.5, -40, 60.5))
                .waitTicks(SETTLE)
                .run(() -> Minecraft.getInstance().player.setXRot(35))
                .waitTicks(SETTLE)
                .check("shard-ring-world-side", () -> List.of())
                .run(BuildPipelineClient::togglePreviewLock);
        return seq;
    }

    /**
     * A big shape (a 147 x 147 torus, ~20k blocks) locked in the world: the outline must keep the frame rate up,
     * and the locked-preview HUD (title, tool bar, hint) must be readable. Logs the fps; the shot shows the HUD.
     */
    /** True when Iris is loaded and a shader pack is rendering (reflection: no compile dependency on Iris). */
    private static String shadersInUse() {
        if (!net.neoforged.fml.ModList.get().isLoaded("iris")) return "iris mod not loaded";
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi", true, Thread.currentThread().getContextClassLoader());
            Object inst = api.getMethod("getInstance").invoke(null);
            return String.valueOf(api.getMethod("isShaderPackInUse").invoke(inst));
        } catch (ReflectiveOperationException | LinkageError e) {
            return "no iris (" + e.getClass().getSimpleName() + ")";
        }
    }

    /** A 108,000 block lattice (every block outside) as a big world preview: all of it made, and drawn within the frame budget. */
    private static Seq bigGhostScenario() {
        int[][] stats = {null};
        int[] fps = {0};
        return new Seq("big-ghost")
                .onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                    p.teleportTo(p.serverLevel(), 400.5, -60, 400.5, 0, 90);
                    p.setNoGravity(true);
                })
                .waitTicks(20)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    Path folder = mc.gameDirectory.toPath().resolve("eb-big-ghost");
                    Map<io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell, net.minecraft.world.level.block.state.BlockState> blocks = new java.util.HashMap<>();
                    net.minecraft.world.level.block.state.BlockState[] kinds = {Blocks.STONE_BRICKS.defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState(),
                            Blocks.GOLD_BLOCK.defaultBlockState(), Blocks.OAK_PLANKS.defaultBlockState()};
                    for (int x = 0; x < 60; x++) for (int y = 0; y < 60; y++) for (int z = 0; z < 60; z++) {
                        if ((x + y + z) % 2 == 0) blocks.put(new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(x, y, z), kinds[(x / 8 + y / 8 + z / 8) % kinds.length]);
                    }
                    try {
                        io.github.watdafawx.shapewright.shape.SchematicWriter.write(folder.resolve("EbBig.schem"), blocks);
                    } catch (java.io.IOException e) {
                        fail("big-ghost", "cannot write the fixture: " + e);
                    }
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of(folder));
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.refresh();
                    mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
                    mc.getToasts().clear();
                    mc.getWindow().setWindowed(1920, 1080);
                    mc.options.guiScale().set(3);
                    mc.resizeDisplay();
                    mc.player.setXRot(90);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("EbBig"));
                })
                .waitTicks(SETTLE)
                .run(BuildPipelineClient::togglePreviewLock)
                .waitTicks(SETTLE)
                // Back off and up, looking at the whole lattice
                .onServerRun(p -> p.teleportTo(p.serverLevel(), 400.5, -20, 520.5, 180, 12))
                .run(() -> {
                    Minecraft.getInstance().player.setYRot(180);
                    Minecraft.getInstance().player.setXRot(12);
                })
                .waitUntil(() -> {
                    int[] s = io.github.watdafawx.shapewright.render.BlockPreviewRenderer.bigStats();
                    return s != null && s[2] == 1;
                }, 1200, "the big preview never finished its blocks")
                .waitTicks(120)
                .run(() -> {
                    stats[0] = io.github.watdafawx.shapewright.render.BlockPreviewRenderer.bigStats();
                    fps[0] = Minecraft.getInstance().getFps();
                })
                .screenshotStep("big-ghost")
                .check("big-ghost-draws-more-than-before", () -> {
                    int[] s = stats[0];
                    if (s == null) return List.of("no big preview");
                    log("big-ghost: drew " + s[0] + " of " + s[1] + " blocks at " + fps[0] + " fps");
                    if (s[1] < 100_000) return List.of("only " + s[1] + " blocks in the preview");
                    return s[0] > 30_000 ? List.of() : List.of("drew only " + s[0] + " of " + s[1] + " blocks");
                })
                // Frames at 20 per second are slow: the drawn blocks shrink to the floor (30,000)...
                .run(() -> {
                    Minecraft.getInstance().options.enableVsync().set(false);
                    Minecraft.getInstance().options.framerateLimit().set(20);
                })
                .waitTicks(200)
                .run(() -> stats[0] = io.github.watdafawx.shapewright.render.BlockPreviewRenderer.bigStats())
                .screenshotStep("big-ghost-slow")
                .check("big-ghost-shrinks-when-slow", () -> {
                    int[] s = stats[0];
                    log("big-ghost: slow frames, drew " + s[0] + " of " + s[1]);
                    return s[0] < 60_000 ? List.of() : List.of("still drew " + s[0] + " of " + s[1] + " at 20 fps");
                })
                // ...and come back when the frames are quick again
                .run(() -> Minecraft.getInstance().options.framerateLimit().set(260))
                .waitTicks(200)
                .run(() -> stats[0] = io.github.watdafawx.shapewright.render.BlockPreviewRenderer.bigStats())
                .check("big-ghost-grows-when-quick", () -> {
                    int[] s = stats[0];
                    log("big-ghost: quick frames again, drew " + s[0] + " of " + s[1]);
                    return s[0] > 90_000 ? List.of() : List.of("only " + s[0] + " of " + s[1] + " after the frames recovered");
                })
                .run(() -> {
                    BuildPipelineClient.togglePreviewLock();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED);
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of());
                });
    }

    /**
     * Clear inside: a closed 7 x 5 x 7 room whose inside is full of ground. Built with the option on, the ground inside
     * goes (stone, dirt, ore, a log, grass) while a chest in it, ground above the roof and ground outside stay; undo
     * puts the ground back.
     */
    private static Seq clearInsideScenario() {
        BlockPos[] corner = {null};
        return new Seq("clear-inside")
                .onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                    p.teleportTo(p.serverLevel(), 300.5, -60, 300.5, 0, 9);
                })
                .waitTicks(20)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    Path folder = mc.gameDirectory.toPath().resolve("eb-clear-inside");
                    Map<io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell, net.minecraft.world.level.block.state.BlockState> room = new java.util.HashMap<>();
                    for (int x = 0; x < 7; x++) for (int z = 0; z < 7; z++) for (int y = 0; y < 5; y++) {
                        boolean wall = x == 0 || x == 6 || z == 0 || z == 6;
                        if (wall || y == 0 || y == 4) room.put(new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(x, y, z), Blocks.STONE_BRICKS.defaultBlockState());
                    }
                    try {
                        io.github.watdafawx.shapewright.shape.SchematicWriter.write(folder.resolve("EbRoom.schem"), room);
                    } catch (java.io.IOException e) {
                        fail("clear-inside", "cannot write the fixture: " + e);
                    }
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of(folder));
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.refresh();
                    mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
                    mc.getToasts().clear();
                    mc.player.setYRot(0);
                    mc.player.setXRot(9);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("EbRoom")
                            .with(io.github.watdafawx.shapewright.shape.TerrainBlender.CLEAR, 1));
                })
                .waitTicks(40)
                .run(BuildPipelineClient::togglePreviewLock)
                .waitTicks(10)
                .check("room-locked", () -> {
                    BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
                    if (blocks == null || blocks.size() < 100) return List.of("the room did not lock");
                    int x = Integer.MAX_VALUE, y = Integer.MAX_VALUE, z = Integer.MAX_VALUE;
                    for (BlockPos p : blocks.keySet()) { x = Math.min(x, p.getX()); y = Math.min(y, p.getY()); z = Math.min(z, p.getZ()); }
                    corner[0] = new BlockPos(x, y, z);
                    return List.of();
                })
                // Fill the room's inside with ground, put a chest in it, and ground above the roof and outside
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    BlockPos c = corner[0];
                    for (int x = 1; x <= 5; x++) for (int y = 1; y <= 3; y++) for (int z = 1; z <= 5; z++) {
                        var ground = (x + y + z) % 4 == 0 ? Blocks.IRON_ORE : (x + y + z) % 4 == 1 ? Blocks.DIRT : (x + y + z) % 4 == 2 ? Blocks.OAK_LOG : Blocks.STONE;
                        level.setBlockAndUpdate(c.offset(x, y, z), ground.defaultBlockState());
                    }
                    level.setBlockAndUpdate(c.offset(2, 1, 2), Blocks.CHEST.defaultBlockState());
                    level.setBlockAndUpdate(c.offset(3, 5, 3), Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(c.offset(10, 2, 3), Blocks.STONE.defaultBlockState());
                })
                .run(BuildPipelineClient::buildAnchor)
                .waitTicks(100)
                .check("inside-cleared-outside-kept", () -> onServer(p -> {
                    var level = p.serverLevel();
                    BlockPos c = corner[0];
                    List<String> f = new ArrayList<>();
                    int left = 0;
                    for (int x = 1; x <= 5; x++) for (int y = 1; y <= 3; y++) for (int z = 1; z <= 5; z++) {
                        if (x == 2 && y == 1 && z == 2) continue;
                        if (!level.getBlockState(c.offset(x, y, z)).isAir()) left++;
                    }
                    if (left > 0) f.add(left + " blocks of ground are still inside the room");
                    if (!level.getBlockState(c.offset(2, 1, 2)).is(Blocks.CHEST)) f.add("the chest inside was cleared");
                    if (!level.getBlockState(c.offset(3, 5, 3)).is(Blocks.STONE)) f.add("the ground above the roof was cleared");
                    if (!level.getBlockState(c.offset(10, 2, 3)).is(Blocks.STONE)) f.add("the ground outside was cleared");
                    if (!level.getBlockState(c.offset(0, 2, 3)).is(Blocks.STONE_BRICKS)) f.add("the wall was not built");
                    return f;
                }))
                .run(() -> {
                    BuildPipelineClient.clearAnchor();
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of());
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2));
                });
    }

    private static Seq hugeOutlineScenario() {
        Seq seq = new Seq("huge-outline");
        int[] fps = {0, 0};
        seq.onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                    p.teleportTo(2000.5, -60, 0.5);
                    p.setNoGravity(true);
                })
                .waitTicks(30)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
                    mc.getToasts().clear();
                    mc.getWindow().setWindowed(1920, 1080);
                    mc.options.guiScale().set(3);
                    mc.resizeDisplay();
                    mc.player.setXRot(90);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.TORUS).withSize(64).with("tube_radius", 9));
                })
                .waitTicks(SETTLE)
                .run(BuildPipelineClient::togglePreviewLock)
                .waitTicks(SETTLE)
                // Stand on the ring's inner side, looking along it, so a lot of outline is in view
                .onServerRun(p -> p.teleportTo(2000.5, -50, 40.5))
                .waitTicks(SETTLE)
                .run(() -> Minecraft.getInstance().player.setXRot(5))
                .waitTicks(120) // the fps counter updates once a second and the outline range settles
                .run(() -> fps[0] = Minecraft.getInstance().getFps())
                .check("huge-outline-hud", () -> {
                    BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
                    if (!BuildPipelineClient.previewLocked || blocks == null) return List.of("preview did not lock");
                    return List.of();
                })
                // Same view with the build mode off: no locked outline and no live preview, so this is what the
                // frame costs without any of the mod's drawing. (Merely unlocking leaves the live preview running,
                // which regenerates the shape every tick and is a different, bigger cost.)
                .run(() -> {
                    BuildPipelineClient.togglePreviewLock();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED);
                })
                .waitTicks(120)
                .run(() -> fps[1] = Minecraft.getInstance().getFps())
                .check("huge-outline-baseline", () -> {
                    log("huge-outline: shaders in use = " + shadersInUse());
                    log("huge-outline: locked outline " + fps[0] + " fps, mod drawing off " + fps[1] + " fps");
                    return fps[0] >= 30 ? List.of() : List.of("only " + fps[0] + " fps with the huge locked outline");
                });
        return seq;
    }

    // ---- SURFACE DESIGNER (Floor / Wall / Ceiling) ----------------------------------------------------

    private static Seq surfaceDesignerScenario() {
        Seq seq = new Seq("surface-designer");
        io.github.watdafawx.shapewright.screen.FloorDesignerScreen[] ref = {null};
        String[][] beforeMatch = {null};
        seq.run(() -> {
            var screen = new io.github.watdafawx.shapewright.screen.FloorDesignerScreen(
                    null, io.github.watdafawx.shapewright.screen.FloorDesignerScreen.Tab.FLOOR, name -> {});
            ref[0] = screen;
            Minecraft.getInstance().setScreen(screen);
        }).waitTicks(SHOT_DELAY + 6).check("surface-designer-floor", () ->
                Minecraft.getInstance().screen == ref[0]
                        && ref[0].currentTab() == io.github.watdafawx.shapewright.screen.FloorDesignerScreen.Tab.FLOOR
                        ? List.of() : List.of("floor tab not active"))
          .run(() -> ref[0].randomizePalette())
          .waitTicks(SHOT_DELAY + 4).check("surface-designer-random-palette", () -> {
                beforeMatch[0] = ref[0].currentSlotBlocks();
                return beforeMatch[0].length == 5 ? List.of() : List.of("invalid palette");
          })
          .run(() -> {
                ref[0].setSlotLocked(0, true);
                ref[0].setSlotLocked(1, true);
                ref[0].matchLockedPalette();
          })
          .waitTicks(SHOT_DELAY + 4).check("surface-designer-match-locked", () -> {
                String[] after = ref[0].currentSlotBlocks();
                if (!after[0].equals(beforeMatch[0][0]) || !after[1].equals(beforeMatch[0][1])) {
                    return List.of("locked Base/Primary changed");
                }
                return List.of();
          })
          .run(() -> ref[0].selectTab(io.github.watdafawx.shapewright.screen.FloorDesignerScreen.Tab.WALL))
          .waitTicks(SHOT_DELAY + 4).check("surface-designer-wall", () ->
                ref[0].currentTab() == io.github.watdafawx.shapewright.screen.FloorDesignerScreen.Tab.WALL
                        ? List.of() : List.of("wall tab not active"))
          .run(() -> ref[0].selectTab(io.github.watdafawx.shapewright.screen.FloorDesignerScreen.Tab.CEILING))
          .waitTicks(SHOT_DELAY + 4).check("surface-designer-ceiling", () ->
                ref[0].currentTab() == io.github.watdafawx.shapewright.screen.FloorDesignerScreen.Tab.CEILING
                        ? List.of() : List.of("ceiling tab not active"))
          .run(() -> Minecraft.getInstance().setScreen(null));
        return seq;
    }

    /** Check the exported even-sized design, locked preview and placed blocks against the same cells. */
    private static Seq surfaceBuildScenario() {
        var mc = Minecraft.getInstance();
        var folder = mc.gameDirectory.toPath().resolve("eb-surface-build");
        Map<ShapeGenerator.Cell, BlockState> design = new java.util.HashMap<>();
        Map<BlockPos, BlockState> expected = new java.util.HashMap<>();
        return new Seq("surface-build").onServerRun(p -> {
            clearPlayer(p);
            p.setGameMode(GameType.CREATIVE);
            p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
            p.teleportTo(p.serverLevel(), 340.5, -60, 340.5, 0, 9);
        }).waitTicks(20).run(() -> {
            var screen = new FloorDesignerScreen(null, name -> {});
            mc.setScreen(screen);
            screen.devShowcaseSurface("even");
            design.putAll(screen.designBlocks());
        }).waitTicks(8).check("surface-design-cells", () -> design.size() == 192 ? List.of() : List.of("Expected 192 cells, got " + design.size()))
        .run(() -> {
            mc.setScreen(null);
            try {
                SchematicWriter.write(folder.resolve("EbSurface.schem"), design);
            } catch (java.io.IOException e) {
                fail("surface-build", "Cannot export test design: " + e);
            }
            SchematicLibrary.setExtraFolders(List.of(folder));
            SchematicLibrary.refresh();
            mc.player.setYRot(0);
            mc.player.setXRot(9);
            holdStone();
            BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
            ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("EbSurface"));
        }).waitTicks(40).run(BuildPipelineClient::togglePreviewLock).waitTicks(10)
        .check("surface-export-preview", () -> {
            var preview = BuildPipelineClient.getAnchorBlocks();
            if (preview == null || preview.validCount() != design.size()) return List.of("Missing or incomplete preview");
            int[] b = bounds(preview);
            design.forEach((cell, state) -> expected.put(new BlockPos(b[0] + cell.x() + 6, b[1] + cell.y(), b[2] + cell.z() + 8), state));
            for (var entry : preview.validEntries())
                if (expected.get(entry.getKey()) != entry.getValue().blockState) return List.of("Preview differs at " + entry.getKey());
            return List.of();
        }).run(BuildPipelineClient::buildAnchor).waitTicks(80)
        .check("surface-build-world", () -> onServer(p -> {
            if (expected.isEmpty()) return List.of("No expected blocks");
            for (var entry : expected.entrySet())
                if (p.serverLevel().getBlockState(entry.getKey()) != entry.getValue()) return List.of("World differs at " + entry.getKey());
            return List.of();
        })).run(() -> {
            BuildPipelineClient.clearAnchor();
            SchematicLibrary.setExtraFolders(List.of());
            ShapeClientState.setActive(ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2));
        });
    }

    // ---- ROOF and FRUSTUM in the world ----------------------------------------------------------------

    /** Each roof style and a frustum: lock the preview, build it, and the server world must match the preview. */
    private static Seq roofWorldScenario() {
        Seq seq = new Seq("roof-world");
        String[] names = {"gable", "hip", "shed", "gambrel", "frustum"};
        ShapeParams[] shapes = {
                ShapeParams.defaults(ShapeType.ROOF).with("roof_style", 0).withSize(4).with("length", 5),
                ShapeParams.defaults(ShapeType.ROOF).with("roof_style", 1).withSize(4).with("length", 5),
                ShapeParams.defaults(ShapeType.ROOF).with("roof_style", 2).withSize(4).with("length", 5),
                ShapeParams.defaults(ShapeType.ROOF).with("roof_style", 3).withSize(4).with("length", 5),
                ShapeParams.defaults(ShapeType.FRUSTUM).withSize(6).with("sides", 6).with("height", 8)};
        for (int i = 0; i < shapes.length; i++) {
            String name = names[i];
            ShapeParams params = shapes[i];
            double x = 200.5 + i * 40;
            seq.onServerRun(p -> {
                        if (name.equals("gable")) {
                            clearPlayer(p);
                            p.setGameMode(GameType.CREATIVE);
                            p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                        }
                        p.teleportTo(x, -60, 0.5);
                    })
                    .waitTicks(30)
                    .run(() -> {
                        Minecraft.getInstance().player.setXRot(60);
                        holdStone();
                        BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                        ShapeClientState.setActive(params);
                    })
                    .waitTicks(SETTLE)
                    .run(BuildPipelineClient::togglePreviewLock)
                    .check("roof-world-" + name + "-locked", () -> {
                        BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
                        if (!BuildPipelineClient.previewLocked || blocks == null) return List.of("preview did not lock");
                        anchorBefore = blocks;
                        return blocks.validCount() > 0 ? List.of() : List.of("empty preview");
                    })
                    .run(() -> {
                        anchorBefore = BuildPipelineClient.getAnchorBlocks();
                        BuildPipelineClient.buildAnchor();
                    })
                    .waitTicks(SETTLE)
                    .check("roof-world-" + name + "-built", () -> {
                        List<String> f = new ArrayList<>();
                        Set<BlockPos> want = new HashSet<>(anchorBefore.validPositions());
                        int[] b = bounds(anchorBefore);
                        int[] stray = {0};
                        Set<BlockPos> missing = new HashSet<>(want);
                        onServer(p -> {
                            var level = p.serverLevel();
                            for (int y = b[1]; y <= b[4]; y++)
                                for (int x2 = b[0] - 2; x2 <= b[3] + 2; x2++)
                                    for (int z = b[2] - 2; z <= b[5] + 2; z++) {
                                        BlockPos pos = new BlockPos(x2, y, z);
                                        boolean stone = level.getBlockState(pos).is(Blocks.STONE);
                                        if (stone && want.contains(pos)) missing.remove(pos);
                                        else if (stone) stray[0]++;
                                    }
                            return null;
                        });
                        if (!missing.isEmpty()) f.add(missing.size() + " previewed blocks missing on the server, e.g. " + missing.iterator().next());
                        if (stray[0] > 0) f.add(stray[0] + " stone blocks the preview never showed");
                        return f;
                    });
        }
        return seq;
    }

    // ---- Smooth fit (slabs / stairs) --------------------------------------------------------------

    /**
     * Smooth fit on: the preview must contain slabs (and stairs), and the server world must hold exactly
     * the preview's block states, so the fitted result survives the packet round trip.
     */
    private static Seq smoothFitScenario() {
        Seq seq = new Seq("smooth-fit");
        String[] names = {"wedge", "sphere", "tube", "equation"};
        ShapeParams[] shapes = {
                ShapeParams.defaults(ShapeType.WEDGE).withSize(2).with("length", 6).with("height", 7).with(ShapeType.FIT, 2),
                ShapeParams.defaults(ShapeType.SPHERE).withSize(5).with(ShapeType.FIT, 2),
                ShapeParams.defaults(ShapeType.BEZIER_TUBE).withSize(2).with(ShapeType.FIT, 2),
                ShapeParams.defaults(ShapeType.EQUATION).withSize(10).with("length", 6).with("eq_mode", 3)
                        .withSchematic("z = 2 + 2sin(x/2)").with("thickness", 2).with(ShapeType.FIT, 2)};
        for (int i = 0; i < shapes.length; i++) {
            String name = names[i];
            ShapeParams params = shapes[i];
            double x = 600.5 + i * 40;
            seq.onServerRun(p -> {
                        if (name.equals("wedge")) {
                            clearPlayer(p);
                            p.setGameMode(GameType.CREATIVE);
                            p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                        }
                        p.teleportTo(x, -60, 0.5);
                    })
                    .waitTicks(30)
                    .run(() -> {
                        Minecraft.getInstance().player.setXRot(60);
                        holdStone();
                        BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                        ShapeClientState.setActive(params);
                    })
                    .waitTicks(SETTLE)
                    .run(BuildPipelineClient::togglePreviewLock)
                    .check("smooth-fit-" + name + "-locked", () -> {
                        BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
                        if (!BuildPipelineClient.previewLocked || blocks == null) return List.of("preview did not lock");
                        anchorBefore = blocks;
                        List<String> f = new ArrayList<>();
                        long slabs = blocks.validEntries().stream().filter(e -> e.getValue().blockState != null && e.getValue().blockState.is(Blocks.STONE_SLAB)).count();
                        long stairs = blocks.validEntries().stream().filter(e -> e.getValue().blockState != null && e.getValue().blockState.is(Blocks.STONE_STAIRS)).count();
                        log("smooth-fit " + name + ": " + blocks.validCount() + " blocks, " + slabs + " slabs, " + stairs + " stairs");
                        if (slabs + stairs == 0) f.add("no slabs or stairs in the preview: fit did nothing");
                        return f;
                    })
                    .run(() -> {
                        anchorBefore = BuildPipelineClient.getAnchorBlocks();
                        BuildPipelineClient.buildAnchor();
                    })
                    .waitTicks(SETTLE)
                    .check("smooth-fit-" + name + "-built", () -> {
                        List<String> f = new ArrayList<>();
                        int[] wrong = {0};
                        String[] example = {""};
                        onServer(p -> {
                            var level = p.serverLevel();
                            for (var entry : anchorBefore.validEntries()) {
                                var e = entry.getValue();
                                var actual = level.getBlockState(e.blockPos);
                                var wanted = e.blockState != null ? e.blockState : Blocks.STONE.defaultBlockState();
                                if (actual != wanted) {
                                    if (wrong[0]++ == 0) example[0] = e.blockPos + " wanted " + wanted + " got " + actual;
                                }
                            }
                            return null;
                        });
                        if (wrong[0] > 0) f.add(wrong[0] + " blocks differ from the preview, e.g. " + example[0]);
                        return f;
                    });
        }
        return seq;
    }

    // ---- FLOOR shape + anchor toolbar -------------------------------------------------------------

    private static BlockSet anchorBefore;

    private static int[] bounds(BlockSet set) {
        int[] b = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (BlockPos p : set.validPositions()) {
            b[0] = Math.min(b[0], p.getX()); b[1] = Math.min(b[1], p.getY()); b[2] = Math.min(b[2], p.getZ());
            b[3] = Math.max(b[3], p.getX()); b[4] = Math.max(b[4], p.getY()); b[5] = Math.max(b[5], p.getZ());
        }
        return b;
    }

    private static String spans(BlockSet set) {
        int[] b = bounds(set);
        return (b[3] - b[0] + 1) + "x" + (b[4] - b[1] + 1) + "x" + (b[5] - b[2] + 1);
    }

    /** The mouse-wheel gestures (the mixin only forwards the held keys and the wheel to this). */
    private static Seq scrollGestureScenario() {
        ShapeParams floor = ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2);
        boolean[] taken = new boolean[4];
        return new Seq("scroll-gestures")
                .onServerRun(p -> p.teleportTo(40.5, -60, 40.5))
                .waitTicks(20)
                .run(() -> {
                    Minecraft.getInstance().player.setXRot(90);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(floor);
                })
                .waitTicks(SETTLE)
                .run(BuildPipelineClient::togglePreviewLock)
                .run(() -> {
                    anchorBefore = BuildPipelineClient.getAnchorBlocks();
                    taken[0] = BuildPipelineClient.handleAnchorScroll(false, false, false, 1);  // plain: hotbar's
                    taken[1] = BuildPipelineClient.handleAnchorScroll(false, false, true, 1);   // Shift alone too
                    taken[2] = BuildPipelineClient.handleAnchorScroll(true, false, false, -1);  // menu key: next tool
                })
                .check("menu-scroll-picks-tool-others-left-alone", () -> {
                    List<String> f = new ArrayList<>();
                    if (taken[0] || taken[1]) f.add("a scroll without the menu key or Ctrl was taken");
                    if (!taken[2]) f.add("menu key + scroll was not taken");
                    if (BuildPipelineClient.getAnchorTool() != BuildPipelineClient.AnchorTool.LIFT) f.add("tool is " + BuildPipelineClient.getAnchorTool());
                    if (BuildPipelineClient.getAnchorBlocks() != anchorBefore) f.add("a tool pick moved the anchor");
                    return f;
                })
                .run(() -> taken[3] = BuildPipelineClient.handleAnchorScroll(false, true, false, 1)) // Ctrl: lift one
                .check("ctrl-scroll-uses-tool", () -> {
                    List<String> f = new ArrayList<>();
                    int dy = bounds(BuildPipelineClient.getAnchorBlocks())[1] - bounds(anchorBefore)[1];
                    if (!taken[3]) f.add("Ctrl+scroll was not taken");
                    if (dy != 1) f.add("lifted " + dy + " blocks, expected 1");
                    return f;
                })
                .run(() -> {
                    anchorBefore = BuildPipelineClient.getAnchorBlocks();
                    BuildPipelineClient.handleAnchorScroll(false, true, true, 1);               // Ctrl+Shift: 5 blocks
                })
                .check("ctrl-shift-scroll-moves-five", () -> {
                    int dy = bounds(BuildPipelineClient.getAnchorBlocks())[1] - bounds(anchorBefore)[1];
                    return dy == 5 ? List.of() : List.of("lifted " + dy + " blocks, expected 5");
                })
                .run(BuildPipelineClient::clearAnchor);
    }

    /**
     * The Move tool pushes the side under the crosshair, and the Position tool's right-click puts the shape
     * where the player looks. Oracle: the blocks move along the axis of the side aimed at, and the clicked
     * block of the shape ends up on top of the block aimed at.
     */
    private static Seq pointedToolsScenario() {
        ShapeParams floor = ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2);
        BlockPos start = new BlockPos(40, -60, 70);
        BlockPos aim = new BlockPos(52, -61, 70);
        float[] aimed = new float[2];
        return new Seq("pointed-tools")
                .onServerRun(p -> p.teleportTo(start.getX() + 0.5, -60, start.getZ() + 0.5))
                .waitTicks(20)
                .run(() -> {
                    Minecraft.getInstance().player.setXRot(90);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(floor);
                })
                .waitTicks(SETTLE)
                .run(BuildPipelineClient::togglePreviewLock)
                // Step west of the shape and look east at its side
                .onServerRun(p -> p.teleportTo(p.serverLevel(), start.getX() - 7.5, -61.0, start.getZ() + 0.5, -90, 6))
                .waitTicks(20)
                .run(() -> {
                    anchorBefore = BuildPipelineClient.getAnchorBlocks();
                    var player = Minecraft.getInstance().player;
                    player.setYRot(-90);
                    player.setXRot((float) Math.toDegrees(Math.atan2(player.getEyeY() - (-59.5), 5.5)));
                })
                .waitTicks(2)
                .screenshotStep("move-tool-pointing")
                .check("move-tool-sees-the-near-side", () -> BuildPipelineClient.getPointedFace() == net.minecraft.core.Direction.WEST
                        ? List.of() : List.of("pointed face is " + BuildPipelineClient.getPointedFace()))
                .run(() -> BuildPipelineClient.useAnchorTool(1, false))
                .check("move-tool-pushes-it-away", () -> {
                    int[] a = bounds(anchorBefore), b = bounds(BuildPipelineClient.getAnchorBlocks());
                    return b[0] - a[0] == 1 && b[2] == a[2] && b[1] == a[1] ? List.of()
                            : List.of("moved " + (b[0] - a[0]) + "," + (b[1] - a[1]) + "," + (b[2] - a[2]) + ", expected 1,0,0");
                })
                .run(() -> {
                    while (BuildPipelineClient.getAnchorTool() != BuildPipelineClient.AnchorTool.POSITION) {
                        BuildPipelineClient.cycleAnchorTool(-1);
                    }
                    var player = Minecraft.getInstance().player;
                    var to = net.minecraft.world.phys.Vec3.atCenterOf(aim).add(0, 0.5, 0).subtract(player.getEyePosition());
                    player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
                    player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
                })
                .waitTicks(2)
                .screenshotStep("position-tool-aiming")
                // Look beside the shape for a picture of the box showing where it would go, then back again
                .run(() -> {
                    var player = Minecraft.getInstance().player;
                    aimed[0] = player.getYRot();
                    aimed[1] = player.getXRot();
                    player.setYRot(aimed[0] - 35);
                    player.setXRot(14);
                })
                .waitTicks(20)
                .screenshotStep("position-tool-target")
                .run(() -> {
                    Minecraft.getInstance().player.setYRot(aimed[0]);
                    Minecraft.getInstance().player.setXRot(aimed[1]);
                })
                .waitTicks(2)
                .run(() -> BuildPipelineClient.handleRightClick(Minecraft.getInstance()))
                .check("position-tool-moves-it-there", () -> {
                    List<String> f = new ArrayList<>();
                    if (!BuildPipelineClient.previewLocked) return List.of("right-click built or released instead of moving");
                    int[] b = bounds(BuildPipelineClient.getAnchorBlocks());
                    int cx = (b[0] + b[3]) / 2, cz = (b[2] + b[5]) / 2;
                    if (Math.abs(cx - aim.getX()) > 1 || Math.abs(cz - aim.getZ()) > 1 || b[1] != aim.getY() + 1) {
                        f.add("shape is centred at " + cx + "," + b[1] + "," + cz + ", expected around " + aim.above());
                    }
                    return f;
                })
                .run(BuildPipelineClient::clearAnchor);
    }

    // ---- Framed Blocks camo (needs the FramedBlocks mod in run/mods) ---------------------------------

    private static final net.minecraft.core.BlockPos CAMO_POS = new net.minecraft.core.BlockPos(60, -60, 60);

    private static net.minecraft.server.level.ServerLevel serverLevel() {
        return Minecraft.getInstance().getSingleplayerServer().overworld();
    }

    /** The camo block ids stored in the framed block at {@code pos}, read from its saved data. */
    private static String camoOf(net.minecraft.core.BlockPos pos) {
        // Block entities can only be read on the server thread
        return Minecraft.getInstance().getSingleplayerServer().submit(() -> camoOnServer(pos)).join();
    }

    private static String camoOnServer(net.minecraft.core.BlockPos pos) {
        var level = serverLevel();
        var be = level.getBlockEntity(pos);
        if (be == null) return "no block entity; state=" + level.getBlockState(pos) + " loaded=" + level.hasChunkAt(pos);
        return be.saveWithFullMetadata(level.registryAccess()).toString();
    }

    /**
     * A framed cube gets a camo through the compat helper, the undo snapshot keeps it, and restoring brings
     * it back after the block was wiped. Oracle: the block entity's own saved data names the camo block.
     */
    private static Seq framedCamoScenario() {
        var cube = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                net.minecraft.resources.ResourceLocation.parse("framedblocks:framed_cube"));
        net.minecraft.nbt.CompoundTag[] saved = new net.minecraft.nbt.CompoundTag[1];
        return new Seq("framed-camo")
                .onServerRun(p -> {
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(58.5, -60, 58.5);
                })
                .waitTicks(SETTLE) // the chunk has to load before a block can go there
                .onServerRun(p -> serverLevel().setBlock(CAMO_POS, cube.defaultBlockState(), 3))
                .waitTicks(10)
                .onServerRun(p -> io.github.watdafawx.shapewright.compat.FramedCompat.applyCamo(serverLevel(), CAMO_POS, "minecraft:oak_planks"))
                .waitTicks(10)
                .check("camo-applied", () -> camoOf(CAMO_POS).contains("minecraft:oak_planks")
                        ? List.of() : List.of("block entity data has no oak camo: " + camoOf(CAMO_POS)))
                .waitTicks(5)
                .onServerRun(p -> saved[0] = io.github.watdafawx.shapewright.utilities.UndoManager.snapshot(serverLevel(), CAMO_POS))
                .onServerRun(p -> serverLevel().setBlock(CAMO_POS, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3))
                .waitTicks(5)
                .onServerRun(p -> {
                    serverLevel().setBlock(CAMO_POS, cube.defaultBlockState(), 3);
                    var be = serverLevel().getBlockEntity(CAMO_POS);
                    if (be != null && saved[0] != null) be.loadWithComponents(saved[0], serverLevel().registryAccess());
                })
                .waitTicks(10)
                .check("camo-restored-from-snapshot", () -> {
                    List<String> f = new ArrayList<>();
                    if (saved[0] == null) f.add("snapshot was null");
                    if (!camoOf(CAMO_POS).contains("minecraft:oak_planks")) f.add("camo lost: " + camoOf(CAMO_POS));
                    return f;
                })
                .onServerRun(p -> io.github.watdafawx.shapewright.compat.FramedCompat.applyCamo(serverLevel(), CAMO_POS, "minecraft:chest"))
                .waitTicks(10)
                .check("block-entity-camo-refused", () -> camoOf(CAMO_POS).contains("minecraft:chest")
                        ? List.of("a chest was accepted as camo") : List.of())
                .onServerRun(p -> serverLevel().setBlock(CAMO_POS, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3));
    }

    private static BlockSet slopeBlocks;

    /** How tall a shape is in the 0.1 thick strip along its side facing {@code side}. */
    private static double edgeTop(net.minecraft.world.phys.shapes.VoxelShape shape, net.minecraft.core.Direction side) {
        double t = 0.1;
        double x0 = side.getAxis() == net.minecraft.core.Direction.Axis.X ? (side.getStepX() > 0 ? 1 - t : 0) : 0;
        double x1 = side.getAxis() == net.minecraft.core.Direction.Axis.X ? (side.getStepX() > 0 ? 1 : t) : 1;
        double z0 = side.getAxis() == net.minecraft.core.Direction.Axis.Z ? (side.getStepZ() > 0 ? 1 - t : 0) : 0;
        double z1 = side.getAxis() == net.minecraft.core.Direction.Axis.Z ? (side.getStepZ() > 0 ? 1 : t) : 1;
        var strip = net.minecraft.world.phys.shapes.Shapes.join(shape, net.minecraft.world.phys.shapes.Shapes.box(x0, 0, z0, x1, 1, z1),
                net.minecraft.world.phys.shapes.BooleanOp.AND);
        return strip.isEmpty() ? 0 : strip.max(net.minecraft.core.Direction.Axis.Y);
    }

    /**
     * A dome with "Smooth top: Framed slopes": the preview must hold framed slopes camouflaged as stone, and
     * the built world must match it: same blocks, same facing, the camo in the block entity, and every slope's
     * low side must face the way the state says (checked on the collision shape).
     */
    private static Seq framedSlopeScenario() {
        ShapeParams dome = ShapeParams.defaults(ShapeType.DOME).withSize(4).with(ShapeType.SMOOTH, 3);
        return new Seq("framed-slope-smoothing")
                .onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                    p.teleportTo(120.5, -60, 120.5);
                })
                .waitTicks(SETTLE)
                .run(() -> {
                    Minecraft.getInstance().player.setXRot(90);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(dome);
                })
                .waitTicks(SETTLE)
                .run(BuildPipelineClient::togglePreviewLock)
                .check("preview-has-framed-slopes", () -> {
                    List<String> f = new ArrayList<>();
                    BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
                    if (blocks == null) return List.of("preview did not lock");
                    slopeBlocks = blocks;
                    int slopes = 0, slabs = 0, plain = 0, noCamo = 0;
                    for (var e : blocks.validEntries()) {
                        var entry = e.getValue();
                        String id = entry.blockState == null ? "" : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(entry.blockState.getBlock()).toString();
                        if (id.equals("framedblocks:framed_slope")) slopes++;
                        else if (id.equals("framedblocks:framed_slab")) slabs++;
                        else plain++;
                        if (id.startsWith("framedblocks:") && !"minecraft:stone".equals(entry.camo)) noCamo++;
                    }
                    log("framed-slope-smoothing: " + slopes + " slopes, " + slabs + " slabs, " + plain + " other");
                    if (slopes == 0) f.add("no framed slopes in the preview");
                    if (noCamo > 0) f.add(noCamo + " framed blocks without the stone camo");
                    return f;
                })
                .onServerRun(p -> p.teleportTo(p.serverLevel(), 120.5, -60, 108.5, 0, 12))
                .waitTicks(SETTLE)
                .run(() -> { Minecraft.getInstance().player.setYRot(0); Minecraft.getInstance().player.setXRot(12); })
                .waitTicks(5)
                .screenshotStep("framed-preview-outside")
                .run(BuildPipelineClient::buildAnchor)
                .run(() -> BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED))
                .waitTicks(60)
                .screenshotStep("framed-built-outside")
                .check("server-has-slopes-with-camo", () -> {
                    List<String> f = new ArrayList<>();
                    int[] checked = {0};
                    onServer(p -> {
                        var level = p.serverLevel();
                        for (var e : slopeBlocks.validEntries()) {
                            var entry = e.getValue();
                            if (entry.blockState == null) continue;
                            var want = entry.blockState;
                            String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(want.getBlock()).toString();
                            if (!id.equals("framedblocks:framed_slope")) continue;
                            BlockPos pos = e.getKey();
                            var got = level.getBlockState(pos);
                            // "solid" is set by the block entity once a camo is applied, so it differs from the preview
                            boolean same = got.getBlock() == want.getBlock();
                            for (var prop : want.getProperties()) {
                                if (prop.getName().equals("solid")) continue;
                                if (!got.getValue(prop).equals(want.getValue(prop))) same = false;
                            }
                            if (!same) { f.add(pos + " is " + got + ", preview said " + want); continue; }
                            var be = level.getBlockEntity(pos);
                            if (be == null || !be.saveWithFullMetadata(level.registryAccess()).toString().contains("minecraft:stone")) {
                                f.add(pos + " has no stone camo"); continue;
                            }
                            // The slope's facing is its high side; the low side must be lower, and open to the air:
                            // that is where the dome drops away
                            net.minecraft.core.Direction high = got.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING);
                            var shape = got.getShape(level, pos);
                            double highTop = edgeTop(shape, high), lowTop = edgeTop(shape, high.getOpposite());
                            if (!(lowTop < highTop)) f.add(pos + " facing " + high + " but low=" + lowTop + " high=" + highTop);
                            BlockPos beyond = pos.relative(high.getOpposite());
                            if (!level.getBlockState(beyond).canBeReplaced()) f.add(pos + ": the low side leads into " + level.getBlockState(beyond));
                            checked[0]++;
                        }
                        return null;
                    });
                    if (checked[0] == 0) f.add("no slope was checked on the server");
                    return f;
                });
    }

    /** A little house with the blocks a one-by-one drawing gets wrong: panes, fences, glass, grass, leaves, water. */
    private static void writeLookFixture(Path file) {
        var cells = new java.util.LinkedHashMap<io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell,
                net.minecraft.world.level.block.state.BlockState>();
        java.util.function.BiConsumer<int[], net.minecraft.world.level.block.state.BlockState> put = (at, state) ->
                cells.put(new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(at[0], at[1], at[2]), state);
        var pane = Blocks.GLASS_PANE.defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.EAST, true)
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WEST, true);
        var fence = Blocks.OAK_FENCE.defaultBlockState()
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.EAST, true)
                .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.WEST, true);
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                put.accept(new int[]{x, 0, z}, z < 2 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.OAK_PLANKS.defaultBlockState());
                if (z < 2) continue;
                boolean wall = x == 0 || x == 6 || z == 2 || z == 6;
                for (int y = 1; y < 4; y++) {
                    if (!wall) continue;
                    put.accept(new int[]{x, y, z}, z == 2 && y == 2 && x > 0 && x < 6 ? (x < 3 ? pane : x > 3
                            ? Blocks.RED_STAINED_GLASS.defaultBlockState() : Blocks.BRICKS.defaultBlockState())
                            : Blocks.STONE_BRICKS.defaultBlockState());
                }
                put.accept(new int[]{x, 4, z}, Blocks.OAK_STAIRS.defaultBlockState());
            }
            put.accept(new int[]{x, 1, 0}, x < 3 ? fence : x == 3 ? Blocks.CHEST.defaultBlockState()
                    : x == 4 ? Blocks.OAK_LEAVES.defaultBlockState() : Blocks.WATER.defaultBlockState());
        }
        try {
            Files.createDirectories(file.getParent());
            io.github.watdafawx.shapewright.shape.SchematicWriter.write(file, cells);
        } catch (IOException e) {
            fail("preview-looks", "cannot write " + file + ": " + e);
        }
    }

    /**
     * Screenshots of the preview for eyes to judge: before anchoring, anchored with the Move tool, part way
     * through a turn and after it.
     */
    private static Seq previewLooksScenario() {
        Path[] folder = {null};
        return new Seq("preview-looks")
                .onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, 64));
                    p.teleportTo(p.serverLevel(), 80.5, -60, 80.5, 0, 9);
                })
                .waitTicks(20)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
                    mc.getToasts().clear();
                    folder[0] = mc.gameDirectory.toPath().resolve("eb-preview-looks");
                    writeLookFixture(folder[0].resolve("EbLooks.schem"));
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of(folder[0]));
                    mc.player.setYRot(0);
                    mc.player.setXRot(9);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("EbLooks"));
                })
                .waitTicks(40)
                .screenshotStep("preview-unanchored")
                .run(BuildPipelineClient::togglePreviewLock)
                .run(() -> BuildPipelineClient.nudgeAnchorRelative(4, 0, 0))
                .waitTicks(20)
                .check("preview-anchored", () -> BuildPipelineClient.getAnchorBlocks() != null
                        && BuildPipelineClient.getAnchorBlocks().size() > 100
                        ? List.of() : List.of("the schematic preview did not lock"))
                .screenshotStep("preview-anchored")
                .run(() -> BuildPipelineClient.rotateAnchor(1))
                .waitTicks(2)
                .screenshotStep("preview-turning")
                .waitTicks(20)
                .screenshotStep("preview-turned")
                .run(() -> {
                    BuildPipelineClient.clearAnchor();
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of());
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2));
                });
    }

    /**
     * A turned schematic keeps its saved blocks. Oracle: vanilla's own structure rotation applied to the unturned
     * preview must give the turned one, and the server world must hold what the turned preview showed.
     */
    private static Seq turnedSchematicScenario() {
        Path[] folder = {null};
        Map<BlockPos, net.minecraft.world.level.block.state.BlockState> expected = new java.util.HashMap<>();
        BlockSet[] shown = {null};
        return new Seq("turned-schematic")
                .onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                    p.teleportTo(p.serverLevel(), 160.5, -60, 80.5, 0, 9);
                })
                .waitTicks(20)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    folder[0] = mc.gameDirectory.toPath().resolve("eb-preview-looks");
                    writeLookFixture(folder[0].resolve("EbLooks.schem"));
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of(folder[0]));
                    mc.player.setYRot(0);
                    mc.player.setXRot(9);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("EbLooks"));
                })
                .waitTicks(40)
                .run(BuildPipelineClient::togglePreviewLock)
                .waitTicks(10)
                .run(() -> {
                    expected.clear();
                    var turned = new java.util.HashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
                    for (var e : BuildPipelineClient.getAnchorBlocks().entrySet()) {
                        var rotation = net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90;
                        turned.put(net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.transform(
                                e.getKey(), net.minecraft.world.level.block.Mirror.NONE, rotation, BlockPos.ZERO),
                                e.getValue().blockState.rotate(rotation));
                    }
                    expected.putAll(fromCorner(turned));
                    BuildPipelineClient.rotateAnchor(1);
                })
                .waitTicks(30)
                .screenshotStep("turned-schematic")
                .check("turned-keeps-saved-blocks", () -> {
                    BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
                    if (blocks == null) return List.of("no anchor");
                    shown[0] = blocks;
                    var now = new java.util.HashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
                    for (var e : blocks.entrySet()) now.put(e.getKey(), e.getValue().blockState);
                    var actual = fromCorner(now);
                    if (expected.size() < 100) return List.of("fixture too small: " + expected.size());
                    if (actual.size() != expected.size()) return List.of("count " + expected.size() + " -> " + actual.size());
                    List<String> f = new ArrayList<>();
                    for (var e : expected.entrySet()) {
                        if (f.size() < 5 && !e.getValue().equals(actual.get(e.getKey()))) {
                            f.add("at " + e.getKey() + " expected " + e.getValue() + " got " + actual.get(e.getKey()));
                        }
                    }
                    return f;
                })
                .run(BuildPipelineClient::buildAnchor)
                .waitTicks(100)
                .check("turned-built-as-shown", () -> onServer(p -> {
                    List<String> f = new ArrayList<>();
                    var facing = net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING;
                    for (var e : shown[0].entrySet()) {
                        var want = e.getValue().blockState;
                        var got = p.serverLevel().getBlockState(e.getKey());
                        boolean wrong = want.getBlock() != got.getBlock()
                                || want.hasProperty(facing) && want.getValue(facing) != got.getValue(facing);
                        if (wrong && f.size() < 5) f.add("at " + e.getKey() + " shown " + want + " built " + got);
                    }
                    return f;
                }))
                // In survival with only planks, everything else must show as missing
                .run(() -> BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED))
                .onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.SURVIVAL);
                    p.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, 64));
                    p.teleportTo(p.serverLevel(), 200.5, -60, 80.5, 0, 9);
                })
                .waitTicks(20)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.player.setYRot(0);
                    mc.player.setXRot(9);
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("EbLooks")
                            .with(ShapeType.ROTATE_Y, 90));
                })
                .waitTicks(40)
                .screenshotStep("turned-missing-blocks")
                .onServerRun(p -> p.setGameMode(GameType.CREATIVE))
                .run(() -> {
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED);
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of());
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2));
                });
    }

    /**
     * Saved blocks without an item (the fixture's water) are not built, so the materials list must not count
     * them as whatever the player holds.
     */
    private static Seq materialsNoItemScenario() {
        Path[] folder = {null};
        return new Seq("materials-no-item-blocks")
                .onServerRun(p -> {
                    clearPlayer(p);
                    p.getInventory().setItem(0, new ItemStack(Items.DIAMOND_BLOCK));
                })
                .waitTicks(20)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.player.getInventory().selected = 0;
                    folder[0] = mc.gameDirectory.toPath().resolve("eb-preview-looks");
                    writeLookFixture(folder[0].resolve("EbLooks.schem"));
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of(folder[0]));
                })
                .waitTicks(20)
                .check("materials-skip-blocks-without-item", () -> {
                    var params = ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("EbLooks");
                    var preview = new io.github.watdafawx.shapewright.screen.ShapePreview();
                    var required = preview.requiredItems(params);
                    var cells = preview.blocksToExport(params);
                    long water = cells.values().stream().filter(b -> b.is(Blocks.WATER)).count();
                    int listed = required.values().stream().mapToInt(Integer::intValue).sum();
                    List<String> f = new ArrayList<>();
                    if (water == 0) f.add("fixture has no water");
                    if (required.containsKey(Items.DIAMOND_BLOCK)) {
                        f.add("lists " + required.get(Items.DIAMOND_BLOCK) + " of the held block, which the build does not use");
                    }
                    if (listed != cells.size() - water) f.add("lists " + listed + " blocks, expected " + (cells.size() - water));
                    return f;
                })
                .run(() -> io.github.watdafawx.shapewright.shape.SchematicLibrary.setExtraFolders(List.of()))
                .onServerRun(p -> clearPlayer(p));
    }

    /**
     * Export after picking another schematic: the name must follow the pick, and no export may replace a file
     * that holds a different build. Oracle: the bytes of the earlier export.
     */
    private static Seq exportNamesScenario() {
        Path library = io.github.watdafawx.shapewright.shape.SchematicLibrary.FOLDERS.getFirst();
        Path exports = io.github.watdafawx.shapewright.shape.SchematicLibrary.EXPORT_FOLDER;
        Path first = exports.resolve("EbExportOne.nbt"), second = exports.resolve("EbExportTwo.nbt"),
                numbered = exports.resolve("EbExportOne_2.nbt");
        List<Path> files = List.of(library.resolve("EbExportOne.schem"), library.resolve("EbExportTwo.schem"),
                first, second, numbered, exports.resolve("EbExportOne_3.nbt"));
        byte[][] kept = {null};
        return new Seq("export-names")
                .run(() -> {
                    try {
                        for (Path file : files) Files.deleteIfExists(file);
                        var stone = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();
                        var glass = net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState();
                        var zero = new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(0, 0, 0);
                        var one = new io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell(1, 0, 0);
                        io.github.watdafawx.shapewright.shape.SchematicWriter.write(files.get(0), Map.of(zero, stone));
                        io.github.watdafawx.shapewright.shape.SchematicWriter.write(files.get(1), Map.of(zero, glass, one, glass));
                    } catch (IOException e) {
                        fail("export-names", "cannot write fixtures: " + e);
                    }
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic("EbExportOne"));
                    Minecraft.getInstance().setScreen(new io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen());
                })
                .waitTicks(40)
                .run(() -> onGenerator("export", ".nbt"))
                .waitTicks(5)
                .run(() -> {
                    kept[0] = bytes(first);
                    onGenerator("pickSchematic", "EbExportTwo");
                })
                .waitTicks(40)
                .screenshotStep("export-names")
                .run(() -> onGenerator("export", ".nbt"))
                .waitTicks(5)
                .check("export-follows-the-pick", () -> {
                    List<String> f = new ArrayList<>();
                    if (kept[0] == null) f.add("the first export wrote nothing");
                    if (!java.util.Arrays.equals(kept[0], bytes(first))) f.add("the second export replaced " + first);
                    if (bytes(second) == null) f.add("no " + second);
                    return f;
                })
                // a typed name that is taken by another build gets a number, and only once
                .run(() -> typeName("EbExportOne"))
                .run(() -> onGenerator("export", ".nbt"))
                .run(() -> onGenerator("export", ".nbt"))
                .waitTicks(5)
                .check("export-never-replaces", () -> {
                    List<String> f = new ArrayList<>();
                    if (!java.util.Arrays.equals(kept[0], bytes(first))) f.add("a taken name replaced " + first);
                    if (!java.util.Arrays.equals(bytes(second), bytes(numbered))) f.add(numbered + " does not hold the second build");
                    if (Files.exists(files.get(5))) f.add("the same build was saved twice");
                    return f;
                })
                .run(() -> {
                    Minecraft.getInstance().setScreen(null);
                    try {
                        for (Path file : files) Files.deleteIfExists(file);
                    } catch (IOException e) {
                        LOG.error("selftest: couldn't delete the export fixtures", e);
                    }
                    io.github.watdafawx.shapewright.shape.SchematicLibrary.refresh();
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.FLOOR).withSize(2).with("length", 2));
                });
    }

    private static void onGenerator(String method, String argument) {
        try {
            var screen = (io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen) Minecraft.getInstance().screen;
            var m = screen.getClass().getDeclaredMethod(method, String.class);
            m.setAccessible(true);
            m.invoke(screen, argument);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(method, e);
        }
    }

    /** Types into the name box, as the player would. */
    private static void typeName(String name) {
        try {
            var screen = Minecraft.getInstance().screen;
            var field = screen.getClass().getDeclaredField("nameBox");
            field.setAccessible(true);
            ((net.minecraft.client.gui.components.EditBox) field.get(screen)).setValue(name);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("nameBox", e);
        }
    }

    private static byte[] bytes(Path file) {
        try {
            return Files.exists(file) ? Files.readAllBytes(file) : null;
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** The same blocks with their lowest corner at the origin. */
    private static <T> Map<BlockPos, T> fromCorner(Map<BlockPos, T> blocks) {
        int x = Integer.MAX_VALUE, y = Integer.MAX_VALUE, z = Integer.MAX_VALUE;
        for (BlockPos p : blocks.keySet()) {
            x = Math.min(x, p.getX());
            y = Math.min(y, p.getY());
            z = Math.min(z, p.getZ());
        }
        Map<BlockPos, T> out = new java.util.HashMap<>();
        for (var e : blocks.entrySet()) out.put(e.getKey().offset(-x, -y, -z), e.getValue());
        return out;
    }

    static void holdStone() {
        Minecraft mc = Minecraft.getInstance();
        mc.player.getInventory().selected = 0;
        mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(0));
    }

    /**
     * A checkerboard FLOOR (7 x 5): lock the preview, use every toolbar tool, build the anchor.
     * Oracle: the SERVER world must hold exactly the blocks the client preview showed.
     */
    private static Seq floorAnchorScenario() {
        ShapeParams floor = ShapeParams.defaults(ShapeType.FLOOR).withSize(3)
                .with("length", 2).with("pattern", 1).with("tile", 1);
        return new Seq("floor-anchor")
                .onServerRun(p -> {
                    clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                    p.teleportTo(0.5, -60, 0.5);
                })
                .waitTicks(20)
                .run(() -> {
                    Minecraft.getInstance().player.setXRot(90); // straight down at the grass
                    holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(floor);
                })
                .waitTicks(SETTLE) // frames render, so the preview is computed
                .run(BuildPipelineClient::togglePreviewLock)
                .check("locked-floor-shape", () -> {
                    List<String> f = new ArrayList<>();
                    BlockSet blocks = BuildPipelineClient.getAnchorBlocks();
                    if (!BuildPipelineClient.previewLocked || blocks == null) return List.of("preview did not lock");
                    anchorBefore = blocks;
                    if (blocks.validCount() != 18) f.add("checker 7x5 should keep 18 blocks, got " + blocks.validCount());
                    if (!spans(blocks).equals("7x1x5") && !spans(blocks).equals("5x1x7")) f.add("wrong footprint " + spans(blocks));
                    return f;
                })
                .run(() -> {
                    BuildPipelineClient.cycleAnchorTool(-1);          // MOVE -> LIFT
                    BuildPipelineClient.useAnchorTool(1, false);      // up one
                })
                .check("lift-tool-moves-up", () -> {
                    BlockSet now = BuildPipelineClient.getAnchorBlocks();
                    if (now == null || now == anchorBefore) return List.of("anchor not recomputed");
                    int dy = bounds(now)[1] - bounds(anchorBefore)[1];
                    List<String> f = new ArrayList<>();
                    if (dy != 1) f.add("lift moved " + dy + " blocks, expected 1");
                    if (now.validCount() != anchorBefore.validCount()) f.add("block count changed " + now.validCount());
                    if (BuildPipelineClient.getAnchorTool() != BuildPipelineClient.AnchorTool.LIFT) f.add("tool is " + BuildPipelineClient.getAnchorTool());
                    return f;
                })
                .run(() -> {
                    anchorBefore = BuildPipelineClient.getAnchorBlocks();
                    BuildPipelineClient.cycleAnchorTool(1);           // LIFT -> MOVE
                    BuildPipelineClient.useAnchorTool(1, true);       // looking down inside it: forward five
                })
                .check("move-tool-big-step", () -> {
                    BlockSet now = BuildPipelineClient.getAnchorBlocks();
                    int[] a = bounds(anchorBefore), b = bounds(now);
                    int shifted = Math.abs(b[0] - a[0]) + Math.abs(b[2] - a[2]);
                    List<String> f = new ArrayList<>();
                    if (shifted != 5 || b[1] != a[1]) f.add("forward x5 shifted " + shifted + " horizontally, dy " + (b[1] - a[1]));
                    return f;
                })
                .run(() -> {
                    anchorBefore = BuildPipelineClient.getAnchorBlocks();
                    // Tool order is MOVE, LIFT, POSITION, ROTATE, EDIT, VIEW; scrolling up steps back, so three steps from MOVE
                    BuildPipelineClient.cycleAnchorTool(1);           // MOVE -> VIEW
                    BuildPipelineClient.cycleAnchorTool(1);           // VIEW -> EDIT
                    BuildPipelineClient.cycleAnchorTool(1);           // EDIT -> ROTATE
                    BuildPipelineClient.useAnchorTool(1, false);
                })
                .check("rotate-tool-quarter-turn", () -> {
                    BlockSet now = BuildPipelineClient.getAnchorBlocks();
                    List<String> f = new ArrayList<>();
                    if (BuildPipelineClient.getAnchorTool() != BuildPipelineClient.AnchorTool.ROTATE) f.add("tool is " + BuildPipelineClient.getAnchorTool());
                    if (now.validCount() != anchorBefore.validCount()) f.add("count " + anchorBefore.validCount() + " -> " + now.validCount());
                    String before = spans(anchorBefore), after = spans(now);
                    String[] s = before.split("x");
                    if (!after.equals(s[2] + "x" + s[1] + "x" + s[0])) f.add("footprint " + before + " -> " + after + ", expected the x/z spans swapped");
                    return f;
                })
                .run(() -> {
                    anchorBefore = BuildPipelineClient.getAnchorBlocks();
                    BuildPipelineClient.buildAnchor();
                })
                .waitTicks(SETTLE)
                .check("server-world-matches-preview", () -> {
                    List<String> f = new ArrayList<>();
                    Set<BlockPos> want = new HashSet<>(anchorBefore.validPositions());
                    int[] b = bounds(anchorBefore);
                    int[] stray = {0};
                    Set<BlockPos> missing = new HashSet<>(want);
                    onServer(p -> {
                        var level = p.serverLevel();
                        for (int x = b[0] - 2; x <= b[3] + 2; x++)
                            for (int z = b[2] - 2; z <= b[5] + 2; z++) {
                                BlockPos pos = new BlockPos(x, b[1], z);
                                boolean stone = level.getBlockState(pos).is(Blocks.STONE);
                                if (stone && want.contains(pos)) missing.remove(pos);
                                else if (stone) stray[0]++;
                            }
                        return null;
                    });
                    if (!missing.isEmpty()) f.add(missing.size() + " previewed blocks missing on the server, e.g. " + missing.iterator().next());
                    if (stray[0] > 0) f.add(stray[0] + " stone blocks the preview never showed");
                    if (BuildPipelineClient.previewLocked) f.add("anchor should release after building");
                    return f;
                });
    }

    // =============================================================================================
    // Generic checks and helpers
    // =============================================================================================

    /** Client vs server: the open menu's slots, the cursor, and the player inventory. */
    static List<String> ghostDiff() {
        Snap client = Snap.of(Minecraft.getInstance().player);
        Snap server = onServer(Snap::of);
        List<String> fails = new ArrayList<>();
        diffLists("menu slot", client.menu, server.menu, fails);
        diffLists("inventory slot", client.inventory, server.inventory, fails);
        if (!client.carried.equals(server.carried)) fails.add("carried client=" + client.carried + " server=" + server.carried);
        return fails;
    }

    static void diffLists(String what, List<String> client, List<String> server, List<String> fails) {
        if (client.size() != server.size()) {
            fails.add(what + " count client=" + client.size() + " server=" + server.size());
            return;
        }
        for (int i = 0; i < server.size(); i++) {
            if (!client.get(i).equals(server.get(i))) {
                fails.add("GHOST " + what + " " + i + " client=" + client.get(i) + " server=" + server.get(i));
            }
        }
    }

    record Snap(List<String> menu, List<String> inventory, String carried) {
        static Snap of(Player p) {
            List<String> menu = new ArrayList<>();
            for (Slot slot : p.containerMenu.slots) menu.add(key(slot.getItem()));
            List<String> inv = new ArrayList<>();
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) inv.add(key(p.getInventory().getItem(i)));
            return new Snap(menu, inv, key(p.containerMenu.getCarried()));
        }
    }

    /** Stable identity for comparing stacks across sides: item id + count. Components deliberately excluded
     * (cooldowns/energy tick independently on each side and would false-positive). */
    static String key(ItemStack s) {
        if (s.isEmpty()) return "-";
        return BuiltInRegistries.ITEM.getKey(s.getItem()) + (s.getCount() > 1 ? "x" + s.getCount() : "");
    }

    /** Every attribute the server player has, by id. Use for parity oracles. */
    static Map<String, Double> attributes(ServerPlayer p) {
        Map<String, Double> values = new LinkedHashMap<>();
        BuiltInRegistries.ATTRIBUTE.holders().forEach(h -> {
            if (p.getAttributes().hasAttribute(h)) values.put(h.key().location().toString(), p.getAttributeValue(h));
        });
        return values;
    }

    /** Differences between two attribute snapshots, beyond float noise. */
    static List<String> diffAttributes(String labelA, Map<String, Double> a, String labelB, Map<String, Double> b) {
        List<String> fails = new ArrayList<>();
        Set<String> keys = new TreeSet<>(a.keySet());
        keys.addAll(b.keySet());
        for (String k : keys) {
            double x = a.getOrDefault(k, Double.NaN);
            double y = b.getOrDefault(k, Double.NaN);
            if (Double.isNaN(x) != Double.isNaN(y) || Math.abs(x - y) > 1e-6) {
                fails.add("attribute " + k + " " + labelA + "=" + x + " " + labelB + "=" + y);
            }
        }
        return fails;
    }

    static void clearPlayer(ServerPlayer p) {
        p.containerMenu.setCarried(ItemStack.EMPTY);
        p.getInventory().clearContent();
    }

    /** Run on the server thread and wait for the result. Blocks the client tick briefly - fine for tests. */
    static <T> T onServer(Function<ServerPlayer, T> fn) {
        Minecraft mc = Minecraft.getInstance();
        IntegratedServer server = mc.getSingleplayerServer();
        return server.submit(() -> fn.apply(server.getPlayerList().getPlayer(mc.player.getUUID()))).join();
    }

    /** A left-click on a slot of the open menu, through the real client->server path. */
    static void click(Slot slot) {
        Minecraft mc = Minecraft.getInstance();
        if (slot == null) {
            fail("click", "target slot not found in open menu");
            return;
        }
        mc.gameMode.handleInventoryMouseClick(mc.player.containerMenu.containerId, slot.index, 0, ClickType.PICKUP, mc.player);
    }

    /** Select a hotbar slot on both sides, then right-click with it (the real use-item path). */
    static void useHotbar(int hotbarSlot) {
        Minecraft mc = Minecraft.getInstance();
        mc.player.getInventory().selected = hotbarSlot;
        mc.getConnection().send(new ServerboundSetCarriedItemPacket(hotbarSlot));
        mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
    }

    static Slot firstEmptyPlayerSlot() {
        Player player = Minecraft.getInstance().player;
        for (Slot slot : player.containerMenu.slots) {
            if (slot.container == player.getInventory() && !slot.hasItem()) return slot;
        }
        return null;
    }

    // =============================================================================================
    // Seq: a scenario's steps. A step returns true when done, false to be called again next tick.
    // =============================================================================================

    static final class Seq {
        final String name;
        final List<BooleanSupplier> steps = new ArrayList<>();

        Seq(String name) {
            this.name = name;
            steps.add(() -> {
                log("-- scenario: " + name);
                return true;
            });
        }

        Seq run(Runnable action) {
            steps.add(() -> {
                action.run();
                return true;
            });
            return this;
        }

        Seq onServerRun(java.util.function.Consumer<ServerPlayer> action) {
            return run(() -> onServer(p -> {
                action.accept(p);
                return null;
            }));
        }

        Seq waitTicks(int n) {
            int[] left = {n};
            steps.add(() -> --left[0] <= 0);
            return this;
        }

        Seq waitUntil(BooleanSupplier condition, int timeoutTicks, String failMessage) {
            int[] left = {timeoutTicks};
            steps.add(() -> {
                if (condition.getAsBoolean()) return true;
                if (--left[0] > 0) return false;
                fail(name, failMessage);
                return true;
            });
            return this;
        }

        /** Run checks; if anything fails, wait {@link #RECHECK} ticks and record the re-check instead. */
        Seq check(String checkName, Supplier<List<String>> checks) {
            steps.add(() -> {
                if (checks.get().isEmpty()) {
                    record(checkName, List.of());
                    // Let a few frames render the new state first, or the picture shows the previous one
                    int[] frames = {SHOT_DELAY};
                    queueFront(List.of(() -> --frames[0] <= 0, () -> {
                        screenshot(checkName);
                        return true;
                    }));
                    return true;
                }
                int[] left = {RECHECK};
                queueFront(List.of(() -> --left[0] <= 0, () -> {
                    record(checkName, checks.get());
                    screenshot(checkName);
                    return true;
                }));
                return true;
            });
            return this;
        }

        /** Build more steps at run time (e.g. after reading state) and run them next. */
        Seq then(Supplier<Seq> later) {
            steps.add(() -> {
                queueFront(later.get().steps);
                return true;
            });
            return this;
        }

        Seq screenshotStep(String shotName) {
            return run(() -> screenshot(shotName));
        }
    }

    // =============================================================================================
    // Engine
    // =============================================================================================

    private static final Deque<BooleanSupplier> STEPS = new ArrayDeque<>();
    private static final List<String> REPORT = new ArrayList<>();
    private static boolean running;
    private static boolean worldRequested;
    private static boolean autoStarted;
    private static int failures;
    private static int shot;

    @SubscribeEvent
    static void onRegisterCommands(RegisterClientCommandsEvent event) {
        if (FMLEnvironment.production) return;
        event.getDispatcher().register(Commands.literal(PREFIX + "selftest").executes(ctx -> {
            start("manual", SelfTest::manualSuite, false);
            return 1;
        }));
    }

    /** Dev runs are silent: nothing here tests audio, and the game runs on a machine someone is working near. */
    static void mute(Minecraft mc) {
        var master = mc.options.getSoundSourceOptionInstance(net.minecraft.sounds.SoundSource.MASTER);
        if (master.get() > 0) master.set(0.0);
    }

    @SubscribeEvent
    static void onClientTick(ClientTickEvent.Post event) {
        if (FMLEnvironment.production) return;
        Minecraft mc = Minecraft.getInstance();

        if (AUTO) {
            mute(mc);
            mc.options.pauseOnLostFocus = false; // unattended: the window is rarely focused
            // A fresh game directory (no options.txt) opens the accessibility onboarding screen instead
            // of the title screen on first launch - accept either, or an unattended run waits forever.
            // The title screen exists while the loading overlay still covers it; a big modpack never
            // finishes that overlay if a world load starts underneath it.
            if (!worldRequested && mc.getOverlay() == null
                    && (mc.screen instanceof TitleScreen || mc.screen instanceof AccessibilityOnboardingScreen)) {
                worldRequested = true;
                createScratchWorld(mc);
            }
            if (!autoStarted && mc.player != null && mc.getSingleplayerServer() != null) {
                autoStarted = true;
                int[] warmup = {60}; // let the fresh world finish joining
                STEPS.add(() -> --warmup[0] <= 0);
                start("suite in scratch world " + WORLD, SelfTest::suite, true);
            }
        }

        if (running && mc.player == null) {
            fail("session", "left the world mid-run (disconnect/kick/crash) - see latest.log");
            running = false;
            writeReport();
            if (AUTO) mc.stop();
            return;
        }

        while (running && !STEPS.isEmpty()) {
            // Poll BEFORE running: steps may push follow-ups to the front, and removing "the first
            // element" afterwards would drop the follow-up instead of the step itself.
            BooleanSupplier step = STEPS.pollFirst();
            if (!step.getAsBoolean()) {
                STEPS.addFirst(step);
                return;
            }
        }
    }

    private static void start(String mode, java.util.function.Consumer<List<Seq>> build, boolean quitAfter) {
        if (running) return;
        running = true;
        failures = 0;
        shot = 0;
        REPORT.clear();
        List<Seq> seqs = new ArrayList<>();
        build.accept(seqs);
        log("start: " + mode + " (" + seqs.size() + " scenario(s))");
        for (Seq s : seqs) STEPS.addAll(s.steps);
        STEPS.add(() -> {
            log("done: " + (failures == 0 ? "ALL PASS" : failures + " FAILURE(S)"));
            writeReport();
            if (quitAfter) {
                int[] left = {60}; // screenshots finish writing on the io pool
                STEPS.addLast(() -> {
                    if (--left[0] > 0) return false;
                    Minecraft.getInstance().stop();
                    return true;
                });
            } else {
                STEPS.addLast(() -> {
                    running = false;
                    return true;
                });
            }
            return true;
        });
    }

    private static void createScratchWorld(Minecraft mc) {
        // QuickPlay refuses a world that doesn't exist, so create it ourselves - fresh every run.
        Path dir = mc.gameDirectory.toPath().resolve("saves").resolve(WORLD);
        if (Files.exists(dir)) {
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException e) {
                LOG.error("selftest: couldn't delete old scratch world", e);
            }
        }
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        LevelSettings settings = new LevelSettings(WORLD, GameType.SURVIVAL, false, Difficulty.PEACEFUL, true,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel(WORLD, settings, new WorldOptions(0L, false, false),
                access -> access.registryOrThrow(Registries.WORLD_PRESET)
                        .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(),
                new TitleScreen());
    }

    static void queueFront(List<BooleanSupplier> seq) {
        for (int i = seq.size() - 1; i >= 0; i--) STEPS.addFirst(seq.get(i));
    }

    static void screenshot(String name) {
        Minecraft mc = Minecraft.getInstance();
        // Flat filename: Screenshot.grab creates run/screenshots/ but not subdirectories.
        String file = String.format("%s-selftest-%02d-%s.png", PREFIX, shot++, name);
        Screenshot.grab(mc.gameDirectory, file, mc.getMainRenderTarget(), msg -> {});
    }

    static void record(String name, List<String> fails) {
        if (fails.isEmpty()) {
            log("PASS " + name);
        } else {
            failures++;
            log("FAIL " + name);
            new LinkedHashSet<>(fails).forEach(f -> log("    " + f));
        }
    }

    static void fail(String name, String why) {
        record(name, List.of(why));
    }

    static void log(String line) {
        REPORT.add(line);
        LOG.info("selftest: {}", line);
    }

    private static void writeReport() {
        try {
            Files.write(Minecraft.getInstance().gameDirectory.toPath().resolve(PREFIX + "-selftest.txt"), REPORT);
        } catch (IOException e) {
            LOG.error("selftest: couldn't write report", e);
        }
    }
}
