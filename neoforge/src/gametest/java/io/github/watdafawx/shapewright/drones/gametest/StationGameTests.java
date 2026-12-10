package io.github.watdafawx.shapewright.drones.gametest;

import com.mojang.authlib.GameProfile;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.loot.LootTable;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.InputStream;
import java.util.UUID;

/** Dev-only smoke tests (not part of the mod jar): data files load, the station saves/loads, and an OP-override build places blocks. */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class StationGameTests {

    @GameTest(template = "empty8")
    public static void dataFilesLoad(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        helper.assertTrue(server.getRecipeManager().byKey(ResourceLocation.fromNamespaceAndPath("shapewright", "dronestationrecip")).isPresent(), "drone station recipe missing");
        helper.assertTrue(server.getRecipeManager().byKey(ResourceLocation.fromNamespaceAndPath("shapewright", "archwandrecip")).isPresent(), "wand recipe missing");
        LootTable table = server.reloadableRegistries().getLootTable(ResourceKey.create(Registries.LOOT_TABLE, ResourceLocation.fromNamespaceAndPath("shapewright", "blocks/drone_station")));
        helper.assertTrue(table != LootTable.EMPTY, "loot table missing");
        helper.assertTrue(DroneBlocks.DRONE_STATION.get().defaultBlockState().is(BlockTags.MINEABLE_WITH_PICKAXE), "pickaxe tag missing");
        helper.succeed();
    }

    @GameTest(template = "empty8", timeoutTicks = 400)
    public static void opOverrideBuild(GameTestHelper helper) throws Exception {
        BlockPos rel = new BlockPos(1, 1, 1);
        helper.setBlock(rel, DroneBlocks.DRONE_STATION.get());
        DroneStationBlockEntity station = (DroneStationBlockEntity) helper.getBlockEntity(rel);
        byte[] data;
        try (InputStream in = StationGameTests.class.getResourceAsStream("/aatest/test.litematic")) {
            data = in.readAllBytes();
        }
        station.setBlueprintDataLocal("test.litematic", data);

        // Save/load round trip keeps the schematic and its placement.
        var registries = helper.getLevel().registryAccess();
        CompoundTag saved = station.saveWithFullMetadata(registries);
        BlockEntity loaded = BlockEntity.loadStatic(station.getBlockPos(), station.getBlockState(), saved, registries);
        helper.assertTrue(loaded instanceof DroneStationBlockEntity copy && copy.getBlueprintName().equals("test.litematic")
            && copy.getBlueprintSize() == data.length && copy.getPreviewOffset().equals(station.getPreviewOffset()), "save/load lost data");

        var builder = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "aatest"));
        BlockPos origin = station.getBlockPos();
        BlockPos offset = station.getPreviewOffset();
        boolean[] started = {false};
        helper.onEachTick(() -> {
            if (!started[0] && station.getBlueprint() != null) {
                started[0] = true;
                station.startBuildPhase(ObstacleMode.CLEAR, builder, true);
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(started[0] && !station.isBuilding, "still building");
            int stone = 0;
            for (int x = 0; x < 2; x++) for (int y = 0; y < 2; y++) for (int z = 0; z < 2; z++) {
                if (helper.getLevel().getBlockState(origin.offset(offset).offset(x, y, z)).is(Blocks.STONE)) stone++;
            }
            helper.assertTrue(stone == 8, "placed " + stone + "/8");
        });
    }
}
