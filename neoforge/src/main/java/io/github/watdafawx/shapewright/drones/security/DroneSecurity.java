package io.github.watdafawx.shapewright.drones.security;

import appeng.api.AECapabilities;
import appeng.api.networking.IInWorldGridNodeHost;
import com.mojang.authlib.GameProfile;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GameMasterBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

import io.github.watdafawx.shapewright.drones.item.ArchitectsWandItem;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.TriState;

import java.util.UUID;

/**
 * Central place for every multiplayer safety limit and permission check.
 * All checks run on the server; nothing a client sends is trusted.
 */
public final class DroneSecurity {

    private DroneSecurity() {}

    // ---------------------------------------------------------------- payload caps
    // These are hard ceilings: the packet codecs and buffers are sized for them. The server config
    // (schematics.maxFileSizeKB / maxSize / maxVolume) can only lower the limits, never raise them.

    /** Largest schematic file (compressed bytes) a client may upload. */
    public static final int MAX_BLUEPRINT_BYTES = 128 * 1024 * 1024;
    /** Largest blueprint size per axis. */
    public static final int MAX_BLUEPRINT_DIMENSION = 4096;
    /**
     * Largest blueprint bounding box (x*y*z). Cells are indexed with an int, and the build's bit sets are indexed by
     * cell, so this stays well below 2^31. Storage is sparse: empty 16x16x16 sections cost nothing.
     */
    public static final long MAX_BLUEPRINT_VOLUME = 1L << 30;
    /** Largest number of non-air blocks in one blueprint. */
    public static final int MAX_BLUEPRINT_BLOCKS = 1 << 26;

    // ---------------------------------------------------------------- schematic transfer

    /**
     * Uploads travel in pieces this size: under vanilla's 32 KB limit for client-to-server messages, so it works
     * whether or not the connection splits big packets for us.
     */
    public static final int UPLOAD_CHUNK_BYTES = 30_000;
    /**
     * Downloads (server to client) travel in pieces this size. Schematics are already compressed, so a whole
     * 2 MB file in one packet could overflow the ~2 MB wire limit even after network compression.
     */
    public static final int DOWNLOAD_CHUNK_BYTES = 256 * 1024;
    /** An upload that stops arriving for this long is dropped. */
    public static final int UPLOAD_TIMEOUT_TICKS = 20 * 30;
    /**
     * After an upload, the station waits at least the {@code uploadCooldownTicks} server setting, or one tick per this many bytes
     * if longer (32 MB = ~6 s), since every accepted upload is sent to every player nearby.
     */
    public static final int UPLOAD_COOLDOWN_BYTES_PER_TICK = 256 * 1024;

    // ---------------------------------------------------------------- coordinate clamps

    /**
     * Keeps a schematic within the configured distance of its station (server config {@code range.maxOffset*}).
     * Runs on both sides: the server config is synced, so the client's copy agrees with the server's.
     */
    public static BlockPos clampOffset(BlockPos offset) {
        return new BlockPos(
            clamp(offset.getX(), StationConfig.maxOffsetHorizontal()),
            clamp(offset.getY(), StationConfig.maxOffsetVertical()),
            clamp(offset.getZ(), StationConfig.maxOffsetHorizontal()));
    }

    /**
     * Like {@link #clampOffset(BlockPos)}, but the limit is how far the schematic's nearest edge may be from the
     * station, so a big schematic can still sit around or next to its station. {@code dims} null (no schematic yet):
     * only the hard ceiling applies, and the next move clamps properly.
     */
    public static BlockPos clampOffset(BlockPos offset, @Nullable BlockPos dims, net.minecraft.world.level.block.Rotation rotation) {
        int h = StationConfig.maxOffsetHorizontal(), v = StationConfig.maxOffsetVertical();
        if (dims == null) {
            int far = MAX_BLUEPRINT_DIMENSION;
            return new BlockPos(clamp(offset.getX(), h + far), clamp(offset.getY(), v + far), clamp(offset.getZ(), h + far));
        }
        var p = new io.github.watdafawx.shapewright.drones.construction.BuildGeometry.Placement(dims, BlockPos.ZERO, rotation);
        int ex = Math.max(0, dims.getX() - 1), ez = Math.max(0, dims.getZ() - 1);
        int[] xs = {p.relX(0, 0), p.relX(ex, 0), p.relX(0, ez), p.relX(ex, ez)};
        int[] zs = {p.relZ(0, 0), p.relZ(ex, 0), p.relZ(0, ez), p.relZ(ex, ez)};
        return new BlockPos(
            clampBox(offset.getX(), java.util.Arrays.stream(xs).min().getAsInt(), java.util.Arrays.stream(xs).max().getAsInt(), h),
            clampBox(offset.getY(), 0, Math.max(0, dims.getY() - 1), v),
            clampBox(offset.getZ(), java.util.Arrays.stream(zs).min().getAsInt(), java.util.Arrays.stream(zs).max().getAsInt(), h));
    }

    /** The box spans offset+lo .. offset+hi on this axis; keep it within {@code max} of the station (0). */
    private static int clampBox(int offset, int lo, int hi, int max) {
        return Math.max(-max - hi, Math.min(max - lo, offset));
    }

    /** "512 KB", "2 MB", "1.5 MB": for size limits in messages. */
    public static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        if (bytes % (1024 * 1024) == 0) return (bytes / (1024 * 1024)) + " MB";
        return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static int clamp(int value, int max) {
        return Math.max(-max, Math.min(max, value));
    }

    // ---------------------------------------------------------------- player checks

    /**
     * Whether a player may operate a station from a network packet: station chunk loaded, player close,
     * not a spectator / adventure-mode player, and allowed to interact there (spawn protection etc.). Holding the
     * station's wand, close means within wand range of the station or its schematic, as the client offers it.
     */
    public static boolean canUseStation(ServerPlayer player, BlockPos stationPos) {
        Level level = player.level();
        if (!level.isLoaded(stationPos)) return false;
        if (player.isSpectator() || !player.getAbilities().mayBuild) return false;
        double reach = StationConfig.maxInteractDistance();
        double distance = player.distanceToSqr(stationPos.getX() + 0.5, stationPos.getY() + 0.5, stationPos.getZ() + 0.5);
        if (wandHand(player, stationPos) != null) {
            reach = Math.max(reach, StationConfig.maxWandDistance());
            if (level.getBlockEntity(stationPos) instanceof DroneStationBlockEntity station) {
                distance = station.distanceToSchematicSqr(player.position());
            }
        }
        if (distance > reach * reach) return false;
        return level.mayInteract(player, stationPos);
    }

    /**
     * The single gate every station packet goes through: reach/interaction checks, then station access.
     * Returns the station if the player may operate it, otherwise null (with a message when access is denied).
     */
    @Nullable
    public static DroneStationBlockEntity authorize(ServerPlayer player, BlockPos stationPos) {
        return authorize(player, stationPos, false);
    }

    /** @param quiet don't tell the player why (for automatic requests like the GUI's periodic refresh) */
    @Nullable
    public static DroneStationBlockEntity authorize(ServerPlayer player, BlockPos stationPos, boolean quiet) {
        if (!canUseStation(player, stationPos)) return null;
        if (!(player.level().getBlockEntity(stationPos) instanceof DroneStationBlockEntity station)) return null;
        // Must have legitimately clicked the station (claim mods had their say on that click).
        if (!StationSessions.has(player, stationPos) && !renewWandSession(player, stationPos)) {
            // Action bar, not chat: wand scrolling sends a packet per notch, and chat would fill up.
            if (!quiet) player.displayClientMessage(Component.literal("You can't use this Drone Station here.").withStyle(ChatFormatting.RED), true);
            return null;
        }
        if (!StationAccess.canUse(player, station)) {
            if (quiet) return null;
            player.displayClientMessage(Component.literal("This Drone Station belongs to " + station.getStationOwnerName()
                + " (" + station.getAccessMode().displayName().toLowerCase() + ").").withStyle(ChatFormatting.RED), true);
            return null;
        }
        return station;
    }

    /** The hand holding an Architect's Wand linked to this station, or null. */
    @Nullable
    public static InteractionHand wandHand(ServerPlayer player, BlockPos stationPos) {
        for (InteractionHand hand : InteractionHand.values()) {
            ItemStack stack = player.getItemInHand(hand);
            if (stack.getItem() instanceof ArchitectsWandItem && stationPos.equals(ArchitectsWandItem.linkedStation(stack))) return hand;
        }
        return null;
    }

    /**
     * Sessions live in memory for an hour and are gone after a restart, but a wand link is saved on the item. When a
     * linked wand is held, ask the claim mods again with the same right-click event a real click on the station fires,
     * and grant a fresh session if none of them objects.
     */
    private static boolean renewWandSession(ServerPlayer player, BlockPos stationPos) {
        InteractionHand hand = wandHand(player, stationPos);
        if (hand == null) return false;
        var hit = new BlockHitResult(Vec3.atCenterOf(stationPos), Direction.UP, stationPos, false);
        var event = CommonHooks.onRightClickBlock(player, hand, stationPos, hit);
        // Our own LOWEST handler grants (and cancels) when the player isn't sneaking and nobody objected first.
        if (StationSessions.has(player, stationPos)) return true;
        if (event.isCanceled() || event.getUseBlock() == TriState.FALSE) return false;
        StationSessions.grant(player, stationPos);
        return true;
    }

    // ---------------------------------------------------------------- fake player

    /**
     * A fake player carrying the real UUID of whoever started the build, so claim/protection mods
     * (FTB Chunks, Open Parties and Claims, WorldGuard-style plugins...) judge every drone action as that player.
     */
    public static FakePlayer builderFor(ServerLevel level, UUID ownerId, String ownerName) {
        String name = ownerName == null || ownerName.isEmpty() ? "[Drone]" : ownerName;
        if (name.length() > 16) name = name.substring(0, 16);
        return FakePlayerFactory.get(level, new GameProfile(ownerId, name));
    }

    /** Vanilla + mod checks for breaking: spawn protection, adventure rules, and the break event claim mods cancel. */
    public static boolean mayBreak(ServerLevel level, FakePlayer builder, BlockPos pos, BlockState state) {
        if (!isInsideWorld(level, pos)) return false;
        if (isUnbreakable(level, pos, state)) return false;
        return !CommonHooks.fireBlockBreak(level, GameType.SURVIVAL, builder, pos, state).isCanceled();
    }

    /** Checks that don't need the block placed yet (the placement event itself is fired after placing). */
    public static boolean mayAttemptPlace(ServerLevel level, FakePlayer builder, BlockPos pos) {
        if (!isInsideWorld(level, pos)) return false;
        if (builder.blockActionRestricted(level, pos, GameType.SURVIVAL)) return false;
        // Never overwrite something a player couldn't break (bedrock, end portal frames, ...).
        BlockState existing = level.getBlockState(pos);
        return existing.isAir() || existing.canBeReplaced() || !isUnbreakable(level, pos, existing);
    }

    public static boolean isInsideWorld(ServerLevel level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos.getY()) && level.getWorldBorder().isWithinBounds(pos) && level.isLoaded(pos);
    }

    /** Bedrock, barriers, end portal frames, command blocks... anything a survival player can't break. */
    public static boolean isUnbreakable(Level level, BlockPos pos, BlockState state) {
        return state.getDestroySpeed(level, pos) < 0 || state.getBlock() instanceof GameMasterBlock;
    }

    /** Part of an ME network (cables, drives, interfaces... from AE2 or any add-on): drones never break these. */
    public static boolean isNetworkBlock(Level level, BlockPos pos, BlockState state) {
        if (!state.hasBlockEntity()) return false;
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity instanceof IInWorldGridNodeHost) return true;
        try {
            return level.getCapability(AECapabilities.IN_WORLD_GRID_NODE_HOST, pos, state, blockEntity, null) != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Blocks drones leave alone no matter what "Blocks in the way" says: unbreakable blocks and ME network blocks.
     * A spot holding one is skipped (never cleared, never built over).
     */
    public static boolean isProtectedBlock(Level level, BlockPos pos, BlockState state) {
        return !state.isAir() && (state.is(DRONE_PROOF) || isUnbreakable(level, pos, state) || isNetworkBlock(level, pos, state));
    }

    // ---------------------------------------------------------------- blueprint content

    /**
     * Block tag {@code shapewright:not_buildable}: blocks a schematic may never place, on top of the built-in rules
     * below. Ships with spawners and the Drone Station itself (a station placed by drones would have no owner).
     */
    public static final TagKey<Block> NOT_BUILDABLE = TagKey.create(Registries.BLOCK,
        ResourceLocation.fromNamespaceAndPath("shapewright", "not_buildable"));
    /**
     * Block tag {@code shapewright:drone_proof}: blocks drones never break or build over, treated like bedrock.
     * Empty by default; pack makers add to it.
     */
    public static final TagKey<Block> DRONE_PROOF = TagKey.create(Registries.BLOCK,
        ResourceLocation.fromNamespaceAndPath("shapewright", "drone_proof"));

    /**
     * Blocks a schematic may never place: admin-only blocks (command/structure/jigsaw blocks), unbreakable blocks
     * (bedrock, barrier, end portal...), and everything in the {@link #NOT_BUILDABLE} tag (spawners, Drone Stations).
     */
    public static boolean isForbiddenInBlueprint(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof GameMasterBlock) return true;
        if (block.defaultDestroyTime() < 0) return true;
        // Hard-coded as well as tagged: a station placed by drones would have no owner, whatever the tag says.
        if (block instanceof io.github.watdafawx.shapewright.drones.block.DroneStationBlock) return true;
        return state.is(NOT_BUILDABLE);
    }
}
