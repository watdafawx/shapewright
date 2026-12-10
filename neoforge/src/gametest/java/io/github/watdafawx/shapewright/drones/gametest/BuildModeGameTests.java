package io.github.watdafawx.shapewright.drones.gametest;

import appeng.api.stacks.AEItemKey;
import appeng.blockentity.storage.DriveBlockEntity;
import io.github.watdafawx.shapewright.drones.ae2.StationStatus;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import static io.github.watdafawx.shapewright.drones.gametest.MeGameTests.*;

/**
 * Dev-only tests for the build options: the three obstacle modes (including a chest whose contents must end up
 * in ME storage), skipping a material, stopping a build and breaking the station mid-build (nothing may be lost
 * or duplicated). Same layout as {@link MeGameTests}: the 2x2x2 stone cube is built 3 blocks above the station.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class BuildModeGameTests {

    /** Relative position (in the test structure) of the build's lowest corner. */
    private static final BlockPos BASE = new BlockPos(1, 4, 1);

    /** Runs {@code start} once the network is up and the schematic is parsed. */
    private static void whenReady(GameTestHelper helper, DroneStationBlockEntity station, int[] stage, Runnable start) {
        helper.onEachTick(() -> {
            if (stage[0] == 0 && station.getMainNode().isActive() && station.getBlueprint() != null) {
                stage[0] = 1;
                start.run();
            }
        });
    }

    /** "Don't build": with a block in the way the build doesn't start and nothing is taken from storage. */
    @GameTest(template = "empty8", timeoutTicks = 200)
    public static void obstacleStopModeRefuses(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "test.litematic", false);
        helper.setBlock(BASE, Blocks.DIRT);
        ServerPlayer builder = player(helper, "stopper");
        int[] stage = {0};
        long[] startTick = {0};
        whenReady(helper, station, stage, () -> {
            insert(station, Items.STONE, 8);
            station.startBuildPhase(ObstacleMode.STOP, builder, false);
            startTick[0] = helper.getTick();
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 1 && helper.getTick() - startTick[0] > 60, "waiting");
            helper.assertFalse(station.isBuilding, "build is still running with a block in the way");
            helper.assertTrue(countBuilt(helper, station, Blocks.STONE) == 0, "placed blocks despite the obstacle");
            helper.assertBlockPresent(Blocks.DIRT, BASE);
            helper.assertTrue(stored(station, Items.STONE) == 8, "stone taken: " + stored(station, Items.STONE));
        });
    }

    /** "Build around them": the blocked spot is left alone, the other 7 get stone. */
    @GameTest(template = "empty8", timeoutTicks = 600)
    public static void obstacleBuildAround(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "test.litematic", false);
        helper.setBlock(BASE, Blocks.DIRT);
        ServerPlayer builder = player(helper, "around");
        int[] stage = {0};
        whenReady(helper, station, stage, () -> {
            insert(station, Items.STONE, 8);
            station.startBuildPhase(ObstacleMode.BUILD_AROUND, builder, false);
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 1 && !station.isBuilding, "still building, status " + station.getStatus());
            helper.assertBlockPresent(Blocks.DIRT, BASE);
            helper.assertTrue(countBuilt(helper, station, Blocks.STONE) == 7, "placed " + countBuilt(helper, station, Blocks.STONE) + "/7");
            helper.assertTrue(stored(station, Items.STONE) == 1, "ME stone left: " + stored(station, Items.STONE) + " (expected 1)");
        });
    }

    /** "Clear them": a chest in the way is removed; the chest and its 5 diamonds go into ME storage. */
    @GameTest(template = "empty8", timeoutTicks = 800)
    public static void obstacleClearStoresDrops(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "test.litematic", false);
        helper.setBlock(BASE, Blocks.CHEST);
        ((ChestBlockEntity) helper.getBlockEntity(BASE)).setItem(0, new ItemStack(Items.DIAMOND, 5));
        ServerPlayer builder = player(helper, "clearer");
        int[] stage = {0};
        whenReady(helper, station, stage, () -> {
            insert(station, Items.STONE, 8);
            station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 1 && !station.isBuilding, "still building, status " + station.getStatus());
            helper.assertTrue(countBuilt(helper, station, Blocks.STONE) == 8, "placed " + countBuilt(helper, station, Blocks.STONE) + "/8");
            helper.assertTrue(stored(station, Items.DIAMOND) == 5, "ME diamonds: " + stored(station, Items.DIAMOND));
            helper.assertTrue(stored(station, Items.CHEST) == 1, "ME chests: " + stored(station, Items.CHEST));
            helper.assertTrue(stored(station, Items.STONE) == 0, "ME stone left: " + stored(station, Items.STONE));
        });
    }

    /** Only 3 stone and nothing can craft more: skipping stone finishes the build with what there is. */
    @GameTest(template = "empty8", timeoutTicks = 800)
    public static void skipMaterialFinishesWithStock(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "test.litematic", false);
        ServerPlayer builder = player(helper, "skipper");
        int[] stage = {0};
        whenReady(helper, station, stage, () -> {
            insert(station, Items.STONE, 3);
            station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
        });
        helper.onEachTick(() -> {
            if (stage[0] == 1 && station.getStatus() == StationStatus.WAITING_ITEMS) {
                helper.assertTrue(station.skipMaterial(AEItemKey.of(Items.STONE)), "skip refused");
                stage[0] = 2;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 2 && !station.isBuilding, "stage " + stage[0] + ", status " + station.getStatus());
            helper.assertTrue(countBuilt(helper, station, Blocks.STONE) == 3, "placed " + countBuilt(helper, station, Blocks.STONE) + "/3");
            helper.assertTrue(stored(station, Items.STONE) == 0, "ME stone left: " + stored(station, Items.STONE));
        });
    }

    /** Stopping mid-build: the drones' cargo comes back, so placed + stored stays 8. */
    @GameTest(template = "empty8", timeoutTicks = 600)
    public static void stopBuildRefundsCargo(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "test.litematic", false);
        ServerPlayer builder = player(helper, "stopper2");
        int[] stage = {0};
        long[] stoppedAt = {0};
        whenReady(helper, station, stage, () -> {
            insert(station, Items.STONE, 8);
            station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
        });
        helper.onEachTick(() -> {
            if (stage[0] == 1 && station.getBuildLaunched() >= 3 && countBuilt(helper, station, Blocks.STONE) < station.getBuildLaunched()) {
                helper.assertTrue(station.stopBuild(), "stop refused");
                stoppedAt[0] = helper.getTick();
                stage[0] = 2;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 2 && helper.getTick() - stoppedAt[0] > 40, "stage " + stage[0]);
            helper.assertFalse(station.isBuilding, "still building after stop");
            int placed = countBuilt(helper, station, Blocks.STONE);
            helper.assertTrue(placed < 8, "build finished before it could be stopped");
            helper.assertTrue(placed + stored(station, Items.STONE) == 8, "placed " + placed + " + stored " + stored(station, Items.STONE) + " != 8");
        });
    }

    /** Breaking the station mid-build: cargo in flight goes back to ME or drops; no stone lost or duplicated. */
    @GameTest(template = "empty8", timeoutTicks = 600)
    public static void breakingStationReturnsCargo(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = network(helper, "test.litematic", false);
        DriveBlockEntity drive = (DriveBlockEntity) helper.getBlockEntity(STATION.east(2));
        ServerPlayer builder = player(helper, "breaker");
        int[] stage = {0};
        long[] brokeAt = {0};
        whenReady(helper, station, stage, () -> {
            insert(station, Items.STONE, 8);
            station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
        });
        helper.onEachTick(() -> {
            if (stage[0] == 1 && station.getBuildLaunched() >= 3 && countBuilt(helper, station, Blocks.STONE) < station.getBuildLaunched()) {
                helper.setBlock(STATION, Blocks.AIR);
                brokeAt[0] = helper.getTick();
                stage[0] = 2;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 2 && helper.getTick() - brokeAt[0] > 60, "stage " + stage[0]);
            BlockPos base = station.getBlockPos().offset(station.getPreviewOffset());
            int placed = 0;
            for (int x = 0; x < 2; x++) for (int y = 0; y < 2; y++) for (int z = 0; z < 2; z++)
                if (helper.getLevel().getBlockState(base.offset(x, y, z)).is(Blocks.STONE)) placed++;
            long inMe = drive.getMainNode().getGrid().getStorageService().getInventory().getAvailableStacks().get(AEItemKey.of(Items.STONE));
            long dropped = 0;
            for (ItemEntity e : helper.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(station.getBlockPos()).inflate(10)))
                if (e.getItem().is(Items.STONE)) dropped += e.getItem().getCount();
            helper.assertTrue(placed < 8, "build finished before the station broke");
            helper.assertTrue(placed + inMe + dropped == 8, "placed " + placed + " + ME " + inMe + " + dropped " + dropped + " != 8");
        });
    }
}
