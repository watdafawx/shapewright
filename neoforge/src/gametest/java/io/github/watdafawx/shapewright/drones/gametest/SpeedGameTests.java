package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import appeng.core.definitions.AEItems;
import io.github.watdafawx.shapewright.drones.construction.ServerLoad;
import io.github.watdafawx.shapewright.drones.construction.ObstacleMode;
import net.minecraft.SharedConstants;
import io.github.watdafawx.shapewright.drones.init.DroneBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.ByteArrayOutputStream;

/**
 * Acceleration cards: a carded station clears terrain with reused drops and one network insert a tick and loses
 * nothing by it, and cards go in and out by hand.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class SpeedGameTests {

    /** 4x4x4 of glass, as a Sponge v2 schematic. */
    private static byte[] glassCube() throws Exception {
        CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:glass", 0);
        CompoundTag root = new CompoundTag();
        root.putInt("Version", 2);
        root.putInt("DataVersion", SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        root.putShort("Width", (short) 4);
        root.putShort("Height", (short) 4);
        root.putShort("Length", (short) 4);
        root.put("Palette", palette);
        root.putByteArray("BlockData", new byte[64]);
        try (var out = new ByteArrayOutputStream()) {
            NbtIo.writeCompressed(root, out);
            return out.toByteArray();
        }
    }

    /** Sneaking with a card puts it in (AE2's own card item), sneaking with empty hands takes all of them out. */
    @GameTest(template = "empty8")
    public static void cardsGoInAndComeOut(GameTestHelper helper) {
        helper.setBlock(MeGameTests.STATION, DroneBlocks.DRONE_STATION.get());
        DroneStationBlockEntity station = (DroneStationBlockEntity) helper.getBlockEntity(MeGameTests.STATION);
        ServerPlayer owner = MeGameTests.player(helper, "carder"); // a fake player: a real one without a connection can't be sent messages
        owner.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        owner.getInventory().clearContent();
        owner.setShiftKeyDown(true);
        BlockPos at = station.getBlockPos();
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false);
        ItemStack held = new ItemStack(AEItems.SPEED_CARD.asItem(), 5);
        owner.setItemInHand(InteractionHand.MAIN_HAND, held);
        for (int i = 0; i < 5; i++) { // AE2 puts the rest of the stack back in the hand as a new stack
            ItemStack now = owner.getItemInHand(InteractionHand.MAIN_HAND);
            now.getItem().onItemUseFirst(now, new UseOnContext(owner, InteractionHand.MAIN_HAND, hit));
        }
        int inHand = owner.getItemInHand(InteractionHand.MAIN_HAND).getCount();
        helper.assertTrue(station.cardSpeed() == 16 && inHand == 1,
                "x" + station.cardSpeed() + " with " + inHand + " cards left in hand");
        owner.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        helper.getBlockState(MeGameTests.STATION).useWithoutItem(helper.getLevel(), owner, hit);
        int back = owner.getInventory().countItem(AEItems.SPEED_CARD.asItem());
        helper.assertTrue(station.cardSpeed() == 1 && back == 4, "x" + station.cardSpeed() + ", " + back + " cards back");

        // Other mods' cards, when their jars are in run-gametest/mods
        if (ModList.get().isLoaded("insaneae")) {
            station.getUpgrades().addItems(new ItemStack(BuiltInRegistries.ITEM.get(
                    ResourceLocation.fromNamespaceAndPath("insaneae", "warp_card"))));
            helper.assertTrue(station.cardSpeed() == 4096, "a warp card gives x" + station.cardSpeed());
        }
        helper.succeed();
    }

    @GameTest(template = "empty8", timeoutTicks = 1200)
    public static void fastClearStoresEveryDrop(GameTestHelper helper) throws Exception {
        DroneStationBlockEntity station = MeGameTests.network(helper, "test.litematic", false);
        station.setBlueprintDataLocal("glass.schem", glassCube());
        station.setPreviewOffset(new BlockPos(0, 10, 0)); // clear of the test's barrier walls
        station.getUpgrades().addItems(new ItemStack(AEItems.SPEED_CARD.asItem(), 4));
        station.setServerLoad(ServerLoad.HIGH);
        helper.assertTrue(station.cardSpeed() == 16, "4 speed cards give x" + station.cardSpeed());
        ServerPlayer builder = MeGameTests.player(helper, "speeder");
        BlockPos base = station.getBlockPos().offset(station.getPreviewOffset());
        // Half stone (drops cobblestone), half dirt, in the way of the glass
        for (BlockPos at : BlockPos.betweenClosed(base, base.offset(3, 3, 3))) {
            helper.getLevel().setBlockAndUpdate(at, (at.getX() - base.getX() < 2 ? Blocks.STONE : Blocks.DIRT).defaultBlockState());
        }
        int[] stage = {0};
        helper.onEachTick(() -> {
            if (stage[0] == 0 && station.getMainNode().isActive() && station.getBlueprint() != null) {
                MeGameTests.insert(station, Items.GLASS, 64);
                station.startBuildPhase(ObstacleMode.CLEAR, builder, false);
                stage[0] = 1;
            }
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(stage[0] == 1 && !station.isBuilding, "still building, status " + station.getStatus());
            long placed = BlockPos.betweenClosedStream(base, base.offset(3, 3, 3))
                    .filter(at -> helper.getLevel().getBlockState(at).is(Blocks.GLASS)).count();
            helper.assertTrue(placed == 64, "placed " + placed + "/64");
            long cobble = MeGameTests.stored(station, Items.COBBLESTONE), dirt = MeGameTests.stored(station, Items.DIRT);
            helper.assertTrue(cobble == 32 && dirt == 32, "ME has cobblestone " + cobble + " and dirt " + dirt + ", expected 32 each");
        });
    }
}
