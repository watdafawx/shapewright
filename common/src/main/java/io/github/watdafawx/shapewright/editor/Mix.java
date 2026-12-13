package io.github.watdafawx.shapewright.editor;

import net.minecraft.network.FriendlyByteBuf;

import java.util.ArrayList;
import java.util.List;

/**
 * Several blocks, each with its share, spread by a kind of noise. Sent with strokes, edits and paths.
 *
 * @param states block state ids
 * @param shares how much of the mix each gets, against each other
 * @param scale  how big the patches are, in blocks
 */
public record Mix(List<Integer> states, List<Integer> shares, Noise noise, int scale) {

    public static final int MOST = 8, MAX_SHARE = 100, MAX_SCALE = 32;

    public static final Mix NONE = new Mix(List.of(), List.of(), Noise.PATCHES, 3);

    public Mix {
        if (states.size() != shares.size()) throw new IllegalArgumentException("A share for every block");
        int count = Math.min(states.size(), MOST);
        states = List.copyOf(states.subList(0, count));
        shares = shares.subList(0, count).stream().map(s -> Math.max(1, Math.min(MAX_SHARE, s))).toList();
        scale = Math.max(1, Math.min(MAX_SCALE, scale));
    }

    public boolean isEmpty() {
        return states.isEmpty();
    }

    /**
     * Which block goes at a position; the mix must not be empty.
     *
     * @param dx from where the stroke or edit starts, sideways (likewise dz)
     * @param up height within what is being covered, 0 at the bottom to 1 at the top
     */
    public int pick(int x, int y, int z, int dx, int dz, double up) {
        int count = states.size();
        if (count == 1) return states.getFirst();
        if (noise == Noise.CHECKER) {
            return states.get(Math.floorMod(Math.floorDiv(x, scale) + Math.floorDiv(y, scale) + Math.floorDiv(z, scale), count));
        }
        int total = 0;
        for (int share : shares) total += share;
        double at = noise.value(x, y, z, scale, dx, dz, up) * total;
        for (int i = 0; i < count; i++) {
            at -= shares.get(i);
            if (at < 0) return states.get(i);
        }
        return states.getLast();
    }

    /** Which block goes at a position of an edit of {@code bounds}. */
    public int pickIn(BlockBox bounds, int x, int y, int z) {
        return pick(x, y, z, x - bounds.min().getX(), z - bounds.min().getZ(),
                (y - bounds.min().getY()) / (double) bounds.sizeY());
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeVarInt(states.size());
        for (int i = 0; i < states.size(); i++) {
            buf.writeVarInt(states.get(i));
            buf.writeVarInt(shares.get(i));
        }
        buf.writeEnum(noise);
        buf.writeVarInt(scale);
    }

    public static Mix read(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MOST) throw new IllegalArgumentException("Too many blocks in a mix: " + count);
        List<Integer> states = new ArrayList<>(count), shares = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            states.add(buf.readVarInt());
            shares.add(buf.readVarInt());
        }
        return new Mix(states, shares, buf.readEnum(Noise.class), buf.readVarInt());
    }
}
