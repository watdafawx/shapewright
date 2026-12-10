package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.api.event.DroneStationEvent;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry.Placement;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * A Drone Station build (OP override, so no ME network) into a box flooded with water, with one chest in the way
 * whose break a listener refuses, the way Lootr refuses to let anyone but a sneaking player break its chests.
 * The build must finish (not halt on the chest), leave the chest, and leave no water where the schematic has air.
 * Runs only with AE2 in the run's mods.
 */
final class DroneFluidsTest {

    private DroneFluidsTest() {}

    private static final BlockPos STATION = new BlockPos(9500, -60, 9500);
    private static final BlockPos OFFSET = new BlockPos(0, 1, 4);

    private static volatile DroneStationEvent.BuildFinished finished;
    private static volatile BlockPos refuseAt;
    private static boolean listening;

    private static void onBreak(BlockEvent.BreakEvent event) {
        if (event.getPos().equals(refuseAt)) event.setCanceled(true);
    }

    private static void onFinished(DroneStationEvent.BuildFinished event) {
        if (event.getStation().getBlockPos().equals(STATION)) finished = event;
    }

    private static DroneStationBlockEntity serverStation(ServerLevel level) {
        return level.getBlockEntity(STATION) instanceof DroneStationBlockEntity s ? s : null;
    }

    static SelfTest.Seq scenario() {
        Path[] dir = {null};
        List<BlockPos> airCells = new ArrayList<>();
        int[] water = {0};
        return new SelfTest.Seq("drone-fluids")
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    dir[0] = mc.gameDirectory.toPath().resolve("eb-drone-fluids-test");
                    try {
                        DronePickerTest.writeFixtures(dir[0]);
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    if (!listening) {
                        NeoForge.EVENT_BUS.addListener(DroneFluidsTest::onBreak);
                        NeoForge.EVENT_BUS.addListener(DroneFluidsTest::onFinished);
                        listening = true;
                    }
                    finished = null;
                })
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), STATION.getX() + 0.5, STATION.getY() + 6, STATION.getZ() - 10.5, 0, 25);
                })
                .waitTicks(40)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    level.setBlockAndUpdate(STATION, DroneBlocks.DRONE_STATION.get().defaultBlockState());
                    var be = serverStation(level);
                    try {
                        be.replaceBlueprint("DroneHut.schem", Files.readAllBytes(dir[0].resolve("Village/DroneHut.schem")));
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    be.setPreviewOffset(OFFSET);
                })
                .waitUntil(() -> SelfTest.onServer(p -> serverStation(p.serverLevel()).getBlueprint() != null), 200,
                        "the schematic never loaded on the server")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    var be = serverStation(level);
                    Blueprint bp = be.getBlueprint();
                    var placement = new Placement(bp.dimensions(), be.getPreviewOffset(), Rotation.NONE);
                    airCells.clear();
                    for (int cell = 0; cell < bp.volume(); cell++) {
                        short pal = bp.get(cell);
                        BlockPos at = placement.world(bp, cell, STATION);
                        // Flood the whole box, without updates so it stays as placed
                        level.setBlock(at, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
                        if (pal < 0 || bp.palette()[pal].isAir()) airCells.add(at);
                    }
                    // A "Lootr chest" in the middle of the air: its break is refused
                    BlockPos chest = airCells.get(airCells.size() / 2);
                    level.setBlock(chest, Blocks.CHEST.defaultBlockState(), Block.UPDATE_CLIENTS);
                    refuseAt = chest;
                    be.requestBuild(p, ObstacleMode.CLEAR, true);
                    SelfTest.log("drone-fluids: " + bp.volume() + " cells flooded, " + airCells.size() + " air, chest at " + chest.toShortString());
                })
                .waitUntil(() -> finished != null, 6000, "the build never finished")
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    water[0] = 0;
                    for (BlockPos at : airCells) {
                        if (level.getFluidState(at).isEmpty() || at.equals(refuseAt)) continue; // the kept chest may be waterlogged
                        water[0]++;
                        SelfTest.log("drone-fluids: water left at " + at.toShortString() + ": " + level.getBlockState(at));
                    }
                })
                .check("drone-fluids", () -> {
                    List<String> f = new ArrayList<>();
                    var done = finished;
                    SelfTest.log("drone-fluids: outcome " + done.getOutcome() + ", message " + done.getMessage()
                            + ", skipped by events/refusals " + done.getSkippedByEvents() + ", water left in air cells " + water[0]);
                    if (!done.isCompleted()) f.add("build " + done.getOutcome() + ": " + done.getMessage());
                    if (done.getSkippedByEvents() < 1) f.add("the refused chest was not counted as skipped");
                    if (water[0] > 0) f.add(water[0] + " air cell(s) still hold water");
                    boolean chestKept = SelfTest.onServer(p -> p.serverLevel().getBlockState(refuseAt).is(Blocks.CHEST));
                    if (!chestKept) f.add("the refused chest was broken");
                    return f;
                })
                .onServerRun(p -> {
                    refuseAt = null;
                    var level = p.serverLevel();
                    level.removeBlock(STATION, false);
                    for (BlockPos at : airCells) level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                })
                .run(() -> {
                    try (var walk = Files.walk(dir[0])) {
                        walk.sorted(java.util.Comparator.reverseOrder()).forEach(q -> q.toFile().delete());
                    } catch (IOException e) {
                        SelfTest.log("drone-fluids: couldn't delete the fixtures: " + e);
                    }
                });
    }
}
