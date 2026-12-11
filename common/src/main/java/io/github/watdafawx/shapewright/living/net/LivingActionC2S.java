package io.github.watdafawx.shapewright.living.net;

import io.github.watdafawx.shapewright.Constants;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * Everything the client asks the server to do with living builds.
 *
 * @param id   the build; the client picks a random one for {@link Action#CREATE}. Ignored where not needed.
 * @param spec {@code Spec.save()} for CREATE and UPDATE, empty otherwise
 */
public record LivingActionC2S(Action action, UUID id, CompoundTag spec) implements CustomPacketPayload {

    /** Sent by ordinal: only append. */
    public enum Action {
        CREATE,
        UPDATE,
        /** Take the build down and refund it. */
        REMOVE,
        UNDO,
        /** Ask AE2 to craft what the last refused edit was short of. */
        CRAFT_MISSING,
        /** Ask for the builds around me. */
        SYNC,
        /** Ask what building materials I have (inventory + ME network). */
        STOCK
    }

    private static final UUID NONE = new UUID(0, 0);

    public static LivingActionC2S of(Action action) {
        return new LivingActionC2S(action, NONE, new CompoundTag());
    }

    public static final Type<LivingActionC2S> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "living_action"));

    public static final StreamCodec<FriendlyByteBuf, LivingActionC2S> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeEnum(p.action);
                buf.writeUUID(p.id);
                buf.writeNbt(p.spec);
            },
            buf -> {
                Action action = buf.readEnum(Action.class);
                UUID id = buf.readUUID();
                CompoundTag spec = buf.readNbt();
                return new LivingActionC2S(action, id, spec == null ? new CompoundTag() : spec);
            });

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
