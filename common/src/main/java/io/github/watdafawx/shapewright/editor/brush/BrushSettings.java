package io.github.watdafawx.shapewright.editor.brush;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Everything one stroke of a brush goes by. Sent with the stroke, so the server clamps it all.
 *
 * @param flat        FLATTEN: how far a column goes toward the target height, percent
 * @param smooth      how much a column follows its neighbours, percent
 * @param natural     soft, slightly ragged edge, percent
 * @param strength    RAISE, LOWER: percent of a block per dab; SMOOTH: how much each pass evens out
 * @param targetY     FLATTEN: the height of the ground it levels to
 * @param depth       PAINT: how many blocks down from the surface
 * @param mix         PAINT: the blocks and how they are spread
 * @param naturalOnly leave columns topped by anything built
 * @param clearPlants take plants and trees out of the way
 * @param within      only columns inside this box's sides (or blocks inside it for 3D brushes), or null
 * @param mask        which blocks may be touched
 * @param slope        FLATTEN: a ramp to level to instead of {@code targetY}, or null
 * @param mode         how RAISE, LOWER and SMOOTH work: ground columns or 3D surface sculpting
 * @param steps        FLATTEN with slope: finish the ramp with slabs and stairs of {@code stepMaterial}
 * @param stepMaterial FLATTEN with slope and steps: registry id of the chosen material block, or null
 */
public record BrushSettings(BrushTool tool, int radius, int flat, int smooth, int natural, int strength, int targetY,
                            int depth, Mix mix, boolean naturalOnly, boolean clearPlants, @Nullable BlockBox within,
                            Mask mask, @Nullable Slope slope, Mode mode, boolean steps,
                            @Nullable ResourceLocation stepMaterial) {

    /** How Raise, Lower and Smooth work. Sent by ordinal: only append. */
    public enum Mode {
        /** Height-based columns (the original behaviour). */
        GROUND,
        /** 3D surface sculpt along the normal (Raise and Lower). */
        SCULPT,
        /** 3D seeded noise on the surface (Smooth). */
        ROUGHEN,
        /** 3D erosion of what sticks out (Smooth). */
        MELT
    }

    /** A ramp between two blocks of ground. */
    public record Slope(int x0, int y0, int z0, int x1, int y1, int z1) {
        /** The ramp's height beside a column; level beyond either end. */
        public double height(int x, int z) {
            double dx = (double) x1 - x0, dz = (double) z1 - z0, length = dx * dx + dz * dz;
            if (length == 0) return y0;
            double along = Math.clamp((((double) x - x0) * dx + ((double) z - z0) * dz) / length, 0, 1);
            return y0 + ((double) y1 - y0) * along;
        }
    }

    public BrushSettings(BrushTool tool, int radius, int flat, int smooth, int natural, int strength, int targetY,
                         int depth, Mix mix, boolean naturalOnly, boolean clearPlants, @Nullable BlockBox within,
                         Mask mask) {
        this(tool, radius, flat, smooth, natural, strength, targetY, depth, mix, naturalOnly, clearPlants, within,
                mask, null, Mode.GROUND, false, null);
    }

    public BrushSettings(BrushTool tool, int radius, int flat, int smooth, int natural, int strength, int targetY,
                         int depth, Mix mix, boolean naturalOnly, boolean clearPlants, @Nullable BlockBox within,
                         Mask mask, @Nullable Slope slope) {
        this(tool, radius, flat, smooth, natural, strength, targetY, depth, mix, naturalOnly, clearPlants, within,
                mask, slope, Mode.GROUND, false, null);
    }

    public BrushSettings(BrushTool tool, int radius, int flat, int smooth, int natural, int strength, int targetY,
                         int depth, Mix mix, boolean naturalOnly, boolean clearPlants, @Nullable BlockBox within,
                         Mask mask, @Nullable Slope slope, Mode mode) {
        this(tool, radius, flat, smooth, natural, strength, targetY, depth, mix, naturalOnly, clearPlants, within,
                mask, slope, mode, false, null);
    }

    public static final int MAX_RADIUS = 48, MAX_DEPTH = 8;

    public BrushSettings {
        radius = clamp(radius, 1, MAX_RADIUS);
        flat = clamp(flat, 0, 100);
        smooth = clamp(smooth, 0, 100);
        natural = clamp(natural, 0, 100);
        strength = clamp(strength, 1, 100);
        depth = clamp(depth, 1, MAX_DEPTH);
        mode = switch (tool) {
            case RAISE, LOWER -> mode == Mode.SCULPT ? Mode.SCULPT : Mode.GROUND;
            case SMOOTH -> mode == Mode.ROUGHEN || mode == Mode.MELT ? mode : Mode.GROUND;
            case FLATTEN, PAINT -> Mode.GROUND;
        };
        steps = tool == BrushTool.FLATTEN && slope != null && steps;
        if (!steps) stepMaterial = null;
    }

    /** Whether this stroke works on 3D surfaces rather than columns of ground. */
    public boolean is3D() {
        return mode != Mode.GROUND;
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
        mix.write(buf);
        buf.writeBoolean(naturalOnly);
        buf.writeBoolean(clearPlants);
        buf.writeBoolean(within != null);
        if (within != null) {
            buf.writeBlockPos(within.min());
            buf.writeBlockPos(within.max());
        }
        mask.write(buf);
        buf.writeBoolean(slope != null);
        if (slope != null) {
            for (int value : new int[]{slope.x0, slope.y0, slope.z0, slope.x1, slope.y1, slope.z1}) buf.writeInt(value);
        }
        buf.writeEnum(mode);
        buf.writeBoolean(steps);
        if (steps) {
            buf.writeBoolean(stepMaterial != null);
            if (stepMaterial != null) buf.writeResourceLocation(stepMaterial);
        }
    }

    public static BrushSettings read(FriendlyByteBuf buf) {
        BrushTool tool = buf.readEnum(BrushTool.class);
        int radius = buf.readVarInt(), flat = buf.readVarInt(), smooth = buf.readVarInt(), natural = buf.readVarInt();
        int strength = buf.readVarInt(), targetY = buf.readInt(), depth = buf.readVarInt();
        Mix mix = Mix.read(buf);
        boolean naturalOnly = buf.readBoolean(), clearPlants = buf.readBoolean();
        BlockBox within = buf.readBoolean() ? new BlockBox(buf.readBlockPos(), buf.readBlockPos()) : null;
        Mask mask = Mask.read(buf);
        Slope slope = buf.readBoolean() ? new Slope(buf.readInt(), buf.readInt(), buf.readInt(),
                buf.readInt(), buf.readInt(), buf.readInt()) : null;
        Mode mode = buf.readEnum(Mode.class);
        boolean steps = buf.readBoolean();
        ResourceLocation stepMaterial = steps && buf.readBoolean() ? buf.readResourceLocation() : null;
        return new BrushSettings(tool, radius, flat, smooth, natural, strength, targetY, depth, mix,
                naturalOnly, clearPlants, within, mask, slope, mode, steps, stepMaterial);
    }
}
