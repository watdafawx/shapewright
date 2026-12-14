package io.github.watdafawx.shapewright.platform;

import io.github.watdafawx.shapewright.platform.services.IPlatformHelper;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

public class NeoForgePlatformHelper implements IPlatformHelper {

    @Override
    public String getPlatformName() {

        return "NeoForge";
    }

    @Override
    public int statusBarsHeight(int usual) {
        var gui = net.minecraft.client.Minecraft.getInstance().gui;
        return Math.max(usual, Math.max(gui.leftHeight, gui.rightHeight));
    }

    @Override
    public boolean isModLoaded(String modId) {

        return ModList.get().isLoaded(modId);
    }

    @Override
    public boolean mayFly(ServerPlayer player) {
        return player.mayFly(); // also the creative_flight attribute, which armor and curios grant
    }

    @Override
    public String modName(String modId) {
        return ModList.get().getModContainerById(modId).map(c -> c.getModInfo().getDisplayName()).orElse(modId);
    }

    @Override
    public boolean mayBreak(ServerPlayer player, BlockPos pos, BlockState state) {
        return player.serverLevel().mayInteract(player, pos)
                && !NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(player.serverLevel(), pos, state, player)).isCanceled();
    }

    @Override
    public boolean mayPlace(ServerPlayer player, BlockPos pos) {
        var level = player.serverLevel();
        if (!level.mayInteract(player, pos)) return false;
        var event = new BlockEvent.EntityPlaceEvent(BlockSnapshot.create(level.dimension(), level, pos),
                level.getBlockState(pos.below()), player);
        return !NeoForge.EVENT_BUS.post(event).isCanceled();
    }

    @Override
    public boolean isDevelopmentEnvironment() {

        return !FMLLoader.isProduction();
    }
}