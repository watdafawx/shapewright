package io.github.watdafawx.shapewright.editor.brush;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.palette.PalettePattern;
import net.minecraft.network.FriendlyByteBuf;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Everything one stroke of a brush goes by. Sent with the stroke, so the server clamps it all.
 *
 * @param flat        FLATTEN: how far a column goes toward the target height, percent
 * @param smooth      how much a column follows its neighbours, percent
 * @param natural     soft, slightly ragged edge, percent
 * @param strength    RAISE, LOWER: percent of a block per dab; SMOOTH: how much each pass evens out
 * @param targetY     FLATTEN: the height of the ground it levels to
 * @param depth       PAINT: how many blocks down from the surface
 * @param paint       PAINT: block state ids
 * @param naturalOnly leave columns topped by anything built
 * @param clearPlants take plants and trees out of the way
 * @param within      only columns inside this box's sides, or null
 */
public record BrushSettings(BrushTool tool, int radius, int flat, int smooth, int natural, int strength, int targetY,
                            int depth, List<Integer> paint, PalettePattern pattern, int band,
                            boolean naturalOnly, boolean clearPlants, @Nullable BlockBox within) {

    public static final int MAX_RADIUS = 48, MAX_DEPTH = 8, MAX_PAINT = 8;

    public BrushSettings {
        radius = clamp(radius, 1, MAX_RADIUS);
        flat = clamp(flat, 0, 100);
        smooth = clamp(smooth, 0, 100);
        natural = clamp(natural, 0, 100);
        strength = clamp(strength, 1, 100);
        depth = clamp(depth, 1, MAX_DEPTH);
        band = clamp(band, 1, 64);
        paint = List.copyOf(paint.subList(0, Math.min(paint.size(), MAX_PAINT)));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public void write(FriendlyByteBuf buf) {
        buf.writeEnum(tool);
        buf.writeVarInt(radius);
        buf.writeVarInt(flat);
        buf.writeVarInt(smooth);
        buf.writeVarInt(natural);
        buf.writeVarInt(strength);
        buf.writeInt(targetY);
        buf.writeVarInt(depth);
        buf.writeVarInt(paint.size());
        paint.forEach(buf::writeVarInt);
        buf.writeEnum(pattern);
        buf.writeVarInt(band);
        buf.writeBoolean(naturalOnly);
        buf.writeBoolean(clearPlants);
        buf.writeBoolean(within != null);
        if (within != null) {
            buf.writeBlockPos(within.min());
            buf.writeBlockPos(within.max());
        }
    }

    public static BrushSettings read(FriendlyByteBuf buf) {
        BrushTool tool = buf.readEnum(BrushTool.class);
        int radius = buf.readVarInt(), flat = buf.readVarInt(), smooth = buf.readVarInt(), natural = buf.readVarInt();
        int strength = buf.readVarInt(), targetY = buf.readInt(), depth = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_PAINT) throw new IllegalArgumentException("Too many paint blocks: " + count);
        List<Integer> paint = new ArrayList<>(count);
        for (int i = 0; i < count; i++) paint.add(buf.readVarInt());
        PalettePattern pattern = buf.readEnum(PalettePattern.class);
        int band = buf.readVarInt();
        boolean naturalOnly = buf.readBoolean(), clearPlants = buf.readBoolean();
        BlockBox within = buf.readBoolean() ? new BlockBox(buf.readBlockPos(), buf.readBlockPos()) : null;
        return new BrushSettings(tool, radius, flat, smooth, natural, strength, targetY, depth, paint, pattern, band,
                naturalOnly, clearPlants, within);
    }
}
