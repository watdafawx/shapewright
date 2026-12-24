package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient.AnchorTool;
import io.github.watdafawx.shapewright.buildpipeline.ExternalAnchor;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.client.WandControls;
import io.github.watdafawx.shapewright.drones.client.renderer.StationGhosts;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import io.github.watdafawx.shapewright.drones.init.DroneItems;
import io.github.watdafawx.shapewright.drones.security.StationSessions;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import io.github.watdafawx.shapewright.drones.client.gui.DroneStationScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Rotation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * The Architect's Wand moves the schematic like a Shapewright anchor: holding the linked wand shows the ghost blocks
 * and the tool bar, Up/Down and Rotate change the server's placement, and Position puts it where the player looks.
 * Runs only with AE2 in the run's mods.
 */
final class DroneWandTest {
    private static final BlockPos STATION = new BlockPos(9400, -60, 9400);

    private DroneWandTest() {}

    private static DroneStationBlockEntity clientStation() {
        var level = Minecraft.getInstance().level;
        return level != null && level.getBlockEntity(STATION) instanceof DroneStationBlockEntity s ? s : null;
    }

    private static <T> T onServerStation(java.util.function.Function<DroneStationBlockEntity, T> read) {
        AtomicReference<T> out = new AtomicReference<>();
        var server = Minecraft.getInstance().getSingleplayerServer();
        server.executeBlocking(() -> {
            if (server.overworld().getBlockEntity(STATION) instanceof DroneStationBlockEntity s) out.set(read.apply(s));
        });
        return out.get();
    }

    private static boolean unloaded() {
        Minecraft mc = Minecraft.getInstance();
        var server = mc.getSingleplayerServer();
        return !mc.level.isLoaded(STATION) && server.submit(() -> !server.overworld().isLoaded(STATION)).join();
    }

    private static void selectTool(AnchorTool wanted) {
        for (int i = 0; i < WandControls.TOOLS.size() && WandControls.tool() != wanted; i++) WandControls.cycle(-1);
    }

    static SelfTest.Seq scenario() {
        Path[] dir = {null};
        BlockPos[] before = {null};
        BlockPos[] expected = {null};
        return new SelfTest.Seq("drone-wand")
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.getToasts().clear();
                    mc.getWindow().setWindowed(1920, 1080);
                    mc.resizeDisplay();
                    dir[0] = mc.gameDirectory.toPath().resolve("eb-drone-wand-test");
                    try {
                        DronePickerTest.writeFixtures(dir[0]);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION.getX() + 0.5, STATION.getY() + 4, STATION.getZ() - 12.5, 0, 25);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION);
                    try {
                        be.replaceBlueprint("DroneHut.schem", Files.readAllBytes(dir[0].resolve("Village/DroneHut.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(new BlockPos(0, 1, 4));
                    // What sneak + right-click on the station does
                    StationSessions.grant(p, STATION);
                    ItemStack wand = new ItemStack(DroneItems.ARCHITECTS_WAND.get());
                    CompoundTag tag = new CompoundTag();
                    tag.putInt("LinkedX", STATION.getX());
                    tag.putInt("LinkedY", STATION.getY());
                    tag.putInt("LinkedZ", STATION.getZ());
                    wand.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
                    p.setItemInHand(InteractionHand.MAIN_HAND, wand);
                })
                .waitUntil(() -> {
                    var s = clientStation();
                    return s != null && s.getBlueprint() != null && StationGhosts.model(s) != null;
                }, 400, "the ghost blocks never appeared while holding the wand")
                .check("drone-wand-ghost", () -> {
                    List<String> f = new ArrayList<>();
                    var s = clientStation();
                    if (s == null) return List.of("no station on the client");
                    if (ExternalAnchor.Holder.active() != WandControls.INSTANCE) f.add("the wand tool bar is not active");
                    var model = StationGhosts.model(s);
                    if (model == null || model.count() != 73) f.add("ghost has " + (model == null ? null : model.count()) + " blocks, want 73");
                    if (s.isPreviewing) f.add("the shared preview was switched on; only the wand holder should see it");
                    return f;
                })
                .run(() -> {
                    selectTool(AnchorTool.LIFT);
                    before[0] = clientStation().getPreviewOffset();
                    WandControls.use(1, false);
                    WandControls.use(1, true);
                })
                .waitUntil(() -> before[0].above(6).equals(onServerStation(DroneStationBlockEntity::getPreviewOffset)), 60,
                        "Up/Down did not raise the schematic by 6 on the server")
                .check("drone-wand-lift", () -> {
                    BlockPos server = onServerStation(DroneStationBlockEntity::getPreviewOffset);
                    return before[0].above(6).equals(server) ? List.of() : List.of("server offset " + server + ", want " + before[0].above(6));
                })
                .run(() -> {
                    selectTool(AnchorTool.ROTATE);
                    WandControls.use(1, false);
                })
                .waitUntil(() -> onServerStation(DroneStationBlockEntity::getPreviewRotation) == Rotation.CLOCKWISE_90, 60,
                        "Rotate did not turn the schematic on the server")
                .waitTicks(10) // the turned ghost is worked out, then swings round
                .check("drone-wand-rotate", () -> onServerStation(DroneStationBlockEntity::getPreviewRotation) == Rotation.CLOCKWISE_90
                        ? List.of() : List.of("rotation " + onServerStation(DroneStationBlockEntity::getPreviewRotation)))
                .run(() -> {
                    selectTool(AnchorTool.POSITION);
                    Minecraft.getInstance().player.setXRot(40); // the ground in front, past the station
                })
                .waitTicks(2)
                .run(() -> {
                    expected[0] = WandControls.positionOffset();
                    if (expected[0] == null) SelfTest.fail("drone-wand-position", "Position found no spot to move to");
                    else WandControls.rightClick();
                })
                .waitUntil(() -> expected[0] == null || expected[0].equals(onServerStation(DroneStationBlockEntity::getPreviewOffset)), 60,
                        "Position's right-click did not move the schematic on the server")
                .waitTicks(10) // glide
                .check("drone-wand-position", () -> {
                    if (expected[0] == null) return List.of("no target");
                    BlockPos server = onServerStation(DroneStationBlockEntity::getPreviewOffset);
                    return expected[0].equals(server) ? List.of() : List.of("server offset " + server + ", want " + expected[0]);
                })
                // Sessions are lost after an hour or a restart; the saved wand link must renew one, not refuse
                .onServerRun(p -> StationSessions.clear(p.serverLevel(), STATION))
                .run(() -> {
                    selectTool(AnchorTool.LIFT);
                    before[0] = clientStation().getPreviewOffset();
                    WandControls.use(1, false);
                })
                .waitUntil(() -> before[0].above().equals(onServerStation(DroneStationBlockEntity::getPreviewOffset)), 60,
                        "after the session expired, the wand could not move the schematic")
                .check("drone-wand-renew", () -> List.of())
                .run(() -> {
                    selectTool(AnchorTool.VIEW);
                    WandControls.openLinked();
                })
                .check("drone-wand-open", () -> net.minecraft.client.Minecraft.getInstance().screen instanceof DroneStationScreen
                        ? List.of() : List.of("Open Station did not open the screen"))
                .run(() -> {
                    Minecraft.getInstance().setScreen(null);
                    before[0] = clientStation().getPreviewOffset();
                })
                .onServerRun(p -> p.teleportTo(p.serverLevel(), STATION.getX() + 248.5, STATION.getY() + 4, STATION.getZ() + 0.5, 0, 25))
                .waitUntil(DroneWandTest::unloaded, 240, "station still loaded before remote open")
                .run(WandControls::openLinked)
                .waitUntil(() -> DroneStationScreen.remoteAt(STATION) != null
                        && DroneStationScreen.remoteAt(STATION).getBlueprint() != null, 100, "remote schematic missing")
                .check("drone-wand-remote", () -> before[0].equals(DroneStationScreen.remoteAt(STATION).getPreviewOffset())
                        ? List.of() : List.of("remote station offset mismatch"))
                .run(() -> net.minecraft.client.Minecraft.getInstance().setScreen(null))
                .waitUntil(DroneWandTest::unloaded, 240, "station ticket did not expire")
                .check("drone-wand-release", () -> List.of())
                // The range counts from the schematic's nearest edge: a 392-wide one may sit centred on its station
                .check("drone-wand-range", () -> {
                    List<String> f = new ArrayList<>();
                    int h = io.github.watdafawx.shapewright.drones.config.StationConfig.maxOffsetHorizontal();
                    var dims = new BlockPos(392, 262, 392);
                    var centred = new BlockPos(-196, 0, -196);
                    var got = io.github.watdafawx.shapewright.drones.security.DroneSecurity.clampOffset(centred, dims, Rotation.NONE);
                    if (!got.equals(centred)) f.add("centred big schematic clamped to " + got);
                    got = io.github.watdafawx.shapewright.drones.security.DroneSecurity.clampOffset(new BlockPos(h + 50, 0, -h - 391 - 50), dims, Rotation.NONE);
                    if (!got.equals(new BlockPos(h, 0, -h - 391))) f.add("far schematic clamped to " + got + ", want " + new BlockPos(h, 0, -h - 391));
                    return f;
                })
                .run(() -> {
                    if (dir[0] != null && Files.exists(dir[0])) {
                        try (Stream<Path> walk = Files.walk(dir[0])) {
                            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                        } catch (IOException e) {
                            SelfTest.log("drone-wand: couldn't delete the fixtures: " + e);
                        }
                    }
                })
                // Far from the station but near a schematic moved away from it: the wand still works there
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setChunkForced(STATION.getX() >> 4, STATION.getZ() >> 4, true);
                    var be = (DroneStationBlockEntity) level.getBlockEntity(STATION);
                    be.setPreviewOffset(new BlockPos(0, 1, io.github.watdafawx.shapewright.drones.config.StationConfig.maxOffsetHorizontal()));
                    double range = io.github.watdafawx.shapewright.drones.config.StationConfig.maxWandDistance();
                    p.teleportTo(level, STATION.getX() + 0.5, STATION.getY() + 4,
                            STATION.getZ() + be.getPreviewOffset().getZ() + range - 20, 0, 25);
                })
                .waitTicks(20)
                .onServerRun(p -> {
                    double range = io.github.watdafawx.shapewright.drones.config.StationConfig.maxWandDistance();
                    if (p.distanceToSqr(STATION.getCenter()) <= range * range) SelfTest.fail("drone-wand-far", "the player is not beyond the station's range");
                    else if (!io.github.watdafawx.shapewright.drones.security.DroneSecurity.canUseStation(p, STATION))
                        SelfTest.fail("drone-wand-far", "refused near the schematic, far from the station");
                    ItemStack wand = p.getMainHandItem();
                    p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    if (io.github.watdafawx.shapewright.drones.security.DroneSecurity.canUseStation(p, STATION))
                        SelfTest.fail("drone-wand-far", "allowed without the wand, out of reach");
                    p.setItemInHand(InteractionHand.MAIN_HAND, wand);
                    p.serverLevel().setChunkForced(STATION.getX() >> 4, STATION.getZ() >> 4, false);
                })
                .check("drone-wand-far", List::of)
                .onServerRun(p -> {
                    p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                    p.serverLevel().removeBlock(STATION, false);
                });
    }
}
