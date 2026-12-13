package io.github.watdafawx.shapewright.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.watdafawx.shapewright.editor.Voxels;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/** A selection of any shape, drawn over its blocks: built into buffers when it changes, then only redrawn. */
final class SelectionMask {

    /** Faces and edge pieces drawn at most: beyond this a selection shows in part. */
    private static final int MOST = 600_000;

    private static @Nullable Voxels shown;
    private static @Nullable VertexBuffer faces, edges;
    private static BlockPos origin = BlockPos.ZERO;

    private SelectionMask() {}

    static void render(PoseStack poseStack, Voxels voxels, BlockPos low, double camX, double camY, double camZ) {
        if (voxels != shown) build(voxels, low);
        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(poseStack.last().pose())
                .translate((float) (origin.getX() - camX), (float) (origin.getY() - camY), (float) (origin.getZ() - camZ));
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        // Through the ground first, faintly, then what is in the open over it
        RenderSystem.disableDepthTest();
        draw(faces, view, 0.12f);
        draw(edges, view, 0.3f);
        RenderSystem.enableDepthTest();
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(-1f, -10f);
        draw(faces, view, 0.3f);
        RenderSystem.polygonOffset(0f, 0f);
        RenderSystem.disablePolygonOffset();
        draw(edges, view, 1f);
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void draw(@Nullable VertexBuffer buffer, Matrix4f view, float alpha) {
        if (buffer == null) return;
        RenderSystem.setShaderColor(1f, 1f, 1f, alpha);
        buffer.bind();
        buffer.drawWithShader(view, RenderSystem.getProjectionMatrix(), GameRenderer.getPositionColorShader());
        VertexBuffer.unbind();
    }

    static void close() {
        if (faces != null) faces.close();
        if (edges != null) edges.close();
        faces = edges = null;
        shown = null;
    }

    private static void build(Voxels voxels, BlockPos low) {
        close();
        shown = voxels;
        origin = low;
        BufferBuilder quads = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int[] count = {0};
        voxels.forEach((x, y, z) -> {
            for (Direction face : Direction.values()) {
                if (count[0] >= MOST || voxels.contains(x + face.getStepX(), y + face.getStepY(), z + face.getStepZ())) continue;
                count[0]++;
                face(quads, x - low.getX(), y - low.getY(), z - low.getZ(), face);
            }
        });
        faces = upload(quads.build());

        // A second builder: the first had to be finished before this one may start
        BufferBuilder lines = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        int[] drawn = {0};
        voxels.forEach((x, y, z) -> {
            for (Direction face : Direction.values()) {
                if (voxels.contains(x + face.getStepX(), y + face.getStepY(), z + face.getStepZ())) continue;
                for (Direction side : Direction.values()) {
                    if (side.getAxis() == face.getAxis() || drawn[0] >= MOST) continue;
                    // An edge of a patch: the face does not carry on beside it
                    int sx = x + side.getStepX(), sy = y + side.getStepY(), sz = z + side.getStepZ();
                    if (voxels.contains(sx, sy, sz)
                            && !voxels.contains(sx + face.getStepX(), sy + face.getStepY(), sz + face.getStepZ())) continue;
                    drawn[0]++;
                    edge(lines, x - low.getX(), y - low.getY(), z - low.getZ(), face, side);
                }
            }
        });
        edges = upload(lines.build());
    }

    private static @Nullable VertexBuffer upload(@Nullable MeshData data) {
        if (data == null) return null;
        VertexBuffer buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        buffer.bind();
        buffer.upload(data);
        VertexBuffer.unbind();
        return buffer;
    }

    private static void face(BufferBuilder buffer, int x, int y, int z, Direction face) {
        int axis = face.getAxis().ordinal(), u = (axis + 1) % 3, v = (axis + 2) % 3;
        float out = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.005f : -0.005f;
        int[] at = {x, y, z};
        for (int corner = 0; corner < 4; corner++) {
            float[] point = new float[3];
            point[axis] = at[axis] + out;
            point[u] = at[u] + (corner == 1 || corner == 2 ? 1 : 0);
            point[v] = at[v] + (corner >= 2 ? 1 : 0);
            buffer.addVertex(point[0], point[1], point[2]).setColor(0x55, 0xC8, 0xFF, 0xFF);
        }
    }

    /** The edge of a block's face on the side towards {@code side}. */
    private static void edge(BufferBuilder buffer, int x, int y, int z, Direction face, Direction side) {
        int axis = face.getAxis().ordinal(), s = side.getAxis().ordinal(), along = 3 - axis - s;
        float[] point = new float[3];
        int[] at = {x, y, z};
        point[axis] = at[axis] + (face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1.01f : -0.01f);
        point[s] = at[s] + (side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0);
        for (int end = 0; end < 2; end++) {
            point[along] = at[along] + end;
            buffer.addVertex(point[0], point[1], point[2]).setColor(0xFF, 0xFF, 0xFF, 0xFF);
        }
    }
}
