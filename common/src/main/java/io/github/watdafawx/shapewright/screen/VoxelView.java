package io.github.watdafawx.shapewright.screen;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import io.github.watdafawx.shapewright.render.PreviewLevel;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A rotatable 3D view of colored cubes for screens: drag to rotate, scroll to zoom. Only faces with no
 * neighbor are drawn, each shaded by its direction, with alternating shades so blocks can be counted.
 * The owning screen supplies the cells and their colors ({@link #setCells}) or blocks, drawn with their own textures
 * ({@link #setBlocks}; {@link #close} when done), and forwards mouse input.
 */
public class VoxelView {

    public float yaw = 35, pitch = 28, zoom = 1;
    private boolean dragging = false;

    private Object facesKey;
    /** Visible faces: x, y, z of four corners, then an ARGB color. */
    private float[][] faces = new float[0][];
    private float[] center = new float[3];
    private float radius = 1;

    /** Set by {@link #setBlocks}: the cells shown, and the face textures waiting to be sent to the GPU. */
    private Map<Cell, BlockState> blocks;
    private TextureAtlasSprite[] sprites;
    private boolean uploaded;
    private @Nullable VertexBuffer flatMesh, texturedMesh;
    /** Where the last picture was drawn, for {@link #pick}. */
    private float lastCx, lastCy, lastScale = 1;

    private static final int[][] DIRS = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    private static final float[] LIGHT = {1f, 0.5f, 0.8f, 0.8f, 0.65f, 0.65f};
    private static final float[][][] CORNERS = {
            {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}},
            {{0, 0, 0}, {1, 0, 0}, {1, 0, 1}, {0, 0, 1}},
            {{1, 0, 0}, {1, 1, 0}, {1, 1, 1}, {1, 0, 1}},
            {{0, 0, 0}, {0, 0, 1}, {0, 1, 1}, {0, 1, 0}},
            {{0, 0, 1}, {1, 0, 1}, {1, 1, 1}, {0, 1, 1}},
            {{0, 0, 0}, {0, 1, 0}, {1, 1, 0}, {1, 0, 0}}};

    /**
     * Sets what to draw; rebuilt only when {@code key} changes.
     *
     * @param colors cell → 0xRRGGBB (alpha is ignored)
     * @param solid  cells that hide the faces of their neighbors (usually all of {@code colors})
     */
    public void setCells(Object key, Map<Cell, Integer> colors, java.util.Set<Cell> solid) {
        if (Objects.equals(key, facesKey)) return;
        facesKey = key;
        blocks = null;
        float[] lo = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] hi = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        List<float[]> out = new ArrayList<>();
        for (var e : colors.entrySet()) {
            Cell c = e.getKey();
            float[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], v[a]); hi[a] = Math.max(hi[a], v[a] + 1); }
            float checker = ((c.x() + c.y() + c.z()) & 1) == 1 ? 0.88f : 1f;
            for (int d = 0; d < 6; d++) {
                if (solid.contains(new Cell(c.x() + DIRS[d][0], c.y() + DIRS[d][1], c.z() + DIRS[d][2]))) continue;
                float[] f = new float[13];
                for (int k = 0; k < 4; k++) {
                    f[k * 3] = c.x() + CORNERS[d][k][0];
                    f[k * 3 + 1] = c.y() + CORNERS[d][k][1];
                    f[k * 3 + 2] = c.z() + CORNERS[d][k][2];
                }
                f[12] = shade(e.getValue(), LIGHT[d] * checker);
                out.add(f);
            }
        }
        faces = out.toArray(new float[0][]);
        if (colors.isEmpty()) return;
        center = new float[]{(lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2};
        radius = Math.max(1, (float) Math.sqrt(sq(hi[0] - lo[0]) + sq(hi[1] - lo[1]) + sq(hi[2] - lo[2])) / 2);
    }

    /**
     * Shows blocks with their own textures instead of flat colours; rebuilt only when {@code key} changes. The faces are sent to
     * the GPU once, so a big design can be turned smoothly. Call {@link #close} when the view goes away.
     *
     * @param fallback colour (0xRRGGBB) of a block without a texture
     */
    void setBlocks(Object key, Map<Cell, BlockState> blocks, BlockFaces textures, java.util.function.ToIntFunction<BlockState> fallback) {
        if (Objects.equals(key, facesKey)) return;
        facesKey = key;
        this.blocks = blocks;
        uploaded = false;
        float[] lo = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] hi = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        List<float[]> out = new ArrayList<>();
        List<TextureAtlasSprite> tex = new ArrayList<>();
        PreviewLevel around = new PreviewLevel(Minecraft.getInstance().level, p -> blocks.get(new Cell(p.getX(), p.getY(), p.getZ())));
        for (var e : blocks.entrySet()) {
            Cell c = e.getKey();
            BlockState st = e.getValue();
            BlockFaces.FaceTex[] side = textures.of(st);
            Direction.Axis axis = st.hasProperty(BlockStateProperties.AXIS) ? st.getValue(BlockStateProperties.AXIS) : null;
            float[] v = {c.x(), c.y(), c.z()};
            for (int a = 0; a < 3; a++) { lo[a] = Math.min(lo[a], v[a]); hi[a] = Math.max(hi[a], v[a] + 1); }
            for (int d = 0; d < 6; d++) {
                BlockState next = blocks.get(new Cell(c.x() + DIRS[d][0], c.y() + DIRS[d][1], c.z() + DIRS[d][2]));
                if (next != null && (next.canOcclude() || next == st)) continue;
                // Light blocks shine on every side
                float light = st.getLightEmission() >= 12 ? 1 : LIGHT[d];
                List<BlockFaces.Joined> joined = textures.joined(st, new BlockPos(c.x(), c.y(), c.z()), around, d);
                for (BlockFaces.Joined j : joined) {
                    j.face()[12] = shade(j.tex().tint(), light);
                    out.add(j.face());
                    tex.add(j.tex().sprite());
                }
                if (!joined.isEmpty()) continue;
                // A lying log shows its grain along its axis: the texture of those sides is turned
                boolean turned = axis == Direction.Axis.X ? d != BlockFaces.EAST && d != BlockFaces.WEST
                        : axis == Direction.Axis.Z && (d == BlockFaces.EAST || d == BlockFaces.WEST);
                float[] f = new float[21];
                for (int k = 0; k < 4; k++) {
                    float[] at = CORNERS[d][k];
                    f[k * 3] = c.x() + at[0];
                    f[k * 3 + 1] = c.y() + at[1];
                    f[k * 3 + 2] = c.z() + at[2];
                    float u = d < 2 || d >= 4 ? at[0] : at[2], t = d < 2 ? at[2] : 1 - at[1];
                    f[13 + k * 2] = turned ? t : u;
                    f[14 + k * 2] = turned ? u : t;
                }
                f[12] = shade(side[d].sprite() != null ? side[d].tint() : fallback.applyAsInt(st), light);
                out.add(f);
                tex.add(side[d].sprite());
            }
        }
        faces = out.toArray(new float[0][]);
        sprites = tex.toArray(new TextureAtlasSprite[0]);
        if (blocks.isEmpty()) return;
        center = new float[]{(lo[0] + hi[0]) / 2, (lo[1] + hi[1]) / 2, (lo[2] + hi[2]) / 2};
        radius = Math.max(1, (float) Math.sqrt(sq(hi[0] - lo[0]) + sq(hi[1] - lo[1]) + sq(hi[2] - lo[2])) / 2);
    }

    private void drawMeshes(GuiGraphics g, Matrix4f matrix) {
        RenderType textured = RenderType.text(TextureAtlas.LOCATION_BLOCKS);
        if (!uploaded) {
            uploaded = true;
            flatMesh = ShapePreview.upload(flatMesh, RenderType.debugQuads(), b -> {
                for (int i = 0; i < faces.length; i++) {
                    if (sprites[i] != null) continue;
                    float[] f = faces[i];
                    for (int v = 0; v < 4; v++) b.addVertex(f[v * 3], f[v * 3 + 1], f[v * 3 + 2]).setColor((int) f[12]);
                }
            });
            texturedMesh = ShapePreview.upload(texturedMesh, textured, b -> {
                for (int i = 0; i < faces.length; i++) {
                    TextureAtlasSprite s = sprites[i];
                    if (s == null) continue;
                    float[] f = faces[i];
                    // From both sides, so the winding under the flipped screen axes cannot hide a face
                    for (int pass = 0; pass < 2; pass++) {
                        for (int k = 0; k < 4; k++) {
                            int v = pass == 0 ? k : 3 - k;
                            b.addVertex(f[v * 3], f[v * 3 + 1], f[v * 3 + 2]).setColor((int) f[12])
                                    .setUv(s.getU0() + (s.getU1() - s.getU0()) * f[13 + v * 2], s.getV0() + (s.getV1() - s.getV0()) * f[14 + v * 2])
                                    .setLight(LightTexture.FULL_BRIGHT);
                        }
                    }
                }
            });
        }
        g.flush();
        Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(matrix);
        ShapePreview.draw(flatMesh, RenderType.debugQuads(), modelView);
        ShapePreview.draw(texturedMesh, textured, modelView);
    }

    /** Frees the GPU buffers; the next {@link #render} makes them again. */
    void close() {
        if (flatMesh != null) flatMesh.close();
        if (texturedMesh != null) texturedMesh.close();
        flatMesh = null;
        texturedMesh = null;
        uploaded = false;
    }

    /** The block of {@link #setBlocks} drawn at a point of the last picture, or null. */
    @Nullable Cell pick(double mx, double my) {
        if (blocks == null || blocks.isEmpty()) return null;
        Matrix4f back = new Matrix4f().rotateX((float) Math.toRadians(pitch)).rotateY((float) Math.toRadians(yaw)).invert();
        Vector3f from = back.transformPosition(new Vector3f((float) (mx - lastCx) / lastScale, (float) (lastCy - my) / lastScale, radius + 1));
        Vector3f step = back.transformDirection(new Vector3f(0, 0, -0.1f));
        from.add(center[0], center[1], center[2]);
        for (float t = 0; t < 2 * radius + 2; t += 0.1f) {
            Cell c = new Cell((int) Math.floor(from.x), (int) Math.floor(from.y), (int) Math.floor(from.z));
            if (blocks.containsKey(c)) return c;
            from.add(step);
        }
        return null;
    }

    public void render(GuiGraphics g, int x, int y, int w, int h) {
        float scale = zoom * 0.46f * Math.min(w, h) / radius;
        lastCx = x + w / 2f;
        lastCy = y + h / 2f;
        lastScale = scale;
        g.enableScissor(x, y, x + w, y + h);
        PoseStack pose = g.pose();
        pose.pushPose();
        pose.translate(x + w / 2f, y + h / 2f, 100);
        // World y up = screen up; depth squashed to stay between the background and tooltips at any zoom
        pose.scale(scale, -scale, Math.min(scale, 60f / radius));
        pose.mulPose(Axis.XP.rotationDegrees(pitch));
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.translate(-center[0], -center[1], -center[2]);
        Matrix4f matrix = pose.last().pose();
        if (blocks != null) {
            drawMeshes(g, matrix);
            pose.popPose();
            g.disableScissor();
            // Menus and tooltips drawn later must not hide behind the blocks
            RenderSystem.clear(256, Minecraft.ON_OSX);
            return;
        }
        VertexConsumer buffer = g.bufferSource().getBuffer(RenderType.debugQuads());
        for (float[] f : faces) {
            int color = (int) f[12];
            for (int v = 0; v < 4; v++) buffer.addVertex(matrix, f[v * 3], f[v * 3 + 1], f[v * 3 + 2]).setColor(color);
        }
        g.flush();
        pose.popPose();
        g.disableScissor();
    }

    // ---- input, forwarded by the screen ----------------------------------------

    public boolean mouseClicked(double mx, double my, int x, int y, int w, int h) {
        dragging = mx >= x && mx < x + w && my >= y && my < y + h;
        return dragging;
    }

    public boolean mouseDragged(double dragX, double dragY) {
        if (!dragging) return false;
        yaw += (float) dragX * 0.9f;
        pitch = Math.max(-89, Math.min(89, pitch + (float) dragY * 0.9f));
        return true;
    }

    public void mouseReleased() {
        dragging = false;
    }

    public void zoom(double scrollY) {
        zoom = Math.max(0.3f, Math.min(8f, zoom * (scrollY > 0 ? 1.15f : 1 / 1.15f)));
    }

    private static float sq(float v) { return v * v; }

    private static int shade(int rgb, float f) {
        int r = Math.min(255, (int) (((rgb >> 16) & 0xFF) * f));
        int gr = Math.min(255, (int) (((rgb >> 8) & 0xFF) * f));
        int b = Math.min(255, (int) ((rgb & 0xFF) * f));
        return 0xFF000000 | r << 16 | gr << 8 | b;
    }
}
