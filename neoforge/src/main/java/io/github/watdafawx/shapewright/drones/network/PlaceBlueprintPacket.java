package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.config.StationConfig;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client -> Server: put a station's schematic here (offset from the station, and rotation). Sent by the Architect's
 * Wand tool bar; absolute values, so repeated or reordered packets can't add up to a different place. The server
 * clamps the offset to its range and refuses while building or paused, then syncs the result back.
 */
public record PlaceBlueprintPacket(BlockPos stationPos, BlockPos offset, Rotation rotation) implements CustomPacketPayload {

    public static final CustomPacketPayload.Type<PlaceBlueprintPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "place_blueprint"));

    public static final StreamCodec<FriendlyByteBuf, PlaceBlueprintPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeBlockPos(p.offset());
            buf.writeVarInt(p.rotation().ordinal());
        },
        buf -> new PlaceBlueprintPacket(buf.readBlockPos(), buf.readBlockPos(),
            Rotation.values()[Math.floorMod(buf.readVarInt(), Rotation.values().length)])
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(final PlaceBlueprintPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            BlockPos pos = packet.stationPos();
            DroneStationBlockEntity station = DroneSecurity.authorize(player, pos);
            if (station == null) {
                resync(player, pos);
                return;
            }
            double max = StationConfig.maxWandDistance();
            if (distanceToSchematicSqr(player.position(), station) > max * max) {
                player.displayClientMessage(Component.literal("Too far from the linked station.").withStyle(ChatFormatting.RED), true);
                resync(player, pos);
                return;
            }
            if (station.isBuilding || station.isPaused()) {
                player.displayClientMessage(Component.literal("Can't move the schematic while the station is building.")
                    .withStyle(ChatFormatting.RED), true);
                station.forceSync(); // undo the client's guess
                return;
            }
            station.setPreviewRotation(packet.rotation());
            BlockPos requested = packet.offset();
            station.setPreviewOffset(requested);
            if (!station.getPreviewOffset().equals(requested)) {
                player.displayClientMessage(Component.literal("The schematic's nearest edge must stay within " + StationConfig.maxOffsetHorizontal()
                    + " blocks sideways and " + StationConfig.maxOffsetVertical() + " up or down of the station.").withStyle(ChatFormatting.YELLOW), true);
            }
        });
    }

    /** The client moved its copy ahead of the server: put it back. */
    private static void resync(ServerPlayer player, BlockPos pos) {
        if (player.level().getBlockEntity(pos) instanceof DroneStationBlockEntity station) station.forceSync();
    }

    private static double distanceToSchematicSqr(Vec3 p, DroneStationBlockEntity station) {
        var bp = station.getBlueprint();
        if (bp == null) return p.distanceToSqr(Vec3.atCenterOf(station.getBlockPos()));
        BlockPos origin = station.getBlockPos().offset(station.getPreviewOffset());
        BlockPos dims = bp.dimensions();
        boolean swap = station.getPreviewRotation() == Rotation.CLOCKWISE_90 || station.getPreviewRotation() == Rotation.COUNTERCLOCKWISE_90;
        int sx = swap ? dims.getZ() : dims.getX();
        int sz = swap ? dims.getX() : dims.getZ();
        double minX = Math.min(origin.getX(), station.getBlockPos().getX());
        double minY = Math.min(origin.getY(), station.getBlockPos().getY());
        double minZ = Math.min(origin.getZ(), station.getBlockPos().getZ());
        double maxX = Math.max(origin.getX() + sx, station.getBlockPos().getX() + 1);
        double maxY = Math.max(origin.getY() + dims.getY(), station.getBlockPos().getY() + 1);
        double maxZ = Math.max(origin.getZ() + sz, station.getBlockPos().getZ() + 1);
        double dx = Math.max(0, Math.max(minX - p.x, p.x - maxX));
        double dy = Math.max(0, Math.max(minY - p.y, p.y - maxY));
        double dz = Math.max(0, Math.max(minZ - p.z, p.z - maxZ));
        return dx * dx + dy * dy + dz * dz;
    }
}
