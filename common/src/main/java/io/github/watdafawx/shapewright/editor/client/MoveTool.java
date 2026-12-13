package io.github.watdafawx.shapewright.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.watdafawx.shapewright.clipboard.Clip;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.EditorClip;
import io.github.watdafawx.shapewright.editor.EditorMath;
import io.github.watdafawx.shapewright.editor.MoveRequest;
import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.render.EditorGhost;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.Map;

/**
 * Carrying the selection, or a copy being pasted: how far, turned how, the see-through blocks showing where
 * they would land, and the arrows and ring to pull it around by.
 */
final class MoveTool {

    enum Handle { X, Y, Z, RING }

    /** Blocks shown see-through at most; a bigger selection shows only its outline. */
    private static final int GHOSTED = 60_000;
    private static final int RING_PIECES = 48;

    private record GhostKey(Region source, Clip.Transform transform, int edits, ClientLevel level) {}

    private static @Nullable Region source;
    /** The copy being pasted, {@link #source} then being where it came from; null while moving a selection. */
    private static @Nullable EditorClip pasting;
    static int dx, dy, dz;
    static Clip.Transform transform = Clip.Transform.NONE;
    /** How many to put down in a row. */
    static int copies = 1;

    private static @Nullable EditorGhost ghost;
    private static @Nullable GhostKey ghostKey;

    private static @Nullable Handle dragging;
    private static Vec3 dragCentre = Vec3.ZERO;
    private static double dragStart;
    private static int startX, startY, startZ;
    private static Clip.Transform startTransform = Clip.Transform.NONE;

    private MoveTool() {}

    /** Starts over when the selection is no longer the one being carried. */
    static void follow(@Nullable Region selection) {
        if (selection == source && pasting == null) return;
        pasting = null;
        source = selection;
        reset();
    }

    /** Takes up a copy to paste, to start with where it came from. */
    static void carry(EditorClip clip, BlockPos corner) {
        pasting = clip;
        source = clip.placedAt(Clip.Transform.NONE, corner);
        reset();
    }

    /** Stands the middle of what is carried on a block. */
    static void standOn(BlockPos at) {
        BlockBox to = destination();
        if (to == null) return;
        dx += at.getX() - (to.min().getX() + to.sizeX() / 2);
        dy += at.getY() - to.min().getY();
        dz += at.getZ() - (to.min().getZ() + to.sizeZ() / 2);
    }

    static void reset() {
        dx = dy = dz = 0;
        copies = 1;
        transform = Clip.Transform.NONE;
        dragging = null;
    }

    /** Whether it would go anywhere. */
    static boolean pending() {
        return source != null && (pasting != null || dx != 0 || dy != 0 || dz != 0 || !transform.equals(Clip.Transform.NONE));
    }

    /** Whether there is something to turn and pull around. */
    static boolean carrying() {
        return source != null;
    }

    static @Nullable BlockBox destination() {
        if (source == null) return null;
        return new MoveRequest(source.box(), 0, transform, MoveRequest.corner(source.box(), transform, dx, dy, dz),
                false, false).destination();
    }

    static MoveRequest request(int selection, boolean copy, boolean air, boolean entities) {
        return new MoveRequest(source.box(), selection, transform, MoveRequest.corner(source.box(), transform, dx, dy, dz),
                copy, air, pasting == null ? copies : 1, entities);
    }

    /** Sets the offset to the selection's own length one way, so copies stand side by side. */
    static void beside(Direction way) {
        BlockBox to = destination();
        if (to == null) return;
        dx = way.getStepX() * to.sizeX();
        dy = way.getStepY() * to.sizeY();
        dz = way.getStepZ() * to.sizeZ();
    }

    /** The bounds of every copy that would be put down, the first first. */
    static java.util.List<BlockBox> destinations() {
        BlockBox first = destination();
        if (first == null) return java.util.List.of();
        MoveRequest request = request(0, false, false, false);
        java.util.List<BlockBox> all = new java.util.ArrayList<>();
        for (int i = 0; i < request.copies(); i++) {
            all.add(new BlockBox(request.further(first.min(), i), request.further(first.max(), i)));
        }
        return all;
    }

    static void turn(int quarters) {
        transform = transform.turn(quarters);
    }

    static void flip(Direction.Axis axis) {
        transform = transform.flip(axis);
    }

    static void close() {
        if (ghost != null) ghost.close();
        ghost = null;
        ghostKey = null;
        source = null;
        pasting = null;
        reset();
    }

    // -------------------------------------------------------------------------
    // The handles
    // -------------------------------------------------------------------------

    private static Vec3 centre(BlockBox box) {
        return new Vec3(box.min().getX() + box.sizeX() / 2.0, box.min().getY() + box.sizeY() / 2.0,
                box.min().getZ() + box.sizeZ() / 2.0);
    }

    /** The arrows' length: the same size on screen however far off. */
    private static double length(Vec3 centre) {
        return Math.max(1, EditorSession.camera().position().distanceTo(centre) * 0.16);
    }

    private static Vec3 axis(Handle handle) {
        return switch (handle) {
            case X -> new Vec3(1, 0, 0);
            case Y -> new Vec3(0, 1, 0);
            default -> new Vec3(0, 0, 1);
        };
    }

    private static Vec3 onRing(Vec3 centre, double radius, double turn) {
        double angle = turn * Math.PI * 2;
        return centre.add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
    }

    /** The handle under a point of the screen, in pixels of a screen this size. */
    static @Nullable Handle handleAt(double mouseX, double mouseY, int width, int height) {
        BlockBox to = destination();
        if (to == null) return null;
        Vec3 centre = centre(to);
        double length = length(centre), best = 6;
        Handle found = null;
        for (Handle handle : new Handle[]{Handle.X, Handle.Y, Handle.Z}) {
            double far = distance(mouseX, mouseY, centre.add(axis(handle).scale(length * 0.15)),
                    centre.add(axis(handle).scale(length)), width, height);
            if (far < best) {
                best = far;
                found = handle;
            }
        }
        for (int i = 0; i < RING_PIECES; i++) {
            double far = distance(mouseX, mouseY, onRing(centre, length * 0.7, i / (double) RING_PIECES),
                    onRing(centre, length * 0.7, (i + 1) / (double) RING_PIECES), width, height);
            if (far < best) {
                best = far;
                found = Handle.RING;
            }
        }
        return found;
    }

    private static double distance(double x, double y, Vec3 from, Vec3 to, int width, int height) {
        double[] a = EditorSession.project(from), b = EditorSession.project(to);
        if (a == null || b == null) return Double.MAX_VALUE;
        return EditorMath.toSegment(x, y, (a[0] + 1) / 2 * width, (1 - a[1]) / 2 * height,
                (b[0] + 1) / 2 * width, (1 - b[1]) / 2 * height);
    }

    static @Nullable Handle dragging() {
        return dragging;
    }

    /** Takes hold of a handle with the mouse ray. */
    static void grab(Handle handle, Vec3 from, Vec3 dir) {
        BlockBox to = destination();
        if (to == null) return;
        dragCentre = centre(to);
        startX = dx;
        startY = dy;
        startZ = dz;
        startTransform = transform;
        dragStart = measure(handle, from, dir);
        dragging = Double.isNaN(dragStart) ? null : handle;
    }

    /** Where the mouse ray is along a handle: blocks along an arrow, or the angle round the ring. */
    private static double measure(Handle handle, Vec3 from, Vec3 dir) {
        if (handle == Handle.RING) {
            double along = (dragCentre.y - from.y) / dir.y;
            if (!(along > 0 && along < 4096)) return Double.NaN;
            return Math.atan2(from.z + dir.z * along - dragCentre.z, from.x + dir.x * along - dragCentre.x);
        }
        return EditorMath.alongAxis(from, dir, dragCentre, switch (handle) {
            case X -> Direction.Axis.X;
            case Y -> Direction.Axis.Y;
            default -> Direction.Axis.Z;
        });
    }

    static void drag(Vec3 from, Vec3 dir) {
        if (dragging == null) return;
        double now = measure(dragging, from, dir);
        if (Double.isNaN(now)) return;
        if (dragging == Handle.RING) {
            // Turning goes from +x towards +z, which is the way the angle grows
            transform = startTransform.turn((int) Math.round((now - dragStart) / (Math.PI / 2)));
            return;
        }
        double along = now - dragStart;
        if (Math.abs(along) > 512) return; // near the axis' vanishing point
        int blocks = (int) Math.round(along);
        if (dragging == Handle.X) dx = startX + blocks;
        else if (dragging == Handle.Y) dy = startY + blocks;
        else dz = startZ + blocks;
    }

    static void release() {
        dragging = null;
    }

    static void cancelDrag() {
        if (dragging == null) return;
        dx = startX;
        dy = startY;
        dz = startZ;
        transform = startTransform;
        dragging = null;
    }

    // -------------------------------------------------------------------------
    // Drawing
    // -------------------------------------------------------------------------

    /** The blocks where they would land. */
    static void renderGhost(PoseStack poseStack, double camX, double camY, double camZ) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !pending()) return;
        GhostKey key = new GhostKey(source, transform, EditorSession.finishedEdits(), level);
        if (!key.equals(ghostKey)) {
            if (ghost != null) ghost.close();
            ghost = build(level, source, transform);
            ghostKey = key;
        }
        if (ghost == null) return;
        for (BlockBox box : destinations()) ghost.draw(poseStack, box.min(), camX, camY, camZ, 0.75f);
    }

    /** The turned blocks, placed as if at the selection's own corner, or null when there are too many. */
    private static @Nullable EditorGhost build(ClientLevel level, Region region, Clip.Transform turned) {
        BlockBox box = region.box();
        if (region.size() > 2_000_000) return null;
        Map<BlockPos, BlockState> blocks = new HashMap<>();
        Vec3i size = MoveRequest.size(box);
        BlockPos min = box.min();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        if (pasting != null) {
            for (int i = 0; i < pasting.positions().size() && blocks.size() <= GHOSTED; i++) {
                BlockState state = Block.stateById(pasting.states().getInt(i));
                if (!state.isAir()) blocks.put(pasting.placed(i, turned, min), turned.apply(state));
            }
        } else region.forEach((x, y, z) -> {
            if (blocks.size() > GHOSTED) return;
            BlockState state = level.getBlockState(pos.set(x, y, z));
            if (state.isAir()) return;
            BlockPos local = turned.apply(new BlockPos(x - min.getX(), y - min.getY(), z - min.getZ()), size);
            blocks.put(min.offset(local), turned.apply(state));
        });
        return blocks.isEmpty() || blocks.size() > GHOSTED ? null : EditorGhost.build(level, min, blocks);
    }

    /** The arrows and the ring, over everything. */
    static void renderHandles(Matrix4f pose, @Nullable Handle lit, double camX, double camY, double camZ) {
        BlockBox to = destination();
        if (to == null) return;
        Vec3 centre = centre(to), camera = new Vec3(camX, camY, camZ);
        double length = length(centre), thick = length * 0.018;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        BufferBuilder buffer = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        int[] colours = {0xFFFF5555, 0xFF55FF55, 0xFF5588FF};
        for (Handle handle : new Handle[]{Handle.X, Handle.Y, Handle.Z}) {
            int colour = handle == lit ? 0xFFFFFF55 : colours[handle.ordinal()];
            Vec3 way = axis(handle);
            cube(buffer, pose, centre.add(way.scale(length * 0.15)).subtract(camera),
                    centre.add(way.scale(length * 0.85)).subtract(camera), thick, colour);
            cube(buffer, pose, centre.add(way.scale(length * 0.85)).subtract(camera),
                    centre.add(way.scale(length)).subtract(camera), thick * 3, colour);
        }
        int ring = lit == Handle.RING ? 0xFFFFFF55 : 0xFFFFAA00;
        for (int i = 0; i < RING_PIECES; i++) {
            double a = i / (double) RING_PIECES, b = (i + 1) / (double) RING_PIECES;
            for (Vec3 point : new Vec3[]{onRing(centre, length * 0.7 - thick, a), onRing(centre, length * 0.7 + thick, a),
                    onRing(centre, length * 0.7 + thick, b), onRing(centre, length * 0.7 - thick, b)}) {
                Vec3 at = point.subtract(camera);
                buffer.addVertex(pose, (float) at.x, (float) at.y, (float) at.z).setColor(ring);
            }
        }
        BufferUploader.drawWithShader(buffer.buildOrThrow());
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    /** A square bar along an axis. */
    private static void cube(BufferBuilder buffer, Matrix4f pose, Vec3 from, Vec3 to, double half, int colour) {
        double[] low = {Math.min(from.x, to.x), Math.min(from.y, to.y), Math.min(from.z, to.z)};
        double[] high = {Math.max(from.x, to.x), Math.max(from.y, to.y), Math.max(from.z, to.z)};
        for (int i = 0; i < 3; i++) {
            // Thin across, as long as asked along
            if (high[i] - low[i] < 1e-6) {
                low[i] -= half;
                high[i] += half;
            }
        }
        for (Direction face : Direction.values()) {
            int axis = face.getAxis().ordinal(), u = (axis + 1) % 3, v = (axis + 2) % 3;
            double at = face.getAxisDirection() == Direction.AxisDirection.POSITIVE ? high[axis] : low[axis];
            for (int corner = 0; corner < 4; corner++) {
                double[] point = new double[3];
                point[axis] = at;
                point[u] = corner == 1 || corner == 2 ? high[u] : low[u];
                point[v] = corner >= 2 ? high[v] : low[v];
                buffer.addVertex(pose, (float) point[0], (float) point[1], (float) point[2]).setColor(colour);
            }
        }
    }
}
