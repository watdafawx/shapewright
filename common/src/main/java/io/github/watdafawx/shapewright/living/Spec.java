package io.github.watdafawx.shapewright.living;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * Everything that describes a living build. The blocks are always regenerated from this, on the client
 * for previews and on the server for real, so editing a build means changing its spec.
 *
 * @param points   control points the path goes through, in order; each is the cell the build's bottom sits in.
 *                 For stairs and bridges the y of the points gives the slope.
 * @param material id of the family's full block (see {@link Material})
 */
public record Spec(Kind kind, List<BlockPos> points, int height, int width, int style,
                   ResourceLocation material, List<Opening> openings) {

    public static final int MAX_POINTS = 16;
    public static final int MAX_OPENINGS = 32;
    /** Longest path, in blocks, between all control points together. */
    public static final double MAX_LENGTH = 160;

    public Spec {
        points = List.copyOf(points);
        openings = List.copyOf(openings);
    }

    public static Spec of(Kind kind, List<BlockPos> points, ResourceLocation material) {
        return new Spec(kind, points, kind.defaultHeight, kind.defaultWidth, 0, material, List.of());
    }

    public Spec withPoints(List<BlockPos> p) {
        return new Spec(kind, p, height, width, style, material, openings);
    }

    public Spec withHeight(int h) {
        return new Spec(kind, points, Math.clamp(h, kind.minHeight, kind.maxHeight), width, style, material, openings);
    }

    public Spec withWidth(int w) {
        return new Spec(kind, points, height, Math.clamp(w, kind.minWidth, kind.maxWidth), style, material, openings);
    }

    public Spec withStyle(int s) {
        return new Spec(kind, points, height, width, Math.floorMod(s, kind.styleCount()), material, openings);
    }

    public Spec withMaterial(ResourceLocation m) {
        return new Spec(kind, points, height, width, style, m, openings);
    }

    public Spec withOpenings(List<Opening> o) {
        return new Spec(kind, points, height, width, style, material, o);
    }

    /** Clamps every number into range. The server does this to whatever a client sends. */
    public Spec normalized() {
        List<Opening> o = kind == Kind.WALL ? openings.subList(0, Math.min(openings.size(), MAX_OPENINGS)) : List.of();
        return new Spec(kind, points.subList(0, Math.min(points.size(), MAX_POINTS)),
                Math.clamp(height, kind.minHeight, kind.maxHeight), Math.clamp(width, kind.minWidth, kind.maxWidth),
                Math.floorMod(style, kind.styleCount()), material, o);
    }

    /** At least two distinct points and not longer than {@link #MAX_LENGTH}. */
    public boolean isBuildable() {
        if (points.size() < 2 || points.size() > MAX_POINTS) return false;
        double length = 0;
        for (int i = 1; i < points.size(); i++) {
            if (points.get(i).equals(points.get(i - 1))) return false;
            length += Math.sqrt(points.get(i).distSqr(points.get(i - 1)));
        }
        return length <= MAX_LENGTH;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("kind", kind.name());
        tag.putLongArray("points", points.stream().mapToLong(BlockPos::asLong).toArray());
        tag.putInt("height", height);
        tag.putInt("width", width);
        tag.putInt("style", style);
        tag.putString("material", material.toString());
        ListTag list = new ListTag();
        for (Opening o : openings) {
            CompoundTag t = new CompoundTag();
            t.putString("type", o.type().name());
            t.putFloat("at", o.at());
            list.add(t);
        }
        tag.put("openings", list);
        return tag;
    }

    public static Spec load(CompoundTag tag) {
        List<BlockPos> points = new ArrayList<>();
        for (long p : tag.getLongArray("points")) points.add(BlockPos.of(p));
        List<Opening> openings = new ArrayList<>();
        for (Tag t : tag.getList("openings", Tag.TAG_COMPOUND)) {
            CompoundTag c = (CompoundTag) t;
            openings.add(new Opening(Opening.Type.byName(c.getString("type")), c.getFloat("at")));
        }
        ResourceLocation material = ResourceLocation.tryParse(tag.getString("material"));
        if (material == null) material = ResourceLocation.withDefaultNamespace("stone_bricks");
        return new Spec(Kind.byName(tag.getString("kind")), points, tag.getInt("height"), tag.getInt("width"),
                tag.getInt("style"), material, openings).normalized();
    }
}
