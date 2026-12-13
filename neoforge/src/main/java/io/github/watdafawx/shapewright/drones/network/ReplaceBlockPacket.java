package io.github.watdafawx.shapewright.drones.network;

import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * Client -> Server: build {@code block} where the schematic wants {@code missing}, a block this game doesn't have.
 * An empty {@code block} leaves it out again.
 */
public record ReplaceBlockPacket(BlockPos stationPos, String missing, String block) implements CustomPacketPayload {

    private static final int MAX_ID = 256;

    public static final CustomPacketPayload.Type<ReplaceBlockPacket> TYPE =
        new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("shapewright", "replace_block"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ReplaceBlockPacket> CODEC = StreamCodec.of(
        (buf, p) -> {
            buf.writeBlockPos(p.stationPos());
            buf.writeUtf(p.missing(), MAX_ID);
            buf.writeUtf(p.block(), MAX_ID);
        },
        buf -> new ReplaceBlockPacket(buf.readBlockPos(), buf.readUtf(MAX_ID), buf.readUtf(MAX_ID))
    );

    @Override
    public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(final ReplaceBlockPacket packet, final IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) return;
            DroneStationBlockEntity station = DroneSecurity.authorize(player, packet.stationPos());
            if (station == null) return;
            Block block = null;
            if (!packet.block().isEmpty()) {
                ResourceLocation id = ResourceLocation.tryParse(packet.block());
                block = id == null ? null : BuiltInRegistries.BLOCK.getOptional(id).orElse(null);
                if (block != null) block = ShapeMaterials.wallForm(packet.missing(), block);
                if (block == null || block.defaultBlockState().isAir()
                        || DroneSecurity.isForbiddenInBlueprint(block.defaultBlockState())) {
                    player.sendSystemMessage(Component.literal("Drones can't build that block.").withStyle(ChatFormatting.RED));
                    return;
                }
            }
            String refused = station.setReplacement(packet.missing(), block);
            if (refused != null) player.sendSystemMessage(Component.literal(refused).withStyle(ChatFormatting.RED));
        });
    }
}
