package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** The textures of block faces, for previews that draw blocks as plain cubes. Keeps what it looked up; make one per screen. */
final class BlockFaces {

    /** A block face texture (null when the block has none to draw) and the tint colour (white when untinted) to draw it with. */
    record FaceTex(@Nullable TextureAtlasSprite sprite, int tint) {}

    static final int UP = 0, DOWN = 1, EAST = 2, WEST = 3, SOUTH = 4, NORTH = 5;
    private static final Direction[] ORDER = {Direction.UP, Direction.DOWN, Direction.EAST, Direction.WEST, Direction.SOUTH, Direction.NORTH};

    private final Map<BlockState, FaceTex[]> cache = new HashMap<>();

    /** The six face textures (up, down, east, west, south, north) of a block's model; its particle texture where the model has none. */
    FaceTex[] of(BlockState state) {
        return cache.computeIfAbsent(state, BlockFaces::read);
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
                int tint = 0xFFFFFF;
                if (quad.isTinted()) {
                    try {
                        int color = mc.getBlockColors().getColor(st, null, null, quad.getTintIndex());
                        if (color != -1) tint = color & 0xFFFFFF;
                    } catch (RuntimeException ignored) { /* a colour provider that needs a level: keep it untinted */ }
                }
                out[d] = new FaceTex(quad.getSprite(), tint);
            }
        } catch (RuntimeException e) {
            Arrays.fill(out, new FaceTex(null, 0xFFFFFF));
        }
        return out;
    }
}
