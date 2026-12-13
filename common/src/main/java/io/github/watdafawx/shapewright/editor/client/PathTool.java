package io.github.watdafawx.shapewright.editor.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.LevelView;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.Mix;
import io.github.watdafawx.shapewright.editor.path.PathPlan;
import io.github.watdafawx.shapewright.editor.path.PathSettings;
import io.github.watdafawx.shapewright.render.EditorGhost;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The points of the path being laid, and what it would build. */
final class PathTool {

    /** A clicked block and which side of it: a road lies on the block, a tube against that side. */
    record Point(BlockPos block, Direction side) {}

    /** Blocks shown see-through at most, and removals marked. */
    private static final int GHOSTED = 60_000, MARKED = 4_000;

    private record Key(List<BlockPos> points, PathSettings settings, Mix mix, Mask mask, int edits, ClientLevel level) {}

    static final List<Point> points = new ArrayList<>();
    static int selected = -1;

    private static @Nullable ClientLevel laidIn;
    private static @Nullable Key key;
    private static long builtAt;
    private static @Nullable EditorGhost ghost;
    private static BlockPos ghostAt = BlockPos.ZERO;
    private static final LongArrayList removals = new LongArrayList();
    static long added, removed;
    /** The path asks for more than an edit may change. */
    static boolean tooBig;

    private PathTool() {}

    /** Points of another world or dimension mean nothing here. */
    static void follow(ClientLevel level) {
        if (level == laidIn) return;
        laidIn = level;
        clear();
    }

    static void add(BlockPos block, Direction side) {
        if (points.size() >= PathPlan.MAX_POINTS) return;
        // After the point in hand, so a point can be put into the middle of a path
        int at = selected >= 0 ? selected + 1 : points.size();
        points.add(at, new Point(block.immutable(), side));
        selected = at;
    }

    static void moveSelected(BlockPos block, Direction side) {
        if (selected >= 0) points.set(selected, new Point(block.immutable(), side));
    }

    static void nudge(int x, int y, int z) {
        if (selected < 0) return;
        Point point = points.get(selected);
        points.set(selected, new Point(point.block().offset(x, y, z), point.side()));
    }

    static void removeSelected() {
        if (points.isEmpty()) return;
        int gone = selected >= 0 ? selected : points.size() - 1;
        points.remove(gone);
        selected = Math.min(gone, points.size() - 1);
    }

    static void clear() {
        points.clear();
        selected = -1;
        drop();
    }

    /** Lets go of what the preview built. */
    static void drop() {
        if (ghost != null) ghost.close();
        ghost = null;
        key = null;
        removals.clear();
        added = removed = 0;
        tooBig = false;
    }

    /** The blocks the path runs through, as the settings read the clicks. */
    static List<BlockPos> through(PathSettings.Mode mode) {
        return points.stream().map(p -> mode == PathSettings.Mode.TUBE ? p.block().relative(p.side()) : p.block()).toList();
    }

    /** The point under a place on a screen this size, or -1. */
    static int pointAt(double mouseX, double mouseY, int width, int height) {
        PathSettings settings = EditorSession.pathSettings();
        List<BlockPos> through = through(settings.mode());
        int found = -1;
        double best = 8;
        for (int i = 0; i < through.size(); i++) {
            double[] at = EditorSession.project(marker(through.get(i), settings));
            if (at == null) continue;
            double far = Math.hypot(mouseX - (at[0] + 1) / 2 * width, mouseY - (1 - at[1]) / 2 * height);
            if (far < best) {
                best = far;
                found = i;
            }
        }
        return found;
    }

    /** Where a point's marker sits: on top of a road's block, in the middle of a tube's. */
    private static Vec3 marker(BlockPos at, PathSettings settings) {
        double up = settings.mode() == PathSettings.Mode.ROAD ? 1.25 : 0.5 + settings.offset();
        return new Vec3(at.getX() + 0.5, at.getY() + up, at.getZ() + 0.5);
    }

    /** Works the preview out again when anything it goes by has changed. */
    private static void update(ClientLevel level) {
        PathSettings settings = EditorSession.pathSettings();
        Key now = new Key(through(settings.mode()), settings, EditorSession.mix(), EditorSession.mask(),
                EditorSession.finishedEdits(), level);
        // Dragging a point changes it every frame; a long path takes a while to plan
        if (now.equals(key) || System.currentTimeMillis() - builtAt < 80) return;
        drop();
        key = now;
        if (now.points().size() < 2) return;
        PathPlan.Plan plan = PathPlan.plan(now.points(), settings, now.mix(), now.mask(),
                LevelView.of(level, settings.naturalOnly()), level.getMinBuildHeight(), level.getMaxBuildHeight() - 1,
                ServerConfig.INSTANCE.editorMaxBlocks);
        builtAt = System.currentTimeMillis();
        if (plan == null) {
            tooBig = true;
            return;
        }
        Map<BlockPos, BlockState> blocks = new HashMap<>();
        for (Long2IntMap.Entry entry : plan.blocks().long2IntEntrySet()) {
            BlockState state = Block.stateById(entry.getIntValue());
            if (state.isAir()) {
                removed++;
                if (removals.size() < MARKED) removals.add(entry.getLongKey());
            } else {
                added++;
                if (blocks.size() < GHOSTED) blocks.put(BlockPos.of(entry.getLongKey()), state);
            }
        }
        if (!blocks.isEmpty()) {
            ghostAt = now.points().getFirst();
            ghost = EditorGhost.build(level, ghostAt, blocks);
        }
    }

    static void render(PoseStack poseStack, double camX, double camY, double camZ) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        follow(level);
        if (points.isEmpty()) return;
        update(level);
        if (ghost != null) ghost.draw(poseStack, ghostAt, camX, camY, camZ, 0.8f);

        PathSettings settings = EditorSession.pathSettings();
        List<BlockPos> through = through(settings.mode());
        Matrix4f pose = poseStack.last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        if (!removals.isEmpty()) {
            BufferBuilder cuts = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
            for (long at : removals) {
                double x = BlockPos.getX(at) - camX, y = BlockPos.getY(at) - camY, z = BlockPos.getZ(at) - camZ;
                cube(cuts, pose, x + 0.1, y + 0.1, z + 0.1, x + 0.9, y + 0.9, z + 0.9, 0x50FF9933);
            }
            BufferUploader.drawWithShader(cuts.buildOrThrow());
        }

        // Over everything: the line and the points must not be lost in a hill
        RenderSystem.disableDepthTest();
        if (through.size() > 1) {
            double up = settings.mode() == PathSettings.Mode.ROAD ? 0.55 : settings.offset();
            List<double[]> curve = PathPlan.curve(through, 0.5,
                    settings.mode() == PathSettings.Mode.TUBE ? settings.sag() : 0);
            BufferBuilder line = Tesselator.getInstance().begin(VertexFormat.Mode.DEBUG_LINES, DefaultVertexFormat.POSITION_COLOR);
            for (int i = 1; i < curve.size(); i++) {
                for (int end = i - 1; end <= i; end++) {
                    double[] at = curve.get(end);
                    line.addVertex(pose, (float) (at[0] - camX), (float) (at[1] + up - camY), (float) (at[2] - camZ))
                            .setColor(0xFFFFFFFF);
                }
            }
            BufferUploader.drawWithShader(line.buildOrThrow());
        }
        BufferBuilder marks = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        Vec3 camera = new Vec3(camX, camY, camZ);
        for (int i = 0; i < through.size(); i++) {
            Vec3 at = marker(through.get(i), settings).subtract(camera);
            double half = Math.max(0.15, at.length() * 0.006);
            cube(marks, pose, at.x - half, at.y - half, at.z - half, at.x + half, at.y + half, at.z + half,
                    i == selected ? 0xFFFFFF55 : 0xE055C8FF);
        }
        BufferUploader.drawWithShader(marks.buildOrThrow());

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    private static void cube(BufferBuilder buffer, Matrix4f pose, double x0, double y0, double z0, double x1, double y1,
                             double z1, int colour) {
        double[] low = {x0, y0, z0}, high = {x1, y1, z1};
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
