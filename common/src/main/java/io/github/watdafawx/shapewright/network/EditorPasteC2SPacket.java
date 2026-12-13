package io.github.watdafawx.shapewright.network;

import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.shape.SchematicUploads;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S: put down what the editor copied, or a schematic sent ahead as {@link SchematicUploads#PASTE}.
 *
 * @param to        where the low corner of the turned copy goes
 * @param air       paste the copied air too
 * @param entities  paste the copied frames, paintings and armour stands too
 * @param schematic the fingerprint of the schematic sent ahead, or 0 for what was copied
 */
public record EditorPasteC2SPacket(BlockPos to, Clip.Transform transform, boolean air, boolean entities, long schematic)
        implements CustomPacketPayload {

    public EditorPasteC2SPacket(BlockPos to, Clip.Transform transform, boolean air, boolean entities) {
        this(to, transform, air, entities, 0L);
    }

    /** A schematic has no entities to paste. */
    public EditorPasteC2SPacket(BlockPos to, Clip.Transform transform, boolean air, long schematic) {
        this(to, transform, air, false, schematic);
    }

    public static final Type<EditorPasteC2SPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(Constants.MOD_ID, "editor_paste"));

    public static final StreamCodec<FriendlyByteBuf, EditorPasteC2SPacket> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.to);
                buf.writeVarInt(p.transform.turns());
                buf.writeBoolean(p.transform.mirrored());
                buf.writeBoolean(p.transform.upsideDown());
                buf.writeBoolean(p.air);
                buf.writeBoolean(p.entities);
                buf.writeLong(p.schematic);
            },
            buf -> new EditorPasteC2SPacket(buf.readBlockPos(),
                    new Clip.Transform(Math.floorMod(buf.readVarInt(), 4), buf.readBoolean(), buf.readBoolean()),
                    buf.readBoolean(), buf.readBoolean(), buf.readLong())
    );

    public EditorPasteC2SPacket(BlockPos to, Clip.Transform transform, boolean air) {
        this(to, transform, air, true);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
