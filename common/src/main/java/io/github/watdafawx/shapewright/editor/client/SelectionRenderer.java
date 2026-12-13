package io.github.watdafawx.shapewright.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Symmetry;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/** The selection in the world: see-through faces and edges, faint where the ground hides them. */
public final class SelectionRenderer {

    private SelectionRenderer() {}

    public static void render(PoseStack poseStack, double camX, double camY, double camZ) {
        // What the picking ray needs, exactly as the world is drawn
        Matrix4f projection = RenderSystem.getProjectionMatrix();
        EditorSession.setView(1 / projection.m11(), projection.m11() / projection.m00());

        EditorScreen screen = net.minecraft.client.Minecraft.getInstance().screen instanceof EditorScreen open ? open : null;
        Brush.Preview brush = screen == null ? null : screen.preview();
        Region region = EditorSession.region();
        boolean pasting = EditorSession.tool == null && EditorSession.pick == EditorSession.Pick.PASTE;
        boolean moving = pasting || EditorSession.tool == null && EditorSession.pick == EditorSession.Pick.MOVE;
        Matrix4f pose = poseStack.last().pose();
        if (EditorSession.symmetry.on()) symmetry(pose, EditorSession.symmetry, EditorSession.symmetryY, camX, camY, camZ);
        if (EditorSession.tool == null && EditorSession.pick == EditorSession.Pick.PATH) {
            PathTool.render(poseStack, camX, camY, camZ);
            return; // the selection has no part in a path
        }
        if (region != null) {
            if (region.isBox()) {
                box(pose, region.box(), screen == null ? null : screen.highlighted(), camX, camY, camZ, 0xFFFFFF, true);
            } else {
                SelectionMask.render(poseStack, region.voxels(), region.box().min(), camX, camY, camZ);
                box(pose, region.box(), null, camX, camY, camZ, 0x808080, false);
            }
        }
        if (region != null && !moving && EditorSession.tool == null && EditorSession.regenOpen && EditorSession.regenChunks) {
            BlockBox at = region.box();
            var level = net.minecraft.client.Minecraft.getInstance().level;
            box(pose, new BlockBox(new BlockPos(at.min().getX() & ~15, level.getMinBuildHeight(), at.min().getZ() & ~15),
                    new BlockPos(at.max().getX() | 15, level.getMaxBuildHeight() - 1, at.max().getZ() | 15)),
                    null, camX, camY, camZ, 0xFFAA00, false);
        }
        BlockBox reach = screen == null ? null : screen.brushAt();
        if (reach != null) box(pose, reach, null, camX, camY, camZ, 0x55CCFF, false);
        // A box being dragged out, not yet joined to the selection
        BlockBox pending = screen == null ? null : screen.pending();
        if (pending != null) box(pose, pending, null, camX, camY, camZ, 0x55FF77, true);
        if (moving) {
            if (!pasting) MoveTool.follow(region);
            if (MoveTool.pending()) {
                MoveTool.renderGhost(poseStack, camX, camY, camZ);
                for (BlockBox to : MoveTool.destinations()) box(pose, to, null, camX, camY, camZ, 0x55FF77, false);
            }
            MoveTool.renderHandles(pose, screen == null ? null : screen.litHandle(), camX, camY, camZ);
        }
        if (brush != null) draw(poseStack, pose, brush, camX, camY, camZ);
        // The far end of a ramp
        BlockPos from = EditorSession.slopeFrom;
        if (from != null && Brush.sloping()) box(pose, new BlockBox(from, from), null, camX, camY, camZ, 0xFF55FF, true);
    }

    /** The line everything is mirrored or turned about, and the mirrors themselves. */
    private static void symmetry(Matrix4f pose, Symmetry symmetry, int y, double camX, double camY, double camZ) {
        float x = (float) (symmetry.x2() / 2.0 - camX), z = (float) (symmetry.z2() / 2.0 - camZ);
        float low = (float) (y - camY), reach = 24;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        RenderSystem.disableDepthTest();
        boolean both = symmetry.mode() == Symmetry.Mode.BOTH;
        // A mirror is a thin upright sheet; the line is drawn for every kind
        if (both || symmetry.mode() == Symmetry.Mode.EAST_WEST) {
            edges(pose, new float[]{x, low, z - reach}, new float[]{x, low + 5, z + reach}, 0xFF55FF, 0xC0);
        }
        if (both || symmetry.mode() == Symmetry.Mode.NORTH_SOUTH) {
            edges(pose, new float[]{x - reach, low, z}, new float[]{x + reach, low + 5, z}, 0xFF55FF, 0xC0);
        }
        edges(pose, new float[]{x - 0.05f, low - 2, z - 0.05f}, new float[]{x + 0.05f, low + 12, z + 0.05f}, 0xFF55FF, 0xFF);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    /** A box's edges in {@code colour}, with its faces too when {@code solid}. */
    private static void box(Matrix4f pose, BlockBox box, @Nullable Direction highlighted, double camX, double camY,
                            double camZ, int colour, boolean solid) {
        float grow = grow(box, camX, camY, camZ);
        float[] low = {(float) (box.min().getX() - camX) - grow, (float) (box.min().getY() - camY) - grow,
                (float) (box.min().getZ() - camZ) - grow};
        float[] high = {(float) (box.max().getX() + 1 - camX) + grow, (float) (box.max().getY() + 1 - camY) + grow,
                (float) (box.max().getZ() + 1 - camZ) + grow};

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        // Through the ground first, faintly, then what is in the open over it
        RenderSystem.disableDepthTest();
        if (solid) faces(pose, low, high, highlighted, 0x10, 0x40);
        edges(pose, low, high, colour, 0x50);
        RenderSystem.enableDepthTest();
        if (solid) faces(pose, low, high, highlighted, 0x28, 0x50);
        edges(pose, low, high, colour, 0xFF);
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void draw(PoseStack poseStack, Matrix4f pose, Brush.Preview brush, double camX, double camY, double camZ) {
        if (brush.ghost != null) brush.ghost.draw(poseStack, brush.ghostAt, camX, camY, camZ, 0.8f);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BrushRenderer.render(pose, brush, camX, camY, camZ);
        RenderSystem.depthMask(true);
        RenderSystem.disableBlend();
    }

    /**
     * How far the box is kept off the block faces it lies on, which would flicker: more from farther away,
     * where the depth buffer can tell less apart.
     */
    private static float grow(BlockBox box, double camX, double camY, double camZ) {
        double x = Math.max(Math.abs(box.min().getX() - camX), Math.abs(box.max().getX() + 1 - camX));
        double y = Math.max(Math.abs(box.min().getY() - camY), Math.abs(box.max().getY() + 1 - camY));
        double z = Math.max(Math.abs(box.min().getZ() - camZ), Math.abs(box.max().getZ() + 1 - camZ));
        return (float) Math.min(0.12, 0.005 + (x * x + y * y + z * z) * 3e-6);
    }

    private static void faces(Matrix4f pose, float[] low, float[] high, @Nullable Direction highlighted,
                              int alpha, int highlightAlpha) {
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (Direction face : Direction.values()) {
            boolean lit = face == highlighted;
            int axis = face.getAxis().ordinal();
            float at = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? high[axis] : low[axis];
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            float[][] corners = {{low[u], low[v]}, {high[u], low[v]}, {high[u], high[v]}, {low[u], high[v]}};
            for (float[] corner : corners) {
                float[] point = new float[3];
                point[axis] = at;
                point[u] = corner[0];
                point[v] = corner[1];
                buffer.addVertex(pose, point[0], point[1], point[2])
                        .setColor(lit ? 0xFF : 0x55, lit ? 0xE0 : 0xC8, lit ? 0x55 : 0xFF, lit ? highlightAlpha : alpha);
            }
        }
        BufferUploader.drawWithShader(buffer.buildOrThrow());
    }

    private static void edges(Matrix4f pose, float[] low, float[] high, int colour, int alpha) {
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        for (int axis = 0; axis < 3; axis++) {
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            for (int corner = 0; corner < 4; corner++) {
                float[] point = new float[3];
                point[u] = (corner & 1) == 0 ? low[u] : high[u];
                point[v] = (corner & 2) == 0 ? low[v] : high[v];
                point[axis] = low[axis];
                buffer.addVertex(pose, point[0], point[1], point[2]).setColor(colour >> 16 & 255, colour >> 8 & 255, colour & 255, alpha);
                point[axis] = high[axis];
                buffer.addVertex(pose, point[0], point[1], point[2]).setColor(colour >> 16 & 255, colour >> 8 & 255, colour & 255, alpha);
            }
        }
        BufferUploader.drawWithShader(buffer.buildOrThrow());
    }
}
