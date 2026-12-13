package io.github.watdafawx.shapewright.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.List;

/** The View button's part of the world: the markers, and the ruler's line and points. */
public final class ViewRenderer {

    private ViewRenderer() {}

    public static void render(PoseStack poseStack, double camX, double camY, double camZ) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        ViewAids.follow(level);
        if (ViewAids.showHidden) HiddenBlocks.update(level, new Vec3(camX, camY, camZ), EditorSession.finishedEdits());
        boolean marks = ViewAids.showHidden && !HiddenBlocks.found().isEmpty();
        if (!marks && ViewAids.points.isEmpty()) return;

        Matrix4f pose = poseStack.last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        Vec3 camera = new Vec3(camX, camY, camZ);
        if (marks) markers(pose, camera);
        if (!ViewAids.points.isEmpty()) ruler(pose, camera);
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    /** How big a marker is inside its block, and its colour: each kind looks different from across the room. */
    private static float half(HiddenBlocks.Found marker) {
        return marker.state().is(Blocks.BARRIER) ? 0.48f : marker.state().is(Blocks.LIGHT) ? 0.18f : 0.3f;
    }

    private static int colour(HiddenBlocks.Found marker) {
        return marker.state().is(Blocks.BARRIER) ? 0xFF3333 : marker.state().is(Blocks.LIGHT) ? 0xFFE033 : 0x8866FF;
    }

    private static void markers(Matrix4f pose, Vec3 camera) {
        BufferBuilder faces = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (HiddenBlocks.Found marker : HiddenBlocks.found()) {
            // A barrier is a whole wall more often than not: kept faint, so what is behind still shows
            int alpha = marker.state().is(Blocks.BARRIER) ? 0x30 : 0x90;
            cube(faces, pose, middle(marker.pos(), camera), half(marker), alpha << 24 | colour(marker));
        }
        BufferUploader.drawWithShader(faces.buildOrThrow());
        BufferBuilder lines = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
        for (HiddenBlocks.Found marker : HiddenBlocks.found()) {
            Vec3 at = middle(marker.pos(), camera);
            float half = half(marker);
            edges(lines, pose, at, half, 0xFF000000 | colour(marker));
            // Crossed out: nothing gets through a barrier
            if (marker.state().is(Blocks.BARRIER)) {
                line(lines, pose, at.add(-half, half, -half), at.add(half, half, half), 0xFF000000 | colour(marker));
                line(lines, pose, at.add(-half, half, half), at.add(half, half, -half), 0xFF000000 | colour(marker));
            }
        }
        BufferUploader.drawWithShader(lines.buildOrThrow());
    }

    private static void ruler(Matrix4f pose, Vec3 camera) {
        List<BlockPos> points = ViewAids.points;
        // Over everything: a line through a hill must not be lost in it
        RenderSystem.disableDepthTest();
        BlockPos next = ViewAids.measuring() ? ViewAids.pointed : null;
        if (next != null && next.equals(points.getLast())) next = null;
        if (points.size() > 1 || next != null) {
            BufferBuilder lines = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            for (int i = 1; i < points.size(); i++) {
                line(lines, pose, middle(points.get(i - 1), camera), middle(points.get(i), camera), 0xFF55FFFF);
            }
            // Where a click would take it
            if (next != null) line(lines, pose, middle(points.getLast(), camera), middle(next, camera), 0x8055FFFF);
            BufferUploader.drawWithShader(lines.buildOrThrow());
        }
        BufferBuilder marks = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (BlockPos point : points) {
            Vec3 at = middle(point, camera);
            cube(marks, pose, at, (float) Math.max(0.12, at.length() * 0.006), 0xF055FFFF);
        }
        BufferUploader.drawWithShader(marks.buildOrThrow());
    }

    private static Vec3 middle(BlockPos at, Vec3 camera) {
        return new Vec3(at.getX() + 0.5 - camera.x, at.getY() + 0.5 - camera.y, at.getZ() + 0.5 - camera.z);
    }

    private static void line(BufferBuilder buffer, Matrix4f pose, Vec3 from, Vec3 to, int argb) {
        buffer.addVertex(pose, (float) from.x, (float) from.y, (float) from.z).setColor(argb);
        buffer.addVertex(pose, (float) to.x, (float) to.y, (float) to.z).setColor(argb);
    }

    private static void edges(BufferBuilder buffer, Matrix4f pose, Vec3 middle, float half, int argb) {
        for (int axis = 0; axis < 3; axis++) {
            for (int corner = 0; corner < 4; corner++) {
                double[] point = new double[3];
                point[(axis + 1) % 3] = (corner & 1) == 0 ? -half : half;
                point[(axis + 2) % 3] = (corner & 2) == 0 ? -half : half;
                point[axis] = -half;
                Vec3 from = middle.add(point[0], point[1], point[2]);
                point[axis] = half;
                line(buffer, pose, from, middle.add(point[0], point[1], point[2]), argb);
            }
        }
    }

    private static void cube(BufferBuilder buffer, Matrix4f pose, Vec3 middle, float half, int argb) {
        for (Direction face : Direction.values()) {
            int axis = face.getAxis().ordinal(), u = (axis + 1) % 3, v = (axis + 2) % 3;
            for (int corner = 0; corner < 4; corner++) {
                double[] point = new double[3];
                point[axis] = face.getAxisDirection().getStep() * half;
                point[u] = corner == 1 || corner == 2 ? half : -half;
                point[v] = corner >= 2 ? half : -half;
                buffer.addVertex(pose, (float) (middle.x + point[0]), (float) (middle.y + point[1]),
                        (float) (middle.z + point[2])).setColor(argb);
            }
        }
    }
}
