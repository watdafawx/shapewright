package io.github.watdafawx.shapewright.platform;

import io.github.watdafawx.shapewright.platform.services.IPlatformHelper;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

public class FabricPlatformHelper implements IPlatformHelper {

    @Override
    public String getPlatformName() {
        return "Fabric";
    }

    @Override
    public boolean isModLoaded(String modId) {

        return FabricLoader.getInstance().isModLoaded(modId);
    }

    @Override
    public String modName(String modId) {
        return FabricLoader.getInstance().getModContainer(modId).map(c -> c.getMetadata().getName()).orElse(modId);
    }

    @Override
    public boolean mayBreak(ServerPlayer player, BlockPos pos, BlockState state) {
        return player.serverLevel().mayInteract(player, pos) && PlayerBlockBreakEvents.BEFORE.invoker()
                .beforeBlockBreak(player.serverLevel(), player, pos, state, player.serverLevel().getBlockEntity(pos));
    }

    @Override
    public boolean isDevelopmentEnvironment() {

        return FabricLoader.getInstance().isDevelopmentEnvironment();
    }
}
