package io.github.watdafawx.shapewright.compat.ae2;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * AE2 cables in schematics. Every cable is the same block ({@code ae2:cable_bus}); which cable it is, and what hangs on
 * its sides, is in its block entity. A schematic's cables are built as the plain cable: terminals, buses and facades on
 * them are left to the player, like any other machine.
 *
 * <p>Nothing here loads AE2 classes; placing goes through {@link AE2Integration}.</p>
 */
public final class CableCompat {
    private static final ResourceLocation BUS = ResourceLocation.fromNamespaceAndPath("ae2", "cable_bus");
    private static final Pattern CABLE = Pattern.compile("ae2:[a-z_]+_(glass|covered|smart|covered_dense|smart_dense)_cable");
    /** Keys of a cable bus' data that say there is more than a cable: its sides and its facades. */
    private static final Set<String> SIDES = Set.of("down", "up", "north", "south", "west", "east");

    private CableCompat() {}

    public static boolean isBus(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).equals(BUS);
    }

    /** The id of the cable in a cable bus' saved data, or null when there is none. */
    public static @Nullable String cableIn(@Nullable CompoundTag data) {
        if (data == null) return null;
        String id = data.getCompound("cable").getString("id");
        return CABLE.matcher(id).matches() ? id : null;
    }

    /** Whether the data holds exactly this cable and nothing on its sides. */
    public static boolean isOnly(@Nullable CompoundTag data, Item cable) {
        String id = cableIn(data);
        if (id == null || item(id) != cable) return false;
        for (String key : data.getAllKeys()) if (SIDES.contains(key) || key.startsWith("facade")) return false;
        return true;
    }

    /** The item of a cable id, or null when this game does not have it. */
    public static @Nullable Item item(@Nullable String id) {
        if (id == null || !CABLE.matcher(id).matches()) return null;
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElse(null);
    }

    public static boolean isCable(@Nullable Item item) {
        return item != null && CABLE.matcher(BuiltInRegistries.ITEM.getKey(item).toString()).matches();
    }

    /** What the preview shows for a cable: the block itself draws nothing without its block entity. */
    public static BlockState ghost() {
        return Blocks.CHAIN.defaultBlockState();
    }

    /** Puts the cable at {@code pos}, in place of what is there. False when AE2 is missing or refuses. */
    public static boolean place(ServerLevel level, BlockPos pos, ServerPlayer player, Item cable) {
        if (!isCable(cable) || !AE2Integration.isAvailable()) return false;
        if (!level.getBlockState(pos).isAir()) level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        return AE2Integration.placeCable(level, pos, player, cable);
    }
}
