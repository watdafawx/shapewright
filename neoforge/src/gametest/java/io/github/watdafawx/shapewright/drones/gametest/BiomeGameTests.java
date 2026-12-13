package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorBiomeC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The world editor's biomes: set over a selection, taken back and done again. */
@GameTestHolder(Constants.MOD_ID)
@PrefixGameTestTemplate(false)
public class BiomeGameTests {

    /** The biome of the cube of 4 a block is in, without the blur the game reads biomes through. */
    private static String biome(GameTestHelper helper, BlockPos at) {
        return helper.getLevel().getChunk(at.getX() >> 4, at.getZ() >> 4)
                .getNoiseBiome(at.getX() >> 2, at.getY() >> 2, at.getZ() >> 2)
                .unwrapKey().orElseThrow().location().toString();
    }

    @GameTest(template = "empty8")
    public static void editorSetsBiomes(GameTestHelper helper) {
        ServerPlayer player = MeGameTests.player(helper, "editor-biome");
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        BlockBox box = new BlockBox(helper.absolutePos(new BlockPos(1, 2, 1)), helper.absolutePos(new BlockPos(6, 3, 6)));
        BlockPos inside = box.min(), far = box.max().offset(8, 0, 8);
        String was = biome(helper, inside), beyond = biome(helper, far);
        String set = was.equals("minecraft:desert") ? "minecraft:jungle" : "minecraft:desert";

        EditorServer.handleBiome(new EditorBiomeC2SPacket(box, 0, ResourceLocation.parse(set)), player);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(biome(helper, inside).equals(set), "not set: " + biome(helper, inside));
        helper.assertTrue(biome(helper, box.max()).equals(set), "the far corner: " + biome(helper, box.max()));
        helper.assertTrue(biome(helper, far).equals(beyond), "spilt to " + far);

        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(biome(helper, inside).equals(was), "undo: " + biome(helper, inside));
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(biome(helper, inside).equals(set), "redo: " + biome(helper, inside));
        // The test world is kept between runs
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.succeed();
    }
}
