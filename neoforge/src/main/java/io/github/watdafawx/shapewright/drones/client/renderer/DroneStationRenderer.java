package io.github.watdafawx.shapewright.drones.client.renderer;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import io.github.watdafawx.shapewright.drones.ae2.StationStatus;
import io.github.watdafawx.shapewright.drones.client.StationStatusText;
import io.github.watdafawx.shapewright.drones.block.DroneStationBlock;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity;
import io.github.watdafawx.shapewright.drones.block.entity.DroneStationBlockEntity.ClientDrone;
import io.github.watdafawx.shapewright.drones.construction.Hologram;
import io.github.watdafawx.shapewright.drones.config.ClientConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Renders a station's drones as camera-facing billboards, each carrying a spinning mini block, plus the preview
 * hologram and the floating status text.
 *
 * Drones are not entities: the server sends one launch packet per drone and the flight path is
 * computed here from game time. (Back-ported from the 26.1 render-state/submit pipeline to 1.21.1's
 * immediate-mode renderer: the per-frame state is gathered first, then drawn.)
 */
public class DroneStationRenderer implements BlockEntityRenderer<DroneStationBlockEntity> {

    private static final ResourceLocation CONSTRUCTION_TEXTURE =
        ResourceLocation.fromNamespaceAndPath("shapewright", "textures/entities/construction_drone.png");
    private static final ResourceLocation DESTRUCTION_TEXTURE =
        ResourceLocation.fromNamespaceAndPath("shapewright", "textures/entities/destruction_drone.png");

    private static final ResourceLocation STATION_LIGHTS =
        ResourceLocation.fromNamespaceAndPath("shapewright", "textures/entities/station_lights.png");

    // --- Look & feel ---
    private static final float DRONE_HALF_SIZE = 0.3f;     // billboard is 0.6 blocks wide
    private static final float CARGO_SCALE = 0.4f;         // mini block edge length
    private static final float CARGO_GAP = 0.05f;          // gap between drone bottom and cargo top
    private static final float CARGO_SPIN_DEG_PER_TICK = 6f;
    private static final double LAUNCH_HEIGHT = 0.75;      // where drones appear inside the station
    private static final double HOVER_HEIGHT = 1.2;        // drone height above the target block at arrival
    private static final double MAX_ARC = 4.0;             // peak extra height mid-flight
    private static final double BOB_AMPLITUDE = 0.04;

    // --- Preview wireframe ---
    private static final int WIREFRAME_COLOR = 0xFF40E0FF;   // light cyan, ARGB
    private static final int BOUNDS_COLOR = 0x8040E0FF;      // same hue, half transparent
    private static final float BOUNDS_INFLATE = 0.02f;       // keep the box off the outline edges
    /** Lines drawn per frame without GPU buffers: re-sent every frame, so kept to what the original allowed. */
    private static final int IMMEDIATE_MAX_LINES = 250_000;

    // --- Floating status text ---
    private static final double STATUS_CENTER_Y = 1.6;        // height of the text block's centre above the station base
    private static final double STATUS_FORWARD = 0.55;        // distance out in front of the station's centre
    private static final float STATUS_TEXT_SCALE = 0.016f;
    private static final float STATUS_LINE_HEIGHT = 10f;      // in font pixels
    private static final int STATUS_BACKGROUND = 0x40000000;
    private static final int PROGRESS_BAR_LENGTH = 30;
    private static final long COMPLETE_DISPLAY_TICKS = 100;   // "BUILD COMPLETE" shows for 5 seconds
    private static final int FULL_BRIGHT = 0xF000F0;

    private static final int COLOR_WHITE = 0xFFFFFFFF;
    private static final int COLOR_GRAY = 0xFFAAAAAA;
    private static final int COLOR_DARK_GRAY = 0xFF555555;
    private static final int COLOR_CYAN = 0xFF40E0FF;
    private static final int COLOR_GOLD = 0xFFFFAA00;
    private static final int COLOR_RED = 0xFFFF5555;
    private static final int COLOR_GREEN = 0xFF55FF55;
    private static final int COLOR_PURPLE = 0xFFFF55FF;

    private final Font font;
    /** Reused every frame (rendering is single-threaded). */
    private final State state = new State();
    static final org.joml.Matrix4f clip = new org.joml.Matrix4f();
    static final org.joml.FrustumIntersection frustum = new org.joml.FrustumIntersection();
    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap lights = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    private final List<Billboard> pool = new ArrayList<>();

    public DroneStationRenderer(BlockEntityRendererProvider.Context context) {
        this.font = context.getFont();
    }

    // ------------------------------------------------------------------ per-frame state

    static class State {
        final List<Billboard> construction = new ArrayList<>();
        final List<Billboard> destruction = new ArrayList<>();
        final List<Cargo> cargo = new ArrayList<>();
        /** Floating status text, top to bottom. Empty when out of range. */
        final List<FormattedCharSequence> statusLines = new ArrayList<>();
        final IntArrayList statusWidths = new IntArrayList();
        Direction facing = Direction.NORTH;

        boolean isEmpty() {
            return construction.isEmpty() && destruction.isEmpty() && statusLines.isEmpty();
        }
    }

    /** Drone position relative to the station block, plus packed light. */
    static final class Billboard {
        float x, y, z;
        int light;
    }

    record Cargo(boolean simple, float x, float y, float z, float spinDeg, int light, BlockState block) {}

    private void extractRenderState(DroneStationBlockEntity station, State state, float partialTicks, Vec3 cameraPosition,
                                    Vector3f look) {
        state.construction.clear();
        state.destruction.clear();
        state.cargo.clear();
        state.statusLines.clear();
        state.statusWidths.clear();

        extractStatus(station, state, cameraPosition);

        extractFlights(station.getLevel(), station.getBlockPos(), station.getClientDrones(), partialTicks,
            cameraPosition, look, null);
    }

    void drawArrayFlights(Level level, Vec3 port, List<ClientDrone> flights, float partialTicks,
                          PoseStack poses, MultiBufferSource buffers) {
        var camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        BlockPos origin = BlockPos.containing(port);
        state.construction.clear();
        state.destruction.clear();
        state.cargo.clear();
        extractFlights(level, origin, flights, partialTicks, camera.getPosition(), camera.getLookVector(),
            port.subtract(Vec3.atLowerCornerOf(origin)));
        Vec3 offset = Vec3.atLowerCornerOf(origin).subtract(camera.getPosition());
        poses.pushPose();
        poses.translate(offset.x, offset.y, offset.z);
        drawFlights(poses, buffers, level.getGameTime(), 0.42f);
        poses.popPose();
    }

    private void extractFlights(Level level, BlockPos origin, List<ClientDrone> drones, float partialTicks,
                                Vec3 cameraPosition, Vector3f look, @Nullable Vec3 port) {
        if (level == null || drones.isEmpty()) return;
        boolean showDrones = ClientConfig.showDrones();

        long gameTime = level.getGameTime();
        double now = gameTime + partialTicks;
        BlockPos.MutableBlockPos lightPos = new BlockPos.MutableBlockPos();
        // Culled here, per drone: the block entity renderer itself only knows about the station
        double droneRange = ClientConfig.droneRange(), cargoRange = ClientConfig.cargoRange();
        double droneRangeSq = droneRange * droneRange, cargoRangeSq = cargoRange * cargoRange;
        double camX = cameraPosition.x - origin.getX(), camY = cameraPosition.y - origin.getY(), camZ = cameraPosition.z - origin.getZ();

        lights.clear();
        int fps = Minecraft.getInstance().getFps();
        int divisor = fps > 0 && fps < 30 ? 4 : fps >= 30 && fps < 45 ? 2 : 1;
        int cargoLimit = ClientConfig.maxVisibleCargo() / divisor;
        int budget = ClientConfig.maxVisibleDrones() / divisor;
        int visible = 0;
        float spin = (float) ((now * CARGO_SPIN_DEG_PER_TICK) % 360.0);
        drones.removeIf(drone -> gameTime > drone.endTick());
        if (!showDrones) return;
        for (ClientDrone drone : drones) {
            if (visible >= budget) break;
            double t = Math.max(0.0, (now - drone.startTick()) / drone.travelTicks());
            boolean outbound = t < 1.0;
            double p = outbound ? t : Math.max(0.0, 2.0 - t);
            double e = p * p * (3.0 - 2.0 * p); // smoothstep: accelerate out, decelerate in

            double sx = port == null ? 0.5 : port.x;
            double sy = port == null ? LAUNCH_HEIGHT : port.y;
            double sz = port == null ? 0.5 : port.z;
            double ex = drone.target().getX() - origin.getX() + 0.5;
            double ey = drone.target().getY() - origin.getY() + HOVER_HEIGHT;
            double ez = drone.target().getZ() - origin.getZ() + 0.5;
            double dx = ex - sx, dy = ey - sy, dz = ez - sz;
            double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

            double arc = Math.sin(Math.PI * e) * Math.min(port == null ? MAX_ARC : 1.5, dist * 0.2);
            double bob = Math.sin(now * 0.25 + (drone.target().hashCode() & 63)) * BOB_AMPLITUDE;

            float x = (float) (sx + dx * e);
            float y = (float) (sy + dy * e + arc + bob);
            float z = (float) (sz + dz * e);

            double vx = x - camX, vy = y - camY, vz = z - camZ;
            double distSq = vx * vx + vy * vy + vz * vz;
            if (distSq > droneRangeSq) continue;
            if (vx * look.x + vy * look.y + vz * look.z < -1.0) continue; // behind the camera

            if (!frustum.testSphere((float) vx, (float) vy, (float) vz, 1f)) continue;
            lightPos.set(origin.getX() + Math.floor(x), origin.getY() + Math.floor(y), origin.getZ() + Math.floor(z));
            long cell = lightPos.asLong();
            int light = lights.getOrDefault(cell, -1);
            if (light == -1) {
                light = LevelRenderer.getLightColor(level, lightPos);
                lights.put(cell, light);
            }

            if (pool.size() == visible) pool.add(new Billboard());
            Billboard billboard = pool.get(visible++);
            billboard.x = x;
            billboard.y = y;
            billboard.z = z;
            billboard.light = light;
            (drone.destruction() ? state.destruction : state.construction).add(billboard);

            // Construction drones carry their block out; destruction drones bring the removed block back.
            boolean carrying = drone.destruction() != outbound;
            if (carrying && state.cargo.size() < cargoLimit && distSq <= cargoRangeSq && !drone.cargo().isAir() && drone.cargo().getRenderShape() != RenderShape.INVISIBLE) {
                float cargoCenterY = y - (DRONE_HALF_SIZE + CARGO_GAP + CARGO_SCALE * 0.5f) * (port == null ? 1f : 0.42f);
                state.cargo.add(new Cargo(distSq > 16 * 16, x, cargoCenterY, z, spin, light, drone.cargo()));
            }
        }
    }

    // ------------------------------------------------------------------ status text

    private void extractStatus(DroneStationBlockEntity station, State state, Vec3 cameraPosition) {
        if (!ClientConfig.showStatusText()) return;
        BlockPos pos = station.getBlockPos();
        double range = ClientConfig.statusTextRange(); // only drawn within this many blocks
        if (cameraPosition.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > range * range) return;
        BlockState blockState = station.getBlockState();
        if (!blockState.hasProperty(DroneStationBlock.FACING)) return;
        state.facing = blockState.getValue(DroneStationBlock.FACING);

        Level level = station.getLevel();
        String name = displayName(station.getBlueprintName());
        // Doesn't parse the schematic: an idle station nearby shouldn't keep it in memory just for this label.
        boolean hasBlueprint = !name.isEmpty() && station.hasBlueprint();
        List<Component> lines = new ArrayList<>(4);

        if (station.isBuilding && station.getBuildPhase() == DroneStationBlockEntity.BuildPhase.SURVEY) {
            lines.add(Component.literal("SURVEYING").withColor(COLOR_CYAN));
            if (!name.isEmpty()) lines.add(Component.literal(name).withColor(COLOR_WHITE));
            lines.add(progressBar(station.getSurveyPercent(), 100));
            lines.add(Component.literal("Checking what's already there...").withColor(COLOR_GRAY));
        } else if (station.isBuilding) {
            int total = station.getBuildTotal();
            int launched = Math.min(station.getBuildLaunched(), total);
            BlockState next = station.getClientNextBlock();
            boolean finishing = total > 0 && launched >= total;

            StationStatus status = station.getStatus();
            Component problem = status == StationStatus.OK ? null
                : StationStatusText.detail(status, station.getStatusKey(), station.getStatusAmount());

            if (status != StationStatus.OK) lines.add(Component.literal(StationStatusText.headline(status)).withColor(StationStatusText.color(status)));
            else if (finishing) lines.add(Component.literal("FINISHING UP").withColor(COLOR_CYAN));
            else if (station.getBuildPhase() == DroneStationBlockEntity.BuildPhase.SWEEP) lines.add(Component.literal("CHECKING FOR FLUIDS").withColor(COLOR_CYAN));
            else if (station.getBuildPhase() == DroneStationBlockEntity.BuildPhase.EDGE_CUT
                || station.getBuildPhase() == DroneStationBlockEntity.BuildPhase.EDGE_FILL) lines.add(Component.literal("SHAPING EDGES").withColor(COLOR_GREEN));
            else if (next != null && station.isClientNextDestruction()) lines.add(Component.literal("CLEARING AREA").withColor(COLOR_RED));
            else if (station.isCreativeBuild()) lines.add(Component.literal("BUILDING (OP OVERRIDE)").withColor(COLOR_PURPLE));
            else lines.add(Component.literal("BUILDING").withColor(COLOR_GOLD));

            if (!name.isEmpty()) lines.add(Component.literal(name).withColor(COLOR_CYAN));
            lines.add(progressBar(launched, total));
            if (!finishing) {
                long eta = station.getClientEtaTicks();
                lines.add(Component.literal("Time left: ").withColor(COLOR_GRAY).append(eta < 0
                    ? Component.literal("estimating...").withColor(COLOR_DARK_GRAY)
                    : Component.literal("~" + StationStatusText.duration(eta)).withColor(COLOR_WHITE)));
            }

            if (problem != null) {
                lines.add(problem.copy().withColor(COLOR_WHITE));
            } else if (finishing) {
                lines.add(Component.literal("Waiting for drones to land...").withColor(COLOR_GRAY));
            } else if (next != null) {
                lines.add(Component.literal(station.isClientNextDestruction() ? "Next: remove " : "Next: ").withColor(COLOR_GRAY)
                    .append(next.getBlock().getName().copy().withColor(COLOR_WHITE)));
            }
        } else if (station.isPaused()) {
            int total = station.getBuildTotal();
            lines.add(Component.literal("PAUSED").withColor(COLOR_GOLD));
            if (!name.isEmpty()) lines.add(Component.literal(name).withColor(COLOR_CYAN));
            lines.add(progressBar(Math.min(station.getBuildLaunched(), total), total));
            String reason = station.getPauseReason();
            if (!reason.isEmpty()) {
                lines.add(Component.literal(Character.toUpperCase(reason.charAt(0)) + reason.substring(1)).withColor(COLOR_WHITE));
            }
            lines.add(Component.literal("Open the station and press Resume Build").withColor(COLOR_GRAY));
        } else if (station.clientBuildFinishedWithin(COMPLETE_DISPLAY_TICKS)) {
            lines.add(Component.literal("BUILD COMPLETE").withColor(COLOR_GREEN));
            if (!name.isEmpty()) lines.add(Component.literal(name).withColor(COLOR_CYAN));
        } else if (station.isPreviewing && hasBlueprint) {
            lines.add(Component.literal("PREVIEWING").withColor(COLOR_CYAN));
            lines.add(Component.literal(name).withColor(COLOR_WHITE));
            lines.add(Component.literal("Move & rotate with the Architect's Wand").withColor(COLOR_GRAY));
            Hologram.Wireframe wireframe = station.getWireframe();
            if (wireframe != null && wireframe.detail() != Hologram.Detail.FULL) {
                lines.add(Component.literal(wireframe.detail() == Hologram.Detail.BLOCKS
                    ? "Large build: simplified outline" : "Large build: outline shows the lowest layers").withColor(COLOR_DARK_GRAY));
            }
        } else if (hasBlueprint) {
            lines.add(Component.literal("READY").withColor(COLOR_GREEN));
            lines.add(Component.literal(name).withColor(COLOR_CYAN));
        } else {
            lines.add(Component.literal("IDLE").withColor(COLOR_GRAY));
            lines.add(Component.literal("No schematic loaded").withColor(COLOR_DARK_GRAY));
        }

        // Not building, but the station can't work: say why (no cable, no power, no channel).
        if (!station.isBuilding && station.getStatus().isNetworkProblem()) {
            lines.add(Component.literal(StationStatusText.headline(station.getStatus())).withColor(StationStatusText.color(station.getStatus())));
        }

        for (Component line : lines) {
            FormattedCharSequence seq = line.getVisualOrderText();
            state.statusLines.add(seq);
            state.statusWidths.add(this.font.width(seq));
        }
    }

    /** e.g. [||||||||||||||||||............] 62%  (drawn with '|' so it works with any font) */
    private static Component progressBar(int done, int total) {
        int filled = total <= 0 ? 0 : (int) ((long) PROGRESS_BAR_LENGTH * done / total);
        int percent = total <= 0 ? 0 : (int) (100L * done / total);
        MutableComponent bar = Component.literal("[").withColor(COLOR_GRAY);
        bar.append(Component.literal("|".repeat(filled)).withColor(COLOR_CYAN));
        bar.append(Component.literal("|".repeat(PROGRESS_BAR_LENGTH - filled)).withColor(COLOR_DARK_GRAY));
        bar.append(Component.literal("] ").withColor(COLOR_GRAY));
        bar.append(Component.literal(percent + "%").withColor(COLOR_WHITE));
        return bar;
    }

    private static String displayName(String fileName) {
        return io.github.watdafawx.shapewright.drones.schematic.SchematicFormat.stripExtension(fileName);
    }

    /** Text floats above the station's open front, facing out like a sign. */
    private void drawStatus(State state, PoseStack poseStack, MultiBufferSource buffers) {
        poseStack.pushPose();
        poseStack.translate(0.5, STATUS_CENTER_Y, 0.5);
        poseStack.mulPose(Axis.YP.rotationDegrees(-state.facing.toYRot()));
        poseStack.translate(0.0, 0.0, STATUS_FORWARD);
        poseStack.scale(STATUS_TEXT_SCALE, -STATUS_TEXT_SCALE, STATUS_TEXT_SCALE);

        int count = state.statusLines.size();
        float top = -(count * STATUS_LINE_HEIGHT) / 2f;
        for (int i = 0; i < count; i++) {
            this.font.drawInBatch(state.statusLines.get(i), -state.statusWidths.getInt(i) / 2f, top + i * STATUS_LINE_HEIGHT,
                COLOR_WHITE, false, poseStack.last().pose(), buffers, Font.DisplayMode.NORMAL, STATUS_BACKGROUND, FULL_BRIGHT);
        }
        poseStack.popPose();
    }

    // ------------------------------------------------------------------ render

    @Override
    public void render(DroneStationBlockEntity station, float partialTicks, PoseStack poseStack, MultiBufferSource buffers,
                       int packedLight, int packedOverlay) {
        Minecraft minecraft = Minecraft.getInstance();
        var camera = minecraft.gameRenderer.getMainCamera();
        State state = this.state;
        extractRenderState(station, state, partialTicks, camera.getPosition(), camera.getLookVector());
        if (state.isEmpty() && !station.isBuilding) return;
        long tick = station.getLevel().getGameTime();
        if (station.isBuilding && camera.getPosition().closerThan(Vec3.atCenterOf(station.getBlockPos()), 64)) {
            poseStack.pushPose();
            poseStack.translate(0.5, 0, 0.5);
            var facing = station.getBlockState().getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING);
            poseStack.mulPose(Axis.YP.rotationDegrees(180 - facing.toYRot()));
            VertexConsumer lights = buffers.getBuffer(RenderType.entityCutoutNoCull(STATION_LIGHTS));
            // First half of the strip is the front chase, second half the recessed core.
            lightPanel(lights, poseStack.last(), -0.501f, (int) (tick / 3 % 3));
            lightPanel(lights, poseStack.last(), -0.3135f, 4 + (int) (tick / 5 % 4));
            poseStack.popPose();
        }

        if (!state.statusLines.isEmpty()) drawStatus(state, poseStack, buffers);

        drawFlights(poseStack, buffers, tick, 1f);
    }

    private void drawFlights(PoseStack poseStack, MultiBufferSource buffers, long tick, float size) {
        if (state.construction.isEmpty() && state.destruction.isEmpty()) return;
        Minecraft minecraft = Minecraft.getInstance();
        var camera = minecraft.gameRenderer.getMainCamera();
        float frame = (tick / 2 % 4) * 0.25f;
        // Camera-aligned axes: every billboard faces the viewer.
        Quaternionf orientation = camera.rotation();
        Vector3f right = orientation.transform(new Vector3f(DRONE_HALF_SIZE * size, 0f, 0f));
        Vector3f up = orientation.transform(new Vector3f(0f, DRONE_HALF_SIZE * size, 0f));

        drawBillboards(poseStack, buffers.getBuffer(RenderType.entityCutout(CONSTRUCTION_TEXTURE)), state.construction, right, up, frame);
        drawBillboards(poseStack, buffers.getBuffer(RenderType.entityCutout(DESTRUCTION_TEXTURE)), state.destruction, right, up, frame);

        var blockRenderer = minecraft.getBlockRenderer();
        for (Cargo cargo : state.cargo) {
            if (cargo.simple()) continue;
            poseStack.pushPose();
            poseStack.translate(cargo.x(), cargo.y(), cargo.z());
            poseStack.mulPose(Axis.YP.rotationDegrees(cargo.spinDeg()));
            poseStack.scale(CARGO_SCALE * size, CARGO_SCALE * size, CARGO_SCALE * size);
            poseStack.translate(-0.5f, -0.5f, -0.5f);
            try {
                blockRenderer.renderSingleBlock(cargo.block(), poseStack, buffers, cargo.light(), OverlayTexture.NO_OVERLAY);
            } catch (RuntimeException ignored) {
                // a modded block whose model can't be drawn outside the world: the drone just flies without it
            }
            poseStack.popPose();
        }
        // Distant cargo shares one atlas batch.
        VertexConsumer atlas = null;
        for (Cargo cargo : state.cargo) {
            if (!cargo.simple()) continue;
            if (atlas == null) atlas = buffers.getBuffer(RenderType.entityCutout(net.minecraft.world.inventory.InventoryMenu.BLOCK_ATLAS));
            var sprite = blockRenderer.getBlockModel(cargo.block()).getParticleIcon();
            float scale = CARGO_SCALE * 0.5f / DRONE_HALF_SIZE;
            for (int i = 0; i < 4; i++) {
                float r = i < 2 ? scale : -scale;
                float u = i == 1 || i == 2 ? scale : -scale;
                vertex(atlas, poseStack.last(), cargo.x() + r * right.x + u * up.x,
                    cargo.y() + r * right.y + u * up.y, cargo.z() + r * right.z + u * up.z,
                    r > 0 ? sprite.getU1() : sprite.getU0(), u > 0 ? sprite.getV0() : sprite.getV1(), cargo.light());
            }
        }
    }

    /** The whole outline, plus a dimmer bounding box around the build. Called by {@link HologramRenderer}. */
    static void drawWireframe(PoseStack poseStack, MultiBufferSource buffers, Hologram.Wireframe wireframe) {
        PoseStack.Pose pose = poseStack.last();
        // Normally from GPU buffers uploaded once (HologramMesh); line by line only if that's off or failed.
        if (!ClientConfig.hologramGpuBuffers() || !HologramMesh.draw(wireframe, poseStack, WireLines.WIREFRAME, WIREFRAME_COLOR)) {
            VertexConsumer lines = buffers.getBuffer(WireLines.WIREFRAME);
            final float[] edges = wireframe.edges();
            int limit = Math.min(edges.length, IMMEDIATE_MAX_LINES * 6);
            for (int i = 0; i < limit; i += 6) {
                line(lines, pose, edges[i], edges[i + 1], edges[i + 2], edges[i + 3], edges[i + 4], edges[i + 5], WIREFRAME_COLOR);
            }
        }
        VertexConsumer buffer;

        final float x0 = wireframe.min().getX() - BOUNDS_INFLATE, y0 = wireframe.min().getY() - BOUNDS_INFLATE, z0 = wireframe.min().getZ() - BOUNDS_INFLATE;
        final float x1 = wireframe.max().getX() + 1 + BOUNDS_INFLATE, y1 = wireframe.max().getY() + 1 + BOUNDS_INFLATE, z1 = wireframe.max().getZ() + 1 + BOUNDS_INFLATE;
        buffer = buffers.getBuffer(WireLines.BOUNDS);
        // bottom rectangle
        line(buffer, pose, x0, y0, z0, x1, y0, z0, BOUNDS_COLOR);
        line(buffer, pose, x1, y0, z0, x1, y0, z1, BOUNDS_COLOR);
        line(buffer, pose, x1, y0, z1, x0, y0, z1, BOUNDS_COLOR);
        line(buffer, pose, x0, y0, z1, x0, y0, z0, BOUNDS_COLOR);
        // top rectangle
        line(buffer, pose, x0, y1, z0, x1, y1, z0, BOUNDS_COLOR);
        line(buffer, pose, x1, y1, z0, x1, y1, z1, BOUNDS_COLOR);
        line(buffer, pose, x1, y1, z1, x0, y1, z1, BOUNDS_COLOR);
        line(buffer, pose, x0, y1, z1, x0, y1, z0, BOUNDS_COLOR);
        // verticals
        line(buffer, pose, x0, y0, z0, x0, y1, z0, BOUNDS_COLOR);
        line(buffer, pose, x1, y0, z0, x1, y1, z0, BOUNDS_COLOR);
        line(buffer, pose, x1, y0, z1, x1, y1, z1, BOUNDS_COLOR);
        line(buffer, pose, x0, y0, z1, x0, y1, z1, BOUNDS_COLOR);
    }

    /** Vanilla's line render type with fixed widths: 2.5 px for the outline, 1.5 px for the bounding box (as in the original). */
    static final class WireLines extends RenderType {
        static final RenderType WIREFRAME = create("shapewright_wireframe", 2.5);
        static final RenderType BOUNDS = create("shapewright_bounds", 1.5);

        private WireLines() {
            super("", com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION, com.mojang.blaze3d.vertex.VertexFormat.Mode.LINES, 0, false, false, () -> {}, () -> {});
        }

        private static RenderType create(String name, double width) {
            return RenderType.create(name, com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR_NORMAL, com.mojang.blaze3d.vertex.VertexFormat.Mode.LINES, 1536, false, false,
                RenderType.CompositeState.builder()
                    .setShaderState(RENDERTYPE_LINES_SHADER)
                    .setLineState(new LineStateShard(java.util.OptionalDouble.of(width)))
                    .setLayeringState(VIEW_OFFSET_Z_LAYERING)
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setOutputState(ITEM_ENTITY_TARGET)
                    .setWriteMaskState(COLOR_DEPTH_WRITE)
                    .setCullState(NO_CULL)
                    .createCompositeState(false));
        }
    }

    private static void line(VertexConsumer buffer, PoseStack.Pose pose, float x1, float y1, float z1, float x2, float y2, float z2, int color) {
        float nx = x2 - x1, ny = y2 - y1, nz = z2 - z1;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len > 0f) { nx /= len; ny /= len; nz /= len; }
        buffer.addVertex(pose, x1, y1, z1).setColor(color).setNormal(pose, nx, ny, nz);
        buffer.addVertex(pose, x2, y2, z2).setColor(color).setNormal(pose, nx, ny, nz);
    }

    private static void lightPanel(VertexConsumer buffer, PoseStack.Pose pose, float z, int frame) {
        int light = net.minecraft.client.renderer.LightTexture.FULL_BRIGHT;
        float top = frame / 8f, bottom = (frame + 1) / 8f;
        vertex(buffer, pose, 0.5f, 0, z, 0, bottom, light);
        vertex(buffer, pose, -0.5f, 0, z, 1, bottom, light);
        vertex(buffer, pose, -0.5f, 1, z, 1, top, light);
        vertex(buffer, pose, 0.5f, 1, z, 0, top, light);
    }

    private static void drawBillboards(PoseStack poseStack, VertexConsumer buffer, List<Billboard> billboards, Vector3f right, Vector3f up, float frame) {
        if (billboards.isEmpty()) return;
        PoseStack.Pose pose = poseStack.last();
        final float rx = right.x, ry = right.y, rz = right.z;
        final float ux = up.x, uy = up.y, uz = up.z;
        for (Billboard b : billboards) {
            vertex(buffer, pose, b.x + rx - ux, b.y + ry - uy, b.z + rz - uz, 1f, frame + 0.25f, b.light);
            vertex(buffer, pose, b.x + rx + ux, b.y + ry + uy, b.z + rz + uz, 1f, frame, b.light);
            vertex(buffer, pose, b.x - rx + ux, b.y - ry + uy, b.z - rz + uz, 0f, frame, b.light);
            vertex(buffer, pose, b.x - rx - ux, b.y - ry - uy, b.z - rz - uz, 0f, frame + 0.25f, b.light);
        }
    }

    private static void vertex(VertexConsumer buffer, PoseStack.Pose pose, float x, float y, float z, float u, float v, int light) {
        buffer.addVertex(pose, x, y, z)
            .setColor(-1)
            .setUv(u, v)
            .setOverlay(OverlayTexture.NO_OVERLAY)
            .setLight(light)
            .setNormal(pose, 0f, 1f, 0f);
    }

    // ------------------------------------------------------------------ culling

    @Override
    public boolean shouldRenderOffScreen(DroneStationBlockEntity station) {
        return true;
    }

    @Override
    public int getViewDistance() {
        // Big builds put drones far from the station: each one is culled by its own distance instead (droneRange)
        return 1024;
    }

    @Override
    public AABB getRenderBoundingBox(DroneStationBlockEntity station) {
        // Drones fly far outside the block, so don't let frustum culling of the station hide them.
        if (!station.getClientDrones().isEmpty()) return AABB.INFINITE;
        // The hologram isn't drawn here (see HologramRenderer), so only the block and its status text matter.
        return stationBox(station);
    }

    /** The station block plus the floating status text above/in front of it. */
    private static AABB stationBox(DroneStationBlockEntity station) {
        return new AABB(station.getBlockPos()).inflate(1.0, 0.0, 1.0).expandTowards(0.0, 1.5, 0.0);
    }
}
