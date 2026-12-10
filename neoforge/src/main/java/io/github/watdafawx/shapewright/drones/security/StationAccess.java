package io.github.watdafawx.shapewright.drones.security;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.UUID;

/**
 * Who may operate a Drone Station. A station spends its owner's ME materials, so by default only the
 * player who placed it can use it. Sharing defers entirely to the server's protection: in SHARED mode,
 * anyone the claim mods let interact with the station block can use it (see {@link StationSessions}),
 * so FTB Teams allies etc. work without this mod knowing about them.
 * Server operators can always use and manage any station.
 */
public final class StationAccess {

    private StationAccess() {}

    public enum Mode {
        /** Owner (and operators) only. */
        PRIVATE,
        /** Anyone allowed to interact with the station block by the server's claim/protection mods. */
        SHARED;

        private static final Mode[] VALUES = values();

        public static Mode byOrdinal(int ordinal) {
            return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : PRIVATE;
        }

        public Mode next() {
            return VALUES[(ordinal() + 1) % VALUES.length];
        }

        public String displayName() {
            return this == PRIVATE ? "Private" : "Shared";
        }
    }

    /** Server: may this player operate the station? Claims ownerless stations (placed before ownership existed). */
    public static boolean canUse(ServerPlayer player, DroneStationBlockEntity station) {
        UUID owner = station.getStationOwnerId();
        if (owner == null) {
            station.claimOwnership(player);
            return true;
        }
        return owner.equals(player.getUUID()) || isOperator(player) || station.getAccessMode() == Mode.SHARED;
    }

    /** Server: may this player change the station's access settings? Owner and operators only. */
    public static boolean canManage(ServerPlayer player, DroneStationBlockEntity station) {
        UUID owner = station.getStationOwnerId();
        return owner == null || owner.equals(player.getUUID()) || isOperator(player);
    }

    private static boolean isOperator(ServerPlayer player) {
        return player.level().getServer().getPlayerList().isOp(player.getGameProfile());
    }

    /**
     * Server: may this player use "OP override" (build from nothing)? Creative-mode players and operators only.
     * This is the real check; the client-side one only decides whether the button is shown.
     */
    public static boolean mayOverride(ServerPlayer player) {
        return player.isCreative() || isOperator(player)
            || player.hasPermissions(2);
    }

    // The client-side check for showing the button lives in DroneStationScreen (it needs client-only classes).

    /**
     * Client-side estimate, only used to grey out buttons. The server re-checks everything
     * (including claims and operator status, which the client can't see).
     */
    public static boolean clientCanUse(Player player, DroneStationBlockEntity station) {
        UUID owner = station.getStationOwnerId();
        return owner == null || owner.equals(player.getUUID()) || station.getAccessMode() == Mode.SHARED;
    }

    public static boolean clientIsOwner(Player player, DroneStationBlockEntity station) {
        UUID owner = station.getStationOwnerId();
        return owner == null || owner.equals(player.getUUID());
    }
}
