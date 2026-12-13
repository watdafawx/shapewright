package io.github.watdafawx.shapewright.editor.path;

import net.minecraft.network.FriendlyByteBuf;

/**
 * What is built along a path. Sent with it, so the server clamps it all.
 *
 * @param width       blocks across
 * @param level       ROAD: cut and fill the ground to the path's height
 * @param blend       ROAD with level: blocks on each side over which the ground meets the road
 * @param offset      TUBE: blocks above the points (negative: below)
 * @param sag         TUBE: how far each stretch hangs down in its middle
 * @param replace     TUBE: go through blocks, not only air and plants
 * @param clearPlants ROAD: take plants and trees out of the way
 * @param naturalOnly ROAD: leave columns topped by anything built
 * @param steps       ROAD: finish slopes with slabs and stairs of the road material
 */
public record PathSettings(Mode mode, int width, boolean level, int blend, int offset, int sag, boolean replace,
                           boolean clearPlants, boolean naturalOnly, boolean steps) {

    public PathSettings(Mode mode, int width, boolean level, int blend, int offset, int sag, boolean replace,
                        boolean clearPlants, boolean naturalOnly) {
        this(mode, width, level, blend, offset, sag, replace, clearPlants, naturalOnly, false);
    }

    /** Sent by ordinal: only append. */
    public enum Mode {
        /** Along the ground. */
        ROAD,
        /** Through the air from point to point: pipes, cables, beams. */
        TUBE
    }

    public static final int MAX_WIDTH = 32, MAX_BLEND = 16, MIN_OFFSET = -32, MAX_OFFSET = 64, MAX_SAG = 32;

    public PathSettings {
        width = Math.max(1, Math.min(MAX_WIDTH, width));
        blend = Math.max(0, Math.min(MAX_BLEND, blend));
        offset = Math.max(MIN_OFFSET, Math.min(MAX_OFFSET, offset));
        sag = Math.max(0, Math.min(MAX_SAG, sag));
        steps = mode == Mode.ROAD && steps;
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeEnum(mode);
        buf.writeVarInt(width);
        buf.writeBoolean(level);
        buf.writeVarInt(blend);
        buf.writeInt(offset);
        buf.writeVarInt(sag);
        buf.writeBoolean(replace);
        buf.writeBoolean(clearPlants);
        buf.writeBoolean(naturalOnly);
        buf.writeBoolean(steps);
    }

    public static PathSettings read(FriendlyByteBuf buf) {
        return new PathSettings(buf.readEnum(Mode.class), buf.readVarInt(), buf.readBoolean(), buf.readVarInt(),
                buf.readInt(), buf.readVarInt(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean(),
                buf.readBoolean());
    }
}
