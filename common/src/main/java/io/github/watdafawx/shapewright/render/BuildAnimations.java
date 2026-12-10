package io.github.watdafawx.shapewright.render;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.network.BuildAnimationS2CPacket;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Blocks the server announced it is about to place, drawn growing into their spot. */
public final class BuildAnimations {

    private static final int MAX_ACTIVE = 3000;
    /** How long a finished block is held if the real one has not arrived yet. */
    private static final long LINGER_NANOS = 1_000_000_000L;

    private record Growing(BlockState state, long start, long duration) {}

    private static final Map<BlockPos, Growing> active = new LinkedHashMap<>();
    private static Level level;

    private BuildAnimations() {}

    /** Called on the client when a {@link BuildAnimationS2CPacket} arrives. */
    public static void add(BuildAnimationS2CPacket packet) {
        Level current = Minecraft.getInstance().level;
        if (current == null) return;
        if (current != level) {
            active.clear();
            level = current;
        }
        long now = System.nanoTime();
        long duration = Math.max(1, packet.ticks()) * 50_000_000L;
        for (int i = 0; i < packet.positions().length && active.size() < MAX_ACTIVE; i++) {
            BlockState state = Block.stateById(packet.states()[i]);
            if (state.isAir()) continue;
            active.put(BlockPos.of(packet.positions()[i]), new Growing(state, now, duration));
        }
    }

    /**
     * One block that grows from {@code startNanos} ({@link System#nanoTime()}, may be in the future) for
     * {@code durationNanos}; it is dropped once the real block is there after half of that. Used by the Drone Station,
     * whose clients know when each drone lands.
     */
    public static void schedule(BlockPos pos, BlockState state, long startNanos, long durationNanos) {
        Level current = Minecraft.getInstance().level;
        if (current == null || state.isAir()) return;
        if (current != level) {
            active.clear();
            level = current;
        }
        if (active.size() >= MAX_ACTIVE) return;
        active.put(pos.immutable(), new Growing(state, startNanos, Math.max(1, durationNanos)));
    }

    /** How many blocks are growing right now. */
    public static int activeCount() {
        return active.size();
    }

    static void render(PoseStack poseStack, MultiBufferSource.BufferSource bufferSource,
                       double camX, double camY, double camZ) {
        if (active.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != level) {
            active.clear();
            return;
        }
        long now = System.nanoTime();
        Iterator<Map.Entry<BlockPos, Growing>> it = active.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            BlockPos pos = e.getKey();
            Growing g = e.getValue();
            long age = now - g.start();
            if (age < 0) continue; // scheduled for later
            boolean landed = age >= g.duration() / 2 && mc.level.getBlockState(pos).getBlock() == g.state().getBlock();
            if (landed || age > g.duration() + LINGER_NANOS) {
                it.remove();
                continue;
            }
            float t = Math.min(1f, age / (float) g.duration());
            float scale = 0.15f + 0.85f * t * (2 - t); // fast at first, settling at full size
            poseStack.pushPose();
            poseStack.translate(pos.getX() - camX + 0.5, pos.getY() - camY + 0.5, pos.getZ() - camZ + 0.5);
            poseStack.scale(scale, scale, scale);
            poseStack.translate(-0.5, -0.5, -0.5);
            mc.getBlockRenderer().renderSingleBlock(g.state(), poseStack, bufferSource,
                    LevelRenderer.getLightColor(mc.level, pos), OverlayTexture.NO_OVERLAY);
            poseStack.popPose();
        }
        bufferSource.endBatch();
    }
}
