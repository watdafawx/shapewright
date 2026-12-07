package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.UndoPacket;
import io.github.watdafawx.shapewright.render.BigGhost;
import io.github.watdafawx.shapewright.render.BuildAnimations;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Selftests for gradual, animated and huge builds, over generated solid-box schematics. Oracle: the number of
 * stone blocks in the server world, counted against the box written into the schematic.
 */
final class BigBuildTest {

    private static final int SMALL = 10 * 6 * 10;
    private static final int BIG = 60 * 40 * 60;

    private static String savedConfig;
    private static BlockPos origin;
    private static BigGhost.Model model;
    private static long started, lastTick, longestGap;

    private BigBuildTest() {}

    private static void box(Path file, int w, int h, int l) {
        Map<Cell, net.minecraft.world.level.block.state.BlockState> cells = new LinkedHashMap<>();
        for (int y = 0; y < h; y++)
            for (int z = 0; z < l; z++)
                for (int x = 0; x < w; x++) cells.put(new Cell(x, y, z), Blocks.STONE.defaultBlockState());
        try {
            Files.createDirectories(file.getParent());
            SchematicWriter.write(file, cells);
        } catch (IOException e) {
            SelfTest.fail("big-build", "cannot write " + file + ": " + e);
        }
    }

    private static Path folder() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("eb-big-build-test");
    }

    private static ShapeParams shape(String name) {
        return ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(name);
    }

    /** Survival or creative player high above {@code x}, looking down at the ground, with the shape selected. */
    private static SelfTest.Seq stand(SelfTest.Seq seq, int x, GameType mode, int stacks, String schematic) {
        return seq.onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(mode);
                    for (int i = 0; i < stacks; i++) p.getInventory().setItem(i, new ItemStack(Items.STONE, 64));
                    p.teleportTo(x + 0.5, 20, 0.5);
                    p.setNoGravity(true);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
                })
                .waitTicks(60)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
                    mc.getToasts().clear();
                    mc.setScreen(null);
                    mc.player.setXRot(90);
                    mc.player.setYRot(0);
                    mc.player.getInventory().selected = 0;
                    mc.getConnection().send(new net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket(0));
                    BuildPipelineClient.clearAnchor();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(shape(schematic));
                });
    }

    private static int stone(int x, int radius, int height) {
        return SelfTest.onServer(p -> {
            var level = p.serverLevel();
            var pos = new BlockPos.MutableBlockPos();
            int n = 0;
            for (int dx = -radius; dx <= radius; dx++)
                for (int dz = -radius; dz <= radius; dz++)
                    for (int y = -60; y < -60 + height; y++)
                        if (level.getBlockState(pos.set(x + dx, y, dz)).is(Blocks.STONE)) n++;
            return n;
        });
    }

    private static boolean building() {
        return SelfTest.onServer(p -> BuildQueue.isBuilding(p.getUUID()));
    }

    private static int stoneItems() {
        return SelfTest.onServer(p -> p.getInventory().countItem(Items.STONE));
    }

    private static List<String> expect(String what, int want, int got) {
        return want == got ? List.of() : List.of(what + ": expected " + want + ", got " + got);
    }

    private static void setUp() {
        savedConfig = ServerConfig.INSTANCE.toJson();
        ServerConfig c = ServerConfig.INSTANCE;
        c.animateBuilds = true;
        c.blocksPerTick = 1000;
        c.creativeMaxBlocksPlaced = 2_000_000;
        c.survivalMaxBlocksPlaced = 2000;
        c.creativeMaxBlocksPerAxis = 1000;
        c.survivalMaxBlocksPerAxis = 64;
        c.creativeReach = 200;
        c.survivalReach = 200;
        box(folder().resolve("EbSmall.schem"), 10, 6, 10);
        box(folder().resolve("EbBig.schem"), 60, 40, 60);
        SchematicLibrary.setExtraFolders(List.of(folder()));
    }

    private static void tearDown() {
        ServerConfig.INSTANCE.copyFrom(ServerConfig.fromJson(savedConfig));
        SchematicLibrary.setExtraFolders(List.of());
        BuildPipelineClient.clearAnchor();
        BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED);
    }

    /** Creative: a build grows into place over several ticks, then undo removes it. */
    static SelfTest.Seq animated() {
        SelfTest.Seq seq = new SelfTest.Seq("animated-build").run(BigBuildTest::setUp);
        stand(seq, 5000, GameType.CREATIVE, 1, "EbSmall")
                .waitTicks(SelfTest.SETTLE)
                .run(BuildPipelineClient::togglePreviewLock)
                .run(() -> {
                    started = System.nanoTime();
                    BuildPipelineClient.buildAnchor();
                })
                .waitTicks(18) // long enough to be a few layers up
                .run(() -> {
                    int placed = stone(5000, 12, 8), growing = BuildAnimations.activeCount();
                    SelfTest.log("animated-build: mid-way " + placed + " placed, " + growing + " growing");
                    List<String> f = new ArrayList<>();
                    if (placed <= 0 || placed >= SMALL) f.add("not placed gradually: " + placed + " of " + SMALL);
                    if (growing <= 0) f.add("no blocks growing on the client");
                    int top = 0;
                    for (int h = 1; h <= 8; h++) if (stone(5000, 12, h) > stone(5000, 12, h - 1)) top = h;
                    if (top > 1 && stone(5000, 12, top - 1) != (top - 1) * 100) {
                        f.add("layer " + top + " started before the ones below were full: " + stone(5000, 12, top - 1));
                    }
                    SelfTest.record("animated-mid-way", f);
                    SelfTest.screenshot("animated-mid-way");
                })
                .waitUntil(() -> !building(), 300, "the build never finished")
                .run(() -> SelfTest.log("animated-build: " + SMALL + " blocks took " + (System.nanoTime() - started) / 1_000_000 + " ms"))
                .waitTicks(30)
                .check("animated-done", () -> {
                    List<String> f = new ArrayList<>(expect("stone placed", SMALL, stone(5000, 12, 8)));
                    f.addAll(expect("blocks still growing", 0, BuildAnimations.activeCount()));
                    return f;
                })
                .run(() -> PacketHandler.sendToServer(new UndoPacket()))
                .waitTicks(SelfTest.SETTLE)
                .check("animated-undone", () -> expect("stone after undo", 0, stone(5000, 12, 8)));
        // Survival: undo while it is still building gives every item back
        stand(seq, 5200, GameType.SURVIVAL, 12, "EbSmall")
                .waitTicks(SelfTest.SETTLE)
                .run(BuildPipelineClient::togglePreviewLock)
                .run(BuildPipelineClient::buildAnchor)
                .waitTicks(14)
                .check("survival-paid", () -> expect("stone items left", 12 * 64 - SMALL, stoneItems()))
                .run(() -> PacketHandler.sendToServer(new UndoPacket()))
                .waitTicks(SelfTest.SETTLE)
                .check("survival-undo-mid-build", () -> {
                    List<String> f = new ArrayList<>(expect("stone items back", 12 * 64, stoneItems()));
                    f.addAll(expect("stone in world", 0, stone(5200, 12, 8)));
                    return f;
                })
                .run(BigBuildTest::tearDown);
        return seq;
    }

    /** A 144,000 block schematic: background ghost, moving it, building it, undoing it, and one-click building. */
    static SelfTest.Seq huge() {
        SelfTest.Seq seq = new SelfTest.Seq("big-build").run(BigBuildTest::setUp);
        stand(seq, 6000, GameType.CREATIVE, 1, "EbBig")
                .run(() -> {
                    started = lastTick = System.nanoTime();
                    longestGap = 0;
                })
                .waitUntil(() -> {
                    long now = System.nanoTime();
                    longestGap = Math.max(longestGap, now - lastTick);
                    lastTick = now;
                    var view = BuildPipelineClient.getBigView();
                    return view != null && view.state().model() != null;
                }, 600, "the big ghost preview never appeared")
                .run(() -> SelfTest.log("big-build: ghost ready after " + (System.nanoTime() - started) / 1_000_000
                        + " ms, longest client tick gap " + longestGap / 1_000_000 + " ms"))
                .waitTicks(SelfTest.SETTLE)
                .check("big-ghost", () -> {
                    var view = BuildPipelineClient.getBigView();
                    if (view == null || view.state().model() == null) return List.of("no big preview");
                    model = view.state().model();
                    return expect("blocks in the preview", BIG, model.count());
                })
                .run(() -> SelfTest.log("big-build: fps with the ghost " + Minecraft.getInstance().getFps()))
                .run(BuildPipelineClient::togglePreviewLock)
                .waitTicks(5)
                .run(() -> {
                    origin = BuildPipelineClient.getBigView() == null ? null : BuildPipelineClient.getBigView().origin();
                    BuildPipelineClient.useAnchorTool(1, true); // move 5 away
                })
                .waitTicks(5)
                .check("big-ghost-moved", () -> {
                    var view = BuildPipelineClient.getBigView();
                    if (!BuildPipelineClient.previewLocked || view == null || origin == null) return List.of("preview did not lock");
                    List<String> f = new ArrayList<>(expect("blocks moved", 5, view.origin().distManhattan(origin)));
                    if (view.state().model() != model) f.add("moving it prepared the preview again");
                    return f;
                })
                .run(() -> BuildPipelineClient.useAnchorTool(-1, true))
                .waitTicks(5)
                .run(() -> {
                    started = System.nanoTime();
                    BuildPipelineClient.buildAnchor();
                })
                .waitUntil(BigBuildTest::building, 600, "the server never started building")
                .run(() -> SelfTest.log("big-build: server took " + (System.nanoTime() - started) / 1_000_000 + " ms to start"))
                .waitTicks(40)
                .check("big-building", () -> {
                    int placed = stone(6000, 40, 42);
                    SelfTest.log("big-build: " + placed + " placed after 40 ticks, " + BuildAnimations.activeCount() + " growing");
                    return placed > 0 && placed < BIG ? List.of() : List.of("not placed gradually: " + placed);
                })
                .waitUntil(() -> !building(), 1200, "the big build never finished")
                .waitTicks(SelfTest.SETTLE)
                .check("big-built", () -> expect("stone placed", BIG, stone(6000, 40, 42)))
                .run(() -> {
                    started = System.nanoTime();
                    PacketHandler.sendToServer(new UndoPacket());
                })
                .waitUntil(() -> SelfTest.onServer(p -> BuildQueue.isRestoring(p.getUUID())), 600, "undo was not spread over ticks")
                .run(() -> SelfTest.log("big-build: undo started after " + (System.nanoTime() - started) / 1_000_000 + " ms"))
                .waitUntil(() -> !building(), 1200, "the undo never finished")
                .check("big-undone", () -> expect("stone after undo", 0, stone(6000, 40, 42)));
        // One click without locking, then undo before it is through
        stand(seq, 6200, GameType.CREATIVE, 1, "EbBig")
                .waitUntil(() -> BuildPipelineClient.getBigView() != null && BuildPipelineClient.getBigView().state().model() != null,
                        600, "no big preview for the one-click build")
                .run(() -> BuildPipelineClient.handleRightClick(Minecraft.getInstance()))
                .waitUntil(BigBuildTest::building, 600, "one click did not start a build")
                .waitTicks(30)
                .run(() -> PacketHandler.sendToServer(new UndoPacket()))
                .waitTicks(5)
                .waitUntil(() -> !building(), 1200, "the queue never emptied after undoing mid-build")
                .waitTicks(SelfTest.SETTLE)
                .check("big-undo-mid-build", () -> expect("stone after undo", 0, stone(6200, 40, 42)))
                .run(BigBuildTest::tearDown);
        return seq;
    }

    /** Air in the top ground layer around {@code x}: what a break there has taken out. */
    private static int holes(int x) {
        return SelfTest.onServer(p -> {
            var pos = new BlockPos.MutableBlockPos();
            int n = 0;
            for (int dx = -70; dx <= 70; dx++)
                for (int dz = -70; dz <= 70; dz++)
                    if (p.serverLevel().getBlockState(pos.set(x + dx, -61, dz)).isAir()) n++;
            return n;
        });
    }

    private static void leftClick() {
        BuildPipelineClient.handleLeftClick(Minecraft.getInstance());
    }

    /** A break over the threshold waits for a second left-click on the same block. */
    static SelfTest.Seq confirmBreak() {
        SelfTest.Seq seq = new SelfTest.Seq("confirm-break").run(BigBuildTest::setUp);
        stand(seq, 6400, GameType.CREATIVE, 1, "EbBig")
                .waitUntil(() -> BuildPipelineClient.getBigView() != null && BuildPipelineClient.getBigView().state().model() != null,
                        600, "no big preview to break with")
                .run(BigBuildTest::leftClick)
                .waitTicks(SelfTest.SETTLE)
                .check("break-asks-first", () -> expect("ground blocks gone after one click", 0, holes(6400)))
                .run(() -> Minecraft.getInstance().player.setXRot(70))
                .run(BigBuildTest::leftClick)
                .waitTicks(SelfTest.SETTLE)
                .check("break-other-spot-asks-again", () -> expect("ground blocks gone after clicking elsewhere", 0, holes(6400)))
                .run(BigBuildTest::leftClick)
                .waitTicks(5)
                .waitUntil(() -> !building(), 1200, "the break never finished")
                .waitTicks(SelfTest.SETTLE)
                .check("break-confirmed", () -> holes(6400) > 0 ? List.of() : List.of("the second click broke nothing"))
                .run(() -> PacketHandler.sendToServer(new UndoPacket()))
                .waitTicks(SelfTest.SETTLE)
                .waitUntil(() -> !building(), 1200, "the undo never finished")
                .check("break-undone", () -> expect("holes after undo", 0, holes(6400)))
                .run(BigBuildTest::tearDown);
        return seq;
    }

    /** A schematic over the block limit: using it says why instead of doing nothing. */
    static SelfTest.Seq tooBig() {
        ShapeGeneratorScreen[] screen = {null};
        return new SelfTest.Seq("too-big")
                .run(() -> {
                    box(folder().resolve("EbTooBig.schem"), 130, 130, 130);
                    SchematicLibrary.setExtraFolders(List.of(folder()));
                    Minecraft mc = Minecraft.getInstance();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED);
                    ShapeClientState.setActive(shape("EbTooBig"));
                    mc.gui.getChat().clearMessages(false);
                    screen[0] = new ShapeGeneratorScreen();
                    mc.setScreen(screen[0]);
                })
                .waitTicks(100)
                .check("too-big-screen", () -> Minecraft.getInstance().screen == screen[0] ? List.of() : List.of("generator closed"))
                .run(() -> {
                    try {
                        var use = ShapeGeneratorScreen.class.getDeclaredMethod("useShape"); // what the button does
                        use.setAccessible(true);
                        use.invoke(screen[0]);
                    } catch (ReflectiveOperationException e) {
                        SelfTest.fail("too-big", "cannot press Use: " + e);
                    }
                })
                .waitTicks(5)
                .check("too-big-refused", () -> {
                    List<String> f = new ArrayList<>();
                    if (Minecraft.getInstance().screen != screen[0]) f.add("the screen closed as if it had worked");
                    if (BuildModes.CLIENT.getBuildMode() == BuildModeEnum.SHAPE) f.add("switched to shape mode anyway");
                    return f;
                })
                .run(() -> Minecraft.getInstance().setScreen(new net.minecraft.client.gui.screens.ChatScreen("")))
                .waitTicks(10)
                .check("too-big-message", () -> chatText().contains("2000000") || chatText().contains("2,000,000")
                        ? List.of() : List.of("chat says: " + chatText()))
                .run(() -> {
                    Minecraft.getInstance().setScreen(null);
                    SchematicLibrary.setExtraFolders(List.of());
                });
    }

    private static String chatText() {
        var chat = Minecraft.getInstance().gui.getChat();
        StringBuilder out = new StringBuilder();
        try {
            for (var field : net.minecraft.client.gui.components.ChatComponent.class.getDeclaredFields()) {
                field.setAccessible(true);
                if (field.get(chat) instanceof List<?> list) {
                    for (Object o : list) {
                        if (o instanceof net.minecraft.client.GuiMessage m) out.append(m.content().getString()).append('\n');
                    }
                }
            }
        } catch (ReflectiveOperationException e) {
            return "unreadable: " + e;
        }
        return out.toString();
    }
}
