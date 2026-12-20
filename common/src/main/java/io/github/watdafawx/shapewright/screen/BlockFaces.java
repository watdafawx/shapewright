package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.render.BlockModels;
import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The textures of block faces, for previews that draw blocks as plain cubes. Keeps what it looked up; make one per screen. */
final class BlockFaces {

    /** A block face texture (null when the block has none to draw) and the tint colour (white when untinted) to draw it with. */
    record FaceTex(@Nullable TextureAtlasSprite sprite, int tint) {}

    static final int UP = 0, DOWN = 1, EAST = 2, WEST = 3, SOUTH = 4, NORTH = 5;
    private static final Direction[] ORDER = {Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};

    private final Map<BlockState, FaceTex[]> cache = new HashMap<>();
    /** Which blocks have a texture that joins up. */
    private final Map<BlockState, Boolean> joins = new HashMap<>();

    /** The six face textures (up, down, east, west, south, north) of a block's model; its particle texture where the model has none. */
    FaceTex[] of(BlockState state) {
        return cache.computeIfAbsent(state, BlockFaces::read);
    }

    /**
     * One piece of a block's side, in the 21 numbers the previews keep per face: four corners (x, y, z), the colour (left
     * empty), and for each corner its place on the sprite of {@code tex}, 0 to 1.
     */
    record Joined(float[] face, FaceTex tex) {}

    /**
     * The side {@code d} of a full block whose texture joins up with its neighbours in {@code level}. Empty for every other
     * block, to be drawn from {@link #of}.
     */
    List<Joined> joined(BlockState st, BlockPos pos, BlockAndTintGetter level, int d) {
        if (!joins.computeIfAbsent(st, s -> !ShapeMaterials.isMissing(s) && fullBlock(s) && BlockModels.INSTANCE.joins(s, pos, level))) return List.of();
        List<BakedQuad> quads = new ArrayList<>(BlockModels.INSTANCE.quads(st, pos, level, ORDER[d]));
        for (BakedQuad q : BlockModels.INSTANCE.quads(st, pos, level, null)) if (q.getDirection() == ORDER[d]) quads.add(q);
        List<Joined> out = new ArrayList<>();
        for (BakedQuad q : quads) {
            int[] v = q.getVertices();
            int stride = v.length / 4;
            TextureAtlasSprite s = q.getSprite();
            float[] f = new float[21];
            for (int k = 0; k < 4; k++) {
                int i = k * stride;
                f[k * 3] = pos.getX() + Float.intBitsToFloat(v[i]);
                f[k * 3 + 1] = pos.getY() + Float.intBitsToFloat(v[i + 1]);
                f[k * 3 + 2] = pos.getZ() + Float.intBitsToFloat(v[i + 2]);
                f[13 + k * 2] = (Float.intBitsToFloat(v[i + 4]) - s.getU0()) / (s.getU1() - s.getU0());
                f[14 + k * 2] = (Float.intBitsToFloat(v[i + 5]) - s.getV0()) / (s.getV1() - s.getV0());
            }
            out.add(new Joined(f, new FaceTex(s, tint(st, q))));
        }
        return out;
    }

    private static boolean fullBlock(BlockState st) {
        try {
            return st.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static int tint(BlockState st, BakedQuad quad) {
        if (!quad.isTinted()) return 0xFFFFFF;
        try {
            int color = Minecraft.getInstance().getBlockColors().getColor(st, null, null, quad.getTintIndex());
            if (color != -1) return color & 0xFFFFFF;
        } catch (RuntimeException ignored) { /* a colour provider that needs a level: keep it untinted */ }
        return 0xFFFFFF;
    }

    private static FaceTex[] read(BlockState st) {
        FaceTex[] out = new FaceTex[6];
        if (ShapeMaterials.isMissing(st)) {
            TextureAtlasSprite missing = Minecraft.getInstance().getTextureAtlas(TextureAtlas.LOCATION_BLOCKS)
                    .apply(MissingTextureAtlasSprite.getLocation());
            Arrays.fill(out, new FaceTex(missing, 0xFFFFFF));
            return out;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            var model = mc.getBlockRenderer().getBlockModel(st);
            for (int d = 0; d < 6; d++) {
                final Direction dir = ORDER[d];
                var quads = model.getQuads(st, dir, RandomSource.create(42));
                if (quads.isEmpty()) quads = model.getQuads(st, null, RandomSource.create(42)).stream()
                        .filter(q -> q.getDirection() == dir).toList();
                if (quads.isEmpty()) { out[d] = new FaceTex(model.getParticleIcon(), 0xFFFFFF); continue; }
                var quad = quads.get(0);
                out[d] = new FaceTex(quad.getSprite(), tint(st, quad));
            }
        } catch (RuntimeException e) {
            Arrays.fill(out, new FaceTex(null, 0xFFFFFF));
        }
        return out;
    }
}
