package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.shape.FloorDesigner;
import io.github.watdafawx.shapewright.shape.SurfaceRecipe;
import io.github.watdafawx.shapewright.shape.SurfaceRecipe.Surface;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * Draws a surface design flat, every cell with its block's own texture, in two draw calls however many cells there are, so a big
 * floor and its alternatives can be shown side by side. Cells may be smaller than a pixel grid step; the block atlas' mipmaps
 * average the texture then.
 */
final class SurfaceTiles {

    private SurfaceTiles() {}

    /** What the five slots and worn base look like on one kind of surface. Blocks are indexed by slot, then by floor plank axis. */
    static final class Skin {
        final BlockState[][] states = new BlockState[SurfaceRecipe.KINDS][3];
        private final BlockFaces.FaceTex[][] faces = new BlockFaces.FaceTex[SurfaceRecipe.KINDS][3];
        private final boolean[] turns = new boolean[SurfaceRecipe.KINDS];
        private final Item[] items = new Item[SurfaceRecipe.KINDS];

        Skin(Surface surface, String[] blocks, BlockFaces textures) {
            // The side of the block the player sees: from above, from in front, from below
            int side = switch (surface) {
                case FLOOR -> BlockFaces.UP;
                case WALL -> BlockFaces.SOUTH;
                case CEILING -> BlockFaces.DOWN;
            };
            for (int i = 0; i < SurfaceRecipe.KINDS; i++) {
                items[i] = itemOf(blocks[i]);
                if (!(items[i] instanceof BlockItem bi)) continue;
                BlockState st = bi.getBlock().defaultBlockState();
                turns[i] = st.hasProperty(BlockStateProperties.AXIS);
                states[i][FloorDesigner.AXIS_DEFAULT] = st;
                states[i][FloorDesigner.AXIS_X] = turns[i] ? st.setValue(BlockStateProperties.AXIS, Direction.Axis.X) : st;
                states[i][FloorDesigner.AXIS_Z] = turns[i] ? st.setValue(BlockStateProperties.AXIS, Direction.Axis.Z) : st;
                for (int a = 0; a < 3; a++) faces[i][a] = textures.of(states[i][a])[side];
            }
        }

        /** The slot's average colour; read every time, as the colour scan may still be running. */
        int color(int slot) {
            return items[slot] != null ? 0xFF000000 | BlockColorCache.colorOf(items[slot]) : 0xFF888888;
        }
    }

    static @Nullable Item itemOf(String id) {
        ResourceLocation loc = id == null || id.isEmpty() ? null : ResourceLocation.tryParse(id);
        return loc == null ? null : BuiltInRegistries.ITEM.getOptional(loc).orElse(null);
    }

    /**
     * Draws the design with its top left corner at (x, y).
     *
     * @param recipe whose paint to show
     * @param cell   GUI pixels per block
     * @param lines  draws a line between blocks (only where cells are big enough)
     * @param checker the colour of every other empty cell, or 0
     * @param clip   x0, y0, x1, y1 in GUI pixels: cells outside are left out (the caller still sets the scissor)
     */
    static void draw(GuiGraphics g, SurfaceRecipe recipe, SurfaceRecipe.Layout l, Skin skin, float x, float y, float cell,
                     boolean lines, int checker, int[] clip) {
        int c0 = Math.max(0, (int) Math.floor((clip[0] - x) / cell)), c1 = Math.min(l.width() - 1, (int) Math.floor((clip[2] - x) / cell));
        int r0 = Math.max(0, (int) Math.floor((clip[1] - y) / cell)), r1 = Math.min(l.height() - 1, (int) Math.floor((clip[3] - y) / cell));
        if (c0 > c1 || r0 > r1) return;
        g.flush(); // what was drawn before stays below
        Matrix4f m = g.pose().last().pose();
        int[] colors = new int[SurfaceRecipe.KINDS];
        for (int i = 0; i < colors.length; i++) colors[i] = skin.color(i);

        BufferBuilder flat = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int r = r0; r <= r1; r++) {
            for (int c = c0; c <= c1; c++) {
                int slot = recipe.cellAt(l, c, r);
                if (slot >= 0 && face(skin, l, slot, c, r) != null) continue;
                int color = slot >= 0 ? colors[slot] : ((c + r) & 1) == 0 ? checker : 0;
                if (color != 0) quad(flat, m, x + c * cell, y + r * cell, x + (c + 1) * cell, y + (r + 1) * cell, color);
            }
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        submit(flat, false);

        BufferBuilder tex = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        for (int r = r0; r <= r1; r++) {
            for (int c = c0; c <= c1; c++) {
                int slot = recipe.cellAt(l, c, r);
                BlockFaces.FaceTex f = slot >= 0 ? face(skin, l, slot, c, r) : null;
                if (f == null) continue;
                TextureAtlasSprite s = f.sprite();
                int color = 0xFF000000 | f.tint();
                float px0 = x + c * cell, py0 = y + r * cell, px1 = px0 + cell, py1 = py0 + cell;
                // A plank along x shows its grain across: the texture is turned a quarter
                boolean turned = skin.turns[slot] && axis(l, c, r) == FloorDesigner.AXIS_X;
                tex.addVertex(m, px0, py0, 0).setUv(s.getU0(), s.getV0()).setColor(color);
                tex.addVertex(m, px0, py1, 0).setUv(turned ? s.getU1() : s.getU0(), turned ? s.getV0() : s.getV1()).setColor(color);
                tex.addVertex(m, px1, py1, 0).setUv(s.getU1(), s.getV1()).setColor(color);
                tex.addVertex(m, px1, py0, 0).setUv(turned ? s.getU0() : s.getU1(), turned ? s.getV1() : s.getV0()).setColor(color);
            }
        }
        var atlas = Minecraft.getInstance().getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS);
        atlas.setFilter(false, true);
        RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_BLOCKS);
        submit(tex, true);

        if (cell >= 4) {
            BufferBuilder over = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (int r = r0; r <= r1; r++) {
                for (int c = c0; c <= c1; c++) {
                    if (recipe.cellAt(l, c, r) < 0) continue;
                    float px = x + c * cell, py = y + r * cell;
                    int rel = l.relief()[r][c];
                    if (rel > 0) {
                        // Raised: lit along the top and left, dark below
                        quad(over, m, px, py, px + cell, py + 1, 0x45FFFFFF);
                        quad(over, m, px, py, px + 1, py + cell, 0x35FFFFFF);
                        quad(over, m, px, py + cell - 1, px + cell, py + cell, 0x45000000);
                    } else if (rel < 0) {
                        quad(over, m, px, py, px + cell, py + cell, 0x30000000);
                    }
                    if (lines && cell >= 5) {
                        quad(over, m, px + cell - 1, py, px + cell, py + cell, 0x40000000);
                        quad(over, m, px, py + cell - 1, px + cell, py + cell, 0x40000000);
                    }
                }
            }
            submit(over, false);
        }
        RenderSystem.disableBlend();
    }

    private static int axis(SurfaceRecipe.Layout l, int c, int r) {
        return l.axes() != null && r < l.axes().length && c < l.axes()[r].length ? l.axes()[r][c] : FloorDesigner.AXIS_DEFAULT;
    }

    /** The block a cell of the design is built from, plank direction included; null when its slot holds no block. */
    static @Nullable BlockState stateAt(Skin skin, SurfaceRecipe.Layout l, int slot, int c, int r) {
        return skin.states[slot][axis(l, c, r)];
    }

    private static BlockFaces.@Nullable FaceTex face(Skin skin, SurfaceRecipe.Layout l, int slot, int c, int r) {
        BlockFaces.FaceTex f = skin.faces[slot][axis(l, c, r)];
        return f == null || f.sprite() == null ? null : f;
    }

    private static void quad(BufferBuilder b, Matrix4f m, float x0, float y0, float x1, float y1, int color) {
        b.addVertex(m, x0, y0, 0).setColor(color);
        b.addVertex(m, x0, y1, 0).setColor(color);
        b.addVertex(m, x1, y1, 0).setColor(color);
        b.addVertex(m, x1, y0, 0).setColor(color);
    }

    private static void submit(BufferBuilder b, boolean textured) {
        MeshData mesh = b.build();
        if (mesh == null) return;
        RenderSystem.setShader(textured ? GameRenderer::getPositionTexColorShader : GameRenderer::getPositionColorShader);
        BufferUploader.drawWithShader(mesh);
    }
}
