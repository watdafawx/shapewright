package io.github.watdafawx.shapewright.drones.security;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * "This player was allowed to interact with this station."
 *
 * A session is only granted from inside the real right-click (or wand link) on the station block,
 * after every claim/protection mod has had its chance to cancel that interaction. Network packets
 * never fire those events, so instead of guessing permissions, packets require a session.
 * Result: whatever FTB Chunks / FTB Teams allies / Open Parties and Claims / server plugins allow
 * for clicking the station is exactly who can operate it - no dependency on any of them.
 */
public final class StationSessions {

    private StationSessions() {}

    /** How long one legitimate interaction lets a player keep operating the station (incl. by wand). */
    private static final int SESSION_TICKS = 20 * 60 * 60; // 1 hour
    private static final int PRUNE_INTERVAL_TICKS = 20 * 60 * 5;

    private record Key(ResourceKey<Level> dimension, long pos) {}

    private static final Map<Key, Map<UUID, Integer>> SESSIONS = new HashMap<>();

    private static Key key(Level level, BlockPos pos) {
        return new Key(level.dimension(), pos.asLong());
    }

    /** Server thread only. Call only from code paths that claim mods could have cancelled. */
    public static void grant(ServerPlayer player, BlockPos stationPos) {
        int now = player.level().getServer().getTickCount();
        Map<UUID, Integer> players = SESSIONS.computeIfAbsent(key(player.level(), stationPos), k -> new HashMap<>());
        players.values().removeIf(expires -> now > expires); // tidy this station while we're here
        players.put(player.getUUID(), now + SESSION_TICKS);
    }

    /** Every few minutes, forget expired sessions everywhere so the map can't grow forever. */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        int now = event.getServer().getTickCount();
        if (now % PRUNE_INTERVAL_TICKS != 0 || SESSIONS.isEmpty()) return;
        SESSIONS.values().forEach(players -> players.values().removeIf(expires -> now > expires));
        SESSIONS.values().removeIf(Map::isEmpty);
    }

    public static boolean has(ServerPlayer player, BlockPos stationPos) {
        Map<UUID, Integer> players = SESSIONS.get(key(player.level(), stationPos));
        if (players == null) return false;
        Integer expires = players.get(player.getUUID());
        return expires != null && player.level().getServer().getTickCount() <= expires;
    }

    /** The station was removed. */
    public static void clear(Level level, BlockPos stationPos) {
        SESSIONS.remove(key(level, stationPos));
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SESSIONS.clear();
    }
}
