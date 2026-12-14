package io.github.watdafawx.shapewright.platform.services;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

public interface IPlatformHelper {

    /**
     * Gets the name of the current platform
     *
     * @return The name of the current platform.
     */
    String getPlatformName();

    /**
     * Checks if a mod with the given id is loaded.
     *
     * @param modId The mod to check if it is loaded.
     * @return True if the mod is loaded, false otherwise.
     */
    boolean isModLoaded(String modId);

    /** Whether the player can take off like in creative, however that was given to them. */
    default boolean mayFly(ServerPlayer player) {
        return player.getAbilities().mayfly;
    }

    /** The mod's display name, or its id where that is all there is. */
    default String modName(String modId) {
        return modId;
    }

    /**
     * Check if the game is currently in a development environment.
     *
     * @return True if in a development environment, false otherwise.
     */
    boolean isDevelopmentEnvironment();

    /** Whether the player may break this block here: spawn protection, plus whatever claim mods say. */
    default boolean mayBreak(ServerPlayer player, BlockPos pos, BlockState state) {
        return player.serverLevel().mayInteract(player, pos);
    }

    /** Whether the player may place a block here. */
    default boolean mayPlace(ServerPlayer player, BlockPos pos) {
        return player.serverLevel().mayInteract(player, pos);
    }

    /**
     * Gets the name of the environment type as a string.
     *
     * @return The name of the environment type.
     */
    default String getEnvironmentName() {

        return isDevelopmentEnvironment() ? "development" : "production";
    }

    /**
     * How far up from the bottom of the screen the hotbar and the status bars over it reach, where the loader
     * knows; {@code usual} where it does not. Client only.
     */
    default int statusBarsHeight(int usual) {
        return usual;
    }
}